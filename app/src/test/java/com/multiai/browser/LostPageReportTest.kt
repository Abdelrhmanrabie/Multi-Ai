package com.multiai.browser

import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.PageDataLayer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r375: a page the read could not parse is named, in the file, instead of dropped.
 *
 * The parent's question was what endpoint mode does when a conversation is bigger than the payload cap. It does not
 * reach a cap: a Gemini read arrives as several frames, each frame is parsed on its own, and no frame is length
 * checked. What it did do is drop a frame it could not read and write the capture as the whole conversation - the
 * larger the chat, the likelier one frame is the odd one. This round counts the pages and writes the loss into the
 * file.
 *
 * The tests below are in three groups: the count itself ([PageDataLayer.readGeminiPages]), the sentence by value
 * ([PageDataLayer.lostPagesNote]), and the file the person keeps, produced by the real writer through
 * [PageDataLayer.parseStatus] - not by a copy of its output.
 */
class LostPageReportTest {

    private val timestamp = 1_700_000_000_000L

    private fun status(payload: String) = JSONObject().apply {
        put("done", true)
        put("ok", true)
        put("provider", "gemini")
        put("source", "gemini_batchexecute")
        put("error", "")
        put("status", 200)
        put("payloadLength", payload.length)
        put("payload", payload)
    }.toString()

    private fun readGemini(payload: String) = PageDataLayer.parseStatus(
        status(payload),
        "gemini",
        "Gemini",
        "https://gemini.google.com/app/c_abc123",
        "Gemini",
        timestamp
    )

    private fun rolesAndTexts(messages: List<ExtractedMessage>) =
        messages.map { message -> message.role to message.segments.joinToString("\n") { it.content }.trim() }

    private fun page(userText: String, assistantText: String) =
        GeminiPayloadFixture.page(GeminiPayloadFixture.turn(userText, assistantText))

    // ── the count ──────────────────────────────────────────────────────────────────────────────────

    @Test
    fun aFrameThatCarriesNoTurnIsCountedAsAPageLost() {
        val good = page("how do I get paid?", "By bank transfer.")
        // A frame the reader does not recognise: it is not JSON at all, so parseGeminiPayload yields nothing.
        val read = PageDataLayer.readGeminiPages(GeminiPayloadFixture.frames(good, "not a page at all"))

        assertEquals(2, read.requested)
        assertEquals(1, read.parsed)
        assertEquals(1, read.lostPages)
        assertTrue(read.isPartial)
        // The turn the readable page carried is still there: the loss is reported, not thrown away.
        assertEquals(
            listOf("user" to "how do I get paid?", "assistant" to "By bank transfer."),
            rolesAndTexts(read.messages)
        )
    }

    @Test
    fun aFrameInTheWrongShapeIsAlsoAPageLost() {
        val good = page("q", "a")
        // JSON, but not a turn list: root[0] is absent, so the reader finds no turns in it.
        val read = PageDataLayer.readGeminiPages(GeminiPayloadFixture.frames(good, "[]"))

        assertEquals(2, read.requested)
        assertEquals(1, read.parsed)
        assertEquals(1, read.lostPages)
    }

    @Test
    fun aBlankFrameCarriesNothingAndIsNotAPageLost() {
        val good = page("q", "a")
        // A frame with no content is not a page that was lost; the reader skipped blanks before this round too.
        val read = PageDataLayer.readGeminiPages(GeminiPayloadFixture.frames(good, ""))

        assertEquals(1, read.requested)
        assertEquals(1, read.parsed)
        assertEquals(0, read.lostPages)
        assertFalse(read.isPartial)
    }

    @Test
    fun aCleanMultiFrameReadLosesNothing() {
        val newest = page("newest question", "newest answer")
        val oldest = page("oldest question", "oldest answer")
        val read = PageDataLayer.readGeminiPages(GeminiPayloadFixture.frames(newest, oldest))

        assertEquals(2, read.requested)
        assertEquals(2, read.parsed)
        assertEquals(0, read.lostPages)
        assertFalse(read.isPartial)
        assertEquals(
            listOf(
                "user" to "oldest question",
                "assistant" to "oldest answer",
                "user" to "newest question",
                "assistant" to "newest answer"
            ),
            rolesAndTexts(read.messages)
        )
    }

    @Test
    fun aBarePayloadIsOnePageAndOnePageThatParsesIsNotPartial() {
        val read = PageDataLayer.readGeminiPages(page("q", "a"))
        assertEquals(1, read.requested)
        assertEquals(1, read.parsed)
        assertFalse(read.isPartial)
        assertEquals(2, read.messages.size)
    }

    @Test
    fun aReadThatParsesNothingStillSavesNothing() {
        // The count says the one page was lost, but the caller keeps its old behaviour: no turns, no file. This
        // round reports a partial read; it does not turn a total failure into a saved transcript.
        assertTrue(PageDataLayer.readGeminiPages("not json at all").isPartial)
        assertNull(readGemini("not json at all"))
    }

    // ── the sentence ──────────────────────────────────────────────────────────────────────────────

    @Test
    fun theNoteNamesTheNumberTheTotalAndTheProvider() {
        assertEquals(
            "1 of 2 pages of this Gemini conversation could not be read, so turns may be missing from this file.",
            PageDataLayer.lostPagesNote("Gemini", 1, 2)
        )
    }

    // ── the file ──────────────────────────────────────────────────────────────────────────────────

    @Test
    fun theSavedFileSaysAPageCouldNotBeRead() {
        val good = page("how do I get paid?", "By bank transfer.")
        val transcript = readGemini(GeminiPayloadFixture.frames(good, "not a page at all"))

        assertEquals(2, transcript!!.messages.size)
        val markdown = transcript.markdownContent
        val noteLine = "> **Note:** 1 of 2 pages of this Gemini conversation could not be read, " +
            "so turns may be missing from this file."
        assertTrue("the file must carry the note", markdown.contains(noteLine))
        // It sits above the header facts, where the person reads them, not buried under the turns.
        assertTrue(
            "the note must come before the header facts",
            markdown.indexOf(noteLine) < markdown.indexOf("- **Provider**: Gemini")
        )
        assertTrue(markdown.contains("how do I get paid?"))
        assertTrue(markdown.contains("By bank transfer."))
    }

    @Test
    fun aFileFromACleanReadCarriesNoLostPageNote() {
        val newest = page("newest question", "newest answer")
        val oldest = page("oldest question", "oldest answer")
        val transcript = readGemini(GeminiPayloadFixture.frames(newest, oldest))

        assertEquals(4, transcript!!.messages.size)
        assertFalse(
            "a complete read must not claim a page was lost",
            transcript.markdownContent.contains("could not be read")
        )
    }
}
