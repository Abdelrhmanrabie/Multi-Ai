package com.multiai.browser

import com.multiai.browser.scraper.HydrationSelectors
import com.multiai.browser.scraper.TranscriptExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r320: the history sweep has one selector set and one caller.
 *
 * Before this round the sweep existed twice, inside two injected scripts, each holding its own copy of the
 * same six selector strings, and neither script was reachable from `app/src/main`. The copy that carried the
 * better selectors could not run even if it had been reached: it emitted the literal text
 * `$INTERSECTION_HOOK_SCRIPT` into the JavaScript and read its time budget from a variable declared further
 * down. Nothing noticed, because nothing called it.
 *
 * These tests hold the two properties that make that impossible to repeat:
 *
 * - every selector the sweep uses comes from [HydrationSelectors], by name, so there is no second copy to
 *   drift;
 * - the entry point a caller injects installs the real hook and runs the same sweep, rather than a copy of it.
 *
 * The assertions compare the script against the constants themselves, never against a hand-typed copy of a
 * selector, so a change to the table cannot leave a green test asserting yesterday's string.
 */
class HydrationWiringTest {

    private val sweep = TranscriptExtractor.buildScrollUpHydrationScript()
    private val entry = TranscriptExtractor.buildHydrationAndExtractionScript()

    @Test
    fun sweepTakesEverySelectorFromTheTable() {
        assertTrue(
            "turn selector must be the table's value",
            sweep.contains("var TURN_SELECTOR = '" + HydrationSelectors.TURN_SELECTOR + "';")
        )
        assertTrue(
            "virtual turn selector must be the table's value",
            sweep.contains("var VIRTUAL_TURN_SELECTOR = '" + HydrationSelectors.VIRTUAL_TURN_SELECTOR + "';")
        )
        assertTrue(
            "spinner selector must be the table's value",
            sweep.contains("var SPINNER_SELECTOR = '" + HydrationSelectors.SPINNER_SELECTOR + "';")
        )
        assertTrue(
            "scroll roots must be the table's value",
            sweep.contains("document.querySelectorAll('" + HydrationSelectors.SCROLL_ROOT_SELECTOR + "')")
        )
        assertTrue(
            "Gemini's scroller must be found through the table's selector",
            sweep.contains("document.querySelector('" + HydrationSelectors.GEMINI_SCROLLER_SELECTOR + "')")
        )
        for (marker in HydrationSelectors.HISTORY_START_SELECTORS) {
            assertTrue(
                "history-start marker $marker must come from the table",
                sweep.contains("'" + marker + "'")
            )
        }
    }

    @Test
    fun sweepHoldsOneDefinitionPerSelector() {
        // One occurrence means the script reads the value once. A second would be a copy inside the script.
        assertEquals(
            "the turn selector is written once",
            1,
            sweep.split(HydrationSelectors.TURN_SELECTOR).size - 1
        )
        assertEquals(
            "the spinner selector is written once",
            1,
            sweep.split(HydrationSelectors.SPINNER_SELECTOR).size - 1
        )
        assertEquals(
            "the scroll-root selector is written once",
            1,
            sweep.split(HydrationSelectors.SCROLL_ROOT_SELECTOR).size - 1
        )
    }

    @Test
    fun entryInstallsTheRealHookAndRunsTheSameSweep() {
        // The hook is a constant; the broken copy emitted its name instead of its body.
        assertTrue(
            "the entry must contain the hook's own code",
            entry.contains("__multiAiTriggerAllIntersections")
        )
        assertFalse(
            "the entry must not emit the constant's name as text",
            entry.contains("\$INTERSECTION_HOOK_SCRIPT")
        )
        // A marker that only the sweep's body carries: the entry runs the sweep rather than a copy of it.
        assertTrue(
            "the entry must run the sweep itself",
            entry.contains("scroll_container_missing_for_long_history")
        )
        assertTrue(
            "the entry and the sweep must agree on the turn selector",
            entry.contains("var TURN_SELECTOR = '" + HydrationSelectors.TURN_SELECTOR + "';")
        )
        assertTrue(
            "the entry must reset the snapshots the sweep fills",
            entry.contains("window.__multiAiHydratedTurnSnapshots = null;")
        )
    }

    @Test
    fun entryTimeBudgetIsTheNumberItWasGiven() {
        val bounded = TranscriptExtractor.buildHydrationAndExtractionScript(20_000L)
        assertTrue(
            "the budget must reach the sweep as a number",
            bounded.contains("elapsed >= 20000")
        )
        assertFalse(
            "the budget must not be read from an undeclared name",
            bounded.contains(">= safeMaxMs")
        )
        // The sweep's own ceiling is unchanged: it clamps what it was given.
        val clamped = TranscriptExtractor.buildHydrationAndExtractionScript(1L)
        assertTrue(
            "a too-small budget clamps to the sweep's floor",
            clamped.contains("elapsed >= 1000")
        )
    }

    @Test
    fun entryKeepsGeminiScrollerBranch() {
        assertTrue("Gemini's container must be recognised", entry.contains("geminiParent"))
        assertTrue("Gemini's scroller tag must be in the sweep", entry.contains("infinite-scroller"))
    }
}
