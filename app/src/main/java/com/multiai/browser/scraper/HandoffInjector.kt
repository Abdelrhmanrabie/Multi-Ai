package com.multiai.browser.scraper

import org.json.JSONArray
import org.json.JSONObject

data class PromptInjectionResult(
    val injected: Boolean,
    val matchedSelector: String?,
    val reason: String? = null,
    val contentLength: Int = 0,
    /**
     * How many inject-and-verify attempts this result describes. 1 means the first attempt was
     * believed; 2 means the editor dropped the text once and the retry is what the user is looking at.
     */
    val attempts: Int = 1,
    /**
     * r256: true when the injection refused to type because the composer already held the user's text.
     * This is not a failure of the injection: it is the guard doing its job, and it must not be retried.
     */
    val blockedByDraft: Boolean = false,
    /** A short quote of what the user had already typed, for [ComposerDraftGuard.stopMessage]. */
    val existingPreview: String? = null
)

data class MarkdownAttachResult(
    val attached: Boolean,
    val pasted: Boolean = false,
    val pasteHandled: Boolean = false,
    val inputMatched: Boolean = false,
    val matchedInputCount: Int = 0,
    val hasCompatibleFileInput: Boolean = false,
    val dropped: Boolean = false,
    val reason: String? = null
)

/**
 * Generates framework-aware `evaluateJavascript()` scripts to:
 * 1) Poll whether a target AI web page and its prompt editor are ready (across Shadow DOM and same-origin iframes).
 * 2) Inject the wrapper instruction + compressed `handoff_brief.txt` into `<textarea>`,
 *    `div[contenteditable="true"|"plaintext-only"]`, Quill, Lexical, or ProseMirror editors using
 *    native value setters + `_valueTracker` invalidation, IME composition termination,
 *    `document.execCommand("insertText")`, `DataTransfer` `ClipboardEvent('paste')`, and
 *    Trusted-Types-safe `<p>` paragraph DOM construction — dispatching Shadow-DOM-piercing
 *    (`composed: true`) `input`, `change`, and `keyup` events WITHOUT auto-submitting.
 */
object HandoffInjector {

    const val RAW_MD_AUTO_SUGGEST_CHAR_LIMIT = 12_000

    /**
     * Defaults to OFF (Brief-Only Mode) when transferring to strict-quota providers like Claude
     * or when the raw transcript is >= 12,000 characters. Only auto-suggests ON if under 12,000
     * characters AND targeting non-strict-quota providers.
     */
    fun shouldDefaultAttachRawMd(
        rawTranscriptCharCount: Int,
        isStrictQuotaTarget: Boolean
    ): Boolean {
        if (isStrictQuotaTarget) return false
        return rawTranscriptCharCount in 1 until RAW_MD_AUTO_SUGGEST_CHAR_LIMIT
    }

    /**
     * Returns true when a WebChromeClient file chooser accept-types list can receive a `.md`
     * transcript file (i.e., wildcard, empty, or text/markdown tokens) rather than an image/audio-only
     * media picker.
     */
    fun isFileChooserCompatibleWithMarkdown(acceptTypes: Array<String>?): Boolean {
        if (acceptTypes == null) return true
        val tokens = acceptTypes
            .flatMap { it.split(',') }
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return true
        return tokens.any { token ->
            token == "*/*" ||
                token == "text/*" ||
                token == "text/markdown" ||
                token == "text/x-markdown" ||
                token == "text/plain" ||
                token == ".md" ||
                token == ".markdown" ||
                token == ".txt"
        }
    }

    private val MARKDOWN_LINK_REGEX = Regex("\\[([^\\]]+)]\\((?:https?|content)://[^)\\s]+\\)")
    private val RAW_EXTERNAL_URL_REGEX = Regex("(?:https?|content)://[^\\s)>\"'`]+")
    private val FENCED_CODE_REGEX = Regex("(`{3,})[a-zA-Z0-9_+.-]*\\s*\\n[\\s\\S]*?\\n?\\1")

    /**
     * Removes external links from the prose of the brief so the receiving model does not fetch the
     * source conversation. Fenced code blocks are copied through byte for byte: a brief that
     * claims to preserve code verbatim must not lose the URL inside a `curl` command.
     */
    fun stripExternalLinks(text: String): String {
        if (text.isEmpty()) return text
        val out = StringBuilder(text.length)
        var cursor = 0
        for (match in FENCED_CODE_REGEX.findAll(text)) {
            out.append(sanitizeProseSegment(text.substring(cursor, match.range.first)))
            out.append(match.value)
            cursor = match.range.last + 1
        }
        out.append(sanitizeProseSegment(text.substring(cursor)))
        return out.toString().trim()
    }

    private fun sanitizeProseSegment(segment: String): String {
        if (segment.isEmpty()) return segment
        return segment
            .replace(MARKDOWN_LINK_REGEX) { match -> match.groupValues[1] }
            .replace(RAW_EXTERNAL_URL_REGEX, "")
            .replace(Regex("\\(\\s*\\)"), "")
            .replace(Regex("[ \\t]{2,}"), " ")
            .replace(Regex(" \\n"), "\n")
    }

    fun buildTransferPrompt(
        handoffBriefContent: String,
        sourceProviderLabel: String,
        rawTranscriptFileName: String,
        attachRawMd: Boolean = false
    ): String {
        val cleanBrief = stripExternalLinks(handoffBriefContent)
        return buildString {
            appendLine("I am continuing an engineering conversation transferred from $sourceProviderLabel because the session hit a usage limit or required cross-model handoff.")
            if (attachRawMd) {
                appendLine("Below is the Self-Sufficient State Snapshot brief alongside the attached raw transcript file `$rawTranscriptFileName`. Review all 5 sections carefully and await my next instruction:")
            } else {
                appendLine("Below is the Self-Sufficient State Snapshot handoff brief (Brief-Only Mode to preserve your quota; raw `.md` omitted because active code, file paths, schemas, and constraints are preserved verbatim). Review all 5 sections and await my next instruction:")
            }
            appendLine()
            append(cleanBrief)
        }.trimEnd()
    }

    internal const val DEEP_DOM_HELPERS_JS = """
                function queryAllDeep(root, selector) {
                  var out = [];
                  if (!root) return out;
                  function pushUnique(el) {
                    if (el && out.indexOf(el) === -1) out.push(el);
                  }
                  try {
                    if (typeof root.querySelectorAll === 'function') {
                      var direct = root.querySelectorAll(selector);
                      for (var i = 0; i < direct.length; i++) pushUnique(direct[i]);
                      if (out.length === 0 && typeof root.querySelector === 'function') {
                        pushUnique(root.querySelector(selector));
                      }
                      var all = root.querySelectorAll('*');
                      for (var j = 0; j < all.length; j++) {
                        var node = all[j];
                        if (!node) continue;
                        if (node.shadowRoot) {
                          var nestedShadow = queryAllDeep(node.shadowRoot, selector);
                          for (var k = 0; k < nestedShadow.length; k++) pushUnique(nestedShadow[k]);
                        }
                        if (node.tagName && String(node.tagName).toLowerCase() === 'iframe') {
                          try {
                            var frameDoc = node.contentDocument || (node.contentWindow && node.contentWindow.document);
                            if (frameDoc) {
                              var nestedFrame = queryAllDeep(frameDoc, selector);
                              for (var f = 0; f < nestedFrame.length; f++) pushUnique(nestedFrame[f]);
                            }
                          } catch (_) {}
                        }
                      }
                    } else if (typeof root.querySelector === 'function') {
                      pushUnique(root.querySelector(selector));
                    }
                  } catch (_) {
                    if (typeof root.querySelector === 'function') {
                      try { pushUnique(root.querySelector(selector)); } catch (_2) {}
                    }
                  }
                  return out;
                }
                function isVisibleEditable(el) {
                  if (!el || el.disabled || el.readOnly) return false;
                  if (typeof el.getAttribute === 'function') {
                    if (el.getAttribute('aria-hidden') === 'true') return false;
                    if (el.getAttribute('aria-disabled') === 'true') return false;
                  }
                  if (typeof el.hasAttribute === 'function' && (el.hasAttribute('hidden') || el.hasAttribute('inert'))) {
                    return false;
                  }
                  if (typeof el.closest === 'function') {
                    try {
                      if (el.closest('[aria-hidden="true"], [hidden], [inert]')) return false;
                    } catch (_) {}
                  }
                  var targetDoc = el.ownerDocument || (typeof document !== 'undefined' ? document : null);
                  var targetWin = targetDoc && targetDoc.defaultView ? targetDoc.defaultView : (typeof window !== 'undefined' ? window : null);
                  if (targetWin && typeof targetWin.getComputedStyle === 'function') {
                    try {
                      var style = targetWin.getComputedStyle(el);
                      if (style && (style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0')) {
                        return false;
                      }
                    } catch (_) {}
                  }
                  if (typeof el.getBoundingClientRect === 'function') {
                    var rect = el.getBoundingClientRect();
                    if (rect && (rect.width > 0 || rect.height > 0)) return true;
                  }
                  if (typeof el.offsetParent !== 'undefined' && el.offsetParent !== null) return true;
                  return typeof el.offsetParent === 'undefined' && typeof el.getBoundingClientRect !== 'function';
                }
                function findBestEditableTarget(selectors) {
                  var rootDoc = typeof document !== 'undefined' ? document : null;
                  if (!rootDoc) return null;
                  for (var pass = 0; pass < 2; pass++) {
                    for (var i = 0; i < selectors.length; i++) {
                      var matches = queryAllDeep(rootDoc, selectors[i]);
                      for (var j = 0; j < matches.length; j++) {
                        var el = matches[j];
                        if (!el || el.disabled || el.readOnly) continue;
                        if (typeof el.getAttribute === 'function' && el.getAttribute('aria-disabled') === 'true') continue;
                        if (pass === 0 && !isVisibleEditable(el)) continue;
                        return { el: el, selector: selectors[i] };
                      }
                    }
                  }
                  return null;
                }
                function isCompatibleFileInput(fileInput) {
                  if (!fileInput || fileInput.disabled) return false;
                  var accept = typeof fileInput.getAttribute === 'function'
                    ? (fileInput.getAttribute('accept') || '')
                    : (fileInput.accept || '');
                  var cleaned = String(accept).trim().toLowerCase();
                  if (!cleaned) return true;
                  var tokens = cleaned.split(',');
                  for (var i = 0; i < tokens.length; i++) {
                    var t = tokens[i].trim();
                    if (!t) continue;
                    if (t === '*/*' || t === 'text/*' || t === 'text/markdown' || t === 'text/x-markdown' || t === 'text/plain' || t === '.md' || t === '.markdown' || t === '.txt') {
                      return true;
                    }
                  }
                  return false;
                }
    """



    fun buildAttachMarkdownFileScript(
        profile: ScraperProfile,
        fileName: String,
        fileContent: String
    ): String {
        val selectorsJson = JSONArray(
            profile.inputSelectors.ifEmpty { ScraperProfile.DEFAULT_INPUT_SELECTORS }
        ).toString()
        val fileSelector = JSONObject.quote(profile.fileInputSelector ?: "input[type='file']")
        val quotedName = JSONObject.quote(fileName)
        val quotedContent = JSONObject.quote(fileContent)

        return """
            (function() {
              try {
                $DEEP_DOM_HELPERS_JS
                var content = $quotedContent;
                var fileName = $quotedName;
                var file = new File([content], fileName, { type: 'text/markdown' });
                var dt = new DataTransfer();
                dt.items.add(file);

                var selectors = $selectorsJson;
                var found = findBestEditableTarget(selectors);
                var target = found ? found.el : null;
                var targetDoc = (target && target.ownerDocument) || document;
                var targetWin = (targetDoc && targetDoc.defaultView) || window;

                var pasted = false;
                var pasteHandled = false;
                if (target) {
                  if (typeof target.focus === 'function') target.focus();
                  var pasteEvt;
                  try {
                    var ClipCtor = (targetWin && targetWin.ClipboardEvent) || ClipboardEvent;
                    pasteEvt = new ClipCtor('paste', {
                      bubbles: true,
                      cancelable: true,
                      composed: true,
                      clipboardData: dt
                    });
                  } catch (_) {
                    var EvtCtor = (targetWin && targetWin.Event) || Event;
                    pasteEvt = new EvtCtor('paste', { bubbles: true, cancelable: true, composed: true });
                  }
                  try {
                    if (!pasteEvt.clipboardData || !pasteEvt.clipboardData.files || pasteEvt.clipboardData.files.length === 0) {
                      Object.defineProperty(pasteEvt, 'clipboardData', { value: dt });
                    }
                  } catch (_) {}
                  var pasteNotCancelled = target.dispatchEvent(pasteEvt);
                  pasted = true;
                  pasteHandled = (!pasteNotCancelled) || Boolean(pasteEvt.defaultPrevented);
                }

                var inputMatched = false;
                var filesVerified = false;
                var chipVerified = false;
                var matchedInputCount = 0;
                var seenInputs = [];
                var candidateInputs = [];
                var fileSelList = [$fileSelector, "input[type='file']"];
                for (var s = 0; s < fileSelList.length; s++) {
                  if (!fileSelList[s]) continue;
                  var matchedInputs = queryAllDeep(document, fileSelList[s]);
                  for (var j = 0; j < matchedInputs.length; j++) {
                    var candidate = matchedInputs[j];
                    if (candidate && seenInputs.indexOf(candidate) === -1) {
                      seenInputs.push(candidate);
                      candidateInputs.push(candidate);
                    }
                  }
                }

                var compatibleInputs = [];
                for (var c = 0; c < candidateInputs.length; c++) {
                  if (isCompatibleFileInput(candidateInputs[c])) {
                    compatibleInputs.push(candidateInputs[c]);
                  }
                }
                var targetInputs = compatibleInputs;

                for (var k = 0; k < targetInputs.length; k++) {
                  var fileInput = targetInputs[k];
                  if (fileInput.disabled) continue;
                  var inputDoc = fileInput.ownerDocument || document;
                  var inputWin = (inputDoc && inputDoc.defaultView) || window;
                  var InputEvtCtor = (inputWin && inputWin.Event) || Event;
                  var nativeFilesSetter = null;
                  try {
                    var proto = (inputWin && inputWin.HTMLInputElement && inputWin.HTMLInputElement.prototype) || window.HTMLInputElement.prototype;
                    var desc = Object.getOwnPropertyDescriptor(proto, 'files');
                    if (desc && typeof desc.set === 'function') nativeFilesSetter = desc.set;
                  } catch (_) {}

                  try {
                    if (nativeFilesSetter) {
                      nativeFilesSetter.call(fileInput, dt.files);
                    } else {
                      fileInput.files = dt.files;
                    }
                    fileInput.dispatchEvent(new InputEvtCtor('input', { bubbles: true, composed: true }));
                    fileInput.dispatchEvent(new InputEvtCtor('change', { bubbles: true, composed: true }));
                    inputMatched = true;
                    matchedInputCount += 1;
                  } catch (_) {
                    try {
                      fileInput.files = dt.files;
                      fileInput.dispatchEvent(new InputEvtCtor('input', { bubbles: true, composed: true }));
                      fileInput.dispatchEvent(new InputEvtCtor('change', { bubbles: true, composed: true }));
                      inputMatched = true;
                      matchedInputCount += 1;
                    } catch (_2) {}
                  }
                }

                // Verify the file actually landed on an input, rather than assuming it did.
                for (var v = 0; v < targetInputs.length; v++) {
                  try {
                    var appliedFiles = targetInputs[v].files;
                    if (appliedFiles && appliedFiles.length > 0 && String(appliedFiles[0].name) === fileName) {
                      filesVerified = true;
                      break;
                    }
                  } catch (_) {}
                }

                // A paste or drop path has no file input to read, so look for the attachment chip
                // the page renders when it accepts the file.
                if (!filesVerified) {
                  var chipSelectors = [
                    "[data-testid*='attachment' i]",
                    "[class*='attachment' i]",
                    "[class*='file-chip' i]"
                  ];
                  var wantedName = String(fileName || '').toLowerCase();
                  for (var cs = 0; cs < chipSelectors.length && !chipVerified; cs++) {
                    var chipNodes = [];
                    try { chipNodes = document.querySelectorAll(chipSelectors[cs]); } catch (_) { continue; }
                    for (var cn = 0; cn < chipNodes.length; cn++) {
                      var chipNode = chipNodes[cn];
                      if (!chipNode) continue;
                      var chipAria = (typeof chipNode.getAttribute === 'function') ? (chipNode.getAttribute('aria-label') || '') : '';
                      var chipText = String((chipNode.innerText || chipNode.textContent || '') + ' ' + chipAria).toLowerCase();
                      if (wantedName && chipText.indexOf(wantedName) !== -1) {
                        chipVerified = true;
                        break;
                      }
                    }
                  }
                }

                var dropped = false;
                if (!pasteHandled && !inputMatched) {
                  var dropCandidates = queryAllDeep(document, "[data-testid*='dropzone' i], [class*='dropzone' i], form, main");
                  var dropTarget = dropCandidates.length > 0 ? dropCandidates[0] : null;
                  if (dropTarget) {
                    var dropDoc = dropTarget.ownerDocument || document;
                    var dropWin = (dropDoc && dropDoc.defaultView) || window;
                    var DragCtor = (dropWin && dropWin.DragEvent) || (typeof DragEvent !== 'undefined' ? DragEvent : null);
                    var DropEvtCtor = (dropWin && dropWin.Event) || Event;
                    var dropTypes = ['dragenter', 'dragover', 'drop'];
                    for (var d = 0; d < dropTypes.length; d++) {
                      var dragEvt;
                      try {
                        dragEvt = DragCtor
                          ? new DragCtor(dropTypes[d], {
                              bubbles: true,
                              cancelable: true,
                              composed: true,
                              dataTransfer: dt
                            })
                          : new DropEvtCtor(dropTypes[d], { bubbles: true, cancelable: true, composed: true });
                      } catch (_) {
                        dragEvt = new DropEvtCtor(dropTypes[d], { bubbles: true, cancelable: true, composed: true });
                      }
                      try {
                        if (!dragEvt.dataTransfer) {
                          Object.defineProperty(dragEvt, 'dataTransfer', { value: dt });
                        }
                      } catch (_) {}
                      dropTarget.dispatchEvent(dragEvt);
                    }
                    dropped = true;
                  }
                }

                return JSON.stringify({
                  attached: Boolean(pasteHandled || filesVerified || chipVerified),
                  verified: Boolean(pasteHandled || filesVerified || chipVerified),
                  chipVerified: chipVerified,
                  pasted: pasted,
                  pasteHandled: pasteHandled,
                  inputMatched: inputMatched,
                  matchedInputCount: matchedInputCount,
                  hasCompatibleFileInput: compatibleInputs.length > 0,
                  dropped: dropped
                });
              } catch (e) {
                return JSON.stringify({
                  attached: false,
                  pasted: false,
                  pasteHandled: false,
                  inputMatched: false,
                  matchedInputCount: 0,
                  hasCompatibleFileInput: false,
                  dropped: false,
                  reason: String(e && e.message ? e.message : e)
                });
              }
            })();
        """.trimIndent()
    }

    fun buildClickFileInputScript(profile: ScraperProfile): String {
        val fileSelector = JSONObject.quote(profile.fileInputSelector ?: "input[type='file']")
        return """
            (function() {
              try {
                $DEEP_DOM_HELPERS_JS
                var inputs = queryAllDeep(document, $fileSelector);
                if (inputs.length === 0) inputs = queryAllDeep(document, "input[type='file']");
                var chosen = null;
                for (var i = 0; i < inputs.length; i++) {
                  if (isCompatibleFileInput(inputs[i])) {
                    chosen = inputs[i];
                    break;
                  }
                }
                if (chosen) {
                  chosen.click();
                  return JSON.stringify({ clicked: true, via: 'input' });
                }
                var btns = queryAllDeep(document, "button[aria-label*='Attach' i], button[aria-label*='Upload' i], button[aria-label*='Add' i], button[data-testid*='attach' i], button[data-testid*='upload' i]");
                for (var b = 0; b < btns.length; b++) {
                  var attachBtn = btns[b];
                  if (attachBtn && !attachBtn.disabled && isVisibleEditable(attachBtn)) {
                    attachBtn.click();
                    return JSON.stringify({ clicked: true, via: 'button' });
                  }
                }
                return JSON.stringify({ clicked: false, reason: 'No file input found on page' });
              } catch (e) {
                return JSON.stringify({ clicked: false, reason: String(e && e.message ? e.message : e) });
              }
            })();
        """.trimIndent()
    }

    fun buildReadyCheckScript(profile: ScraperProfile): String {
        val selectorsJson = JSONArray(
            profile.inputSelectors.ifEmpty { ScraperProfile.DEFAULT_INPUT_SELECTORS }
        ).toString()

        return """
            (function() {
              try {
                if (document.readyState !== 'interactive' && document.readyState !== 'complete') {
                  return JSON.stringify({ ready: false, selector: null });
                }
                $DEEP_DOM_HELPERS_JS
                var selectors = $selectorsJson;
                var found = findBestEditableTarget(selectors);
                if (found && found.el) {
                  var el = found.el;
                  var tag = (el.tagName || '').toLowerCase();
                  var isStreaming = Boolean(
                    queryAllDeep(document, "[data-is-streaming='true'], button[data-testid='stop-button']").length > 0
                  );
                  return JSON.stringify({
                    ready: true,
                    selector: found.selector,
                    tag: tag,
                    isContentEditable: Boolean(el.isContentEditable),
                    isStreaming: isStreaming
                  });
                }
                return JSON.stringify({ ready: false, selector: null });
              } catch (e) {
                return JSON.stringify({ ready: false, selector: null });
              }
            })();
        """.trimIndent()
    }

    fun buildInjectPromptScript(
        profile: ScraperProfile,
        promptText: String,
        /**
         * r351: when true, an input that already holds text keeps it and gets the prompt after it, separated by
         * [com.multiai.browser.data.settings.PromptInsertion.SEPARATOR]. Off is the handoff's behaviour - the
         * brief replaces whatever was in the box - so every existing caller is unchanged.
         */
        appendIfNotEmpty: Boolean = false
    ): String {
        val selectorsJson = JSONArray(
            profile.inputSelectors.ifEmpty { ScraperProfile.DEFAULT_INPUT_SELECTORS }
        ).toString()
        val quotedPrompt = JSONObject.quote(promptText)
        val quotedSeparator = JSONObject.quote(
            com.multiai.browser.data.settings.PromptInsertion.SEPARATOR
        )

        return """
            (function() {
              try {
                $DEEP_DOM_HELPERS_JS
                var selectors = $selectorsJson;
                var prompt = $quotedPrompt;
                var appendIfNotEmpty = $appendIfNotEmpty;
                var separator = $quotedSeparator;
                var found = findBestEditableTarget(selectors);
                var target = found ? found.el : null;
                var matchedSelector = found ? found.selector : null;

                if (!target) {
                  return JSON.stringify({
                    injected: false,
                    matchedSelector: null,
                    reason: 'No matching prompt input element found'
                  });
                }

                // r351: a box that already holds text keeps it. The composition is the same rule as
                // PromptInsertion.textFor, and the separator comes from that object rather than from a second
                // literal here.
                if (appendIfNotEmpty) {
                  var currentText = readEditorTextForVerify(target);
                  if (currentText && currentText.trim()) {
                    prompt = currentText.replace(/\s+$/, '') + separator + prompt;
                  }
                }

                // r256: the draft guard. Read the composer before touching it, and refuse to type over
                // text this app did not write. The stamp is two attributes set at the same moment as our
                // own text: the owner token and the length we wrote. See ComposerDraftGuard for the rule
                // and for the hole this leaves (an edit that keeps the length).
                var OWNER_ATTR = 'data-multiai-owner';
                var LEN_ATTR = 'data-multiai-written-len';
                var OWNER_TOKEN = 'multiai';

                function readComposerNow(el) {
                  if (!el) return '';
                  var t = (el.tagName || '').toLowerCase();
                  var raw = (t === 'textarea' || t === 'input')
                    ? (typeof el.value === 'string' ? el.value : '')
                    : (el.innerText || el.textContent || '');
                  return String(raw || '').replace(/\u200B/g, '').replace(/\r\n/g, '\n').trim();
                }

                var existingText = readComposerNow(target);
                var ownerToken = null;
                var writtenLen = -1;
                try {
                  ownerToken = target.getAttribute ? target.getAttribute(OWNER_ATTR) : null;
                  var rawLen = target.getAttribute ? target.getAttribute(LEN_ATTR) : null;
                  writtenLen = rawLen === null || rawLen === undefined ? -1 : parseInt(rawLen, 10);
                  if (isNaN(writtenLen)) writtenLen = -1;
                } catch (_) { ownerToken = null; writtenLen = -1; }

                var draftVerdict = 'empty';
                if (existingText) {
                  draftVerdict = (ownerToken === OWNER_TOKEN && writtenLen === existingText.length)
                    ? 'ours'
                    : 'user';
                  // r398: the box holding exactly the text this call is about to type is our own leftover - a
                  // previous attempt typed it and the send did not happen. The owner token does not survive that:
                  // a second attempt carries a new token, so the guard read our own text as a stranger's and
                  // refused, which locked the feature out until the person cleared the box by hand. Refusing is
                  // for text that is genuinely someone else's, and this is the one case where it is provably not.
                  if (draftVerdict === 'user' && !appendIfNotEmpty && existingText.trim() === prompt.trim()) {
                    draftVerdict = 'ours';
                  }
                }

                // r351: the guard exists so this app never types over someone's draft. Append mode is the one
                // caller whose whole purpose is to keep that draft and add to it, so a 'user' verdict does not
                // stop it - the text stays, and the prompt goes after it.
                if (draftVerdict === 'user' && !appendIfNotEmpty) {
                  // Stop before focus, before the composition reset, before anything that could disturb
                  // what he is in the middle of writing.
                  return JSON.stringify({
                    injected: false,
                    verified: false,
                    blockedByDraft: true,
                    matchedSelector: matchedSelector,
                    contentLength: 0,
                    existingLength: existingText.length,
                    existingPreview: existingText.slice(0, 80),
                    reason: 'Composer already holds text this app did not type'
                  });
                }

                var targetDoc = target.ownerDocument || document;
                var targetWin = (targetDoc && targetDoc.defaultView) || window;
                var EvtCtor = (targetWin && targetWin.Event) || Event;
                var InputEvtCtor = (targetWin && targetWin.InputEvent) || (typeof InputEvent !== 'undefined' ? InputEvent : EvtCtor);
                var KeyEvtCtor = (targetWin && targetWin.KeyboardEvent) || (typeof KeyboardEvent !== 'undefined' ? KeyboardEvent : EvtCtor);

                if (typeof target.focus === 'function') {
                  try { target.focus({ preventScroll: false }); } catch (_) { target.focus(); }
                }
                if (typeof target.scrollIntoView === 'function') {
                  try { target.scrollIntoView({ block: 'nearest', inline: 'nearest' }); } catch (_) {}
                }

                // Clear any active Android IME composition state so frameworks accept programmatic input cleanly
                try {
                  var CompCtor = (targetWin && targetWin.CompositionEvent) || (typeof CompositionEvent !== 'undefined' ? CompositionEvent : null);
                  if (CompCtor) {
                    target.dispatchEvent(new CompCtor('compositionend', { bubbles: true, composed: true, data: '' }));
                  }
                } catch (_) {}

                var tag = (target.tagName || '').toLowerCase();

                function normalizeComparable(raw) {
                  return String(raw || '')
                    .replace(/\u200B/g, '')
                    .replace(/\r\n/g, '\n')
                    .trim();
                }

                function readEditorTextForVerify(el) {
                  if (!el) return '';
                  var tag = (el.tagName || '').toLowerCase();
                  if (tag === 'textarea' || tag === 'input') {
                    return typeof el.value === 'string' ? el.value : '';
                  }
                  return el.innerText || el.textContent || '';
                }

                function didApplyPrompt(el, expectedPrompt) {
                  var expected = normalizeComparable(expectedPrompt);
                  if (!expected) return false;
                  var actual = normalizeComparable(readEditorTextForVerify(el));
                  if (!actual) return false;
                  if (actual === expected) return true;
                  var head = expected.slice(0, Math.min(24, expected.length));
                  return actual.indexOf(head) !== -1 && actual.length >= Math.floor(expected.length * 0.6);
                }

                if (tag === 'textarea' || tag === 'input') {
                  var prevValue = typeof target.value === 'string' ? target.value : '';
                  var proto = tag === 'textarea'
                    ? ((targetWin && targetWin.HTMLTextAreaElement && targetWin.HTMLTextAreaElement.prototype) || window.HTMLTextAreaElement.prototype)
                    : ((targetWin && targetWin.HTMLInputElement && targetWin.HTMLInputElement.prototype) || window.HTMLInputElement.prototype);
                  var descriptor = proto ? Object.getOwnPropertyDescriptor(proto, 'value') : null;
                  if (descriptor && typeof descriptor.set === 'function') {
                    descriptor.set.call(target, prompt);
                  } else {
                    target.value = prompt;
                  }
                  if (target._valueTracker && typeof target._valueTracker.setValue === 'function') {
                    try {
                      target._valueTracker.setValue(prevValue === prompt ? (prompt ? '' : ' ') : prevValue);
                    } catch (_) {}
                  }
                  if (typeof target.setSelectionRange === 'function') {
                    try { target.setSelectionRange(prompt.length, prompt.length); } catch (_) {}
                  }
                } else {
                  // ContentEditable / ProseMirror / TipTap / Quill / Lexical handling
                  var selection = targetWin && typeof targetWin.getSelection === 'function'
                    ? targetWin.getSelection()
                    : (typeof window.getSelection === 'function' ? window.getSelection() : null);

                  function selectTargetContents() {
                    if (!selection || !targetDoc || typeof targetDoc.createRange !== 'function') return;
                    try {
                      var range = targetDoc.createRange();
                      range.selectNodeContents(target);
                      selection.removeAllRanges();
                      selection.addRange(range);
                    } catch (_) {}
                  }

                  selectTargetContents();

                  try {
                    target.dispatchEvent(new InputEvtCtor('beforeinput', {
                      bubbles: true,
                      cancelable: true,
                      composed: true,
                      inputType: 'insertText',
                      data: prompt,
                      isComposing: false
                    }));
                  } catch (_) {}

                  var applied = false;
                  try {
                    if (targetDoc && typeof targetDoc.execCommand === 'function') {
                      targetDoc.execCommand('selectAll', false, null);
                      var execOk = targetDoc.execCommand('insertText', false, prompt);
                      applied = Boolean(execOk) && didApplyPrompt(target, prompt);
                    }
                  } catch (_) {
                    applied = false;
                  }

                  if (!applied) {
                    selectTargetContents();
                    try {
                      var DataTransferCtor = (targetWin && targetWin.DataTransfer) || (typeof DataTransfer !== 'undefined' ? DataTransfer : null);
                      var ClipboardEventCtor = (targetWin && targetWin.ClipboardEvent) || (typeof ClipboardEvent !== 'undefined' ? ClipboardEvent : null);
                      if (DataTransferCtor) {
                        var dt = new DataTransferCtor();
                        dt.setData('text/plain', prompt);
                        var pasteEvt = ClipboardEventCtor
                          ? new ClipboardEventCtor('paste', { bubbles: true, cancelable: true, composed: true, clipboardData: dt })
                          : new EvtCtor('paste', { bubbles: true, cancelable: true, composed: true });
                        if (!pasteEvt.clipboardData) {
                          Object.defineProperty(pasteEvt, 'clipboardData', { value: dt });
                        }
                        target.dispatchEvent(pasteEvt);
                        applied = didApplyPrompt(target, prompt);
                      }
                    } catch (_) {}
                  }

                  function applyTrustedParagraphDom(docRef, elRef, textVal) {
                    if (elRef.classList && elRef.classList.contains('ql-editor')) {
                      try { elRef.classList.remove('ql-blank'); } catch (_) {}
                    }
                    while (elRef.firstChild) {
                      elRef.removeChild(elRef.firstChild);
                    }
                    var lines = String(textVal || '').split('\n');
                    for (var li = 0; li < lines.length; li++) {
                      var p = docRef.createElement('p');
                      if (lines[li].length === 0) {
                        p.appendChild(docRef.createElement('br'));
                      } else {
                        p.appendChild(docRef.createTextNode(lines[li]));
                      }
                      elRef.appendChild(p);
                    }
                  }

                  if (!applied) {
                    if (targetDoc && typeof targetDoc.createElement === 'function' && typeof targetDoc.createTextNode === 'function') {
                      try {
                        applyTrustedParagraphDom(targetDoc, target, prompt);
                        applied = true;
                      } catch (_) {
                        target.textContent = prompt;
                      }
                    } else {
                      target.textContent = prompt;
                    }
                  }

                  if (selection && targetDoc && typeof targetDoc.createRange === 'function') {
                    try {
                      var endRange = targetDoc.createRange();
                      endRange.selectNodeContents(target);
                      endRange.collapse(false);
                      selection.removeAllRanges();
                      selection.addRange(endRange);
                    } catch (_) {}
                  }
                }

                try {
                  target.scrollTop = target.scrollHeight;
                } catch (_) {}

                try {
                  target.dispatchEvent(new InputEvtCtor('input', {
                    bubbles: true,
                    cancelable: false,
                    composed: true,
                    inputType: 'insertText',
                    data: prompt,
                    isComposing: false
                  }));
                } catch (_) {
                  target.dispatchEvent(new EvtCtor('input', { bubbles: true, composed: true }));
                }
                target.dispatchEvent(new EvtCtor('change', { bubbles: true, composed: true }));
                target.dispatchEvent(new KeyEvtCtor('keyup', {
                  bubbles: true,
                  composed: true,
                  key: ' ',
                  code: 'Space'
                }));

                // r256: stamp what we wrote, so a later injection can tell our text from his.
                try {
                  if (typeof target.setAttribute === 'function') {
                    target.setAttribute(OWNER_ATTR, OWNER_TOKEN);
                    target.setAttribute(LEN_ATTR, String(normalizeComparable(readEditorTextForVerify(target)).length));
                  }
                } catch (_) {}

                // Report only what was measured in the page, never what was attempted.
                var verified = didApplyPrompt(target, prompt);
                return JSON.stringify({
                  injected: verified,
                  verified: verified,
                  matchedSelector: matchedSelector,
                  contentLength: prompt.length,
                  measuredLength: normalizeComparable(readEditorTextForVerify(target)).length,
                  reason: verified ? null : 'Prompt text was not found in the editor after injection'
                });
              } catch (err) {
                return JSON.stringify({
                  injected: false,
                  matchedSelector: null,
                  contentLength: 0,
                  reason: String(err && err.message ? err.message : err)
                });
              }
            })();
        """.trimIndent()
    }

    /**
     * Re-reads the prompt editor and reports whether the injected text is really there.
     * The injector's own result can be too early for React/ProseMirror editors, which apply
     * the value a tick after the event, so the caller runs this once more before reporting.
     */
    fun buildVerifyPromptScript(profile: ScraperProfile, promptText: String): String {
        val selectorsJson = JSONArray(
            profile.inputSelectors.ifEmpty { ScraperProfile.DEFAULT_INPUT_SELECTORS }
        ).toString()
        val quotedPrompt = JSONObject.quote(promptText)

        return """
            (function() {
              try {
                $DEEP_DOM_HELPERS_JS
                var selectors = $selectorsJson;
                var expected = String($quotedPrompt || '').replace(/\u200B/g, '').replace(/\r\n/g, '\n').trim();
                var found = findBestEditableTarget(selectors);
                if (!found || !found.el) {
                  return JSON.stringify({ present: false, measuredLength: 0, selector: null, reason: 'No prompt editor found' });
                }
                var el = found.el;
                var tag = (el.tagName || '').toLowerCase();
                var raw = (tag === 'textarea' || tag === 'input')
                  ? (typeof el.value === 'string' ? el.value : '')
                  : (el.innerText || el.textContent || '');
                var actual = String(raw || '').replace(/\u200B/g, '').replace(/\r\n/g, '\n').trim();
                if (!expected) {
                  return JSON.stringify({ present: false, measuredLength: actual.length, expectedLength: 0, selector: found.selector, reason: 'Empty prompt' });
                }
                var present = actual === expected;
                if (!present && actual) {
                  var head = expected.slice(0, Math.min(24, expected.length));
                  present = actual.indexOf(head) !== -1 && actual.length >= Math.floor(expected.length * 0.6);
                }
                return JSON.stringify({
                  present: present,
                  measuredLength: actual.length,
                  expectedLength: expected.length,
                  selector: found.selector
                });
              } catch (e) {
                return JSON.stringify({ present: false, measuredLength: 0, selector: null, reason: String(e && e.message ? e.message : e) });
              }
            })();
        """.trimIndent()
    }

    data class PromptVerifyResult(
        val present: Boolean,
        val measuredLength: Int,
        val expectedLength: Int,
        val selector: String?
    )

    /** Returns null when the page could not be inspected, so callers keep their previous result. */
    fun parseVerifyPromptResult(rawEvalResult: String?): PromptVerifyResult? {
        val unwrapped = unwrapEvaluateJavascriptJson(rawEvalResult) ?: return null
        return try {
            val obj = JSONObject(unwrapped)
            if (!obj.has("present")) return null
            PromptVerifyResult(
                present = obj.optBoolean("present", false),
                measuredLength = obj.optInt("measuredLength", 0),
                expectedLength = obj.optInt("expectedLength", 0),
                selector = obj.optString("selector").takeIf { it.isNotBlank() && it != "null" }
            )
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Looks for evidence that an attached file reached the page: the file sitting on a file
     * input, or its name visible on an attachment chip. `checked` says whether the page had
     * anything to inspect at all, so an inconclusive answer is not treated as a failure.
     */
    fun buildVerifyAttachmentScript(fileName: String): String {
        val quotedName = JSONObject.quote(fileName)
        return """
            (function() {
              try {
                var fileName = $quotedName;
                var lowerName = String(fileName || '').toLowerCase();
                var checked = false;
                var evidence = false;

                var inputs = document.querySelectorAll("input[type='file']");
                for (var i = 0; i < inputs.length; i++) {
                  var input = inputs[i];
                  if (!input) continue;
                  checked = true;
                  try {
                    if (input.files && input.files.length > 0) {
                      for (var f = 0; f < input.files.length; f++) {
                        var name = String(input.files[f].name || '').toLowerCase();
                        if (!lowerName || name === lowerName) { evidence = true; break; }
                      }
                    }
                  } catch (_) {}
                  if (evidence) break;
                }

                if (!evidence) {
                  var chipSelectors = [
                    "[data-testid*='attachment' i]",
                    "[class*='attachment' i]",
                    "[class*='file-chip' i]",
                    "[class*='upload' i]"
                  ];
                  for (var s = 0; s < chipSelectors.length && !evidence; s++) {
                    var chips = [];
                    try { chips = document.querySelectorAll(chipSelectors[s]); } catch (_) { continue; }
                    for (var c = 0; c < chips.length; c++) {
                      var chip = chips[c];
                      if (!chip) continue;
                      checked = true;
                      var ariaLabel = (typeof chip.getAttribute === 'function') ? (chip.getAttribute('aria-label') || '') : '';
                      var text = String((chip.innerText || chip.textContent || '') + ' ' + ariaLabel).toLowerCase();
                      if (lowerName && text.indexOf(lowerName) !== -1) { evidence = true; break; }
                    }
                  }
                }

                return JSON.stringify({ evidence: evidence, checked: checked, fileName: fileName });
              } catch (e) {
                return JSON.stringify({ evidence: false, checked: false, reason: String(e && e.message ? e.message : e) });
              }
            })();
        """.trimIndent()
    }

    fun parseReadyCheckResult(rawEvalResult: String?): Boolean {
        val unwrapped = unwrapEvaluateJavascriptJson(rawEvalResult) ?: return false
        return try {
            JSONObject(unwrapped).optBoolean("ready", false)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Whether a failed read-back is worth one more attempt.
     *
     * A rich editor (ProseMirror, Lexical, TipTap) can accept the events and then drop the text when
     * its own state settles. That failure is transient and a second injection fixes it; a page that
     * refuses twice will refuse a third time. So the rule is exactly one retry, decided here rather
     * than inline at the call site, because a retry loop that is not bounded is how an injection hangs
     * with the user watching a spinner.
     */
    fun shouldRetryInjection(
        attempt: Int,
        verified: Boolean,
        blockedByDraft: Boolean = false
    ): Boolean =
        !verified && !blockedByDraft && attempt < MAX_INJECTION_ATTEMPTS

    /**
     * The failure line the user sees. It says what was measured, against what, and after how many
     * attempts, so "injection failed" is never the whole message.
     */
    fun injectionFailureReason(measuredLength: Int, expectedLength: Int, attempts: Int): String =
        "measured $measuredLength of $expectedLength characters in the prompt box after " +
            (if (attempts == 1) "1 attempt" else "$attempts attempts")

    /** First attempt plus one retry. Not configurable on purpose: see [shouldRetryInjection]. */
    const val MAX_INJECTION_ATTEMPTS = 2

    fun parseInjectionResult(rawEvalResult: String?): PromptInjectionResult {
        val unwrapped = unwrapEvaluateJavascriptJson(rawEvalResult)
            ?: return PromptInjectionResult(
                injected = false,
                matchedSelector = null,
                reason = "Empty WebView evaluation result"
            )
        return try {
            val obj = JSONObject(unwrapped)
            val blocked = obj.optBoolean("blockedByDraft", false)
            val preview = obj.optString("existingPreview").takeIf { it.isNotBlank() && it != "null" }
            PromptInjectionResult(
                injected = obj.optBoolean("injected", false),
                matchedSelector = obj.optString("matchedSelector").takeIf { it.isNotBlank() && it != "null" },
                // A guard stop replaces the raw page reason with the sentence the user needs: what
                // happened, that nothing was typed over it, and what to do next. Every caller that
                // already shows `reason` therefore shows the right thing without knowing about the guard.
                reason = if (blocked) {
                    ComposerDraftGuard.stopMessage(preview.orEmpty())
                } else {
                    obj.optString("reason").takeIf { it.isNotBlank() && it != "null" }
                },
                contentLength = obj.optInt("contentLength", 0),
                blockedByDraft = blocked,
                existingPreview = preview
            )
        } catch (e: Exception) {
            PromptInjectionResult(
                injected = false,
                matchedSelector = null,
                reason = e.localizedMessage
            )
        }
    }

    fun parseAttachmentResult(rawEvalResult: String?): MarkdownAttachResult {
        val unwrapped = unwrapEvaluateJavascriptJson(rawEvalResult)
            ?: return MarkdownAttachResult(attached = false, reason = "Empty WebView evaluation result")
        return try {
            val obj = JSONObject(unwrapped)
            MarkdownAttachResult(
                attached = obj.optBoolean("attached", false),
                pasted = obj.optBoolean("pasted", false),
                pasteHandled = obj.optBoolean("pasteHandled", false),
                inputMatched = obj.optBoolean("inputMatched", false),
                matchedInputCount = obj.optInt("matchedInputCount", 0),
                hasCompatibleFileInput = obj.optBoolean("hasCompatibleFileInput", false),
                dropped = obj.optBoolean("dropped", false),
                reason = obj.optString("reason").takeIf { it.isNotBlank() && it != "null" }
            )
        } catch (e: Exception) {
            MarkdownAttachResult(attached = false, reason = e.localizedMessage)
        }
    }

    private fun unwrapEvaluateJavascriptJson(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == "null") return null
        return if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            org.json.JSONTokener(trimmed).nextValue()?.toString()
        } else {
            trimmed
        }
    }
}
