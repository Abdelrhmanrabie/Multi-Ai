package com.multiai.browser.data.export.pdf

/**
 * r346: where the lines of a saved conversation fall on a page.
 *
 * This is the rule the round is about, and it is a pure function: it takes the blocks, the page geometry and
 * a way to measure a string, and returns pages of positioned lines. Nothing here touches Android, a canvas or
 * a file, so the answer to "may this break here" is a test rather than a device.
 *
 * The break rule is MoveChat's, read at `src/shared/pdf.ts:700-760` (commit aaa22af6, MIT): the block is
 * measured first, and a block that fits on a fresh page is moved to one rather than split ("keep a short
 * example together when it fits on a fresh page"); a block too tall for any page is filled line by line and
 * continues on the next, and each page segment of a code block gets its own panel, because a panel drawn
 * across a page boundary would run off the paper.
 *
 * Two things are ours. The footer is reserved in the geometry rather than drawn into the margin after the
 * fact, so no line can ever land where the page number goes. And a code block's panel is returned with the
 * page, so the renderer paints the panel before the lines that sit on it - MoveChat learned that the hard way
 * and says so at `:713`.
 */
object PdfLayout {

    /** A4 in points, the unit Android's PdfDocument uses. */
    data class Geometry(
        val pageWidthPt: Float = 595f,
        val pageHeightPt: Float = 842f,
        val marginPt: Float = 48f,
        val footerHeightPt: Float = 28f,
        val bodyLineGapPt: Float = 15f,
        val codeLineGapPt: Float = 11f,
        val blockGapPt: Float = 10f,
        val titleSizePt: Float = 20f,
        val headingSizePt: Float = 13f,
        val bodySizePt: Float = 10.5f,
        val codeSizePt: Float = 9f,
        val metaSizePt: Float = 10f,
        /** Padding inside a code panel, above the first line and below the last. */
        val codePaddingPt: Float = 6f
    ) {
        val contentWidthPt: Float get() = pageWidthPt - 2f * marginPt
        val bodyTopPt: Float get() = marginPt
        val bodyBottomPt: Float get() = pageHeightPt - marginPt - footerHeightPt
    }

    /** One line, already wrapped, with where its baseline goes. */
    data class PlacedLine(
        val text: String,
        val kind: PdfBlockKind,
        val xPt: Float,
        val baselinePt: Float,
        val sizePt: Float
    )

    /** A code block's background on one page, from its top edge to its bottom edge. */
    data class PlacedPanel(val topPt: Float, val bottomPt: Float)

    data class Page(
        val number: Int,
        val lines: List<PlacedLine>,
        val panels: List<PlacedPanel>,
        val footer: String
    )

    data class Layout(val pages: List<Page>, val geometry: Geometry)

    /**
     * Lay [blocks] out. [measure] returns the width of [text] in points at [kind]'s size - the renderer passes
     * the real Paint, a test passes a fixed width per character.
     */
    fun layout(
        blocks: List<PdfBlock>,
        geometry: Geometry = Geometry(),
        measure: (text: String, kind: PdfBlockKind) -> Float
    ): Layout {
        val pages = ArrayList<MutablePage>()
        var page = MutablePage()
        pages.add(page)
        var y = geometry.bodyTopPt

        fun newPage() {
            page = MutablePage()
            pages.add(page)
            y = geometry.bodyTopPt
        }

        for (block in blocks) {
            val kind = block.kind
            val size = sizeFor(kind, geometry)
            val gap = if (kind == PdfBlockKind.CODE) geometry.codeLineGapPt else geometry.bodyLineGapPt
            val wrapped = wrap(block.text, kind, geometry.contentWidthPt - if (kind == PdfBlockKind.CODE) {
                2f * geometry.codePaddingPt
            } else {
                0f
            }, measure)
            if (wrapped.isEmpty()) continue
            val padding = if (kind == PdfBlockKind.CODE) 2f * geometry.codePaddingPt else 0f
            val blockHeight = wrapped.size * gap + padding
            val pageBodyHeight = geometry.bodyBottomPt - geometry.bodyTopPt

            // MoveChat's rule: a block that fits on a fresh page is moved to one instead of being split. A
            // block taller than a page cannot be kept together by any page, so it is filled and continued.
            if (blockHeight <= pageBodyHeight && y + blockHeight > geometry.bodyBottomPt && y > geometry.bodyTopPt) {
                newPage()
            }

            var panelStart = Float.NaN
            for (line in wrapped) {
                if (y + gap > geometry.bodyBottomPt) {
                    if (!panelStart.isNaN()) {
                        page.panels.add(PlacedPanel(panelStart, y - gap + geometry.codePaddingPt))
                        panelStart = Float.NaN
                    }
                    newPage()
                }
                if (kind == PdfBlockKind.CODE && panelStart.isNaN()) {
                    panelStart = y - gap + geometry.codePaddingPt * 0.5f
                }
                val x = geometry.marginPt + if (kind == PdfBlockKind.CODE) geometry.codePaddingPt else 0f
                page.lines.add(PlacedLine(line, kind, x, y, size))
                y += gap
            }
            if (kind == PdfBlockKind.CODE && !panelStart.isNaN()) {
                page.panels.add(PlacedPanel(panelStart, y - gap + geometry.codePaddingPt))
            }
            y += if (kind == PdfBlockKind.CODE) geometry.blockGapPt else geometry.blockGapPt * 0.5f
        }

        val total = pages.size
        return Layout(
            pages = pages.mapIndexed { index, mutable ->
                Page(
                    number = index + 1,
                    lines = mutable.lines,
                    panels = mutable.panels,
                    footer = "Page " + (index + 1) + " of " + total
                )
            },
            geometry = geometry
        )
    }

    fun sizeFor(kind: PdfBlockKind, geometry: Geometry): Float = when (kind) {
        PdfBlockKind.TITLE -> geometry.titleSizePt
        PdfBlockKind.HEADING -> geometry.headingSizePt
        PdfBlockKind.CODE -> geometry.codeSizePt
        PdfBlockKind.META -> geometry.metaSizePt
        else -> geometry.bodySizePt
    }

    /**
     * Greedy wrapping. Prose breaks between words; a code line breaks between characters, because a code line
     * has no spaces to break at and letting it run past the margin would put it under the page edge.
     */
    fun wrap(
        text: String,
        kind: PdfBlockKind,
        widthPt: Float,
        measure: (text: String, kind: PdfBlockKind) -> Float
    ): List<String> {
        val out = ArrayList<String>()
        for (sourceLine in text.split("\n")) {
            if (kind == PdfBlockKind.CODE) {
                if (sourceLine.isEmpty()) {
                    out.add("")
                    continue
                }
                var current = ""
                for (ch in sourceLine) {
                    val candidate = current + ch
                    if (current.isNotEmpty() && measure(candidate, kind) > widthPt) {
                        out.add(current)
                        current = ch.toString()
                    } else {
                        current = candidate
                    }
                }
                out.add(current)
                continue
            }
            var current = ""
            for (word in sourceLine.split(" ")) {
                val candidate = if (current.isEmpty()) word else "$current $word"
                if (current.isNotEmpty() && measure(candidate, kind) > widthPt) {
                    out.add(current)
                    current = word
                } else {
                    current = candidate
                }
            }
            out.add(current)
        }
        return out
    }

    private class MutablePage {
        val lines = ArrayList<PlacedLine>()
        val panels = ArrayList<PlacedPanel>()
    }
}
