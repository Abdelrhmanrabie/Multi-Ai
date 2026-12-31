package com.multiai.browser

import com.multiai.browser.scraper.HydrationBudget
import com.multiai.browser.scraper.TranscriptCompleteness
import com.multiai.browser.scraper.TranscriptExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r361: the completeness probe is bounded, and a bounded probe must not certify a whole conversation.
 *
 * The bug these tests pin: the probe stopped reading the page after 400 turns and handed that slice to
 * [TranscriptCompleteness.judge] as if it were the page. On a conversation with 900 prompts, a capture holding
 * the last 400 was judged complete - a silent cut at a round number, inside the check that exists to catch
 * silent cuts.
 */
class CompletenessProbeTest {

    private fun prompts(count: Int, prefix: String = "prompt"): List<String> =
        (1..count).map { "$prefix $it" }

    @Test
    fun aCaptureMeasuredAgainstTheProbesSliceIsNotCompleteWhenThePageHasMore() {
        // The probe carried 400 prompts; the page holds 900.
        val verdict = TranscriptCompleteness.judge(
            capturedMessageCount = 800,
            capturedUserTexts = prompts(400),
            visibleUserTexts = prompts(400),
            visibleDistinctTotal = 900
        )
        assertFalse(verdict.complete)
        assertTrue(verdict.reason, verdict.reason.contains("900"))
        assertTrue(verdict.reason, verdict.reason.contains("400"))
    }

    @Test
    fun aCaptureThatHoldsEveryPromptOnThePageIsCompleteWithOrWithoutTheTotal() {
        val withTotal = TranscriptCompleteness.judge(
            capturedMessageCount = 800,
            capturedUserTexts = prompts(400),
            visibleUserTexts = prompts(400),
            visibleDistinctTotal = 400
        )
        assertTrue(withTotal.complete)
        val withoutTotal = TranscriptCompleteness.judge(
            capturedMessageCount = 800,
            capturedUserTexts = prompts(400),
            visibleUserTexts = prompts(400)
        )
        assertTrue(withoutTotal.complete)
    }

    @Test
    fun aTotalSmallerThanTheListItCameWithCannotShrinkTheComparison() {
        // A page cannot hold fewer distinct prompts than the probe read out of it; if the two disagree the list
        // is the evidence and the count is not.
        val verdict = TranscriptCompleteness.judge(
            capturedMessageCount = 10,
            capturedUserTexts = prompts(2),
            visibleUserTexts = prompts(5),
            visibleDistinctTotal = 1
        )
        assertFalse(verdict.complete)
        assertTrue(verdict.reason, verdict.reason.contains("5"))
    }

    @Test
    fun theProbeScriptCountsEveryPromptAndSendsOnlyTheFirstSlice() {
        val script = TranscriptCompleteness.probeScript("[data-message-author-role='user']")
        // It dedupes and counts on the page, so the total is the page's own number.
        assertTrue(script, script.contains("seen.has(t)"))
        assertTrue(script, script.contains("total++"))
        assertTrue(script, script.contains("total:total"))
        // The bound is on what crosses the bridge, not on what is counted.
        assertTrue(script, script.contains("out.length<400"))
        assertTrue(script, script.contains("[data-message-author-role='user']"))
    }

    @Test
    fun theProbeAnswerCarriesThePagesOwnTotal() {
        val probe = TranscriptCompleteness.parseProbe("""{"texts":["a","b"],"total":900}""")
        assertEquals(2, probe.texts.size)
        assertEquals(900, probe.total)
    }

    @Test
    fun anOlderBareArrayAnswerStillReads() {
        val probe = TranscriptCompleteness.parseProbe("""["a","b","b"]""")
        assertEquals(2, probe.texts.size)
        // With no total of its own, the list is the whole set.
        assertEquals(2, probe.total)
    }

    @Test
    fun anUnreadableProbeAnswerIsNoPromptsAtAll() {
        assertEquals(0, TranscriptCompleteness.parseProbe("[]").total)
        assertEquals(0, TranscriptCompleteness.parseProbe("null").total)
        assertEquals(0, TranscriptCompleteness.parseProbe("not json").total)
        assertEquals(0, TranscriptCompleteness.parseProbe("").total)
    }

    @Test
    fun aPartialCaptureSaysWhyInTheFileHeader() {
        val note = HydrationBudget.clockLimitNote(184_000L)
        val withClockNote = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = "Gemini",
            sourceUrl = "https://gemini.google.com/app/1",
            pageTitle = "A long conversation",
            messageCount = 42,
            reachedHistoryBoundary = false,
            historyBoundaryNote = note
        )
        assertTrue(withClockNote, withClockNote.contains(note))
        assertTrue(withClockNote, withClockNote.contains("184 s"))
        // Without a reason the historical sentence stands.
        val plain = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = "Gemini",
            sourceUrl = "https://gemini.google.com/app/1",
            pageTitle = "A long conversation",
            messageCount = 42,
            reachedHistoryBoundary = false
        )
        assertTrue(plain, plain.contains(TranscriptExtractor.HISTORY_BOUNDARY_WARNING))
        // A capture that reached the boundary carries no note at all.
        val complete = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = "Gemini",
            sourceUrl = "https://gemini.google.com/app/1",
            pageTitle = "A long conversation",
            messageCount = 42,
            reachedHistoryBoundary = true,
            historyBoundaryNote = note
        )
        assertFalse(complete, complete.contains(note))
        assertFalse(complete, complete.contains(TranscriptExtractor.HISTORY_BOUNDARY_WARNING))
    }
}
