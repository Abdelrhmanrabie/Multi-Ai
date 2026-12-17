package com.multiai.browser

import com.multiai.browser.data.settings.ApiProfile
import com.multiai.browser.data.settings.CompressionSettings
import com.multiai.browser.data.settings.LlmProviderFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The order a request walks when a provider will not answer.
 *
 * r157: every request went to the one endpoint saved in settings, so a free tier running out of quota ended the
 * request while the next free provider sat configured and untried. The chain is the decision layer of that
 * fix; the request path walks it.
 */
class FailoverChainTest {

    private val groq = CompressionSettings.PRESETS.first { it.id == "groq" }
    private val openai = CompressionSettings.PRESETS.first { it.id == "openai" }
    private val ollama = CompressionSettings.PRESETS.first { it.id == "ollama" }

    private fun settings(
        baseUrl: String,
        apiKey: String,
        model: String,
        profiles: List<ApiProfile> = emptyList(),
        freeOnly: Boolean = false
    ) = CompressionSettings(
        baseUrl = baseUrl,
        apiKey = apiKey,
        modelName = model,
        apiProfiles = profiles,
        freeOnlyMode = freeOnly
    )

    private fun profileOf(preset: com.multiai.browser.data.settings.CompressionProviderPreset, key: String, enabled: Boolean = true) =
        ApiProfile.fromPreset(preset).copy(apiKey = key, enabled = enabled)

    @Test
    fun theActiveEndpointIsTriedFirstAndTheProfilesAfterItInPriorityOrder() {
        val chain = CompressionSettings.failoverChain(
            settings(
                baseUrl = groq.baseUrl, apiKey = "gsk-1", model = groq.modelName,
                profiles = listOf(profileOf(openai, "sk-1"), profileOf(ollama, ""))
            )
        )
        assertEquals(listOf(groq.label, openai.label, ollama.label), chain.map { it.label })
        assertEquals(groq.baseUrl, chain[0].baseUrl)
        assertEquals("gsk-1", chain[0].apiKey)
    }

    @Test
    fun aDisabledProfileIsNotInTheChain() {
        val chain = CompressionSettings.failoverChain(
            settings(
                baseUrl = groq.baseUrl, apiKey = "gsk-1", model = groq.modelName,
                profiles = listOf(profileOf(openai, "sk-1", enabled = false), profileOf(ollama, ""))
            )
        )
        assertEquals(listOf(groq.label, ollama.label), chain.map { it.label })
    }

    @Test
    fun theSameEndpointIsNeverOfferedTwice() {
        // A profile that repeats what settings already point at adds a second attempt at the same refusal.
        val chain = CompressionSettings.failoverChain(
            settings(
                baseUrl = groq.baseUrl, apiKey = "gsk-1", model = groq.modelName,
                profiles = listOf(profileOf(groq, "gsk-2"), profileOf(groq, "gsk-3"))
            )
        )
        assertEquals(1, chain.size)
        assertEquals("the first key wins", "gsk-1", chain.single().apiKey)
    }

    @Test
    fun freeOnlyModeLeavesOnlyWhatItWouldLetARequestUse() {
        val chain = CompressionSettings.failoverChain(
            settings(
                baseUrl = groq.baseUrl, apiKey = "gsk-1", model = groq.modelName,
                profiles = listOf(profileOf(openai, "sk-1"), profileOf(ollama, "")),
                freeOnly = true
            )
        )
        assertEquals(listOf(groq.label, ollama.label), chain.map { it.label })
        assertTrue("the paid profile is gone", chain.none { it.label == openai.label })
    }

    @Test
    fun aKeyedEndpointWithNoKeyIsSkippedButALocalOneIsKept() {
        // Trying a keyed endpoint with no key is a guaranteed 401 that costs a round trip; a local model needs
        // no key at all, so it stays.
        val chain = CompressionSettings.failoverChain(
            settings(
                baseUrl = groq.baseUrl, apiKey = "gsk-1", model = groq.modelName,
                profiles = listOf(profileOf(openai, ""), profileOf(ollama, ""))
            )
        )
        assertEquals(listOf(groq.label, ollama.label), chain.map { it.label })
    }

    @Test
    fun aConfigurationWithNothingUsableProducesAnEmptyChain() {
        val chain = CompressionSettings.failoverChain(
            settings(baseUrl = "", apiKey = "", model = "m", profiles = emptyList())
        )
        assertTrue(chain.isEmpty())
    }

    @Test
    fun theFormatTravelsWithTheEndpoint() {
        // A profile on Gemini's own REST shape must be called with that shape, not with the active one's.
        val gemini = CompressionSettings.PRESETS.first { it.id == "gemini-free" }
        val chain = CompressionSettings.failoverChain(
            settings(
                baseUrl = groq.baseUrl, apiKey = "gsk-1", model = groq.modelName,
                profiles = listOf(ApiProfile.fromPreset(gemini).copy(apiKey = "g-1"))
            )
        )
        assertEquals(2, chain.size)
        assertEquals(gemini.providerFormat, chain[1].providerFormat)
        assertEquals(gemini.modelName, chain[1].modelName)
        assertEquals(LlmProviderFormat.OPENAI_COMPATIBLE, chain[0].providerFormat)
    }

    @Test
    fun theWalkIsTheActiveEndpointThenTheProfilesInTheOrderTheyAreListed() {
        // r188: the doc said "priority order" and there is no priority field, so this pins what the code actually
        // does: the order the user sees in Settings is the order a request walks.
        val settings = CompressionSettings(
            baseUrl = "https://groq.example/v1",
            apiKey = "k",
            modelName = "llama",
            apiProfiles = listOf(
                profile("second", "https://cerebras.example/v1"),
                profile("third", "https://mistral.example/v1")
            )
        )
        assertEquals(
            listOf("https://groq.example/v1", "https://cerebras.example/v1", "https://mistral.example/v1"),
            CompressionSettings.failoverChain(settings).map { it.baseUrl }
        )
    }

    private fun profile(name: String, baseUrl: String) = com.multiai.browser.data.settings.ApiProfile(
        name = name,
        baseUrl = baseUrl,
        apiKey = "k",
        modelName = "m"
    )
}
