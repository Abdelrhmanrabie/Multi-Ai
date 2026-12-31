package com.multiai.browser

import com.multiai.browser.data.export.image.ImageRenderLoop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * r348: the order the image export runs in, which is what keeps a long conversation from dying on memory.
 *
 * r347 drew every part into its own Bitmap and held them all in a list. At 1080 px wide and the 14 814 px cap a
 * part is about 16 million pixels of ARGB_8888 - about 64 MB - so five images meant five of those at once. The
 * loop below is the fix, and the two things that can be asserted about it without Android are exactly the two
 * that matter: a part is released before the next one is drawn, and it is released even when writing it fails.
 */
class ImageRenderLoopTest {

    @Test
    fun aPartIsDrawnWrittenAndReleasedBeforeTheNextIsDrawn() {
        val events = ArrayList<String>()
        val live = ArrayList<String>()
        var maxLive = 0
        ImageRenderLoop.run(
            count = 3,
            draw = { index ->
                events.add("draw$index")
                val part = "part$index"
                live.add(part)
                part
            },
            emit = { index, part ->
                events.add("emit$index:$part")
                if (live.size > maxLive) maxLive = live.size
            },
            release = { part ->
                live.remove(part)
                events.add("release:$part")
            }
        )
        assertEquals(
            listOf(
                "draw0", "emit0:part0", "release:part0",
                "draw1", "emit1:part1", "release:part1",
                "draw2", "emit2:part2", "release:part2"
            ),
            events
        )
        assertEquals("never more than one part is alive", 1, maxLive)
    }

    @Test
    fun aPartIsReleasedEvenWhenWritingItFailsAndTheNextIsNotDrawn() {
        // A half-written part must not cost the next one its memory, and a failed write must not leave the loop
        // drawing parts nobody will ever see. `error(...)` throws IllegalStateException, which is what the
        // caller's runCatching sees.
        val events = ArrayList<String>()
        var thrown: Throwable? = null
        try {
            ImageRenderLoop.run(
                count = 3,
                draw = { index ->
                    events.add("draw$index")
                    "part$index"
                },
                emit = { index, _ ->
                    events.add("emit$index")
                    if (index == 1) error("write failed")
                },
                release = { part -> events.add("release:$part") }
            )
        } catch (e: IllegalStateException) {
            thrown = e
        }
        assertNotNull("the failure reached the caller", thrown)
        assertEquals(
            listOf("draw0", "emit0", "release:part0", "draw1", "emit1", "release:part1"),
            events
        )
    }
}
