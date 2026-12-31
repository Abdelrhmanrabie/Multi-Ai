package com.multiai.browser

import com.multiai.browser.data.compare.CompareMetrics
import com.multiai.browser.data.compare.CompareSession
import com.multiai.browser.data.compare.CompareSide
import com.multiai.browser.data.compare.CompareSideStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompareMetricsTest {

    @Test
    fun statsForCountsWordsLinesCodeBlocksAndListItems() {
        val sample = """
            Here is a quick summary:
            - First point
            - Second point

            ```kotlin
            println("hello")
            ```
        """.trimIndent()
        val stats = CompareMetrics.statsFor(sample)
        assertEquals(1, stats.codeBlocks)
        assertEquals(2, stats.listItems)
        assertEquals(7, stats.lines)
        assertTrue(stats.words >= 8)
        assertTrue(stats.chars == sample.length)
    }

    @Test
    fun summarizeReturnsNullUnlessBothSidesAnswered() {
        val pending = CompareSession(
            prompt = "Explain DNS",
            left = CompareSide("chatgpt", "ChatGPT", status = CompareSideStatus.ANSWERED, answer = "Done"),
            right = CompareSide("claude", "Claude", status = CompareSideStatus.FAILED, failureReason = "Timeout")
        )
        assertNull(CompareMetrics.summarize(pending))
    }

    @Test
    fun summarizeComputesOverlapAndFasterSide() {
        val session = CompareSession(
            prompt = "Compare Rust and Go",
            left = CompareSide(
                providerId = "chatgpt",
                providerLabel = "ChatGPT",
                status = CompareSideStatus.ANSWERED,
                answer = "Rust guarantees memory safety with ownership without garbage collection.",
                latencyMs = 1200L
            ),
            right = CompareSide(
                providerId = "claude",
                providerLabel = "Claude",
                status = CompareSideStatus.ANSWERED,
                answer = "Rust enforces memory safety at compile time while Go uses garbage collection.",
                latencyMs = 2100L
            )
        )
        val summary = CompareMetrics.summarize(session)
        assertNotNull(summary)
        summary!!
        assertEquals("ChatGPT", summary.fasterSide)
        assertEquals(900L, summary.fasterMarginMs)
        assertTrue(summary.overlapPercent in 10..90)
        assertTrue("ownership" in summary.leftUniqueTerms || "guarantees" in summary.leftUniqueTerms)
        assertTrue("compile" in summary.rightUniqueTerms || "enforces" in summary.rightUniqueTerms)
    }
}
