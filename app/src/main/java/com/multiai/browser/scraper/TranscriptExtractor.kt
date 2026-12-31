package com.multiai.browser.scraper

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class TranscriptSegment(
    val type: String, // "text" or "code"
    val language: String,
    val content: String
)

data class ExtractedMessage(
    val role: String, // "user" or "assistant"
    val segments: List<TranscriptSegment>
)

data class ExtractedTranscript(
    val providerId: String,
    val providerLabel: String,
    val sourceUrl: String,
    val pageTitle: String,
    val messages: List<ExtractedMessage>,
    val codeBlockCount: Int,
    val markdownContent: String,
    val usedHeuristicFallback: Boolean = false,
    val extractionTier: String = "dom_hydrated", // "page_data", "session_api", "dom_hydrated" or "manual_scroll"
    /**
     * The selector generation the page resolved to, or null when the profile ships no versions. Recorded
     * so a capture can be explained later: the same profile reads a redesigned page differently, and
     * without this nothing in the transcript says which generation produced it.
     */
    val matchedSelectorVersion: String? = null,
    /**
     * r277: which tier read this page - `healed`, `profile` or `structural` - or null when nothing was read. The
     * transcript carries it so a capture explains itself: the same profile reads a healed page and a broken page
     * differently, and without this the transcript cannot say which happened.
     */
    val matchedTier: String? = null,
    /** The selector a healed capture used, when [matchedTier] is `healed`. */
    val healedSelectorUsed: String? = null,
    /**
     * r277: the selector the page proposed when only the structural fallback could read it. Stored for the next
     * capture when it passes [com.multiai.browser.scraper.SelectorHealing.acceptable].
     */
    val proposedSelector: String? = null,
    /**
     * r278: which data layer produced this capture, when one did - `gemini batchexecute hNvQHb`,
     * `deepseek history_messages` or `perplexity rest/thread`. Null for every capture the DOM produced, so a
     * transcript still says which of the two answered.
     */
    val dataLayerSource: String? = null,
    /** Absolute path to the transcript file on disk when chunked streaming was used; blank otherwise. */
    val transcriptFilePath: String = "",
    /** First ≤500 chars of the transcript for preview; blank when transcriptFilePath is blank. */
    val previewText: String = "",
    /** Messages the extractor saw before dedupe. Equals [messages].size when nothing was dropped. */
    val rawMessageCount: Int = messages.size,
    /** How many captures were dropped as duplicates of the turn before them. */
    val duplicateMessageCount: Int = rawMessageCount - messages.size,
    /**
     * Turn count for a transcript whose turns were streamed straight to disk and never held here.
     * Zero for every path that builds the message list in memory.
     */
    val streamedTurnCount: Int = 0,
    /**
     * r363: which role's selector found nothing, when the extractor reported one - `turn`, `user` or `assistant`.
     *
     * A page that yields no messages and cannot say which selector missed leaves the person with "nothing was
     * read", which is the sentence this app has produced for a wrong selector, a wrong page and a broken profile
     * alike. The role is what turns that into something actionable, and it is the provider's own selector that the
     * sentence names alongside it.
     */
    val selectorMiss: String? = null,
    /**
     * r377: the sentence this capture's file carries when its read lost pages, or null.
     *
     * It is the same string [formatTranscriptMarkdown] writes into the header, so the screen that saved the capture
     * can show the file's own words instead of composing a second sentence that could drift from it. Only the
     * endpoint read that counts pages sets it, and only when a page was lost; a scroll capture has no pages at all
     * and leaves it null, which is why a scroll save can never show a lost-page sentence.
     */
    val partialNote: String? = null
) {
    /** What to store as this transcript's message count. */
    val effectiveMessageCount: Int
        get() = if (streamedTurnCount > 0) streamedTurnCount else messages.size
}

/**
 * Two-tier conversation extractor modeled after `pionxzh/chatgpt-exporter` and
 * lazy-load DOM hydration best practices:
 * - Tier 1: Read-only same-origin session-API fetch (`credentials: 'include'`) for
 *   ChatGPT (`/c/<id>`, `/g/<gizmo>/c/<id>`, `/share/<id>`, workspace `Chatgpt-Account-Id`,
 *   `mapping`/`current_node` branch traversal, `recipient`/preamble/memory/tool filtering,
 *   continuation node merging, `model_dil_v2.fallbackMarkdown`, Canvas replay, and
 *   `content_references` + Unicode marker cleaning) and Claude (`chat_conversations` tree).
 *   DeepSeek's read lives in PageDataLayer (r291); this tier no longer carries a second copy of it.
 *   Falls back silently on guest/non-200.
 * - Tier 2: Reversed-scroller-aware (`createScrollPosition`) lazy-load hydration with
 *   spinner bounce, `overflowAnchor = 'none'`, virtualized turn snapshot capture
 *   (`[data-turn-key]`, `[data-turn-id-container]`), KaTeX annotation math extraction,
 *   GFM tables/blockquotes/nested lists, dynamic code fences, and `<main>` heuristic fallback.
 */
object TranscriptExtractor {

    /**
     * r279: the sentence a transcript carries when the capture stopped at the scroll ceiling. The bulk
     * export reads it out of the file to decide whether a conversation is partial, so it is a constant here
     * and not a string typed in two places.
     */
    const val HISTORY_BOUNDARY_WARNING = "Reached maximum scroll hydration safety limit"

    /**
     * Wraps the page's IntersectionObserver so extraction can fire every registered callback and
     * force lazy content to hydrate.
     *
     * This is a page mutation, so it is bounded on purpose: at most [MAX_TRACKED_OBSERVERS]
     * observers and [MAX_TRACKED_TARGETS] targets per observer are remembered, and one trigger pass
     * fires at most [MAX_TRIGGERED_ENTRIES] entries. Anything past those limits still works on the
     * page, it is simply not tracked, so a virtualised list cannot turn this into a memory leak.
     *
     * Installed by the hydration script when an extraction starts, and removed again by
     * [REMOVE_INTERSECTION_HOOK_SCRIPT] when it ends.
     */
    const val INTERSECTION_HOOK_SCRIPT = """
        (function() {
          try {
            if (window.__multiAiIntersectionHookInstalled) return;
            window.__multiAiIntersectionHookInstalled = true;
            var MAX_TRACKED_OBSERVERS = 60;
            var MAX_TRACKED_TARGETS = 300;
            var MAX_TRIGGERED_ENTRIES = 400;
            var NativeIO = window.IntersectionObserver;
            window.__multiAiNativeIntersectionObserver = NativeIO;
            var registry = window.__multiAiIntersectionObservers = window.__multiAiIntersectionObservers || [];
            if (typeof NativeIO === 'function') {
              window.IntersectionObserver = function(callback, options) {
                var instance = new NativeIO(callback, options);
                var targets = [];
                var origObserve = instance.observe.bind(instance);
                var origUnobserve = instance.unobserve.bind(instance);
                var origDisconnect = instance.disconnect.bind(instance);
                instance.observe = function(target) {
                  if (target && targets.length < MAX_TRACKED_TARGETS && targets.indexOf(target) === -1) {
                    targets.push(target);
                  }
                  return origObserve(target);
                };
                instance.unobserve = function(target) {
                  var idx = targets.indexOf(target);
                  if (idx !== -1) targets.splice(idx, 1);
                  return origUnobserve(target);
                };
                instance.disconnect = function() {
                  targets.length = 0;
                  return origDisconnect();
                };
                if (registry.length < MAX_TRACKED_OBSERVERS) {
                  registry.push({ instance: instance, callback: callback, targets: targets });
                }
                return instance;
              };
              window.IntersectionObserver.prototype = NativeIO.prototype;
            }
            window.__multiAiTriggerAllIntersections = function() {
              var count = 0;
              for (var i = 0; i < registry.length; i++) {
                var rec = registry[i];
                if (!rec || typeof rec.callback !== 'function' || !rec.targets.length) continue;
                var entries = [];
                for (var j = 0; j < rec.targets.length; j++) {
                  var target = rec.targets[j];
                  if (!target || !target.isConnected) continue;
                  var rect = target.getBoundingClientRect ? target.getBoundingClientRect() : { top: 0, left: 0, bottom: 0, right: 0, width: 0, height: 0 };
                  entries.push({
                    target: target,
                    isIntersecting: true,
                    intersectionRatio: 1,
                    boundingClientRect: rect,
                    intersectionRect: rect,
                    rootBounds: rect,
                    time: (typeof performance !== 'undefined' && performance.now) ? performance.now() : Date.now()
                  });
                }
                if (entries.length > 0) {
                  count += entries.length;
                  try { rec.callback(entries, rec.instance); } catch (_) {}
                }
                if (count >= MAX_TRIGGERED_ENTRIES) break;
              }
              return count;
            };
          } catch (_) {}
        })();
    """

    /**
     * Puts the page's own IntersectionObserver back and drops everything the hook was holding.
     * Run when an extraction finishes, so a provider page is not left patched afterwards.
     */
    const val REMOVE_INTERSECTION_HOOK_SCRIPT = """
        (function() {
          try {
            var native = window.__multiAiNativeIntersectionObserver;
            if (typeof native === 'function' && window.IntersectionObserver !== native) {
              window.IntersectionObserver = native;
            }
            window.__multiAiNativeIntersectionObserver = null;
            window.__multiAiIntersectionObservers = [];
            window.__multiAiTriggerAllIntersections = null;
            window.__multiAiIntersectionHookInstalled = false;
          } catch (_) {}
        })();
    """

    /** A list item, at any nesting depth, in either marker style. */
    private val LIST_ITEM_REGEX = Regex("^(?:[-*+]|\\d{1,3}[.)])\\s+\\S")

    /** `| --- | :---: | ---: |` - the row that makes a pipe run a table. */
    private val TABLE_SEPARATOR_REGEX = Regex("^\\|?(?:\\s*:?-{1,}:?\\s*\\|)+\\s*$")

    private val FENCED_CODE_REGEX = Regex("(`{3,})([a-zA-Z0-9_+.-]*)\\s*\\n([\\s\\S]*?)\\n?\\1")
    private val BACKTICK_RUN_REGEX = Regex("`+")
    private val ESCAPE_TAG_REGEX = Regex("<escape>([\\s\\S]*?)</escape>")
    private val URL_MARKER_REGEX = Regex("\uE200url\uE202([^\uE200\uE201\uE202]*)\uE202([^\uE200\uE201\uE202]+)\uE201")
    private val ENTITY_MARKER_REGEX = Regex("\uE200entity\uE202([^\uE200\uE201]*)\uE201")
    private val IMAGE_GROUP_MARKER_REGEX = Regex("\uE200image_group\uE202[^\uE200\uE201]*\uE201")
    private val CITATION_MARKER_REGEX = Regex("\uE200cite(?:\uE202[^\uE200\uE201]*)+\uE201")
    private val WRITING_DIRECTIVE_REGEX = Regex("^:::writing\\{([^}\\n]*)\\}[ \\t]*\\n([\\s\\S]*?)\\n:::[ \\t]*$", RegexOption.MULTILINE)
    private val LEGACY_FOOTNOTE_REGEX = Regex("【(\\d+)†\\(([^)]*)\\)】")
    private val PUA_RANGE_REGEX = Regex("[\uE200-\uE20F]")
    private val EMPTY_ALT_LINK_REGEX = Regex("\\[([^\\]]*)\\]\\(\\)")
    private val ANTML_THINKING_REGEX = Regex("<antml:thinking[\\s\\S]*?</antml:thinking>", RegexOption.IGNORE_CASE)
    private val DEEPSEEK_THINK_TAG_REGEX = Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE)
    private val DEEPSEEK_CITATION_REGEX = Regex("\\[citation:(\\d+)\\]", RegexOption.IGNORE_CASE)

    private val CANVAS_CREATE_TOOL = "canmore.create_textdoc"
    private val CANVAS_UPDATE_TOOL = "canmore.update_textdoc"
    private val CANVAS_COMMENT_TOOL = "canmore.comment_textdoc"
    private val FULL_REWRITE_PATTERNS = setOf(".*", "(?s).*", "^.*$", "(?s)^.*$", "[\\s\\S]*", "^[\\s\\S]*$")

    /**
     * r281: the block types a turn can hold, kept apart instead of flattened into one "text" run.
     *
     * This is a classification of the same characters, not a second renderer: every block's [content] is
     * the source text of that block, unchanged, and [formatTurnBody] writes a non-code block back exactly
     * as it arrived. So the transcript cannot drift from what the page showed - the worst case is that a
     * block is labelled `text` when it could have been `table`.
     *
     * The order of the checks is the order a Markdown reader applies them, and a block only becomes a
     * table/list/quote/math block when it actually looks like one: a line starting with `|` with no
     * separator row under it stays text, because a sentence that begins with a pipe is not a table.
     */
    fun classifyTextBlocks(text: String): List<TranscriptSegment> {
        if (text.isBlank()) return emptyList()
        val lines = text.split("\n")
        val blocks = mutableListOf<TranscriptSegment>()
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            if (line.isBlank()) {
                index++
                continue
            }
            val trimmed = line.trimStart()
            when {
                trimmed.startsWith("$$") -> {
                    val (block, next, closed) = takeMathBlock(lines, index)
                    if (closed) {
                        blocks.add(TranscriptSegment(type = "math", language = "", content = block.trim()))
                        index = next
                    } else {
                        // r283: an opening `$$` that never closes is not a math block. Treating it as one
                        // used to swallow the rest of the turn - every paragraph after a stray `$$` became
                        // math. The line stays text and the lines after it are classified normally.
                        blocks.add(TranscriptSegment(type = "text", language = "", content = trimmed.trim()))
                        index += 1
                    }
                }
                trimmed.startsWith("|") -> {
                    val (block, next, isTable) = takeTableBlock(lines, index)
                    if (isTable) {
                        blocks.add(TranscriptSegment(type = "table", language = "", content = block.trim()))
                        index = next
                    } else {
                        // A pipe run with no separator row is prose, so it joins the prose around it
                        // instead of becoming a text block of its own.
                        val (tail, after) = takeWhileBlock(lines, next) { isPlainTextLine(it) }
                        val content = if (tail.isBlank()) block.trim() else (block + "\n" + tail).trim()
                        blocks.add(TranscriptSegment(type = "text", language = "", content = content))
                        index = after
                    }
                }
                trimmed.startsWith(">") -> {
                    val (block, next) = takeWhileBlock(lines, index) { it.trimStart().startsWith(">") }
                    blocks.add(TranscriptSegment(type = "quote", language = "", content = block.trim()))
                    index = next
                }
                LIST_ITEM_REGEX.containsMatchIn(trimmed) -> {
                    val (block, next) = takeWhileBlock(lines, index) { candidate ->
                        val candidateTrimmed = candidate.trimStart()
                        candidateTrimmed.isBlank() ||
                            LIST_ITEM_REGEX.containsMatchIn(candidateTrimmed) ||
                            candidate.startsWith("  ") ||
                            candidate.startsWith("\t")
                    }
                    blocks.add(TranscriptSegment(type = "list", language = "", content = block.trim()))
                    index = next
                }
                else -> {
                    val (block, next) = takeWhileBlock(lines, index) { candidate ->
                        isPlainTextLine(candidate)
                    }
                    blocks.add(TranscriptSegment(type = "text", language = "", content = block.trim()))
                    index = next
                }
            }
        }
        return blocks
    }

    /**
     * A line that carries no block of its own: prose, or the blank line between two paragraphs. A blank
     * line does not end a text block, so a turn that is two paragraphs stays one text block exactly as it
     * was before blocks existed.
     */
    private fun isPlainTextLine(line: String): Boolean {
        val trimmed = line.trimStart()
        return trimmed.isBlank() ||
            (!trimmed.startsWith("$$") &&
                !trimmed.startsWith("|") &&
                !trimmed.startsWith(">") &&
                !LIST_ITEM_REGEX.containsMatchIn(trimmed))
    }

    private fun takeWhileBlock(
        lines: List<String>,
        start: Int,
        keep: (String) -> Boolean
    ): Pair<String, Int> {
        var index = start
        while (index < lines.size && keep(lines[index])) index++
        if (index == start) index = start + 1
        return lines.subList(start, index).joinToString("\n") to index
    }

    /**
     * A `$$` fenced math block, closed by a line that ends with `$$` (or the same line).
     *
     * The third value says whether it actually closed. An opening `$$` with no closing one is reported as
     * unclosed rather than swallowing the rest of the turn: only a closed fence is math.
     */
    private fun takeMathBlock(lines: List<String>, start: Int): Triple<String, Int, Boolean> {
        var index = start
        val first = lines[start].trim()
        if (first.length > 2 && first.endsWith("$$")) {
            return Triple(lines[start], start + 1, true)
        }
        index++
        while (index < lines.size) {
            val line = lines[index].trim()
            index++
            if (line.endsWith("$$")) {
                return Triple(lines.subList(start, index).joinToString("\n"), index, true)
            }
        }
        return Triple(lines[start], start + 1, false)
    }

    /**
     * Consecutive `|` lines. It is a table only when a separator row is present, which is the one thing a
     * Markdown renderer also requires; otherwise the run goes back as text, unaltered.
     */
    private fun takeTableBlock(lines: List<String>, start: Int): Triple<String, Int, Boolean> {
        var index = start
        var hasSeparator = false
        while (index < lines.size && lines[index].trimStart().startsWith("|")) {
            if (TABLE_SEPARATOR_REGEX.matches(lines[index].trim())) hasSeparator = true
            index++
        }
        return Triple(lines.subList(start, index).joinToString("\n"), index, hasSeparator)
    }

    fun splitMarkdownIntoSegments(rawMarkdown: String): List<TranscriptSegment> {
        val text = rawMarkdown.trim()
        if (text.isBlank()) return emptyList()

        val segments = mutableListOf<TranscriptSegment>()
        var cursor = 0
        for (match in FENCED_CODE_REGEX.findAll(text)) {
            if (match.range.first > cursor) {
                val before = text.substring(cursor, match.range.first).trim()
                if (before.isNotBlank()) {
                    segments.addAll(classifyTextBlocks(before))
                }
            }
            val lang = match.groupValues[2].trim().lowercase()
            val code = match.groupValues[3].trim('\n', '\r')
            if (code.isNotEmpty()) {
                segments.add(TranscriptSegment(type = "code", language = lang, content = code))
            }
            cursor = match.range.last + 1
        }
        if (cursor < text.length) {
            val tail = text.substring(cursor).trim()
            if (tail.isNotBlank()) {
                segments.addAll(classifyTextBlocks(tail))
            }
        }
        return segments
    }

    private data class ChatGptCanvasDoc(
        var title: String,
        var type: String,
        var version: Int? = null,
        var content: String? = null
    )

    private data class ProcessedChatGptNode(
        val role: String,
        val recipient: String?,
        val channel: String?,
        val contentType: String,
        val automationId: String?,
        val isCanvasBlock: Boolean,
        val bodyParts: MutableList<String>,
        val metadata: JSONObject?
    )

    private fun normalizeCitationText(input: String): String {
        return input
            .replace('\u00A0', ' ')
            .replace('\u202F', ' ')
            .replace('\u2007', ' ')
            .replace('\u2060', ' ')
            .replace(Regex("[\u2010-\u2015\u2212]"), "-")
            .replace("\uE203", "")
            .replace("\uE204", "")
    }

    private fun escapeMdText(input: String): String {
        return input
            .replace("\\", "\\\\")
            .replace("[", "\\[")
            .replace("]", "\\]")
            .replace("\n", " ")
    }

    private fun escapeMdUrl(input: String): String {
        return input
            .replace("<", "%3C")
            .replace(">", "%3E")
            .replace("\n", "")
    }

    private fun formatSourceLink(title: String?, url: String?, attribution: String?): String {
        val label = attribution?.trim()?.takeIf { it.isNotBlank() }
            ?: title?.trim()?.takeIf { it.isNotBlank() }
            ?: url?.trim()?.takeIf { it.isNotBlank() }
            ?: "Source"
        val cleanUrl = url?.trim().orEmpty()
        return if (cleanUrl.isBlank()) {
            escapeMdText(label)
        } else {
            "[${escapeMdText(label)}](<${escapeMdUrl(cleanUrl)}>)"
        }
    }

    private fun formatChartWidget(chartObj: JSONObject?): String {
        if (chartObj == null) return ""
        val xKey = chartObj.optString("xKey").takeIf { it.isNotBlank() && it != "null" } ?: return ""
        val series = chartObj.optJSONArray("series") ?: return ""
        val data = chartObj.optJSONArray("data") ?: return ""
        if (series.length() == 0 || data.length() == 0) return ""
        val formattedData = chartObj.optJSONArray("formattedData")

        fun cleanCell(v: Any?): String =
            if (v == null || v == JSONObject.NULL) "" else v.toString().replace("|", "\\|").replace("\n", " ")

        val headerCells = mutableListOf(xKey)
        val keys = mutableListOf<Pair<String, String>>()
        for (i in 0 until series.length()) {
            val s = series.optJSONObject(i) ?: continue
            val dataKey = s.optString("dataKey")
            val label = s.optString("label").takeIf { it.isNotBlank() && it != "null" } ?: dataKey
            val suffix = s.optString("valueSuffix").takeIf { it != "null" }.orEmpty()
            headerCells.add(label)
            keys.add(dataKey to suffix)
        }
        if (keys.isEmpty()) return ""

        val lines = mutableListOf<String>()
        lines.add("| ${headerCells.joinToString(" | ") { cleanCell(it) }} |")
        lines.add("| ${headerCells.joinToString(" | ") { "---" }} |")
        for (i in 0 until data.length()) {
            val pt = data.optJSONObject(i) ?: continue
            val fmtPt = formattedData?.optJSONObject(i)
            val row = mutableListOf(cleanCell(pt.opt(xKey)))
            for ((k, suffix) in keys) {
                val fmtVal = fmtPt?.opt(k)?.takeIf { it != JSONObject.NULL }
                val rawVal = pt.opt(k)?.takeIf { it != JSONObject.NULL }
                val cell = when {
                    fmtVal != null -> fmtVal.toString()
                    rawVal != null -> "${rawVal}$suffix"
                    else -> ""
                }
                row.add(cleanCell(cell))
            }
            lines.add("| ${row.joinToString(" | ")} |")
        }

        val desc = chartObj.optJSONObject("meta")?.optString("description")
            ?.takeIf { it.isNotBlank() && it != "null" }?.trim()
        return if (!desc.isNullOrBlank()) "$desc\n\n${lines.joinToString("\n")}" else lines.joinToString("\n")
    }

    private fun formatWritingBlock(content: String?, subject: String?): String {
        val body = content?.trim().orEmpty()
        val subj = subject?.trim()?.takeIf { it.isNotBlank() && it != "null" }
        if (subj == null) return body
        val heading = "**${escapeMdText(subj)}**"
        return if (body.isNotEmpty()) "$heading\n\n$body" else heading
    }

    fun cleanChatGptContentReferences(input: String, metadata: JSONObject?): String {
        var output = normalizeCitationText(input)
        val contentRefs = metadata?.optJSONArray("content_references")
        val nonFootnoteRefs = mutableListOf<JSONObject>()
        val footnoteSources = mutableListOf<Triple<String?, String?, String?>>()

        if (contentRefs != null) {
            for (i in 0 until contentRefs.length()) {
                val ref = contentRefs.optJSONObject(i) ?: continue
                val type = ref.optString("type")
                if (type == "sources_footnote") {
                    val list = ref.optJSONArray("sources")
                        ?: ref.optJSONArray("items")
                        ?: ref.optJSONArray("fallback_items")
                    if (list != null) {
                        for (j in 0 until list.length()) {
                            val src = list.optJSONObject(j) ?: continue
                            footnoteSources.add(
                                Triple(
                                    src.optString("title").takeIf { it.isNotBlank() && it != "null" },
                                    src.optString("url").takeIf { it.isNotBlank() && it != "null" },
                                    src.optString("attribution").takeIf { it.isNotBlank() && it != "null" }
                                )
                            )
                        }
                    } else {
                        val safeUrls = ref.optJSONArray("safe_urls")
                        if (safeUrls != null) {
                            for (j in 0 until safeUrls.length()) {
                                val u = safeUrls.optString(j)
                                if (u.isNotBlank() && u != "null") {
                                    footnoteSources.add(Triple(u, u, null))
                                }
                            }
                        }
                    }
                } else {
                    nonFootnoteRefs.add(ref)
                }
            }
        }

        nonFootnoteRefs.sortByDescending { it.optString("matched_text").length }
        val fileReplacements = LinkedHashSet<String>()

        for (ref in nonFootnoteRefs) {
            val matchedRaw = ref.optString("matched_text")
            if (matchedRaw.isBlank() || matchedRaw == "null") continue
            val type = ref.optString("type")
            val dataObj = ref.optJSONObject("data")
            val widgetType = dataObj?.optString("widget_type").orEmpty()
            if (type == "client_defined_widget" && widgetType == "code_block") continue
            if (type == "url") continue

            val matched = normalizeCitationText(matchedRaw)
            if (matched.isBlank()) continue

            val replacement = when {
                type == "client_defined_widget" && widgetType == "charts_widget_v2" ->
                    formatChartWidget(dataObj?.optJSONObject("content"))
                type == "client_defined_widget" && widgetType == "writing_block" ->
                    formatWritingBlock(
                        dataObj?.optString("content")?.takeIf { it != "null" },
                        dataObj?.optString("subject")?.takeIf { it != "null" }
                    )
                type == "image_group" || type == "image_v2" -> {
                    val imgs = ref.optJSONArray("images")
                    val imgMd = buildList {
                        if (imgs != null) {
                            for (j in 0 until imgs.length()) {
                                val entry = imgs.optJSONObject(j) ?: continue
                                val imgObj = entry.optJSONObject("image_result") ?: entry
                                val src = imgObj.optString("content_url").trim()
                                if (src.isBlank() || src == "null") continue
                                val imgTitle = imgObj.optString("title").takeIf { it.isNotBlank() && it != "null" } ?: "Image"
                                val md = "![${escapeMdText(imgTitle)}](<${escapeMdUrl(src)}>)"
                                val page = imgObj.optString("url").trim()
                                add(if (page.isNotBlank() && page != "null") "[$md](<${escapeMdUrl(page)}>)" else md)
                            }
                        }
                    }.joinToString("\n\n")
                    imgMd.ifBlank {
                        EMPTY_ALT_LINK_REGEX.replace(ref.optString("alt").takeIf { it != "null" }.orEmpty(), "$1")
                    }
                }
                else -> {
                    val sources = mutableListOf<Triple<String?, String?, String?>>()
                    val items = ref.optJSONArray("items")
                    if (items != null) {
                        for (j in 0 until items.length()) {
                            val item = items.optJSONObject(j) ?: continue
                            sources.add(
                                Triple(
                                    item.optString("title").takeIf { it.isNotBlank() && it != "null" },
                                    item.optString("url").takeIf { it.isNotBlank() && it != "null" },
                                    item.optString("attribution").takeIf { it.isNotBlank() && it != "null" }
                                )
                            )
                            val supporting = item.optJSONArray("supporting_websites")
                            if (supporting != null) {
                                for (k in 0 until supporting.length()) {
                                    val sup = supporting.optJSONObject(k) ?: continue
                                    sources.add(
                                        Triple(
                                            sup.optString("title").takeIf { it.isNotBlank() && it != "null" },
                                            sup.optString("url").takeIf { it.isNotBlank() && it != "null" },
                                            sup.optString("attribution").takeIf { it.isNotBlank() && it != "null" }
                                        )
                                    )
                                }
                            }
                        }
                    }
                    val fallbackItems = ref.optJSONArray("fallback_items")
                    if (fallbackItems != null) {
                        for (j in 0 until fallbackItems.length()) {
                            val item = fallbackItems.optJSONObject(j) ?: continue
                            sources.add(
                                Triple(
                                    item.optString("title").takeIf { it.isNotBlank() && it != "null" },
                                    item.optString("url").takeIf { it.isNotBlank() && it != "null" },
                                    item.optString("attribution").takeIf { it.isNotBlank() && it != "null" }
                                )
                            )
                        }
                    }
                    if (sources.isEmpty() && type == "file") {
                        val fname = ref.optString("name").takeIf { it.isNotBlank() && it != "null" }
                        if (fname != null) sources.add(Triple(fname, null, null))
                    }
                    if (sources.isEmpty()) {
                        val refUrl = ref.optString("url").takeIf { it.isNotBlank() && it != "null" }
                        val refTitle = ref.optString("title").takeIf { it.isNotBlank() && it != "null" }
                        val refAttr = ref.optString("attribution").takeIf { it.isNotBlank() && it != "null" }
                        if (refUrl != null || refTitle != null || refAttr != null) {
                            sources.add(Triple(refTitle, refUrl, refAttr))
                        }
                    }
                    if (sources.isEmpty()) {
                        val safeUrls = ref.optJSONArray("safe_urls")
                        if (safeUrls != null) {
                            for (j in 0 until safeUrls.length()) {
                                val u = safeUrls.optString(j)
                                if (u.isNotBlank() && u != "null") sources.add(Triple(u, u, null))
                            }
                        }
                    }

                    val deduped = LinkedHashMap<String, Triple<String?, String?, String?>>()
                    for (src in sources) {
                        val key = src.second?.trim()?.takeIf { it.isNotBlank() }
                            ?: src.third?.trim()?.takeIf { it.isNotBlank() }
                            ?: src.first?.trim()?.takeIf { it.isNotBlank() }
                            ?: continue
                        deduped.putIfAbsent(key, src)
                    }

                    if (deduped.isNotEmpty()) {
                        "(${deduped.values.joinToString(", ") { formatSourceLink(it.first, it.second, it.third) }})"
                    } else {
                        EMPTY_ALT_LINK_REGEX.replace(ref.optString("alt").takeIf { it != "null" }.orEmpty(), "$1")
                    }
                }
            }

            output = output.replace(matched, replacement)
            if (type == "file" && replacement.isNotBlank()) {
                fileReplacements.add(replacement)
            }
        }

        output = WRITING_DIRECTIVE_REGEX.replace(output) { mr ->
            val attrs = mr.groupValues[1]
            val body = mr.groupValues[2]
            val subjMatch = Regex("(?:^|\\s)subject=\"([^\"]*)\"").find(attrs)
            formatWritingBlock(body, subjMatch?.groupValues?.get(1))
        }

        for (rep in fileReplacements) {
            val esc = Regex.escape(rep)
            output = output.replace(Regex("$esc(?:\\s*$esc)+"), rep)
        }

        output = URL_MARKER_REGEX.replace(output) { mr ->
            formatSourceLink(mr.groupValues[1], mr.groupValues[2], null)
        }
        output = ENTITY_MARKER_REGEX.replace(output) { mr ->
            val rawJson = mr.groupValues[1]
            val parsedName = try {
                val arr = JSONArray(rawJson)
                arr.optString(1).takeIf { it.isNotBlank() && it != "null" }
            } catch (_: Exception) {
                null
            }
            if (parsedName != null) escapeMdText(parsedName) else mr.value
        }
        output = IMAGE_GROUP_MARKER_REGEX.replace(output, "")
        output = CITATION_MARKER_REGEX.replace(output, "")

        val citations = metadata?.optJSONArray("citations")
        val legacyFootnotes = LinkedHashMap<Int, String>()
        if (citations != null && citations.length() > 0) {
            output = LEGACY_FOOTNOTE_REGEX.replace(output) { mr ->
                val idx = mr.groupValues[1].toIntOrNull()
                var matchedTitle: String? = null
                if (idx != null) {
                    for (i in 0 until citations.length()) {
                        val c = citations.optJSONObject(i) ?: continue
                        val cMeta = c.optJSONObject("metadata")
                        val cIdx = cMeta?.optJSONObject("extra")?.optInt("cited_message_idx", -1) ?: -1
                        if (cIdx == idx) {
                            matchedTitle = cMeta?.optString("title")?.takeIf { it.isNotBlank() && it != "null" } ?: "No title"
                            break
                        }
                    }
                }
                if (idx != null && matchedTitle != null) {
                    legacyFootnotes[idx] = matchedTitle
                    "[^$idx]"
                } else {
                    mr.value
                }
            }
            if (legacyFootnotes.isNotEmpty()) {
                val footLines = legacyFootnotes.entries.joinToString("\n") { "[^${it.key}]: ${it.value}" }
                output = "${output.trimEnd()}\n\n$footLines"
            }
        }

        if (footnoteSources.isNotEmpty()) {
            val dedupedFootnotes = LinkedHashMap<String, Triple<String?, String?, String?>>()
            for (src in footnoteSources) {
                val key = src.second?.trim()?.takeIf { it.isNotBlank() }
                    ?: src.third?.trim()?.takeIf { it.isNotBlank() }
                    ?: src.first?.trim()?.takeIf { it.isNotBlank() }
                    ?: continue
                dedupedFootnotes.putIfAbsent(key, src)
            }
            if (dedupedFootnotes.isNotEmpty()) {
                val srcBlock = buildString {
                    appendLine("**Sources:**")
                    appendLine()
                    dedupedFootnotes.values.forEach { src ->
                        appendLine("- ${formatSourceLink(src.first, src.second, src.third)}")
                    }
                }.trimEnd()
                val trimmed = output.trimEnd()
                output = if (trimmed.isNotEmpty()) "$trimmed\n\n$srcBlock" else srcBlock
            }
        }

        return PUA_RANGE_REGEX.replace(output, "")
    }

    private fun parseCanvasCallJson(rawText: String): JSONObject? {
        if (rawText.isBlank()) return null
        try {
            return JSONObject(rawText)
        } catch (_: Exception) {
            // Python-generated tool payloads sometimes contain unescaped newlines/tabs inside JSON strings
        }
        val escaped = buildString(rawText.length + 16) {
            var inStr = false
            var i = 0
            while (i < rawText.length) {
                val ch = rawText[i]
                if (inStr && ch == '\\') {
                    append(ch)
                    if (i + 1 < rawText.length) append(rawText[++i])
                    i++
                    continue
                }
                if (ch == '"') inStr = !inStr
                when {
                    inStr && ch == '\n' -> append("\\n")
                    inStr && ch == '\r' -> append("\\r")
                    inStr && ch == '\t' -> append("\\t")
                    else -> append(ch)
                }
                i++
            }
        }
        return try { JSONObject(escaped) } catch (_: Exception) { null }
    }

    private fun formatCanvasBlock(doc: ChatGptCanvasDoc, headerLabel: String): String {
        val bodyText = doc.content.orEmpty()
        val formattedBody = if (doc.type.startsWith("code/")) {
            val langRaw = doc.type.removePrefix("code/").trim()
            val lang = if (langRaw == "react") "jsx" else langRaw
            val maxRun = BACKTICK_RUN_REGEX.findAll(bodyText).maxOfOrNull { it.value.length } ?: 0
            val fence = "`".repeat(maxOf(3, maxRun + 1))
            "$fence$lang\n$bodyText\n$fence"
        } else {
            bodyText
        }
        return "**${escapeMdText(headerLabel)}**\n\n$formattedBody"
    }

    private fun getAttachmentNames(metadata: JSONObject?): List<String> {
        val arr = metadata?.optJSONArray("attachments") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val att = arr.optJSONObject(i) ?: continue
                val name = att.optString("name").trim()
                val mime = att.optString("mime_type").lowercase()
                if (name.isNotBlank() && name != "null" && !mime.startsWith("image/")) {
                    add(name)
                }
            }
        }
    }

    /**
     * Pure Kotlin parser for ChatGPT `/backend-api/conversation/<id>` JSON payloads.
     *
     * r314: the page data layer is now a production caller, so the tier and the reader that answered travel
     * with the transcript instead of being fixed at "session_api". The classification this parser already
     * did is the one promptfold's ChatGPT normalizer records
     * (`packages/core/src/capture/platforms/chatgpt/chatgpt-api.ts:241-270`, MIT, commit b3a5b94): hidden
     * nodes and the system role are not the conversation, only user and assistant prose addressed to `all`
     * is, canvas tool nodes are replayed into documents rather than left in the prose, and tool nodes are
     * plumbing. Nothing about that rule changed this round; only where the payload comes from did.
     * implementing `pionxzh/chatgpt-exporter`'s `mapping` + `current_node` traversal,
     * `recipient`/preamble/memory/tool filtering, `model_dil_v2.fallbackMarkdown`,
     * Canvas replay, continuation merging, and `content_references` citation cleaning.
     */
    fun parseChatGptConversationJson(
        jsonText: String,
        fallbackTitle: String = "ChatGPT",
        fallbackUrl: String = "https://chatgpt.com",
        providerLabel: String = "ChatGPT",
        extractionTier: String = "session_api",
        dataLayerSource: String? = null,
        timestampMs: Long = System.currentTimeMillis(),
        /** r318: when given, every node's content type is recorded for the file's integrity line. */
        blockCounter: TranscriptIntegrity.BlockCounter? = null
    ): ExtractedTranscript? {
        val root = try { JSONObject(jsonText) } catch (_: Exception) { return null }
        val mapping = root.optJSONObject("mapping") ?: return null
        val title = root.optString("title").takeIf { it.isNotBlank() && it != "null" } ?: fallbackTitle

        // r340: the branch is `current_node` walked to the root. When the payload carries no usable
        // `current_node`, the source exports every message-bearing node ordered by `create_time`
        // (promptfold chatgpt-api.ts:126-131) instead of guessing a leaf; this used to pick the first childless
        // node, which silently dropped the other branches of the tree.
        val currentId = root.optString("current_node").takeIf { it.isNotBlank() && it != "null" }
            ?.takeIf { mapping.optJSONObject(it) != null }
        val orderedPairs = mutableListOf<Pair<String, JSONObject>>()
        if (currentId != null) {
            val visited = HashSet<String>()
            var cursor: String? = currentId
            while (cursor != null && visited.add(cursor)) {
                val node = mapping.optJSONObject(cursor) ?: break
                orderedPairs.add(cursor to node)
                val parent = node.optString("parent")
                cursor = parent.takeIf { it.isNotBlank() && it != "null" }
            }
            orderedPairs.reverse()
        } else {
            val keys = mapping.keys()
            val byTime = mutableListOf<Triple<String, JSONObject, Double>>()
            while (keys.hasNext()) {
                val key = keys.next()
                val node = mapping.optJSONObject(key) ?: continue
                val message = node.optJSONObject("message") ?: continue
                val created = message.optDouble("create_time", 0.0)
                byTime.add(Triple(key, node, if (created.isNaN()) 0.0 else created))
            }
            byTime.sortBy { it.third }
            for ((key, node, _) in byTime) orderedPairs.add(key to node)
            if (orderedPairs.isEmpty()) return null
        }

        // Detect official-export preambles (assistant text with missing recipient immediately followed by thoughts/reasoning_recap)
        val preambleNodeIds = HashSet<String>()
        for (i in 0 until orderedPairs.size - 1) {
            val (id, node) = orderedPairs[i]
            val msg = node.optJSONObject("message") ?: continue
            val nextMsg = orderedPairs[i + 1].second.optJSONObject("message") ?: continue
            val recipient = msg.optString("recipient").takeIf { it.isNotBlank() && it != "null" }
            val role = msg.optJSONObject("author")?.optString("role")?.lowercase().orEmpty()
            val cType = msg.optJSONObject("content")?.optString("content_type")?.lowercase().orEmpty()
            val nextType = nextMsg.optJSONObject("content")?.optString("content_type")?.lowercase().orEmpty()
            if (recipient == null && role == "assistant" && cType == "text" &&
                (nextType == "thoughts" || nextType == "reasoning_recap")
            ) {
                preambleNodeIds.add(id)
            }
        }

        // Replay Canvas tool outputs along the active branch
        val canvasDocs = HashMap<String, ChatGptCanvasDoc>()
        val canvasReplacements = HashMap<String, ProcessedChatGptNode>()
        for ((id, node) in orderedPairs) {
            // r340: two keyings for a canvas node, both accepted. Ours (a `tool`-role reply whose parent call
            // names the tool) is unchanged; the source's (an assistant node whose `recipient` starts
            // `canmore.`, carrying its own call and metadata) is added beside it.
            val resolved = chatGptCanvasCall(node, mapping) ?: continue
            val callMsg = resolved.first
            val reply = resolved.second
            val toolName = resolved.third

            val canvasMeta = reply.optJSONObject("metadata")?.optJSONObject("canvas") ?: continue
            if (canvasMeta.optBoolean("is_failure", false)) continue
            val textdocId = canvasMeta.optString("textdoc_id").takeIf { it.isNotBlank() && it != "null" } ?: continue

            val callContent = callMsg.optJSONObject("content") ?: continue
            val callType = callContent.optString("content_type").lowercase()
            val callText = when (callType) {
                "code" -> callContent.optString("text")
                "text" -> {
                    val parts = callContent.optJSONArray("parts")
                    buildString {
                        if (parts != null) {
                            for (p in 0 until parts.length()) append(parts.optString(p))
                        }
                    }
                }
                else -> ""
            }
            val parsedCall = parseCanvasCallJson(callText)
            val metaTitle = canvasMeta.optString("title").takeIf { it.isNotBlank() && it != "null" }
            val metaType = canvasMeta.optString("textdoc_type").takeIf { it.isNotBlank() && it != "null" }
            val metaVersion = if (canvasMeta.has("version") && !canvasMeta.isNull("version")) canvasMeta.optInt("version") else null
            val fromVersion = if (canvasMeta.has("from_version") && !canvasMeta.isNull("from_version")) canvasMeta.optInt("from_version") else null

            val renderedBlock: String? = if (toolName == CANVAS_CREATE_TOOL) {
                val doc = ChatGptCanvasDoc(
                    title = metaTitle ?: parsedCall?.optString("name")?.takeIf { it.isNotBlank() && it != "null" } ?: "Canvas",
                    type = metaType ?: parsedCall?.optString("type")?.takeIf { it.isNotBlank() && it != "null" } ?: "document",
                    version = metaVersion,
                    content = parsedCall?.optString("content").orEmpty()
                )
                canvasDocs[textdocId] = doc
                formatCanvasBlock(doc, "Canvas Created: ${doc.title}")
            } else {
                val doc = canvasDocs[textdocId] ?: ChatGptCanvasDoc(
                    title = metaTitle ?: "Canvas",
                    type = metaType ?: "document"
                )
                val known = doc.content != null && (fromVersion == null || doc.version == null || fromVersion == doc.version)
                doc.version = metaVersion
                canvasDocs[textdocId] = doc
                if (toolName == CANVAS_COMMENT_TOOL) {
                    if (!known) doc.content = null
                    null
                } else {
                    val updates = parsedCall?.optJSONArray("updates")
                    if (updates == null || updates.length() == 0) {
                        null
                    } else {
                        var nextContent: String? = if (known) doc.content else null
                        val fallbackReplacements = mutableListOf<String>()
                        for (u in 0 until updates.length()) {
                            val upd = updates.optJSONObject(u) ?: continue
                            val pat = upd.optString("pattern")
                            val rep = upd.optString("replacement")
                            fallbackReplacements.add(rep)
                            if (nextContent == null) {
                                if (pat in FULL_REWRITE_PATTERNS) {
                                    nextContent = rep
                                }
                            } else {
                                nextContent = if (pat in FULL_REWRITE_PATTERNS) {
                                    rep
                                } else {
                                    try {
                                        val regex = Regex(pat, setOf(RegexOption.DOT_MATCHES_ALL))
                                        if (upd.optBoolean("multiple", false)) {
                                            regex.replace(nextContent, rep)
                                        } else {
                                            regex.replaceFirst(nextContent, rep)
                                        }
                                    } catch (_: Exception) {
                                        null
                                    }
                                }
                            }
                        }
                        doc.content = nextContent
                        if (nextContent != null) {
                            formatCanvasBlock(doc, "Canvas Updated: ${doc.title}")
                        } else {
                            val blocks = fallbackReplacements.map { rep ->
                                formatCanvasBlock(doc.copy(content = rep), "Canvas Updated: ${doc.title}")
                            }
                            blocks.joinToString("\n\n")
                        }
                    }
                }
            }

            if (!renderedBlock.isNullOrBlank()) {
                val channel = callMsg.optString("channel").takeIf { it.isNotBlank() && it != "null" }
                canvasReplacements[id] = ProcessedChatGptNode(
                    role = "assistant",
                    recipient = "all",
                    channel = channel,
                    contentType = "text",
                    automationId = null,
                    isCanvasBlock = true,
                    bodyParts = mutableListOf(renderedBlock),
                    metadata = null
                )
            }
        }

        // Filter and normalize visible conversation nodes
        val processedNodes = mutableListOf<ProcessedChatGptNode>()
        for ((id, node) in orderedPairs) {
            val canvasReplacement = canvasReplacements[id]
            if (canvasReplacement != null) {
                processedNodes.add(canvasReplacement)
                continue
            }

            val msg = node.optJSONObject("message") ?: continue
            val metadata = msg.optJSONObject("metadata")
            if (metadata?.optBoolean("is_visually_hidden_from_conversation", false) == true) continue
            if (metadata?.optBoolean("is_thinking_preamble_message", false) == true) continue
            if (id in preambleNodeIds) continue

            val recipient = msg.optString("recipient").takeIf { it.isNotBlank() && it != "null" }
            if (recipient != null && recipient != "all") continue

            val authorObj = msg.optJSONObject("author") ?: continue
            val authorRole = authorObj.optString("role").lowercase()
            if (authorRole == "system") continue

            val contentObj = msg.optJSONObject("content") ?: continue
            val contentType = contentObj.optString("content_type", "text").lowercase()
            blockCounter?.record(
                ProviderBlockClassifier.chatGpt(contentType, contentObj.toString()),
                id
            )
            if (contentType == "thoughts" ||
                contentType == "reasoning_recap" ||
                contentType == "model_editable_context" ||
                contentType == "user_editable_context" ||
                contentType == "tether_browsing_code"
            ) {
                continue
            }

            if (authorRole == "tool") {
                val toolName = authorObj.optString("name").lowercase()
                if (toolName == "file_search") continue
                val aggMsgs = metadata?.optJSONObject("aggregate_result")?.optJSONArray("messages")
                var hasExecImg = false
                if (aggMsgs != null && contentType == "execution_output") {
                    for (mIdx in 0 until aggMsgs.length()) {
                        if (aggMsgs.optJSONObject(mIdx)?.optString("message_type") == "image") {
                            hasExecImg = true
                            break
                        }
                    }
                }
                var hasMultiImg = false
                if (contentType == "multimodal_text") {
                    val parts = contentObj.optJSONArray("parts")
                    if (parts != null) {
                        for (pIdx in 0 until parts.length()) {
                            val pObj = parts.optJSONObject(pIdx)
                            if (pObj?.optString("content_type") == "image_asset_pointer") {
                                hasMultiImg = true
                                break
                            }
                        }
                    }
                }
                if (!hasExecImg && !hasMultiImg) continue
            } else if (authorRole != "user" && authorRole != "assistant") {
                continue
            }

            val normalizedRole = if (authorRole == "user") "user" else "assistant"
            val partsList = mutableListOf<String>()

            val fallbackMd = metadata?.optJSONObject("model_dil_v2")
                ?.optString("fallbackMarkdown")
                ?.takeIf { it.isNotBlank() && it != "null" }
            if (contentType == "text" && fallbackMd != null) {
                partsList.add(ESCAPE_TAG_REGEX.replace(fallbackMd, "$1"))
            } else {
                when (contentType) {
                    "code" -> {
                        val codeBody = contentObj.optString("text").trim('\n', '\r')
                        val lang = contentObj.optString("language").takeIf { it != "null" }?.trim().orEmpty()
                        if (codeBody.isNotBlank()) {
                            val maxRun = BACKTICK_RUN_REGEX.findAll(codeBody).maxOfOrNull { it.value.length } ?: 0
                            val fence = "`".repeat(maxOf(3, maxRun + 1))
                            partsList.add("$fence$lang\n$codeBody\n$fence")
                        }
                    }
                    "execution_output" -> {
                        val aggMsgs = metadata?.optJSONObject("aggregate_result")?.optJSONArray("messages")
                        val imgs = mutableListOf<String>()
                        if (aggMsgs != null) {
                            for (mIdx in 0 until aggMsgs.length()) {
                                val mObj = aggMsgs.optJSONObject(mIdx) ?: continue
                                if (mObj.optString("message_type") == "image") {
                                    imgs.add("[image]")
                                }
                            }
                        }
                        if (imgs.isNotEmpty()) {
                            partsList.add(imgs.joinToString("\n"))
                        } else {
                            val outText = contentObj.optString("text").trim('\n', '\r')
                            if (outText.isNotBlank()) partsList.add("Result:\n```\n$outText\n```")
                        }
                    }
                    "tether_quote" -> {
                        val qTitle = contentObj.optString("title").takeIf { it.isNotBlank() && it != "null" }
                        val qText = contentObj.optString("text").takeIf { it.isNotBlank() && it != "null" }
                        val qUrl = contentObj.optString("url").takeIf { it.isNotBlank() && it != "null" }
                        val quoteBody = qTitle ?: qText.orEmpty()
                        if (quoteBody.isNotBlank()) {
                            val line = if (qUrl != null) "> [${escapeMdText(quoteBody)}](<${escapeMdUrl(qUrl)}>)" else "> $quoteBody"
                            partsList.add(line)
                        }
                    }
                    "tether_browsing_display" -> {
                        val metaList = metadata?.optJSONObject("_cite_metadata")?.optJSONArray("metadata_list")
                        if (metaList != null && metaList.length() > 0) {
                            val lines = buildList {
                                for (mIdx in 0 until metaList.length()) {
                                    val entry = metaList.optJSONObject(mIdx) ?: continue
                                    val t = entry.optString("title").takeIf { it.isNotBlank() && it != "null" } ?: "Source"
                                    val u = entry.optString("url").takeIf { it.isNotBlank() && it != "null" }
                                    add(if (u != null) "> [${escapeMdText(t)}](<${escapeMdUrl(u)}>)" else "> $t")
                                }
                            }
                            if (lines.isNotEmpty()) partsList.add(lines.joinToString("\n"))
                        }
                    }
                    else -> {
                        val parts = contentObj.optJSONArray("parts")
                        if (parts != null) {
                            for (i in 0 until parts.length()) {
                                when (val part = parts.opt(i)) {
                                    is String -> if (part.isNotEmpty()) partsList.add(part)
                                    is JSONObject -> {
                                        val pType = part.optString("content_type").lowercase()
                                        when (pType) {
                                            "image_asset_pointer" -> partsList.add("[image]")
                                            "audio_transcription" -> {
                                                val tr = part.optString("text").trim()
                                                if (tr.isNotBlank()) partsList.add("[audio] $tr")
                                            }
                                            "audio_asset_pointer", "real_time_user_audio_video_asset_pointer" -> { /* omit binary pointer */ }
                                            else -> {
                                                val txt = part.optString("text").takeIf { it.isNotBlank() }
                                                    ?: part.optString("content").takeIf { it.isNotBlank() }
                                                if (txt != null) partsList.add(txt)
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            val txt = contentObj.optString("text")
                            if (txt.isNotBlank()) partsList.add(txt)
                        }
                    }
                }
            }

            val attachments = getAttachmentNames(metadata)
            val combinedPartsText = partsList.joinToString("").trim()
            if (normalizedRole == "assistant" && contentType == "text" && combinedPartsText.isBlank() && attachments.isEmpty()) {
                continue
            }
            if (combinedPartsText.isBlank() && attachments.isEmpty()) continue

            processedNodes.add(
                ProcessedChatGptNode(
                    role = normalizedRole,
                    recipient = recipient,
                    channel = msg.optString("channel").takeIf { it.isNotBlank() && it != "null" },
                    contentType = contentType,
                    automationId = metadata?.optString("automation_id")?.takeIf { it.isNotBlank() && it != "null" },
                    isCanvasBlock = false,
                    bodyParts = partsList,
                    metadata = metadata
                )
            )
        }

        // Merge continuation nodes (`mergeContinuationNodes` in chatgpt-exporter)
        val mergedNodes = mutableListOf<ProcessedChatGptNode>()
        var prevEndedWithCanvas = false
        for (pNode in processedNodes) {
            val prev = mergedNodes.lastOrNull()
            val canMerge = prev != null &&
                prev.role == "assistant" &&
                pNode.role == "assistant" &&
                prev.recipient == "all" &&
                pNode.recipient == "all" &&
                prev.contentType == "text" &&
                pNode.contentType == "text" &&
                pNode.automationId == null &&
                pNode.bodyParts.isNotEmpty() &&
                prev.bodyParts.isNotEmpty()
            if (canMerge && prev != null) {
                val prevTail = prev.bodyParts.last()
                val sep = if (
                    prev.channel != pNode.channel ||
                    pNode.isCanvasBlock ||
                    prevEndedWithCanvas ||
                    Regex("(?:^|\\n):::[ \\t]*$").containsMatchIn(prevTail)
                ) "\n\n" else ""
                prevEndedWithCanvas = pNode.isCanvasBlock
                val lastIdx = prev.bodyParts.lastIndex
                prev.bodyParts[lastIdx] = prev.bodyParts[lastIdx] + sep + pNode.bodyParts.first()
                for (k in 1 until pNode.bodyParts.size) {
                    prev.bodyParts.add(pNode.bodyParts[k])
                }
                // A replayed Canvas block is a node with no metadata, and a real assistant message that
                // follows it merges INTO that block. Without this line the merged node keeps the Canvas
                // node's null metadata, so the message's `content_references` are dropped and its
                // citations survive as raw `[cite1]` markers with no Sources footnote. The parts are one
                // node now, so the metadata that explains them has to travel with them.
                if (prev.metadata == null && pNode.metadata != null) {
                    mergedNodes[mergedNodes.lastIndex] = prev.copy(metadata = pNode.metadata)
                }
                if (pNode.metadata != null && prev.metadata != null) {
                    val citations = pNode.metadata.optJSONArray("citations")
                    if (citations != null && citations.length() > 0) {
                        val dest = prev.metadata.optJSONArray("citations") ?: JSONArray().also {
                            prev.metadata.put("citations", it)
                        }
                        for (c in 0 until citations.length()) dest.put(citations.opt(c))
                    }
                    val refs = pNode.metadata.optJSONArray("content_references")
                    if (refs != null && refs.length() > 0) {
                        val dest = prev.metadata.optJSONArray("content_references") ?: JSONArray().also {
                            prev.metadata.put("content_references", it)
                        }
                        for (r in 0 until refs.length()) dest.put(refs.opt(r))
                    }
                }
            } else {
                mergedNodes.add(pNode)
                prevEndedWithCanvas = pNode.isCanvasBlock
            }
        }

        val messages = mutableListOf<ExtractedMessage>()
        for (mNode in mergedNodes) {
            val rawJoined = mNode.bodyParts
                .filter { it.isNotBlank() }
                .joinToString(if (mNode.bodyParts.size > 1 && mNode.recipient == "all") "" else "\n\n")
            val cleanedBody = if (mNode.role == "assistant") {
                cleanChatGptContentReferences(rawJoined, mNode.metadata)
            } else {
                normalizeCitationText(rawJoined)
            }
            val attachments = getAttachmentNames(mNode.metadata)
            val fullText = if (attachments.isNotEmpty()) {
                val attLines = attachments.joinToString("\n") { "- Attachment: $it" }
                if (cleanedBody.isNotBlank()) "${cleanedBody.trimEnd()}\n\n$attLines" else attLines
            } else {
                cleanedBody
            }.trim()

            if (fullText.isBlank()) continue
            val segments = splitMarkdownIntoSegments(fullText)
            if (segments.isNotEmpty()) {
                messages.add(ExtractedMessage(role = mNode.role, segments = segments))
            }
        }

        if (messages.isEmpty()) return null
        val codeCount = messages.sumOf { m -> m.segments.count { it.type == "code" } }
        val markdown = formatTranscriptMarkdown(
            providerLabel = providerLabel,
            sourceUrl = fallbackUrl,
            pageTitle = title,
            messages = messages,
            timestampMs = timestampMs,
            extractionTier = extractionTier,
            dataLayerSource = dataLayerSource,
            integrity = blockCounter?.report()
        )
        return ExtractedTranscript(
            providerId = "chatgpt",
            providerLabel = providerLabel,
            sourceUrl = fallbackUrl,
            pageTitle = title,
            messages = messages,
            codeBlockCount = codeCount,
            markdownContent = markdown,
            usedHeuristicFallback = false,
            extractionTier = extractionTier,
            dataLayerSource = dataLayerSource
        )
    }

    /**
     * Pure Kotlin parser for Claude `/api/organizations/<orgId>/chat_conversations/<id>` JSON.
     *
     * r313: it now has a production caller, the page data layer, so it also carries the tier and the reader
     * that answered, and it classifies content blocks the way promptfold's Claude normalizer does
     * (`packages/core/src/capture/platforms/claude/artifact-parser.ts:236-279`, MIT, commit b3a5b94): a
     * `text` block is the turn's text, a `tool_use` block that carries a file is content the page showed the
     * user and is kept as a named code block, and everything else tool-shaped (bash, str_replace, view,
     * present_files), every tool result, image and thinking block is not part of the record. A block of a
     * type this app has never seen is counted and the count reaches the file, rather than being dropped in
     * silence. Replaying a sandbox session into the final version of each file, which promptfold's
     * `reconstruct.ts` does, is a different job and is not done here.
     */
    /**
     * r340: the canvas call, its reply and the tool name for one node, or null when the node is not a canvas
     * node - under either keying.
     *
     * Ours, unchanged: a `tool`-role reply whose parent is the call whose `recipient` names the tool
     * (`CANVAS_CREATE_TOOL` and friends). The source's (promptfold chatgpt-api.ts:157-159, :185-218): one
     * assistant node whose `recipient` starts `canmore.`, whose own content is the call payload and whose own
     * `metadata.canvas` names the document. A payload of that shape produced no canvas document here before.
     */
    private fun chatGptCanvasCall(
        node: JSONObject,
        mapping: JSONObject
    ): Triple<JSONObject, JSONObject, String>? {
        val message = node.optJSONObject("message") ?: return null
        val author = message.optJSONObject("author")
        val role = author?.optString("role")?.lowercase().orEmpty()
        val recipient = message.optString("recipient").takeIf { it.isNotBlank() && it != "null" }

        if (role == "tool") {
            val name = author?.optString("name").orEmpty()
            if (name != CANVAS_CREATE_TOOL && name != CANVAS_UPDATE_TOOL && name != CANVAS_COMMENT_TOOL) return null
            val parentId = node.optString("parent").takeIf { it.isNotBlank() && it != "null" } ?: return null
            val callMsg = mapping.optJSONObject(parentId)?.optJSONObject("message") ?: return null
            if (callMsg.optString("recipient") != name) return null
            return Triple(callMsg, message, name)
        }

        if (recipient != null && recipient.startsWith("canmore.")) {
            val name = when {
                recipient.contains("create_textdoc") -> CANVAS_CREATE_TOOL
                recipient.contains("update_textdoc") -> CANVAS_UPDATE_TOOL
                recipient.contains("comment_textdoc") -> CANVAS_COMMENT_TOOL
                else -> return null
            }
            return Triple(message, message, name)
        }
        return null
    }

    fun parseClaudeConversationJson(
        jsonText: String,
        fallbackTitle: String = "Claude",
        fallbackUrl: String = "https://claude.ai",
        providerLabel: String = "Claude",
        extractionTier: String = "session_api",
        dataLayerSource: String? = null,
        timestampMs: Long = System.currentTimeMillis()
    ): ExtractedTranscript? {
        val root = try { JSONObject(jsonText) } catch (_: Exception) { return null }
        val chatMessages = root.optJSONArray("chat_messages") ?: return null
        val title = root.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: fallbackTitle

        val byUuid = HashMap<String, JSONObject>()
        val rawList = mutableListOf<JSONObject>()
        for (i in 0 until chatMessages.length()) {
            val item = chatMessages.optJSONObject(i) ?: continue
            rawList.add(item)
            val uuid = item.optString("uuid")
            if (uuid.isNotBlank()) byUuid[uuid] = item
        }

        val currentLeaf = root.optString("current_leaf_message_uuid")
        val ordered = if (currentLeaf.isNotBlank() && byUuid.containsKey(currentLeaf)) {
            val branch = mutableListOf<JSONObject>()
            val visited = HashSet<String>()
            var cur: String? = currentLeaf
            while (cur != null && visited.add(cur)) {
                val item = byUuid[cur] ?: break
                branch.add(item)
                val parent = item.optString("parent_message_uuid")
                cur = parent.takeIf {
                    it.isNotBlank() && it != "null" && it != "00000000-0000-4000-8000-000000000000" && byUuid.containsKey(it)
                }
            }
            branch.reverse()
            branch
        } else {
            rawList.sortedBy { it.optInt("index", Int.MAX_VALUE) }
        }

        val messages = mutableListOf<ExtractedMessage>()
        var totalBlocks = 0
        var classifiedBlocks = 0
        val unknownBlocks = mutableListOf<TranscriptIntegrity.UnknownBlock>()
        for (item in ordered) {
            val sender = item.optString("sender").lowercase()
            val role = when (sender) {
                "human", "user" -> "user"
                "assistant" -> "assistant"
                else -> continue
            }
            val segments = mutableListOf<TranscriptSegment>()
            val contentArray = item.optJSONArray("content")
            if (contentArray != null && contentArray.length() > 0) {
                for (j in 0 until contentArray.length()) {
                    val block = contentArray.optJSONObject(j) ?: continue
                    totalBlocks += 1
                    // r317: one total classifier, ported from promptfold, instead of a `when` that had to
                    // remember to count what it did not recognise.
                    when (val kind = ClaudeBlockClassifier.classify(block)) {
                        is ClaudeBlockClassifier.Kind.Text -> {
                            classifiedBlocks += 1
                            val t = ANTML_THINKING_REGEX.replace(kind.text, "").trim()
                            if (t.isNotBlank()) segments.addAll(splitMarkdownIntoSegments(t))
                        }
                        is ClaudeBlockClassifier.Kind.Artifact -> {
                            classifiedBlocks += 1
                            segments.add(
                                TranscriptSegment(type = "text", language = "", content = "**" + kind.filename + "**")
                            )
                            segments.add(
                                TranscriptSegment(type = "code", language = kind.language, content = kind.content)
                            )
                        }
                        is ClaudeBlockClassifier.Kind.Tool -> classifiedBlocks += 1
                        is ClaudeBlockClassifier.Kind.Noise -> classifiedBlocks += 1
                        is ClaudeBlockClassifier.Kind.Unknown -> unknownBlocks.add(
                            TranscriptIntegrity.UnknownBlock(
                                messageUuid = item.optString("uuid"),
                                hint = kind.hint,
                                preview = kind.preview
                            )
                        )
                    }
                }
            } else {
                // The older shape: one flat `text` field, which is one block and one classification.
                totalBlocks += 1
                classifiedBlocks += 1
                val flat = ANTML_THINKING_REGEX.replace(item.optString("text"), "").trim()
                if (flat.isNotBlank()) segments.addAll(splitMarkdownIntoSegments(flat))
            }

            val attachments = item.optJSONArray("attachments")
            if (attachments != null) {
                for (a in 0 until attachments.length()) {
                    val att = attachments.optJSONObject(a) ?: continue
                    val fname = att.optString("file_name").takeIf { it.isNotBlank() && it != "null" }
                    if (fname != null) {
                        segments.add(
                            TranscriptSegment(type = "text", language = "", content = "- Attachment: " + fname)
                        )
                    }
                }
            }

            val kept = segments.filter { it.content.isNotBlank() }
            if (kept.isEmpty()) continue
            messages.add(ExtractedMessage(role = role, segments = kept))
        }

        if (messages.isEmpty()) return null
        val codeCount = messages.sumOf { m -> m.segments.count { it.type == "code" } }
        // r317: the report replaces the single closing sentence r312 wrote. It says how many blocks there
        // were, how many were understood, and what the ones that were not actually were.
        val integrity = TranscriptIntegrity.of(
            totalBlocks = totalBlocks,
            classifiedBlocks = classifiedBlocks,
            unknown = unknownBlocks
        )
        val markdown = formatTranscriptMarkdown(
            providerLabel = providerLabel,
            sourceUrl = fallbackUrl,
            pageTitle = title,
            messages = messages,
            timestampMs = timestampMs,
            extractionTier = extractionTier,
            dataLayerSource = dataLayerSource,
            integrity = integrity
        )
        return ExtractedTranscript(
            providerId = "claude",
            providerLabel = providerLabel,
            sourceUrl = fallbackUrl,
            pageTitle = title,
            messages = messages,
            codeBlockCount = codeCount,
            markdownContent = markdown,
            usedHeuristicFallback = false,
            extractionTier = extractionTier,
            dataLayerSource = dataLayerSource
        )
    }


    /**
     * Pure Kotlin parser for DeepSeek `/api/v0/chat/history_messages?chat_session_id=<id>&cache_version=0` JSON.
     * Enforces API envelope `code`/`biz_code` validation when present, walks the active branch via
     * `current_message_id`, extracts `REQUEST`/`RESPONSE`/`FILE` fragments (or legacy flat `content`),
     * strips `THINK` / `<think>` reasoning, and resolves `SEARCH.results` citations & `**Sources:**`.
     */
    fun parseDeepSeekHistoryJson(
        jsonText: String,
        /** r318: when given, every fragment the parser looks at is recorded, so the file can report them. */
        blockCounter: TranscriptIntegrity.BlockCounter? = null,
        fallbackTitle: String = "DeepSeek",
        fallbackUrl: String = "https://chat.deepseek.com",
        /**
         * r278: the payload reaches this parser from the data layer's raw body, not from an in-page
         * normaliser (r291 removed that branch), so the tier is a parameter instead of a constant. The
         * default keeps every existing caller and test on the label it had.
         */
        extractionTier: String = "session_api",
        dataLayerSource: String? = null
    ): ExtractedTranscript? {
        val root = try { JSONObject(jsonText) } catch (_: Exception) { return null }
        if (root.has("code") && root.optInt("code", 0) != 0) return null
        val dataObj = root.optJSONObject("data")
        if (dataObj != null && dataObj.has("biz_code") && dataObj.optInt("biz_code", 0) != 0) return null
        val bizData = dataObj?.optJSONObject("biz_data")
            ?: root.optJSONObject("biz_data")
            ?: dataObj
            ?: root
        // r338: the source probes three locations for the message array before giving up -
        // `biz_data.chat_messages`, `biz_data.messages`, `data.messages` (promptfold deepseek-api.ts:48-55) - and
        // this parser read only the first, so a payload of either other shape was dropped to the DOM.
        val chatMessages = bizData.optJSONArray("chat_messages")
            ?: bizData.optJSONArray("messages")
            ?: dataObj?.optJSONArray("messages")
            ?: return null
        val sessionObj = bizData.optJSONObject("chat_session")
        val sessionTitle = sessionObj?.optString("title")
            ?.takeIf { it.isNotBlank() && it != "null" && it != "Untitled Chat" }
            ?: fallbackTitle

        val rawItems = mutableListOf<JSONObject>()
        val byId = HashMap<String, JSONObject>()
        for (i in 0 until chatMessages.length()) {
            val item = chatMessages.optJSONObject(i) ?: continue
            rawItems.add(item)
            val msgId = item.opt("message_id")?.takeIf { it != JSONObject.NULL }?.toString()
            if (!msgId.isNullOrBlank()) byId[msgId] = item
        }

        val currentMsgId = sessionObj?.opt("current_message_id")
            ?.takeIf { it != JSONObject.NULL }
            ?.toString()
            ?.takeIf { it.isNotBlank() }
        val ordered = if (!currentMsgId.isNullOrBlank() && byId.containsKey(currentMsgId)) {
            val branch = mutableListOf<JSONObject>()
            val visited = HashSet<String>()
            var cur: String? = currentMsgId
            while (cur != null && visited.add(cur)) {
                val item = byId[cur] ?: break
                branch.add(item)
                val parentId = item.opt("parent_id")?.takeIf { it != JSONObject.NULL }?.toString()
                cur = parentId?.takeIf { it.isNotBlank() && byId.containsKey(it) }
            }
            branch.reverse()
            branch
        } else {
            rawItems
        }

        data class DsSearchSource(val citeIndex: Int?, val title: String?, val url: String, val siteName: String?)

        val messages = mutableListOf<ExtractedMessage>()
        for (item in ordered) {
            val roleRaw = item.optString("role").lowercase()
            val role = when (roleRaw) {
                "user", "human" -> "user"
                "assistant", "model" -> "assistant"
                else -> continue
            }

            val searchSources = mutableListOf<DsSearchSource>()
            val attachmentNames = LinkedHashSet<String>()
            val fragmentBodyParts = mutableListOf<String>()

            fun collectFileObject(fileObj: JSONObject?) {
                if (fileObj == null) return
                val fname = listOf("file_name", "name", "filename", "title", "content")
                    .firstNotNullOfOrNull { key ->
                        fileObj.optString(key).takeIf { it.isNotBlank() && it != "null" }
                    }
                if (fname != null) attachmentNames.add(fname)
            }

            val itemFiles = item.optJSONArray("files")
            if (itemFiles != null) {
                for (fi in 0 until itemFiles.length()) {
                    collectFileObject(itemFiles.optJSONObject(fi))
                }
            }

            val fragments = item.optJSONArray("fragments")
            if (fragments != null && fragments.length() > 0) {
                for (j in 0 until fragments.length()) {
                    val frag = fragments.optJSONObject(j) ?: continue
                    val fragType = frag.optString("type").uppercase()
                    blockCounter?.record(
                        ProviderBlockClassifier.deepSeek(fragType),
                        item.optString("message_id")
                    )
                    when (fragType) {
                        "THINK" -> continue
                        "SEARCH" -> {
                            val results = frag.optJSONArray("results")
                            if (results != null) {
                                for (rIdx in 0 until results.length()) {
                                    val rObj = results.optJSONObject(rIdx) ?: continue
                                    val rUrl = rObj.optString("url").takeIf { it.isNotBlank() && it != "null" } ?: continue
                                    val rTitle = rObj.optString("title").takeIf { it.isNotBlank() && it != "null" }
                                    val rSite = rObj.optString("site_name").takeIf { it.isNotBlank() && it != "null" }
                                    val citeIdx = if (rObj.has("cite_index")) rObj.optInt("cite_index", rIdx + 1) else (rIdx + 1)
                                    searchSources.add(DsSearchSource(citeIdx, rTitle, rUrl, rSite))
                                }
                            }
                        }
                        "FILE" -> {
                            val fragFiles = frag.optJSONArray("files")
                            if (fragFiles != null && fragFiles.length() > 0) {
                                for (fi in 0 until fragFiles.length()) {
                                    collectFileObject(fragFiles.optJSONObject(fi))
                                }
                            } else {
                                collectFileObject(frag)
                            }
                        }
                        else -> {
                            val content = frag.optString("content").takeIf { it.isNotBlank() && it != "null" }
                            if (content != null) fragmentBodyParts.add(content)
                        }
                    }
                }
            }

            var bodyText = if (fragmentBodyParts.isNotEmpty()) {
                fragmentBodyParts.joinToString("\n\n")
            } else {
                item.optString("content").takeIf { it != "null" }.orEmpty()
            }
            bodyText = DEEPSEEK_THINK_TAG_REGEX.replace(bodyText, "").trim()

            if (role == "assistant" && searchSources.isNotEmpty()) {
                if (bodyText.isNotBlank()) {
                    bodyText = DEEPSEEK_CITATION_REGEX.replace(bodyText) { match ->
                        val num = match.groupValues[1].toIntOrNull()
                        val src = if (num != null) {
                            searchSources.firstOrNull { it.citeIndex == num }
                                ?: searchSources.getOrNull(num - 1)
                        } else null
                        if (src != null) {
                            "(${formatSourceLink(src.title, src.url, src.siteName)})"
                        } else {
                            match.value
                        }
                    }
                }
                val seenUrls = HashSet<String>()
                val dedupedSources = searchSources.filter { seenUrls.add(it.url) }
                if (dedupedSources.isNotEmpty()) {
                    val srcSection = buildString {
                        append("**Sources:**\n\n")
                        append(dedupedSources.joinToString("\n") { s ->
                            "- ${formatSourceLink(s.title, s.url, s.siteName)}"
                        })
                    }
                    bodyText = if (bodyText.isNotBlank()) "${bodyText.trimEnd()}\n\n$srcSection" else srcSection
                }
            }

            if (attachmentNames.isNotEmpty()) {
                val attLines = attachmentNames.joinToString("\n") { "- Attachment: $it" }
                bodyText = if (bodyText.isNotBlank()) "${bodyText.trimEnd()}\n\n$attLines" else attLines
            }

            if (bodyText.isBlank()) continue
            val segments = splitMarkdownIntoSegments(bodyText)
            if (segments.isNotEmpty()) {
                messages.add(ExtractedMessage(role = role, segments = segments))
            }
        }

        if (messages.isEmpty()) return null
        val codeCount = messages.sumOf { m -> m.segments.count { it.type == "code" } }
        val markdown = formatTranscriptMarkdown(
            providerLabel = "DeepSeek",
            sourceUrl = fallbackUrl,
            pageTitle = sessionTitle,
            messages = messages,
            extractionTier = extractionTier,
            dataLayerSource = dataLayerSource,
            integrity = blockCounter?.report()
        )
        return ExtractedTranscript(
            providerId = "deepseek",
            providerLabel = "DeepSeek",
            sourceUrl = fallbackUrl,
            pageTitle = sessionTitle,
            messages = messages,
            codeBlockCount = codeCount,
            markdownContent = markdown,
            usedHeuristicFallback = false,
            extractionTier = extractionTier,
            dataLayerSource = dataLayerSource
        )
    }

    /**
     * Tier 1: Instant same-origin session-API fetch (`credentials: 'include'`) for logged-in
     * ChatGPT (`/c/<id>`, `/g/<gizmo>/c/<id>`, `/share/<id>` + workspace `Chatgpt-Account-Id`),
     * Claude (`/chat/<id>`). DeepSeek is read by PageDataLayer only since r291.
     * Silently falls back (`ok: false, tier: 2`) on guest views, Gemini `batchexecute`, or non-200.
     */
    fun buildSessionApiFetchScript(providerId: String, profile: ScraperProfile? = null): String {
        val safeProvider = JSONObject.quote(providerId.lowercase())
        // r390: the instant harvest decides a turn's role from this provider's own selectors, so they travel into
        // the script. A blank selector means "no evidence", which is a turn this reader drops rather than labels.
        val userSelectorJs = JSONObject.quote(profile?.userMessageSelector.orEmpty())
        val assistantSelectorJs = JSONObject.quote(profile?.assistantMessageSelector.orEmpty())
        
        // Instant Tier 2 DOM extraction for Gemini and Duck.ai - skip API + hydration loop, harvest DOM immediately
        if (providerId.lowercase() == "gemini" || providerId.lowercase() == "duckai") {
            return """
                (function() {
                  try {
                    var providerHint = $safeProvider;
                    var host = String(window.location.hostname || '').toLowerCase();
                    var isGemini = host.indexOf('gemini.google.com') !== -1 || providerHint === 'gemini';
                    var isDuckAi = host.indexOf('duck.ai') !== -1 || providerHint === 'duckai';
                    
                    function querySafe(root, sel) {
                      try { return Array.from((root || document).querySelectorAll(sel) || []); } catch (_) { return []; }
                    }
                    
                    function getShadowText(el) {
                      if (!el) return '';
                      if (el.shadowRoot) {
                        return (el.shadowRoot.textContent || '').trim();
                      }
                      return (el.textContent || '').trim();
                    }
                    
                    function htmlToMarkdown(node) {
                      if (!node) return '';
                      var clone = node.cloneNode(true);
                      // Strip UI chrome: buttons, copy/regenerate/share labels
                      querySafe(clone, 'button, [role="button"], .copy-button, .regenerate-button, .listen-button, .share-button, nav, header, [aria-label*="Copy"], [aria-label*="Listen"], [aria-label*="Share"], [aria-label*="Regenerate"]').forEach(function(n) { if (n && n.remove) n.remove(); });
                      
                      // Convert HTML to markdown
                      function walk(el) {
                        if (!el) return '';
                        if (el.nodeType === 3) return el.textContent || ''; // Text node
                        
                        var tag = (el.tagName || '').toLowerCase();
                        var children = '';
                        for (var i = 0; i < el.childNodes.length; i++) {
                          children += walk(el.childNodes[i]);
                        }
                        
                        // Block elements
                        if (tag === 'h1') return '\n# ' + children + '\n';
                        if (tag === 'h2') return '\n## ' + children + '\n';
                        if (tag === 'h3') return '\n### ' + children + '\n';
                        if (tag === 'h4') return '\n#### ' + children + '\n';
                        if (tag === 'h5') return '\n##### ' + children + '\n';
                        if (tag === 'h6') return '\n###### ' + children + '\n';
                        if (tag === 'p') return children + '\n\n';
                        if (tag === 'br') return '\n';
                        if (tag === 'hr') return '\n---\n';
                        
                        // Code blocks
                        if (tag === 'pre') {
                          var code = el.querySelector('code');
                          if (code) {
                            var lang = '';
                            var codeClass = code.className || '';
                            var langMatch = codeClass.match(/language-(\w+)/);
                            if (langMatch) lang = langMatch[1];
                            var codeText = code.textContent || '';
                            return '\n```' + lang + '\n' + codeText + '\n```\n';
                          }
                          return '\n```\n' + children + '\n```\n';
                        }
                        if (tag === 'code' && el.parentElement && el.parentElement.tagName.toLowerCase() !== 'pre') {
                          return '`' + children + '`';
                        }
                        
                        // Lists
                        if (tag === 'ul' || tag === 'ol') return '\n' + children + '\n';
                        if (tag === 'li') {
                          var marker = el.parentElement && el.parentElement.tagName.toLowerCase() === 'ol' ? '1. ' : '- ';
                          return marker + children + '\n';
                        }
                        
                        // Inline formatting
                        if (tag === 'strong' || tag === 'b') return '**' + children + '**';
                        if (tag === 'em' || tag === 'i') return '*' + children + '*';
                        if (tag === 'a') return '[' + children + '](' + (el.getAttribute('href') || '') + ')';
                        if (tag === 'blockquote') return '\n> ' + children.replace(/\n/g, '\n> ') + '\n';
                        
                        // Default: return children
                        return children;
                      }
                      
                      var md = walk(clone);
                      // Clean up multiple newlines
                      md = md.replace(/\n{3,}/g, '\n\n').trim();
                      return md;
                    }
                    
                    // For Gemini: use incremental scroll-and-harvest that logs turn counts
                    if (isGemini) {
                      window.__multiAiGeminiIncrementalState = {
                        messages: [],
                        processedNodes: new Set(),
                        scrollStep: 0,
                        done: false,
                        harvestVisibleTurns: null
                      };
                      
                      var harvestVisibleTurns = function() {
                        var state = window.__multiAiGeminiIncrementalState;
                        
                        // Gemini selectors: user-query, model-response custom elements + data-test-id fallbacks
                        var userNodes = querySafe(document, 'user-query, .user-query-container, [data-test-id="user-query"], .query-text');
                        var assistantNodes = querySafe(document, 'model-response, .model-response-text, message-content, .markdown, [data-test-id="model-response"]');
                        
                        // Broad fallback: main text blocks
                        if (userNodes.length === 0 && assistantNodes.length === 0) {
                          var mainContainer = document.querySelector('main') || document.querySelector('infinite-scroller') || document.body;
                          var allBlocks = querySafe(mainContainer, 'article, [class*="message"], [class*="turn"], [class*="user"], [class*="model"], div[data-testid], section');
                          allBlocks.forEach(function(block) {
                            if (state.processedNodes.has(block)) return;
                            var txt = getShadowText(block);
                            if (!txt || txt.length < 10) return;
                            var className = (block.className || '').toLowerCase();
                            var testId = (block.getAttribute('data-testid') || '').toLowerCase();
                            var role = (className.indexOf('user') !== -1 || testId.indexOf('user') !== -1) ? 'user' : 'assistant';
                            state.messages.push({ role: role, content: htmlToMarkdown(block) });
                            state.processedNodes.add(block);
                          });
                        } else {
                          // Primary path: collect in DOM order, shadowRoot traversal
                          var allTurns = [];
                          userNodes.forEach(function(n) { 
                            if (!state.processedNodes.has(n)) {
                              allTurns.push({ node: n, role: 'user' });
                              state.processedNodes.add(n);
                            }
                          });
                          assistantNodes.forEach(function(n) { 
                            if (!state.processedNodes.has(n)) {
                              allTurns.push({ node: n, role: 'assistant' });
                              state.processedNodes.add(n);
                            }
                          });
                          allTurns.sort(function(a, b) {
                            return (a.node.compareDocumentPosition(b.node) & Node.DOCUMENT_POSITION_FOLLOWING) ? -1 : 1;
                          });
                          allTurns.forEach(function(t) {
                            var md = htmlToMarkdown(t.node);
                            if (md) state.messages.push({ role: t.role, content: md });
                          });
                        }
                        
                        // Log turn count to DiagnosticRecorder via Android bridge if available
                        if (window.DiagnosticRecorderBridge && window.DiagnosticRecorderBridge.updateTurnCount) {
                          window.DiagnosticRecorderBridge.updateTurnCount(state.messages.length);
                        }
                        
                        return state.messages.length;
                      };
                      
                      window.__multiAiGeminiIncrementalState.harvestVisibleTurns = harvestVisibleTurns;
                      
                      // Initial harvest
                      var initialCount = harvestVisibleTurns();
                      
                      // For Gemini, we need to scroll to hydrate more content
                      // Start the scroll-up hydration loop
                      window.__multiAiHydrationState = {
                        done: false,
                        historyBoundaryReached: false,
                        virtualizedSweepComplete: false,
                        timer: null,
                        scrollStep: 0
                      };
                      
                      // Return started=false to trigger Tier 2 scroll hydration, but with our incremental harvester active
                      window.__multiAiSessionFetchState = { done: false, ok: false, tier: 2 };
                      return JSON.stringify({ started: false, supported: false, immediate: false, tier: 2, initialTurnCount: initialCount });
                    }
                    
                    // Duck.ai: instant harvest (no virtualization)
                    var messages = [];
                    // r390: how many turns were read but had no role this reader could establish. They are dropped,
                    // not guessed, and the count travels into the file's header.
                    var unclassifiedTurns = 0;
                    if (isDuckAi) {
                      var USER_SEL = $userSelectorJs;
                      var ASSISTANT_SEL = $assistantSelectorJs;
                      // A turn's role comes from this provider's own selectors or from the page's own role
                      // attribute, never from its position in the list. The old body ended with
                      // `roleAttr.indexOf('user') !== -1 ? 'user' : 'assistant'`, so every turn matched by the
                      // `article` fallback - which carries neither attribute - was written as an assistant turn,
                      // including the user's own questions.
                      function roleOf(node) {
                        var user = false, assistant = false;
                        try { user = !!(USER_SEL && node.matches && node.matches(USER_SEL)); } catch (_) {}
                        try { assistant = !!(ASSISTANT_SEL && node.matches && node.matches(ASSISTANT_SEL)); } catch (_) {}
                        if (user && !assistant) return 'user';
                        if (assistant && !user) return 'assistant';
                        // Both or neither: the page's own attribute decides, and if it says nothing there is no role.
                        var attr = ((node.getAttribute && (node.getAttribute('data-role') || node.getAttribute('data-testid'))) || '').toLowerCase();
                        if (attr.indexOf('user') !== -1) return 'user';
                        if (attr.indexOf('assistant') !== -1) return 'assistant';
                        return '';
                      }
                      var candidates = [];
                      // r397: Duck.ai's answers render in [data-citation-scope] and carry no role attribute at all - the pair the
                    // profile shipped with matched nothing, which is why his capture read no turns while the answer sat on
                    // the page. The site's own markdown scope is the assistant marker.
                    var allMessages = querySafe(document, '[data-role="user"], [data-testid="user-message"], [data-role="assistant"], [data-testid="assistant-message"], [data-citation-scope], article');
                      allMessages.forEach(function(msg) {
                        var role = roleOf(msg);
                        if (role) { candidates.push({ node: msg, role: role }); return; }
                        // A container that holds both a question and an answer is not a turn; the turns inside it
                        // are. Expanding it is still evidence from the provider's own selectors, not a guess.
                        var innerUser = [];
                        var innerAssistant = [];
                        try { innerUser = querySafe(msg, USER_SEL); } catch (_) {}
                        try { innerAssistant = querySafe(msg, ASSISTANT_SEL); } catch (_) {}
                        if (innerUser.length || innerAssistant.length) {
                          innerUser.forEach(function(node) { candidates.push({ node: node, role: 'user' }); });
                          innerAssistant.forEach(function(node) { candidates.push({ node: node, role: 'assistant' }); });
                          return;
                        }
                        unclassifiedTurns++;
                      });
                      // A node that contains another candidate is the wrapper, not the turn.
                      var flat = candidates;
                      candidates = flat.filter(function(candidate) {
                        return !flat.some(function(other) {
                          return other !== candidate && candidate.node.contains && candidate.node.contains(other.node);
                        });
                      });
                      candidates.forEach(function(candidate) {
                        var md = htmlToMarkdown(candidate.node);
                        if (md) messages.push({ role: candidate.role, content: md });
                      });
                    }
                    
                    if (messages.length === 0) {
                      window.__multiAiSessionFetchState = { done: true, ok: false, tier: 2, error: 'no_turns_found' };
                      return JSON.stringify({ started: false, supported: false, immediate: true, tier: 2 });
                    }
                    
                    // Send JSON immediately for Duck.ai
                    var payload = {
                      title: document.title || 'Chat',
                      url: String(window.location.href || ''),
                      usedHeuristicFallback: false,
                      extractionTier: 'instant_dom',
                      messages: messages,
                      unclassifiedTurns: unclassifiedTurns
                    };
                    
                    window.__multiAiSessionFetchState = { done: true, ok: true, tier: 1, payload: JSON.stringify(payload) };
                    return JSON.stringify({ started: true, supported: true, immediate: true, tier: 1 });
                  } catch (e) {
                    window.__multiAiSessionFetchState = { done: true, ok: false, tier: 2, error: String(e) };
                    return JSON.stringify({ started: false, supported: false, immediate: true, tier: 2 });
                  }
                })();
            """.trimIndent()
        }
        
        return """
            (function() {
              try {
                var providerHint = $safeProvider;
                var href = String(window.location.href || '');
                var host = String(window.location.hostname || '').toLowerCase();
                var path = String(window.location.pathname || '');

                if (typeof fetch !== 'function') {
                  window.__multiAiSessionFetchState = { done: true, ok: false, tier: 2 };
                  return JSON.stringify({ started: false, supported: false, immediate: true, tier: 2 });
                }

                var isChatGpt = host.indexOf('chatgpt.com') !== -1 || host.indexOf('chat.openai.com') !== -1 || providerHint === 'chatgpt';
                var isClaude = host.indexOf('claude.ai') !== -1 || providerHint === 'claude';

                var isChatGptShare = isChatGpt && path.indexOf('/share') === 0 && !/\/continue\/?$/.test(path);
                var chatGptMatch = isChatGpt
                  ? (path.match(/^\/(?:share(?:\/[a-z]+)?|c|g\/[a-z0-9-]+\/c)\/([a-zA-Z0-9-]+)/i))
                  : null;
                var claudeMatch = isClaude ? path.match(/^\/chat\/([a-zA-Z0-9-]+)/) : null;

                // Guest /uc/ URLs, home pages skip straight to Tier 2
                if (!chatGptMatch && !claudeMatch) {
                  window.__multiAiSessionFetchState = { done: true, ok: false, tier: 2 };
                  return JSON.stringify({ started: false, supported: false, immediate: true, tier: 2 });
                }

                var state = { done: false, ok: false, tier: 1, source: '', payload: null };
                window.__multiAiSessionFetchState = state;

                function splitSegments(rawText) {
                  var text = String(rawText || '').trim();
                  if (!text) return [];
                  var segments = [];
                  var regex = /(`{3,})([a-zA-Z0-9_+.-]*)\s*\n([\s\S]*?)\n?\1/g;
                  var lastIdx = 0;
                  var m;
                  while ((m = regex.exec(text)) !== null) {
                    if (m.index > lastIdx) {
                      var before = text.slice(lastIdx, m.index).trim();
                      if (before) segments.push({ type: 'text', language: '', content: before });
                    }
                    var codeBody = (m[3] || '').replace(/^\n+|\n+$/g, '');
                    if (codeBody.length > 0) {
                      segments.push({ type: 'code', language: (m[2] || '').toLowerCase(), content: codeBody });
                    }
                    lastIdx = regex.lastIndex;
                  }
                  if (lastIdx < text.length) {
                    var tail = text.slice(lastIdx).trim();
                    if (tail) segments.push({ type: 'text', language: '', content: tail });
                  }
                  return segments;
                }

                function fetchJsonWithTimeout(url, options, timeoutMs) {
                  var ctrl = typeof AbortController !== 'undefined' ? new AbortController() : null;
                  var timer = ctrl ? setTimeout(function() { try { ctrl.abort(); } catch (_) {} }, timeoutMs || 3500) : null;
                  var opts = Object.assign({ credentials: 'include' }, options || {});
                  if (ctrl) opts.signal = ctrl.signal;
                  return fetch(url, opts).then(function(res) {
                    if (timer) clearTimeout(timer);
                    if (!res || !res.ok) throw new Error('HTTP ' + (res ? res.status : 0));
                    return res.json();
                  }, function(err) {
                    if (timer) clearTimeout(timer);
                    throw err;
                  });
                }

                function finishFail() {
                  state.ok = false;
                  state.tier = 2;
                  state.payload = null;
                  state.done = true;
                }

                function finishSuccess(title, source, messages, unread) {
                  if (!messages || !messages.length) {
                    finishFail();
                    return;
                  }
                  state.ok = true;
                  state.tier = 1;
                  state.source = source;
                  state.payload = JSON.stringify({
                    title: title || document.title || '',
                    url: href,
                    usedHeuristicFallback: false,
                    extractionTier: 'session_api',
                    messages: messages,
                    // r328: the block types the payload declared and this reader did not read. The names are
                    // the payload's own; nothing here is a taxonomy this app invented.
                    unread: unread || {}
                  });
                  state.done = true;
                }

                function normalizeCitationTextJs(str) {
                  return String(str || '')
                    .replace(/[\u00A0\u202F\u2007\u2060]/g, ' ')
                    .replace(/[\u2010-\u2015\u2212]/g, '-')
                    .replace(/[\uE203\uE204]/g, '');
                }

                function escMdText(s) {
                  return String(s || '').replace(/\\/g, '\\\\').replace(/\[/g, '\\[').replace(/\]/g, '\\]').replace(/\n/g, ' ');
                }

                function escMdUrl(s) {
                  return String(s || '').replace(/</g, '%3C').replace(/>/g, '%3E').replace(/\n/g, '');
                }

                function fmtSourceLink(src) {
                  var label = (src && (src.attribution || src.title || src.url)) ? String(src.attribution || src.title || src.url).trim() : 'Source';
                  var u = src && src.url ? String(src.url).trim() : '';
                  if (!u) return escMdText(label);
                  return '[' + escMdText(label) + '](<' + escMdUrl(u) + '>)';
                }

                function cleanChatGptCitationsJs(input, metadata) {
                  var out = normalizeCitationTextJs(input);
                  var refs = (metadata && Array.isArray(metadata.content_references)) ? metadata.content_references : [];
                  var nonFootnote = refs.filter(function(r) { return r && r.type !== 'sources_footnote'; });
                  nonFootnote.sort(function(a, b) {
                    return ((b.matched_text || '').length) - ((a.matched_text || '').length);
                  });
                  var fileReps = [];
                  for (var ri = 0; ri < nonFootnote.length; ri++) {
                    var ref = nonFootnote[ri];
                    if (!ref.matched_text) continue;
                    if (ref.type === 'client_defined_widget' && ref.data && ref.data.widget_type === 'code_block') continue;
                    if (ref.type === 'url') continue;
                    var matched = normalizeCitationTextJs(ref.matched_text);
                    if (!matched) continue;
                    var rep = '';
                    if (ref.type === 'client_defined_widget' && ref.data && ref.data.widget_type === 'charts_widget_v2') {
                      var ch = ref.data.content || {};
                      if (ch.xKey && Array.isArray(ch.series) && ch.series.length && Array.isArray(ch.data) && ch.data.length) {
                        var hdr = [ch.xKey].concat(ch.series.map(function(sr) { return sr.label || sr.dataKey; }));
                        var rows = ch.data.map(function(pt, pi) {
                          var fmt = ch.formattedData && ch.formattedData[pi];
                          var cells = [pt[ch.xKey]].concat(ch.series.map(function(sr) {
                            if (fmt && fmt[sr.dataKey] != null) return fmt[sr.dataKey];
                            return pt[sr.dataKey] == null ? '' : String(pt[sr.dataKey]) + (sr.valueSuffix || '');
                          }));
                          return '| ' + cells.map(function(v) { return String(v == null ? '' : v).replace(/\|/g, '\\|').replace(/\n/g, ' '); }).join(' | ') + ' |';
                        });
                        var tbl = '| ' + hdr.join(' | ') + ' |\n| ' + hdr.map(function() { return '---'; }).join(' | ') + ' |\n' + rows.join('\n');
                        rep = (ch.meta && ch.meta.description) ? (String(ch.meta.description).trim() + '\n\n' + tbl) : tbl;
                      }
                    } else if (ref.type === 'client_defined_widget' && ref.data && ref.data.widget_type === 'writing_block') {
                      var wBody = typeof ref.data.content === 'string' ? ref.data.content.trim() : '';
                      var wSubj = typeof ref.data.subject === 'string' ? ref.data.subject.trim() : '';
                      rep = wSubj ? ('**' + escMdText(wSubj) + '**' + (wBody ? '\n\n' + wBody : '')) : wBody;
                    } else if (ref.type === 'image_group' || ref.type === 'image_v2') {
                      var imgs = (ref.images || []).map(function(en) {
                        var im = en.image_result || en;
                        var src = im && im.content_url ? String(im.content_url).trim() : '';
                        if (!src) return '';
                        var md = '![' + escMdText((im.title || 'Image').trim()) + '](<' + escMdUrl(src) + '>)';
                        return im.url ? ('[' + md + '](<' + escMdUrl(String(im.url).trim()) + '>)') : md;
                      }).filter(Boolean).join('\n\n');
                      rep = imgs || String(ref.alt || '').replace(/\[([^\]]*)\]\(\)/g, '${'$'}1');
                    } else {
                      var srcs = [];
                      (ref.items || []).forEach(function(it) {
                        srcs.push(it);
                        if (Array.isArray(it.supporting_websites)) it.supporting_websites.forEach(function(sw) { srcs.push(sw); });
                      });
                      (ref.fallback_items || []).forEach(function(fi) { srcs.push(fi); });
                      if (!srcs.length && ref.type === 'file' && ref.name) srcs.push({ title: ref.name });
                      if (!srcs.length && (ref.url || ref.title || ref.attribution)) srcs.push(ref);
                      if (!srcs.length && Array.isArray(ref.safe_urls)) ref.safe_urls.filter(Boolean).forEach(function(u) { srcs.push({ title: u, url: u }); });
                      var seenSrc = {};
                      var dedup = [];
                      srcs.forEach(function(s) {
                        var k = (s && (s.url || s.attribution || s.title)) ? String(s.url || s.attribution || s.title).trim() : '';
                        if (k && !seenSrc[k]) { seenSrc[k] = true; dedup.push(s); }
                      });
                      rep = dedup.length
                        ? ('(' + dedup.map(fmtSourceLink).join(', ') + ')')
                        : String(ref.alt || '').replace(/\[([^\]]*)\]\(\)/g, '${'$'}1');
                    }
                    out = out.split(matched).join(rep);
                    if (ref.type === 'file' && rep && fileReps.indexOf(rep) === -1) fileReps.push(rep);
                  }
                  out = out.replace(/^:::writing\{([^}\n]*)\}[ \t]*\n([\s\S]*?)\n:::[ \t]*$/gm, function(_, attrs, content) {
                    var sm = /(?:^|\s)subject="([^"]*)"/.exec(attrs || '');
                    var subj = sm && sm[1] ? sm[1].trim() : '';
                    var body = String(content || '').trim();
                    return subj ? ('**' + escMdText(subj) + '**' + (body ? '\n\n' + body : '')) : body;
                  });
                  fileReps.forEach(function(fr) {
                    var esc = fr.replace(/[.*+?^${'$'}()|[\]\\]/g, '\\$&');
                    out = out.replace(new RegExp(esc + '(?:\\s*' + esc + ')+', 'g'), fr);
                  });
                  out = out.replace(/\uE200url\uE202([^\uE200\uE201\uE202]*)\uE202([^\uE200\uE201\uE202]+)\uE201/g, function(_, l, u) {
                    return fmtSourceLink({ title: l, url: u });
                  });
                  out = out.replace(/\uE200entity\uE202([^\uE200\uE201]*)\uE201/g, function(m, d) {
                    try { var p = JSON.parse(d); if (Array.isArray(p) && typeof p[1] === 'string') return escMdText(p[1]); } catch (_) {}
                    return m;
                  });
                  out = out.replace(/\uE200image_group\uE202[^\uE200\uE201]*\uE201/g, '');
                  out = out.replace(/\uE200cite(?:\uE202[^\uE200\uE201]*)+\uE201/g, '');
                  var footSources = [];
                  refs.filter(function(r) { return r && r.type === 'sources_footnote'; }).forEach(function(r) {
                    var list = r.sources || r.items || r.fallback_items || (Array.isArray(r.safe_urls) ? r.safe_urls.map(function(u) { return { title: u, url: u }; }) : []);
                    (list || []).forEach(function(s) { footSources.push(s); });
                  });
                  if (footSources.length) {
                    var seenF = {};
                    var uniqF = [];
                    footSources.forEach(function(s) {
                      var k = (s && (s.url || s.attribution || s.title)) ? String(s.url || s.attribution || s.title).trim() : '';
                      if (k && !seenF[k]) { seenF[k] = true; uniqF.push(s); }
                    });
                    if (uniqF.length) {
                      out = out.trimEnd() + '\n\n**Sources:**\n\n' + uniqF.map(function(s) { return '- ' + fmtSourceLink(s); }).join('\n');
                    }
                  }
                  return out.replace(/[\uE200-\uE20F]/g, '');
                }

                function processChatGptConversation(conv) {
                  if (!conv || !conv.mapping) { finishFail(); return; }
                  var startId = conv.current_node;
                  if (!startId) {
                    var keys = Object.keys(conv.mapping);
                    for (var ki = 0; ki < keys.length; ki++) {
                      var kn = conv.mapping[keys[ki]];
                      if (kn && (!kn.children || !kn.children.length)) { startId = keys[ki]; break; }
                    }
                  }
                  if (!startId) { finishFail(); return; }

                  var ordered = [];
                  var visited = {};
                  var cur = startId;
                  while (cur && !visited[cur]) {
                    visited[cur] = true;
                    var node = conv.mapping[cur];
                    if (!node) break;
                    ordered.push({ id: cur, node: node });
                    cur = node.parent || null;
                  }
                  ordered.reverse();

                  var preambleIds = {};
                  for (var pi = 0; pi < ordered.length - 1; pi++) {
                    var pm = ordered[pi].node.message;
                    var nm = ordered[pi + 1].node.message;
                    if (pm && nm && pm.recipient == null && pm.author && pm.author.role === 'assistant' &&
                      pm.content && pm.content.content_type === 'text' &&
                      nm.content && (nm.content.content_type === 'thoughts' || nm.content.content_type === 'reasoning_recap')) {
                      preambleIds[ordered[pi].id] = true;
                    }
                  }

                  // r328: every content_type this reader declines to read is counted under the payload's own
                  // name, so the file can say how many blocks it saw and did not classify.
                  var unread = {};
                  function bumpUnread(kind) {
                    if (!kind) { kind = 'unread'; }
                    unread[kind] = (unread[kind] || 0) + 1;
                  }

                  var pNodes = [];
                  for (var i = 0; i < ordered.length; i++) {
                    var item = ordered[i];
                    var msg = item.node.message;
                    if (!msg || !msg.content) continue;
                    var meta = msg.metadata || {};
                    if (meta.is_visually_hidden_from_conversation || meta.is_thinking_preamble_message || preambleIds[item.id]) continue;
                    if (msg.recipient != null && msg.recipient !== 'all') continue;
                    var role = msg.author && msg.author.role ? String(msg.author.role).toLowerCase() : '';
                    if (role === 'system') continue;
                    var cType = String(msg.content.content_type || 'text').toLowerCase();
                    if (cType === 'thoughts' || cType === 'reasoning_recap' || cType === 'model_editable_context' || cType === 'user_editable_context' || cType === 'tether_browsing_code') { bumpUnread(cType); continue; }
                    if (role === 'tool') {
                      if (msg.author && msg.author.name === 'file_search') { bumpUnread('file_search'); continue; }
                      var hasImg = cType === 'execution_output' && meta.aggregate_result && Array.isArray(meta.aggregate_result.messages) &&
                        meta.aggregate_result.messages.some(function(x) { return x && x.message_type === 'image'; });
                      var hasMultiImg = cType === 'multimodal_text' && Array.isArray(msg.content.parts) &&
                        msg.content.parts.some(function(p) { return p && typeof p === 'object' && p.content_type === 'image_asset_pointer'; });
                      if (!hasImg && !hasMultiImg) { bumpUnread(cType || 'tool'); continue; }
                    } else if (role !== 'user' && role !== 'assistant') {
                      continue;
                    }
                    var normRole = role === 'user' ? 'user' : 'assistant';
                    var partsOut = [];
                    var fallbackMd = meta.model_dil_v2 && typeof meta.model_dil_v2.fallbackMarkdown === 'string' && meta.model_dil_v2.fallbackMarkdown.trim()
                      ? meta.model_dil_v2.fallbackMarkdown : null;
                    if (cType === 'text' && fallbackMd) {
                      partsOut.push(fallbackMd.replace(/<escape>([\s\S]*?)<\/escape>/g, '${'$'}1'));
                    } else if (cType === 'code') {
                      var codeText = String(msg.content.text || '').replace(/^\n+|\n+$/g, '');
                      if (codeText) partsOut.push('```' + (msg.content.language || '') + '\n' + codeText + '\n```');
                    } else if (cType === 'tether_quote') {
                      var qTxt = msg.content.title || msg.content.text || '';
                      if (qTxt) partsOut.push('> ' + qTxt);
                    } else if (cType === 'tether_browsing_display') {
                      var ml = meta._cite_metadata && meta._cite_metadata.metadata_list;
                      if (Array.isArray(ml) && ml.length) {
                        partsOut.push(ml.map(function(e) { return '> [' + escMdText(e.title || 'Source') + '](<' + escMdUrl(e.url || '') + '>)'; }).join('\n'));
                      }
                    } else if (cType === 'execution_output') {
                      if (meta.aggregate_result && Array.isArray(meta.aggregate_result.messages)) {
                        var imgsOut = meta.aggregate_result.messages.filter(function(m) { return m && m.message_type === 'image'; }).map(function() { return '[image]'; });
                        if (imgsOut.length) partsOut.push(imgsOut.join('\n'));
                      } else if (msg.content.text) {
                        partsOut.push('Result:\n```\n' + msg.content.text + '\n```');
                      }
                    } else if (Array.isArray(msg.content.parts)) {
                      for (var p = 0; p < msg.content.parts.length; p++) {
                        var part = msg.content.parts[p];
                        if (typeof part === 'string' && part.length) partsOut.push(part);
                        else if (part && typeof part === 'object') {
                          if (part.content_type === 'image_asset_pointer') partsOut.push('[image]');
                          else if (part.content_type === 'audio_transcription' && part.text) partsOut.push('[audio] ' + part.text);
                          else if (part.content_type !== 'audio_asset_pointer' && part.content_type !== 'real_time_user_audio_video_asset_pointer' && (part.text || part.content)) {
                            partsOut.push(String(part.text || part.content));
                          } else { bumpUnread(part.content_type || 'part'); }
                        }
                      }
                    } else if (typeof msg.content.text === 'string' && msg.content.text) {
                      partsOut.push(msg.content.text);
                    }
                    var atts = Array.isArray(meta.attachments) ? meta.attachments.filter(function(a) {
                      return a && a.name && !(a.mime_type && a.mime_type.indexOf('image/') === 0);
                    }).map(function(a) { return a.name; }) : [];
                    if (!partsOut.join('').trim() && !atts.length) continue;
                    pNodes.push({
                      role: normRole,
                      recipient: msg.recipient || null,
                      channel: msg.channel || null,
                      cType: cType,
                      automationId: meta.automation_id || null,
                      parts: partsOut,
                      meta: meta,
                      atts: atts
                    });
                  }

                  var merged = [];
                  for (var mi = 0; mi < pNodes.length; mi++) {
                    var curN = pNodes[mi];
                    var prevN = merged.length ? merged[merged.length - 1] : null;
                    if (prevN && prevN.role === 'assistant' && curN.role === 'assistant' &&
                      prevN.recipient === 'all' && curN.recipient === 'all' &&
                      prevN.cType === 'text' && curN.cType === 'text' && !curN.automationId &&
                      prevN.parts.length && curN.parts.length) {
                      var prevTail = prevN.parts[prevN.parts.length - 1] || '';
                      var sep = (prevN.channel !== curN.channel || /(?:^|\n):::[ \t]*$/.test(prevTail)) ? '\n\n' : '';
                      prevN.parts[prevN.parts.length - 1] += sep + curN.parts[0];
                      for (var pk = 1; pk < curN.parts.length; pk++) prevN.parts.push(curN.parts[pk]);
                      if (Array.isArray(curN.meta.content_references) && curN.meta.content_references.length) {
                        prevN.meta.content_references = (prevN.meta.content_references || []).concat(curN.meta.content_references);
                      }
                      if (Array.isArray(curN.atts) && curN.atts.length) prevN.atts = prevN.atts.concat(curN.atts);
                    } else {
                      merged.push(curN);
                    }
                  }

                  var messages = [];
                  for (var fi = 0; fi < merged.length; fi++) {
                    var mn = merged[fi];
                    var joined = mn.parts.filter(Boolean).join(mn.parts.length > 1 && mn.recipient === 'all' ? '' : '\n\n');
                    var cleaned = mn.role === 'assistant' ? cleanChatGptCitationsJs(joined, mn.meta) : normalizeCitationTextJs(joined);
                    if (mn.atts && mn.atts.length) {
                      var attStr = mn.atts.map(function(n) { return '- Attachment: ' + n; }).join('\n');
                      cleaned = cleaned.trim() ? (cleaned.trimEnd() + '\n\n' + attStr) : attStr;
                    }
                    var segs = splitSegments(cleaned);
                    if (segs.length > 0) messages.push({ role: mn.role, segments: segs });
                  }
                  finishSuccess(conv.title, 'chatgpt_backend_api', messages, unread);
                }

                if (chatGptMatch) {
                  var convId = chatGptMatch[1];
                  if (isChatGptShare) {
                    try {
                      var loaderData = window.__reactRouterContext && window.__reactRouterContext.state && window.__reactRouterContext.state.loaderData;
                      var shareData = loaderData && loaderData['routes/share.${'$'}shareId.(${'$'}action)'] && loaderData['routes/share.${'$'}shareId.(${'$'}action)'].serverResponse && loaderData['routes/share.${'$'}shareId.(${'$'}action)'].serverResponse.data;
                      if (shareData && shareData.mapping) {
                        processChatGptConversation(shareData);
                        return JSON.stringify({ started: true, supported: true, immediate: true, tier: 1, provider: 'chatgpt' });
                      }
                    } catch (_) {}
                  }

                  fetchJsonWithTimeout('/api/auth/session', {}, 2500).then(function(session) {
                    var token = session && session.accessToken ? session.accessToken : '';
                    var headers = token ? { 'Authorization': 'Bearer ' + token, 'X-Authorization': 'Bearer ' + token } : {};
                    var wsCookieMatch = String(document.cookie || '').match(/(^|;)\s*_account\s*=\s*([^;]+)/);
                    var wsId = wsCookieMatch ? wsCookieMatch[2] : '';
                    var accountPromise = (token && wsId)
                      ? fetchJsonWithTimeout('/api/accounts/check/v4-2023-04-27', { headers: headers }, 2000).then(function(ac) {
                          var acc = ac && ac.accounts && ac.accounts[wsId];
                          return (acc && acc.account && acc.account.account_id) ? acc.account.account_id : '';
                        }).catch(function() { return ''; })
                      : Promise.resolve('');
                    return accountPromise.then(function(accountId) {
                      if (accountId) headers['Chatgpt-Account-Id'] = accountId;
                      var endpoint = isChatGptShare
                        ? ('/backend-api/share/' + encodeURIComponent(convId))
                        : ('/backend-api/conversation/' + encodeURIComponent(convId));
                      return fetchJsonWithTimeout(endpoint, { headers: headers }, 3500);
                    });
                  }).then(processChatGptConversation).catch(finishFail);
                  return JSON.stringify({ started: true, supported: true, immediate: false, tier: 1, provider: 'chatgpt' });
                }

                if (claudeMatch) {
                  var claudeId = claudeMatch[1];
                  fetchJsonWithTimeout('/api/organizations', {}, 2500).then(function(orgs) {
                    if (!Array.isArray(orgs) || !orgs.length) throw new Error('no orgs');
                    var selectedOrg = orgs.find(function(o) {
                      return Array.isArray(o.capabilities) && o.capabilities.indexOf('chat') !== -1;
                    }) || orgs[0];
                    var orgId = selectedOrg && selectedOrg.uuid;
                    if (!orgId) throw new Error('missing org uuid');
                    return fetchJsonWithTimeout('/api/organizations/' + encodeURIComponent(orgId) + '/chat_conversations/' + encodeURIComponent(claudeId) + '${DataLayerRoutes.CLAUDE_CONVERSATION_QUERY}', {}, 3500);
                  }).then(function(conv) {
                    if (!conv || !Array.isArray(conv.chat_messages)) { finishFail(); return; }
                    var byUuid = {};
                    conv.chat_messages.forEach(function(m) { if (m && m.uuid) byUuid[m.uuid] = m; });
                    var ordered = [];
                    if (conv.current_leaf_message_uuid && byUuid[conv.current_leaf_message_uuid]) {
                      var seenUuid = {};
                      var curId = conv.current_leaf_message_uuid;
                      while (curId && !seenUuid[curId] && byUuid[curId]) {
                        seenUuid[curId] = true;
                        ordered.push(byUuid[curId]);
                        curId = byUuid[curId].parent_message_uuid;
                      }
                      ordered.reverse();
                    } else {
                      ordered = conv.chat_messages.slice().sort(function(a, b) {
                        return (a.index || 0) - (b.index || 0);
                      });
                    }
                    // r328: Claude's payload declares every block's type; the ones this reader does not read
                    // are counted under those names.
                    var claudeUnread = {};
                    var messages = [];
                    for (var i = 0; i < ordered.length; i++) {
                      var item = ordered[i];
                      var sender = String(item.sender || '').toLowerCase();
                      var role = (sender === 'human' || sender === 'user') ? 'user' : (sender === 'assistant' ? 'assistant' : '');
                      if (!role) continue;
                      var textOut = '';
                      if (Array.isArray(item.content) && item.content.length) {
                        var keptText = [];
                        for (var bi = 0; bi < item.content.length; bi++) {
                          var contentBlock = item.content[bi];
                          if (contentBlock && contentBlock.type === 'text' && contentBlock.text) {
                            keptText.push(String(contentBlock.text).replace(/<antml:thinking[\s\S]*?<\/antml:thinking>/gi, '').trim());
                          } else if (contentBlock && contentBlock.type) {
                            claudeUnread[contentBlock.type] = (claudeUnread[contentBlock.type] || 0) + 1;
                          }
                        }
                        textOut = keptText.filter(Boolean).join('\n\n');
                      } else if (typeof item.text === 'string') {
                        textOut = item.text.replace(/<antml:thinking[\s\S]*?<\/antml:thinking>/gi, '').trim();
                      }
                      if (Array.isArray(item.attachments) && item.attachments.length) {
                        var attNames = item.attachments.filter(function(a) { return a && a.file_name; })
                          .map(function(a) { return '- Attachment: ' + a.file_name; }).join('\n');
                        if (attNames) textOut = textOut ? (textOut + '\n\n' + attNames) : attNames;
                      }
                      var segs = splitSegments(textOut);
                      if (segs.length > 0) messages.push({ role: role, segments: segs });
                    }
                    finishSuccess(conv.name, 'claude_org_api', messages, claudeUnread);
                  }).catch(finishFail);
                  return JSON.stringify({ started: true, supported: true, immediate: false, tier: 1, provider: 'claude' });
                }


                finishFail();
                return JSON.stringify({ started: false, supported: false, immediate: true, tier: 2 });
              } catch (_) {
                window.__multiAiSessionFetchState = { done: true, ok: false, tier: 2 };
                return JSON.stringify({ started: false, supported: false, immediate: true, tier: 2 });
              }
            })();
        """.trimIndent()
    }

    fun buildSessionApiStatusScript(): String {
        return """
            (function() {
              var s = window.__multiAiSessionFetchState;
              return JSON.stringify({
                done: Boolean(!s || s.done),
                ok: Boolean(s && s.ok),
                tier: s ? (s.tier || 2) : 2,
                source: s ? (s.source || '') : '',
                payload: (s && s.ok && s.payload) ? s.payload : null
              });
            })();
        """.trimIndent()
    }

    /**
     * Tier 2: Reversed-scroller-aware (`createScrollPosition`) lazy-load hydration with
     * `overflowAnchor = 'none'`, spinner bounce, virtualized turn snapshot capture
     * (`[data-turn-key]`, `[data-turn-id-container]`), MutationObserver + spinner settling,
     * and <500ms short-chat fast exit.
     *
     * r320: this is the only copy of the sweep. Its selectors come from [HydrationSelectors], its caller is
     * [buildHydrationAndExtractionScript], and that entry is what `BrowserViewModel.readDomWithHydration`
     * injects before a DOM read.
     */
    fun buildScrollUpHydrationScript(maxDurationMs: Long = HydrationBudget.BASE_MS): String {
        val safeMaxMs = maxDurationMs.coerceIn(1_000L, HydrationBudget.BASE_MS)
        // r361: the deadline that moves on progress. The base budget is unchanged; a page that keeps growing
        // a turn or a taller container pushes it forward, and [HydrationBudget.hardCeilingFor] is where it stops.
        val hardMaxMs = HydrationBudget.hardCeilingFor(safeMaxMs)
        val noProgressMs = HydrationBudget.NO_PROGRESS_MS
        val clockReasonPrefix = HydrationBudget.CLOCK_REASON_PREFIX
        // r320: the markers are the sweep's own value now, not four literals inside the script.
        val historyStartArray = HydrationSelectors.HISTORY_START_SELECTORS
            .joinToString(", ") { "'" + it + "'" }
        return """
            (function() {
              try {
                // Detect provider from hostname
                var host = window.location.hostname.toLowerCase();
                var isGemini = host.indexOf('gemini.google.com') !== -1 || host.indexOf('aistudio.google.com') !== -1;
                var isDuckAi = host.indexOf('duck.ai') !== -1;
                
                // For Gemini and Duck.ai: Instant DOM harvest, no scroll
                if (isDuckAi || isGemini) {
                  window.__multiAiHydrationState = {
                    done: true,
                    fastExit: true,
                    historyBoundaryReached: true,
                    virtualizedSweepComplete: true,
                    completionReason: (isDuckAi ? 'duckai' : 'gemini') + '_instant',
                    iteration: 0,
                    iterations: 0,
                    turns: 0
                  };
                  return JSON.stringify({ started: true, immediate: true, fastExit: true });
                }
                
                // Default path for ChatGPT and Claude. DeepSeek left this tier in r291 (PageDataLayer reads it).
                if (!window.__multiAiIntersectionHookInstalled) {
                  $INTERSECTION_HOOK_SCRIPT
                }
                if (window.__multiAiHydrationState) {
                  if (window.__multiAiHydrationState.timer) {
                    clearTimeout(window.__multiAiHydrationState.timer);
                  }
                  if (window.__multiAiHydrationState.observer) {
                    try { window.__multiAiHydrationState.observer.disconnect(); } catch (_) {}
                  }
                }
                window.__multiAiHydratedTurnSnapshots = null;

                // r320: read from CaptureSelectors.HydrationSelectors, so a redesign is one edit in one file.
                var TURN_SELECTOR = '${HydrationSelectors.TURN_SELECTOR}';
                var VIRTUAL_TURN_SELECTOR = '${HydrationSelectors.VIRTUAL_TURN_SELECTOR}';
                var SPINNER_SELECTOR = '${HydrationSelectors.SPINNER_SELECTOR}';

                function countRenderedTurns() {
                  try { return document.querySelectorAll(TURN_SELECTOR).length; }
                  catch (_) { return 0; }
                }

                function hasExplicitHistoryStartMarker() {
                  var selectors = [$historyStartArray];
                  for (var s = 0; s < selectors.length; s++) {
                    try {
                      var nodes = document.querySelectorAll(selectors[s]);
                      for (var i = 0; i < nodes.length; i++) {
                        var node = nodes[i];
                        var rect = node.getBoundingClientRect ? node.getBoundingClientRect() : { width: 0, height: 0 };
                        var style = window.getComputedStyle ? window.getComputedStyle(node) : null;
                        if (rect.width > 0 && rect.height > 0 && (!style || (style.display !== 'none' && style.visibility !== 'hidden'))) return true;
                      }
                    } catch (_) {}
                  }
                  return false;
                }

                function promoteLazyResources() {
                  try {
                    if (typeof window.__multiAiTriggerAllIntersections === 'function') {
                      window.__multiAiTriggerAllIntersections();
                    }
                    var lazyEls = document.querySelectorAll('[loading="lazy"], [data-src], [data-srcset]');
                    for (var i = 0; i < lazyEls.length; i++) {
                      var el = lazyEls[i];
                      if (el.getAttribute('loading') === 'lazy') {
                        el.setAttribute('loading', 'eager');
                      }
                      var dataSrc = el.getAttribute('data-src');
                      if (dataSrc && !el.getAttribute('src')) {
                        el.setAttribute('src', dataSrc);
                      }
                      var dataSrcset = el.getAttribute('data-srcset');
                      if (dataSrcset && !el.getAttribute('srcset')) {
                        el.setAttribute('srcset', dataSrcset);
                      }
                    }
                    try { window.dispatchEvent(new Event('scroll')); } catch (_) {}
                    try { window.dispatchEvent(new Event('resize')); } catch (_) {}
                    try { window.dispatchEvent(new CustomEvent('single-file-lazy-loaded')); } catch (_) {}
                  } catch (_) {}
                }

                function hasVisibleSpinner() {
                  try {
                    var nodes = document.querySelectorAll(SPINNER_SELECTOR);
                    for (var i = 0; i < nodes.length; i++) {
                      var el = nodes[i];
                      if (!el) continue;
                      var rect = el.getBoundingClientRect ? el.getBoundingClientRect() : { width: 0, height: 0 };
                      var style = window.getComputedStyle ? window.getComputedStyle(el) : null;
                      var hidden = style && (style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0');
                      if (!hidden && (rect.width > 0 || rect.height > 0)) return true;
                    }
                  } catch (_) {}
                  return false;
                }

                function findScrollContainer() {
                  // r320: Gemini renders its history inside an <infinite-scroller> and the real scroller is
                  // that element's parent. This branch came from the duplicate sweep collapsed above; without
                  // it Gemini's container is missed and the sweep reports no scrollable history.
                  var geminiScroller = document.querySelector('${HydrationSelectors.GEMINI_SCROLLER_SELECTOR}');
                  if (geminiScroller) {
                    var geminiParent = geminiScroller.parentElement;
                    if (geminiParent && (geminiParent.scrollHeight || 0) > (geminiParent.clientHeight || 0) + 20) {
                      return geminiParent;
                    }
                  }
                  var redesignedRoot = document.querySelector('[data-app-action-timeline-scroll], [data-scroll-root]');
                  if (redesignedRoot && (redesignedRoot.scrollHeight || 0) > (redesignedRoot.clientHeight || 0) + 20) {
                    return redesignedRoot;
                  }
                  var candidates = [];
                  var turn = document.querySelector(TURN_SELECTOR);
                  var cur = turn ? turn.parentElement : null;
                  while (cur && cur !== document.body && cur !== document.documentElement) {
                    if ((cur.scrollHeight || 0) > (cur.clientHeight || 0) + 20) {
                      candidates.push(cur);
                    }
                    cur = cur.parentElement;
                  }
                  var explicit = document.querySelectorAll('${HydrationSelectors.SCROLL_ROOT_SELECTOR}');
                  for (var i = 0; i < explicit.length; i++) candidates.push(explicit[i]);
                  var best = document.scrollingElement || document.documentElement || document.body;
                  var bestRange = best ? ((best.scrollHeight || 0) - (best.clientHeight || 0)) : 0;
                  for (var j = 0; j < candidates.length; j++) {
                    var el = candidates[j];
                    if (!el) continue;
                    var range = (el.scrollHeight || 0) - (el.clientHeight || 0);
                    if (range > bestRange) {
                      best = el;
                      bestRange = range;
                    }
                  }
                  return best;
                }

                function createScrollPosition(scrollRoot) {
                  var max = function() {
                    return Math.max(0, (scrollRoot.scrollHeight || 0) - (scrollRoot.clientHeight || 0));
                  };
                  var initialTop = scrollRoot.scrollTop || 0;
                  var reversed = initialTop < 0;
                  if (!reversed && max() > 0) {
                    try {
                      scrollRoot.scrollTop = -1;
                      reversed = (scrollRoot.scrollTop || 0) < 0;
                      scrollRoot.scrollTop = initialTop;
                    } catch (_) {
                      reversed = false;
                    }
                  }
                  return {
                    reversed: reversed,
                    max: max,
                    get: function() { return reversed ? ((scrollRoot.scrollTop || 0) + max()) : (scrollRoot.scrollTop || 0); },
                    set: function(top) {
                      var target = reversed ? (top - max()) : top;
                      scrollRoot.scrollTop = target;
                      scrollRoot.dispatchEvent(new Event('scroll', { bubbles: true }));
                    }
                  };
                }

                var scroller = findScrollContainer();
                var position = scroller ? createScrollPosition(scroller) : null;
                var distanceFromTop = position ? position.get() : (window.scrollY || 0);
                var renderedTurns = countRenderedTurns();
                var spinnerVisible = hasVisibleSpinner();
                var hasScrollableRange = Boolean(scroller && position && (scroller.scrollHeight - scroller.clientHeight) > 40);
                var canConfirmStaticShortChat = renderedTurns < 6 || hasExplicitHistoryStartMarker();
                if (!hasScrollableRange && !spinnerVisible && canConfirmStaticShortChat && distanceFromTop <= 5) {
                  promoteLazyResources();
                  window.__multiAiHydrationState = { done: true, fastExit: true, historyBoundaryReached: true, virtualizedSweepComplete: true, completionReason: 'no_scrollable_history', iteration: 0, iterations: 0, turns: renderedTurns };
                  return JSON.stringify({ started: true, immediate: true, fastExit: true });
                }
                if (!hasScrollableRange) {
                  window.__multiAiHydrationState = { done: true, fastExit: false, historyBoundaryReached: false, virtualizedSweepComplete: false, completionReason: 'scroll_container_missing_for_long_history', iteration: 0, iterations: 0, turns: renderedTurns };
                  return JSON.stringify({ started: false, immediate: true, reason: 'scroll_container_missing_for_long_history' });
                }

                var origOverflowAnchor = scroller.style ? scroller.style.overflowAnchor : '';
                try { if (scroller.style) scroller.style.overflowAnchor = 'none'; } catch (_) {}

                var capturedMap = {};
                var capturedOrder = [];
                var capturedTextHashes = {};
                var captureSeq = 0;
                var isVirtualizedThread = Boolean(document.querySelector('[data-turn-key], [data-turn-id-container]'));

                // A cheap content fingerprint, used as the second dedupe guard: the page can
                // re-create an element for the same turn, and identical text is the same turn
                // whichever element it arrived in.
                function captureTextHash(node) {
                  try {
                    var text = (node.innerText || node.textContent || '').replace(/\s+/g, ' ').trim();
                    if (!text) return '';
                    var hash = 5381;
                    var limit = Math.min(text.length, 4000);
                    for (var h = 0; h < limit; h++) {
                      hash = ((hash * 33) ^ text.charCodeAt(h)) >>> 0;
                    }
                    return text.length + ':' + hash.toString(36);
                  } catch (_) {
                    return '';
                  }
                }

                function captureVisibleVirtualizedTurns() {
                  if (!isVirtualizedThread) return;
                  try {
                    var scrollerRect = scroller.getBoundingClientRect ? scroller.getBoundingClientRect() : { top: 0 };
                    var curTopOffset = position.get();
                    var nodes = document.querySelectorAll(VIRTUAL_TURN_SELECTOR);
                    for (var i = 0; i < nodes.length; i++) {
                      var node = nodes[i];
                      if (!node || !node.isConnected) continue;
                      if (node.offsetHeight === 0 && node.getBoundingClientRect && node.getBoundingClientRect().height === 0) continue;
                      // Identity first. The old key fell back to the node's pixel offset, so the same
                      // turn re-read on a later scroll pass got a fresh key and was captured again:
                      // that is where runs of two to five identical turns came from. The element's
                      // own data-testid is deliberately not used, because providers reuse the same
                      // value on every turn.
                      if (!node.__multiAiCaptureId) {
                        node.__multiAiCaptureId = 'n' + (++captureSeq);
                      }
                      var key = (node.dataset && (node.dataset.turnKey || node.dataset.turnIdContainer))
                        || node.__multiAiCaptureId;
                      if (!key || key === 'client-created-root' || capturedMap[key]) continue;
                      var textHash = captureTextHash(node);
                      if (textHash && capturedTextHashes[textHash]) continue;
                      if (textHash) capturedTextHashes[textHash] = true;
                      var innerTurn = node.querySelector && node.querySelector('[data-testid^="conversation-turn-"], [data-message-author-role], [data-turn]');
                      var cloneSource = (node.hasAttribute('data-turn-key') || node.matches('article[data-testid^="conversation-turn-"]'))
                        ? node
                        : (innerTurn || node);
                      var topPos = (node.getBoundingClientRect ? (node.getBoundingClientRect().top - scrollerRect.top) : 0) + curTopOffset;
                      capturedMap[key] = { key: key, top: topPos, node: cloneSource.cloneNode(true) };
                      capturedOrder.push(capturedMap[key]);
                    }
                  } catch (_) {}
                }

                var state = {
                  done: false,
                  startedAt: Date.now(),
                  iteration: 0,
                  maxIterations: 200,
                  consecutiveStableCycles: 0,
                  topStableCycles: 0,
                  topSettleStartedAt: null,
                  historyBoundaryReached: false,
                  virtualizedSweepComplete: false,
                  completionReason: 'hydrating',
                  prevTurnCount: countRenderedTurns(),
                  prevScrollHeight: scroller.scrollHeight || 0,
                  lastMutationAt: Date.now(),
                  // r361: the age of the last turn-count or height change is what decides whether the base
                  // budget may stop the sweep. See [HydrationBudget.mayStopOnClock].
                  lastProgressAt: Date.now(),
                  timer: null,
                  observer: null
                };
                window.__multiAiHydrationState = state;

                if (typeof MutationObserver !== 'undefined') {
                  state.observer = new MutationObserver(function() {
                    state.lastMutationAt = Date.now();
                  });
                  try {
                    state.observer.observe(scroller, { childList: true, subtree: true, characterData: true, attributes: true });
                  } catch (_) {}
                }

                function finishHydration(reachedHistoryBoundary, reason) {
                  promoteLazyResources();
                  if (typeof window.__multiAiTriggerAllIntersections === 'function') {
                    window.__multiAiTriggerAllIntersections();
                  }
                  if (state.observer) {
                    try { state.observer.disconnect(); } catch (_) {}
                    state.observer = null;
                  }
                  if (capturedOrder.length > 0) {
                    capturedOrder.sort(function(a, b) { return a.top - b.top; });
                    window.__multiAiHydratedTurnSnapshots = capturedOrder.map(function(entry) { return entry.node; });
                  }
                  state.historyBoundaryReached = Boolean(reachedHistoryBoundary);
                  state.completionReason = reason || (reachedHistoryBoundary ? 'top_stable' : 'limit_without_boundary');
                  state.capturedTurnCount = capturedOrder.length;
                  state.virtualizedSweepComplete = !isVirtualizedThread || reason === 'top_boundary_and_virtualized_sweep';
                  try {
                    if (scroller.style) scroller.style.overflowAnchor = origOverflowAnchor || '';
                    if (position.reversed) {
                      scroller.scrollTop = 0;
                    } else {
                      if (scroller.scrollTo) {
                        scroller.scrollTo({ top: scroller.scrollHeight, behavior: 'smooth' });
                      }
                      scroller.scrollTop = scroller.scrollHeight;
                    }
                  } catch (_) {}
                  // Allow 400ms for final DOM hydration at top before extraction runs
                  state.timer = setTimeout(function() {
                    state.done = true;
                  }, 400);
                }

                function sweepDownVirtualized() {
                  if (!isVirtualizedThread) {
                    finishHydration(true, 'top_boundary_stable');
                    return;
                  }
                  var sweepSteps = 0;
                  var sweepStartedAt = Date.now();
                  function stepDown() {
                    captureVisibleVirtualizedTurns();
                    var elapsed = Date.now() - state.startedAt;
                    var prevTop = position.get();
                    if (prevTop >= position.max() - 2) {
                      finishHydration(true, 'top_boundary_and_virtualized_sweep');
                      return;
                    }
                    if (sweepSteps >= 240 || Date.now() - sweepStartedAt >= 60_000) {
                      finishHydration(false, 'virtualized_sweep_limit');
                      return;
                    }
                    sweepSteps += 1;
                    var step = Math.max((scroller.clientHeight || 600) * 0.85, 480);
                    position.set(Math.min(position.max(), prevTop + step));
                    state.timer = setTimeout(stepDown, 160);
                  }
                  state.timer = setTimeout(stepDown, 180);
                }

                function triggerScrollTop(bounceFirst) {
                  try {
                    promoteLazyResources();
                    if (typeof window.__multiAiTriggerAllIntersections === 'function') {
                      window.__multiAiTriggerAllIntersections();
                    }
                    if (bounceFirst) {
                      position.set(Math.min(position.max(), (scroller.clientHeight || 600) * 2));
                    }
                    var cur = position.get();
                    var stepSize = Math.max((scroller.clientHeight || 600) * 1.5, 900);
                    if (cur > stepSize) {
                      position.set(Math.max(0, cur - stepSize));
                    }
                    position.set(1);
                    position.set(0);
                    scroller.dispatchEvent(new WheelEvent('wheel', { deltaY: -800, bubbles: true, cancelable: true }));
                    if (typeof window.dispatchEvent === 'function') {
                      window.dispatchEvent(new Event('resize'));
                    }
                  } catch (_) {}
                }

                function budgetStopReason() {
                  var elapsed = Date.now() - state.startedAt;
                  if (elapsed >= $hardMaxMs) return '${clockReasonPrefix}_still_loading';
                  if (state.iteration >= state.maxIterations) return 'hydration_iteration_limit';
                  if (elapsed >= $safeMaxMs && (Date.now() - state.lastProgressAt) >= $noProgressMs) {
                    return '${clockReasonPrefix}_no_progress';
                  }
                  return '';
                }

                function runCycle() {
                  var stopReason = budgetStopReason();
                  if (stopReason) {
                    finishHydration(false, stopReason);
                    return;
                  }
                  var shouldBounce = state.iteration > 0 && state.consecutiveStableCycles > 0 && hasVisibleSpinner();
                  state.iteration += 1;
                  state.prevTurnCount = countRenderedTurns();
                  state.prevScrollHeight = scroller.scrollHeight || 0;
                  triggerScrollTop(shouldBounce);
                  captureVisibleVirtualizedTurns();
                  
                  // For Gemini: call incremental harvester if available
                  if (isGemini && window.__multiAiGeminiIncrementalState && typeof window.__multiAiGeminiIncrementalState.harvestVisibleTurns === 'function') {
                    try {
                      window.__multiAiGeminiIncrementalState.harvestVisibleTurns();
                    } catch (_) {}
                  }

                  var waitStart = Date.now();
                  function checkSettle() {
                    var stopReason = budgetStopReason();
                    if (stopReason) {
                      finishHydration(false, stopReason);
                      return;
                    }
                    var waitedMs = Date.now() - waitStart;
                    var spinnerActive = hasVisibleSpinner();
                    var recentMutation = (Date.now() - state.lastMutationAt) < 400;
                    if (waitedMs < 1800 || ((spinnerActive || recentMutation) && waitedMs < 3500)) {
                      state.timer = setTimeout(checkSettle, 250);
                      return;
                    }
                    captureVisibleVirtualizedTurns();
                    
                    // For Gemini: harvest again after settle
                    if (isGemini && window.__multiAiGeminiIncrementalState && typeof window.__multiAiGeminiIncrementalState.harvestVisibleTurns === 'function') {
                      try {
                        window.__multiAiGeminiIncrementalState.harvestVisibleTurns();
                      } catch (_) {}
                    }
                    
                    var curTurnCount = countRenderedTurns();
                    var curHeight = scroller.scrollHeight || 0;
                    var grew = curTurnCount > state.prevTurnCount || curHeight > state.prevScrollHeight + 16;
                    if (grew) {
                      state.consecutiveStableCycles = 0;
                      state.topStableCycles = 0;
                      state.topSettleStartedAt = null;
                      state.prevTurnCount = curTurnCount;
                      state.prevScrollHeight = curHeight;
                      // r361: the page moved, so the clock owes it more time.
                      state.lastProgressAt = Date.now();
                      var adaptiveBudgetExtendThreshold = Math.max(state.maxIterations * 0.75, 150);
                      if (state.iteration >= adaptiveBudgetExtendThreshold && state.maxIterations < 400) {
                        state.maxIterations = Math.min(400, state.maxIterations + 50);
                      }
                    } else {
                      state.consecutiveStableCycles += 1;
                    }
                    var atHistoryTop = position.get() <= 2;
                    if (atHistoryTop && !spinnerActive && !recentMutation && !grew) {
                      if (state.topSettleStartedAt === null) {
                        state.topSettleStartedAt = Date.now();
                      }
                      var settledAtTopFor = Date.now() - state.topSettleStartedAt;
                      if (settledAtTopFor >= 2500) {
                        state.historyBoundaryReached = true;
                        sweepDownVirtualized();
                        return;
                      }
                      state.topStableCycles += 1;
                    } else {
                      state.topStableCycles = 0;
                      state.topSettleStartedAt = null;
                    }
                    var explicitStart = atHistoryTop && !spinnerActive && !recentMutation && hasExplicitHistoryStartMarker();
                    if (explicitStart || state.topStableCycles >= 8) {
                      state.historyBoundaryReached = true;
                      sweepDownVirtualized();
                      return;
                    }
                    state.timer = setTimeout(runCycle, 120);
                  }
                  state.timer = setTimeout(checkSettle, 1800);
                }

                runCycle();
                return JSON.stringify({ started: true, immediate: false });
              } catch (e) {
                window.__multiAiHydrationState = { done: true, iterations: 0, turns: 0 };
                return JSON.stringify({ started: false, immediate: true });
              }
            })();
        """.trimIndent()
    }

    /**
     * r320: install the intersection hook, then run the history sweep.
     *
     * Until this round this builder carried its own 423-line copy of the sweep and had no caller anywhere in
     * `app/src/main`. The copy had drifted twice over, and neither fault could surface because nothing ran it:
     *
     * - it emitted the literal text `$INTERSECTION_HOOK_SCRIPT` into the JavaScript instead of the hook
     *   itself. That is a valid JavaScript identifier, so the script parsed and then threw a
     *   ReferenceError on the first line of the `try`; the `catch` swallowed it and the script reported
     *   `{started:false}` - a caller would have read that as "nothing to hydrate";
     * - its time budget read `safeMaxMs` before the `var` that assigns it, so the ceiling compared against
     *   `undefined` and never applied, and the one branch that did assign it hardcoded 10 s.
     *
     * It is now the entry point a caller uses, and the sweep is [buildScrollUpHydrationScript]: one loop, one
     * set of selectors from [HydrationSelectors], one place to fix. The hook install and the state reset stay
     * here because they are what this entry adds to the sweep.
     */
    fun buildHydrationAndExtractionScript(maxDurationMs: Long = HydrationBudget.BASE_MS): String =
        "(function() {\n" +
            "  try {\n" +
            "    if (!window.__multiAiIntersectionHookInstalled) {\n" +
            INTERSECTION_HOOK_SCRIPT + "\n" +
            "    }\n" +
            "    if (window.__multiAiHydrationState) {\n" +
            "      if (window.__multiAiHydrationState.timer) { clearTimeout(window.__multiAiHydrationState.timer); }\n" +
            "      if (window.__multiAiHydrationState.observer) {\n" +
            "        try { window.__multiAiHydrationState.observer.disconnect(); } catch (_) {}\n" +
            "      }\n" +
            "    }\n" +
            "    window.__multiAiHydratedTurnSnapshots = null;\n" +
            "    return " + buildScrollUpHydrationScript(maxDurationMs).trimStart() + "\n" +
            "  } catch (e) {\n" +
            "    window.__multiAiHydrationState = { done: true, iterations: 0, turns: 0 };\n" +
            "    return JSON.stringify({ started: false, immediate: true });\n" +
            "  }\n" +
            "})();"

    fun buildHydrationStatusScript(): String {
        return """
            (function() {
              var s = window.__multiAiHydrationState;
              return JSON.stringify({
                done: Boolean(!s || s.done),
                historyBoundaryReached: Boolean(s && s.historyBoundaryReached),
                virtualizedSweepComplete: Boolean(s && s.virtualizedSweepComplete),
                completionReason: s ? (s.completionReason || '') : 'missing_state',
                capturedTurnCount: s ? (s.capturedTurnCount || 0) : 0,
                iterations: s ? (s.iteration || 0) : 0,
                // r361: how long the sweep actually ran, so a file that stopped on its clock can say the
                // number of seconds instead of the word "time".
                elapsedMs: (s && s.startedAt) ? Math.max(0, Date.now() - s.startedAt) : 0
              });
            })();
        """.trimIndent()
    }

    fun buildCancelHydrationScript(): String = """
        (function() {
          var state = window.__multiAiHydrationState;
          if (!state) return JSON.stringify({ cancelled: false });
          if (state.timer) {
            try { clearTimeout(state.timer); } catch (_) {}
            state.timer = null;
          }
          if (state.observer) {
            try { state.observer.disconnect(); } catch (_) {}
            state.observer = null;
          }
          state.done = true;
          state.completionReason = 'cancelled_by_user';
          state.historyBoundaryReached = false;
          state.virtualizedSweepComplete = false;
          return JSON.stringify({ cancelled: true });
        })();
    """.trimIndent()

    /**
     * Passive capture for the manual-scroll mode.
     *
     * Nothing here moves the page. It watches the conversation while the user scrolls, renders
     * each turn it has not seen before with the same renderer the extraction script uses
     * (`window.__multiAiRenderTurnNode`), and hands it straight to the bridge so it reaches the
     * file immediately. The page is never scrolled and never has to hold the transcript.
     *
     * r364: it never ends by itself. There is no top to reach and no clock to run out: the capture keeps watching
     * while the person scrolls, and stops when they press save (which writes the turns detected at that moment) or
     * X. The only thing it still reports about the page is whether it was loading, so the save sentence can say so.
     */
    fun buildManualCaptureScript(
        profile: ScraperProfile,
        sessionId: String,
        maxTurns: Int = 20_000,
        /**
         * r278 (the gap r277 named): the scroll path read only the profile's selectors, so a provider whose
         * page had taught us a healed selector was read by the scan and missed entirely here. The healed
         * selector is a candidate in this path too, ahead of the profile's, exactly as in the scan.
         */
        healedSelector: String? = null,
        /**
         * r310: the capture selectors this page is watched with. Row 1 of the comparison map: these were
         * string literals in the script below, so a provider redesign meant editing this file. The profile's
         * own rows ([ScraperProfile.captureVersions]) are resolved against the page first, and this value is
         * what a page that matches none of them gets.
         */
        capture: CaptureSelectors = CaptureSelectors.SHIPPED
    ): String {
        val loadingWindowMs = ManualCaptureTop.LOADING_WINDOW_MS
        val configJson = JSONObject().apply {
            put("providerId", profile.providerId)
            put("messageTurnSelector", profile.messageTurnSelector)
            put("userMessageSelector", profile.userMessageSelector)
            put("assistantMessageSelector", profile.assistantMessageSelector)
            versionsJson(profile)?.let { put("versions", it) }
            // r310: the capture generations, newest first, and the baseline to fall back to.
            put("capture", capture.toJson())
            if (profile.captureVersions.isNotEmpty()) {
                put(
                    "captureVersions",
                    JSONArray(CaptureSelectors.newestFirst(profile.captureVersions).map { it.toJson() })
                )
            }
            healedSelector?.takeIf { it.isNotBlank() }?.let { put("healedSelector", it) }
        }.toString()
        val escapedSession = sessionId.replace("\\", "\\\\").replace("\"", "\\\"")
        return """
            (function() {
              try {
                if (typeof window.__multiAiRenderTurnNode !== 'function') {
                  return JSON.stringify({ started: false, error: 'renderer_missing' });
                }
                var SESSION = "$escapedSession";
                var existing = window.__multiAiManualCapture;
                if (existing && existing.sessionId === SESSION && !existing.stopped) {
                  return JSON.stringify({ started: true, resumed: true, captured: existing.count });
                }
                var cfg = $configJson;
                // Same resolution as the whole-page extractor: the newest generation whose turn selector
                // matches this page wins, and no match leaves the flat selectors alone. The manual-scroll
                // path renders one turn at a time, so it must agree with the scan about which selectors
                // describe the conversation.
                if (cfg.versions && cfg.versions.length) {
                  for (var vi = 0; vi < cfg.versions.length; vi++) {
                    var vv = cfg.versions[vi];
                    var vHit = false;
                    try {
                      vHit = !!vv.messageTurnSelector && !!document.querySelector(vv.messageTurnSelector);
                    } catch (_) {}
                    if (!vHit) continue;
                    cfg.messageTurnSelector = vv.messageTurnSelector || cfg.messageTurnSelector;
                    cfg.userMessageSelector = vv.userMessageSelector || cfg.userMessageSelector;
                    cfg.assistantMessageSelector = vv.assistantMessageSelector || cfg.assistantMessageSelector;
                    cfg.matchedVersion = vv.label;
                    break;
                  }
                }
                // r310: which generation this page is captured with. The newest row whose turn selector
                // matches the page wins; a page that matches none keeps the baseline. Same rule as the
                // extraction resolver above, and the same order, so both paths agree about the page.
                var CAPTURE = cfg.capture;
                if (cfg.captureVersions && cfg.captureVersions.length) {
                  for (var ci = 0; ci < cfg.captureVersions.length; ci++) {
                    var cv = cfg.captureVersions[ci];
                    var cHit = false;
                    try { cHit = !!cv.turnSelector && !!document.querySelector(cv.turnSelector); } catch (_) {}
                    if (!cHit) continue;
                    CAPTURE = cv;
                    break;
                  }
                }
                var TURN_SELECTOR = CAPTURE.turnSelector;
                var SCROLL_ROOT_SELECTOR = CAPTURE.scrollRootSelector;
                var LIMIT = $maxTurns;
                var state = {
                  sessionId: SESSION,
                  count: 0,
                  stopped: false,
                  limitReached: false,
                  // r364: the one page fact the save sentence needs. Nothing here ends the capture.
                  lastMutationAt: Date.now(),
                  pageLoading: false,
                  limit: LIMIT,
                  lastError: '',
                  seq: 0,
                  keys: {},
                  hashes: {},
                  // r224: turns the page could not hand to the Java bridge. The bridge is bound to one
                  // WebView instance and a reload or a replaced instance takes it away, so a turn that
                  // cannot be delivered is kept here and drained by the polling loop instead of dropped.
                  pending: [],
                  pendingDropped: 0
                };
                window.__multiAiManualCapture = state;

                function findScroller() {
                  var candidates = [];
                  var turn = document.querySelector(cfg.messageTurnSelector || TURN_SELECTOR);
                  var cur = turn ? turn.parentElement : null;
                  while (cur && cur !== document.body && cur !== document.documentElement) {
                    if ((cur.scrollHeight || 0) > (cur.clientHeight || 0) + 20) candidates.push(cur);
                    cur = cur.parentElement;
                  }
                  var explicit = document.querySelectorAll(SCROLL_ROOT_SELECTOR);
                  for (var i = 0; i < explicit.length; i++) candidates.push(explicit[i]);
                  var best = document.scrollingElement || document.documentElement || document.body;
                  var bestRange = best ? ((best.scrollHeight || 0) - (best.clientHeight || 0)) : 0;
                  for (var j = 0; j < candidates.length; j++) {
                    var el = candidates[j];
                    if (!el) continue;
                    var range = (el.scrollHeight || 0) - (el.clientHeight || 0);
                    if (range > bestRange) { best = el; bestRange = range; }
                  }
                  return best;
                }
                var scroller = findScroller();
                state.scroller = scroller;

                function rawTop() {
                  if (!scroller) return window.scrollY || 0;
                  return scroller.scrollTop || 0;
                }
                function maxTop() {
                  if (!scroller) return 0;
                  return Math.max(0, (scroller.scrollHeight || 0) - (scroller.clientHeight || 0));
                }
                function distanceFromTop() {
                  var top = rawTop();
                  // Reversed (column-reverse) scrollers report offsets below zero.
                  if (top < 0) return top + maxTop();
                  return top;
                }
                // r361: whether the page is still fetching or rendering. Both functions are the rule in
                // [ManualCaptureTop], and its numbers are interpolated here so the script cannot hold a second
                // copy of them.
                function pageIsLoading(spinner, msSinceMutation) {
                  return spinner || msSinceMutation < $loadingWindowMs;
                }
                function hasVisibleSpinner() {
                  try {
                    var nodes = document.querySelectorAll(
                      '[role="progressbar"], [aria-busy="true"], .animate-spin, .loading, .spinner, ' +
                      '[data-testid*="loading"], [class*="loading-indicator"]'
                    );
                    var viewport = window.innerHeight || 800;
                    for (var i = 0; i < nodes.length; i++) {
                      var el = nodes[i];
                      if (!el || !el.getBoundingClientRect) continue;
                      var rect = el.getBoundingClientRect();
                      if (rect.width > 4 && rect.height > 4 && rect.top < viewport && rect.bottom > 0) return true;
                    }
                  } catch (_) {}
                  return false;
                }
                function textHash(node) {
                  try {
                    var text = (node.innerText || node.textContent || '').replace(/\s+/g, ' ').trim();
                    if (!text) return '';
                    var hash = 5381;
                    var limit = Math.min(text.length, 4000);
                    for (var h = 0; h < limit; h++) hash = ((hash * 33) ^ text.charCodeAt(h)) >>> 0;
                    return text.length + ':' + hash.toString(36);
                  } catch (_) { return ''; }
                }
                function collectNodes() {
                  var out = [];
                  function addAll(selector) {
                    if (!selector) return;
                    try {
                      var list = document.querySelectorAll(selector);
                      for (var i = 0; i < list.length; i++) out.push(list[i]);
                    } catch (_) {}
                  }
                  // r278: the healed selector first, then the profile's own, then the generic fallback -
                  // the same order the whole-page scan resolves, so the two paths cannot disagree about
                  // which nodes are turns.
                  addAll(cfg.healedSelector);
                  addAll(cfg.userMessageSelector);
                  addAll(cfg.assistantMessageSelector);
                  if (out.length === 0) addAll(cfg.messageTurnSelector);
                  addAll(TURN_SELECTOR);
                  var kept = [];
                  for (var a = 0; a < out.length; a++) {
                    var node = out[a];
                    if (!node || !node.isConnected) continue;
                    var wrapped = false;
                    for (var b = 0; b < out.length; b++) {
                      if (b !== a && out[b] && out[b] !== node && node.contains(out[b])) { wrapped = true; break; }
                    }
                    if (!wrapped) kept.push(node);
                  }
                  return kept;
                }
                function capture() {
                  if (state.stopped) return;
                  var nodes = collectNodes();
                  var scrollerRect = scroller && scroller.getBoundingClientRect
                    ? scroller.getBoundingClientRect()
                    : { top: 0 };
                  for (var i = 0; i < nodes.length; i++) {
                    if (state.limitReached) break;
                    var node = nodes[i];
                    if (node.offsetHeight === 0 && node.getBoundingClientRect && node.getBoundingClientRect().height === 0) continue;
                    if (!node.__multiAiCaptureId) {
                      state.seq += 1;
                      node.__multiAiCaptureId = 'm' + state.seq;
                    }
                    var key = (node.dataset && (node.dataset.turnKey || node.dataset.turnIdContainer)) || node.__multiAiCaptureId;
                    if (!key || key === 'client-created-root' || state.keys[key]) continue;
                    var hash = textHash(node);
                    if (hash && state.hashes[hash]) { state.keys[key] = true; continue; }
                    var rendered = null;
                    try { rendered = window.__multiAiRenderTurnNode(node); } catch (_) { rendered = null; }
                    if (!rendered || !rendered.segments || rendered.segments.length === 0) continue;
                    if (state.count >= LIMIT) { state.limitReached = true; break; }
                    state.keys[key] = true;
                    if (hash) state.hashes[hash] = true;
                    state.count += 1;
                    var position = 0;
                    try {
                      position = Math.round((node.getBoundingClientRect().top - scrollerRect.top) + rawTop());
                    } catch (_) {}
                    var payload = JSON.stringify(rendered);
                    var delivered = false;
                    try {
                      if (typeof TranscriptStreamBridge !== 'undefined' && TranscriptStreamBridge &&
                          typeof TranscriptStreamBridge.onTurn === 'function') {
                        TranscriptStreamBridge.onTurn(SESSION, state.count, position, payload);
                        delivered = true;
                      }
                    } catch (e) {
                      state.lastError = String(e);
                    }
                    if (!delivered) {
                      // r224: the page keeps the turn so the polling loop can write it from Kotlin.
                      if (state.pending.length < 500) {
                        state.pending.push({ seq: state.count, position: position, turn: payload });
                      } else {
                        state.pendingDropped += 1;
                      }
                    }
                  }
                  // r364: no top, no settle window, no ending. The capture watches until the person stops it; the
                  // only thing recorded here is whether the page is loading, for the sentence the save writes.
                  state.pageLoading = pageIsLoading(hasVisibleSpinner(), Date.now() - state.lastMutationAt);
                }
                var pending = null;
                function schedule() {
                  if (pending || state.stopped) return;
                  pending = setTimeout(function() { pending = null; capture(); }, 240);
                }
                state.clearPending = function() {
                  if (pending) {
                    try { clearTimeout(pending); } catch (_) {}
                    pending = null;
                  }
                };
                state.onScroll = function() { schedule(); };
                if (scroller) {
                  try { scroller.addEventListener('scroll', state.onScroll, { passive: true, capture: true }); } catch (_) {}
                }
                try { window.addEventListener('scroll', state.onScroll, { passive: true }); } catch (_) {}
                if (typeof MutationObserver !== 'undefined') {
                  state.observer = new MutationObserver(function() {
                    // r361: a mutation is the page's own report that it is still working, so it is stamped
                    // here and the top decision reads the age of the stamp.
                    state.lastMutationAt = Date.now();
                    schedule();
                  });
                  try { state.observer.observe(scroller || document.body, { childList: true, subtree: true }); } catch (_) {}
                }
                state.interval = setInterval(capture, 1200);
                capture();
                // Which selector generation the renderer resolved, so the export can say it. r143 put the
                // generation in the whole-page header and named this path as the one still silent.
                return JSON.stringify({
                  started: true,
                  captured: state.count,
                  matchedVersion: (typeof cfg !== 'undefined' && cfg && cfg.matchedVersion) || null
                });
              } catch (e) {
                return JSON.stringify({ started: false, error: String(e) });
              }
            })();
        """.trimIndent()
    }

    /** Live counters for the capture banner. */
    fun buildManualCaptureStatusScript(): String = """
        (function() {
          var s = window.__multiAiManualCapture;
          if (!s) return JSON.stringify({ active: false, captured: 0, renderer: false });
          return JSON.stringify({
            active: !s.stopped,
            captured: s.count || 0,
            limitReached: Boolean(s.limitReached),
            // r364: whether the page was still loading when the capture last looked, and the ceiling this capture
            // stops at, so the save sentence can name both numbers instead of "its turn ceiling".
            pageLoading: Boolean(s.pageLoading),
            limit: s.limit || 0,
            lastError: s.lastError || '',
            renderer: typeof window.__multiAiRenderTurnNode === 'function'
          });
        })();
    """.trimIndent()

    /** Stops the watchers and reports the final counters. The file is not touched. */
    /**
     * r224: hands the buffered turns to Kotlin and clears them.
     *
     * The capture script writes through a Java bridge bound to one WebView instance. When that instance is
     * replaced the bridge is gone, the page keeps counting, and every turn is lost at the write. This is the
     * path that does not depend on the bridge being present: the page buffers, Kotlin drains and writes.
     */
    fun buildManualCaptureDrainScript(): String = """
        (function() {
          try {
            var s = window.__multiAiManualCapture;
            if (!s || !s.pending || !s.pending.length) return JSON.stringify({ turns: [] });
            var out = s.pending.splice(0, s.pending.length);
            return JSON.stringify({ turns: out, dropped: s.pendingDropped || 0 });
          } catch (e) {
            return JSON.stringify({ turns: [], error: String(e) });
          }
        })()
    """.trimIndent()

    fun buildManualCaptureStopScript(): String = """
        (function() {
          var s = window.__multiAiManualCapture;
          if (!s) return JSON.stringify({ stopped: false, captured: 0 });
          s.stopped = true;
          if (s.clearPending) { try { s.clearPending(); } catch (_) {} }
          if (s.interval) { try { clearInterval(s.interval); } catch (_) {} }
          if (s.observer) { try { s.observer.disconnect(); } catch (_) {} }
          if (s.scroller && s.onScroll) {
            try { s.scroller.removeEventListener('scroll', s.onScroll, { capture: true }); } catch (_) {}
          }
          if (s.onScroll) { try { window.removeEventListener('scroll', s.onScroll); } catch (_) {} }
          return JSON.stringify({
            stopped: true,
            captured: s.count || 0,
            pageLoading: Boolean(s.pageLoading),
            limit: s.limit || 0,
            limitReached: Boolean(s.limitReached)
          });
        })();
    """.trimIndent()

    /**
     * The profile's selector generations as a JSON array, newest first, for the extraction script.
     *
     * Ordering happens here rather than in the page so the script does not need to understand release
     * markers, and so the order is the same one [SelectorVersioning] is tested against.
     */
    private fun versionsJson(profile: ScraperProfile): JSONArray? {
        if (profile.versions.isEmpty()) return null
        return JSONArray().apply {
            for (version in SelectorVersioning.newestFirst(profile.versions)) {
                put(JSONObject().apply {
                    put("label", version.label)
                    put("messageTurnSelector", version.messageTurnSelector)
                    put("userMessageSelector", version.userMessageSelector)
                    put("assistantMessageSelector", version.assistantMessageSelector)
                    put("codeBlockSelector", version.codeBlockSelector)
                })
            }
        }
    }

    fun buildExtractionScript(profile: ScraperProfile, healedSelector: String? = null): String {
        // r363: the provider markers this script used to carry as literals. The row is resolved here, once, and
        // every marker below is interpolated from it - so a marker lives in ExtractionSelectors and nowhere else.
        val sel = ExtractionSelectors.forProvider(profile.providerId)
        // Interpolated into JavaScript, so it has to be a JavaScript string literal and not a bare value: a
        // selector contains quotes of both kinds and a bare one would end the string it is pasted into.
        fun jsq(value: String): String = JSONObject.quote(value)
        val turnTestIdPrefix = sel.turnTestIdPrefix
        val configJson = JSONObject().apply {
            put("providerId", profile.providerId)
            put("messageTurnSelector", profile.messageTurnSelector)
            put("userMessageSelector", profile.userMessageSelector)
            put("assistantMessageSelector", profile.assistantMessageSelector)
            put("codeBlockSelector", profile.codeBlockSelector)
            put("stripSelectors", JSONArray(profile.stripSelectors))
            // r264: the provider's page-furniture selectors, read only by the structural fallback
            // (Priority 3). A profile without a list ships nothing, which is what keeps every
            // provider whose source has no exclusion list on exactly the behaviour it had before.
            if (profile.exclusionSelectors.isNotEmpty()) {
                put("excludedAncestors", profile.exclusionSelectors.joinToString(", "))
            }
            versionsJson(profile)?.let { put("versions", it) }
            // r277: the selector learned from this provider's page the last time the structural fallback had to
            // read it. Tried first, and used only when it still matches; the profile selectors stay below it.
            healedSelector?.takeIf { it.isNotBlank() }?.let { put("healedSelector", it) }
        }.toString()

        return """
            (function() {
              try {
                var cfg = $configJson;

                // Versioned selectors. A provider that ships a redesign gets a new row in
                // scraper_profiles.json; the page decides which row applies, by asking whether that
                // row's turn selector finds anything. The newest row that matches wins, and when none
                // matches cfg keeps the profile's flat selectors — which is exactly the behaviour
                // every page had before versions existed.
                if (cfg.versions && cfg.versions.length) {
                  for (var vi = 0; vi < cfg.versions.length; vi++) {
                    var vv = cfg.versions[vi];
                    var vHit = false;
                    try {
                      vHit = !!vv.messageTurnSelector && !!document.querySelector(vv.messageTurnSelector);
                    } catch (_) {}
                    if (!vHit) continue;
                    cfg.messageTurnSelector = vv.messageTurnSelector || cfg.messageTurnSelector;
                    cfg.userMessageSelector = vv.userMessageSelector || cfg.userMessageSelector;
                    cfg.assistantMessageSelector = vv.assistantMessageSelector || cfg.assistantMessageSelector;
                    cfg.codeBlockSelector = vv.codeBlockSelector || cfg.codeBlockSelector;
                    cfg.matchedVersion = vv.label;
                    break;
                  }
                }

                // r264: structural discovery by exclusion. cfg.excludedAncestors names the page
                // furniture that is never a message (action bars, thought panels, toolbars, menus,
                // source lists); the lists are per-provider data in scraper_profiles.json. They are
                // consulted by the structural fallback only, and only once the profile's own
                // selectors have produced nothing, so a positive match is never overridden.
                var exclusionSelector = cfg.excludedAncestors || '';
                var useExclusionFilter = false;
                function exclusionsUsable() {
                  if (!exclusionSelector) return false;
                  var probe = document.querySelector('main') || document.body;
                  if (!probe || !probe.closest) return false;
                  try {
                    // A page whose whole conversation sits inside an excluded region is not what
                    // the list describes; applying it there would delete the transcript.
                    return !probe.closest(exclusionSelector);
                  } catch (_) { return false; }
                }
                function isExcludedNode(el) {
                  if (!useExclusionFilter || !el || !el.closest) return false;
                  try { return !!el.closest(exclusionSelector); } catch (_) { return false; }
                }

                // The manual-scroll path renders one turn at a time with exactly this code.
                // Asking for the renderer installs it and skips the whole-page scan below.
                if (window.__multiAiRendererOnly === true) {
                  window.__multiAiRendererOnly = false;
                  window.__multiAiRenderTurnNode = function(node) {
                    try {
                      if (!node || node.nodeType !== 1) return null;
                      var role = inferTurnRole(node, 0);
                      var isChatGptTurn = cfg.providerId === 'chatgpt';
                      var roots = resolveContentRootsForTurn(node, role, isChatGptTurn);
                      if (!roots || roots.length === 0) roots = [node];
                      var segs = reasoningSegmentsFor(node, roots).concat(extractSegments(roots));
                      if (!segs || segs.length === 0) return null;
                      return { role: role, segments: segs };
                    } catch (e) {
                      return null;
                    }
                  };
                  return JSON.stringify({ rendererInstalled: true });
                }

                // For Gemini: check if incremental state has pre-harvested messages
                if (window.__multiAiGeminiIncrementalState && Array.isArray(window.__multiAiGeminiIncrementalState.messages)) {
                  var geminiMessages = window.__multiAiGeminiIncrementalState.messages;
                  if (geminiMessages.length > 0) {
                    // Convert { role, content } to { role, segments: [{ type: 'text', language: '', content }] }
                    var convertedMessages = geminiMessages.map(function(msg) {
                      return {
                        role: msg.role || 'assistant',
                        segments: [{
                          type: 'text',
                          language: '',
                          content: msg.content || ''
                        }]
                      };
                    });
                    return JSON.stringify({
                      title: document.title || '',
                      url: window.location.href || '',
                      usedHeuristicFallback: false,
                      extractionTier: 'gemini_incremental',
                      messages: convertedMessages
                    });
                  }
                  // Gemini fallback: if incremental state exists but messages array is empty, harvest DOM directly
                  else if (window.location.hostname.includes('gemini.google.com')) {
                    /**
                     * r296: a real table element becomes pipe lines, the one shape the classifier reads as a
                     * table (TranscriptExtractor.TABLE_SEPARATOR_REGEX). This path has no rich walker - it
                     * flattens a node to text - so before this round a table here arrived as its cells run
                     * together, and the classifier was right to call that text.
                     *
                     * Decisions, each deliberate:
                     * - a header row is the first row only when it actually holds a `th`; otherwise an empty
                     *   header row is emitted, because promoting a data row to a header would be a wrong table;
                     * - a cell holding a pipe is escaped as `\|`;
                     * - a cell spanning columns or rows returns '' - a pipe grid cannot place it without
                     *   inventing cells, so that table stays text;
                     * - newlines and runs of spaces inside a cell collapse to one space, because a newline in a
                     *   cell breaks the row.
                     */
                    function serializeTableToPipes(tableEl) {
                      if (!tableEl || !tableEl.querySelectorAll) return '';
                      var rows = Array.prototype.slice.call(tableEl.querySelectorAll('tr')).filter(function(row) {
                        if (typeof row.closest !== 'function') return true;
                        return row.closest('table') === tableEl;
                      });
                      if (!rows.length) return '';
                      var cellsByRow = [];
                      var firstRowHasHeader = false;
                      for (var r = 0; r < rows.length; r++) {
                        var rowEl = rows[r];
                        var cells = Array.prototype.slice.call(rowEl.querySelectorAll('th, td')).filter(function(cell) {
                          if (typeof cell.closest !== 'function') return true;
                          return cell.closest('tr') === rowEl;
                        });
                        if (!cells.length) continue;
                        for (var c = 0; c < cells.length; c++) {
                          var cell = cells[c];
                          var colspan = cell.getAttribute ? (parseInt(cell.getAttribute('colspan'), 10) || 1) : 1;
                          var rowspan = cell.getAttribute ? (parseInt(cell.getAttribute('rowspan'), 10) || 1) : 1;
                          if (colspan > 1 || rowspan > 1) return '';
                        }
                        if (!cellsByRow.length) {
                          for (var h = 0; h < cells.length; h++) {
                            if ((cells[h].tagName || '').toLowerCase() === 'th') firstRowHasHeader = true;
                          }
                        }
                        cellsByRow.push(cells);
                      }
                      if (!cellsByRow.length) return '';
                      var width = 0;
                      for (var w = 0; w < cellsByRow.length; w++) {
                        if (cellsByRow[w].length > width) width = cellsByRow[w].length;
                      }
                      if (width === 0) return '';
                      function cellText(cell) {
                        var raw = (cell.textContent || '').replace(/\s+/g, ' ').trim();
                        return raw.replace(/\|/g, '\\|');
                      }
                      function rowLine(cells, from) {
                        var parts = [];
                        for (var i = 0; i < width; i++) {
                          var cell = from + i < cells.length ? cells[from + i] : null;
                          parts.push(cell ? cellText(cell) : '');
                        }
                        return '| ' + parts.join(' | ') + ' |';
                      }
                      var lines = [];
                      var bodyStart = 0;
                      if (firstRowHasHeader) {
                        lines.push(rowLine(cellsByRow[0], 0));
                        bodyStart = 1;
                      } else {
                        var emptyParts = [];
                        for (var e = 0; e < width; e++) emptyParts.push('');
                        lines.push('| ' + emptyParts.join(' | ') + ' |');
                      }
                      var seps = [];
                      for (var s = 0; s < width; s++) seps.push('---');
                      lines.push('| ' + seps.join(' | ') + ' |');
                      for (var b = bodyStart; b < cellsByRow.length; b++) {
                        lines.push(rowLine(cellsByRow[b], 0));
                      }
                      return lines.join('\n');
                    }

                    /**
                     * r296: the flattened text of a node, with every table in it written as pipe lines in
                     * place. No table in the subtree means this is exactly getShadowText. A table that
                     * cannot be placed in a grid (merged cells) stays as its own text, so nothing is lost.
                     */
                    function flattenWithTables(el) {
                      if (!el) return '';
                      var tables = el.querySelectorAll ? Array.prototype.slice.call(el.querySelectorAll('table')) : [];
                      if (!tables.length) return getShadowText(el);
                      var clone = null;
                      try { clone = el.cloneNode(true); } catch (_) { clone = null; }
                      if (!clone || !clone.querySelectorAll) return getShadowText(el);
                      var clonedTables = Array.prototype.slice.call(clone.querySelectorAll('table'));
                      for (var i = 0; i < clonedTables.length; i++) {
                        var pipe = serializeTableToPipes(clonedTables[i]);
                        var holder = document.createElement('div');
                        holder.textContent = pipe ? ('\n\n' + pipe + '\n\n') : (clonedTables[i].textContent || '');
                        if (clonedTables[i].parentNode) {
                          clonedTables[i].parentNode.replaceChild(holder, clonedTables[i]);
                        }
                      }
                      var flat = (clone.textContent || '').replace(/[ \t]+/g, ' ').replace(/\n{3,}/g, '\n\n').trim();
                      return flat || getShadowText(el);
                    }

                    function getShadowText(el) {
                      if (!el) return '';
                      var txt = '';
                      if (el.shadowRoot) {
                        txt = el.shadowRoot.textContent || '';
                      }
                      if (!txt || txt.length < 10) {
                        txt = el.textContent || el.innerText || '';
                      }
                      return txt.trim();
                    }
                    function querySafeLocal(root, selector) {
                      if (!root || !selector) return [];
                      try {
                        var results = Array.prototype.slice.call(root.querySelectorAll(selector));
                        if (root.shadowRoot) {
                          try {
                            var shadowResults = Array.prototype.slice.call(root.shadowRoot.querySelectorAll(selector));
                            results = results.concat(shadowResults);
                          } catch (_) {}
                        }
                        return results;
                      } catch (e) { return []; }
                    }
                    var userNodes = querySafeLocal(document, ${jsq(sel.geminiUserRoots)});
                    var assistantNodes = querySafeLocal(document, ${jsq(sel.geminiAssistantRoots)});
                    
                    var harvestedMessages = [];
                    var maxNodes = Math.max(userNodes.length, assistantNodes.length);
                    for (var i = 0; i < maxNodes; i++) {
                      if (userNodes[i]) {
                        var userText = flattenWithTables(userNodes[i]);
                        if (userText && userText.length > 5) {
                          harvestedMessages.push({
                            role: 'user',
                            segments: [{ type: 'text', language: '', content: userText }]
                          });
                        }
                      }
                      if (assistantNodes[i]) {
                        var assistantText = flattenWithTables(assistantNodes[i]);
                        if (assistantText && assistantText.length > 5) {
                          harvestedMessages.push({
                            role: 'assistant',
                            segments: [{ type: 'text', language: '', content: assistantText }]
                          });
                        }
                      }
                    }
                    
                    if (harvestedMessages.length > 0) {
                      return JSON.stringify({
                        title: document.title || '',
                        url: window.location.href || '',
                        usedHeuristicFallback: false,
                        extractionTier: 'gemini_dom_fallback',
                        messages: harvestedMessages
                      });
                    }
                  }
                }
                
                var capturedSnapshots = Array.isArray(window.__multiAiHydratedTurnSnapshots)
                  ? window.__multiAiHydratedTurnSnapshots.slice()
                  : null;
                window.__multiAiHydratedTurnSnapshots = null;

                function matchesAny(el, selector) {
                  if (!el || el.nodeType !== 1 || !selector) return false;
                  try { return el.matches(selector); } catch (e) { return false; }
                }

                function querySafe(root, selector) {
                  if (!root || !selector) return [];
                  try {
                    var results = Array.prototype.slice.call(root.querySelectorAll(selector));
                    // Also check shadowRoot if present (open shadow DOM)
                    if (root.shadowRoot) {
                      try {
                        var shadowResults = Array.prototype.slice.call(root.shadowRoot.querySelectorAll(selector));
                        results = results.concat(shadowResults);
                      } catch (_) {}
                    }
                    // Traverse children's shadow roots recursively
                    var children = Array.prototype.slice.call(root.children || []);
                    for (var i = 0; i < children.length && i < 100; i++) {
                      var child = children[i];
                      if (child && child.shadowRoot) {
                        try {
                          var childShadowResults = Array.prototype.slice.call(child.shadowRoot.querySelectorAll(selector));
                          results = results.concat(childShadowResults);
                        } catch (_) {}
                      }
                    }
                    return results;
                  } catch (e) { return []; }
                }

                function isRootContainer(el) {
                  if (!el || el.nodeType !== 1) return true;
                  var tag = (el.tagName || '').toLowerCase();
                  return tag === 'main' || tag === 'body' || tag === 'html';
                }

                function cleanInlineUnicode(str) {
                  return String(str || '')
                    .replace(/[\u00A0\u202F\u2007\u2060]/g, ' ')
                    .replace(/[\uE200-\uE20F]/g, '');
                }

                function detectLanguage(preEl, codeEl) {
                  var targets = [codeEl, preEl].filter(Boolean);
                  for (var i = 0; i < targets.length; i++) {
                    var cls = targets[i].className || '';
                    if (typeof cls === 'string') {
                      var m = cls.match(/(?:language-|lang-)([a-zA-Z0-9_+#.-]+)/);
                      if (m && m[1]) return m[1].toLowerCase();
                    }
                    var dataLang = targets[i].getAttribute && (targets[i].getAttribute('data-language') || targets[i].getAttribute('data-lang'));
                    if (dataLang) return String(dataLang).toLowerCase();
                  }
                  try {
                    var badgeContainers = [preEl, preEl && preEl.parentElement].filter(Boolean);
                    for (var bc = 0; bc < badgeContainers.length; bc++) {
                      var badgeContainer = badgeContainers[bc];
                      if (!badgeContainer || !badgeContainer.querySelector) continue;
                      var badge = badgeContainer.querySelector(${jsq(sel.codeBadge)});
                      var badgeTxt = badge && (badge.textContent || '').trim().toLowerCase();
                      if (badgeTxt && /^[a-z0-9_+#.-]{1,24}$/.test(badgeTxt) && badgeTxt !== 'copy') {
                        return badgeTxt;
                      }
                    }
                  } catch (_) {}
                  return '';
                }

                function isBoilerplateString(text) {
                  var normalized = String(text || '').replace(/\s+/g, ' ').trim();
                  if (!normalized) return true;
                  if (/^[#\s]+$/.test(normalized)) return true;
                  var lower = normalized.toLowerCase();
                  if (normalized.length <= 320 && (
                    lower.indexOf('chatgpt is ai and can make mistakes') !== -1 ||
                    lower.indexOf('chatgpt can make mistakes') !== -1 ||
                    lower.indexOf('get better writing help') !== -1 ||
                    lower.indexOf('log in for more personalized help') !== -1 ||
                    lower.indexOf("you'll get smarter responses") !== -1 ||
                    lower.indexOf('you\u2019ll get smarter responses') !== -1 ||
                    lower.indexOf('sign up for free') !== -1 ||
                    lower.indexOf('log in or sign up') !== -1 ||
                    lower.indexOf('by messaging chatgpt, you agree') !== -1 ||
                    lower.indexOf('check important info') !== -1 ||
                    lower.indexOf('claude can make mistakes') !== -1 ||
                    lower.indexOf('gemini may display inaccurate info') !== -1 ||
                    lower.indexOf('ai-generated, for reference only') !== -1
                  )) {
                    return true;
                  }
                  if (normalized.length <= 120 && (
                    /^(writing|copy|edit|copy code|deepthink|deepthink \(r1\)|you said|أنت قلت|gemini said|قال\s*gemini|chatgpt said|claude said|deepseek said|duck\.ai said|duck said|assistant|log\s*in|sign\s*up|sign\s*in)(\s+(or|for)\s+(sign\s*up|free|continue))?\s*:?[.!]?$/i.test(normalized) ||
                    /^thought\s+for\s+\d+(?:\.\d+)?\s*(?:s|sec|secs|second|seconds)\.?$/i.test(normalized) ||
                    /^found\s+\d+\s+web\s+pages?\.?$/i.test(normalized)
                  )) {
                    return true;
                  }
                  return false;
                }

                function extractKatexTex(node) {
                  if (!node || !node.querySelector) return null;
                  var ann = node.querySelector('annotation[encoding="application/x-tex"], annotation');
                  var tex = ann && (ann.textContent || '').trim();
                  if (!tex && node.getAttribute) {
                    tex = (node.getAttribute('data-math') || '').trim();
                  }
                  return tex || null;
                }

                function formatTurndownInlineCode(raw) {
                  var content = cleanInlineUnicode(raw || '').replace(/\r?\n|\r/g, ' ');
                  if (!content.trim()) return '';
                  var extraSpace = /^`|^ .*?[^ ].* $|`$/.test(content) ? ' ' : '';
                  var delimiter = '`';
                  var matches = content.match(/`+/gm) || [];
                  while (matches.indexOf(delimiter) !== -1) {
                    delimiter += '`';
                  }
                  return delimiter + extraSpace + content + extraSpace + delimiter;
                }

                function escapeTurndownLinkDest(destination) {
                  var escaped = String(destination || '').trim().replace(/([<>()])/g, function(_, ch) { return '\\' + ch; });
                  return escaped.indexOf(' ') >= 0 ? '<' + escaped + '>' : escaped;
                }

                function escapeTurndownLinkTitle(title) {
                  return String(title || '').replace(/(\n+\s*)+/g, ' ').trim().replace(/"/g, '\\"');
                }

                function escapeTurndownImageAlt(alt) {
                  return cleanInlineUnicode(alt || '')
                    .replace(/(\n+\s*)+/g, ' ')
                    .trim()
                    .replace(/\[/g, '\\[')
                    .replace(/\]/g, '\\]');
                }

                function extractEdgeWhitespace(str) {
                  var m = String(str || '').match(/^(([ \t\r\n]*)(\s*))(?:(?=\S)[\s\S]*\S)?((\s*?)([ \t\r\n]*))$/);
                  return {
                    leading: (m && m[1]) || '',
                    trailing: (m && m[4]) || ''
                  };
                }

                function joinMarkdownStrings(left, right) {
                  if (!left) return right;
                  if (!right) return left;
                  var end = left.length;
                  while (end > 0 && left[end - 1] === '\n') end -= 1;
                  var s1 = left.slice(0, end);
                  var s2 = right.replace(/^\n+/, '');
                  var nls = Math.min(2, Math.max(left.length - s1.length, right.length - s2.length));
                  var sep = '';
                  for (var k = 0; k < nls; k++) sep += '\n';
                  return s1 + sep + s2;
                }

                // r390: a turn's reasoning, as its own part.
                //
                // The reason this exists: the reasoning selectors are used to keep the answer's text clean, so the
                // reasoning was excluded from the capture entirely - the transcript lost what the model thought and
                // said nothing about losing it. Now the panel is read as a `reasoning` segment and the file counts
                // the part. A panel that sits INSIDE one of the content roots is skipped: its text is already in the
                // body, and reading it twice would be a worse failure than not labelling it.
                function reasoningSegmentsFor(turnNode, roots) {
                  var out = [];
                  if (!turnNode || !turnNode.querySelectorAll) return out;
                  var panels;
                  try { panels = turnNode.querySelectorAll(${jsq(sel.reasoningPanels)}); } catch (_) { return out; }
                  for (var i = 0; i < panels.length; i++) {
                    var panel = panels[i];
                    var insideRoot = false;
                    for (var r = 0; r < (roots || []).length; r++) {
                      try {
                        if (roots[r] && roots[r] !== panel && roots[r].contains && roots[r].contains(panel)) {
                          insideRoot = true;
                          break;
                        }
                      } catch (_) {}
                    }
                    if (insideRoot) continue;
                    var text = '';
                    try { text = htmlToMarkdown(panel); } catch (_) {
                      try { text = panel.textContent || ''; } catch (_) { text = ''; }
                    }
                    text = String(text || '').trim();
                    if (text) out.push({ type: 'reasoning', language: '', content: text });
                  }
                  return out;
                }

                function extractSegments(rootEls) {
                  var nodesList = Array.isArray(rootEls) ? rootEls : [rootEls];
                  var segments = [];
                  var textBuffer = [];

                  function getCurrentTail() {
                    return textBuffer.join('');
                  }

                  function appendBlockChunk(chunk) {
                    if (!chunk) return;
                    if (textBuffer.length === 0) {
                      textBuffer.push(chunk.replace(/^\n+/, ''));
                      return;
                    }
                    var combined = joinMarkdownStrings(textBuffer.join(''), chunk);
                    textBuffer = combined ? [combined] : [];
                  }

                  function trimTrailingSpacesOnLine() {
                    while (textBuffer.length > 0) {
                      var last = textBuffer[textBuffer.length - 1];
                      var trimmed = last.replace(/[ \t]+$/, '');
                      if (trimmed !== last) {
                        textBuffer[textBuffer.length - 1] = trimmed;
                      }
                      if (textBuffer[textBuffer.length - 1].length > 0) break;
                      textBuffer.pop();
                    }
                  }

                  function appendTextChunk(raw, preserveNewlines, insideInlineWrapper) {
                    var cleaned = cleanInlineUnicode(raw);
                    if (!cleaned) return;
                    if (preserveNewlines) {
                      textBuffer.push(cleaned);
                      return;
                    }
                    var collapsed = cleaned.replace(/[ \r\n\t]+/g, ' ');
                    if (insideInlineWrapper) {
                      textBuffer.push(collapsed);
                      return;
                    }
                    var current = getCurrentTail();
                    var atBlockBoundary = current.length === 0 || current[current.length - 1] === '\n';
                    var prevEndedWithSpace = current.length > 0 && (current[current.length - 1] === ' ' || current[current.length - 1] === '\t');
                    if ((atBlockBoundary || prevEndedWithSpace) && collapsed.charAt(0) === ' ') {
                      collapsed = collapsed.slice(1);
                    }
                    if (collapsed) {
                      textBuffer.push(collapsed);
                    }
                  }

                  function wrapInlineDelimiter(startIdx, openDelim, closeDelim, outsideBoundaryIsStart) {
                    var rawInner = textBuffer.slice(startIdx).join('');
                    var core = rawInner.trim();
                    if (!core) {
                      textBuffer.splice(startIdx, textBuffer.length - startIdx);
                      return;
                    }
                    var edges = extractEdgeWhitespace(rawInner);
                    var outerBefore = textBuffer.slice(0, startIdx).join('');
                    var lastOuter = outerBefore.length > 0 ? outerBefore[outerBefore.length - 1] : '';
                    var leftFlanked = outsideBoundaryIsStart || outerBefore.length === 0 || lastOuter === '\n' || lastOuter === ' ' || lastOuter === '\t';
                    var leading = leftFlanked ? '' : edges.leading.replace(/[ \t\r\n]+/g, ' ');
                    var trailing = edges.trailing.replace(/[ \t\r\n]+/g, ' ');
                    textBuffer.splice(startIdx, textBuffer.length - startIdx, leading + openDelim + core + closeDelim + trailing);
                  }

                  function flushText() {
                    var joined = cleanInlineUnicode(textBuffer.join(''))
                      .replace(/[ \t]+\n/g, '\n')
                      .replace(/\n{3,}/g, '\n\n')
                      .trim();
                    if (joined && !isBoilerplateString(joined)) {
                      segments.push({ type: 'text', language: '', content: joined });
                    }
                    textBuffer = [];
                  }

                  var baseNoiseSelectors = [
                    'footer',
                    'nav',
                    'header',
                    'aside',
                    'form',
                    'button',
                    '.sr-only',
                    '.cdk-visually-hidden',
                    '.visually-hidden',
                    "[class*='visually-hidden']",
                    '.query-label',
                    '[hidden]',
                    '[inert]',
                    "[aria-hidden='true']",
                    ${jsq(sel.assistantAction)},
                    "[data-testid='copy-code-button']",
                    '.code-header-actions',
                    "[role='contentinfo']",
                    "[role='alert']",
                    "[role='separator']"
                  ];
                  var allStripSelectors = baseNoiseSelectors.concat(cfg.stripSelectors || []);

                  function stripBoilerplateLeafBlocks(rootClone) {
                    var blocks = querySafe(rootClone, 'div, p, span, section, h1, h2, h3, h4, h5, h6');
                    for (var b = 0; b < blocks.length; b++) {
                      var candidate = blocks[b];
                      if (!candidate || !candidate.parentNode) continue;
                      if (candidate.querySelector && candidate.querySelector('pre, article, table, .katex, [data-math], img')) continue;
                      var childContainerCount = querySafe(candidate, 'p, div, ul, ol').length;
                      if (childContainerCount >= 2) continue;
                      var txt = (candidate.textContent || '').replace(/\s+/g, ' ').trim();
                      if (!txt || isBoilerplateString(txt)) {
                        if (candidate.remove) candidate.remove();
                      }
                    }
                  }

                  function isPreWrapElement(el) {
                    var cls = (el && typeof el.className === 'string') ? el.className : '';
                    return /\bwhitespace-pre-wrap\b/.test(cls);
                  }

                  function extractCellInlineMarkdown(cellEl) {
                    var saved = textBuffer;
                    textBuffer = [];
                    for (var cc = 0; cc < cellEl.childNodes.length; cc++) {
                      walk(cellEl.childNodes[cc], null, false, false);
                    }
                    var md = cleanInlineUnicode(textBuffer.join(''))
                      .replace(/[ \r\n\t]+/g, ' ')
                      .replace(/\|/g, '\\|')
                      .trim();
                    textBuffer = saved;
                    return md;
                  }

                  function walkTable(tableEl) {
                    var rows = querySafe(tableEl, 'tr').filter(function(row) {
                      if (typeof row.closest !== 'function') return true;
                      var closestTable = row.closest('table');
                      return !closestTable || closestTable === tableEl;
                    });
                    if (!rows.length) return '';
                    var lines = [];
                    for (var r = 0; r < rows.length; r++) {
                      var rowEl = rows[r];
                      var cells = querySafe(rowEl, 'th, td').filter(function(cell) {
                        if (typeof cell.closest !== 'function') return true;
                        var closestTr = cell.closest('tr');
                        return !closestTr || closestTr === rowEl;
                      });
                      if (!cells.length) continue;
                      var cellTexts = [];
                      for (var c = 0; c < cells.length; c++) {
                        cellTexts.push(extractCellInlineMarkdown(cells[c]));
                      }
                      lines.push('| ' + cellTexts.join(' | ') + ' |');
                      if (lines.length === 1) {
                        var seps = [];
                        for (var s = 0; s < cellTexts.length; s++) seps.push('---');
                        lines.push('| ' + seps.join(' | ') + ' |');
                      }
                    }
                    return lines.length ? ('\n\n' + lines.join('\n') + '\n\n') : '';
                  }

                  function walk(node, listContext, preserveNewlines, insideInlineWrapper) {
                    if (!node) return;
                    if (node.nodeType === 3) {
                      appendTextChunk(node.nodeValue || '', !!preserveNewlines, !!insideInlineWrapper);
                      return;
                    }
                    if (node.nodeType !== 1) return;

                    var tag = (node.tagName || '').toLowerCase();
                    var nextPreserveNewlines = !!preserveNewlines || isPreWrapElement(node);

                    if (tag === 'pre') {
                      flushText();
                      var codeEl = node.querySelector('code');
                      var lang = detectLanguage(node, codeEl);
                      var codeText = (codeEl ? codeEl.textContent : node.textContent) || '';
                      codeText = codeText.replace(/\r\n?/g, '\n').replace(/^\n+|\n+$/g, '');
                      if (codeText.length > 0) {
                        segments.push({ type: 'code', language: lang, content: codeText });
                      }
                      return;
                    }

                    if (matchesAny(node, '.katex-display, .katex, [data-math], math-block, math-inline')) {
                      var tex = extractKatexTex(node);
                      if (tex) {
                        var isDisplayMath = matchesAny(node, '.katex-display, math-block') ||
                          (node.parentElement && matchesAny(node.parentElement, '.katex-display'));
                        if (isDisplayMath) {
                          appendBlockChunk('\n\n$$\n' + tex + '\n$$\n\n');
                        } else {
                          textBuffer.push('$' + tex + '$');
                        }
                        return;
                      }
                    }

                    if (tag === 'code') {
                      var formattedCode = formatTurndownInlineCode(node.textContent || '');
                      if (formattedCode) {
                        textBuffer.push(formattedCode);
                      }
                      return;
                    }

                    if (tag === 'br') {
                      trimTrailingSpacesOnLine();
                      textBuffer.push('\n');
                      return;
                    }

                    if (tag === 'hr') {
                      trimTrailingSpacesOnLine();
                      appendBlockChunk('\n\n---\n\n');
                      return;
                    }

                    if (tag === 'img') {
                      var srcRaw = (node.getAttribute && (node.getAttribute('src') || node.getAttribute('data-src'))) || '';
                      var trimmedSrc = String(srcRaw).trim();
                      if (!trimmedSrc) return;
                      var imgAlt = escapeTurndownImageAlt((node.getAttribute && node.getAttribute('alt')) || '');
                      if (/^data:image\//i.test(trimmedSrc) && trimmedSrc.length > 2048) {
                        textBuffer.push(imgAlt ? ('[Image: ' + imgAlt + ']') : '[image]');
                        return;
                      }
                      var imgDest = escapeTurndownLinkDest(trimmedSrc);
                      var imgTitle = escapeTurndownLinkTitle((node.getAttribute && node.getAttribute('title')) || '');
                      var imgTitlePart = imgTitle ? (' "' + imgTitle + '"') : '';
                      textBuffer.push('![' + imgAlt + '](' + imgDest + imgTitlePart + ')');
                      return;
                    }

                    if (tag === 'table') {
                      trimTrailingSpacesOnLine();
                      var mdTable = walkTable(node);
                      if (mdTable) appendBlockChunk(mdTable);
                      return;
                    }

                    if (tag === 'strong' || tag === 'b') {
                      var bStart = textBuffer.length;
                      var bOuter = getCurrentTail();
                      var bAtBoundary = bOuter.length === 0 || bOuter[bOuter.length - 1] === '\n';
                      for (var bi = 0; bi < node.childNodes.length; bi++) walk(node.childNodes[bi], listContext, nextPreserveNewlines, true);
                      wrapInlineDelimiter(bStart, '**', '**', bAtBoundary);
                      return;
                    }

                    if (tag === 'em' || tag === 'i') {
                      var eStart = textBuffer.length;
                      var eOuter = getCurrentTail();
                      var eAtBoundary = eOuter.length === 0 || eOuter[eOuter.length - 1] === '\n';
                      for (var ei = 0; ei < node.childNodes.length; ei++) walk(node.childNodes[ei], listContext, nextPreserveNewlines, true);
                      wrapInlineDelimiter(eStart, '*', '*', eAtBoundary);
                      return;
                    }

                    if (tag === 'del' || tag === 's') {
                      var dStart = textBuffer.length;
                      var dOuter = getCurrentTail();
                      var dAtBoundary = dOuter.length === 0 || dOuter[dOuter.length - 1] === '\n';
                      for (var di = 0; di < node.childNodes.length; di++) walk(node.childNodes[di], listContext, nextPreserveNewlines, true);
                      wrapInlineDelimiter(dStart, '~~', '~~', dAtBoundary);
                      return;
                    }

                    if (tag === 'a') {
                      var aStart = textBuffer.length;
                      var aOuter = getCurrentTail();
                      var aAtBoundary = aOuter.length === 0 || aOuter[aOuter.length - 1] === '\n';
                      for (var ai = 0; ai < node.childNodes.length; ai++) walk(node.childNodes[ai], listContext, nextPreserveNewlines, true);
                      var rawA = textBuffer.slice(aStart).join('');
                      var aCore = rawA.replace(/\s+/g, ' ').trim();
                      var hrefVal = (node.getAttribute && node.getAttribute('href')) || '';
                      var aTitleRaw = (node.getAttribute && node.getAttribute('title')) || '';
                      if (aCore && hrefVal && hrefVal !== '#' && !/^javascript:/i.test(hrefVal)) {
                        var aEdges = extractEdgeWhitespace(rawA);
                        var lastAOuter = aOuter.length > 0 ? aOuter[aOuter.length - 1] : '';
                        var aLeftFlanked = aAtBoundary || lastAOuter === ' ' || lastAOuter === '\t';
                        var aLeading = aLeftFlanked ? '' : aEdges.leading.replace(/[ \t\r\n]+/g, ' ');
                        var aTrailing = aEdges.trailing.replace(/[ \t\r\n]+/g, ' ');
                        var aDest = escapeTurndownLinkDest(hrefVal);
                        var aTitle = escapeTurndownLinkTitle(aTitleRaw);
                        var aTitlePart = aTitle ? (' "' + aTitle + '"') : '';
                        textBuffer.splice(aStart, textBuffer.length - aStart, aLeading + '[' + aCore + '](' + aDest + aTitlePart + ')' + aTrailing);
                      }
                      return;
                    }

                    if (tag === 'blockquote') {
                      var qSaved = textBuffer;
                      textBuffer = [];
                      for (var qi = 0; qi < node.childNodes.length; qi++) walk(node.childNodes[qi], listContext, nextPreserveNewlines, false);
                      var qBody = textBuffer.join('').replace(/[ \t]+\n/g, '\n').replace(/^\n+|\n+$/g, '').replace(/\n{3,}/g, '\n\n').trim();
                      textBuffer = qSaved;
                      if (qBody) {
                        var quoted = qBody.split('\n').map(function(line) { return line ? ('> ' + line) : '>'; }).join('\n');
                        trimTrailingSpacesOnLine();
                        appendBlockChunk('\n\n' + quoted + '\n\n');
                      }
                      return;
                    }

                    var headingMatch = tag.match(/^h([1-6])$/);
                    if (headingMatch) {
                      var hSaved = textBuffer;
                      textBuffer = [];
                      for (var hc = 0; hc < node.childNodes.length; hc++) {
                        walk(node.childNodes[hc], listContext, nextPreserveNewlines, false);
                      }
                      var headingBody = textBuffer.join('')
                        .replace(/[ \r\n\t]+/g, ' ')
                        .replace(/^(?:you said|أنت قلت|gemini said|قال\s*gemini|chatgpt said|claude said|deepseek said|duck\.ai said|duck said)\s*:?\s*/i, '')
                        .trim();
                      textBuffer = hSaved;
                      if (!headingBody || isBoilerplateString(headingBody)) {
                        return;
                      }
                      var hashes = '';
                      var level = parseInt(headingMatch[1], 10);
                      for (var h = 0; h < level; h++) hashes += '#';
                      trimTrailingSpacesOnLine();
                      appendBlockChunk('\n\n' + hashes + ' ' + headingBody + '\n\n');
                      return;
                    }

                    if (tag === 'ul' || tag === 'ol') {
                      var lSaved = textBuffer;
                      textBuffer = [];
                      var startAttr = (tag === 'ol' && node.getAttribute) ? node.getAttribute('start') : null;
                      var parsedStart = startAttr ? parseInt(startAttr, 10) : NaN;
                      var childIndex = !isNaN(parsedStart) ? (parsedStart - 1) : 0;
                      var nextDepth = listContext ? (listContext.depth + 1) : 0;
                      var listLines = [];
                      for (var lc = 0; lc < node.childNodes.length; lc++) {
                        var childNode = node.childNodes[lc];
                        if (childNode.nodeType === 1 && (childNode.tagName || '').toLowerCase() === 'li') {
                          childIndex += 1;
                          textBuffer = [];
                          walk(childNode, { ordered: tag === 'ol', index: childIndex, depth: nextDepth }, nextPreserveNewlines, false);
                          var itemStr = textBuffer.join('').replace(/^\n+|\n+$/g, '');
                          if (itemStr) listLines.push(itemStr);
                        } else {
                          walk(childNode, listContext, nextPreserveNewlines, false);
                        }
                      }
                      textBuffer = lSaved;
                      if (listLines.length > 0) {
                        var joinedList = listLines.join('\n');
                        trimTrailingSpacesOnLine();
                        if (listContext) {
                          appendBlockChunk('\n' + joinedList + '\n');
                        } else {
                          appendBlockChunk('\n\n' + joinedList + '\n\n');
                        }
                      }
                      return;
                    }

                    if (tag === 'li') {
                      var liSaved = textBuffer;
                      textBuffer = [];
                      for (var ic = 0; ic < node.childNodes.length; ic++) {
                        walk(node.childNodes[ic], listContext, nextPreserveNewlines, false);
                      }
                      var liBody = textBuffer.join('').replace(/[ \t]+\n/g, '\n').replace(/^\n+|\n+$/g, '').replace(/\n{3,}/g, '\n\n').trim();
                      textBuffer = liSaved;
                      if (!liBody || /^[#\s]+$/.test(liBody)) {
                        return;
                      }
                      var prefix = (listContext && listContext.ordered)
                        ? (listContext.index + '. ')
                        : '- ';
                      var contIndent = '';
                      for (var sp = 0; sp < prefix.length; sp++) contIndent += ' ';
                      var indentedBody = liBody.replace(/\n([^\n])/g, function(_, ch) { return '\n' + contIndent + ch; });
                      textBuffer.push(prefix + indentedBody);
                      return;
                    }

                    var isBlock = /^(p|div|section|article|tr|figcaption|figure|blockquote)$/.test(tag);
                    if (isBlock) {
                      trimTrailingSpacesOnLine();
                      var preTail = getCurrentTail();
                      if (textBuffer.length > 0 && preTail.length > 0 && preTail[preTail.length - 1] !== '\n') {
                        appendBlockChunk(tag === 'p' ? '\n\n' : '\n');
                      }
                    }

                    for (var c = 0; c < node.childNodes.length; c++) {
                      walk(node.childNodes[c], listContext, nextPreserveNewlines, insideInlineWrapper);
                    }

                    if (isBlock) {
                      trimTrailingSpacesOnLine();
                      var postTail = getCurrentTail();
                      if (postTail && postTail.slice(-2) !== '\n\n') {
                        appendBlockChunk(tag === 'p' ? '\n\n' : '\n');
                      }
                    }
                  }

                  for (var r = 0; r < nodesList.length; r++) {
                    if (!nodesList[r]) continue;
                    var clone = nodesList[r].cloneNode(true);
                    // Preserve code language badge before stripSelectors remove code header banners
                    var preNodes = querySafe(clone, 'pre');
                    for (var p = 0; p < preNodes.length; p++) {
                      var preEl = preNodes[p];
                      var codeEl = preEl.querySelector && preEl.querySelector('code');
                      var detectedLang = detectLanguage(preEl, codeEl);
                      if (detectedLang && !preEl.getAttribute('data-lang')) {
                        preEl.setAttribute('data-lang', detectedLang);
                      }
                    }
                    // Preserve KaTeX math annotation before .sr-only / [aria-hidden='true'] removal strips .katex-html
                    var mathNodes = querySafe(clone, '.katex-display, .katex');
                    for (var mn = 0; mn < mathNodes.length; mn++) {
                      var mathEl = mathNodes[mn];
                      var texVal = extractKatexTex(mathEl);
                      if (texVal && mathEl.setAttribute) {
                        mathEl.setAttribute('data-math', texVal);
                      }
                    }
                    for (var s = 0; s < allStripSelectors.length; s++) {
                      var noise = querySafe(clone, allStripSelectors[s]);
                      noise.forEach(function(n) {
                        if (n && n.closest && n.closest('.katex')) return;
                        if (n && n.remove) n.remove();
                      });
                    }
                    stripBoilerplateLeafBlocks(clone);
                    if (r > 0 && textBuffer.length > 0) {
                      appendBlockChunk('\n\n');
                    }
                    walk(clone, null, false, false);
                  }
                  flushText();
                  return segments;
                }

                function isElementVisible(el) {
                  if (!el || el.nodeType !== 1) return false;
                  if (el.hasAttribute('hidden') || el.hasAttribute('inert') || el.getAttribute('aria-hidden') === 'true') return false;
                  if (el.closest && el.closest("[hidden], [inert], [aria-hidden='true']")) return false;
                  if (typeof window.getComputedStyle === 'function') {
                    var cur = el;
                    var steps = 0;
                    while (cur && cur.nodeType === 1 && steps < 8) {
                      var style = window.getComputedStyle(cur);
                      if (style && (style.display === 'none' || style.visibility === 'hidden')) return false;
                      cur = cur.parentElement;
                      steps += 1;
                    }
                  }
                  return true;
                }

                function isChromeNode(el) {
                  if (!el || el.nodeType !== 1) return true;
                  var tag = (el.tagName || '').toLowerCase();
                  if (/^(nav|header|footer|aside|form|script|style|noscript|textarea|input|select)$/.test(tag)) {
                    return true;
                  }
                  if (el.closest && el.closest("nav, header, footer, aside, form, [role='contentinfo'], [role='alert'], [contenteditable='true']")) {
                    return true;
                  }
                  return false;
                }

                function isBoilerplateText(el, hasExplicitRole) {
                  if (isRootContainer(el)) return true;
                  var raw = ((el && el.textContent) || '').replace(/\s+/g, ' ').trim();
                  if (!raw) return true;
                  if (/^[#\s]+$/.test(raw)) return true;
                  if (el.querySelector && el.querySelector(${jsq("pre, article, section, ul, ol, table, " + sel.contentSignals)})) {
                    return false;
                  }
                  if (!hasExplicitRole && querySafe(el, 'p, div').length >= 2) {
                    return false;
                  }
                  var lower = raw.toLowerCase();
                  if (raw.length <= 320 && (
                    lower.indexOf('chatgpt is ai and can make mistakes') !== -1 ||
                    lower.indexOf('chatgpt can make mistakes') !== -1 ||
                    lower.indexOf('get better writing help') !== -1 ||
                    lower.indexOf('log in for more personalized help') !== -1 ||
                    lower.indexOf("you'll get smarter responses") !== -1 ||
                    lower.indexOf('you\u2019ll get smarter responses') !== -1 ||
                    lower.indexOf('sign up for free') !== -1 ||
                    lower.indexOf('log in or sign up') !== -1 ||
                    lower.indexOf('by messaging chatgpt, you agree') !== -1 ||
                    lower.indexOf('check important info') !== -1 ||
                    lower.indexOf('claude can make mistakes') !== -1 ||
                    lower.indexOf('gemini may display inaccurate info') !== -1 ||
                    lower.indexOf('ai-generated, for reference only') !== -1
                  )) {
                    if (!hasExplicitRole || raw.length <= 200) return true;
                  }
                  if (!hasExplicitRole && raw.length <= 120 && /^(?:you said|أنت قلت|gemini said|قال\s*gemini|chatgpt said|claude said|deepseek said|duck\.ai said|duck said|log\s*in|sign\s*up|sign\s*in)(\s+(or|for)\s+(sign\s*up|free|continue))?\s*:?[.!]?$/i.test(raw)) {
                    return true;
                  }
                  return false;
                }

                function inferTurnRole(el, index) {
                  var explicit = (el.getAttribute && (
                    el.getAttribute(${jsq(sel.roleAttributes[0])}) ||
                    el.getAttribute(${jsq(sel.roleAttributes[1])}) ||
                    el.getAttribute(${jsq(sel.roleAttributes[2])}) ||
                    el.getAttribute(${jsq(sel.roleAttributes[3])})
                  )) || '';
                  var explicitLower = explicit.trim().toLowerCase();
                  if (explicitLower === 'user' || explicitLower === 'human') return 'user';
                  if (explicitLower === 'assistant' || explicitLower === 'model') return 'assistant';

                  var innerRoleEl = el.querySelector && el.querySelector(${jsq(sel.roleAttributeSelector)});
                  if (innerRoleEl) {
                    var innerExplicit = (
                      innerRoleEl.getAttribute(${jsq(sel.roleAttributes[0])}) ||
                      innerRoleEl.getAttribute(${jsq(sel.roleAttributes[1])}) ||
                      innerRoleEl.getAttribute(${jsq(sel.roleAttributes[2])}) ||
                      ''
                    ).trim().toLowerCase();
                    if (innerExplicit === 'user' || innerExplicit === 'human') return 'user';
                    if (innerExplicit === 'assistant' || innerExplicit === 'model') return 'assistant';
                  }

                  var hasUserBubble = !!(
                    matchesAny(el, ${jsq(sel.userBubbles)}) ||
                    (el.querySelector && el.querySelector(${jsq(sel.userBubbles)}))
                  );
                  var hasAssistantContent = !!(
                    matchesAny(el, ${jsq(sel.assistantMarkers)}) ||
                    (el.querySelector && el.querySelector(${jsq(sel.assistantMarkers)}))
                  );
                  if (hasUserBubble && !hasAssistantContent) return 'user';
                  if (hasAssistantContent && !hasUserBubble) return 'assistant';

                  if (matchesAny(el, cfg.userMessageSelector)) return 'user';
                  if (matchesAny(el, cfg.assistantMessageSelector)) return 'assistant';

                  var testId = (el.getAttribute && el.getAttribute('data-testid')) || '';

                  // r391: the page's own names for the turn - its class names, its test id, its aria-label. This is
                  // markup the provider wrote to describe the turn, not a guess about where the turn sits, which is
                  // why it stays when the two positional rules below came out.
                  var attrText = [
                    explicit,
                    testId,
                    typeof el.className === 'string' ? el.className : '',
                    (el.getAttribute && el.getAttribute('aria-label')) || ''
                  ].join(' ').toLowerCase();
                  if (/\buser\b|human|prompt|question|fbb737a4/.test(attrText)) return 'user';
                  if (/assistant|model|claude|gpt|gemini|deepseek|ds-markdown|bot|response/.test(attrText)) return 'assistant';

                  // r391: nothing on this element says what it is. The old body ended with
                  // `return index % 2 === 0 ? 'user' : 'assistant'`, which is a guess about position, and a guess
                  // written into the file is worse than a turn left out: the reader cannot tell the two apart. An
                  // empty string means "no role", and every caller drops and counts it.
                  //
                  // Two positional rules came out in this round: this one, and the `conversation-turn-N` parity
                  // above it. A turn's number is its position, and where the page says nothing else, position is
                  // not evidence.
                  return '';
                }

                function filterOutermostNodes(nodes) {
                  return nodes.filter(function(el) {
                    return !nodes.some(function(other) {
                      return other !== el && other.contains(el);
                    });
                  });
                }

                // r363: the turn candidates, from ExtractionSelectors.SHIPPED. The order is the table's order and
                // it is the order that used to be here.
                var INDIVIDUAL_TURN_SELECTOR = ${jsq(sel.individualTurnSelectors.joinToString(", "))};

                function hasMultipleDescendantTurns(el) {
                  if (!el || !el.querySelectorAll) return false;
                  if (matchesAny(el, ${jsq(sel.structuralTurnMarkers)})) {
                    return false;
                  }
                  var nested = querySafe(el, INDIVIDUAL_TURN_SELECTOR).filter(function(node) {
                    return node !== el;
                  });
                  if (nested.length < 2) return false;
                  return filterOutermostNodes(nested).length >= 2;
                }

                function filterIndividualTurnNodes(nodes) {
                  var cleaned = nodes.filter(function(el) {
                    return !hasMultipleDescendantTurns(el);
                  });
                  return filterOutermostNodes(cleaned);
                }

                function resolveContentRootsForTurn(el, role, isChatGptTurn) {
                  if (!isChatGptTurn) return [el];
                  if (role === 'user') {
                    var userWrap = querySafe(el, '.whitespace-pre-wrap');
                    if (userWrap.length > 0) return filterOutermostNodes(userWrap);
                    var userBubble = querySafe(el, ${jsq(sel.userBubbles)});
                    if (userBubble.length > 0) return filterOutermostNodes(userBubble);
                    return [el];
                  }
                  var mdRoots = querySafe(el, ${jsq(sel.assistantContent)}).filter(function(node) {
                    if (node.closest && node.closest(${jsq(sel.reasoningPanels)})) return false;
                    return !isBoilerplateText(node, false);
                  });
                  if (mdRoots.length > 0) return filterOutermostNodes(mdRoots);
                  return [el];
                }

                var seen = [];
                var items = [];
                // r391: turns the page showed but never said whose they were. Dropped, counted, and reported.
                var unclassifiedTurns = 0;
                var usedHeuristicFallback = false;

                                // r277: the selector the page itself proposes for the turns the structural fallback found: the
                // first turn anchor as a tag plus one of its classes that still matches at least two nodes, so it
                // is specific enough to describe a turn and loose enough to survive a re-render.
                function proposeTurnSelector(itemList) {
                  try {
                    if (!itemList || !itemList.length) return null;
                    var el = itemList[0].sortAnchor || (itemList[0].els && itemList[0].els[0]) || null;
                    if (!el || !el.tagName) return null;
                    var tag = String(el.tagName).toLowerCase();
                    if (tag === 'html' || tag === 'body' || tag === 'main') return null;
                    var cls = '';
                    try {
                      cls = (typeof el.className === 'string')
                        ? el.className
                        : (el.getAttribute ? (el.getAttribute('class') || '') : '');
                    } catch (_) { cls = ''; }
                    var parts = String(cls).split(/\s+/);
                    for (var i = 0; i < parts.length; i++) {
                      var part = parts[i];
                      if (!part || part.length > 40) continue;
                      var candidate = tag + '.' + part;
                      try {
                        if (document.querySelectorAll(candidate).length >= 2) return candidate;
                      } catch (_) {}
                    }
                    var role = el.getAttribute ? el.getAttribute(${jsq(sel.roleAttributes[0])}) : null;
                    if (role) return '[' + ${jsq(sel.roleAttributes[0])} + '="' + role + '"]';
                    return null;
                  } catch (_) { return null; }
                }

// r391: one way into `items`, so a turn with no established role cannot slip in through a path that forgot to
                // check. The old code pushed it with a positional guess; now it is dropped and counted, and the count
                // reaches the file's header and the save notice.
                function pushTurn(els, anchor, role) {
                  if (!role) { unclassifiedTurns++; return; }
                  items.push({ els: els, sortAnchor: anchor, role: role });
                }

function pushUnique(el, role, hasExplicitRole, contentRoots) {                  if (!el || isRootContainer(el) || !isElementVisible(el) || isChromeNode(el)) return;
                  if (el.closest && el.closest(${jsq(sel.reasoningPanels)})) return;
                  if (hasMultipleDescendantTurns(el)) return;
                  if (isBoilerplateText(el, !!hasExplicitRole)) return;
                  if (seen.indexOf(el) !== -1) return;
                  for (var i = 0; i < seen.length; i++) {
                    if (seen[i].contains(el) || el.contains(seen[i])) return;
                  }
                  seen.push(el);
                  pushTurn((contentRoots && contentRoots.length > 0) ? contentRoots : [el], el, role);
                }

                // Prefer virtualized turn snapshots captured during hydration if React unmounted offscreen turns
                var liveMountedCount = querySafe(document, ${jsq(sel.liveTurnSelector)}).length;
                if (capturedSnapshots && capturedSnapshots.length > liveMountedCount) {
                  capturedSnapshots.forEach(function(snapEl) {
                    if (!snapEl || isRootContainer(snapEl) || hasMultipleDescendantTurns(snapEl)) return;
                    if (isBoilerplateText(snapEl, true)) return;
                    var resolvedRole = inferTurnRole(snapEl, items.length);
                    var contentRoots = resolveContentRootsForTurn(snapEl, resolvedRole, true);
                    pushTurn(contentRoots, snapEl, resolvedRole);
                  });
                }

                // r277: Priority 0, the healed selector. A candidate like every other: it only wins when it
                // matches at least two turns, and when it does not, everything below runs exactly as before.
                if (items.length === 0 && cfg.healedSelector) {
                  var healedNodes = [];
                  try {
                    healedNodes = filterIndividualTurnNodes(querySafe(cfg.healedSelector)).filter(function(el) {
                      return !isRootContainer(el) && isElementVisible(el);
                    });
                  } catch (_) { healedNodes = []; }
                  if (healedNodes.length >= 2) {
                    healedNodes.forEach(function(el) {
                      pushUnique(el, inferTurnRole(el, items.length), false);
                    });
                    if (items.length > 0) {
                      cfg.matchedTier = 'healed';
                      cfg.matchedHealedSelector = cfg.healedSelector;
                    }
                  }
                }

                // Priority 1A: Exact individual ChatGPT turn bubbles (never match multi-turn wrappers)
                if (items.length === 0) {
                  var chatGptArticles = filterIndividualTurnNodes(
                    querySafe(document, ${jsq(sel.chatGptTurnSelector)})
                  );
                  if (chatGptArticles.length > 0) {
                    chatGptArticles.forEach(function(el) {
                      var resolvedRole = inferTurnRole(el, items.length);
                      var contentRoots = resolveContentRootsForTurn(el, resolvedRole, true);
                      pushUnique(el, resolvedRole, true, contentRoots);
                    });
                  } else {
                    var roleNodes = filterIndividualTurnNodes(
                      querySafe(document, '[' + ${jsq(sel.roleAttributes[0])} + ']')
                    );
                    roleNodes.forEach(function(el) {
                      var resolvedRole = inferTurnRole(el, items.length);
                      var contentRoots = resolveContentRootsForTurn(el, resolvedRole, true);
                      pushUnique(el, resolvedRole, true, contentRoots);
                    });
                  }
                }

                // Priority 1B: Provider explicit individual turn selectors (Claude, Gemini, DeepSeek, etc.)
                if (items.length === 0) {
                  filterIndividualTurnNodes(querySafe(document, cfg.userMessageSelector)).forEach(function(el) {
                    pushUnique(el, 'user', true);
                  });
                  filterIndividualTurnNodes(querySafe(document, cfg.assistantMessageSelector)).forEach(function(el) {
                    pushUnique(el, 'assistant', true);
                  });
                }

                // Priority 2: Combined messageTurnSelector (individual turn bubbles only)
                if (items.length === 0 && cfg.messageTurnSelector) {
                  var turnNodes = querySafe(document, cfg.messageTurnSelector).filter(function(el) {
                    return !isRootContainer(el) && !hasMultipleDescendantTurns(el) && isElementVisible(el) && !isChromeNode(el) && !isBoilerplateText(el, false);
                  });
                  filterIndividualTurnNodes(turnNodes).forEach(function(el) {
                    pushUnique(el, inferTurnRole(el, items.length), false);
                  });
                }

                // Priority 3: Smart Grouped Semantic Fallback over <main> (never treat <main> as one bubble)
                if (items.length === 0) {
                  usedHeuristicFallback = true;
                  // r264: two passes over the same fallback. Pass 0 applies the provider's exclusion
                  // list, so furniture is not mistaken for a message and the single-child walk can
                  // step past a sidebar or toolbar that sits next to the conversation. If the list
                  // rejects everything the page has, pass 1 runs the fallback exactly as it ran
                  // before this round: a list that does not fit can cost the label, never the capture.
                  useExclusionFilter = exclusionsUsable();
                  for (var p3pass = 0; p3pass < 2 && items.length === 0; p3pass++) {
                  if (p3pass === 1) useExclusionFilter = false;
                  var mainRoot = document.querySelector('main') || document.body;
                  if (mainRoot) {
                    var topArticles = querySafe(mainRoot, 'article').filter(function(el) {
                      return !isRootContainer(el) && isElementVisible(el) && !isChromeNode(el) && !isExcludedNode(el) && !isBoilerplateText(el, false);
                    });
                    topArticles = filterOutermostNodes(topArticles);

                    if (topArticles.length > 0) {
                      topArticles.forEach(function(el) {
                        var role = inferTurnRole(el, items.length);
                        var isGptLike = /^$turnTestIdPrefix/.test(el.getAttribute('data-testid') || '') || cfg.providerId === 'chatgpt';
                        pushUnique(el, role, false, resolveContentRootsForTurn(el, role, isGptLike));
                      });
                    } else {
                      function getMeaningfulChildren(node) {
                        return Array.prototype.slice.call(node.children || []).filter(function(child) {
                          if (!child || child.nodeType !== 1 || isRootContainer(child)) return false;
                          if (!isElementVisible(child) || isChromeNode(child) || isExcludedNode(child) || isBoilerplateText(child, false)) return false;
                          var textLen = (child.textContent || '').replace(/\s+/g, ' ').trim().length;
                          return textLen > 0 || !!child.querySelector('pre');
                        });
                      }

                      function hasDirectProse(node) {
                        return Array.prototype.slice.call(node.children || []).some(function(child) {
                          return child.nodeType === 1 && /^(p|ul|ol|pre|blockquote|table|h[1-6])$/.test((child.tagName || '').toLowerCase());
                        });
                      }

                      var cursor = mainRoot;
                      for (var depth = 0; depth < 8; depth++) {
                        var children = getMeaningfulChildren(cursor);
                        if (children.length !== 1) break;
                        var only = children[0];
                        var onlyTag = (only.tagName || '').toLowerCase();
                        if (!/^(div|section)$/.test(onlyTag) || hasDirectProse(only)) break;
                        cursor = only;
                      }

                      var branchChildren = getMeaningfulChildren(cursor);
                      var hasContainerTurns = branchChildren.some(function(child) {
                        var cTag = (child.tagName || '').toLowerCase();
                        return /^(article|section|div)$/.test(cTag);
                      });

                      if (hasContainerTurns) {
                        for (var m = 0; m < branchChildren.length; m++) {
                          var block = branchChildren[m];
                          var bTag = (block.tagName || '').toLowerCase();
                          if (/^(article|section|div)$/.test(bTag)) {
                            pushUnique(block, inferTurnRole(block, items.length), false);
                          } else if (items.length > 0 && /^(ul|ol|pre|blockquote|table)$/.test(bTag)) {
                            items[items.length - 1].els.push(block);
                          } else {
                            pushUnique(block, inferTurnRole(block, items.length), false);
                          }
                        }
                      } else if (branchChildren.length > 0) {
                        var currentGroup = [];
                        for (var db = 0; db < branchChildren.length; db++) {
                          var node = branchChildren[db];
                          var nTag = (node.tagName || '').toLowerCase();
                          if (/^(ul|ol|pre|blockquote|table)$/.test(nTag) && currentGroup.length > 0) {
                            currentGroup.push(node);
                          } else {
                            if (currentGroup.length > 0) {
                              pushTurn(currentGroup, currentGroup[0], inferTurnRole(currentGroup[0], items.length));
                            }
                            currentGroup = [node];
                          }
                        }
                        if (currentGroup.length > 0) {
                          pushTurn(currentGroup, currentGroup[0], inferTurnRole(currentGroup[0], items.length));
                        }
                      }
                    }
                  }
                  }

                  // r264: pass 0 found the messages with the provider's exclusion list applied.
                  // The label is written at the return below, where the message count is known.
                }

                // Sort strictly in chronological DOM order (unless already ordered by captured snapshot offset)
                if (!capturedSnapshots || capturedSnapshots.length <= liveMountedCount) {
                  items.sort(function(a, b) {
                    var elA = a.sortAnchor || a.els[0];
                    var elB = b.sortAnchor || b.els[0];
                    if (elA === elB) return 0;
                    var pos = elA.compareDocumentPosition(elB);
                    if (pos & Node.DOCUMENT_POSITION_FOLLOWING) return -1;
                    if (pos & Node.DOCUMENT_POSITION_PRECEDING) return 1;
                    return 0;
                  });
                }

                // r363: when the page produced nothing, which of the three selectors matched nothing. The role is
                // reported rather than a sentence, because the sentence needs the provider's own selector text and
                // that lives on the profile in Kotlin, not in this script.
                function firstMissedRole() {
                  var probes = [
                    { role: 'turn', selector: cfg.messageTurnSelector },
                    { role: 'user', selector: cfg.userMessageSelector },
                    { role: 'assistant', selector: cfg.assistantMessageSelector }
                  ];
                  for (var pi = 0; pi < probes.length; pi++) {
                    var probe = probes[pi];
                    if (!probe.selector) continue;
                    if (querySafe(document, probe.selector).length === 0) return probe.role;
                  }
                  return null;
                }

                var messages = [];
                for (var idx = 0; idx < items.length; idx++) {
                  if (!items[idx].role) { unclassifiedTurns++; continue; }
                  // r390: the turn's reasoning is read as its own part before the answer's text.
                  var segs = reasoningSegmentsFor(items[idx].sortAnchor, items[idx].els)
                    .concat(extractSegments(items[idx].els));
                  if (segs.length > 0) {
                    messages.push({ role: items[idx].role, segments: segs });
                  }
                }

                return JSON.stringify({
                  title: document.title || '',
                  url: window.location.href || '',
                  usedHeuristicFallback: usedHeuristicFallback && messages.length > 0,
                  // r277: which tier actually read the page, and what the page proposed when it was the
                  // structural one. The proposal is checked in Kotlin before it is ever stored.
                  matchedTier: messages.length > 0
                    ? (cfg.matchedTier || (usedHeuristicFallback ? 'structural' : 'profile'))
                    : null,
                  healedSelectorUsed: cfg.matchedHealedSelector || null,
                  proposedSelector: proposeTurnSelector(items),
                  extractionTier: 'dom_hydrated',
                  // Which selector generation actually described this page, or null when the profile has
                  // no versions. Without it a capture cannot be reproduced: the same profile on a
                  // redesigned page reads differently and nothing in the transcript says why.
                  // r264: this is the field that already says which selectors described the page.
                  // A capture only the exclusion pass could produce says so here, in the same
                  // field, instead of in a second parallel one.
                  matchedVersion: (messages.length > 0 && useExclusionFilter)
                    ? 'exclusion-discovery'
                    : (cfg.matchedVersion || null),
                  // r363: only when nothing was read. A capture with messages does not need to explain a miss.
                  selectorMiss: messages.length === 0 ? firstMissedRole() : null,
                  // r391: turns that were on the page and could not be attributed. The reader drops them rather than
                  // guessing, and this is the number that lets the file say so.
                  unclassifiedTurns: unclassifiedTurns,
                  messages: messages
                });
              } catch (err) {
                return JSON.stringify({
                  title: document.title || '',
                  url: window.location.href || '',
                  usedHeuristicFallback: false,
                  extractionTier: 'dom_hydrated',
                  matchedVersion: (typeof cfg !== 'undefined' && cfg && cfg.matchedVersion) || null,
                  error: String(err),
                  messages: []
                });
              }
            })();
        """.trimIndent()
    }

    fun parseEvaluateJavascriptResult(
        rawEvalResult: String?,
        providerId: String,
        providerLabel: String,
        fallbackUrl: String,
        fallbackTitle: String,
        timestampMs: Long = System.currentTimeMillis(),
        overrideTranscriptFilePath: String? = null,
        overridePreviewText: String? = null,
        reachedHistoryBoundary: Boolean = true,
        /**
         * r361: why this capture is partial, when the caller knows. A sweep that stopped on its clock passes
         * [HydrationBudget.clockLimitNote]; null keeps the historical boundary sentence.
         */
        historyBoundaryNote: String? = null,
        /** r315: the route this DOM read was taken on, written into the file's header. */
        captureMode: String? = null,
        /**
         * r321: how much of the page had rendered when this DOM read was taken. The caller measures it with
         * [buildHydrationQualityScript] and judges it with [HydrationCheck]; the file carries the verdict.
         */
        hydration: HydrationCheck.Report? = null
    ): ExtractedTranscript {
        val unwrappedJson = unwrapJsString(rawEvalResult)
        val root = if (unwrappedJson.isNotBlank()) JSONObject(unwrappedJson) else JSONObject()
        val pageTitle = root.optString("title").ifBlank { fallbackTitle }
        val sourceUrl = root.optString("url").ifBlank { fallbackUrl }
        val usedHeuristicFallback = root.optBoolean("usedHeuristicFallback", false)
        val extractionTier = root.optString("extractionTier", "dom_hydrated").ifBlank { "dom_hydrated" }
        val matchedSelectorVersion = root.optString("matchedVersion")
            .takeIf { it.isNotBlank() && it != "null" }

        val messagesJson = root.optJSONArray("messages") ?: JSONArray()
        var codeBlockCount = root.optInt("codeBlockCount", 0)
        // r391: a message whose role this reader cannot read is not an assistant turn. The script drops an
        // unattributed turn and counts it; if one ever arrives here anyway, it is dropped and counted here too,
        // rather than coerced into "assistant" by an else branch.
        var rolelessPayloadMessages = 0
        val parsedMessages: List<ExtractedMessage> = buildList<ExtractedMessage> {
            for (i in 0 until messagesJson.length()) {
                val msgObj = messagesJson.optJSONObject(i) ?: continue
                val role = when (msgObj.optString("role")) {
                    "user" -> "user"
                    "assistant" -> "assistant"
                    else -> ""
                }
                if (role.isEmpty()) {
                    rolelessPayloadMessages++
                    continue
                }
                val segsArray = msgObj.optJSONArray("segments") ?: JSONArray()
                val segments: List<TranscriptSegment> = buildList<TranscriptSegment> {
                    for (j in 0 until segsArray.length()) {
                        val segObj = segsArray.optJSONObject(j) ?: continue
                        val type = segObj.optString("type", "text")
                        val language = segObj.optString("language", "")
                        val rawContent = segObj.optString("content", "")
                        // The provider's own speaker label lives inside the bubble, so it has to be
                        // removed here rather than by a CSS strip: the label is part of the text.
                        val content = if (type == "code") {
                            rawContent
                        } else {
                            stripSpeakerLabels(rawContent)
                        }
                        if (content.isNotBlank()) {
                            // r390: a reasoning part is kept as one segment. It is not body text: classifying it
                            // with the text-block reader would fold the model's thinking into the answer's
                            // paragraphs, and the file could no longer say which part is which.
                            if (type == "code" || type == "reasoning") {
                                if (type == "code") codeBlockCount++
                                add(TranscriptSegment(type = type, language = language, content = content))
                            } else {
                                // r281: one classifier for every path. The page hands back a text run; which
                                // blocks it holds is decided here, by the same function the markdown parsers
                                // use, so a table in a DOM capture and a table in a data-layer capture are
                                // the same type.
                                addAll(classifyTextBlocks(content))
                            }
                        }
                    }
                }
                if (segments.isNotEmpty()) {
                    add(ExtractedMessage(role = role, segments = segments))
                }
            }
        }
        // Last line of defence against duplicate capture, and against a capture that only saw the
        // opening line of a turn. Non-adjacent repeats are kept, because a user really can send
        // "continue" twice.
        val messages: List<ExtractedMessage> = buildList<ExtractedMessage> {
            for (message in parsedMessages) {
                val previous: ExtractedMessage? = lastOrNull()
                if (previous != null && previous.role == message.role) {
                    val previousText = messageText(previous)
                    val nextText = messageText(message)
                    if (previousText == nextText) continue
                    if (previousText.length >= 8 && nextText.startsWith(previousText)) {
                        removeAt(lastIndex)
                    }
                }
                add(message)
            }
        }

        // r328: this path reports its blocks too. Every text run it is handed is classified (code, math,
        // quote, table, list, text), so there is no unclassified residue to count; a session-API payload
        // declares its own block types, and the ones this reader declined to read arrive as `unread`.
        val segmentCounts = messages.flatMap { message -> message.segments }
            .groupingBy { segment -> segment.type }.eachCount()
        val unreadBlocks = buildMap {
            val unreadJson = root.optJSONObject("unread") ?: JSONObject()
            for (key in unreadJson.keys()) {
                val count = unreadJson.optInt(key, 0)
                if (count > 0) put(key, count)
            }
        }
        val integrityNote = TranscriptIntegrity.textPathLine(
            segmentsByType = segmentCounts,
            messageCount = messages.size,
            unread = unreadBlocks
        )
        // r390: turns the reader could read but could not attribute. The file says how many and why, because a
        // transcript that is missing turns and does not say so is the failure this app exists to stop.
        val unclassifiedTurns = root.optInt("unclassifiedTurns", 0) + rolelessPayloadMessages
        val roleDropNote = if (unclassifiedTurns > 0) {
            unclassifiedTurns.toString() + " turn(s) on the page could not be given a role from " +
                providerLabel + "'s own selectors, so they were left out rather than labelled. " +
                "This file is missing them."
        } else {
            null
        }

        val markdown = formatTranscriptMarkdown(
            providerLabel = providerLabel,
            sourceUrl = sourceUrl,
            pageTitle = pageTitle,
            messages = messages,
            timestampMs = timestampMs,
            reachedHistoryBoundary = reachedHistoryBoundary,
            historyBoundaryNote = historyBoundaryNote,
            duplicateMessageCount = (parsedMessages.size - messages.size).coerceAtLeast(0),
            extractionTier = extractionTier,
            usedHeuristicFallback = usedHeuristicFallback,
            selectorVersion = matchedSelectorVersion,
            captureMode = captureMode,
            integrityNote = integrityNote,
            roleDropNote = roleDropNote,
            hydration = hydration
        )

        return ExtractedTranscript(
            providerId = providerId,
            providerLabel = providerLabel,
            sourceUrl = sourceUrl,
            pageTitle = pageTitle,
            messages = messages,
            codeBlockCount = codeBlockCount,
            markdownContent = markdown,
            usedHeuristicFallback = usedHeuristicFallback,
            extractionTier = extractionTier,
            matchedSelectorVersion = matchedSelectorVersion,
            // r277: which tier read the page, and the proposal the page made when it was the structural one.
            matchedTier = root.optString("matchedTier").takeIf { it.isNotBlank() && it != "null" },
            healedSelectorUsed = root.optString("healedSelectorUsed").takeIf { it.isNotBlank() && it != "null" },
            proposedSelector = root.optString("proposedSelector").takeIf { it.isNotBlank() && it != "null" },
            selectorMiss = root.optString("selectorMiss").takeIf { it.isNotBlank() && it != "null" },
            transcriptFilePath = overrideTranscriptFilePath.orEmpty(),
            previewText = overridePreviewText.orEmpty(),
            rawMessageCount = parsedMessages.size,
            duplicateMessageCount = (parsedMessages.size - messages.size).coerceAtLeast(0),
            partialNote = roleDropNote
        )
    }

    private val HEADING_PREFIX_REGEX = Regex("^#{1,6}\\s*")

    /**
     * Gemini renders a visually hidden speaker label inside the bubble: "طلبك" for the user turn and
     * "قال Gemini" for the model turn, both as heading elements, and it repeats the user's text as a
     * truncated one-line preview above the full text. Left alone, all of that lands in the exported
     * transcript as content.
     */
    private val SPEAKER_LABEL_REGEX = Regex(
        "^(?:طلبك|(?:قال|قالت)\\s+\\S{1,40}|You said|(?:[A-Za-z][\\w .'-]{0,24})\\s+(?:said|says|replied))" +
            "\\s*[:：]?\\s*",
        RegexOption.IGNORE_CASE
    )

    private fun messageText(message: ExtractedMessage): String =
        message.segments.joinToString("\n") { it.content.trim() }.trim()

    // Deliberately not "starts with the provider name": a real message can open with "Gemini 4
    // Hydrogen ..." and stripping that would eat content. Only explicit speaker labels match.
    private fun isSpeakerLabelStart(text: String): Boolean =
        SPEAKER_LABEL_REGEX.containsMatchIn(text.trimStart())

    /** Removes a provider speaker label, and the truncated preview Gemini puts under it. */
    private fun stripSpeakerLabels(text: String): String {
        if (text.isBlank()) return text
        val lines = text.split('\n').toMutableList()
        val firstLine = lines.firstOrNull().orEmpty()
        val heading = HEADING_PREFIX_REGEX.find(firstLine)
        val candidate = if (heading != null) {
            firstLine.substring(heading.range.last + 1)
        } else {
            firstLine
        }
        if (isSpeakerLabelStart(candidate)) {
            val cleaned = SPEAKER_LABEL_REGEX.replace(candidate.trimStart(), "").trim()
            if (cleaned.isEmpty()) {
                lines.removeAt(0)
            } else {
                lines[0] = cleaned
            }
        }
        // "text…" followed by the same text in full is a preview, not a second message.
        if (lines.size >= 2) {
            val preview = lines[0].trim()
            val truncated = preview.endsWith("\u2026") || preview.endsWith("...")
            if (truncated) {
                val probe = preview.dropLast(1).trim().take(24)
                val rest = lines.drop(1).joinToString("\n").trimStart()
                if (probe.length >= 12 && rest.startsWith(probe)) {
                    lines.removeAt(0)
                }
            }
        }
        return lines.joinToString("\n").trim()
    }

    /**
     * Everything above the first turn: title, provider, source, counts, extraction path.
     *
     * Split out from [formatTranscriptMarkdown] so the manual-capture path can write the header
     * once and then append turns to the file as they are captured, instead of building the whole
     * transcript in memory and writing it at the end.
     */
    fun formatTranscriptHeader(
        providerLabel: String,
        sourceUrl: String,
        pageTitle: String,
        messageCount: Int,
        timestampMs: Long = System.currentTimeMillis(),
        reachedHistoryBoundary: Boolean = true,
        /**
         * r361: the sentence that replaces [HISTORY_BOUNDARY_WARNING] when the caller knows why the capture is
         * partial - a sweep that stopped on its clock, for instance. Null keeps the historical sentence.
         */
        historyBoundaryNote: String? = null,
        duplicateMessageCount: Int = 0,
        extractionTier: String = "",
        usedHeuristicFallback: Boolean = false,
        /**
         * Which generation of the provider's selectors produced this capture, when the page reported one.
         * r135 put it on the transcript and r136 in the diagnostic log; the export is the artifact the
         * user keeps, and it was the one place that still could not say which selectors ran.
         */
        selectorVersion: String? = null,
        /**
         * r278: the data layer that answered, when one did. The file is what the user keeps, and "which of the
         * two readers produced this" is the first question a wrong transcript raises.
         */
        dataLayerSource: String? = null,
        /**
         * r315: which route produced this file - the provider's own data, its session API, a scroll capture,
         * or a scroll capture the endpoint mode fell back to. The setting has to be checkable from the
         * artefact, so the route is in the artefact.
         */
        captureMode: String? = null,
        /**
         * r317: the block-level report ported from promptfold. Present when the reader that produced this
         * transcript counted its blocks, which is every parser that walks a provider's content array.
         */
        integrity: TranscriptIntegrity.Report? = null,
        /** r318: a single line for a payload with no block taxonomy, used instead of [integrity]. */
        integrityNote: String? = null,
        /**
         * r389b: a note that is evidence the capture reached the conversation's own beginning.
         *
         * Deliberately not [historyBoundaryNote]: that one says the capture stopped early and is written only when
         * the read could not reach the start. This one says the opposite, in the same place above the metadata
         * fields, so a reader - and [com.multiai.browser.data.export.BulkExport.assess] - can tell a file that
         * states it is whole from a file that says nothing at all.
         */
        endNote: String? = null,
        /**
         * r390: the sentence that says how many turns were left out because their role could not be established
         * from the provider's own selectors.
         *
         * It is its own note rather than a boundary note because it is a different fact: the capture can have
         * reached the conversation's beginning and still not hold every turn, and a file that said "the oldest
         * turns may be omitted" would be naming the wrong cause.
         */
        roleDropNote: String? = null,
        /**
         * r390: what kinds of part the capture holds, e.g. `text 40, reasoning 3, code 1`.
         *
         * The file is the thing a person keeps, so the file says what is in it. Null on a capture that has no
         * segments to count.
         */
        partsNote: String? = null,
        /**
         * r321: the hydration report for a DOM read, ported from ophel's per-turn checks. Null on every
         * capture that did not read the DOM, so a data-layer file says nothing about hydration.
         */
        hydration: HydrationCheck.Report? = null,
        /**
         * r323: when that report was taken. The programmatic read measures the page it just extracted; the
         * manual capture measures once, when the capture ends. The file says which, because the two are
         * different claims about the same numbers.
         */
        hydrationMoment: String = "when this page was read"
    ): String {
        val formattedTime = DateTimeFormatter.ISO_OFFSET_DATE_TIME
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(timestampMs))

        return buildString {
            appendLine("# $pageTitle")
            appendLine()
            if (!reachedHistoryBoundary) {
                val note = historyBoundaryNote
                    ?: (HISTORY_BOUNDARY_WARNING + "; oldest turns may be omitted from this export.")
                appendLine("> **Note:** " + note)
                appendLine()
            }
            if (endNote != null) {
                appendLine("> **Note:** " + endNote)
                appendLine()
            }
            if (roleDropNote != null) {
                appendLine("> **Note:** " + roleDropNote)
                appendLine()
            }
            appendLine("- **Provider**: $providerLabel")
            appendLine("- **Source URL**: $sourceUrl")
            appendLine("- **Extracted**: $formattedTime")
            appendLine(
                if (duplicateMessageCount > 0) {
                    "- **Messages**: $messageCount ($duplicateMessageCount duplicate captures dropped)"
                } else {
                    "- **Messages**: $messageCount"
                }
            )
            if (partsNote != null) {
                appendLine("- **Parts**: $partsNote")
            }
            if (extractionTier.isNotBlank()) {
                appendLine(
                    "- **Extraction**: $extractionTier (heuristic fallback: " +
                        (if (usedHeuristicFallback) "yes" else "no") + ")"
                )
            }
            if (!selectorVersion.isNullOrBlank()) {
                appendLine("- **Selectors**: $selectorVersion")
            }
            if (!dataLayerSource.isNullOrBlank()) {
                appendLine("- **Read from**: $dataLayerSource")
            }
            if (!captureMode.isNullOrBlank()) {
                appendLine("- **Capture mode**: $captureMode")
            }
            if (integrity != null) {
                appendLine(TranscriptIntegrity.summaryLine(integrity))
                val warnings = TranscriptIntegrity.warningLines(integrity)
                if (warnings.isNotEmpty()) {
                    appendLine()
                    warnings.forEach { appendLine(it) }
                }
            } else if (!integrityNote.isNullOrBlank()) {
                appendLine(integrityNote)
            }
            // r321: the companion line. A DOM read can name both what it could not classify (nothing, for
            // now - the DOM path has no block taxonomy) and what may not have loaded, in the same header.
            if (hydration != null) {
                appendLine(HydrationCheck.summaryLine(hydration))
                val hydrationWarnings = HydrationCheck.warningLines(hydration, hydrationMoment)
                if (hydrationWarnings.isNotEmpty()) {
                    appendLine()
                    hydrationWarnings.forEach { appendLine(it) }
                }
            }
            appendLine()
            appendLine("> **Note:** Messages are listed in chronological order starting with the user's opening prompt (Turn 1 = User, Turn 2 = AI, etc., unless consecutive messages were sent).")
            appendLine()
            appendLine("---")
            appendLine()
        }.toString()
    }

    /**
     * One turn's body: the role line and the segments, without the `### Turn N` heading and
     * without the separator. Shared by the whole-file formatter and the streaming writer so the
     * two cannot drift apart.
     */
    fun formatTurnBody(message: ExtractedMessage): String = buildString {
        // The role has to be in the file: without it neither a reader nor the receiving
        // model can tell a user turn from an assistant turn.
        appendLine(if (message.role.equals("user", ignoreCase = true)) "**User**" else "**Assistant**")
        appendLine()
        message.segments.forEach { segment ->
            // r390: the model's reasoning, when the page exposes it, is kept and marked as its own part. Quoted so
            // it reads as an aside rather than as the answer, and so the PDF and the image show it as prose.
            if (segment.type == "reasoning") {
                appendLine("**Reasoning**")
                appendLine()
                segment.content.trim().lines().forEach { line ->
                    appendLine(if (line.isBlank()) ">" else "> " + line)
                }
                appendLine()
            } else if (segment.type == "code") {
                val fenceLang = segment.language.trim()
                val trimmedCode = segment.content.trimEnd()
                val maxRun = BACKTICK_RUN_REGEX.findAll(trimmedCode).maxOfOrNull { it.value.length } ?: 0
                val fence = "`".repeat(maxOf(3, maxRun + 1))
                appendLine("$fence$fenceLang")
                appendLine(trimmedCode)
                appendLine(fence)
                appendLine()
            } else {
                appendLine(segment.content.trim())
                appendLine()
            }
        }
    }.toString()

    /**
     * r390: what kinds of part this capture holds, as the header line states it.
     *
     * It is an inventory, not a claim: it lists the segment types that are in the file and how many of each. A
     * capture with no reasoning says nothing about reasoning, because this app cannot tell "the page had none"
     * from "this profile did not look for it" - and inventing the second would be the silence it is replacing.
     */
    fun partsNoteFor(messages: List<ExtractedMessage>): String? =
        partsNoteForCounts(messages.flatMap { it.segments }.groupingBy { it.type }.eachCount())

    /**
     * r390: the same line from counts instead of a list.
     *
     * The streamed Gemini capture and the manual scroll spool both let the turns leave memory as they arrive, so
     * neither holds a list to count at the end. They count segment types on the way past - a map of a few small
     * ints, which is not the memory promise those routes exist to keep - and ask for the line here, so the two
     * routes and the whole-file formatter cannot drift into saying it differently.
     */
    fun partsNoteForCounts(counts: Map<String, Int>): String? {
        if (counts.isEmpty()) return null
        val order = listOf("text", "reasoning", "code", "math", "quote", "table", "list")
        val known = order.filter { counts.containsKey(it) }.map { it + " " + counts.getValue(it) }
        val rest = counts.keys.filter { it !in order }.sorted().map { it + " " + counts.getValue(it) }
        return (known + rest).joinToString(", ")
    }

    /** One numbered turn block, heading included. */
    fun formatTurnBlock(index: Int, message: ExtractedMessage): String = buildString {
        appendLine("### Turn ${index + 1}")
        appendLine()
        append(formatTurnBody(message))
    }.toString()

    fun formatTranscriptMarkdown(
        providerLabel: String,
        sourceUrl: String,
        pageTitle: String,
        messages: List<ExtractedMessage>,
        timestampMs: Long = System.currentTimeMillis(),
        reachedHistoryBoundary: Boolean = true,
        /** r361: the caller's own reason for a partial capture, carried into the header note. */
        historyBoundaryNote: String? = null,
        duplicateMessageCount: Int = 0,
        extractionTier: String = "",
        usedHeuristicFallback: Boolean = false,
        selectorVersion: String? = null,
        dataLayerSource: String? = null,
        captureMode: String? = null,
        integrity: TranscriptIntegrity.Report? = null,
        integrityNote: String? = null,
        /** r389b: evidence that the capture reached the conversation's own beginning, when it did. */
        endNote: String? = null,
        /** r390: how many turns were dropped for want of a role, and why, when any were. */
        roleDropNote: String? = null,
        /** r390: the kinds of part the capture holds, from [partsNoteFor]. */
        partsNote: String? = null,
        /** r321: the hydration report for a DOM read; null for every other route. */
        hydration: HydrationCheck.Report? = null,
        /** r323: when that report was taken, carried into the header sentence. */
        hydrationMoment: String = "when this page was read"
    ): String {
        val header = formatTranscriptHeader(
            providerLabel = providerLabel,
            sourceUrl = sourceUrl,
            pageTitle = pageTitle,
            messageCount = messages.size,
            timestampMs = timestampMs,
            reachedHistoryBoundary = reachedHistoryBoundary,
            historyBoundaryNote = historyBoundaryNote,
            duplicateMessageCount = duplicateMessageCount,
            extractionTier = extractionTier,
            usedHeuristicFallback = usedHeuristicFallback,
            selectorVersion = selectorVersion,
            dataLayerSource = dataLayerSource,
            captureMode = captureMode,
            integrity = integrity,
            integrityNote = integrityNote,
            endNote = endNote,
            roleDropNote = roleDropNote,
            // r390: the note is the caller's when it has one, and computed from the list otherwise - the stream
            // route keeps no list and passes the note it accumulated as the turns went by.
            partsNote = partsNote ?: partsNoteFor(messages),
            hydration = hydration,
            hydrationMoment = hydrationMoment
        )
        if (messages.isEmpty()) {
            return (header + "_No chat messages matched the configured CSS selectors on this page._")
                .trimEnd() + "\n"
        }
        val body = messages.mapIndexed { index, message -> formatTurnBlock(index, message) }
            .joinToString("---\n\n")
        return (header + body).trimEnd() + "\n"
    }

    /** Parses one streamed turn from the manual-capture bridge. */
    fun parseStreamedTurn(turnJson: String): ExtractedMessage? {
        val obj = runCatching { JSONObject(turnJson) }.getOrNull() ?: return null
        val role = if (obj.optString("role") == "user") "user" else "assistant"
        val segsArray = obj.optJSONArray("segments") ?: return null
        val segments: List<TranscriptSegment> = buildList<TranscriptSegment> {
            for (j in 0 until segsArray.length()) {
                val segObj = segsArray.optJSONObject(j) ?: continue
                val type = segObj.optString("type", "text")
                val language = segObj.optString("language", "")
                val rawContent = segObj.optString("content", "")
                val content = if (type == "code") rawContent else stripSpeakerLabels(rawContent)
                if (content.isNotBlank()) {
                    add(TranscriptSegment(type = type, language = language, content = content))
                }
            }
        }
        if (segments.isEmpty()) return null
        return ExtractedMessage(role = role, segments = segments)
    }

    private fun unwrapJsString(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        val trimmed = raw.trim()
        return if (trimmed.startsWith("\"")) {
            (JSONTokener(trimmed).nextValue() as? String).orEmpty()
        } else {
            trimmed
        }
    }

    /**
     * Returns a lightweight JS script that reads window.__multiAiLastExtractedMarkdown
     * (populated by buildExtractionStoreScript) and returns a compact JSON object
     * containing only page metadata — no messages array, no markdown content.
     * Safe to return over evaluateJavascript for any conversation size.
     */
    /**
     * r321: measures every assistant turn the way ophel decides whether it is still a skeleton.
     *
     * The judgement is not made here. This script only reports what the page shows - the body's height, its
     * text length, the tallest rich-content node with a non-zero width, whether a loading indicator is
     * visible inside it, and whether a rendered block is present - and [HydrationCheck.judge] applies the
     * thresholds, in Kotlin, where a JVM test can pin each one. A threshold written inside injected JavaScript
     * could not be tested at all, which is how the two selector copies in r320 drifted unnoticed.
     *
     * Only turns where the profile's assistant selector matched are measured, so the report counts assistant
     * turns rather than every turn. A profile whose assistant selector matches nothing on the page falls back
     * to measuring every turn, and the report then says how many it looked at rather than claiming a clean
     * read: a page that rendered nothing must not look like a page with nothing wrong.
     */
    fun buildHydrationQualityScript(profile: ScraperProfile, healedSelector: String? = null): String {
        val turnSelector = jsSingleQuoted(healedSelector?.takeIf { it.isNotBlank() } ?: profile.messageTurnSelector)
        val assistantSelector = jsSingleQuoted(profile.assistantMessageSelector)
        // r324: what counts as a rendered block is the provider's, not ChatGPT's. The table and its citations
        // live in ProviderRenderSets, so the script carries no selector of its own.
        val richSelector = jsSingleQuoted(ProviderRenderSets.forProvider(profile.providerId).selector)
        return """
            (function() {
              try {
                var TURN_SELECTOR = '$turnSelector';
                var ASSISTANT_SELECTOR = '$assistantSelector';
                var RICH_SELECTOR = '$richSelector';
                var BLOCK_SELECTOR = 'p, ul, ol, blockquote, h1, h2, h3, pre, table, img, canvas, .cm-editor, .katex';
                var LOADING_SELECTOR = '[data-loading-indicator]';
                var turns = [];
                try { turns = Array.prototype.slice.call(document.querySelectorAll(TURN_SELECTOR)); } catch (_) { turns = []; }
                var bodies = [];
                for (var i = 0; i < turns.length; i++) {
                  var body = null;
                  try { body = turns[i].querySelector(ASSISTANT_SELECTOR); } catch (_) { body = null; }
                  if (body) bodies.push(body);
                }
                if (bodies.length === 0) bodies = turns;
                var out = [];
                for (var b = 0; b < bodies.length; b++) {
                  var node = bodies[b];
                  var rect = node.getBoundingClientRect ? node.getBoundingClientRect() : { width: 0, height: 0 };
                  var richHeight = 0;
                  var richNodes = [];
                  try { richNodes = Array.prototype.slice.call(node.querySelectorAll(RICH_SELECTOR)); } catch (_) { richNodes = []; }
                  for (var r = 0; r < richNodes.length; r++) {
                    var richRect = richNodes[r].getBoundingClientRect ? richNodes[r].getBoundingClientRect() : { width: 0, height: 0 };
                    if (richRect.width > 0 && richRect.height > richHeight) richHeight = Math.round(richRect.height);
                  }
                  var busy = false;
                  var indicators = [];
                  try { indicators = Array.prototype.slice.call(node.querySelectorAll(LOADING_SELECTOR)); } catch (_) { indicators = []; }
                  for (var k = 0; k < indicators.length; k++) {
                    var indicator = indicators[k];
                    if (indicator.closest && indicator.closest('button, header, form')) continue;
                    var style = window.getComputedStyle ? window.getComputedStyle(indicator) : null;
                    if (style && (style.display === 'none' || style.visibility === 'hidden')) continue;
                    var indRect = indicator.getBoundingClientRect ? indicator.getBoundingClientRect() : { width: 0, height: 0 };
                    if (indRect.width > 0 || indRect.height > 0) { busy = true; break; }
                  }
                  var block = false;
                  var blocks = [];
                  try { blocks = Array.prototype.slice.call(node.querySelectorAll(BLOCK_SELECTOR)); } catch (_) { blocks = []; }
                  for (var c = 0; c < blocks.length; c++) {
                    if (blocks[c].closest && blocks[c].closest('button')) continue;
                    block = true;
                    break;
                  }
                  out.push({
                    h: Math.round(rect.height),
                    t: (node.textContent || '').trim().length,
                    rich: richHeight,
                    busy: busy,
                    block: block
                  });
                }
                // r323: the page the numbers describe. A measurement of another page must not be written
                // into a file about this one, so the caller compares this with the URL it captured.
                var pageUrl = (window.location && window.location.href) ? window.location.href : '';
                return JSON.stringify({ url: pageUrl, turns: out });
              } catch (e) {
                return JSON.stringify({ turns: [], error: String(e) });
              }
            })();
        """.trimIndent()
    }

    /** r321: a selector inside a single-quoted JavaScript string, escaped so a quote in a selector is safe. */
    private fun jsSingleQuoted(raw: String): String =
        raw.replace("\\", "\\\\").replace("'", "\\'")

    fun buildMetadataScript(): String = """
(function() {
  try {
    var md = window.__multiAiLastExtractedMarkdown || '';
    var meta = window.__multiAiLastExtractedMeta || {};
    return JSON.stringify({
      title: meta.title || document.title || '',
      url: window.location.href || '',
      messageCount: meta.messageCount || 0,
      codeBlockCount: meta.codeBlockCount || 0,
      usedHeuristicFallback: meta.usedHeuristicFallback || false,
      extractionTier: meta.extractionTier || 'dom_hydrated',
      markdownByteLength: (new TextEncoder().encode(md)).length
    });
  } catch(e) {
    return JSON.stringify({ title: document.title || '', url: window.location.href || '', messageCount: 0, codeBlockCount: 0 });
  }
})();
    """.trimIndent()

    /**
     * Returns a JS script that reads the already-extracted markdown from
     * window.__multiAiLastExtractedMarkdown (set by buildExtractionScript) and
     * sends it in CHUNK_SIZE byte chunks to the Android bridge via
     * ChunkedTranscriptBridge.onChunk(sessionId, index, total, chunk).
     * The bridge is registered as "ChunkedTranscriptBridge" on the WebView.
     *
     * Call this after a successful buildExtractionScript run, with the same sessionId
     * that was passed to ChunkedTranscriptBridge.startSession().
     */
    fun buildChunkedDeliveryScript(sessionId: String, chunkSize: Int = 49_152): String {
        // 49 152 bytes ≈ 48 KB — well under the 1 MB Binder limit per call
        val escapedSession = sessionId.replace("\\", "\\\\").replace("\"", "\\\"")
        return """
(function() {
  try {
    var md = window.__multiAiLastExtractedMarkdown;
    if (!md || typeof md !== 'string') {
      ChunkedTranscriptBridge.onError("${escapedSession}", "no_markdown");
      return;
    }
    var encoder = new TextEncoder();
    var bytes = encoder.encode(md);
    var total = Math.ceil(bytes.length / $chunkSize) || 1;
    for (var i = 0; i < total; i++) {
      var slice = bytes.slice(i * $chunkSize, (i + 1) * $chunkSize);
      var chunk = new TextDecoder('utf-8').decode(slice);
      ChunkedTranscriptBridge.onChunk("${escapedSession}", i, total, chunk);
    }
    ChunkedTranscriptBridge.onComplete("${escapedSession}", total);
  } catch(e) {
    ChunkedTranscriptBridge.onError("${escapedSession}", e.message || "unknown");
  }
})();
        """.trimIndent()
    }

    /**
     * Returns a JS snippet that stores the markdown string produced by
     * buildExtractionScript into window.__multiAiLastExtractedMarkdown so that
     * buildChunkedDeliveryScript can read it without returning it over the
     * evaluateJavascript Binder bridge.  Also stores compact metadata in
     * window.__multiAiLastExtractedMeta for buildMetadataScript().
     *
     * Inject this INSTEAD of collecting the return value of buildExtractionScript
     * when dealing with conversations that may exceed ~500 KB.
     */
    fun buildExtractionStoreScript(profile: ScraperProfile): String {
        val inner = buildExtractionScript(profile)
        return """
(function() {
  var resultJson = (function() { $inner })();
  try {
    var parsed = (typeof resultJson === 'string') ? JSON.parse(resultJson) : resultJson;
    if (parsed) {
      var msgCount = (parsed.messages || []).length;
      var markdown = parsed.markdownContent || '';
      // Fail early when extraction returns 0 turns instead of storing empty markdown
      if (msgCount === 0 || markdown.trim().length === 0) {
        return JSON.stringify({ 
          stored: false, 
          error: 'extraction_returned_zero_messages',
          messageCount: msgCount
        });
      }
      window.__multiAiLastExtractedMarkdown = markdown;
      window.__multiAiLastExtractedMeta = {
        title: parsed.title || document.title || '',
        url: parsed.url || window.location.href || '',
        messageCount: msgCount,
        codeBlockCount: parsed.codeBlockCount || 0,
        usedHeuristicFallback: parsed.usedHeuristicFallback || false,
        extractionTier: parsed.extractionTier || 'dom_hydrated'
      };
      delete parsed.markdownContent;
      delete parsed.messages;
    }
  } catch(e) {
    return JSON.stringify({ stored: false, error: e.message || 'unknown' });
  }
  return JSON.stringify({ stored: true });
})();
        """.trimIndent()
    }
}

/**
 * @JavascriptInterface bridge that receives large transcript content in small
 * chunks directly from the page, writing each chunk immediately to a disk file.
 * This avoids the Android Binder 1 MB IPC limit and the SQLite 2 MB CursorWindow
 * limit that crash on 1M+ word conversations.
 *
 * Usage:
 *   1. Call startSession(sessionId, destPath) on the main thread before injection.
 *   2. Register this instance on the WebView as "ChunkedTranscriptBridge".
 *   3. Inject buildChunkedDeliveryScript(sessionId) after extraction completes.
 *   4. Await the result via awaitCompletion(sessionId).
 */
class ChunkedTranscriptBridge {

    private data class SessionState(
        val destFile: java.io.File,
        val writer: java.io.BufferedWriter,
        val completion: kotlinx.coroutines.CompletableDeferred<Unit> = kotlinx.coroutines.CompletableDeferred(),
        @Volatile var totalChunks: Int = -1,
        @Volatile var receivedChunks: Int = 0,
        @Volatile var error: String? = null,
        @Volatile var previewText: String = "",
        @Volatile var bytesWritten: Long = 0
    )

    private val sessions = java.util.concurrent.ConcurrentHashMap<String, SessionState>()

    /**
     * Prepare a session before the JS bridge calls arrive.
     * [destPath] must be an absolute path inside filesDir/transcripts/.
     */
    fun startSession(sessionId: String, destPath: String) {
        val file = java.io.File(destPath).also { it.parentFile?.mkdirs() }
        val writer = java.io.BufferedWriter(
            java.io.OutputStreamWriter(java.io.FileOutputStream(file, false), Charsets.UTF_8),
            65_536
        )
        sessions[sessionId] = SessionState(destFile = file, writer = writer)
    }

    @android.webkit.JavascriptInterface
    fun onChunk(sessionId: String, index: Int, total: Int, chunk: String) {
        val state = sessions[sessionId] ?: return
        synchronized(state.writer) {
            state.writer.write(chunk)
            state.bytesWritten += chunk.toByteArray(Charsets.UTF_8).size
            if (state.previewText.length < 500) {
                val needed = 500 - state.previewText.length
                state.previewText += chunk.take(needed)
            }
        }
        state.totalChunks = total
        state.receivedChunks++
    }

    @android.webkit.JavascriptInterface
    fun onComplete(sessionId: String, total: Int) {
        val state = sessions[sessionId] ?: return
        synchronized(state.writer) {
            state.writer.flush()
            state.writer.close()
        }
        state.totalChunks = total
        state.completion.complete(Unit)
    }

    @android.webkit.JavascriptInterface
    fun onError(sessionId: String, message: String) {
        val state = sessions[sessionId] ?: return
        state.error = message
        runCatching {
            synchronized(state.writer) { state.writer.close() }
        }
        state.completion.complete(Unit)
    }

    /**
     * Suspend until the session completes or errors, bounded by [timeoutMs].
     * Returns the absolute file path and preview text, or throws on error or timeout.
     * Massive conversations (1M+ words) may take minutes to scroll, hydrate and stream, so the
     * ceiling is generous, but it exists: a page that never calls back must not pin the caller
     * forever. If interrupted after writing at least 1 chunk, saves a partial transcript with a
     * warning header.
     */
    @Throws(Exception::class)
    suspend fun awaitCompletion(
        sessionId: String,
        timeoutMs: Long = 240_000L
    ): Pair<String, String> {
        val state = sessions[sessionId]
            ?: throw IllegalStateException("No session for id=$sessionId")
        val completed = kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
            state.completion.await()
            true
        } ?: false
        sessions.remove(sessionId)

        if (!completed) {
            // Nothing arrived in time: release the file handle and report a real failure
            // instead of leaving a thread blocked on a latch that will never count down.
            state.error = "timeout"
            runCatching {
                synchronized(state.writer) {
                    state.writer.flush()
                    state.writer.close()
                }
            }
            if (state.bytesWritten > 0) {
                runCatching { prependPartialWarning(state.destFile) }
                return state.destFile.absolutePath to state.previewText.take(500)
            }
            runCatching { state.destFile.delete() }
            throw java.io.IOException(
                "Chunked transfer timed out after ${timeoutMs}ms with no data from the page."
            )
        }
        
        // Handle partial save when interrupted after writing at least 1 chunk
        val err = state.error
        if (err != null) {
            if (state.bytesWritten > 0) {
                runCatching {
                    synchronized(state.writer) {
                        state.writer.flush()
                        state.writer.close()
                    }
                }
                // Prepend warning header to the partial file
                prependPartialWarning(state.destFile)
                val partialPreview = state.previewText.take(500)
                return state.destFile.absolutePath to partialPreview
            } else {
                runCatching { 
                    synchronized(state.writer) { state.writer.close() }
                }
                runCatching { state.destFile.delete() }
                throw RuntimeException("Chunked transfer failed: $err")
            }
        }
        
        return state.destFile.absolutePath to state.previewText.take(500)
    }
    
    private fun prependPartialWarning(file: java.io.File) {
        if (!file.exists() || file.length() == 0L) return
        val tempFile = java.io.File(file.parentFile, "${file.name}.tmp")
        try {
            java.io.BufferedWriter(
                java.io.OutputStreamWriter(java.io.FileOutputStream(tempFile, false), Charsets.UTF_8),
                65_536
            ).use { writer ->
                writer.write("> **Warning:** Extraction was interrupted before completion; this file contains the partial transcript captured so far.\n\n")
                java.io.BufferedReader(
                    java.io.InputStreamReader(java.io.FileInputStream(file), Charsets.UTF_8),
                    65_536
                ).use { reader ->
                    reader.copyTo(writer)
                }
            }
            if (!file.delete() || !tempFile.renameTo(file)) {
                tempFile.delete()
            }
        } catch (e: Exception) {
            tempFile.delete()
            throw e
        }
    }

    /** Cancel an in-progress session. If at least 1 chunk was written, saves partial transcript with warning. */
    fun cancelSession(sessionId: String) {
        val state = sessions.remove(sessionId) ?: return
        state.error = "cancelled"
        
        if (state.bytesWritten > 0) {
            runCatching {
                synchronized(state.writer) {
                    state.writer.flush()
                    state.writer.close()
                }
            }
            runCatching { prependPartialWarning(state.destFile) }
        } else {
            runCatching { synchronized(state.writer) { state.writer.close() } }
            runCatching { state.destFile.delete() }
        }
        state.completion.complete(Unit)
    }
}