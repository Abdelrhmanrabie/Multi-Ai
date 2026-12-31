package com.multiai.browser.data.export.image

/**
 * r347: how a saved conversation becomes one image, or several, or a sentence saying why it cannot.
 *
 * A conversation is not a screenshot of a page any more, so the limit is not a viewport: it is what an image
 * file can hold and what a viewer will open. The three numbers and the split rule are chatgpt-exporter's, read
 * at `src/exporter/image.ts`, commit `84952cf52baef55e8d8d003650331edcfe1fcab2` (MIT):
 *
 * - `MAX_SCREENSHOT_DIMENSION = 16_000` (`:13`) - the largest side a canvas will rasterise;
 * - `MAX_TILE_PIXELS = 16_000_000` (`:14`), turned into a height at `:901-904`:
 *   `tileHeight = min(MAX_SCREENSHOT_DIMENSION, floor(MAX_TILE_PIXELS / desiredWidth))`;
 * - `MAX_PART_HEIGHT = 32_000` (`:593`), because "most image viewers cannot open a PNG taller than 32k or
 *   64k pixels";
 * - and `splitIntoParts` (`:598-625`): a thread too tall for one image is packed into parts **at turn
 *   boundaries**, greedily, never cutting a turn in half.
 *
 * What is ours is the refusal. chatgpt-exporter splits and stops there; this app has to say something when a
 * single turn is taller than any image may be, because the alternative is a picture holding half a message or
 * a silent cut. [Refusal] carries the limit and the offending turn, and the caller shows the sentence.
 *
 * The rule is pure: heights come in already measured (the renderer measures them with real Paints), and what
 * comes out is a plan a thin renderer draws without deciding anything.
 */
object ImageLayout {

    /** The largest side an image may have. */
    const val MAX_DIMENSION_PX = 16_000

    /** The pixel budget of one image, which becomes a height once the width is known. */
    const val MAX_PIXELS_PER_IMAGE = 16_000_000L

    /** The tallest image a viewer will open, whatever the pixel budget would allow. */
    const val MAX_HEIGHT_PX = 32_000

    /** One measured turn: its index in the conversation and how tall it is at the chosen width. */
    data class Turn(val index: Int, val heightPx: Int)

    /** What a conversation becomes: one or more images, or a refusal that names its limit. */
    sealed interface Plan

    /**
     * One image's worth of turns. [heightPx] is the whole image: the turns plus the header when it is the
     * first part, plus the footer every part carries.
     */
    data class Part(val turns: List<Int>, val heightPx: Int, val first: Boolean) : Plan

    data class Images(val parts: List<Part>, val widthPx: Int, val heightCapPx: Int) : Plan

    /**
     * Why a conversation cannot become an image. [message] is what the person reads; it names the limit, the
     * turn and what to do instead, because a refusal that does not say its number is a silent cut with words.
     */
    data class Refusal(
        val message: String,
        val limitPx: Int,
        val turnIndex: Int,
        val turnHeightPx: Int
    ) : Plan

    /**
     * The tallest an image may be at [widthPx]: the pixel budget first, then the dimension cap, then what a
     * viewer will open. At 1080 px wide this is 14 814 px - the pixel budget, not the viewer's 32 000.
     */
    fun heightCapFor(widthPx: Int): Int {
        if (widthPx <= 0) return 0
        val fromPixels = (MAX_PIXELS_PER_IMAGE / widthPx).toInt()
        return minOf(MAX_HEIGHT_PX, MAX_DIMENSION_PX, fromPixels)
    }

    /**
     * Pack the turns into images.
     *
     * The first image carries the header (title, provider, date) and every image carries a footer, so the
     * first part's room for turns is smaller by the header's height. A turn is never split. A turn that does
     * not fit any image on its own is a [Refusal], not a cut.
     */
    fun plan(turns: List<Turn>, widthPx: Int, headerPx: Int, footerPx: Int): Plan {
        val cap = heightCapFor(widthPx)
        if (widthPx <= 0 || widthPx > MAX_DIMENSION_PX || cap <= 0) {
            return Refusal(
                message = "An image cannot be " + widthPx + " px wide; the limit is " + MAX_DIMENSION_PX + " px.",
                limitPx = MAX_DIMENSION_PX,
                turnIndex = -1,
                turnHeightPx = 0
            )
        }
        if (turns.isEmpty()) {
            return Images(parts = emptyList(), widthPx = widthPx, heightCapPx = cap)
        }
        for (turn in turns) {
            if (turn.heightPx + footerPx > cap) {
                return Refusal(
                    message = "Turn " + (turn.index + 1) + " alone is " + turn.heightPx + " px tall, and one " +
                        "image may be " + cap + " px at " + widthPx + " px wide (" + MAX_PIXELS_PER_IMAGE +
                        " pixels). It cannot be an image without being cut; export the conversation as a PDF.",
                    limitPx = cap,
                    turnIndex = turn.index,
                    turnHeightPx = turn.heightPx
                )
            }
        }

        if (headerPx + footerPx > cap) {
            return Refusal(
                message = "The header alone is " + (headerPx + footerPx) + " px tall, and one image may be " +
                    cap + " px at " + widthPx + " px wide (" + MAX_PIXELS_PER_IMAGE + " pixels).",
                limitPx = cap,
                turnIndex = -1,
                turnHeightPx = headerPx + footerPx
            )
        }
        val parts = ArrayList<Part>()
        var current = ArrayList<Int>()
        var used = 0
        var first = true
        // A first turn too tall to stand beside the header gets a title image of its own rather than pushing
        // the image past the cap: the header is the one thing that can be alone on a page without losing text.
        if (turns.first().heightPx + footerPx + headerPx > cap) {
            parts.add(Part(turns = emptyList(), heightPx = headerPx + footerPx, first = true))
            first = false
        }

        for (turn in turns) {
            val room = cap - footerPx - if (first) headerPx else 0
            if (current.isNotEmpty() && used + turn.heightPx > room) {
                parts.add(Part(current, used + footerPx + if (first) headerPx else 0, first))
                current = ArrayList()
                used = 0
                first = false
            }
            current.add(turn.index)
            used += turn.heightPx
        }
        if (current.isNotEmpty()) {
            parts.add(Part(current, used + footerPx + if (first) headerPx else 0, first))
        }
        return Images(parts = parts, widthPx = widthPx, heightCapPx = cap)
    }

    /** The footer every image carries, so a reader who has part 2 knows there is a part 3. */
    fun footer(partNumber: Int, partCount: Int): String =
        "Part " + partNumber + " of " + partCount
}
