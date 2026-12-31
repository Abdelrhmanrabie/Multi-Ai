package com.multiai.browser.webview

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import com.multiai.browser.scraper.ScraperProfile
import org.json.JSONArray
import org.json.JSONObject

/**
 * JavaScript-to-Kotlin bridge registered on each WebView instance to receive debounced
 * rate-limit / quota detections and long-chat character-count threshold alerts from the
 * injected MutationObserver.
 */
class QuotaDetectorBridge(
    private val onDetected: (providerId: String, reason: String) -> Unit,
    private val onLongChatThreshold: (providerId: String, charCount: Int) -> Unit = { _, _ -> },
    // These two are deliberately NOT named after their bridge methods. A property of function type
    // and a method with the same name are two different callables, and inside the method body the
    // call `name(args)` resolves to the method: the callback would post itself forever instead of
    // reporting. The other two callbacks never had that problem because their names differ.
    private val chatLengthListener: (providerId: String, charCount: Int) -> Unit = { _, _ -> },
    private val transientErrorListener: (providerId: String, reason: String) -> Unit = { _, _ -> }
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onQuotaLimitDetected(providerId: String, reason: String) {
        mainHandler.post {
            onDetected(providerId, reason)
        }
    }

    @JavascriptInterface
    fun onLongChatThresholdExceeded(providerId: String, charCount: Int) {
        mainHandler.post {
            onLongChatThreshold(providerId, charCount)
        }
    }

    @JavascriptInterface
    fun onChatLengthUpdated(providerId: String, charCount: Int) {
        mainHandler.post {
            chatLengthListener(providerId, charCount)
        }
    }

    @JavascriptInterface
    fun onTransientError(providerId: String, reason: String) {
        mainHandler.post {
            transientErrorListener(providerId, reason)
        }
    }

    companion object {
        const val BRIDGE_NAME = "AndroidQuotaBridge"

        /**
         * Builds a debounced MutationObserver script injected on `onPageFinished`.
         *
         * 1. Watches non-chat UI elements for quota/rate-limit banners and text patterns
         *    while excluding normal chat turns so discussing quotas never causes false positives.
         * 2. Measures total scraped chat turn character length and fires
         *    `onLongChatThresholdExceeded` once per cooldown window when the conversation exceeds
         *    `longChatThresholdChars` (default 25,000 chars).
         */
        fun buildObserverScript(profile: ScraperProfile): String {
            val cfg = JSONObject().apply {
                put("providerId", profile.providerId)
                put("userMessageSelector", profile.userMessageSelector)
                put("assistantMessageSelector", profile.assistantMessageSelector)
                put("messageTurnSelector", profile.messageTurnSelector)
                put("textPatterns", JSONArray(profile.quotaTriggers.textPatterns))
                put("transientTextPatterns", JSONArray(profile.quotaTriggers.transientTextPatterns))
                put("bannerSelectors", JSONArray(profile.quotaTriggers.bannerSelectors))
                put("cooldownMs", profile.quotaTriggers.cooldownMs)
                put("debounceMs", profile.quotaTriggers.debounceMs)
                put("longChatThresholdChars", profile.quotaTriggers.longChatThresholdChars)
            }.toString()

            return """
                (function() {
                  try {
                    var cfg = $cfg;
                    var stateKey = '__multiAiQuotaObserverState';
                    var prevState = window[stateKey];
                    if (prevState && prevState.observer) {
                      prevState.observer.disconnect();
                    }
                    if (prevState && prevState.timer) {
                      clearTimeout(prevState.timer);
                    }
                    if (prevState && prevState.charTimer) {
                      clearTimeout(prevState.charTimer);
                    }
                    if (prevState && prevState.pollTimer) {
                      clearInterval(prevState.pollTimer);
                    }

                    var lastTriggeredAt = (prevState && prevState.lastTriggeredAt) || 0;
                    var lastCharThresholdAt = (prevState && prevState.lastCharThresholdAt) || 0;
                    var lastAlertedCharCount = (prevState && prevState.lastAlertedCharCount) || 0;
                    var MAX_SCAN_ROOTS = 40;
                    var MAX_CANDIDATES_PER_ROOT = 60;
                    var MAX_CANDIDATES_TOTAL = 400;
                    var lastReportedLiveChars = -1;
                    var lastTransientAt = (prevState && prevState.lastTransientAt) || 0;
                    var timer = null;
                    var charTimer = null;
                    var pollTimer = null;

                    function isIgnoredChatOrEditorNode(node) {
                      if (!node) return false;
                      var el = node.nodeType === 3 ? node.parentElement : node;
                      if (!el || el.nodeType !== 1) return false;
                      var tag = (el.tagName || '').toLowerCase();
                      if (tag === 'textarea' || tag === 'input' || tag === 'pre' || tag === 'code') {
                        return true;
                      }
                      var ce = typeof el.getAttribute === 'function' ? el.getAttribute('contenteditable') : '';
                      if (el.isContentEditable || ce === 'true' || ce === 'plaintext-only') {
                        return true;
                      }
                      if (typeof el.getAttribute === 'function' && el.getAttribute('role') === 'textbox') {
                        return true;
                      }
                      try {
                        if (el.closest("[data-role='connection-error-overlay'], [contenteditable='true'], [contenteditable='plaintext-only'], .ProseMirror, .ql-editor, [role='textbox']")) return true;
                        if (cfg.messageTurnSelector && el.closest(cfg.messageTurnSelector)) return true;
                        if (cfg.userMessageSelector && el.closest(cfg.userMessageSelector)) return true;
                        if (cfg.assistantMessageSelector && el.closest(cfg.assistantMessageSelector)) return true;
                      } catch (e) {}
                      return false;
                    }

                    // One layout read, no getComputedStyle: this used to force a style flush per
                    // candidate node on every scan.
                    function isVisible(el) {
                      if (!el || el.nodeType !== 1) return false;
                      try {
                        return el.getClientRects().length > 0;
                      } catch (e) {
                        return false;
                      }
                    }

                    function matchPattern(text) {
                      if (!text) return null;
                      var normalized = String(text).replace(/\s+/g, ' ').trim();
                      if (!normalized || normalized.length > 500) return null;
                      var lower = normalized.toLowerCase();
                      for (var i = 0; i < cfg.textPatterns.length; i++) {
                        var pat = String(cfg.textPatterns[i] || '').trim();
                        if (pat && lower.indexOf(pat.toLowerCase()) !== -1) {
                          return pat;
                        }
                      }
                      return null;
                    }

                    function matchTransientPattern(text) {
                      if (!text) return null;
                      var normalized = String(text).replace(/\s+/g, ' ').trim();
                      if (!normalized || normalized.length > 500) return null;
                      var lower = normalized.toLowerCase();
                      var patterns = cfg.transientTextPatterns || [];
                      for (var i = 0; i < patterns.length; i++) {
                        var pat = String(patterns[i] || '').trim();
                        if (pat && lower.indexOf(pat.toLowerCase()) !== -1) {
                          return pat;
                        }
                      }
                      return null;
                    }

                    function notifyTransient(reason) {
                      var now = Date.now();
                      if (now - lastTransientAt < 60000) return;
                      lastTransientAt = now;
                      if (window[stateKey]) {
                        window[stateKey].lastTransientAt = now;
                      }
                      if (window.${BRIDGE_NAME} && typeof window.${BRIDGE_NAME}.onTransientError === 'function') {
                        window.${BRIDGE_NAME}.onTransientError(cfg.providerId, String(reason));
                      }
                    }

                    // A quota alert needs two independent signals: wording that states an exhausted
                    // allowance, and a corroborating UI state. One phrase on its own is not enough,
                    // because a false positive used to cost a five hour lockout.
                    function hasCorroboratingQuotaSignal() {
                      var composer = document.querySelectorAll(
                        'button[type="submit"], [data-testid="send-button"], button[data-testid*="send"], button[aria-label*="Send" i]'
                      );
                      for (var i = 0; i < composer.length; i++) {
                        var button = composer[i];
                        if (!isVisible(button) || isIgnoredChatOrEditorNode(button)) continue;
                        if (button.disabled || button.getAttribute('aria-disabled') === 'true') return true;
                      }
                      var usage = document.querySelectorAll(
                        "[class*='quota' i], [id*='quota' i], [data-testid*='limit' i], [data-testid*='usage' i], [data-role*='quota' i]"
                      );
                      for (var u = 0; u < usage.length; u++) {
                        var el = usage[u];
                        if (!isVisible(el) || isIgnoredChatOrEditorNode(el)) continue;
                        return true;
                      }
                      return false;
                    }

                    // Collects the elements a mutation batch actually added. The old scan walked
                    // the whole document on every batch, which on a long chat page meant tens of
                    // thousands of nodes and a style flush each, continuously while a reply streamed.
                    function collectScanRoots(mutations) {
                      var roots = [];
                      for (var i = 0; i < mutations.length; i++) {
                        var added = mutations[i].addedNodes;
                        if (!added) continue;
                        for (var j = 0; j < added.length; j++) {
                          var node = added[j];
                          if (!node || node.nodeType !== 1) continue;
                          if (isIgnoredChatOrEditorNode(node)) continue;
                          roots.push(node);
                        }
                        if (roots.length >= MAX_SCAN_ROOTS) break;
                      }
                      return roots;
                    }

                    function collectCandidates(root) {
                      var out = [root];
                      var nested = [];
                      try {
                        nested = root.querySelectorAll('div, p, span, button, section, aside');
                      } catch (e) {
                        return out;
                      }
                      for (var i = 0; i < nested.length && out.length < MAX_CANDIDATES_PER_ROOT; i++) {
                        out.push(nested[i]);
                      }
                      return out;
                    }

                    function scanForQuotaLimit(roots) {
                      var now = Date.now();
                      if (now - lastTriggeredAt < cfg.cooldownMs) return;

                      var scopes = roots && roots.length ? roots : [document.body || document.documentElement];
                      if (!scopes.length || !scopes[0]) return;

                      // 1. An explicit banner selector that also states an exhausted allowance.
                      for (var s = 0; s < scopes.length; s++) {
                        for (var b = 0; b < cfg.bannerSelectors.length; b++) {
                          var sel = cfg.bannerSelectors[b];
                          if (!sel) continue;
                          var matches = [];
                          try { matches = scopes[s].querySelectorAll(sel); } catch (e) { continue; }
                          for (var m = 0; m < matches.length; m++) {
                            var el = matches[m];
                            if (isIgnoredChatOrEditorNode(el) || !isVisible(el)) continue;
                            var text = el.textContent || el.getAttribute('aria-label') || '';
                            var matchedPat = matchPattern(text);
                            if (matchedPat) {
                              triggerQuota(matchedPat);
                              return;
                            }
                          }
                        }
                      }

                      // 2. Quota wording in non-chat UI, confirmed by a corroborating signal.
                      //    Text is read first (no layout); visibility is checked only for a match.
                      var sawQuotaWording = null;
                      var sawTransient = null;
                      var inspected = 0;
                      for (var r = 0; r < scopes.length && inspected < MAX_CANDIDATES_TOTAL; r++) {
                        var candidates = collectCandidates(scopes[r]);
                        for (var i = 0; i < candidates.length; i++) {
                          inspected++;
                          var node = candidates[i];
                          if (isIgnoredChatOrEditorNode(node)) continue;
                          var candidateText = node.textContent || '';
                          if (!candidateText || candidateText.length > 500) continue;
                          var pat = matchPattern(candidateText);
                          if (pat && !sawQuotaWording) {
                            if (isVisible(node)) sawQuotaWording = pat;
                          }
                          var transientPat = matchTransientPattern(candidateText);
                          if (transientPat && !sawTransient) {
                            if (isVisible(node)) sawTransient = transientPat;
                          }
                        }
                      }

                      if (sawQuotaWording && hasCorroboratingQuotaSignal()) {
                        triggerQuota(sawQuotaWording);
                        return;
                      }

                      // 3. Transient provider or network errors are reported on their own channel.
                      if (sawTransient) {
                        notifyTransient(sawTransient);
                      }
                    }

                    // Turn shapes that do not depend on a provider profile. The profile selectors
                    // drift when a provider ships a new DOM, and a stale selector used to mean a
                    // silent zero: the counter sat at 0 while the conversation was plainly there.
                    var GENERIC_TURN_SELECTOR = 'article[data-testid*="conversation-turn"], ' +
                      '[data-message-author-role], [data-turn], user-query, model-response, ' +
                      '.markdown, .prose, [class*="message-content"], [class*="chat-message"]';

                    function measureScrapedChatCharacters() {
                      var seen = [];
                      function addUnique(list) {
                        for (var i = 0; i < list.length; i++) {
                          var node = list[i];
                          if (!node || node.nodeType !== 1) continue;
                          var overlapping = false;
                          for (var s = 0; s < seen.length; s++) {
                            var other = seen[s];
                            if (other === node) { overlapping = true; break; }
                            // Either direction: a turn and its inner bubble are the same text,
                            // and counting both used to double the number.
                            if (other.contains(node) || node.contains(other)) { overlapping = true; break; }
                          }
                          if (!overlapping) seen.push(node);
                        }
                      }
                      function sumSeen() {
                        var totalChars = 0;
                        for (var k = 0; k < seen.length; k++) {
                          var txt = (seen[k].innerText || seen[k].textContent || '').trim();
                          totalChars += txt.length;
                        }
                        return totalChars;
                      }

                      try {
                        if (cfg.userMessageSelector) addUnique(document.querySelectorAll(cfg.userMessageSelector));
                        if (cfg.assistantMessageSelector) addUnique(document.querySelectorAll(cfg.assistantMessageSelector));
                        if (seen.length === 0 && cfg.messageTurnSelector) addUnique(document.querySelectorAll(cfg.messageTurnSelector));
                      } catch (e) {}

                      var total = sumSeen();
                      if (total > 0) return total;

                      // Fallback 1: generic turn shapes.
                      try {
                        addUnique(document.querySelectorAll(GENERIC_TURN_SELECTOR));
                      } catch (e) {}
                      total = sumSeen();
                      if (total > 0) return total;

                      // Fallback 2: the reading column. Approximate, and only used when nothing
                      // above matched, so the number is wrong only when the page is unreadable.
                      try {
                        var mainEl = document.querySelector('main') ||
                          document.querySelector('[role="main"]') ||
                          document.body;
                        if (mainEl) {
                          return (mainEl.innerText || mainEl.textContent || '').trim().length;
                        }
                      } catch (e) {}
                      return 0;
                    }

                    function reportLiveContextChars(charCount) {
                      if (charCount === lastReportedLiveChars) return;
                      lastReportedLiveChars = charCount;
                      if (window.${BRIDGE_NAME} && typeof window.${BRIDGE_NAME}.onChatLengthUpdated === 'function') {
                        window.${BRIDGE_NAME}.onChatLengthUpdated(cfg.providerId, charCount);
                      }
                    }

                    function checkLongChatThreshold() {
                      var charCount = measureScrapedChatCharacters();
                      reportLiveContextChars(charCount);
                      if (window.__multiAiThresholdSuppressed) return;
                      var threshold = cfg.longChatThresholdChars || 25000;
                      var cooldown = Math.max(cfg.cooldownMs || 30000, 60000);
                      var now = Date.now();
                      if (now - lastCharThresholdAt < cooldown) return;
                      var requiredChars = lastAlertedCharCount > 0 ? (lastAlertedCharCount + 25000) : threshold;
                      if (charCount >= requiredChars) {
                        lastCharThresholdAt = now;
                        lastAlertedCharCount = charCount;
                        if (window[stateKey]) {
                          window[stateKey].lastCharThresholdAt = now;
                          window[stateKey].lastAlertedCharCount = charCount;
                        }
                        if (window.${BRIDGE_NAME} && typeof window.${BRIDGE_NAME}.onLongChatThresholdExceeded === 'function') {
                          window.${BRIDGE_NAME}.onLongChatThresholdExceeded(cfg.providerId, charCount);
                        }
                      }
                    }

                    function triggerQuota(reason) {
                      var now = Date.now();
                      if (now - lastTriggeredAt < cfg.cooldownMs) return;
                      lastTriggeredAt = now;
                      if (window[stateKey]) {
                        window[stateKey].lastTriggeredAt = now;
                      }
                      if (window.${BRIDGE_NAME} && typeof window.${BRIDGE_NAME}.onQuotaLimitDetected === 'function') {
                        window.${BRIDGE_NAME}.onQuotaLimitDetected(cfg.providerId, String(reason));
                      }
                    }

                    function scheduleScan() {
                      if (timer) clearTimeout(timer);
                      timer = setTimeout(function() {
                        timer = null;
                        var roots = pendingScanRoots.slice();
                        pendingScanRoots.length = 0;
                        scanForQuotaLimit(roots);
                      }, cfg.debounceMs);
                      if (window[stateKey]) {
                        window[stateKey].timer = timer;
                      }
                    }

                    function scheduleCharCountScan() {
                      if (charTimer) clearTimeout(charTimer);
                      charTimer = setTimeout(function() {
                        charTimer = null;
                        checkLongChatThreshold();
                      }, Math.max(cfg.debounceMs, 600));
                      if (window[stateKey]) {
                        window[stateKey].charTimer = charTimer;
                      }
                    }

                    var pendingScanRoots = [];

                    var observer = new MutationObserver(function(mutations) {
                      var addedRoots = collectScanRoots(mutations);
                      if (addedRoots.length) {
                        for (var i = 0; i < addedRoots.length && pendingScanRoots.length < MAX_SCAN_ROOTS; i++) {
                          pendingScanRoots.push(addedRoots[i]);
                        }
                        scheduleScan();
                      }
                      scheduleCharCountScan();
                    });

                    var rootTarget = document.body || document.documentElement;
                    if (rootTarget) {
                      observer.observe(rootTarget, {
                        childList: true,
                        subtree: true,
                        characterData: true,
                        attributes: true,
                        attributeFilter: ['disabled', 'aria-disabled', 'class', 'style', 'hidden']
                      });
                    }

                    // A page that finishes loading without further mutations (a cached chat, a
                    // static render) would otherwise never re-measure. Scroll events do not
                    // bubble, but a capture-phase listener on window still sees them, and the
                    // measurement itself stays debounced.
                    if (!window.__multiAiLiveCharTriggersInstalled) {
                      window.__multiAiLiveCharTriggersInstalled = true;
                      try {
                        window.addEventListener('scroll', function() { scheduleCharCountScan(); },
                          { passive: true, capture: true });
                      } catch (e) {}
                      try {
                        document.addEventListener('visibilitychange', function() {
                          if (!document.hidden) scheduleCharCountScan();
                        });
                      } catch (e) {}
                    }

                    // No polling timer: streaming text produces characterData mutations, so the
                    // debounced mutation path already keeps the live count current. The old 2.5 s
                    // interval re-read innerText of every message whether anything had changed or not.

                    window[stateKey] = {
                      observer: observer,
                      timer: timer,
                      charTimer: charTimer,
                      pollTimer: pollTimer,
                      lastTriggeredAt: lastTriggeredAt,
                      lastCharThresholdAt: lastCharThresholdAt,
                      lastAlertedCharCount: lastAlertedCharCount,
                      lastTransientAt: lastTransientAt
                    };

                    // Initial debounced pass on page load
                    scheduleScan();
                    scheduleCharCountScan();
                  } catch (err) {}
                })();
            """.trimIndent()
        }
    }
}
