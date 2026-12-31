package com.multiai.browser

import com.multiai.browser.scraper.CaptureOutcome
import com.multiai.browser.scraper.DataLayerBudget
import com.multiai.browser.scraper.PageDataLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r359: the sweep of the same class of failure - a capture that says "nothing" while the real cause is a payload
 * over the cap, an empty payload, a read that never finished, an unreadable answer, or an error the page itself
 * reported.
 *
 * `PageDataLayer.describeStatus` always knew the difference. None of it reached the screen. Each test here is one
 * of those verdicts becoming a sentence.
 */
class CaptureOutcomeStatusTest {

    private fun sentence(status: String, scrollRan: Boolean = false, scrollCount: Int = 0) =
        CaptureOutcome.reasonForStatus(
            providerLabel = "Gemini",
            status = status,
            scrollRan = scrollRan,
            scrollMessageCount = scrollCount
        )

    @Test
    fun thePayloadCapIsTheOneR386SaidItWas() {
        // r344's report said 8 M -> 24 M, and the constant still read 8 M until that round. r386 raised it to 32 M
        // because paging made "one payload" mean one page: the ceiling is a refusal threshold for a pathological
        // response, not a size limit on a real conversation. It stops there rather than doubling because the peak
        // for a single un-paged payload is about three copies of the text at two bytes a character.
        assertEquals(32_000_000, PageDataLayer.MAX_PAYLOAD_CHARS)
    }

    @Test
    fun aPayloadOverTheCapSaysHowLargeItIsAndWhatToDo() {
        val sentence = sentence("payload_too_large:31000000")
        assertEquals(
            "The Gemini conversation is 31000000 characters, and this build reads up to " +
                PageDataLayer.MAX_PAYLOAD_CHARS + ". The endpoint " +
                "read was discarded rather than half-parsed: use scroll mode for this conversation, or split it.",
            sentence
        )
        assertTrue(sentence.contains("scroll mode"))
        assertFalse(sentence.contains("no messages"))
    }

    @Test
    fun anEmptyPayloadSaysTheReadAnsweredAndHeldNothing() {
        assertEquals(
            "The Gemini endpoint read answered, and it held no messages. Nothing was saved.",
            sentence("empty_payload")
        )
    }

    @Test
    fun aReadThatNeverFinishedSaysThatRatherThanCallingItEmpty() {
        assertTrue(sentence("not_finished").contains("never reported its own read as finished"))
        assertTrue(sentence("no_status").contains("did not answer the read at all"))
        assertTrue(sentence("unreadable_status").contains("cannot parse"))
    }

    @Test
    fun anErrorThePageReportedIsQuoted() {
        assertEquals(
            "The Gemini page reported its own read failed (http 429), so nothing was read.",
            sentence("error:http 429")
        )
    }

    @Test
    fun noneOfTheVerdictsBlamesAClockAnyMore() {
        // r364 removed the timeout, so no status may still reach the screen as "timed out". Each of the six
        // verdicts this build knows, plus the unknown one, is checked against the word that used to stand in
        // for all of them.
        for (status in listOf(
            "payload_too_large:25000000",
            "empty_payload",
            "not_finished",
            "no_status",
            "unreadable_status",
            "error:http 429",
            "something_new"
        )) {
            assertFalse(status, sentence(status).contains("timed out"))
        }
    }

    @Test
    fun anEmptyScrollIsAddedBesideWhateverTheEndpointSaid() {
        val sentence = sentence("payload_too_large:25000000", scrollRan = true, scrollCount = 0)
        assertTrue("it must state the cap this build actually uses",
            sentence.contains("up to " + PageDataLayer.MAX_PAYLOAD_CHARS))
        assertTrue(sentence.contains(DataLayerBudget.emptyScrollMessage("Gemini")))
    }

    @Test
    fun anUnknownVerdictFallsBackToTheEarlierRuleInsteadOfInventingOne() {
        // A status this build has never seen must not be dressed up as one of the six it knows.
        val sentence = sentence("something_new")
        assertFalse(sentence.contains("payload"))
    }
}
