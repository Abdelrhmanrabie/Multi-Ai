package com.multiai.browser

import com.multiai.browser.scraper.ManualCaptureTop
import com.multiai.browser.scraper.ScraperProfile
import com.multiai.browser.scraper.TranscriptExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r361, cut down at r364: the scroll capture has no top and no clock.
 *
 * r361 gave this object a rule for "the capture has reached the top": three seconds held at the top with nothing
 * grown, no mutation for 1.5 s, no spinner. r364 removes the top as an ending - his words are that scrolling up keeps
 * working until he presses the icon, which saves the turns detected at that moment, or X, which stops. These tests
 * pin what is left: the page-loading report the save sentence needs, and the absence of any top rule in the script.
 */
class ManualCaptureTopTest {

    @Test
    fun pageStillLoadingIsTheSpinnerOrAFreshMutation() {
        assertTrue(ManualCaptureTop.pageStillLoading(spinnerVisible = true, msSinceMutation = 60_000L))
        assertTrue(ManualCaptureTop.pageStillLoading(spinnerVisible = false, msSinceMutation = 100L))
        assertFalse(ManualCaptureTop.pageStillLoading(spinnerVisible = false, msSinceMutation = 1_500L))
    }

    @Test
    fun theStillLoadingSentenceNamesThePageAndTheWayOut() {
        val sentence = ManualCaptureTop.stillLoadingSentence(400)
        assertTrue(sentence, sentence.contains("Saved 400 turns"))
        assertTrue(sentence, sentence.contains("still loading older messages"))
        assertTrue(sentence, sentence.contains("press save again"))
    }

    @Test
    fun theCaptureScriptHasNoTopRuleAndNoSettleWindow() {
        val profile = ScraperProfile(
            providerId = "gemini",
            displayName = "Gemini",
            hostPatterns = listOf("gemini.google.com"),
            messageTurnSelector = "[data-turn]",
            userMessageSelector = "[data-turn='user']",
            assistantMessageSelector = "[data-turn='assistant']",
            codeBlockSelector = "pre code",
            stripSelectors = emptyList()
        )
        val script = TranscriptExtractor.buildManualCaptureScript(profile, "session-1")
        // r364: nothing decides a top, so nothing can end the capture by reaching one.
        assertFalse(script, script.contains("reachedTop"))
        assertFalse(script, script.contains("isAtTop"))
        assertFalse(script, script.contains("atTopSince"))
        assertFalse(script, script.contains("SETTLE"))
        // What is left is the loading report, which the save sentence reads.
        assertTrue(script, script.contains("pageLoading"))
        assertTrue(script, script.contains("hasVisibleSpinner"))
        // The status and stop answers no longer carry a top either.
        assertFalse(TranscriptExtractor.buildManualCaptureStatusScript().contains("reachedTop"))
        assertFalse(TranscriptExtractor.buildManualCaptureStopScript().contains("reachedTop"))
    }

    @Test
    fun theCaptureKeepsWatchingUntilThePersonStopsIt() {
        val profile = ScraperProfile(
            providerId = "chatgpt",
            displayName = "ChatGPT",
            hostPatterns = listOf("chatgpt.com"),
            messageTurnSelector = "[data-turn]",
            userMessageSelector = "[data-turn='user']",
            assistantMessageSelector = "[data-turn='assistant']",
            codeBlockSelector = "pre code",
            stripSelectors = emptyList()
        )
        val script = TranscriptExtractor.buildManualCaptureScript(profile, "session-1")
        // The watchers that keep it running: a scroll listener, a mutation observer and an interval. None of them
        // is bounded by a clock.
        assertTrue(script, script.contains("addEventListener('scroll'"))
        assertTrue(script, script.contains("new MutationObserver"))
        assertTrue(script, script.contains("setInterval(capture, 1200)"))
    }

    @Test
    fun theLoadingWindowIsTheOneThisTestAsserts() {
        assertEquals(1_500L, ManualCaptureTop.LOADING_WINDOW_MS)
    }
}
