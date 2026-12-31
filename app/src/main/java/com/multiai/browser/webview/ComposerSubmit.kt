package com.multiai.browser.webview

import org.json.JSONObject
import org.json.JSONTokener

/**
 * r398/r405: pressing send on a page nobody wrote a rule for, including mobile markup.
 *
 * The app typed the prompt and then looked for one button by name. On Gemini the send control is an arrow with no
 * "send" in its accessible name, and on Duck.ai the click landed and nothing happened - his screenshots show "hi"
 * sitting in a composer with the send arrow untouched, and the app reporting a send it never made. A single
 * selector is a guess about one site's markup; this is a chain of four, each of which has to prove it worked.
 *
 * r405 mobile-markup fixes:
 *  - Unwrap `WebView.evaluateJavascript` JSON string literals before parsing any script output. Previously,
 *    `"{\"found\":true,...}"` was matched against unescaped regexes, failing silently on real Android WebViews.
 *  - Try explicit send controls (`CONTROL`, `FORM`, `ADJACENT`) **before** `ENTER`, because mobile web chat UIs
 *    insert a newline on Enter instead of sending.
 *  - Inspect child icon attributes (`mat-icon`, `svg`, `img`, `id`, `name`) and nested flex containers so
 *    icon-only mobile send buttons are found and clicked.
 *
 * The four rungs, in the order they are tried:
 *
 *  1. **a send control in the composer's region** - a button inside the composer's own container whose
 *     aria-label, title, data-testid, id, child icon, `type=submit` or accessible text says send / submit / ask / arrow;
 *  2. **the composer's own form** - `requestSubmit()` on the nearest form, or its submit control;
 *  3. **the nearest visible icon/submit control after the composer** - the last resort inside the composer bar,
 *     including unlabelled icon-only SVG buttons that are not excluded actions (stop, attach, mic, menu, etc.);
 *  4. **Enter on the composer** - last resort only when no button or form sent, dispatched in React/Quill shape.
 *
 * A rung counts only when it **fires and is corroborated**: after it, the composer has emptied or the page has
 * grown. A click that changes nothing is not a send, and saying it was is the failure this round is about.
 *
 * Pure Kotlin, no Android: the scripts and the decision are what a test can hold. The WebView calls are the
 * caller's.
 */
object ComposerSubmit {

    /** The four ways to press send, in the order they are tried (mobile-safe: controls before Enter). */
    enum class Rung(val wire: String, val label: String) {
        CONTROL("control", "a send control beside the composer"),
        FORM("form", "the composer's own form"),
        ADJACENT("adjacent", "the nearest control after the composer"),
        ENTER("enter", "the Enter key");

        companion object {
            fun fromWire(value: String?): Rung? = values().firstOrNull { it.wire == value }
        }
    }

    /** What the whole attempt came to. Four facts, and they do not read alike. */
    sealed class Outcome {
        /** A rung fired and the page corroborated it. */
        data class Sent(val rung: Rung) : Outcome()

        /** No composer could be found to press anything in. */
        object NoComposer : Outcome()

        /** A rung fired and nothing changed: the composer still holds the text and the page did not grow. */
        data class FiredNoChange(val rung: Rung) : Outcome()

        /** No rung had anything to fire: no form, no Enter target, no control that looks like send. */
        object NoControl : Outcome()

        /** The page refused to say whether anything happened. */
        data class Unverified(val rung: Rung) : Outcome()

        /** The composer is inside a frame this app cannot reach: a different fact from "there is no composer". */
        data class ComposerInFrame(val frames: Int, val reachable: Int) : Outcome()

        /** The text was written and did not stay written, on both routes. */
        data class TextDidNotStick(val route: String) : Outcome()

        /** The box holds someone else's text, so nothing was typed over it. */
        data class ForeignDraft(val preview: String) : Outcome()

        /**
         * r401: the page had text boxes and none of them could be typed into. That is this app's limitation, and
         * saying "this page has no composer" over it was a claim about the page that the evidence did not support.
         */
        data class FoundNoneTypeable(val counts: String, val samples: String) : Outcome()

        /** The discovery script itself threw. Reported with its message rather than swallowed into "no composer". */
        data class DiscoveryFailed(val message: String, val counts: String) : Outcome()

        /**
         * r403: the box was found and written into, and the second look taken to press send did not find it again.
         */
        data class ComposerLost(
            val reason: String,
            val counts: String,
            val frames: Int,
            val reachableFrames: Int,
            val shadowHosts: Int
        ) : Outcome()
    }

    /** How long to wait after a rung fires before asking whether it did anything. */
    const val CORROBORATE_WAIT_MS = 1_200L

    /** How long to wait for React/Angular state to enable a disabled send button after typing. */
    const val DISABLED_RETRY_WAIT_MS = 350L

    /** How much the page has to grow for the growth to count as a new turn rather than a repaint. */
    const val GROWTH_THRESHOLD = 24

    /**
     * Unwraps the JSON string literal returned by `WebView.evaluateJavascript()`, while keeping plain JSON
     * strings (such as unit test fixtures) untouched.
     */
    fun unwrapEvaluateJavascriptJson(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == "null") return null
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            val unwrapped = runCatching { JSONTokener(trimmed).nextValue()?.toString() }.getOrNull()
            if (!unwrapped.isNullOrBlank()) return unwrapped
        }
        return trimmed
    }

    private fun parseJsonObject(raw: String?): JSONObject? {
        val unwrapped = unwrapEvaluateJavascriptJson(raw) ?: return null
        return runCatching { JSONObject(unwrapped) }.getOrNull()
    }

    /**
     * Finds the composer and keeps it on the page's own global, so the three calls that follow act on the same
     * element even if the site re-renders the region between them.
     *
     * [inputSelectorsJson] is the profile's own list as a JSON array; the fallbacks below it are the shapes every
     * chat composer has had for a decade.
     */
    fun prepareScript(inputSelectorsJson: String, promptJson: String): String = """
        (function () {
          try {
            if (!window.__multiaiComposer) { window.__multiaiComposer = {}; }
            var store = window.__multiaiComposer;
            var prompt = $promptJson;
            function norm(s) {
              return String(s || '').replace(/\u200B/g, '').replace(/\r\n/g, '\n').trim();
            }
            function visible(el) {
              if (!el) return false;
              var r = el.getBoundingClientRect ? el.getBoundingClientRect() : null;
              if (!r || r.width <= 0 || r.height <= 0) return false;
              var s = (typeof window.getComputedStyle === 'function') ? window.getComputedStyle(el) : null;
              return !(s && (s.display === 'none' || s.visibility === 'hidden'));
            }
            function deepQuery(sel) {
              var out = [];
              function walk(root) {
                try {
                  var list = root.querySelectorAll(sel);
                  for (var i = 0; i < list.length; i++) if (out.indexOf(list[i]) === -1) out.push(list[i]);
                } catch (_) {}
                try {
                  var all = root.querySelectorAll('*');
                  for (var j = 0; j < all.length; j++) {
                    if (all[j].shadowRoot) walk(all[j].shadowRoot);
                  }
                } catch (_) {}
              }
              walk(document);
              return out;
            }
            function textOf(el) {
              if (!el) return '';
              if (el.value !== undefined && el.value !== null) return String(el.value);
              return String(el.innerText || el.textContent || '');
            }
            function shapeCounts() {
              try {
                return 'textarea=' + deepQuery('textarea').length +
                  ' contenteditable=' + deepQuery('[contenteditable]').length +
                  ' textbox=' + deepQuery('[role="textbox"]').length +
                  ' input=' + deepQuery('input[type="text"]').length;
              } catch (_) { return ''; }
            }
            var stored = store.el;
            if (stored && stored.isConnected !== false) {
              store.bodyBefore = (document.body && document.body.innerText ? document.body.innerText.length : 0);
              return JSON.stringify({
                found: true,
                tag: stored.tagName ? stored.tagName.toLowerCase() : '',
                holdsPrompt: norm(textOf(stored)) === norm(prompt),
                composerLen: norm(textOf(stored)).length,
                fromStore: true
              });
            }
            var selectors = $inputSelectorsJson;
            var candidates = [];
            for (var i = 0; i < selectors.length; i++) {
              var hits = deepQuery(selectors[i]);
              for (var h = 0; h < hits.length; h++) candidates.push(hits[h]);
            }
            var generic = deepQuery("textarea, [contenteditable], [contenteditable='plaintext-only'], [role='textbox'], input[type='text']");
            for (var g = 0; g < generic.length; g++) candidates.push(generic[g]);
            var el = null;
            var targetNorm = norm(prompt);
            for (var c = 0; c < candidates.length; c++) {
              if (norm(textOf(candidates[c])) === targetNorm) { el = candidates[c]; break; }
            }
            if (!el && document.activeElement && norm(textOf(document.activeElement)) === targetNorm) {
              el = document.activeElement;
            }
            if (!el) {
              var measurable = candidates.filter(visible);
              el = measurable.length ? measurable[measurable.length - 1] : (candidates.length ? candidates[candidates.length - 1] : null);
            }
            if (!el) {
              var frames = 0;
              var reachable = 0;
              var all = document.querySelectorAll('iframe');
              for (var f = 0; f < all.length; f++) {
                frames++;
                try { if (all[f].contentDocument && all[f].contentDocument.querySelector("textarea, [contenteditable], [role='textbox']")) reachable++; } catch (_) {}
              }
              var shadow = 0;
              try {
                var every = document.querySelectorAll('*');
                for (var e2 = 0; e2 < every.length; e2++) if (every[e2].shadowRoot) shadow++;
              } catch (_) {}
              return JSON.stringify({
                found: false, frames: frames, reachableFrames: reachable, shadowHosts: shadow,
                counts: shapeCounts()
              });
            }
            store.el = el;
            store.prompt = prompt;
            store.bodyBefore = (document.body && document.body.innerText ? document.body.innerText.length : 0);
            return JSON.stringify({
              found: true,
              tag: el.tagName ? el.tagName.toLowerCase() : '',
              holdsPrompt: norm(textOf(el)) === targetNorm,
              composerLen: norm(textOf(el)).length,
              counts: shapeCounts()
            });
          } catch (e) {
            return JSON.stringify({ found: false, error: String(e) });
          }
        })();
    """.trimIndent()

    /**
     * r399/r405: writes the prompt into the composer and proves it stayed.
     *
     * Accepts [inputSelectorsJson] (default `"[]"`) so provider-specific profile selectors are prioritized
     * before generic fallback discovery.
     */
    fun typeScript(promptJson: String, inputSelectorsJson: String = "[]"): String = """
        (function () {
          var report = {
            found: false, typed: false, foreign: false, preview: '', route: '', stale: false,
            frames: 0, reachableFrames: 0, counts: '', samples: '', error: '', shadowHosts: 0
          };
          try {
            var store = window.__multiaiComposer || (window.__multiaiComposer = {});
            var prompt = $promptJson;
            var profileSelectors = $inputSelectorsJson;
            function norm(s) {
              return String(s || '').replace(/\u200B/g, '').replace(/\r\n/g, '\n').trim();
            }
            function textOf(el) {
              if (!el) return '';
              if (el.value !== undefined && el.value !== null) return String(el.value);
              return String(el.innerText || el.textContent || '');
            }
            function visible(el) {
              try {
                var r = el.getBoundingClientRect ? el.getBoundingClientRect() : null;
                if (!r || r.width <= 0 || r.height <= 0) return false;
                var st = (typeof window.getComputedStyle === 'function') ? window.getComputedStyle(el) : null;
                return !(st && (st.display === 'none' || st.visibility === 'hidden'));
              } catch (_) { return false; }
            }
            function editable(el) {
              if (!el || !el.tagName) return false;
              var tag = el.tagName.toLowerCase();
              if (tag === 'textarea') return true;
              if (tag === 'input') return true;
              var ce = el.getAttribute && el.getAttribute('contenteditable');
              return ce !== null && ce !== undefined && String(ce).toLowerCase() !== 'false';
            }
            function unwrap(el) {
              if (editable(el)) return el;
              if (!el || !el.querySelector) return null;
              var inner = null;
              try { inner = el.querySelector("[contenteditable]:not([contenteditable='false']), textarea, input[type='text']"); } catch (_) {}
              return inner && editable(inner) ? inner : null;
            }
            function describe(el) {
              if (!el || !el.tagName) return '?';
              var cls = (el.className && typeof el.className === 'string') ? el.className.split(/\s+/).slice(0, 2).join('.') : '';
              var aria = (el.getAttribute && el.getAttribute('aria-label')) || '';
              var ph = (el.getAttribute && (el.getAttribute('placeholder') || el.getAttribute('data-placeholder'))) || '';
              return el.tagName.toLowerCase() + (cls ? '.' + cls : '') +
                (aria ? '[' + aria + ']' : '') + (ph ? '{' + ph + '}' : '');
            }
            function collect(sel) {
              var out = [];
              function walk(root) {
                try {
                  var list = root.querySelectorAll(sel);
                  for (var i = 0; i < list.length; i++) if (out.indexOf(list[i]) === -1) out.push(list[i]);
                } catch (_) {}
                try {
                  var all = root.querySelectorAll('*');
                  for (var j = 0; j < all.length; j++) if (all[j].shadowRoot) walk(all[j].shadowRoot);
                } catch (_) {}
              }
              walk(document);
              return out;
            }
            var profileHits = [];
            if (Array.isArray(profileSelectors)) {
              for (var ps = 0; ps < profileSelectors.length; ps++) {
                var hits = collect(profileSelectors[ps]);
                for (var hi = 0; hi < hits.length; hi++) {
                  if (profileHits.indexOf(hits[hi]) === -1) profileHits.push(hits[hi]);
                }
              }
            }
            var byShape = {
              textarea: collect('textarea'),
              contenteditable: collect('[contenteditable]'),
              textbox: collect('[role="textbox"]'),
              textInput: collect('input[type="text"]')
            };
            report.counts = 'textarea=' + byShape.textarea.length +
              ' contenteditable=' + byShape.contenteditable.length +
              ' textbox=' + byShape.textbox.length +
              ' input=' + byShape.textInput.length;
            var all = [];
            for (var phIdx = 0; phIdx < profileHits.length; phIdx++) all.push(profileHits[phIdx]);
            for (var k in byShape) {
              for (var i = 0; i < byShape[k].length; i++) {
                if (all.indexOf(byShape[k][i]) === -1) all.push(byShape[k][i]);
              }
            }
            var samples = all.slice(0, 3).map(describe).join(' | ');
            report.samples = samples;
            if (!all.length) {
              var frames = 0;
              var reachable = 0;
              try {
                var framesList = document.querySelectorAll('iframe');
                for (var f = 0; f < framesList.length; f++) {
                  frames++;
                  try {
                    if (framesList[f].contentDocument &&
                        framesList[f].contentDocument.querySelector("textarea, [contenteditable], [role='textbox']")) reachable++;
                  } catch (_) {}
                }
              } catch (_) {}
              report.frames = frames;
              report.reachableFrames = reachable;
              var shadowHosts = 0;
              try {
                var every = document.querySelectorAll('*');
                for (var s = 0; s < every.length; s++) if (every[s].shadowRoot) shadowHosts++;
              } catch (_) {}
              report.shadowHosts = shadowHosts;
              return JSON.stringify(report);
            }
            var pool = [];
            for (var a = 0; a < all.length; a++) {
              var target = unwrap(all[a]);
              if (!target) continue;
              if (pool.indexOf(target) === -1) pool.push(target);
            }
            if (!pool.length) {
              return JSON.stringify(report);
            }
            var stored = store.el;
            var el = null;
            if (stored && stored.isConnected !== false && pool.indexOf(stored) !== -1) el = stored;
            if (stored && stored.isConnected === false) report.stale = true;
            if (!el) {
              var holding = null;
              var promptNorm = norm(prompt);
              for (var p2 = 0; p2 < pool.length; p2++) {
                if (norm(textOf(pool[p2])) === promptNorm) { holding = pool[p2]; break; }
              }
              var preferred = [];
              for (var pr = 0; pr < profileHits.length; pr++) {
                var u = unwrap(profileHits[pr]);
                if (u && preferred.indexOf(u) === -1) preferred.push(u);
              }
              var prefVisibles = preferred.filter(visible);
              var visibles = pool.filter(visible);
              el = holding ||
                (prefVisibles.length ? prefVisibles[0] : null) ||
                (preferred.length ? preferred[0] : null) ||
                (visibles.length ? visibles[visibles.length - 1] : pool[pool.length - 1]);
            }
            store.el = el;
            report.found = true;

            var existing = norm(textOf(el));
            var targetNorm = norm(prompt);
            if (existing && existing !== targetNorm) {
              report.foreign = true;
              report.preview = existing.slice(0, 40);
              return JSON.stringify(report);
            }
            var already = existing === targetNorm;
            function fire(node, type) {
              try { node.dispatchEvent(new Event(type, { bubbles: true, cancelable: true })); }
              catch (_) { try { node.dispatchEvent(new Event(type, { bubbles: true })); } catch (__) {} }
            }
            function setNative(node, value) {
              var tag = node.tagName ? node.tagName.toLowerCase() : '';
              var proto = tag === 'textarea'
                ? (window.HTMLTextAreaElement && window.HTMLTextAreaElement.prototype)
                : (window.HTMLInputElement && window.HTMLInputElement.prototype);
              var desc = proto ? Object.getOwnPropertyDescriptor(proto, 'value') : null;
              if (desc && desc.set) { desc.set.call(node, value); } else { node.value = value; }
            }
            function typeInput(node) {
              try { node.focus(); } catch (_) {}
              setNative(node, '');
              fire(node, 'input');
              setNative(node, prompt);
              fire(node, 'input');
              fire(node, 'change');
              return norm(textOf(node)) === targetNorm;
            }
            function typeEditor(node) {
              try { node.focus(); } catch (_) {}
              try {
                var range = document.createRange();
                range.selectNodeContents(node);
                var sel = window.getSelection();
                sel.removeAllRanges();
                sel.addRange(range);
              } catch (_) {}
              var ok = false;
              try { ok = document.execCommand('insertText', false, prompt); } catch (_) { ok = false; }
              if (!ok || norm(textOf(node)) !== targetNorm) {
                try {
                  node.textContent = prompt;
                  node.dispatchEvent(new InputEvent('beforeinput', { bubbles: true, cancelable: true, inputType: 'insertText', data: prompt }));
                  node.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: prompt }));
                } catch (_) { fire(node, 'input'); }
              }
              return norm(textOf(node)) === targetNorm;
            }
            var isField = el.tagName && /^(textarea|input)$/i.test(el.tagName);
            var route = isField ? 'native-setter' : 'editor';
            var stuck = already ? true : (isField ? typeInput(el) : typeEditor(el));
            if (!stuck) {
              route = isField ? 'editor' : 'native-setter';
              stuck = isField ? typeEditor(el) : typeInput(el);
            }
            report.typed = stuck;
            report.route = route;
            report.preview = textOf(el).slice(0, 120);
            return JSON.stringify(report);
          } catch (e) {
            report.error = String(e && e.message ? e.message : e);
            return JSON.stringify(report);
          }
        })();
    """.trimIndent()

    /** Reads the typing answer. */
    data class Typed(
        val found: Boolean,
        val typed: Boolean,
        val foreign: Boolean,
        val preview: String,
        val route: String,
        val stale: Boolean,
        val frames: Int,
        val reachableFrames: Int,
        val counts: String = "",
        val shadowHosts: Int = 0,
        val samples: String = "",
        val error: String = ""
    )

    fun parseTyped(raw: String?): Typed {
        val obj = parseJsonObject(raw)
        if (obj != null) {
            return Typed(
                found = obj.optBoolean("found", false),
                typed = obj.optBoolean("typed", false),
                foreign = obj.optBoolean("foreign", false),
                preview = obj.optString("preview", ""),
                route = obj.optString("route", ""),
                stale = obj.optBoolean("stale", false),
                frames = obj.optInt("frames", 0),
                reachableFrames = obj.optInt("reachableFrames", 0),
                counts = obj.optString("counts", ""),
                shadowHosts = obj.optInt("shadowHosts", 0),
                samples = obj.optString("samples", ""),
                error = obj.optString("error", "")
            )
        }
        return Typed(
            found = false, typed = false, foreign = false, preview = "", route = "",
            stale = false, frames = 0, reachableFrames = 0
        )
    }

    /** The verdict for a typing attempt, in the same vocabulary as the send. */
    fun typingOutcome(typed: Typed?): Outcome? = when {
        typed == null -> Outcome.Unverified(Rung.CONTROL)
        typed.error.isNotBlank() -> Outcome.DiscoveryFailed(typed.error, typed.counts)
        !typed.found && typed.frames > 0 -> Outcome.ComposerInFrame(typed.frames, typed.reachableFrames)
        !typed.found && anyShapeFound(typed.counts) -> Outcome.FoundNoneTypeable(typed.counts, typed.samples)
        !typed.found -> Outcome.NoComposer
        typed.foreign -> Outcome.ForeignDraft(typed.preview)
        !typed.typed -> Outcome.TextDidNotStick(typed.route.ifBlank { "unknown route" })
        else -> null
    }

    /** True when the page had at least one text box of any shape, whatever we made of it. */
    fun anyShapeFound(counts: String): Boolean = Regex("=\\s*(\\d+)").findAll(counts).any { it.groupValues[1] != "0" }

    /**
     * Fires one rung. Returns whether it had something to fire - not whether the send worked, which only
     * [checkScript] can say.
     */
    fun fireScript(rung: Rung): String {
        val body = when (rung) {
            Rung.FORM -> """
                var form = el.closest ? el.closest('form') : null;
                if (!form) return JSON.stringify({ fired: false, detail: 'no form' });
                if (typeof form.requestSubmit === 'function') { form.requestSubmit(); }
                else if (typeof form.submit === 'function') { form.submit(); }
                else return JSON.stringify({ fired: false, detail: 'form has no submit' });
                return JSON.stringify({ fired: true, detail: 'requestSubmit' });
            """
            Rung.ENTER -> """
                el.focus();
                var opts = { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true, composed: true };
                el.dispatchEvent(new KeyboardEvent('keydown', opts));
                el.dispatchEvent(new KeyboardEvent('keypress', opts));
                el.dispatchEvent(new KeyboardEvent('keyup', opts));
                return JSON.stringify({ fired: true, detail: 'enter' });
            """
            Rung.CONTROL -> """
                var res = findControl(el, true);
                if (!res.control) return JSON.stringify({ fired: false, disabled: res.disabledFound, detail: res.disabledFound ? 'disabled control' : 'no control' });
                clickControl(res.control);
                return JSON.stringify({ fired: true, detail: describe(res.control) });
            """
            Rung.ADJACENT -> """
                var res = findControl(el, false);
                if (!res.control) return JSON.stringify({ fired: false, disabled: res.disabledFound, detail: res.disabledFound ? 'disabled adjacent' : 'nothing adjacent' });
                clickControl(res.control);
                return JSON.stringify({ fired: true, detail: describe(res.control) });
            """
        }
        return """
            (function () {
              try {
                var store = window.__multiaiComposer;
                var el = store && store.el;
                if (!el) return JSON.stringify({ fired: false, detail: 'no composer' });
                function ownLabel(node) {
                  if (!node || !node.getAttribute) return '';
                  return (node.getAttribute('aria-label') || '') + ' ' +
                    (node.getAttribute('title') || '') + ' ' +
                    (node.getAttribute('data-testid') || '') + ' ' +
                    (node.getAttribute('id') || '') + ' ' +
                    (node.getAttribute('name') || '') + ' ' +
                    (node.getAttribute('type') || '') + ' ' +
                    (node.getAttribute('fonticon') || '') + ' ' +
                    (node.getAttribute('alt') || '') + ' ' +
                    ((node.className && typeof node.className === 'string') ? node.className : '');
                }
                function labelOf(node) {
                  var parts = [ownLabel(node), (node.innerText || node.textContent || '')];
                  if (node.querySelectorAll) {
                    var children = node.querySelectorAll('svg, mat-icon, img, span, use, path, title');
                    for (var c = 0; c < children.length; c++) {
                      parts.push(ownLabel(children[c]));
                      if (children[c].tagName && children[c].tagName.toLowerCase() === 'title') {
                        parts.push(children[c].textContent || '');
                      }
                    }
                  }
                  return parts.join(' ');
                }
                function isVisibleNode(node) {
                  if (!node) return false;
                  var r = node.getBoundingClientRect ? node.getBoundingClientRect() : null;
                  if (!r || r.width <= 0 || r.height <= 0) return false;
                  var s = (typeof window.getComputedStyle === 'function') ? window.getComputedStyle(node) : null;
                  return !(s && (s.display === 'none' || s.visibility === 'hidden'));
                }
                function isDisabledNode(node) {
                  return !!(node.disabled || (node.getAttribute && node.getAttribute('aria-disabled') === 'true'));
                }
                function isExcludedControl(node) {
                  var text = labelOf(node).toLowerCase();
                  return /\bstop\b|\bcancel\b|\babort\b|\battach\b|\bupload\b|\bfile\b|\bmic\b|\bdictate\b|\bvoice\b|\baudio\b|\bcamera\b|\bimage\b|\bphoto\b|\bsearch\b|\bdeep\b|\bthink\b|\breason\b|\bmenu\b|\bmodel\b|\bcopy\b|\bedit\b|\bclear\b|\bplus\b|\badd\b|\bnew\b|\bclose\b|\bdismiss\b/.test(text);
                }
                function isSendish(node) {
                  if (isExcludedControl(node)) return false;
                  var text = labelOf(node).toLowerCase();
                  return /send|submit|ask|arrow|prompt|\u2191|\u2b06|\u27a4|paper.?plane/.test(text);
                }
                function hasIconChild(node) {
                  if (!node) return false;
                  if (node.getAttribute && node.getAttribute('type') === 'submit') return true;
                  return !!(node.querySelector && node.querySelector('svg, mat-icon, img, path'));
                }
                function clickControl(node) {
                  try { node.focus(); } catch (_) {}
                  try {
                    node.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, cancelable: true, composed: true }));
                    node.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true, composed: true }));
                    node.dispatchEvent(new PointerEvent('pointerup', { bubbles: true, cancelable: true, composed: true }));
                    node.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, cancelable: true, composed: true }));
                  } catch (_) {}
                  node.click();
                }
                function describe(node) {
                  return (node.getAttribute && (node.getAttribute('aria-label') || node.getAttribute('data-testid') || node.getAttribute('id') || node.getAttribute('type'))) || node.tagName || 'control';
                }
                function findControl(from, labelledOnly) {
                  var up = from;
                  var disabledFound = false;
                  for (var d = 0; d < 6 && up && up.parentElement; d++) {
                    up = up.parentElement;
                    var btns = up.querySelectorAll ? up.querySelectorAll("button, [role='button'], input[type='submit']") : [];
                    var best = null;
                    for (var b = 0; b < btns.length; b++) {
                      var btn = btns[b];
                      if (btn === from || (btn.contains && btn.contains(from))) continue;
                      if (!isVisibleNode(btn)) continue;
                      if (labelledOnly) {
                        if (!isSendish(btn)) continue;
                      } else {
                        if (isExcludedControl(btn)) continue;
                        if (!isSendish(btn) && !hasIconChild(btn)) continue;
                      }
                      if (isDisabledNode(btn)) {
                        disabledFound = true;
                        continue;
                      }
                      best = btn;
                    }
                    if (best) return { control: best, disabledFound: disabledFound };
                  }
                  return { control: null, disabledFound: disabledFound };
                }
                $body
              } catch (e) {
                return JSON.stringify({ fired: false, detail: String(e) });
              }
            })();
        """.trimIndent()
    }

    /** Reads the two corroborations: did the composer empty, and did the page grow. */
    fun checkScript(): String = """
        (function () {
          try {
            var store = window.__multiaiComposer || {};
            var el = store.el;
            var len = 0;
            if (el) {
              var text = (el.value !== undefined && el.value !== null) ? String(el.value) : String(el.innerText || el.textContent || '');
              len = text.replace(/\u200B/g, '').trim().length;
            }
            var body = (document.body && document.body.innerText ? document.body.innerText.length : 0);
            return JSON.stringify({
              composerLen: len,
              bodyLen: body,
              growth: body - (store.bodyBefore || 0)
            });
          } catch (e) {
            return JSON.stringify({ composerLen: -1, bodyLen: -1, growth: -1, error: String(e) });
          }
        })();
    """.trimIndent()

    /**
     * The rule that decides whether a rung that fired was a send.
     *
     * Emptying the composer is the strongest evidence a chat page gives: the site took the text. Growth of the
     * page is the second: something was written into the conversation. Neither is "the click returned".
     */
    fun outcome(
        rung: Rung,
        fired: Boolean,
        corroboration: Corroboration?
    ): Outcome = when {
        !fired -> Outcome.NoControl
        corroboration == null -> Outcome.Unverified(rung)
        corroboration.composerEmptied -> Outcome.Sent(rung)
        corroboration.growth >= GROWTH_THRESHOLD -> Outcome.Sent(rung)
        else -> Outcome.FiredNoChange(rung)
    }

    /** What the page said after a rung fired. */
    data class Corroboration(val composerLen: Int, val growth: Int) {
        val composerEmptied: Boolean get() = composerLen == 0
    }

    /** Parses [checkScript]'s answer. Null when the page gave none, which is its own verdict. */
    fun parseCorroboration(raw: String?): Corroboration? {
        val obj = parseJsonObject(raw) ?: return null
        if (!obj.has("composerLen")) return null
        val len = obj.optInt("composerLen", -1)
        if (len < 0) return null
        val growth = obj.optInt("growth", 0)
        return Corroboration(composerLen = len, growth = growth)
    }

    /** Parses a fire result: [fired] plus whether a matching control was disabled. */
    data class FireResult(val fired: Boolean, val disabled: Boolean = false, val detail: String = "")

    fun parseFireResult(raw: String?): FireResult {
        val obj = parseJsonObject(raw) ?: return FireResult(fired = false)
        return FireResult(
            fired = obj.optBoolean("fired", false),
            disabled = obj.optBoolean("disabled", false),
            detail = obj.optString("detail", "")
        )
    }

    /** Parses a fire result: [fired] plus the page's own word for what it hit. */
    fun parseFired(raw: String?): Boolean = parseFireResult(raw).fired

    /**
     * The sentence for each outcome. Four facts, four sentences: nothing typed, typed but no send control, fired
     * but nothing changed, sent and no answer read.
     */
    fun sentence(outcome: Outcome): String = when (outcome) {
        is Outcome.Sent -> ""
        is Outcome.NoComposer -> "nothing was typed: this page has no composer this app could find"
        is Outcome.NoControl ->
            "the prompt was typed, but no send control was found on this page: no form, no Enter target and no " +
                "button that looks like send. It is sitting in the box, unsent."
        is Outcome.FiredNoChange ->
            "the prompt was typed and " + outcome.rung.label + " fired, but nothing changed: the text is still in " +
                "the box. It was not sent."
        is Outcome.Unverified ->
            "the prompt was typed and " + outcome.rung.label + " fired, but the page did not say whether anything " +
                "happened. Check the tab."
        is Outcome.ComposerInFrame ->
            "this page keeps its composer inside a frame (" + outcome.frames + " frame(s), " +
                outcome.reachable + " this app can read), so nothing could be typed into it. That is not the same " +
                "as a page with no composer: open the tab and type there."
        is Outcome.TextDidNotStick ->
            "the prompt was written into the composer and the page threw it away (" + outcome.route +
                "), so nothing was sent. A page that re-renders its editor usually needs its own selector."
        is Outcome.FoundNoneTypeable ->
            "found " + outcome.counts.replace(" ", ", ") + " on the page, and none of them is something this app " +
                "can type into" + (if (outcome.samples.isBlank()) "" else " (saw: " + outcome.samples + ")") + "."
        is Outcome.DiscoveryFailed ->
            "the composer search itself failed on this page (" + outcome.message + "), so nothing was typed. " +
                (if (outcome.counts.isBlank()) "" else "It had counted " + outcome.counts + ".")
        is Outcome.ComposerLost ->
            "the prompt was typed into this page's composer, and the second look for that box did not find it " +
                "again, so nothing was sent. This is not a page without a composer: it had one a moment ago and " +
                "it changed under us." +
                (if (outcome.frames > 0)
                    " The page has " + outcome.frames + " frame(s), " + outcome.reachableFrames +
                        " of which this app can read."
                 else "") +
                (if (outcome.shadowHosts > 0) " It has " + outcome.shadowHosts + " shadow root(s)." else "") +
                (if (outcome.counts.isBlank()) ""
                 else " The shapes it reports now: " + outcome.counts.replace(" ", ", ") + ".") +
                (if (outcome.reason.isBlank()) "" else " The check itself failed: " + outcome.reason + ".")
        is Outcome.ForeignDraft ->
            "the message box already holds text this app did not type, so nothing was typed over it. It starts " +
                "\"" + outcome.preview + "\". Clear it or send it, then try again."
    }

    /**
     * r403: the second look at the composer, read the way a typing answer is read.
     */
    data class Prepared(
        val found: Boolean,
        val counts: String = "",
        val frames: Int = 0,
        val reachableFrames: Int = 0,
        val shadowHosts: Int = 0,
        val error: String = ""
    )

    fun parsePrepared(raw: String?): Prepared {
        val obj = parseJsonObject(raw) ?: return Prepared(found = false)
        return Prepared(
            found = obj.optBoolean("found", false),
            counts = obj.optString("counts", ""),
            frames = obj.optInt("frames", 0),
            reachableFrames = obj.optInt("reachableFrames", 0),
            shadowHosts = obj.optInt("shadowHosts", 0),
            error = obj.optString("error", "")
        )
    }

    /** True when [raw] unwrapped into a JSON object carrying a `found` field. */
    fun isReadablePreparedResponse(raw: String?): Boolean =
        parseJsonObject(raw)?.has("found") == true
}
