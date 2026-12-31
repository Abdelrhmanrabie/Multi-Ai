package com.multiai.browser

import com.multiai.browser.scraper.CaptureOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r365: what a saved scroll capture is allowed to say about its own completeness.
 *
 * r364 removed the top as an ending. The ViewModel still computed completeness inline
 * (`!pageStillLoading && !limitReached`) and carried a four-branch `when` for the note, so nothing could assert that
 * no input produces a "reached the top" file. Both are values in CaptureOutcome now, and every combination is
 * asserted here.
 */
class CaptureBoundaryTest {

    @Test
    fun aCaptureIsCompleteOnlyWhenThePageWasQuietAndNoCeilingStoppedIt() {
        assertTrue(CaptureOutcome.reachedHistoryBoundary(pageStillLoading = false, limitReached = false))
        assertFalse(CaptureOutcome.reachedHistoryBoundary(pageStillLoading = true, limitReached = false))
        assertFalse(CaptureOutcome.reachedHistoryBoundary(pageStillLoading = false, limitReached = true))
        assertFalse(CaptureOutcome.reachedHistoryBoundary(pageStillLoading = true, limitReached = true))
    }

    @Test
    fun theNoteIsAbsentExactlyWhenTheCaptureWasComplete() {
        assertNull(CaptureOutcome.historyBoundaryNote(false, false, turnCeiling = 20_000))
        assertTrue(CaptureOutcome.historyBoundaryNote(true, false, turnCeiling = 20_000) != null)
        assertTrue(CaptureOutcome.historyBoundaryNote(false, true, turnCeiling = 20_000) != null)
        assertTrue(CaptureOutcome.historyBoundaryNote(false, true, turnCeiling = 0) != null)
    }

    @Test
    fun eachNoteNamesTheFactThatMadeItPartial() {
        val loading = CaptureOutcome.historyBoundaryNote(true, false, turnCeiling = 20_000).orEmpty()
        assertTrue(loading, loading.contains("still loading older messages"))
        val ceiling = CaptureOutcome.historyBoundaryNote(false, true, turnCeiling = 20_000).orEmpty()
        assertTrue(ceiling, ceiling.contains("ceiling of 20000 turns"))
        val ceilingUnnumbered = CaptureOutcome.historyBoundaryNote(false, true, turnCeiling = 0).orEmpty()
        assertTrue(ceilingUnnumbered, ceilingUnnumbered.contains("own turn ceiling"))
        // The ceiling is named before the loading state, so a capture that hit both is written as a ceiling stop.
        assertFalse(ceiling, ceiling.contains("still loading"))
        assertEquals(3, listOf(loading, ceiling, ceilingUnnumbered).distinct().size)
    }

    @Test
    fun noCombinationProducesANoteThatClaimsTheTopWasReached() {
        // The claim r364 made about scroll mode, as values: whatever the page reported, no note says the capture
        // reached the start of the conversation, because nothing knows that any more.
        for (loading in listOf(true, false)) {
            for (limit in listOf(true, false)) {
                for (ceiling in listOf(0, 1, 20_000)) {
                    val note = CaptureOutcome.historyBoundaryNote(loading, limit, ceiling).orEmpty()
                    // Phrase-level, not the bare word: "stopped" contains "top", and a bare substring check
                    // failed on the ceiling sentence for exactly that reason.
                    assertFalse("$loading/$limit/$ceiling: $note", note.contains("reached the top"))
                    assertFalse("$loading/$limit/$ceiling: $note", note.contains("at the top"))
                    assertFalse("$loading/$limit/$ceiling: $note", note.contains("from the start"))
                }
            }
        }
    }
}
