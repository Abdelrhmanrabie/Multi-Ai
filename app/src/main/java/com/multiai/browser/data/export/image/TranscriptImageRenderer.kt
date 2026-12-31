package com.multiai.browser.data.export.image

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.multiai.browser.data.export.pdf.PdfBlock
import com.multiai.browser.data.export.pdf.PdfBlockKind

/**
 * r347: the thin half of the image export. [ImageLayout] decides how many images a conversation becomes and
 * what goes on each; this measures the turns with real Paints, draws one part at a time and decides nothing
 * else.
 *
 * r348: it draws **one part per call**. r347 returned every part's bitmap in a list, and at 1080 px wide with
 * the 14 814 px cap one part is about 16 million pixels of ARGB_8888 - about 64 MB - so a conversation that
 * split into five images held five of those at once and could die on memory, losing the whole export. The
 * caller now asks for a plan, then for part 0, part 1 and so on, compressing and recycling each before the next
 * exists ([ImageRenderLoop] holds that order). The peak is one part, not one per image.
 *
 * It measures first and draws second, which is the only way a pure rule can be handed real heights: the
 * measure pass and the draw pass use the same [wrappedLines], so a turn measured at 800 px is drawn in 800 px.
 * The document model is the one the PDF round already reads from the saved Markdown ([PdfBlock]s), so an image
 * and a PDF of the same conversation say the same thing without a second parser.
 */
object TranscriptImageRenderer {

    const val DEFAULT_WIDTH_PX = 1080
    private const val PADDING_PX = 40f
    private const val FOOTER_PX = 64
    private const val BLOCK_GAP_PX = 14f
    private const val LINE_GAP_PX = 34f
    private const val CODE_LINE_GAP_PX = 28f
    private const val CODE_PADDING_PX = 16f

    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 40f
        color = Color.rgb(15, 23, 42)
        typeface = Typeface.DEFAULT_BOLD
    }
    private val meta = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 24f
        color = Color.rgb(71, 85, 105)
        typeface = Typeface.DEFAULT
    }
    private val heading = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 28f
        color = Color.rgb(15, 23, 42)
        typeface = Typeface.DEFAULT_BOLD
    }
    private val role = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 26f
        color = Color.rgb(30, 64, 175)
        typeface = Typeface.DEFAULT_BOLD
    }
    private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 26f
        color = Color.rgb(15, 23, 42)
        typeface = Typeface.DEFAULT
    }
    private val code = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 23f
        color = Color.rgb(51, 65, 85)
        typeface = Typeface.MONOSPACE
    }
    private val footer = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 22f
        color = Color.rgb(100, 116, 139)
        typeface = Typeface.DEFAULT
    }
    private val panelFill = Paint().apply { color = Color.rgb(248, 250, 252) }

    /** The header of a conversation: its title and the meta lines under it. */
    data class Header(val lines: List<String>)

    /** What the renderer measured and planned: the parts, or the refusal whose sentence the caller shows. */
    sealed interface Plan

    data class Refused(val refusal: ImageLayout.Refusal) : Plan

    /**
     * Everything drawing one part needs, measured once: the parts [ImageLayout] returned, the header, and the
     * conversation split into turns. Holding blocks is cheap; holding bitmaps is what r348 stopped doing.
     */
    data class Planned(
        val parts: List<ImageLayout.Part>,
        val header: Header,
        val turns: List<List<PdfBlock>>,
        val widthPx: Int
    ) : Plan

    fun headerOf(blocks: List<PdfBlock>): Header {
        val titleText = blocks.firstOrNull { it.kind == PdfBlockKind.TITLE }?.text.orEmpty()
        val metaText = blocks.filter { it.kind == PdfBlockKind.META }.joinToString("  \u00b7  ") { it.text }
        return Header(listOfNotNull(titleText.ifBlank { null }, metaText.ifBlank { null }))
    }

    /** The conversation split at its `### Turn N` headings, so a break can only ever fall between turns. */
    private fun groupedTurns(blocks: List<PdfBlock>): List<List<PdfBlock>> {
        val turns = ArrayList<List<PdfBlock>>()
        var current = ArrayList<PdfBlock>()
        for (block in blocks) {
            if (block.kind == PdfBlockKind.TITLE || block.kind == PdfBlockKind.META) continue
            if (block.kind == PdfBlockKind.HEADING && current.isNotEmpty()) {
                turns.add(current)
                current = ArrayList()
            }
            current.add(block)
        }
        if (current.isNotEmpty()) turns.add(current)
        return turns
    }

    /** Every line of [text] as it will be drawn, at the paint's size, inside [widthPx]. */
    private fun wrappedLines(text: String, paint: Paint, widthPx: Float, monospace: Boolean): List<String> {
        val out = ArrayList<String>()
        for (sourceLine in text.split("\n")) {
            if (sourceLine.isEmpty()) {
                out.add("")
                continue
            }
            if (monospace) {
                var current = ""
                for (ch in sourceLine) {
                    val candidate = current + ch
                    if (current.isNotEmpty() && paint.measureText(candidate) > widthPx) {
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
                if (current.isNotEmpty() && paint.measureText(candidate) > widthPx) {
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

    private fun paintFor(kind: PdfBlockKind): Paint = when (kind) {
        PdfBlockKind.TITLE -> title
        PdfBlockKind.META -> meta
        PdfBlockKind.HEADING -> heading
        PdfBlockKind.ROLE -> role
        PdfBlockKind.CODE -> code
        PdfBlockKind.PARAGRAPH -> body
    }

    private fun linesOf(block: PdfBlock, contentWidth: Float): List<String> =
        wrappedLines(block.text, paintFor(block.kind), contentWidth, block.kind == PdfBlockKind.CODE)

    private fun blockHeight(block: PdfBlock, contentWidth: Float): Int {
        val lines = linesOf(block, contentWidth).size
        val gap = if (block.kind == PdfBlockKind.CODE) CODE_LINE_GAP_PX else LINE_GAP_PX
        val padding = if (block.kind == PdfBlockKind.CODE) 2f * CODE_PADDING_PX else 0f
        return (lines * gap + padding).toInt() + BLOCK_GAP_PX.toInt()
    }

    private fun headerHeight(header: Header, contentWidth: Float): Int {
        var height = 0f
        header.lines.forEachIndexed { index, line ->
            val paint = if (index == 0) title else meta
            val gap = if (index == 0) 50f else 32f
            height += wrappedLines(line, paint, contentWidth, false).size * gap
        }
        return height.toInt()
    }

    /**
     * Measure the conversation and ask [ImageLayout] how many images it becomes. No bitmap is created here.
     */
    fun plan(
        blocks: List<PdfBlock>,
        widthPx: Int = DEFAULT_WIDTH_PX
    ): Plan {
        val contentWidth = widthPx - 2f * PADDING_PX
        val header = headerOf(blocks)
        val turns = groupedTurns(blocks)
        val measured = turns.mapIndexed { index, turn ->
            ImageLayout.Turn(
                index = index,
                heightPx = turn.sumOf { blockHeight(it, contentWidth) }
            )
        }
        // The plan's numbers have to be the ones the drawing produces: the top padding is charged to every part
        // through the footer budget, and the header only to the first, so a part's height is exactly
        // TOP + header (first only) + its turns + FOOTER.
        val plan = ImageLayout.plan(
            turns = measured,
            widthPx = widthPx,
            headerPx = headerHeight(header, contentWidth),
            footerPx = FOOTER_PX + PADDING_PX.toInt()
        )
        if (plan is ImageLayout.Refusal) return Refused(plan)
        val images = plan as ImageLayout.Images
        return Planned(parts = images.parts, header = header, turns = turns, widthPx = widthPx)
    }

    /**
     * Draw one part. The caller writes it, then recycles it, then asks for the next one; nothing here keeps a
     * reference to the bitmap it returned.
     */
    fun drawPart(planned: Planned, index: Int): Bitmap {
        val widthPx = planned.widthPx
        val contentWidth = widthPx - 2f * PADDING_PX
        val part = planned.parts[index]
        val bitmap = Bitmap.createBitmap(widthPx, maxOf(part.heightPx, 1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        var y = PADDING_PX + title.textSize
        if (part.first) {
            planned.header.lines.forEachIndexed { lineIndex, line ->
                val paint = if (lineIndex == 0) title else meta
                val gap = if (lineIndex == 0) 50f else 32f
                for (wrapped in wrappedLines(line, paint, contentWidth, false)) {
                    canvas.drawText(wrapped, PADDING_PX, y, paint)
                    y += gap
                }
            }
        }
        for (turnIndex in part.turns) {
            for (block in planned.turns[turnIndex]) {
                val paint = paintFor(block.kind)
                val gap = if (block.kind == PdfBlockKind.CODE) CODE_LINE_GAP_PX else LINE_GAP_PX
                val lines = linesOf(block, contentWidth)
                if (block.kind == PdfBlockKind.CODE) {
                    canvas.drawRect(
                        PADDING_PX - 8f,
                        y - gap + CODE_PADDING_PX * 0.4f,
                        widthPx - PADDING_PX + 8f,
                        y + (lines.size - 1) * gap + CODE_PADDING_PX,
                        panelFill
                    )
                }
                for (line in lines) {
                    canvas.drawText(line, PADDING_PX, y, paint)
                    y += gap
                }
                y += BLOCK_GAP_PX
            }
        }
        canvas.drawText(
            ImageLayout.footer(index + 1, planned.parts.size),
            PADDING_PX,
            part.heightPx - 22f,
            footer
        )
        return bitmap
    }
}
