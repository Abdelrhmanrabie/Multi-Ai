package com.multiai.browser

import com.multiai.browser.data.settings.ApiProfile
import com.multiai.browser.data.settings.BackupCooldown
import com.multiai.browser.data.settings.BackupSelector
import com.multiai.browser.data.settings.CompressionSettings
import com.multiai.browser.data.settings.ExtractionMode
import com.multiai.browser.data.settings.LlmProviderFormat
import com.multiai.browser.data.settings.SettingsBackup
import com.multiai.browser.data.settings.SavedPrompt
import com.multiai.browser.data.settings.SiteScript
import com.multiai.browser.data.settings.SettingsBackupCodec
import com.multiai.browser.data.settings.SettingsBackupResult
import com.multiai.browser.data.settings.SummarizationMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r275: the settings backup.
 *
 * The fixture is the real object, not a hand-written list: it sets every field of [CompressionSettings] to
 * something other than its default, encodes, decodes, and asserts the two are equal. A field added to the settings
 * later and not carried by the codec comes back as its default, the objects stop being equal, and this test fails
 * without anyone remembering to update it. That is the whole point of writing it this way.
 */
class SettingsBackupTest {

    private fun fullyPopulated(): SettingsBackup = SettingsBackup(
        compression = CompressionSettings(
            summarizationMode = SummarizationMode.EXTERNAL_API,
            summarizerTabId = "claude-2",
            extractionMode = ExtractionMode.ENDPOINT_ONLY,
            providerFormat = LlmProviderFormat.GEMINI_REST,
            baseUrl = "https://example.invalid/v1",
            // The nasty value on purpose: an equals sign, a newline and a backslash all have to survive.
            apiKey = "sk-test=abc\nsecond\\line",
            modelName = "test-model",
            chunkSizeChars = 5_000,
            targetBudgetChars = 9_000,
            autoContinueSameProvider = false,
            freeOnlyMode = true,
            toolCallingEnabled = true,
            inPageToolsEnabled = true,
            inPageToolFullUrlEnabled = true,
            mcpServerUrl = "https://mcp.example.invalid/sse",
            mcpTransport = "sse",
            verbatimTailTurns = 9,
            apiProfiles = listOf(
                ApiProfile(
                    id = "profile-one",
                    name = "First",
                    enabled = false,
                    providerId = "groq",
                    providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                    baseUrl = "https://one.example.invalid/v1",
                    apiKey = "key-one",
                    modelName = "model-one"
                ),
                ApiProfile(
                    id = "profile-two",
                    name = "Second",
                    enabled = true,
                    providerId = "gemini-free",
                    providerFormat = LlmProviderFormat.GEMINI_REST,
                    baseUrl = "https://two.example.invalid/v1",
                    apiKey = "key-two",
                    modelName = "model-two"
                )
            )
        ),
        favouriteProviders = listOf("chatgpt", "claude"),
        enabledProviders = listOf("chatgpt", "claude", "gemini"),
        serviceOrder = listOf("claude", "chatgpt", "gemini"),
        textZoomPercent = 115,
        maxActiveWebViews = 4,
        openSettingsGroups = listOf("handoff", "diagnostics"),
        darkSiteHosts = listOf("example.invalid", "shop.example.invalid"),
        userAgentExceptionsJson = "{\n  \"enabled\": true,\n  \"hosts\": [\"a.invalid\"]\n}",
        // r349: the three stores version 1 could not carry.
        captureAutoScrollEnabled = false,
        healedSelectors = listOf(
            BackupSelector(
                providerId = "gemini",
                selector = "div[data-turn-id]",
                savedAtEpochMs = 1_766_000_000_000L,
                turnsSeen = 24
            )
        ),
        siteScripts = listOf(
            SiteScript(
                host = "example.com",
                css = "body { color: red; }",
                js = "window.multiai = 1;",
                enabled = false
            )
        ),
        // r351: the nasty prompt on purpose - straight quotes, a curly quote, two newlines and a backslash, so
        // the prompt group's escaping is asserted by the round trip rather than trusted.
        savedPrompts = listOf(
            SavedPrompt(
                id = "prompt_1",
                title = "Explain it \"simply\"",
                text = "You are a patient tutor.\n\nExplain \"the thing\" in plain words.\n" +
                    "Use one example, e.g. C:\\temp, and stop.",
                category = "Coding",
                pinned = true
            )
        ),
        providerCooldowns = listOf(
            BackupCooldown(
                baseUrl = "https://generativelanguage.googleapis.com",
                status = 429,
                atEpochMs = 1_766_000_100_000L,
                retryAfterMs = 900_000L
            ),
            BackupCooldown(
                baseUrl = "https://api.groq.com",
                status = 402,
                atEpochMs = 1_766_000_200_000L,
                retryAfterMs = null
            )
        )
    )

    private fun decode(text: String): SettingsBackupResult = SettingsBackupCodec.decode(text)

    @Test
    fun aFullyPopulatedBackupComesBackEqual() {
        val original = fullyPopulated()
        val result = decode(SettingsBackupCodec.encode(original))
        assertTrue("the backup did not decode: $result", result is SettingsBackupResult.Ok)
        assertEquals(original, (result as SettingsBackupResult.Ok).backup)
    }

    @Test
    fun theNastyValuesSurviveExactly() {
        val original = fullyPopulated()
        val restored = (decode(SettingsBackupCodec.encode(original)) as SettingsBackupResult.Ok).backup
        assertEquals(original.compression.apiKey, restored.compression.apiKey)
        assertEquals(original.userAgentExceptionsJson, restored.userAgentExceptionsJson)
        assertEquals(original.compression.baseUrl, restored.compression.baseUrl)
        // r351: the prompt's quotes, newlines and backslash come back byte for byte.
        assertEquals(original.savedPrompts, restored.savedPrompts)
        assertEquals(original.savedPrompts[0].text, restored.savedPrompts[0].text)
    }

    @Test
    fun anEmptyBackupRoundTripsToo() {
        val empty = SettingsBackup(
            compression = CompressionSettings(apiProfiles = emptyList()),
            favouriteProviders = emptyList(),
            enabledProviders = emptyList(),
            serviceOrder = emptyList(),
            textZoomPercent = 100,
            maxActiveWebViews = 2,
            openSettingsGroups = emptyList(),
            darkSiteHosts = emptyList(),
            userAgentExceptionsJson = ""
        )
        val result = decode(SettingsBackupCodec.encode(empty))
        assertTrue(result is SettingsBackupResult.Ok)
        assertEquals(empty, (result as SettingsBackupResult.Ok).backup)
    }

    @Test
    fun aFileFromANewerBuildIsRefusedRatherThanHalfApplied() {
        val text = SettingsBackupCodec.encode(fullyPopulated())
            .replace("version=${SettingsBackupCodec.VERSION}", "version=${SettingsBackupCodec.VERSION + 1}")
        val result = decode(text)
        assertTrue(result is SettingsBackupResult.Refused)
        assertTrue(
            "the refusal must say the version, not just 'failed'",
            (result as SettingsBackupResult.Refused).reason.contains("version")
        )
    }

    @Test
    fun aFieldThisBuildDoesNotKnowIsRefused() {
        val text = SettingsBackupCodec.encode(fullyPopulated()) + "compression.aFieldFromTheFuture=1\n"
        val result = decode(text)
        assertTrue(result is SettingsBackupResult.Refused)
        assertTrue(
            "the refusal must name the field",
            (result as SettingsBackupResult.Refused).reason.contains("compression.aFieldFromTheFuture")
        )
    }

    @Test
    fun aFileMissingAFieldIsRefused() {
        val lines = SettingsBackupCodec.encode(fullyPopulated())
            .split("\n")
            .filter { it.isNotEmpty() && !it.startsWith("compression.apiKey=") }
        val result = decode(lines.joinToString("\n", postfix = "\n"))
        assertTrue(result is SettingsBackupResult.Refused)
        assertTrue(
            "the refusal must name the field it wanted",
            (result as SettingsBackupResult.Refused).reason.contains("compression.apiKey")
        )
    }

    @Test
    fun somethingThatIsNotABackupIsRefusedBeforeAnythingElse() {
        assertTrue(decode("hello\n") is SettingsBackupResult.Refused)
        assertTrue(decode("") is SettingsBackupResult.Refused)
    }

    @Test
    fun aFileFromTheOlderVersionRestoresWhatItCarriesAndNamesWhatItCannot() {
        // A v1 file is the v2 document with the three version-2 groups removed and version=1: exactly what a
        // backup taken before this round looks like. It is read, its own fields come back, and the three stores
        // it never had are named instead of being filled with defaults and called restored.
        val original = fullyPopulated()
        val v1 = SettingsBackupCodec.encode(original)
            .split("\n")
            .filter { line ->
                !line.startsWith("capture.autoScrollEnabled=") &&
                    !line.startsWith("selectors.healed") &&
                    !line.startsWith("cooldowns.") &&
                    !line.startsWith("siteScripts") &&
                    !line.startsWith("prompts")
            }
            .joinToString("\n", postfix = "\n")
            .replace("version=${SettingsBackupCodec.VERSION}", "version=1")
        val result = decode(v1)
        assertTrue("the older file was refused: $result", result is SettingsBackupResult.Ok)
        val ok = result as SettingsBackupResult.Ok
        assertEquals(
            listOf(
                SettingsBackupCodec.LABEL_CAPTURE_SCROLL,
                SettingsBackupCodec.LABEL_SELECTORS,
                SettingsBackupCodec.LABEL_COOLDOWNS,
                SettingsBackupCodec.LABEL_SITE_SCRIPTS,
                SettingsBackupCodec.LABEL_PROMPTS
            ),
            ok.leftAlone
        )
        assertEquals(original.compression, ok.backup.compression)
        assertEquals(original.favouriteProviders, ok.backup.favouriteProviders)
        assertEquals(original.textZoomPercent, ok.backup.textZoomPercent)
        // The three it cannot carry decode to their defaults - which is why the restore must skip them.
        assertEquals(emptyList<BackupSelector>(), ok.backup.healedSelectors)
        assertEquals(emptyList<BackupCooldown>(), ok.backup.providerCooldowns)
    }

    @Test
    fun aFileFromVersionTwoLeavesTheSiteScriptsAndThePromptsAlone() {
        // The r349 file: it has the capture preference, the selectors and the cooldowns, and predates r350 and
        // r351. It restores those and names the two stores it cannot carry.
        val v2 = SettingsBackupCodec.encode(fullyPopulated())
            .split("\n")
            .filter { line -> !line.startsWith("siteScripts") && !line.startsWith("prompts") }
            .joinToString("\n", postfix = "\n")
            .replace("version=${SettingsBackupCodec.VERSION}", "version=2")
        val ok = decode(v2) as SettingsBackupResult.Ok
        assertEquals(
            listOf(SettingsBackupCodec.LABEL_SITE_SCRIPTS, SettingsBackupCodec.LABEL_PROMPTS),
            ok.leftAlone
        )
        assertEquals(emptyList<SiteScript>(), ok.backup.siteScripts)
        assertEquals(emptyList<SavedPrompt>(), ok.backup.savedPrompts)
    }

    @Test
    fun aFileFromVersionThreeLeavesOnlyThePromptsAlone() {
        // The r350 file: everything r350 shipped is in it, so only the prompt library is missing. This is the
        // one older version whose restore must not touch the library, and must say so in the singular.
        val v3 = SettingsBackupCodec.encode(fullyPopulated())
            .split("\n")
            .filter { line -> !line.startsWith("prompts") }
            .joinToString("\n", postfix = "\n")
            .replace("version=${SettingsBackupCodec.VERSION}", "version=3")
        val ok = decode(v3) as SettingsBackupResult.Ok
        assertEquals(listOf(SettingsBackupCodec.LABEL_PROMPTS), ok.leftAlone)
        assertEquals(emptyList<SavedPrompt>(), ok.backup.savedPrompts)
        assertEquals(fullyPopulated().siteScripts, ok.backup.siteScripts)
    }

    @Test
    fun aVersionFourFileRestoresPromptsWithDefaultCategoryAndPinnedState() {
        val v4 = SettingsBackupCodec.encode(fullyPopulated())
            .split("\n")
            .filter { line -> !line.startsWith("prompts.0.category=") && !line.startsWith("prompts.0.pinned=") }
            .joinToString("\n", postfix = "\n")
            .replace("version=${SettingsBackupCodec.VERSION}", "version=4")
        val result = decode(v4)
        assertTrue("the v4 file was refused: $result", result is SettingsBackupResult.Ok)
        val ok = result as SettingsBackupResult.Ok
        assertEquals(emptyList<String>(), ok.leftAlone)
        val prompt = ok.backup.savedPrompts.single()
        assertEquals(SavedPrompt.DEFAULT_CATEGORY, prompt.category)
        assertTrue(!prompt.pinned)
        assertEquals(fullyPopulated().savedPrompts.single().text, prompt.text)
    }

    @Test
    fun aCurrentVersionFileMissingPromptCategoryOrPinnedIsRefused() {
        val withoutCategory = SettingsBackupCodec.encode(fullyPopulated())
            .split("\n")
            .filter { line -> !line.startsWith("prompts.0.category=") }
            .joinToString("\n", postfix = "\n")
        val result = decode(withoutCategory)
        assertTrue(result is SettingsBackupResult.Refused)
        assertTrue((result as SettingsBackupResult.Refused).reason.contains("prompts.0.category"))
    }

    @Test
    fun aFileOfThisVersionCarriesNothingAsLeftAlone() {
        val result = decode(SettingsBackupCodec.encode(fullyPopulated())) as SettingsBackupResult.Ok
        assertEquals(emptyList<String>(), result.leftAlone)
    }

    @Test
    fun theFileNamesEveryStoreTheAppKeeps() {
        // The document's own shape, asserted once so a store dropped from the backup is visible here as well as
        // in the round trip: the provider lists, the display settings, the group state, the dark-mode exceptions.
        val text = SettingsBackupCodec.encode(fullyPopulated())
        for (key in listOf(
            "providers.favourites.count",
            "providers.enabled.count",
            "providers.serviceOrder.count",
            "display.textZoomPercent",
            "display.maxActiveWebViews",
            "settingsGroups.expanded.count",
            "darkSites.hosts.count",
            "userAgentExceptions.json",
            "capture.autoScrollEnabled",
            "selectors.healed.count",
            "cooldowns.count",
            "siteScripts.count",
            "prompts.count",
            "prompts.0.category",
            "prompts.0.pinned"
        )) {
            assertTrue("the backup does not carry $key", text.contains(key))
        }
    }
}
