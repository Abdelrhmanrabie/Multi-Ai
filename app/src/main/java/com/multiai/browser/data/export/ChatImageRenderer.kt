package com.multiai.browser.data.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface

/**
 * r284: the only part of "chat as image" that touches a canvas.
 *
 * It draws what [ChatImageLayout] computed and decides nothing: no wrapping, no pagination, no geometry.
 * Every row already carries its text, x, baseline and size. That split is deliberate - the layout can be
 * tested without a device, and this file stays small enough to read in one sitting and be trusted.
 *
 * The pixels themselves are unverified: there is no device here to look at them. If a row's text is wider
 * than its line at the real typeface, the paint is scaled down for that row rather than allowed to run off
 * the page, which is the only judgement this class makes.
 */
object ChatImageRenderer {

    private val BACKGROUND = Color.WHITE
    private val INK = Color.rgb(24, 24, 27)
    private val MUTED = Color.rgb(90, 90, 100)
    private val CODE_INK = Color.rgb(32, 32, 48)
    private val RULE = Color.rgb(214, 214, 220)

    /** One bitmap per page, in order. The caller writes them; nothing here touches storage. */
    fun render(image: ChatImage, style: ChatImageStyle = ChatImageStyle()): List<Bitmap> =
        image.pages.map { page -> renderPage(page, style) }

    fun renderPage(page: ChatImagePage, style: ChatImageStyle): Bitmap {
        val bitmap = Bitmap.createBitmap(page.widthPx, page.heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(BACKGROUND)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = INK }
        val rule = Paint().apply { color = RULE; strokeWidth = 2f }

        canvas.drawLine(
            style.marginPx.toFloat(),
            (style.headerHeightPx - 18).toFloat(),
            (style.pageWidthPx - style.marginPx).toFloat(),
            (style.headerHeightPx - 18).toFloat(),
            rule
        )

        for (row in page.rows) {
            paint.color = when (row.kind) {
                RowKind.META, RowKind.CONTINUED, RowKind.FOOTER -> MUTED
                RowKind.CODE -> CODE_INK
                else -> INK
            }
            paint.textSize = row.sizePx.toFloat()
            paint.typeface = when {
                row.kind == RowKind.CODE -> Typeface.MONOSPACE
                row.bold -> Typeface.DEFAULT_BOLD
                else -> Typeface.DEFAULT
            }
            val available = (style.pageWidthPx - row.xPx - style.marginPx).toFloat()
            val measured = paint.measureText(row.text)
            if (measured > available && measured > 0f) {
                // Shrink rather than clip: a row that runs off the page is worse than a smaller one.
                paint.textSize = row.sizePx * (available / measured)
            }
            canvas.drawText(row.text, row.xPx.toFloat(), row.baselinePx.toFloat(), paint)
            if (row.kind == RowKind.TRUNCATED) {
                canvas.drawLine(
                    row.xPx.toFloat(),
                    (row.baselinePx + 8).toFloat(),
                    (style.pageWidthPx - style.marginPx).toFloat(),
                    (row.baselinePx + 8).toFloat(),
                    rule
                )
            }
        }

        canvas.drawLine(
            style.marginPx.toFloat(),
            (page.heightPx - style.footerHeightPx + 18).toFloat(),
            (style.pageWidthPx - style.marginPx).toFloat(),
            (page.heightPx - style.footerHeightPx + 18).toFloat(),
            rule
        )
        return bitmap
    }
}
