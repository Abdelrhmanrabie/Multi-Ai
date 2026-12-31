package com.multiai.browser.data.export

/**
 * r284: the geometry of a conversation as an image, computed without a canvas.
 *
 * Rendering is the part that cannot be proved from a test here - there is no device, so no pixels. So the
 * pixels are the renderer's smallest possible job: this model decides every row's text, x, baseline and
 * size, every page's width and height, and where the page breaks fall. The renderer draws what it is told
 * and decides nothing. Everything below is arithmetic, and arithmetic is testable.
 *
 * Two honest rules hold throughout:
 *
 * 1. **Nothing is dropped silently.** A conversation that does not fit stops at a page limit and its last
 *    page says how many turns are in the image and how many the conversation has, and where the rest is.
 * 2. **The verdict is in the picture.** Every page repeats the completeness verdict and its reason, so an
 *    image sent to someone else cannot look whole when the capture was partial.
 *
 * The character budget is an estimate: [ChatImageStyle.glyphAdvancePx] is the average advance of the body
 * typeface at the body size, not a measured width of the specific string. That is a documented
 * approximation, not a claim: a line is wrapped to a character count derived from it, so a line of wide
 * glyphs can still run slightly past the content edge. The renderer can shrink a row that overflows; the
 * model will not pretend to measure text it has not measured.
 */
data class ChatImageStyle(
    val pageWidthPx: Int = 1080,
    val marginPx: Int = 56,
    val headerHeightPx: Int = 132,
    val footerHeightPx: Int = 88,
    val maxPageHeightPx: Int = 4200,
    val bodyLineHeightPx: Int = 40,
    val codeLineHeightPx: Int = 34,
    val titleSizePx: Int = 44,
    val metaSizePx: Int = 24,
    val verdictSizePx: Int = 26,
    val roleSizePx: Int = 30,
    val bodySizePx: Int = 28,
    val codeSizePx: Int = 24,
    val footerSizePx: Int = 22,
    /** Average advance of the body typeface at [bodySizePx]; see the class comment. */
    val glyphAdvancePx: Float = 15.6f,
    /** How many pages one image set may have before the rest of the conversation is left out. */
    val maxPages: Int = 10
) {
    val contentWidthPx: Int get() = pageWidthPx - marginPx * 2

    /** How many characters fit on one body line, at the estimated advance. */
    fun bodyCharsPerLine(): Int = maxOf(8, (contentWidthPx / glyphAdvancePx).toInt())

    /** Code is smaller, so it fits more characters on a line. */
    fun codeCharsPerLine(): Int =
        maxOf(8, (contentWidthPx / (glyphAdvancePx * codeSizePx / bodySizePx)).toInt())
}

enum class RowKind { TITLE, META, VERDICT, ROLE, TEXT, CODE, CONTINUED, TRUNCATED, FOOTER }

/**
 * One drawn line. [baselinePx] is where the text sits; [xPx] is the left edge. The renderer draws exactly
 * this and adds nothing.
 */
data class ImageRow(
    val kind: RowKind,
    val text: String,
    val xPx: Int,
    val baselinePx: Int,
    val sizePx: Int,
    val bold: Boolean = false
)

data class ChatImagePage(
    val index: Int,
    val pageCount: Int,
    val widthPx: Int,
    val heightPx: Int,
    val rows: List<ImageRow>
) {
    /** The verdict a reader sees on this page, or null when the page carries none. */
    fun verdictText(): String? = rows.firstOrNull { it.kind == RowKind.VERDICT }?.text

    fun footerText(): String? = rows.firstOrNull { it.kind == RowKind.FOOTER }?.text
}

data class ChatImage(
    val pages: List<ChatImagePage>,
    val truncated: Boolean,
    val turnsRendered: Int,
    val turnsTotal: Int
)

object ChatImageLayout {

    private const val CONTINUED_MARK = "(continued)"

    /**
     * Lays the conversation out. Deterministic: the same facts and style produce the same geometry, which
     * is what lets a test assert rows rather than pixels.
     */
    fun layout(facts: ConversationDocumentFacts, style: ChatImageStyle = ChatImageStyle()): ChatImage {
        val title = facts.title.trim().replace(Regex("\\s+"), " ").ifBlank { "Untitled conversation" }
        val verdictLine = "Completeness: ${facts.completeness.label} - ${facts.completeness.reason}"
        val pages = mutableListOf<MutablePage>()

        var page = newPage(style, title, verdictLine, facts)
        pages.add(page)

        var turnsRendered = 0
        var truncated = false
        var truncatedFrom = 0

        loop@ for ((index, message) in facts.messages.withIndex()) {
            val role = if (message.role.equals("user", ignoreCase = true)) "You" else "Assistant"
            val turnRows = mutableListOf<PendingRow>()
            turnRows.add(PendingRow(RowKind.ROLE, "Turn ${index + 1} - $role", style.roleSizePx, bold = true))
            // r305: the files this turn carried, drawn as their own lines. A file that did not land says so
            // here, in the same words the document uses - the image has no room for the reason line an
            // unsupported construct would need, but it does have room for the fact of the attachment.
            for (record in facts.attachments.forTurn(index + 1)) {
                wrap("Attachment: " + record.sentence, style.bodyCharsPerLine()).forEach { line ->
                    turnRows.add(PendingRow(RowKind.TEXT, line, style.bodySizePx))
                }
            }
            for (segment in message.segments) {
                when (segment.type) {
                    "code" -> wrap(segment.content, style.codeCharsPerLine()).forEach { line ->
                        turnRows.add(PendingRow(RowKind.CODE, line, style.codeSizePx))
                    }
                    // r301: math is drawn as text a person can read. An unsupported construct keeps its
                    // TeX - the image has no room for a reason line, so the document is where the reason
                    // lives, and this branch is the same "never round a failure up" rule.
                    "math" -> {
                        val rendered = MathRender.render(segment.content)
                        wrap(
                            if (rendered.supported) rendered.display else segment.content,
                            style.bodyCharsPerLine()
                        ).forEach { line ->
                            turnRows.add(PendingRow(RowKind.TEXT, line, style.bodySizePx))
                        }
                    }
                    else -> wrap(
                        MathRender.renderInlineInText(segment.content),
                        style.bodyCharsPerLine()
                    ).forEach { line ->
                        turnRows.add(PendingRow(RowKind.TEXT, line, style.bodySizePx))
                    }
                }
            }
            // A turn is not split across pages unless it is taller than a whole page: keeping a question
            // with its answer is what makes the image readable when it is forwarded.
            val fitsOnCurrent = page.remainingHeight(style) >= turnHeight(turnRows, style)
            val tallerThanPage = turnHeight(turnRows, style) > page.contentHeight(style)
            if (!fitsOnCurrent && !tallerThanPage) {
                page = newPage(style, title, verdictLine, facts, continued = true)
                pages.add(page)
                if (pages.size > style.maxPages) {
                    truncated = true
                    truncatedFrom = index
                    pages.removeAt(pages.size - 1)
                    page = pages.last()
                    break@loop
                }
            }
            for (row in turnRows) {
                if (page.remainingHeight(style) < lineHeight(row, style)) {
                    // Only a turn taller than a page reaches here: split it, and say so.
                    page = newPage(style, title, verdictLine, facts, continued = true)
                    pages.add(page)
                    if (pages.size > style.maxPages) {
                        truncated = true
                        truncatedFrom = index
                        pages.removeAt(pages.size - 1)
                        page = pages.last()
                        break@loop
                    }
                }
                page.add(row, style)
            }
            turnsRendered += 1
        }

        if (truncated) {
            val last = pages.last()
            val remaining = facts.messages.size - truncatedFrom
            val notice = mutableListOf(
                "This image shows $turnsRendered of ${facts.messages.size} turns.",
                "It stopped at the ${style.maxPages}-page limit; the other $remaining " +
                    "turn(s) are in the saved document and the transcript, not here.",
                "Nothing was dropped silently: this page is why the image ends."
            )
            notice.forEach { line ->
                wrap(line, style.bodyCharsPerLine()).forEach { wrapped ->
                    last.rows.add(
                        ImageRow(
                            RowKind.TRUNCATED,
                            wrapped,
                            style.marginPx,
                            0,
                            style.bodySizePx,
                            bold = true
                        )
                    )
                }
            }
        }

        val finalPages = finish(pages, style)
        return ChatImage(
            pages = finalPages,
            truncated = truncated,
            turnsRendered = turnsRendered,
            turnsTotal = facts.messages.size
        )
    }

    /** Wraps text to a character budget. Long words are broken rather than allowed to run past it. */
    fun wrap(text: String, budget: Int): List<String> {
        val width = maxOf(4, budget)
        if (text.isEmpty()) return listOf("")
        val out = mutableListOf<String>()
        for (paragraph in text.split("\n")) {
            if (paragraph.isEmpty()) {
                out.add("")
                continue
            }
            var line = StringBuilder()
            for (word in paragraph.split(" ")) {
                var remaining = word
                while (remaining.length > width) {
                    if (line.isNotEmpty()) {
                        out.add(line.toString())
                        line = StringBuilder()
                    }
                    out.add(remaining.take(width))
                    remaining = remaining.drop(width)
                }
                if (line.isEmpty()) {
                    line.append(remaining)
                } else if (line.length + 1 + remaining.length <= width) {
                    line.append(' ').append(remaining)
                } else {
                    out.add(line.toString())
                    line = StringBuilder(remaining)
                }
            }
            out.add(line.toString())
        }
        return out
    }

    private data class PendingRow(val kind: RowKind, val text: String, val sizePx: Int, val bold: Boolean = false)

    private fun lineHeight(row: PendingRow, style: ChatImageStyle): Int =
        if (row.kind == RowKind.CODE) style.codeLineHeightPx else style.bodyLineHeightPx

    private fun turnHeight(rows: List<PendingRow>, style: ChatImageStyle): Int =
        rows.sumOf { lineHeight(it, style) }

    private class MutablePage(
        val style: ChatImageStyle,
        val title: String,
        val verdictLine: String,
        val facts: ConversationDocumentFacts,
        val continued: Boolean
    ) {
        val rows = mutableListOf<ImageRow>()
        var cursorY = 0

        init {
            val titleLines = ChatImageLayout.wrap(title, style.bodyCharsPerLine())
            titleLines.forEach { line ->
                rows.add(ImageRow(RowKind.TITLE, line, style.marginPx, 0, style.titleSizePx, bold = true))
            }
            rows.add(ImageRow(RowKind.META, metaLine(facts), style.marginPx, 0, style.metaSizePx))
            ChatImageLayout.wrap(verdictLine, style.bodyCharsPerLine()).forEach { line ->
                rows.add(ImageRow(RowKind.VERDICT, line, style.marginPx, 0, style.verdictSizePx, bold = true))
            }
            if (continued) {
                rows.add(
                    ImageRow(RowKind.CONTINUED, CONTINUED_MARK, style.marginPx, 0, style.metaSizePx)
                )
            }
        }

        private fun metaLine(facts: ConversationDocumentFacts): String {
            val reader = facts.dataLayerSource?.takeIf { it.isNotBlank() }
                ?: facts.extractionTier.ifBlank { "unknown" }
            return "${facts.providerLabel.ifBlank { facts.providerId }} - saved - read by $reader"
        }

        fun contentHeight(style: ChatImageStyle): Int =
            style.maxPageHeightPx - style.headerHeightPx - style.footerHeightPx

        fun remainingHeight(style: ChatImageStyle): Int = contentHeight(style) - cursorY

        fun add(row: PendingRow, style: ChatImageStyle) {
            rows.add(ImageRow(row.kind, row.text, style.marginPx, 0, row.sizePx, row.bold))
            cursorY += ChatImageLayout.lineHeight(row, style)
        }
    }

    private fun newPage(
        style: ChatImageStyle,
        title: String,
        verdictLine: String,
        facts: ConversationDocumentFacts,
        continued: Boolean = false
    ): MutablePage = MutablePage(style, title, verdictLine, facts, continued)

    /** Second pass: baseline every row inside its page, add the footer, and stamp "page i of N". */
    private fun finish(pages: List<MutablePage>, style: ChatImageStyle): List<ChatImagePage> {
        val total = pages.size
        return pages.mapIndexed { index, page ->
            var y = style.headerHeightPx
            val placed = page.rows.map { row ->
                val lineHeight = if (row.kind == RowKind.CODE) style.codeLineHeightPx else style.bodyLineHeightPx
                val baseline = y + lineHeight - 10
                y += lineHeight
                row.copy(baselinePx = baseline)
            }
            val withFooter = placed + ImageRow(
                RowKind.FOOTER,
                "Page ${index + 1} of $total - ${page.facts.completeness.label}: " +
                    page.facts.completeness.reason,
                style.marginPx,
                style.maxPageHeightPx - style.footerHeightPx / 2,
                style.footerSizePx
            )
            ChatImagePage(
                index = index + 1,
                pageCount = total,
                widthPx = style.pageWidthPx,
                heightPx = style.maxPageHeightPx,
                rows = withFooter
            )
        }
    }
}
