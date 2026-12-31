package com.multiai.browser

import com.multiai.browser.scraper.DataLayerBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r344 wrote this file to pin a deadline that walked forward on progress. r364 removes the deadline, so the file
 * now pins the opposite: that no clock can end a read, and that the only two exits are the page's own answer and the
 * person's cancel.
 *
 * The old tests here were about the arithmetic of a moving deadline (3.8 s becoming 7.8 s becoming 30 s). They are
 * gone with it. What replaces them takes the elapsed time as an input on purpose, so "the clock is ignored" is a
 * thing a test asserts rather than a thing a reader believes.
 */
class DataLayerBudgetTest {

    @Test
    fun noAmountOfElapsedTimeEndsARead() {
        assertFalse(DataLayerBudget.shouldStop(done = false, cancelled = false, elapsedMs = 0L))
        assertFalse(DataLayerBudget.shouldStop(done = false, cancelled = false, elapsedMs = 3_800L))
        assertFalse(DataLayerBudget.shouldStop(done = false, cancelled = false, elapsedMs = 180_000L))
        assertFalse(DataLayerBudget.shouldStop(done = false, cancelled = false, elapsedMs = Long.MAX_VALUE))
    }

    @Test
    fun theTwoExitsAreThePageAnsweringAndThePersonCancelling() {
        assertTrue(DataLayerBudget.shouldStop(done = true, cancelled = false, elapsedMs = 0L))
        assertTrue(DataLayerBudget.shouldStop(done = false, cancelled = true, elapsedMs = 0L))
        // Either one is enough, and neither needs time to pass.
        assertTrue(DataLayerBudget.shouldStop(done = true, cancelled = true, elapsedMs = 0L))
    }

    @Test
    fun thePollCadenceAndTheRetryAreTheOnlyNumbersLeft() {
        // 250 ms is the cadence the tiers already used; it is a poll interval, not a deadline.
        assertEquals(250L, DataLayerBudget.POLL_INTERVAL_MS)
        // One attempt plus one retry, and the retry fires on a failure the page reported, not on a wait.
        assertEquals(2, DataLayerBudget.MAX_ATTEMPTS)
    }

    @Test
    fun cancellingBeforeAnAnswerSaysNothingWasRead() {
        assertEquals(
            "Cancelled the Gemini read before it answered, so nothing was read and nothing was saved.",
            DataLayerBudget.cancelMessage("Gemini", pageAnswered = false)
        )
    }

    @Test
    fun cancellingAfterAnAnswerSaysTheTranscriptWasNotBuilt() {
        assertEquals(
            "Cancelled the Gemini read after the page answered. The transcript was not built, so nothing was saved.",
            DataLayerBudget.cancelMessage("Gemini", pageAnswered = true)
        )
    }

    @Test
    fun theEmptyScrollSentenceStillNamesTheProvider() {
        assertEquals(
            "The scroll capture read nothing from this Gemini page, so nothing was saved.",
            DataLayerBudget.emptyScrollMessage("Gemini")
        )
    }
}
