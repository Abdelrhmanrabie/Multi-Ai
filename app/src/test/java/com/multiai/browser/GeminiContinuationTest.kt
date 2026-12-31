package com.multiai.browser

import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.PageDataLayer
import com.multiai.browser.scraper.TranscriptSegment
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r386: a Gemini conversation is read page by page, and the page count is no longer what stops it.
 *
 * What is pinned here:
 *
 * 1. The cursor sits at index 1 of the response body, and anything that is not a non-blank string is not a cursor.
 * 2. The request carries the cursor in slot 2 of its `f.req` argument, and the first page still sends `null` - the
 *    request that already works on his phone is unchanged.
 * 3. The numbers: 1,000 pages is a runaway guard rather than a size limit, the run's character budget sits under the
 *    payload ceiling, and the ceiling itself is high enough that no realistic page reaches it.
 * 4. A run that stops before the provider says it is done writes a file that says so, with the page count.
 */
class GeminiContinuationTest {

    private fun message(text: String, role: String = "user") = ExtractedMessage(
        role = role,
        segments = listOf(TranscriptSegment(type = "text", language = "", content = text))
    )

    // ── the cursor ───────────────────────────────────────────────────────────────────────────────

    @Test
    fun theCursorIsTheStringAtPayloadIndexOneOfAPageBody() {
        assertEquals("CURSOR-1", PageDataLayer.geminiCursor("""[["turn"],"CURSOR-1"]"""))
        assertEquals("CURSOR-1", PageDataLayer.geminiCursor("""[["turn"],"CURSOR-1",null]"""))
    }

    @Test
    fun theCursorIsFoundInTheShapeThePageScriptActuallyHandsOver() {
        // r387: this is the bug his seven-month capture found. The page script hands over `JSON.stringify(collected)`
        // - an array whose first element is a **string** holding the frame body - and r386 read index 1 of that
        // outer array. For the ordinary one-frame response index 1 does not exist, so every capture concluded "no
        // cursor" and therefore "complete".
        val oneFrame = JSONArray().put("""[["turn"],"CURSOR-1"]""").toString()
        assertEquals("CURSOR-1", PageDataLayer.geminiCursor(oneFrame))

        // Several frames: the deepest page's cursor wins, because frames arrive newest first.
        val threeFrames = JSONArray()
            .put("""[["newest"],"CURSOR-A"]""")
            .put("""[["older"],"CURSOR-B"]""")
            .put("""[["oldest"],null]""")
            .toString()
        assertEquals("CURSOR-B", PageDataLayer.geminiCursor(threeFrames))
    }

    @Test
    fun nothingElseIsTreatedAsACursor() {
        // Absent, empty, blank, a number and a non-JSON body all mean "no next page" - sending any of them as a
        // cursor would be a request built from a value the server never gave us.
        assertNull(PageDataLayer.geminiCursor("""[["turn"]]"""))
        assertNull(PageDataLayer.geminiCursor("""[["turn"],""]"""))
        assertNull(PageDataLayer.geminiCursor("""[["turn"],"   "]"""))
        assertNull(PageDataLayer.geminiCursor("""[["turn"],42]"""))
        assertNull(PageDataLayer.geminiCursor("""[["turn"],{"a":1}]"""))
        assertNull(PageDataLayer.geminiCursor("not json at all"))
        assertNull(PageDataLayer.geminiCursor(JSONArray().put("""[["turn"]]""").toString()))
    }

    // ── completeness is not concluded from an absence ───────────────────────────────────────────

    @Test
    fun theBudgetCountsTheTextThatIsKeptRatherThanThePayloadItCameIn() {
        // r388: a raw Gemini payload is roughly twenty times the text it carries. Counting the payload made a
        // 31,000,000-character budget stop his conversation after a fifth of it; counting the kept text makes the
        // number mean what a person reads in the file.
        val messages = listOf(
            message("1234567890"),
            message("12345", role = "assistant")
        )
        assertEquals(15, PageDataLayer.transcriptChars(messages))
        assertEquals(0, PageDataLayer.transcriptChars(emptyList()))
    }

    @Test
    fun aFullPageWithNoCursorIsNotCalledComplete() {
        // His capture: exactly 200 messages, no cursor. Truncation and completeness are indistinguishable there, so
        // the app says it cannot tell instead of claiming the conversation was whole.
        assertEquals(
            PageDataLayer.GeminiEnding.UNVERIFIED,
            PageDataLayer.geminiEnding(PageDataLayer.GEMINI_PAGE_MESSAGES, hasCursor = false)
        )
        assertEquals(
            PageDataLayer.GeminiEnding.UNVERIFIED,
            PageDataLayer.geminiEnding(PageDataLayer.GEMINI_PAGE_MESSAGES + 2, hasCursor = false)
        )
        // A page that is not full had room for more and got nothing: that is the provider saying there is no more.
        assertEquals(
            PageDataLayer.GeminiEnding.COMPLETE,
            PageDataLayer.geminiEnding(PageDataLayer.GEMINI_PAGE_MESSAGES - 2, hasCursor = false)
        )
        // A cursor always means there is more, whatever the page held.
        assertEquals(
            PageDataLayer.GeminiEnding.CONTINUE,
            PageDataLayer.geminiEnding(PageDataLayer.GEMINI_PAGE_MESSAGES, hasCursor = true)
        )
    }

    @Test
    fun anUnverifiedEndSaysSoWithoutClaimingEitherWay() {
        val note = PageDataLayer.geminiStopNote("Gemini", 1, 200, PageDataLayer.GEMINI_STOP_UNVERIFIED_END)
        assertNotNull(note)
        assertTrue(note!!.contains("may be incomplete"))
        assertTrue(note.contains("exactly one full page"))
        assertTrue(note.contains("does not claim it is complete"))
        assertFalse("it must not call itself a plain partial capture", note.contains("This is a partial capture"))
        assertTrue(PageDataLayer.geminiStopReason(PageDataLayer.GEMINI_STOP_UNVERIFIED_END).contains("could not confirm"))
    }

    @Test
    fun theShapeLineNamesTheSlotsWithoutPrintingThem() {
        // What one line of his diagnostic log needs to answer "where is the cursor": the shape, never the text.
        val oneFrame = JSONArray().put("""[["turn"],"CURSOR-1"]""").toString()
        assertEquals("pages=1,turns=1,idx1=string", PageDataLayer.geminiPayloadShape(oneFrame))
        val noCursor = JSONArray().put("""[["turn"]]""").toString()
        assertEquals("pages=1,turns=1,idx1=absent", PageDataLayer.geminiPayloadShape(noCursor))
        assertEquals("root_not_array", PageDataLayer.geminiPayloadShape("not json"))
    }

    // ── the request ─────────────────────────────────────────────────────────────────────────────

    @Test
    fun aContinuationPageSendsTheCursorInSlotTwo() {
        val script = PageDataLayer.buildReadScript("gemini", null, "CURSOR-1")
        assertTrue(
            "the cursor must be the value the page script sends",
            script.contains("var GEMINI_CURSOR = \"CURSOR-1\";")
        )
        assertTrue(
            "and it must sit in slot 2 of the f.req argument",
            script.contains("[cid, 1000, GEMINI_CURSOR, 1, [1], [4], null, 1]")
        )
    }

    @Test
    fun theFirstPageIsStillTheRequestThatWorksToday() {
        val script = PageDataLayer.buildReadScript("gemini")
        assertTrue(script.contains("var GEMINI_CURSOR = null;"))
        assertTrue(script.contains("[cid, 1000, GEMINI_CURSOR, 1, [1], [4], null, 1]"))
        // The rest of the argument list is untouched: this is the request that already returns 200 messages.
        assertFalse(script.contains("[cid, 1000, GEMINI_CURSOR, 1, [0]"))
    }

    // ── the numbers ─────────────────────────────────────────────────────────────────────────────

    @Test
    fun thePageGuardIsARunawayGuardRatherThanASizeLimit() {
        // 1,000 pages of 100 turns is 100,000 turns. Reaching it means the cursor is not advancing, not that a
        // conversation was large - his seven-month chat is two orders of magnitude short of it.
        assertEquals(1_000, PageDataLayer.GEMINI_MAX_PAGES)
        assertEquals(32_000_000, PageDataLayer.MAX_PAYLOAD_CHARS)
        // r388: the budget is in transcript text, not in raw payload - the measure a person can reason about, and
        // the one that governs the memory the accumulated messages take.
        // r389: 100,000,000 at his request, safe only because the writing streams. Asserted on the value so a
        // silent move of it fails here rather than in his capture.
        assertEquals(100_000_000, PageDataLayer.GEMINI_MAX_TRANSCRIPT_CHARS)
        assertTrue(
            "the budget must be far larger than one page's text, or a page would stop a run by itself",
            PageDataLayer.GEMINI_MAX_TRANSCRIPT_CHARS > 100 * 10_000
        )
        // A page is 100 turns. Even at 10,000 characters a turn - a page of long code answers - it is a twentieth of
        // the ceiling, so the ceiling cannot be what stops a page.
        assertTrue(PageDataLayer.MAX_PAYLOAD_CHARS / 10 > 100 * 10_000)
    }

    // ── the ending, and what the file says ──────────────────────────────────────────────────────

    @Test
    fun aRunThatReachedTheEndsCursorIsNotPartial() {
        // The provider's own response carried no cursor, which is proof there is no older history. This is the only
        // ending that may leave the file without a note, and it is the only one that is evidence rather than a limit.
        assertNull(PageDataLayer.geminiStopNote("Gemini", 6, 1_200, PageDataLayer.GEMINI_STOP_END))
    }

    @Test
    fun everyOtherEndingSaysWhatWasSavedAndWhatIsMissing() {
        val pageCap = PageDataLayer.geminiStopNote(
            "Gemini", 1_000, 200_000, PageDataLayer.GEMINI_STOP_PAGE_CAP
        )
        assertNotNull(pageCap)
        assertTrue("it must say it is partial", pageCap!!.contains("This is a partial capture"))
        assertTrue("how many pages", pageCap.contains("1000 pages"))
        assertTrue("how many messages", pageCap.contains("200000 messages"))
        assertTrue("which end is missing", pageCap.contains("The older turns are not in this file"))
        assertTrue("and why, in words", pageCap.contains("guard of 1000 pages"))
        assertFalse("never a raw status token", pageCap.contains("page_cap"))

        val charCap = PageDataLayer.geminiStopNote("Gemini", 12, 1_190, PageDataLayer.GEMINI_STOP_CHAR_CAP)
        assertTrue(charCap!!.contains("12 pages"))
        // The note quotes the live budget, so asserting the literal number made this test fail every time the
        // number moved. It asserts the behaviour instead: whatever the budget is, the note says it.
        assertTrue(charCap.contains(PageDataLayer.GEMINI_MAX_TRANSCRIPT_CHARS.toString() + " characters"))
        assertFalse(charCap.contains("char_cap"))

        val cancelled = PageDataLayer.geminiStopNote("Gemini", 3, 300, PageDataLayer.GEMINI_STOP_CANCELLED)
        assertTrue(cancelled!!.contains("you stopped it"))

        val repeated = PageDataLayer.geminiStopNote("Gemini", 3, 300, PageDataLayer.GEMINI_STOP_REPEATED_CURSOR)
        assertTrue(repeated!!.contains("page marker"))

        val empty = PageDataLayer.geminiStopNote("Gemini", 3, 300, PageDataLayer.GEMINI_STOP_EMPTY_PAGE)
        assertTrue(empty!!.contains("no turns"))
    }

    @Test
    fun aFailureIsSaidInWordsRatherThanAsTheTokenTheLedgerRecords() {
        assertTrue(
            PageDataLayer.geminiStopReason("error:http_400").contains("HTTP 400")
        )
        assertTrue(
            PageDataLayer.geminiStopReason("stalled_silent:24000").contains("24 seconds")
        )
        assertTrue(
            PageDataLayer.geminiStopReason("skipped:no_at_token").contains("no_at_token")
        )
        assertTrue(
            "an unknown code is said as it is rather than dressed up",
            PageDataLayer.geminiStopReason("something_new").contains("something_new")
        )
    }

    @Test
    fun theTranscriptOfARunHoldsEveryPageAndSaysWhenItStoppedShort() {
        val pages = listOf(
            listOf(message("newest"), message("answer", role = "assistant")),
            listOf(message("older"))
        )
        val complete = PageDataLayer.buildGeminiTranscript(
            providerId = "gemini",
            providerLabel = "Gemini",
            sourceUrl = "https://gemini.google.com/app/x",
            pageTitle = "A long chat",
            timestampMs = 1_764_000_000_000L,
            pages = pages,
            stop = PageDataLayer.GEMINI_STOP_END,
            lostPages = 0,
            requestedPages = 2
        )
        assertNotNull(complete)
        assertEquals("every page's turns must be in the file", 3, complete!!.messages.size)
        assertNull("a run that reached the end is not partial", complete.partialNote)

        val stopped = PageDataLayer.buildGeminiTranscript(
            providerId = "gemini",
            providerLabel = "Gemini",
            sourceUrl = "https://gemini.google.com/app/x",
            pageTitle = "A long chat",
            timestampMs = 1_764_000_000_000L,
            pages = pages,
            stop = PageDataLayer.GEMINI_STOP_CHAR_CAP,
            lostPages = 0,
            requestedPages = 2
        )
        assertNotNull(stopped)
        assertEquals(3, stopped!!.messages.size)
        assertNotNull("a run that stopped at a budget must say so in the file", stopped.partialNote)
        assertTrue(stopped.partialNote!!.contains("2 pages"))
        assertTrue(stopped.partialNote!!.contains("3 messages"))
        assertTrue(stopped.partialNote!!.contains("The older turns are not in this file"))
        // The note is in the file's own header, above the metadata and the transcript, not only on the transcript
        // object the screen reads.
        assertTrue(
            "the note must be in the file itself",
            stopped.markdownContent.contains("This is a partial capture")
        )
    }
}
