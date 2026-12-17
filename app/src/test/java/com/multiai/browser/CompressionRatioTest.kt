package com.multiai.browser

import com.multiai.browser.scraper.CompressionResult
import com.multiai.browser.scraper.CompressionService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The brief's achieved ratio and its position against the budget.
 *
 * The budget already existed (`targetBudgetChars`); what did not exist was any statement of what the
 * brief actually came out at, so a brief 3× over its target looked exactly like one that hit it.
 */
class CompressionRatioTest {

    private fun result(source: Int, brief: Int, budget: Int) = CompressionResult(
        handoffBriefText = "x".repeat(brief),
        chunkCount = 1,
        usedMapReduce = false,
        compressionModeLabel = "test",
        sourceChars = source,
        briefChars = brief,
        targetBudgetChars = budget
    )

    @Test
    fun theRatioIsTheBriefAgainstItsSource() {
        assertEquals(25, result(source = 4_000, brief = 1_000, budget = 2_000).achievedRatioPercent)
        assertEquals(3, result(source = 30_000, brief = 900, budget = 2_000).achievedRatioPercent)
    }

    @Test
    fun aBriefOverBudgetSaysSo() {
        assertTrue(result(source = 4_000, brief = 1_000, budget = 2_000).withinBudget)
        assertTrue("exactly at the budget is within it", result(4_000, 2_000, 2_000).withinBudget)
        assertFalse(result(source = 4_000, brief = 2_500, budget = 2_000).withinBudget)
    }

    @Test
    fun noBudgetIsNoClaim() {
        val unbounded = result(source = 4_000, brief = 3_900, budget = 0)
        assertTrue("a zero budget means none was set, not that everything is over it", unbounded.withinBudget)
        assertEquals(98, unbounded.achievedRatioPercent)
    }

    @Test
    fun anEmptySourceDoesNotDivideByZero() {
        val empty = result(source = 0, brief = 0, budget = 0)
        assertEquals(0, empty.achievedRatioPercent)
        assertTrue(empty.withinBudget)
    }

    @Test
    fun theMeasurementIsOneLineAUserCanRead() {
        // Computed since the ratio was adopted and shown nowhere: the snackbar named the mode and the files,
        // the diagnostic said nothing.
        val within = result(source = 20_000, brief = 2_000, budget = 5_000)
        assertTrue(within.measurementLine().contains("brief 10% of source (2000 / 20000 chars)"))
        assertTrue(within.measurementLine().contains("within the 5000-char budget"))

        val over = result(source = 20_000, brief = 8_000, budget = 5_000)
        assertTrue(over.measurementLine().contains("OVER the 5000-char budget"))

        val noBudget = result(source = 20_000, brief = 2_000, budget = 0)
        assertTrue(!noBudget.measurementLine().contains("budget"))

        // Nothing to measure against: no line at all rather than "0% of 0".
        assertEquals("", result(source = 0, brief = 0, budget = 1_000).measurementLine())
    }

    @Test
    fun theSuffixIsEmptyWhenThereIsNothingToSay() {
        // Three snackbars carry the measurement now, and r146 proved the cost of writing the same rule at
        // more than one call site: the number reached one of them. The joining is one function.
        assertEquals("", CompressionService.measurementSuffix(""))
        assertEquals("", CompressionService.measurementSuffix("   "))
        val line = result(source = 20_000, brief = 2_000, budget = 5_000).measurementLine()
        assertEquals(" \u00b7 " + line, CompressionService.measurementSuffix(line))
    }
}
