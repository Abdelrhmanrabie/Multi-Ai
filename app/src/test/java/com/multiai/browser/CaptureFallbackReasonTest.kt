package com.multiai.browser

import com.multiai.browser.data.settings.ExtractionMode
import com.multiai.browser.scraper.CaptureOutcome
import com.multiai.browser.scraper.CaptureRoute
import com.multiai.browser.scraper.CaptureStall
import com.multiai.browser.scraper.DataLayerBudget
import com.multiai.browser.scraper.PageDataLayer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r384: a capture that falls back to scrolling says why, at the moment it falls back.
 * r385: and a read that stops making progress ends with a reason instead of waiting forever.
 *
 * The condition this file is about is `BrowserViewModel.obtainTranscript`: in "Instant provider endpoint" the capture
 * tries the page's own data layer, then the provider's session API, and when neither answers it continues as a
 * scroll capture (`CaptureRoute.plan(ENDPOINT_ONLY)`). The fallback itself is r315's decision and stays. What was
 * wrong is that the reason went only to `DiagnosticRecorder`, which drops every line unless the person started it,
 * and to nothing on screen - so the app knew the answer and told nobody.
 *
 * r385 added the ending his diagnostic file showed: the attempt starts and nothing comes back. That ending is a
 * stall, it is decided by silence rather than by a budget on the read, and it leaves a status word, a sentence, and
 * a line in the ledger.
 *
 * Four rules are pinned here, each in the pure function that carries it:
 *
 * 1. Every status this build can produce has its own reason, and the fallback sentence names it.
 * 2. A skip is not the page saying nothing. `skipped:<reason>` is this build declining to start a read, and it used
 *    to reach the screen as "the page did not answer the read at all".
 * 3. The retry fires on a failure the page reported, and on nothing else.
 * 4. Silence ends a read; a read that is progressing is never cut, however long it runs.
 */
class CaptureFallbackReasonTest {

    private fun statusOf(payload: String): String = JSONObject().apply {
        put("done", true)
        put("ok", true)
        put("error", "")
        put("status", 200)
        put("payloadLength", payload.length)
        put("payload", payload)
    }.toString()

    // ── the sentence the person reads when the fallback starts ────────────────────────────────────

    @Test
    fun theFallbackSentenceNamesTheReasonAndSaysTheScrollCaptureIsNowRunning() {
        assertEquals(
            "The instant read of this Gemini chat did not answer: this build could not start the read on the " +
                "page (no_at_token). Continuing as a scroll capture, and this attempt is recorded in the " +
                "capture log.",
            CaptureOutcome.fallbackMessage("Gemini", "skipped:no_at_token")
        )
    }

    @Test
    fun everyStatusThisBuildKnowsGetsItsOwnReason() {
        val statuses = listOf(
            "skipped:no_conversation_id",
            "skipped:no_at_token",
            "skipped:no_usable_token",
            "skipped:host",
            "payload_too_large:31000000",
            "empty_payload",
            "not_finished",
            "no_status",
            "unreadable_status",
            "error:http 400",
            "stalled_silent:24000",
            "stalled_idle:20000",
            "something_new"
        )
        val sentences = statuses.map { CaptureOutcome.fallbackMessage("Gemini", it) }
        assertEquals(
            "each status must be told apart in the sentence, not folded into one",
            statuses.size,
            sentences.toSet().size
        )
        for (sentence in sentences) {
            assertTrue("the sentence must say what is happening next", sentence.contains("Continuing as a scroll capture"))
            assertFalse("a fallback is not a clock", sentence.contains("timed out"))
        }
    }

    @Test
    fun aSkipIsNotReportedAsThePageSayingNothing() {
        val sentence = CaptureOutcome.reasonForStatus(
            providerLabel = "Gemini",
            status = "skipped:no_at_token",
            scrollRan = false,
            scrollMessageCount = 0
        )
        assertEquals(
            "The Gemini page has no instant read this build can start (no_at_token), so nothing was read.",
            sentence
        )
        assertFalse(sentence.contains("did not answer the read at all"))
    }

    // ── the retry ────────────────────────────────────────────────────────────────────────────────

    @Test
    fun onlyAFailureThePageReportedIsRetried() {
        assertTrue(DataLayerBudget.retryAfterFailure("error:http 400"))
        assertTrue(DataLayerBudget.retryAfterFailure("error:fetch_failed"))
        assertFalse("an empty payload is an answer, not a failure", DataLayerBudget.retryAfterFailure("empty_payload"))
        assertFalse(DataLayerBudget.retryAfterFailure("not_finished"))
        assertFalse(DataLayerBudget.retryAfterFailure("no_status"))
        assertFalse(
            "a skip is this build declining to start, and restarting it would skip again",
            DataLayerBudget.retryAfterFailure("skipped:no_at_token")
        )
        assertFalse(DataLayerBudget.retryAfterFailure("payload_too_large:31000000"))
    }

    // ── the stall rule ───────────────────────────────────────────────────────────────────────────

    @Test
    fun aReadThatIsProgressingIsNeverCutAndAQuietOneIs() {
        // An hour of a request in flight is progress, and nothing here may end it.
        assertEquals(CaptureStall.Stop.NONE, CaptureStall.evaluate(CaptureOutcome.Wait.IN_FLIGHT, 3_600_000L))
        assertEquals(CaptureStall.Stop.NONE, CaptureStall.evaluate(CaptureOutcome.Wait.SILENT, 19_999L))
        assertEquals(CaptureStall.Stop.SILENT, CaptureStall.evaluate(CaptureOutcome.Wait.SILENT, 20_000L))
        assertEquals(CaptureStall.Stop.NONE, CaptureStall.evaluate(CaptureOutcome.Wait.IDLE, 19_999L))
        assertEquals(CaptureStall.Stop.IDLE, CaptureStall.evaluate(CaptureOutcome.Wait.IDLE, 20_000L))
    }

    @Test
    fun aStallLeavesAStatusWordTheSentenceAndTheLedgerCanBothUse() {
        assertEquals("stalled_silent:24000", CaptureStall.statusWord(CaptureStall.Stop.SILENT, 24_000L))
        assertEquals("stalled_idle:20000", CaptureStall.statusWord(CaptureStall.Stop.IDLE, 20_000L))
        assertEquals("", CaptureStall.statusWord(CaptureStall.Stop.NONE, 0L))
        assertTrue(CaptureOutcome.fallbackMessage("Gemini", "stalled_silent:24000").contains("24 seconds"))
        assertTrue(
            CaptureOutcome.reasonForStatus(
                providerLabel = "Gemini",
                status = "stalled_idle:20000",
                scrollRan = false,
                scrollMessageCount = 0
            ).contains("20 seconds")
        )
    }

    @Test
    fun theLedgerIsToldWhatTheReadWasWaitingOn() {
        assertEquals("page_status", CaptureOutcome.waitingOn("stalled_silent:20000"))
        assertEquals("page_status", CaptureOutcome.waitingOn("stalled_idle:20000"))
        assertEquals("data_layer_start", CaptureOutcome.waitingOn("skipped:no_at_token"))
        assertEquals("page_answer", CaptureOutcome.waitingOn("empty_payload"))
        assertEquals("page_answer", CaptureOutcome.waitingOn("page_data"))
    }

    // ── the Gemini shape ─────────────────────────────────────────────────────────────────────────

    @Test
    fun aPayloadThatChangedShapeNamesTheStepThatDidNotMatch() {
        assertEquals("root_not_array", PageDataLayer.describeGeminiShape("not json at all"))
        assertEquals("turns_not_array", PageDataLayer.describeGeminiShape("[1,2,3]"))
        assertEquals("no_turns", PageDataLayer.describeGeminiShape("[[ ]]"))
        assertEquals("no_readable_turns", PageDataLayer.describeGeminiShape("[[[null,null,[]]]]"))
        assertEquals("ok:1", PageDataLayer.describeGeminiShape("[[[null,null,[[\"hello\"]]]]]"))
    }

    @Test
    fun anEmptyGeminiPayloadCarriesTheShapeIntoTheStatusTheFallbackNames() {
        val status = PageDataLayer.describeStatusFor("gemini", statusOf("[[ ]]"))
        assertEquals("empty_payload shape=no_turns", status)
        assertTrue(CaptureOutcome.fallbackMessage("Gemini", status).contains("held no messages"))
    }

    @Test
    fun anotherProvidersEmptyPayloadIsLeftAlone() {
        assertEquals("empty_payload", PageDataLayer.describeStatusFor("deepseek", statusOf("[[ ]]")))
    }

    @Test
    fun aStatusThatIsNotAnEmptyPayloadIsNotDecorated() {
        val failed = JSONObject().apply {
            put("done", true)
            put("ok", false)
            put("error", "http_400")
            put("status", 400)
        }.toString()
        assertEquals("error:http_400 (http 400)", PageDataLayer.describeStatusFor("gemini", failed))
    }

    @Test
    fun aSkipIsAVocabularyOfItsOwn() {
        assertEquals("skipped:no_at_token", PageDataLayer.describeSkip("no_at_token"))
        assertEquals("skipped:unknown", PageDataLayer.describeSkip("  "))
        assertTrue(PageDataLayer.describeSkip("host").startsWith(PageDataLayer.SKIP_PREFIX))
    }

    @Test
    fun theLedgerNamesTheModeApartFromTheRoute() {
        // `Plan.captureMode` says "fell back to scroll" even on a press that never fell back, because it is what the
        // scroll capture would write into a file's header. The ledger needs the mode the app was actually in.
        assertEquals("endpoint_only", CaptureRoute.modeName(ExtractionMode.ENDPOINT_ONLY))
        assertEquals("manual_scroll", CaptureRoute.modeName(ExtractionMode.MANUAL_SCROLL))
        assertTrue(CaptureRoute.plan(ExtractionMode.ENDPOINT_ONLY).captureMode.contains("fell back"))
    }
}
