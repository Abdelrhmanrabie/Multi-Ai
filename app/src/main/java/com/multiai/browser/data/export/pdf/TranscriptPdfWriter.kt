package com.multiai.browser.data.export.pdf

import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.OutputStream

/**
 * r346: the thin half. [PdfLayout] decides what goes on a page and where a break may fall; this draws it.
 *
 * Nothing here decides anything: no height is computed, no line is moved and no block is kept together. The
 * renderer walks the pages the layout returned, paints each code panel before the lines that sit on it (a
 * panel painted afterwards blanks the code it was drawn for), draws the footer the layout already named, and
 * writes the document. A reader who wants to know why a line is where it is reads [PdfLayout], not this.
 *
 * Colours are the ones MoveChat's template uses for the same two elements (`src/shared/pdf.ts:745-750`, commit
 * aaa22af6, MIT): a slate-50 panel with a slate-200 edge and a slate-400 accent bar.
 */
object TranscriptPdfWriter {

    private const val PANEL_FILL = 0xFFF8FAFC.toInt()
    private const val PANEL_EDGE = 0xFFE2E8F0.toInt()
    private const val PANEL_ACCENT = 0xFF94A3B8.toInt()
    private const val CODE_INK = 0xFF334155.toInt()
    private const val BODY_INK = 0xFF0F172A.toInt()
    private const val META_INK = 0xFF475569.toInt()

    /** One Paint per kind, at the size the geometry gives that kind. */
    fun paints(geometry: PdfLayout.Geometry): Map<PdfBlockKind, Paint> =
        PdfBlockKind.entries.associateWith { kind ->
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = PdfLayout.sizeFor(kind, geometry)
                color = when (kind) {
                    PdfBlockKind.CODE -> CODE_INK
                    PdfBlockKind.META -> META_INK
                    else -> BODY_INK
                }
                typeface = when (kind) {
                    PdfBlockKind.CODE -> Typeface.MONOSPACE
                    PdfBlockKind.TITLE, PdfBlockKind.HEADING, PdfBlockKind.ROLE -> Typeface.DEFAULT_BOLD
                    else -> Typeface.DEFAULT
                }
            }
        }

    /** The measure [PdfLayout.layout] asks for, backed by the real paints. */
    fun measure(geometry: PdfLayout.Geometry): (String, PdfBlockKind) -> Float {
        val paints = paints(geometry)
        return { text, kind -> paints.getValue(kind).measureText(text) }
    }

    fun write(layout: PdfLayout.Layout, output: OutputStream) {
        val geometry = layout.geometry
        val paints = paints(geometry)
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 8.5f
            color = META_INK
            typeface = Typeface.DEFAULT
        }
        val document = PdfDocument()
        try {
            for (page in layout.pages) {
                val info = PdfDocument.PageInfo.Builder(
                    geometry.pageWidthPt.toInt(),
                    geometry.pageHeightPt.toInt(),
                    page.number
                ).create()
                val pdfPage = document.startPage(info)
                val canvas = pdfPage.canvas
                val fill = Paint().apply { color = PANEL_FILL; style = Paint.Style.FILL }
                val edge = Paint().apply {
                    color = PANEL_EDGE
                    style = Paint.Style.STROKE
                    strokeWidth = 0.6f
                }
                val accent = Paint().apply { color = PANEL_ACCENT; style = Paint.Style.FILL }
                // Panels first: a panel painted over its lines erases them.
                for (panel in page.panels) {
                    val rect = RectF(
                        geometry.marginPt - 4f,
                        panel.topPt,
                        geometry.pageWidthPt - geometry.marginPt + 4f,
                        panel.bottomPt
                    )
                    canvas.drawRoundRect(rect, 3f, 3f, fill)
                    canvas.drawRoundRect(rect, 3f, 3f, edge)
                    canvas.drawRect(
                        RectF(rect.left, rect.top, rect.left + 2.5f, rect.bottom),
                        accent
                    )
                }
                for (line in page.lines) {
                    if (line.text.isEmpty()) continue
                    canvas.drawText(line.text, line.xPt, line.baselinePt, paints.getValue(line.kind))
                }
                val footerWidth = footerPaint.measureText(page.footer)
                canvas.drawText(
                    page.footer,
                    (geometry.pageWidthPt - footerWidth) / 2f,
                    geometry.pageHeightPt - geometry.marginPt * 0.5f,
                    footerPaint
                )
                document.finishPage(pdfPage)
            }
            document.writeTo(output)
        } finally {
            document.close()
        }
    }

    fun write(layout: PdfLayout.Layout, file: File) {
        file.parentFile?.mkdirs()
        file.outputStream().use { write(layout, it) }
    }
}
