package com.multiai.browser.scraper

import org.json.JSONObject

/**
 * r258: read an answer through the provider's own copy control.
 *
 * The mechanism is an interception, not a clipboard read. The app never calls any clipboard API, on either
 * side: the injected script wraps `navigator.clipboard.writeText`, clicks the provider's own copy button,
 * and keeps the text the *page* tried to write. The write itself still goes through to the original, so the
 * provider's own "Copied" behaviour and the user's clipboard are exactly as they would have been if he had
 * pressed the button himself.
 *
 * That is why this is allowed where reading his clipboard would not be: the only clipboard activity is the
 * one the provider performs, as the direct result of the click this operation makes, inside the same
 * operation. Nothing here reads the clipboard at any other moment, and nothing here writes to it.
 *
 * What it is for: the DOM reader walks message nodes and rebuilds text. Providers that render an answer as
 * tables, LaTeX, canvases or components the reader does not know will lose that formatting, or lose the
 * answer entirely. The copy control is the provider's own serialisation of the answer, so when the DOM read
 * comes back empty this is the second attempt, not a replacement for the first.
 *
 * When it wins and when it loses, stated plainly:
 * - Wins: formatting-heavy answers, answers inside a component the bubble reader does not match, and pages
 *   where the answer node's selector has drifted but the copy button still exists.
 * - Loses: streaming answers (this runs once, after the reply is judged complete, so it cannot follow a
 *   reply in progress), pages whose copy control is an icon with no label, title or test id, and providers
 *   that copy through `document.execCommand('copy')` rather than the async clipboard API, whose payload a
 *   page cannot observe.
 */
object AnswerClipboardCapture {

    /** Where the page keeps what it tried to write. */
    const val CAPTURE_GLOBAL = "__multiaiCopyCapture"

    /**
     * What a page puts on the clipboard when the copy did not produce the answer: the label or toast it
     * shows the user instead. "Copied to clipboard" is 19 characters, so the length floor alone would let
     * it through as a summary of nothing.
     */
    private val TOAST_LABELS = setOf(
        "copied", "copy", "done", "copy to clipboard", "copied to clipboard",
        "copy code", "copied code", "text copied", "link copied"
    )

    /** Shortest text this will accept as an answer rather than as a label or a toast. */
    const val MIN_ANSWER_CHARS = 16

    /** The named outcomes. Every failure has a name, because "could not read the answer" is not a report. */
    sealed class Result {
        data class Captured(val text: String) : Result()
        data class ControlNotFound(val candidates: Int) : Result()
        object Empty : Result()
        data class NotAnswerLike(val preview: String, val why: String) : Result()
        data class PermissionRefused(val message: String) : Result()

        /** A sentence for the user, used when the caller has nothing better. */
        fun sentence(): String = when (this) {
            is Captured -> ""
            is ControlNotFound -> "no copy control was found on the page"
            is Empty -> "the page's copy control did not put anything on the clipboard"
            is NotAnswerLike -> "what the copy control produced did not look like an answer ($why)"
            is PermissionRefused -> "the page refused to copy ($message)"
        }
    }

    /**
     * The decision, pure: given what the page tried to write, and the prompt we sent, is this an answer?
     *
     * The two rejections that matter are the echo (the page copying our own prompt back) and the label (a
     * page copying the word "Copied"). Both would otherwise become a summary of nothing.
     */
    fun classify(captured: String?, sentPrompt: String?): Result {
        val raw = captured.orEmpty()
        val text = raw.trim()
        if (text.isEmpty()) return Result.Empty
        val sent = sentPrompt.orEmpty().trim()
        if (sent.isNotEmpty() && normalise(text) == normalise(sent)) {
            return Result.NotAnswerLike(previewOf(text), "it is the prompt we just sent")
        }
        val label = text.lowercase().trim().trimEnd('!', '.', '\u2026').trim()
        if (label in TOAST_LABELS) {
            return Result.NotAnswerLike(previewOf(text), "it is a copy label, not an answer")
        }
        if (normalise(text).length < MIN_ANSWER_CHARS) {
            return Result.NotAnswerLike(previewOf(text), "too short to be an answer")
        }
        return Result.Captured(text)
    }

    /**
     * Step one: hook the clipboard write, find the provider's copy control, click it.
     *
     * The hook is installed before the click, so a synchronous write cannot slip past it, and it is restored
     * by [readScript] whether or not the click produced anything. The candidate rule is structural rather
     * than per-provider: a button, role=button or link whose accessible name, title or test id mentions copy
     * or clipboard, visible, not disabled, and the last such control on the page, which is the most recent
     * answer's.
     */
    fun captureScript(): String = """
        (function () {
          try {
            var G = '$CAPTURE_GLOBAL';
            var prior = window[G];
            if (prior && prior.restore) { try { prior.restore(); } catch (e) {} }

            var originalWriteText = null;
            var originalWrite = null;
            var nav = (typeof navigator !== 'undefined') ? navigator : null;
            var cb = nav && nav.clipboard ? nav.clipboard : null;

            window[G] = { text: null, at: 0, refused: null, clicked: false };

            function record(text) {
              try {
                window[G].text = String(text === null || text === undefined ? '' : text);
                window[G].at = Date.now();
              } catch (e) {}
            }

            function installHook() {
              if (!cb) return;
              try {
                originalWriteText = cb.writeText;
                cb.writeText = function (text) {
                  record(text);
                  try { return originalWriteText.apply(cb, arguments); } catch (e) { return Promise.resolve(); }
                };
              } catch (e) {}
              try {
                originalWrite = cb.write;
                cb.write = function (items) {
                  try {
                    var list = items || [];
                    for (var i = 0; i < list.length; i++) {
                      var item = list[i];
                      if (item && typeof item.getType === 'function') {
                        item.getType('text/plain').then(function (blob) {
                          if (blob && typeof blob.text === 'function') { blob.text().then(record); }
                        });
                        break;
                      }
                    }
                  } catch (e) {}
                  try { return originalWrite.apply(cb, arguments); } catch (e) { return Promise.resolve(); }
                };
              } catch (e) {}
            }

            window[G].restore = function () {
              try { if (cb && originalWriteText) cb.writeText = originalWriteText; } catch (e) {}
              try { if (cb && originalWrite) cb.write = originalWrite; } catch (e) {}
            };

            installHook();

            function labelOf(el) {
              var parts = [];
              try {
                parts.push(el.getAttribute('aria-label') || '');
                parts.push(el.getAttribute('title') || '');
                parts.push(el.getAttribute('data-testid') || '');
                parts.push(el.getAttribute('data-test-id') || '');
                parts.push(el.getAttribute('data-tooltip') || '');
                parts.push(el.className && typeof el.className === 'string' ? el.className : '');
                parts.push((el.textContent || '').slice(0, 40));
              } catch (e) {}
              return parts.join(' ').toLowerCase();
            }

            function visible(el) {
              try {
                if (!el || !el.getBoundingClientRect) return false;
                var r = el.getBoundingClientRect();
                if (r.width <= 0 || r.height <= 0) return false;
                var st = window.getComputedStyle ? window.getComputedStyle(el) : null;
                if (st && (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0')) return false;
                if (el.disabled) return false;
                return true;
              } catch (e) { return false; }
            }

            var nodes = document.querySelectorAll('button, [role="button"], a, [data-testid]');
            var candidates = [];
            for (var i = 0; i < nodes.length; i++) {
              var el = nodes[i];
              var label = labelOf(el);
              if (label.indexOf('copy') === -1 && label.indexOf('clipboard') === -1) continue;
              if (label.indexOf('copy code') !== -1) continue;
              if (!visible(el)) continue;
              candidates.push(el);
            }

            if (!candidates.length) {
              return JSON.stringify({ found: false, clicked: false, candidates: 0 });
            }

            var target = candidates[candidates.length - 1];
            try { target.scrollIntoView({ block: 'nearest' }); } catch (e) {}
            try { target.click(); } catch (e) {}

            window[G].clicked = true;
            return JSON.stringify({ found: true, clicked: true, candidates: candidates.length });
          } catch (err) {
            return JSON.stringify({
              found: false,
              clicked: false,
              candidates: 0,
              error: String(err && err.message ? err.message : err)
            });
          }
        })();
    """.trimIndent()

    /**
     * Step two: take what the page tried to write, and put the clipboard back the way it was.
     *
     * Reading and restoring in one script means the hook cannot outlive the operation, even if the caller
     * throws afterwards.
     */
    fun readScript(): String = """
        (function () {
          try {
            var G = '$CAPTURE_GLOBAL';
            var state = window[G];
            var out = {
              present: !!(state && state.text !== null && state.text !== undefined),
              text: state && state.text !== null && state.text !== undefined ? String(state.text) : '',
              clicked: !!(state && state.clicked),
              refused: state && state.refused ? String(state.refused) : ''
            };
            try { if (state && state.restore) state.restore(); } catch (e) {}
            try { window[G] = null; } catch (e) {}
            return JSON.stringify(out);
          } catch (err) {
            return JSON.stringify({ present: false, text: '', clicked: false, refused: String(err) });
          }
        })();
    """.trimIndent()

    /** Whether the capture script found a control to click. */
    fun parseCaptureResult(rawEvalResult: String?): Result.ControlNotFound? {
        val obj = jsonOf(rawEvalResult) ?: return Result.ControlNotFound(0)
        if (obj.optBoolean("found", false)) return null
        return Result.ControlNotFound(obj.optInt("candidates", 0))
    }

    /** What the page tried to write, mapped to the named outcomes. */
    fun parseReadResult(rawEvalResult: String?, sentPrompt: String?): Result {
        val obj = jsonOf(rawEvalResult) ?: return Result.Empty
        val refused = obj.optString("refused").takeIf { it.isNotBlank() && it != "null" }
        if (refused != null) return Result.PermissionRefused(refused)
        if (!obj.optBoolean("present", false)) return Result.Empty
        return classify(obj.optString("text"), sentPrompt)
    }

    private fun jsonOf(rawEvalResult: String?): JSONObject? {
        val raw = rawEvalResult?.trim().orEmpty()
        if (raw.isEmpty() || raw == "null") return null
        val unwrapped = runCatching {
            // evaluateJavascript hands back a JSON string literal, sometimes twice-quoted.
            var value = raw
            repeat(2) {
                if (value.length >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                    value = JSONObject("{\"v\":$value}").optString("v")
                }
            }
            value
        }.getOrDefault(raw)
        return runCatching { JSONObject(unwrapped) }.getOrNull()
    }

    private fun normalise(text: String): String =
        text.replace("\u200B", "").replace("\r\n", "\n").replace(Regex("\\s+"), " ").trim()

    private fun previewOf(text: String): String {
        val oneLine = normalise(text)
        return if (oneLine.length <= 60) oneLine else oneLine.substring(0, 60)
    }
}
