package com.multiai.browser

import com.multiai.browser.scraper.CaptureOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r361, cut at r364: what a scroll capture says when the person saves it.
 *
 * A capture used to end when it believed it had reached the top, so r361 had a sentence for "you had not reached the
 * top". r364 removes the top: the capture runs until the person presses save, which writes the turns detected at
 * that moment, or X. The sentences are now: it stopped at its own ceiling, it was saved while the page was still
 * loading, or it was saved and that is all there is to say.
 */
class ManualCaptureSaveMessageTest {

    @Test
    fun aCeilingStopNamesTheCeilingAndTheTurnsThatWereSaved() {
        val sentence = CaptureOutcome.manualCaptureSaveMessage(
            turns = 400,
            ceiling = 20_000,
            limitReached = true,
            pageStillLoading = false,
            rejectedTurns = 0
        )
        assertTrue(sentence, sentence.contains("Saved 400 turns"))
        assertTrue(sentence, sentence.contains("ceiling of 20000 turns"))
        assertTrue(sentence, sentence.contains("the page may hold more"))
        assertFalse(sentence, sentence.contains("hit its turn ceiling"))
    }

    @Test
    fun aCeilingStopWithNoReportedCeilingStillSaysItWasACeiling() {
        val sentence = CaptureOutcome.manualCaptureSaveMessage(
            turns = 12,
            ceiling = 0,
            limitReached = true,
            pageStillLoading = false,
            rejectedTurns = 0
        )
        assertTrue(sentence, sentence.contains("Saved 12 turns"))
        assertTrue(sentence, sentence.contains("own turn ceiling"))
        assertFalse(sentence, sentence.contains("of 0 turns"))
    }

    @Test
    fun aCaptureSavedWhileThePageWasStillLoadingSaysSo() {
        val sentence = CaptureOutcome.manualCaptureSaveMessage(
            turns = 400,
            ceiling = 20_000,
            limitReached = false,
            pageStillLoading = true,
            rejectedTurns = 0
        )
        assertTrue(sentence, sentence.contains("Saved 400 turns"))
        assertTrue(sentence, sentence.contains("still loading older messages"))
    }

    @Test
    fun aPlainSaveSaysWhatWasDetectedAndNoMore() {
        val sentence = CaptureOutcome.manualCaptureSaveMessage(
            turns = 1_234,
            ceiling = 20_000,
            limitReached = false,
            pageStillLoading = false,
            rejectedTurns = 0
        )
        assertEquals("Saved 1234 turns, which is what had been detected when you saved.", sentence)
        // r364: no sentence claims the capture reached the start of the conversation, because nothing knows that.
        assertFalse(sentence, sentence.contains("from the start"))
        assertFalse(sentence, sentence.contains("top"))
    }

    @Test
    fun unreadableTurnsRideAlongWithWhicheverSentenceApplies() {
        val sentence = CaptureOutcome.manualCaptureSaveMessage(
            turns = 7,
            ceiling = 20_000,
            limitReached = false,
            pageStillLoading = true,
            rejectedTurns = 3
        )
        assertTrue(sentence, sentence.contains("still loading older messages"))
        assertTrue(sentence, sentence.contains("(3 turn(s) the page showed had no readable text and are not in it)"))
    }

    @Test
    fun theCeilingIsReportedBeforeTheLoadingState() {
        val sentence = CaptureOutcome.manualCaptureSaveMessage(
            turns = 20_000,
            ceiling = 20_000,
            limitReached = true,
            pageStillLoading = true,
            rejectedTurns = 0
        )
        assertTrue(sentence, sentence.contains("ceiling of 20000 turns"))
        assertFalse(sentence, sentence.contains("still loading"))
    }
}
