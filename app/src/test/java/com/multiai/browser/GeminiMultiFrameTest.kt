package com.multiai.browser

import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.PageDataLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r362: the frame collection, pinned.
 *
 * r360 changed the Gemini reader from returning on the first `wrb.fr` frame to collecting every one of them, and
 * that line lives inside injected JavaScript, so nothing would have failed if it reverted - which is exactly the bug
 * that gave the phone 200 messages and the reason this round exists.
 *
 * Two kinds of test, because the bug has two halves:
 *
 * - **the payload half**, built on [GeminiPayloadFixture]: a response that carries two frames produces every turn
 *   of both, in reading order, with a turn that straddles the boundary counted once. This is what the collection is
 *   for, and it is asserted on the turns themselves, not on a count.
 * - **the script half**: the generated reader script must keep collecting and must not contain the single-frame
 *   `finishOk(..., frame[2], ...)` line that returned on the first frame. That is the assertion that goes red if the
 *   collection is reverted.
 *
 * The fixture is faithful to the shape the existing Gemini tests already parse, not to a recorded frame from a
 * phone: the exact bytes Google returns have never been recorded here, and the round report says so.
 */
class GeminiMultiFrameTest {

    private fun rolesAndTexts(messages: List<ExtractedMessage>) =
        messages.map { message -> message.role to message.segments.joinToString("\n") { it.content }.trim() }

    @Test
    fun twoFramesProduceEveryTurnOfBothInReadingOrder() {
        // The response carries the newest page first, which is what the merge rule expects.
        val newest = GeminiPayloadFixture.page(GeminiPayloadFixture.turn("newest question", "newest answer"))
        val oldest = GeminiPayloadFixture.page(GeminiPayloadFixture.turn("oldest question", "oldest answer"))

        val messages = PageDataLayer.parseGeminiPayloads(GeminiPayloadFixture.frames(newest, oldest))

        assertEquals(
            listOf(
                "user" to "oldest question",
                "assistant" to "oldest answer",
                "user" to "newest question",
                "assistant" to "newest answer"
            ),
            rolesAndTexts(messages)
        )
    }

    @Test
    fun aTurnThatStraddlesTwoFramesIsKeptOnce() {
        val older = GeminiPayloadFixture.turn("older question", "older answer")
        val boundary = GeminiPayloadFixture.turn("boundary question", "boundary answer")
        // The newer page starts with the turn the older page ended with - a server that overlaps its pages.
        val newest = GeminiPayloadFixture.page(boundary)
        val oldest = GeminiPayloadFixture.page(boundary, older)

        val messages = PageDataLayer.parseGeminiPayloads(GeminiPayloadFixture.frames(newest, oldest))

        assertEquals(
            listOf(
                "user" to "older question",
                "assistant" to "older answer",
                "user" to "boundary question",
                "assistant" to "boundary answer"
            ),
            rolesAndTexts(messages)
        )
        assertEquals(1, messages.count { it.segments.first().content == "boundary answer" })
    }

    @Test
    fun oneFrameIsTheSameReadAsAPlainPayload() {
        val page = GeminiPayloadFixture.page(
            GeminiPayloadFixture.turn("second question", "second answer"),
            GeminiPayloadFixture.turn("first question", "first answer")
        )
        // The reader always sends an array of frames now, even when there is one.
        val viaFrames = PageDataLayer.parseGeminiPayloads(GeminiPayloadFixture.frames(page))
        val viaPayload = PageDataLayer.parseGeminiPayload(page)
        assertEquals(rolesAndTexts(viaPayload), rolesAndTexts(viaFrames))
        assertEquals(4, viaFrames.size)
    }

    @Test
    fun aBarePayloadIsStillReadAsOnePage() {
        // The shape every existing Gemini test uses: a payload whose first element is the turn list, not a string.
        val page = GeminiPayloadFixture.page(GeminiPayloadFixture.turn("q", "a"))
        assertEquals(
            rolesAndTexts(PageDataLayer.parseGeminiPayload(page)),
            rolesAndTexts(PageDataLayer.parseGeminiPayloads(page))
        )
    }

    @Test
    fun theReaderScriptCollectsEveryFrameAndNoLongerReturnsOnTheFirst() {
        val script = PageDataLayer.buildReadScript("gemini")
        // The collection exists and every matching frame goes into it.
        assertTrue(script, script.contains("var collected = [];"))
        assertTrue(script, script.contains("collected.push(frame[2]);"))
        // What is handed over is the collection, not one frame.
        assertTrue(
            script,
            script.contains("finishOk('gemini_batchexecute_hNvQHb', JSON.stringify(collected), 200)")
        )
        // The line that returned on the first frame is gone. If the collection is reverted, this fails.
        assertFalse(script, script.contains("finishOk('gemini_batchexecute_hNvQHb', frame[2], 200)"))
    }

    @Test
    fun aResponseWithNoMatchingFrameStillFails() {
        val script = PageDataLayer.buildReadScript("gemini")
        // Collecting changed nothing about the empty case: no frame means a failure, not an empty success.
        assertTrue(script, script.contains("if (collected.length)"))
        assertTrue(script, script.contains("finishFail('rpc_frame_missing')"))
    }
}
