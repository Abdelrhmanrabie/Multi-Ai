package com.multiai.browser

import com.multiai.browser.data.settings.CompressionSettings
import com.multiai.browser.data.settings.SummarizationMode
import com.multiai.browser.scraper.CompressionService
import com.multiai.browser.scraper.SupportedModelsResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r335: free-only mode is asked on every path that sends a request, not only on the failover chain.
 *
 * The chain has asked `freeOnlyRefusal` since r156 (`CompressionService.kt:585`), but "Test connection" and the
 * model list sent to `settings.baseUrl` directly, so with the switch on a paid provider was still contacted - the
 * exact promise the switch makes. These tests fail on the r334 tree: the refusal never came, and the call went
 * out to the URL instead.
 */
class FreeOnlyRequestPathsTest {

    private val paid = CompressionSettings(
        summarizationMode = SummarizationMode.entries.first { it != SummarizationMode.WEB_TAB_SUMMARIZER },
        baseUrl = "https://paid.example.invalid/v1",
        apiKey = "test-key",
        modelName = "test-model",
        freeOnlyMode = true
    )

    @Test
    fun testingAPaidProviderIsRefusedWhileFreeOnlyIsOn() = runBlocking {
        val result = CompressionService().testConnection(paid)
        assertFalse("the request must not be sent: ${result.message}", result.ok)
        assertTrue(
            "the answer is the free-only rule, not a connection error: ${result.message}",
            result.message.contains("Free-only mode is on")
        )
    }

    @Test
    fun listingModelsOnAPaidProviderIsRefusedWhileFreeOnlyIsOn() = runBlocking {
        val result = CompressionService().listModels(paid)
        assertTrue("a refused list is an error, not a list", result is SupportedModelsResult.Error)
        val message = (result as SupportedModelsResult.Error).message
        assertTrue("the answer is the free-only rule: $message", message.contains("Free-only mode is on"))
    }
}
