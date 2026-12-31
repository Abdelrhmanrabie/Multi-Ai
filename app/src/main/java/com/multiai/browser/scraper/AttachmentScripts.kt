package com.multiai.browser.scraper

import org.json.JSONArray
import org.json.JSONObject

/**
 * r276: the two scripts the attachment rotation needs, in one place.
 *
 * [methodScript] is one delivery method per call - paste, or drop - instead of the old single burst that fired
 * paste, input and drop together and then guessed which one the page had taken. [namesScript] is the check that
 * decides: it reads the file names the page is showing, the way their `attachmentNames`
 * (`MoveChat src/content/injectors/chatgpt.ts:83-94`, MIT) reads them, because an event being accepted proves the
 * event, not the file.
 *
 * The native picker is not here: that path is `onShowFileChooser` on the Android side and it stays where it is.
 */
object AttachmentScripts {

    fun methodScript(
        profile: ScraperProfile,
        fileName: String,
        fileContent: String,
        method: AttachMethod
    ): String {
        if (method == AttachMethod.CHOOSER) {
            return "(function(){ return JSON.stringify({ method: 'chooser', dispatched: false, reason: 'native path' }); })();"
        }
        val selectorsJson = JSONArray(
            profile.inputSelectors.ifEmpty { ScraperProfile.DEFAULT_INPUT_SELECTORS }
        ).toString()
        val quotedName = JSONObject.quote(fileName)
        val quotedContent = JSONObject.quote(fileContent)
        val methodName = JSONObject.quote(if (method == AttachMethod.PASTE) "paste" else "drop")
        val helpers = HandoffInjector.DEEP_DOM_HELPERS_JS

        return """
            (function() {
              try {
                $helpers
                var fileName = $quotedName;
                var content = $quotedContent;
                var method = $methodName;
                var file = new File([content], fileName, { type: 'text/markdown' });
                var dt = new DataTransfer();
                dt.items.add(file);
                var selectors = $selectorsJson;

                if (method === 'paste') {
                  var found = findBestEditableTarget(selectors);
                  var target = found ? found.el : null;
                  if (!target) {
                    return JSON.stringify({ method: method, dispatched: false, reason: 'no editor' });
                  }
                  var pasteDoc = target.ownerDocument || document;
                  var pasteWin = pasteDoc.defaultView || window;
                  var ClipCtor = (pasteWin && pasteWin.ClipboardEvent) || ClipboardEvent;
                  var pasteEvt;
                  try {
                    pasteEvt = new ClipCtor('paste', {
                      bubbles: true, cancelable: true, composed: true, clipboardData: dt
                    });
                  } catch (_) {
                    var EvtCtor = (pasteWin && pasteWin.Event) || Event;
                    pasteEvt = new EvtCtor('paste', { bubbles: true, cancelable: true, composed: true });
                  }
                  try {
                    if (!pasteEvt.clipboardData || !pasteEvt.clipboardData.files || pasteEvt.clipboardData.files.length === 0) {
                      Object.defineProperty(pasteEvt, 'clipboardData', { value: dt });
                    }
                  } catch (_) {}
                  if (typeof target.focus === 'function') target.focus();
                  var notCancelled = target.dispatchEvent(pasteEvt);
                  return JSON.stringify({
                    method: method,
                    dispatched: true,
                    accepted: (!notCancelled) || Boolean(pasteEvt.defaultPrevented)
                  });
                }

                var dropTarget = null;
                var zones = queryAllDeep(document, "[data-testid*='dropzone' i], [class*='dropzone' i], [class*='drop-target' i]");
                if (zones && zones.length > 0) dropTarget = zones[0];
                if (!dropTarget) {
                  var editor = findBestEditableTarget(selectors);
                  if (editor && editor.el) {
                    dropTarget = editor.el.closest('form') || editor.el.parentElement || editor.el;
                  }
                }
                if (!dropTarget) {
                  return JSON.stringify({ method: method, dispatched: false, reason: 'no drop target' });
                }
                var dropDoc = dropTarget.ownerDocument || document;
                var dropWin = dropDoc.defaultView || window;
                var DragCtor = (dropWin && dropWin.DragEvent) || (typeof DragEvent !== 'undefined' ? DragEvent : null);
                var DropEvtCtor = (dropWin && dropWin.Event) || Event;
                var types = ['dragenter', 'dragover', 'drop'];
                for (var t = 0; t < types.length; t++) {
                  var dragEvt;
                  try {
                    dragEvt = DragCtor
                      ? new DragCtor(types[t], { bubbles: true, cancelable: true, composed: true, dataTransfer: dt })
                      : new DropEvtCtor(types[t], { bubbles: true, cancelable: true, composed: true });
                  } catch (_) {
                    dragEvt = new DropEvtCtor(types[t], { bubbles: true, cancelable: true, composed: true });
                  }
                  try {
                    if (!dragEvt.dataTransfer) Object.defineProperty(dragEvt, 'dataTransfer', { value: dt });
                  } catch (_) {}
                  dropTarget.dispatchEvent(dragEvt);
                }
                return JSON.stringify({ method: method, dispatched: true });
              } catch (e) {
                return JSON.stringify({
                  method: 'error',
                  dispatched: false,
                  reason: String(e && e.message ? e.message : e)
                });
              }
            })();
        """.trimIndent()
    }

    /**
     * The check the rotation stops on: the file names the page is showing right now.
     *
     * Read from the page, not from what we dispatched: a paste the page cancelled, a drop it ignored and a picker
     * that closed without an upload look identical from the Android side, and only the name on the page tells them
     * apart from a file that landed.
     */
    fun namesScript(fileName: String): String {
        val quotedName = JSONObject.quote(fileName)
        val helpers = HandoffInjector.DEEP_DOM_HELPERS_JS
        return """
            (function() {
              try {
                $helpers
                var lower = String($quotedName || '').toLowerCase();
                var names = [];
                var checked = false;
                var found = false;

                function note(value) {
                  var text = String(value == null ? '' : value).trim();
                  if (!text) return;
                  if (names.length < 40) names.push(text);
                  var lowerText = text.toLowerCase();
                  if (lower && (lowerText === lower || lowerText.indexOf(lower) !== -1)) found = true;
                }

                var inputs = queryAllDeep(document, "input[type='file']");
                for (var i = 0; i < inputs.length; i++) {
                  checked = true;
                  try {
                    var files = inputs[i].files;
                    if (files) {
                      for (var f = 0; f < files.length; f++) note(files[f].name);
                    }
                  } catch (_) {}
                }

                var chipSelectors = [
                  "[data-testid*='attachment' i]",
                  "[class*='attachment' i]",
                  "[class*='file-chip' i]",
                  "[class*='upload' i]",
                  "[aria-label]",
                  "[title]",
                  "img[alt]"
                ];
                for (var s = 0; s < chipSelectors.length && !found; s++) {
                  var nodes = [];
                  try { nodes = queryAllDeep(document, chipSelectors[s]); } catch (_) { continue; }
                  for (var n = 0; n < nodes.length; n++) {
                    var node = nodes[n];
                    if (!node) continue;
                    var tag = String(node.tagName || '').toLowerCase();
                    if (tag === 'input' || tag === 'script' || tag === 'style') continue;
                    checked = true;
                    if (typeof node.getAttribute === 'function') {
                      note(node.getAttribute('aria-label'));
                      note(node.getAttribute('title'));
                      note(node.getAttribute('alt'));
                    }
                    if (!node.children || node.children.length === 0) {
                      note(node.textContent);
                    }
                    if (found) break;
                  }
                }

                return JSON.stringify({ checked: checked, found: found, names: names });
              } catch (e) {
                return JSON.stringify({
                  checked: false,
                  found: false,
                  names: [],
                  reason: String(e && e.message ? e.message : e)
                });
              }
            })();
        """.trimIndent()
    }
}
