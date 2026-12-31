package com.multiai.browser

import com.multiai.browser.scraper.AutoScrollLoop
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * r365: the auto-scroll loop is driven here instead of being read.
 *
 * r364 removed the loop's step ceiling (`AUTO_SCROLL_MAX_STEPS = 240`) and its budget (`AUTO_SCROLL_BUDGET_MS`), and
 * the test that was meant to pin that only scanned the ViewModel's text for the two names. The parent's mutation
 * showed what that was worth: bounding the loop to one step left it green. These tests hand the loop a step source
 * that never stops and count the steps, so any ceiling - the old 240, a new number, a deadline - ends the loop early
 * and the count fails.
 *
 * 1,000 steps is four times the ceiling that was removed, and the loop is driven with a pause that does nothing, so
 * the count is reached instantly. Nothing here touches a WebView or a device.
 */
class AutoScrollLoopTest {

    private fun step(atTop: Boolean = false, pageLoading: Boolean = false, answered: Boolean = true) =
        AutoScrollLoop.Step(atTop = atTop, pageLoading = pageLoading, answered = answered)

    @Test
    fun aStepSourceThatNeverStopsIsNeverStoppedByTheLoop() = runBlocking {
        val stepsToRun = 1_000
        var steps = 0
        var pauses = 0
        var cancelled = false
        val exit = AutoScrollLoop.run(
            isCancelled = { cancelled },
            hasSession = { true },
            step = {
                steps++
                if (steps >= stepsToRun) cancelled = true
                step()
            },
            pause = { pauses++ }
        )
        // It ran every step the person's cancel allowed, and stopped only because of the cancel.
        assertEquals(AutoScrollLoop.Exit.CANCELLED, exit)
        assertEquals(stepsToRun, steps)
        assertEquals(stepsToRun, pauses)
    }

    @Test
    fun cancellingBeforeTheFirstStepRunsNoSteps() = runBlocking {
        var steps = 0
        val exit = AutoScrollLoop.run(
            isCancelled = { true },
            hasSession = { true },
            step = { steps++; step() },
            pause = { }
        )
        assertEquals(AutoScrollLoop.Exit.CANCELLED, exit)
        assertEquals(0, steps)
    }

    @Test
    fun aCaptureWhoseSessionIsGoneStopsWithoutAnotherStep() = runBlocking {
        var steps = 0
        val exit = AutoScrollLoop.run(
            isCancelled = { false },
            hasSession = { steps < 3 },
            step = { steps++; step() },
            pause = { }
        )
        assertEquals(AutoScrollLoop.Exit.SESSION_GONE, exit)
        assertEquals(3, steps)
    }

    @Test
    fun aPageThatStopsAnsweringEndsTheLoop() = runBlocking {
        var steps = 0
        var pauses = 0
        val exit = AutoScrollLoop.run(
            isCancelled = { false },
            hasSession = { true },
            step = { steps++; step(answered = steps < 5) },
            pause = { pauses++ }
        )
        assertEquals(AutoScrollLoop.Exit.PAGE_STOPPED_ANSWERING, exit)
        // The fifth step was taken and did not answer, so it is counted and not paused on.
        assertEquals(5, steps)
        assertEquals(4, pauses)
    }

    @Test
    fun thePauseIsAValueNotABranch() {
        // A page at the top or still loading gets the longer pause, because that is when it is fetching a batch.
        assertEquals(1_000L, AutoScrollLoop.pauseFor(step(atTop = true)))
        assertEquals(1_000L, AutoScrollLoop.pauseFor(step(pageLoading = true)))
        assertEquals(380L, AutoScrollLoop.pauseFor(step()))
        // The two numbers are the ones r218 shipped, now owned by the loop rather than the ViewModel.
        assertEquals(380L, AutoScrollLoop.STEP_DELAY_MS)
        assertEquals(1_000L, AutoScrollLoop.LOADING_DELAY_MS)
    }

    @Test
    fun theLoopHasNoExitThatNamesATopOrACount() {
        // The structural half of "no clock ends this": a ceiling, a deadline or a "reached the top" ending would
        // each have to appear in this set. There are exactly three exits, and none of them is any of those.
        assertEquals(
            listOf("CANCELLED", "SESSION_GONE", "PAGE_STOPPED_ANSWERING"),
            AutoScrollLoop.Exit.values().map { it.name }
        )
    }
}
