package com.multiai.browser

import com.multiai.browser.scraper.HydrationBudget
import com.multiai.browser.scraper.TranscriptExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r361: the sweep's deadline, which now moves while the page keeps loading.
 *
 * The bug these tests pin: the sweep had one fixed 90 s deadline and stopped on it with the same reason a page
 * that ran out of iterations gets. A page still fetching older turns at 90 s was cut off, and the file it
 * produced said nothing about the clock having stopped it.
 */
class HydrationBudgetTest {

    @Test
    fun theCeilingIsTwiceTheBaseBudgetAndNeverBelowIt() {
        // The sweep's own default: 90 s becomes 180 s at most.
        assertEquals(180_000L, HydrationBudget.hardCeilingFor(90_000L))
        // A caller that only meant to glance at the page is not made to wait the full ceiling.
        assertEquals(40_000L, HydrationBudget.hardCeilingFor(20_000L))
        // A budget already longer than the ceiling keeps its own number.
        assertEquals(200_000L, HydrationBudget.hardCeilingFor(200_000L))
    }

    @Test
    fun theBaseBudgetStopsTheSweepOnlyWhenNothingHasMoved() {
        // Past the base budget, but the page grew one second ago: still working, so no stop.
        assertFalse(HydrationBudget.mayStopOnClock(90_000L, 91_000L, msSinceProgress = 1_000L))
        // Past the base budget and quiet for twelve seconds: stop.
        assertTrue(HydrationBudget.mayStopOnClock(90_000L, 91_000L, msSinceProgress = 12_000L))
        // Before the base budget nothing stops on the clock, however quiet the page is.
        assertFalse(HydrationBudget.mayStopOnClock(90_000L, 89_999L, msSinceProgress = 80_000L))
    }

    @Test
    fun theCeilingStopsTheSweepWhateverThePageIsDoing() {
        assertFalse(HydrationBudget.pastCeiling(90_000L, 179_999L))
        assertTrue(HydrationBudget.pastCeiling(90_000L, 180_000L))
        // A short budget's ceiling is its own, not the object's maximum.
        assertTrue(HydrationBudget.pastCeiling(20_000L, 40_000L))
    }

    @Test
    fun onlyTheClockReasonsCountAsStoppingOnTheClock() {
        assertTrue(HydrationBudget.stoppedOnClock("hydration_clock_limit_still_loading"))
        assertTrue(HydrationBudget.stoppedOnClock("hydration_clock_limit_no_progress"))
        assertFalse(HydrationBudget.stoppedOnClock("hydration_iteration_limit"))
        assertFalse(HydrationBudget.stoppedOnClock("top_boundary_stable"))
        assertFalse(HydrationBudget.stoppedOnClock(""))
    }

    @Test
    fun theNoteSaysTimeStoppedItAndHowLongItRan() {
        val note = HydrationBudget.clockLimitNote(184_000L)
        assertTrue(note, note.contains("time limit"))
        assertTrue(note, note.contains("184 s"))
        assertTrue(note, note.contains("still loading"))
        // It must not read like the sweep finished its job.
        assertFalse(note, note.contains("maximum scroll hydration safety limit"))
    }

    @Test
    fun theStepCeilingHasItsOwnNoteWithTheStepsAndTheTurns() {
        val note = HydrationBudget.iterationLimitNote(iterations = 400, turns = 1234)
        assertTrue(note, note.contains("step limit after 400 steps"))
        assertTrue(note, note.contains("1234 turn(s) rendered"))
        assertTrue(HydrationBudget.stoppedAtIterationLimit("hydration_iteration_limit"))
        assertFalse(HydrationBudget.stoppedAtIterationLimit("hydration_clock_limit_no_progress"))
    }

    @Test
    fun theSweepScriptCarriesTheMovingDeadlineAndTheTwoClockReasons() {
        val script = TranscriptExtractor.buildScrollUpHydrationScript()
        // The base budget is still the base budget, and the ceiling is the one this test asserts above.
        assertTrue(script, script.contains("elapsed >= 180000"))
        assertTrue(script, script.contains("lastProgressAt"))
        assertTrue(script, script.contains("hydration_clock_limit_still_loading"))
        assertTrue(script, script.contains("hydration_clock_limit_no_progress"))
        assertTrue(script, script.contains("hydration_iteration_limit"))
        // The old single reason is gone, so the file can tell the clock from the ceiling.
        assertFalse(script, script.contains("hydration_limit_without_history_boundary"))
    }

    @Test
    fun theStatusScriptReportsHowLongTheSweepRan() {
        val status = TranscriptExtractor.buildHydrationStatusScript()
        assertTrue(status, status.contains("elapsedMs"))
        assertTrue(status, status.contains("completionReason"))
        assertTrue(status, status.contains("historyBoundaryReached"))
    }
}
