package com.multiai.browser

import com.multiai.browser.data.settings.CompressionSettings
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Free-only mode is a promise about money, so the interesting cases are the ones where a request would have
 * left the app and cost something.
 *
 * r156 added the switch and the guard; this is the rule itself, tested without Android, which is the only part
 * of the path that can be tested here.
 */
class FreeOnlyModeTest {

    private val groq = CompressionSettings.PRESETS.first { it.id == "groq" }
    private val openai = CompressionSettings.PRESETS.first { it.id == "openai" }
    private val ollama = CompressionSettings.PRESETS.first { it.id == "ollama" }

    @Test
    fun theModeOffRefusesNothing() {
        assertNull(CompressionSettings.freeOnlyRefusal(openai.baseUrl, freeOnly = false))
        assertNull(CompressionSettings.freeOnlyRefusal("https://anywhere.example/v1", freeOnly = false))
    }

    @Test
    fun aFreeProviderIsAllowed() {
        assertNull(CompressionSettings.freeOnlyRefusal(groq.baseUrl, freeOnly = true))
    }

    @Test
    fun aPaidProviderIsRefusedAndNamed() {
        val refusal = CompressionSettings.freeOnlyRefusal(openai.baseUrl, freeOnly = true)
        assertNotNull("a paid provider must be refused", refusal)
        assertTrue("the refusal names the provider", refusal!!.contains(openai.label))
        assertTrue("the refusal says how to proceed", refusal.contains("Settings"))
    }

    @Test
    fun theTrailingSlashDoesNotTurnAFreeProviderIntoAPaidOne() {
        // The settings sanitiser trims the trailing slash, but a profile typed by hand does not go through it.
        assertNull(CompressionSettings.freeOnlyRefusal(groq.baseUrl + "/", freeOnly = true))
        assertNull(CompressionSettings.freeOnlyRefusal("  " + groq.baseUrl + "  ", freeOnly = true))
    }

    @Test
    fun aModelRunningOnThisDeviceIsAlwaysFree() {
        // Ollama and LM Studio are the point of the mode: no key, no quota, no bill.
        assertNull(CompressionSettings.freeOnlyRefusal(ollama.baseUrl, freeOnly = true))
        assertNull(CompressionSettings.freeOnlyRefusal("http://localhost:1234/v1", freeOnly = true))
        assertNull(CompressionSettings.freeOnlyRefusal("http://192.168.1.20:11434/v1", freeOnly = false))
    }

    @Test
    fun anUnknownEndpointIsRefusedRatherThanAssumedFree() {
        // A custom base URL is an unknown price. The mode exists to stop the unknown, so it refuses and names
        // the host so the user can see what it was about to call.
        val refusal = CompressionSettings.freeOnlyRefusal("https://my-private-gateway.example/v1", freeOnly = true)
        assertNotNull(refusal)
        assertTrue(refusal!!.contains("my-private-gateway.example"))
    }

    @Test
    fun aBlankBaseUrlIsLeftToTheMoreSpecificError() {
        // "Base URL is missing" is the better message, and it is thrown first.
        assertNull(CompressionSettings.freeOnlyRefusal("", freeOnly = true))
        assertNull(CompressionSettings.freeOnlyRefusal("   ", freeOnly = true))
    }

    @Test
    fun aModelOnTheDevelopersOwnMachineCountsAsOnDevice() {
        // r185: 10.0.2.2 is how an emulator reaches the host machine. An Ollama there costs nothing, so free-only
        // mode must not refuse it — that is the setup the mode exists for.
        assertNull(CompressionSettings.freeOnlyRefusal("http://10.0.2.2:11434/v1", freeOnly = true))
        assertNull(CompressionSettings.freeOnlyRefusal("http://127.0.0.5:1234/v1", freeOnly = true))
        assertNull(CompressionSettings.freeOnlyRefusal("http://localhost:11434/v1", freeOnly = true))
        assertNotNull(CompressionSettings.freeOnlyRefusal("https://api.openai.com/v1", freeOnly = true))
    }

    @Test
    fun theChainKeepsAnOnDeviceEndpointAndStillDropsAKeylessRemoteOne() {
        // The same rule the refusal asks: one list of on-device hosts, used by both callers.
        val settings = CompressionSettings(
            baseUrl = "http://10.0.2.2:11434/v1",
            modelName = "llama3.2",
            apiKey = "",
            freeOnlyMode = true
        )
        assertTrue(
            "an on-device endpoint needs no key",
            CompressionSettings.failoverChain(settings).any { it.baseUrl.contains("10.0.2.2") }
        )
        val remote = settings.copy(baseUrl = "https://api.example.com/v1", apiKey = "")
        assertTrue(
            "a keyless remote endpoint is still skipped",
            CompressionSettings.failoverChain(remote).isEmpty()
        )
    }
}
