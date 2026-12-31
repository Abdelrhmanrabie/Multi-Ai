package com.multiai.browser.data.export

/**
 * r303: the one-line preview a saved conversation shows in the app's own list.
 *
 * The row is a reading surface, so it shows the same reading the document does: the same
 * [MathRender] converter, the same subset, one implementation. What it does not do is rewrite the stored
 * `previewText` - the database keeps what the page said, and the conversion happens here, at the row, the
 * way r301 decided for the document.
 *
 * **The budget.** [LIMIT] characters, counted **after** rendering, so a converted expression cannot push
 * the row past its width. When the text does not fit, the cut lands on a word boundary and ends in `...`,
 * which is how the rest of the app says "there is more" - never a silent chop mid-symbol.
 *
 * **What stays TeX.** A construct outside [MathRender]'s subset keeps its TeX here, with no reason line: a
 * list row has no space for one, and the document is where the reason lives. That is the whole behaviour,
 * not a fallback.
 */
object PreviewLine {

    /** The row's budget, in characters, counted after rendering. */
    const val LIMIT = 140

    /** The marker the app already uses when it has to cut: see `ConversationOutlineBuilder.truncate`. */
    private const val ELLIPSIS = "..."

    /** What the row says when the stored preview holds a capture header and nothing after it. */
    const val HEADER_ONLY = "only the transcript header was stored for this preview"

    fun of(text: String, limit: Int = LIMIT): String {
        val stripped = stripCaptureHeader(text)
        // r304: an empty preview is an empty preview. HEADER_ONLY is only for a stored header with
        // nothing after it - a conversation that never stored anything is not "only the header".
        if (stripped != null && stripped.isBlank()) return HEADER_ONLY
        val body = stripped ?: text
        if (body.isBlank()) return ""
        val rendered = renderBlocks(renderInline(body))
        val flat = rendered.replace(Regex("\\s+"), " ").trim()
        if (flat.length <= limit) return flat
        if (limit <= ELLIPSIS.length) return ELLIPSIS.take(limit)
        val room = limit - ELLIPSIS.length
        val cut = flat.substring(0, room)
        val boundary = cut.lastIndexOf(' ')
        val kept = if (boundary > room / 2) cut.substring(0, boundary) else cut
        return kept.trimEnd() + ELLIPSIS
    }

    private fun renderInline(text: String): String = MathRender.renderInlineInText(text)

    /**
     * r304: drops a capture header from the preview, and only a capture header.
     *
     * The stored `previewText` is the first ~500 characters of the file, so for most conversations it opens
     * with the header `formatTranscriptHeader` wrote: `# title`, a note, the `- **Provider**:` lines, the
     * closing note, `---`. A row that opens that way tells a reader nothing about the conversation.
     *
     * **How it decides.** The text is a capture header only when its first line is a `# ` heading **and** the
     * next lines contain the header's own signature (`- **Provider**:` or the `> **Note:**` line). A
     * conversation that merely begins with a heading does not match, so an older row holding plain
     * conversation keeps every character (requirement 1).
     *
     * **How far it cuts.** Line by line, only while a line belongs to the header grammar - a heading, a
     * quote, a `- **...**` field, a blank, or the `---` separator. The first line that does not belong ends
     * the cut, which also handles a header truncated by the 500-character store: whatever is left after the
     * header is the conversation, partial line and all.
     *
     * Returns null when the text is not a capture header, so the caller uses it untouched.
     */
    private fun stripCaptureHeader(text: String): String? {
        val lines = text.split("\n")
        if (lines.isEmpty()) return null
        if (!lines[0].trimStart().startsWith("# ")) return null
        val signature = lines.take(20).drop(1).any { line ->
            line.trimStart().startsWith("- **Provider**:") || line.trimStart().startsWith("> **Note:**")
        }
        if (!signature) return null
        var index = 0
        while (index < lines.size) {
            val line = lines[index].trimStart()
            val isHeaderLine = line.isBlank() ||
                line.startsWith("# ") ||
                line.startsWith("> ") ||
                line.startsWith("- **") ||
                line.trim() == "---"
            if (!isHeaderLine) break
            index++
        }
        return lines.drop(index).joinToString("\n")
    }

    /**
     * Display math (`$$...$$`) is a block, and the stored preview is plain text, so it is converted here
     * with the same converter rather than being left to the reader. An unsupported block keeps its TeX.
     */
    private fun renderBlocks(text: String): String {
        if (!text.contains("$$")) return text
        val out = StringBuilder()
        var index = 0
        while (index < text.length) {
            val open = text.indexOf("$$", index)
            if (open < 0) {
                out.append(text.substring(index))
                break
            }
            val close = text.indexOf("$$", open + 2)
            if (close < 0) {
                out.append(text.substring(index))
                break
            }
            out.append(text, index, open)
            val inner = text.substring(open + 2, close)
            val rendered = MathRender.render(inner)
            out.append(if (rendered.supported) rendered.display else "$$$inner$$")
            index = close + 2
        }
        return out.toString()
    }
}
