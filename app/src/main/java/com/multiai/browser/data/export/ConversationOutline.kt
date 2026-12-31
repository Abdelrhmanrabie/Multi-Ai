package com.multiai.browser.data.export

import com.multiai.browser.scraper.ExtractedMessage

/**
 * r282: one line of a conversation's shape.
 *
 * Every entry comes from something that is actually in the transcript: a question the user asked, a
 * heading an answer used, a code block, a table, a list, a quote, a math block. Nothing is inferred from
 * the page title or from a model's opinion, and nothing is invented for a turn that has none of these.
 */
data class OutlineEntry(
    val turn: Int,
    val kind: Kind,
    val label: String
) {
    enum class Kind { QUESTION, HEADING, CODE, TABLE, LIST, QUOTE, MATH }

    /** The word a reader sees, e.g. "code (kotlin)". */
    val kindLabel: String get() = kind.name.lowercase()

    /**
     * r297: the entries a person navigates by. A question and a heading are where a reader jumps to; a
     * code block, a table, a list, a quote and a math block are what they find once they are there. When the
     * outline has to be cut, the first kind is kept before the second.
     */
    val isNavigating: Boolean
        get() = kind == Kind.QUESTION || kind == Kind.HEADING
}

/**
 * r282: the conversation at a glance, and honest about how much of it the outline covers.
 *
 * The shape of this — the user's questions in order, each answer's headings and blocks under it, and the
 * active branch only — is taken as an approach from `ophel@cc7decd3ace1425a832acfb3076bd090e87a8912
 * src/adapters/deepseek-history-outline.ts` (GPL-3.0). No code is copied from it; the implementation
 * below is written against this app's own segments, and it is fed by [ConversationDocument]'s facts
 * rather than by any provider payload.
 *
 * A partial transcript does not get a partial outline presented as whole: [coverage] says which turns
 * the outline covers, in the same words the document's completeness verdict uses.
 */
data class ConversationOutline(
    val entries: List<OutlineEntry>,
    val turnCount: Int,
    val coverage: String,
    /** r297: how many entries the transcript produced, before the cap. Equal to [entries] size when nothing was cut. */
    val totalEntries: Int = entries.size,
    val capMode: CapMode = CapMode.NONE
) {
    /** r297: which rule decided what survived the cap, or [CapMode.NONE] when nothing was cut. */
    enum class CapMode {
        NONE,

        /** Every question and heading was kept, then as many blocks as the cap allowed. */
        NAVIGATING_FIRST,

        /** The questions and headings alone were over the cap, so the first of them were kept. */
        NAVIGATING_ONLY
    }

    val isEmpty: Boolean get() = entries.isEmpty()

    val isCapped: Boolean get() = capMode != CapMode.NONE

    /**
     * r297: the line that keeps a capped outline from reading as a complete one. It states both numbers and
     * the rule, because "first 40" alone would be wrong when the kept entries were chosen by kind.
     */
    val capLine: String?
        get() = when (capMode) {
            CapMode.NONE -> null
            CapMode.NAVIGATING_FIRST ->
                "this outline shows ${entries.size} of $totalEntries entries: every question and heading " +
                    "first, then the blocks that fit, all in the order they appear"
            CapMode.NAVIGATING_ONLY ->
                "this outline shows the first ${entries.size} of $totalEntries entries: the questions and " +
                    "headings alone are more than the cap, so these are the first of them"
        }

    /** "12 turns, 4 questions, 2 tables, 1 code block" - counts of what is there, nothing else. */
    fun summaryLine(): String {
        if (turnCount == 0) return "no turns"
        val parts = mutableListOf("$turnCount turns")
        val questions = entries.count { it.kind == OutlineEntry.Kind.QUESTION }
        if (questions > 0) parts.add(plural(questions, "question"))
        for (kind in listOf(
            OutlineEntry.Kind.TABLE,
            OutlineEntry.Kind.CODE,
            OutlineEntry.Kind.LIST,
            OutlineEntry.Kind.QUOTE,
            OutlineEntry.Kind.MATH,
            OutlineEntry.Kind.HEADING
        )) {
            val count = entries.count { it.kind == kind }
            if (count > 0) parts.add(plural(count, kind.name.lowercase()))
        }
        return parts.joinToString(", ")
    }

    private fun plural(count: Int, word: String): String =
        if (count == 1) "1 $word" else "$count ${word}s"
}

object ConversationOutlineBuilder {

    private const val LABEL_LIMIT = 90

    /**
     * r297: how many entries an outline may carry. **A judgement call, not a measurement.**
     *
     * Forty: an entry is one line of roughly 40-90 characters, so forty is about two screens of a phone
     * list - long enough to hold a real answer's skeleton (a dozen questions, a dozen headings, the
     * handful of blocks between them) and short enough that a reader still scans it instead of reading it.
     * It is also the point where the outline stops being a navigation aid and starts being a second copy
     * of the transcript: a 40-section answer produces more entries than there are things a person would
     * jump to. The cap is on entries, not characters, because an entry is what a reader jumps to.
     */
    const val ENTRY_LIMIT = 40

    /**
     * Builds the outline from the turns that are in the transcript, and from nothing else.
     *
     * @param messages the transcript's turns, in order.
     * @param completeness the same verdict the document carries, so the coverage sentence cannot
     *   contradict the completeness field above it.
     */
    fun build(messages: List<ExtractedMessage>, completeness: Completeness): ConversationOutline {
        val entries = mutableListOf<OutlineEntry>()
        messages.forEachIndexed { index, message ->
            val turn = index + 1
            if (message.role.equals("user", ignoreCase = true)) {
                val question = firstLine(message)
                if (question.isNotBlank()) {
                    entries.add(OutlineEntry(turn, OutlineEntry.Kind.QUESTION, truncate(question)))
                }
                return@forEachIndexed
            }
            for (segment in message.segments) {
                when (segment.type) {
                    "code" -> entries.add(
                        OutlineEntry(turn, OutlineEntry.Kind.CODE, codeLabel(segment.language, segment.content))
                    )
                    "table" -> entries.add(
                        OutlineEntry(turn, OutlineEntry.Kind.TABLE, tableLabel(segment.content))
                    )
                    "list" -> entries.add(
                        OutlineEntry(turn, OutlineEntry.Kind.LIST, listLabel(segment.content))
                    )
                    "quote" -> entries.add(
                        OutlineEntry(turn, OutlineEntry.Kind.QUOTE, quoteLabel(segment.content))
                    )
                    "math" -> entries.add(
                        OutlineEntry(turn, OutlineEntry.Kind.MATH, truncate(firstNonBlank(segment.content)))
                    )
                    else -> segment.content.lines().forEach { line ->
                        headingOf(line)?.let { heading ->
                            entries.add(OutlineEntry(turn, OutlineEntry.Kind.HEADING, truncate(heading)))
                        }
                    }
                }
            }
        }
        val kept = select(entries, ENTRY_LIMIT)
        val capMode = when {
            kept.size >= entries.size -> ConversationOutline.CapMode.NONE
            kept.size < entries.size && kept.all { it.isNavigating } -> ConversationOutline.CapMode.NAVIGATING_ONLY
            else -> ConversationOutline.CapMode.NAVIGATING_FIRST
        }
        return ConversationOutline(
            entries = kept,
            turnCount = messages.size,
            coverage = coverageOf(
                messages.size,
                completeness,
                cappedAt = if (capMode == ConversationOutline.CapMode.NONE) null else ENTRY_LIMIT
            ),
            totalEntries = entries.size,
            capMode = capMode
        )
    }

    /**
     * r297: which entries survive the cap.
     *
     * Questions and headings first, in transcript order, then the blocks in transcript order, until the cap
     * is reached - and the kept set is returned in transcript order, because an outline out of order is not
     * an outline. When the questions and headings alone are over the cap, the first of them are kept, which
     * is the only cut that stays readable.
     *
     * Nothing is dropped silently: the caller records how many entries existed, and the outline states the
     * numbers and the rule it used.
     */
    fun select(entries: List<OutlineEntry>, limit: Int = ENTRY_LIMIT): List<OutlineEntry> {
        if (limit <= 0) return emptyList()
        if (entries.size <= limit) return entries
        val keep = BooleanArray(entries.size)
        var kept = 0
        for (index in entries.indices) {
            if (kept >= limit) break
            if (entries[index].isNavigating) {
                keep[index] = true
                kept++
            }
        }
        for (index in entries.indices) {
            if (kept >= limit) break
            if (!keep[index]) {
                keep[index] = true
                kept++
            }
        }
        return entries.filterIndexed { index, _ -> keep[index] }
    }

    /**
     * The sentence that keeps the outline honest when the transcript is not whole - and, since r297, when
     * the outline itself was cut. A capped outline that said only "covers all 12 turns" would be true about
     * the turns and misleading about the outline.
     */
    fun coverageOf(turnCount: Int, completeness: Completeness, cappedAt: Int? = null): String =
        coverageOfTurns(turnCount, completeness) +
            if (cappedAt != null) {
                " - the outline is capped at $cappedAt entries, so it lists the shape, not every block"
            } else {
                ""
            }

    private fun coverageOfTurns(turnCount: Int, completeness: Completeness): String = when {
        turnCount == 0 -> "this outline covers nothing: the transcript has no turns"
        completeness.state == Completeness.State.COMPLETE ->
            "this outline covers all $turnCount turns that were captured, and the transcript is complete"
        completeness.state == Completeness.State.PARTIAL ->
            "this outline covers the $turnCount turns that were captured; the transcript is partial " +
                "(${completeness.reason}), so the conversation's beginning is not in it"
        else ->
            "this outline covers the $turnCount turns that were captured; whether the transcript is " +
                "whole is unknown (${completeness.reason})"
    }

    private fun firstLine(message: ExtractedMessage): String =
        message.segments
            .flatMap { it.content.lines() }
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            .orEmpty()

    private fun firstNonBlank(text: String): String =
        text.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()

    /**
     * A Markdown heading, read without a regex: `#` to `######`, then a space. Anything else is prose, and
     * prose produces no heading entry - the outline does not guess a topic for a turn that has none.
     */
    private fun headingOf(line: String): String? {
        val trimmed = line.trimStart()
        if (!trimmed.startsWith("#")) return null
        var hashes = 0
        while (hashes < trimmed.length && trimmed[hashes] == '#') hashes++
        if (hashes > 6) return null
        val rest = trimmed.substring(hashes)
        if (!rest.startsWith(" ")) return null
        val text = rest.trim()
        return text.ifBlank { null }
    }

    private fun codeLabel(language: String, content: String): String {
        val lang = language.trim()
        val first = firstNonBlank(content)
        val body = if (first.length <= 60) first else first.take(57) + "..."
        return if (lang.isBlank()) body else "$lang: $body"
    }

    private fun tableLabel(content: String): String {
        val lines = content.lines().filter { it.trimStart().startsWith("|") }
        val header = lines.firstOrNull() ?: return "table"
        val cells = header.trim().trim('|').split("|")
            .map { it.trim() }
            .filter { it.isNotBlank() }
        val rows = (lines.size - 2).coerceAtLeast(0)
        val head = if (cells.isEmpty()) "table" else cells.joinToString(" | ")
        return truncate("$head ($rows ${if (rows == 1) "row" else "rows"})")
    }

    private fun listLabel(content: String): String {
        val items = content.lines().count { it.trimStart().let { line -> isItem(line) } }
        val first = content.lines().firstOrNull { it.trimStart().let { line -> isItem(line) } }
            ?.trimStart()
            ?.dropWhile { it == '-' || it == '*' || it == '+' || it.isDigit() || it == '.' || it == ')' }
            ?.trim()
            .orEmpty()
        val count = if (items == 1) "1 item" else "$items items"
        return if (first.isBlank()) count else truncate("$count: $first")
    }

    private fun isItem(line: String): Boolean {
        if (line.length < 2) return false
        val marker = line[0]
        if (marker == '-' || marker == '*' || marker == '+') {
            return line.length > 1 && line[1] == ' '
        }
        var digits = 0
        while (digits < line.length && line[digits].isDigit()) digits++
        if (digits == 0 || digits > 3 || digits >= line.length) return false
        val after = line[digits]
        return (after == '.' || after == ')') && line.length > digits + 1 && line[digits + 1] == ' '
    }

    private fun quoteLabel(content: String): String {
        val first = content.lines().firstOrNull { it.isNotBlank() }?.trimStart().orEmpty()
        return truncate(first.removePrefix(">").trim())
    }

    private fun truncate(text: String): String =
        if (text.length <= LABEL_LIMIT) text else text.take(LABEL_LIMIT - 3).trimEnd() + "..."
}
