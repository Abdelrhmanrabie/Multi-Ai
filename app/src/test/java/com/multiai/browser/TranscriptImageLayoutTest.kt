package com.multiai.browser

import com.multiai.browser.data.export.image.ImageLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r347: how many images a conversation becomes, and what happens when it cannot be one at all.
 *
 * The rule and its three numbers are chatgpt-exporter's (`src/exporter/image.ts`, commit 84952cf5, MIT): the
 * 16 000 px side cap (`:13`), the 16 000 000 pixel budget turned into a height at `:901-904`, the 32 000 px
 * viewer limit (`:593`), and a split at turn boundaries only (`:598-625`). What is added here is the refusal: a
 * turn taller than any image may be is named, not cut.
 *
 * Every number below is arithmetic on those constants at the width the test passes, so a changed constant
 * fails a test rather than changing an image silently.
 */
class TranscriptImageLayoutTest {

    private val headerPx = 400
    private val footerPx = 60

    private fun turns(vararg heights: Int) = heights.mapIndexed { index, height ->
        ImageLayout.Turn(index = index, heightPx = height)
    }

    @Test
    fun aShortConversationIsOneImage() {
        // Cap at 1080 px wide: min(32000, 16000, 16_000_000/1080 = 14814) = 14814. Room on the first image is
        // 14814 - 60 footer - 400 header = 14354, and 800 + 1200 + 900 = 2900 fits, so one image of
        // 2900 + 60 + 400 = 3360 px.
        val plan = ImageLayout.plan(turns(800, 1200, 900), widthPx = 1080, headerPx = headerPx, footerPx = footerPx)
        val images = plan as ImageLayout.Images
        assertEquals(1, images.parts.size)
        assertEquals(listOf(0, 1, 2), images.parts[0].turns)
        assertEquals(3360, images.parts[0].heightPx)
        assertTrue("the header rides on the only image", images.parts[0].first)
        assertEquals(1080, images.widthPx)
        assertEquals(14814, images.heightCapPx)
    }

    @Test
    fun aLongConversationContinuesAcrossImagesAndNoTurnIsSplit() {
        // Five turns of 5000 px: room is 14354 on the first image and 14754 on the rest. 5000 + 5000 fits, a
        // third 5000 does not (15000 > 14354), so the images are [0,1], [2,3] and [4] - heights 10460 (with
        // header and footer), 10060 and 5060.
        val plan = ImageLayout.plan(
            turns(5000, 5000, 5000, 5000, 5000),
            widthPx = 1080,
            headerPx = headerPx,
            footerPx = footerPx
        )
        val images = plan as ImageLayout.Images
        assertEquals(3, images.parts.size)
        assertEquals(listOf(listOf(0, 1), listOf(2, 3), listOf(4)), images.parts.map { it.turns })
        assertEquals(listOf(10460, 10060, 5060), images.parts.map { it.heightPx })
        assertEquals(
            "every turn appears exactly once, in order",
            listOf(0, 1, 2, 3, 4),
            images.parts.flatMap { it.turns }
        )
        assertEquals(
            "only the first image carries the header",
            listOf(true, false, false),
            images.parts.map { it.first }
        )
    }

    @Test
    fun thePixelCapDecidesTheHeightBeforeTheViewerLimitDoes() {
        // 16_000_000 / 1080 = 14814 (pixel budget); / 500 = 32000 so the 16000 side cap wins; / 2000 = 8000 so
        // the pixel budget wins again. Every image the plan makes is inside the cap it was given.
        assertEquals(14814, ImageLayout.heightCapFor(1080))
        assertEquals(16000, ImageLayout.heightCapFor(500))
        assertEquals(8000, ImageLayout.heightCapFor(2000))
        val plan = ImageLayout.plan(
            turns(5000, 5000, 5000, 5000, 5000),
            widthPx = 1080,
            headerPx = headerPx,
            footerPx = footerPx
        )
        val images = plan as ImageLayout.Images
        for (part in images.parts) {
            assertTrue(
                "an image of " + part.heightPx + " px is inside the " + images.heightCapPx + " px cap",
                part.heightPx <= images.heightCapPx
            )
            assertTrue(
                "and inside the pixel budget",
                part.heightPx.toLong() * images.widthPx <= ImageLayout.MAX_PIXELS_PER_IMAGE
            )
        }
    }

    @Test
    fun aTurnTallerThanOneImageIsRefusedWithTheLimitNamed() {
        // 14800 + 60 footer = 14860 > 14814, so no image can hold this turn. The refusal names the turn, the
        // cap, the width, the pixel budget and what to do instead - a silent cut is the thing being prevented.
        val plan = ImageLayout.plan(
            turns(500, 500, 500, 14800),
            widthPx = 1080,
            headerPx = headerPx,
            footerPx = footerPx
        )
        val refusal = plan as ImageLayout.Refusal
        assertEquals(14814, refusal.limitPx)
        assertEquals(3, refusal.turnIndex)
        assertEquals(14800, refusal.turnHeightPx)
        assertEquals(
            "Turn 4 alone is 14800 px tall, and one image may be 14814 px at 1080 px wide (16000000 pixels). " +
                "It cannot be an image without being cut; export the conversation as a PDF.",
            refusal.message
        )
    }

    @Test
    fun aFirstTurnTooTallBesideTheHeaderGetsATitleImageOfItsOwn() {
        // 14500 + 60 + 400 = 14960 > 14814, but 14500 + 60 = 14560 fits alone, so the header takes its own
        // image (400 + 60 = 460 px) and the turns follow on the next one (14500 + 100 + 60 = 14660 px).
        val plan = ImageLayout.plan(turns(14500, 100), widthPx = 1080, headerPx = headerPx, footerPx = footerPx)
        val images = plan as ImageLayout.Images
        assertEquals(2, images.parts.size)
        assertTrue("the first image is the header alone", images.parts[0].turns.isEmpty())
        assertEquals(460, images.parts[0].heightPx)
        assertEquals(listOf(0, 1), images.parts[1].turns)
        assertEquals(14660, images.parts[1].heightPx)
        assertTrue("both images are inside the cap", images.parts.all { it.heightPx <= images.heightCapPx })
    }
}
