package com.multiai.browser

import com.multiai.browser.data.settings.ExtractionMode
import com.multiai.browser.scraper.CaptureOutcome
import com.multiai.browser.scraper.CaptureRoute
import com.multiai.browser.scraper.DataLayerBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r358: the sentences a capture that produced nothing is allowed to say, and the two rules that were only
 * comments before.
 *
 * Each of these would have failed before r358: every zero-transcript outcome reached the screen as the same
 * "did not finish loading within 3 minutes" sentence, a status that could not be read counted as finished, and
 * scroll mode's exclusion from the data layer was a comment in one function rather than a function.
 *
 * r364 changes one thing in this file: the branch that said "timed out" is gone, because nothing times out any
 * more. The tests that pinned it as a distinct sentence are now tests that pin its absence - the sentence for a
 * read that produced nothing and has no cause to name must not claim a clock did it.
 */
class CaptureOutcomeTest {

    @Test
    fun anEmptyEndpointReadSaysItHeldNoMessages() {
        val empty = CaptureOutcome.reasonFor(
            providerLabel = "Gemini",
            endpointAnswered = true,
            endpointMessageCount = 0,
            scrollRan = false,
            scrollMessageCount = 0
        )
        assertEquals("The Gemini endpoint read answered, and it held no messages. Nothing was saved.", empty)
        // r364: and it does not borrow the word the old timeout branch used.
        assertFalse(empty.contains("timed out"))
    }

    @Test
    fun aReadWithNoCauseToNameSaysSoInsteadOfBlamingAClock() {
        // The case the old "timed out" branch used to swallow: nothing described happened.
        val sentence = CaptureOutcome.reasonFor(
            providerLabel = "Gemini",
            endpointAnswered = false,
            endpointMessageCount = 0,
            scrollRan = false,
            scrollMessageCount = 0
        )
        assertTrue(sentence, sentence.contains("did not say why"))
        assertFalse(sentence, sentence.contains("timed out"))
        // And it is a different sentence from the empty-endpoint one, so the person can tell the two apart.
        assertTrue(
            sentence != CaptureOutcome.reasonFor(
                providerLabel = "Gemini",
                endpointAnswered = true,
                endpointMessageCount = 0,
                scrollRan = false,
                scrollMessageCount = 0
            )
        )
    }

    @Test
    fun anUnansweredEndpointFollowedByAnEmptyScrollSaysTheScrollReadNothing() {
        val sentence = CaptureOutcome.reasonFor(
            providerLabel = "Gemini",
            endpointAnswered = false,
            endpointMessageCount = 0,
            scrollRan = true,
            scrollMessageCount = 0
        )
        assertEquals(DataLayerBudget.emptyScrollMessage("Gemini"), sentence)
    }

    @Test
    fun anEmptyEndpointFollowedByAnEmptyScrollSaysBothWereEmpty() {
        assertEquals(
            "The Gemini endpoint read answered, and it held no messages. The scroll capture read nothing " +
                "either, so nothing was saved.",
            CaptureOutcome.reasonFor(
                providerLabel = "Gemini",
                endpointAnswered = true,
                endpointMessageCount = 0,
                scrollRan = true,
                scrollMessageCount = 0
            )
        )
    }

    @Test
    fun aScrollThatReadNothingSaysSoOnItsOwn() {
        assertEquals(
            DataLayerBudget.emptyScrollMessage("Claude"),
            CaptureOutcome.reasonFor(
                providerLabel = "Claude",
                endpointAnswered = false,
                endpointMessageCount = 0,
                scrollRan = true,
                scrollMessageCount = 0
            )
        )
    }

    @Test
    fun scrollModeMayNotReadTheProvidersOwnData() {
        // r315's rule, as a function instead of a comment.
        val scroll = CaptureRoute.plan(ExtractionMode.MANUAL_SCROLL)
        assertFalse(CaptureOutcome.mayReadDataLayer(scroll))
        val endpoint = CaptureRoute.plan(ExtractionMode.ENDPOINT_ONLY)
        assertTrue(CaptureOutcome.mayReadDataLayer(endpoint))
        // And the plan itself still says what it said in r315.
        assertFalse(scroll.endpointFirst)
        assertEquals(CaptureRoute.MODE_MANUAL_SCROLL, scroll.captureMode)
    }

    @Test
    fun aStatusThatCouldNotBeReadIsNotAFinishedRead() {
        // The old check was `status?.optBoolean("done") ?: true`: a null evaluate read as done, returned a
        // null payload, and the caller called it a timeout it never had.
        assertFalse(CaptureOutcome.isFinished(null))
        assertFalse(CaptureOutcome.isFinished(""))
        assertFalse(CaptureOutcome.isFinished("null"))
        assertFalse(CaptureOutcome.isFinished("not json"))
        assertFalse(CaptureOutcome.isFinished("{\"done\":false}"))
        assertTrue(CaptureOutcome.isFinished("{\"done\":true}"))
        // A page that answers without the field has not said it is done.
        assertFalse(CaptureOutcome.isFinished("{\"inFlight\":true}"))
    }
}
