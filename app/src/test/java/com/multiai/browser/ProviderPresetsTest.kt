package com.multiai.browser

import com.multiai.browser.data.settings.CompressionSettings
import com.multiai.browser.data.settings.LlmProviderFormat
import com.multiai.browser.data.settings.PresetMenuEntry
import com.multiai.browser.data.settings.SummarizationMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The provider list is data, so the things that can be wrong with it are data mistakes: a duplicate id, a
 * preset a user can pick that has nowhere to send the request, or a free-tier flag that disagrees with the
 * list of free providers.
 *
 * r154 added the free-tier providers first (his direction: make it easy for users who do not pay) and moved
 * "is this free" onto the preset itself, so the picker and the free-only mode ask one question of one field.
 */
class ProviderPresetsTest {

    private val presets = CompressionSettings.PRESETS

    @Test
    fun everyPresetIsIdentifiableAndComplete() {
        val ids = presets.map { it.id }
        assertEquals("ids are unique", ids.size, ids.toSet().size)
        assertTrue("every preset has a label", presets.all { it.label.isNotBlank() })

        for (preset in presets) {
            if (preset.summarizationMode == SummarizationMode.EXTERNAL_API) {
                assertTrue("${preset.id} needs somewhere to send the request", preset.baseUrl.startsWith("http"))
                assertTrue("${preset.id} needs a default model", preset.modelName.isNotBlank())
            }
        }
        // The keyless mode has no endpoint and no key, and must not pretend to have either.
        val webTab = presets.first { it.id == "web-tab" }
        assertTrue(webTab.baseUrl.isBlank())
        assertTrue(webTab.modelName.isBlank())
        assertTrue(!webTab.freeTier)
    }

    @Test
    fun theFreeProvidersAreTheOnesAUserCanStartOnWithoutPaying() {
        val free = CompressionSettings.FREE_PRESETS.map { it.id }.toSet()
        assertEquals(
            setOf(
                "gemini-free", "groq", "cerebras", "openrouter", "mistral", "github-models",
                "sambanova", "nebius", "huggingface", "scaleway", "hyperbolic", "cloudflare-ai",
                "glm", "qwen", "together-free", "ollama", "lmstudio"
            ),
            free
        )
        assertTrue("the free list is a subset of the presets", presets.map { it.id }.containsAll(free))
        assertTrue(
            "a paid preset never claims to be free",
            presets.filter { it.id == "openai" || it.id == "anthropic" || it.id == "xai" }.none { it.freeTier }
        )
    }

    @Test
    fun everyPaidAndFreeKeyedPresetSaysWhereToGetAKey() {
        // The screen that offers free providers has to be able to link to the page that issues the key; a
        // preset without one is a dead end for exactly the user this round is for.
        for (preset in presets.filter { it.summarizationMode == SummarizationMode.EXTERNAL_API }) {
            assertTrue("${preset.id} has no keyUrl", preset.keyUrl.startsWith("http"))
        }
    }

    @Test
    fun theLocalProvidersAreAddressedOnTheDeviceRatherThanTheInternet() {
        // Ollama and LM Studio are the only genuinely free options with no quota at all, so their address has
        // to stay on the device or the loopback: a typo here sends a private transcript to a stranger's host.
        for (id in listOf("ollama", "lmstudio")) {
            val preset = presets.first { it.id == id }
            assertTrue("$id must be loopback", preset.baseUrl.contains("127.0.0.1") || preset.baseUrl.contains("localhost"))
            assertTrue("$id is free tier", preset.freeTier)
        }
    }

    @Test
    fun theOpenAiCompatiblePresetsAllUseTheOpenAiShape() {
        // Every provider added in this round speaks the OpenAI wire format except Gemini's own REST mode,
        // which no preset uses yet. A preset that quietly claimed the other format would send a body the
        // provider cannot parse and look like a key problem.
        for (preset in presets.filter { it.summarizationMode == SummarizationMode.EXTERNAL_API }) {
            assertEquals(preset.id, LlmProviderFormat.OPENAI_COMPATIBLE, preset.providerFormat)
        }
    }

    @Test
    fun thePickerShowsFreeProvidersFirstAndEveryProviderExactlyOnce() {
        // r155: the menu is built from the settings object rather than written in the screen, so the order and
        // the completeness of the list are things a test can check. A provider missing from the menu is a
        // provider the user cannot pick; a provider listed twice is one they can add twice by accident.
        val entries = CompressionSettings.addProviderMenu(freeOnly = false)
        val headings = entries.filterIsInstance<PresetMenuEntry.Heading>().map { it.text }
        assertEquals(2, headings.size)
        assertTrue("the free group comes first", headings[0].startsWith("Free"))
        assertTrue("the paid group comes second", headings[1].startsWith("Paid"))

        val offered = entries.filterIsInstance<PresetMenuEntry.Provider>().map { it.preset.id }
        assertEquals("every preset is offered once", presets.map { it.id }, offered)
        assertEquals("web-tab stays last", "web-tab", offered.last())
    }

    @Test
    fun freeOnlyModeHidesPaidProvidersButKeepsTheKeylessMode() {
        val entries = CompressionSettings.addProviderMenu(freeOnly = true)
        val offered = entries.filterIsInstance<PresetMenuEntry.Provider>().map { it.preset.id }
        assertTrue("no paid provider is offered", offered.none { it in setOf("openai", "anthropic", "xai", "kilo") })
        assertTrue("the free ones are all there", offered.containsAll(CompressionSettings.FREE_PRESETS.map { it.id }))
        assertTrue(
            "the keyless mode survives free-only, since it needs no key at all",
            offered.last() == "web-tab"
        )
        val headings = entries.filterIsInstance<PresetMenuEntry.Heading>().map { it.text }
        assertEquals("no paid heading in free-only mode", 1, headings.size)
    }
    @Test
    fun aPresetThatStillCarriesAPlaceholderIsSkippedNotSent() {
        // r180: Cloudflare's endpoint embeds the account id, so the preset ships as a template. An unreplaced
        // `{account_id}` must never reach the chain — it is a host that cannot exist, and a request to it would
        // look like a provider failure rather than a setting the user has not finished.
        val settings = CompressionSettings(
            baseUrl = "https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/v1",
            apiKey = "cf-key",
            modelName = "@cf/meta/llama-3.1-8b-instruct"
        )
        assertTrue(
            "an unfinished placeholder must not be offered",
            CompressionSettings.failoverChain(settings).none { it.baseUrl.contains("{") }
        )

        val finished = settings.copy(
            baseUrl = "https://api.cloudflare.com/client/v4/accounts/abc123/ai/v1"
        )
        assertTrue(
            "once the account id is filled in the endpoint is used",
            CompressionSettings.failoverChain(finished).any { it.baseUrl.contains("abc123") }
        )
    }

    @Test
    fun anUnfinishedPlaceholderIsNamedAsTheReasonRatherThanNoProvider() {
        val settings = CompressionSettings(
            baseUrl = "https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/v1",
            apiKey = "cf-key",
            modelName = "@cf/meta/llama-3.1-8b-instruct"
        )
        assertTrue(CompressionSettings.hasUnfinishedPlaceholder(settings))

        val finished = settings.copy(baseUrl = "https://api.cloudflare.com/client/v4/accounts/abc/ai/v1")
        assertTrue(!CompressionSettings.hasUnfinishedPlaceholder(finished))
    }


    @Test
    fun everyPresetInTheListAppearsInTheAddProviderMenu() {
        // r191: he opened the app and could not find providers I had said were added. The source has 29 presets; this
        // pins that the menu a user actually opens offers every one of them, in one of its three groups. A preset
        // that is in PRESETS and not in the menu is a provider nobody can select.
        val menu = CompressionSettings.addProviderMenu(freeOnly = false)
        val offered = menu.filterIsInstance<PresetMenuEntry.Provider>().map { it.preset.id }
        assertEquals(CompressionSettings.PRESETS.size, offered.size)
        assertTrue(
            "missing from the menu: " + (CompressionSettings.PRESETS.map { it.id } - offered.toSet()),
            offered.containsAll(CompressionSettings.PRESETS.map { it.id })
        )
        assertEquals("no duplicates", offered.size, offered.toSet().size)
    }

    @Test
    fun freeOnlyStillOffersEveryFreePresetAndTheKeylessOne() {
        // The same completeness under the switch, because that is the mode a user who will not pay is in.
        val menu = CompressionSettings.addProviderMenu(freeOnly = true)
        val offered = menu.filterIsInstance<PresetMenuEntry.Provider>().map { it.preset.id }
        assertTrue(offered.containsAll(CompressionSettings.FREE_PRESETS.map { it.id }))
        assertTrue(
            "the keyless mode must never be hidden",
            offered.any { id -> CompressionSettings.PRESETS.first { it.id == id }.summarizationMode != SummarizationMode.EXTERNAL_API }
        )
    }
}
