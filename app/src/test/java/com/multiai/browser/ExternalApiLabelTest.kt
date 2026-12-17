package com.multiai.browser

import com.multiai.browser.scraper.CompressionService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The line the app shows after a summary.
 *
 * r164: the mode alone ("external-api") said nothing about which provider answered, which on a free tier is the
 * question a user actually has — the summary may have come from the fourth provider in the chain after three
 * refusals.
 */
class ExternalApiLabelTest {

    @Test
    fun theAnswerNamesTheProviderThatProducedIt() {
        assertEquals("external-api (Groq)", CompressionService.externalApiLabel("Groq"))
        assertEquals("external-api (Cerebras)", CompressionService.externalApiLabel("  Cerebras  "))
    }

    @Test
    fun anUnknownProviderFallsBackToTheModeAlone() {
        assertEquals("external-api", CompressionService.externalApiLabel(null))
        assertEquals("external-api", CompressionService.externalApiLabel(""))
        assertEquals("external-api", CompressionService.externalApiLabel("   "))
    }

    @Test
    fun aLongLabelIsCutRatherThanFillingTheLine() {
        // A base URL that matched no preset is the label for a custom endpoint, and it can be long.
        val label = CompressionService.externalApiLabel("https://my-private-gateway.example/openai/v1")
        assertTrue("it stays on one line: $label", label.length <= 48)
        assertTrue("and it says it was cut", label.endsWith("…)"))
    }
}
