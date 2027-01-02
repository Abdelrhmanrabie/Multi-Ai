package com.multiai.browser

import com.multiai.browser.data.settings.BackupCooldown
import com.multiai.browser.data.settings.BackupSelector
import com.multiai.browser.data.settings.CompressionSettings
import com.multiai.browser.data.settings.SettingsBackup
import com.multiai.browser.data.settings.SettingsBackupCodec
import com.multiai.browser.data.settings.SettingsBackupResult
import com.multiai.browser.data.settings.SettingsRestore
import com.multiai.browser.data.settings.SavedPrompt
import com.multiai.browser.data.settings.SiteScript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r349: a restore either writes the whole document or writes nothing.
 *
 * The codec decides whether a document is readable; this decides what a refusal costs, and the answer has to be
 * "nothing". The target below records every call, so a refusal that wrote one store fails a test instead of
 * quietly changing a setting on somebody's phone.
 *
 * The two sentences are asserted whole, because the report of what was left alone is the half of this round that
 * a person actually reads.
 */
class SettingsRestoreTest {

    private class RecordingTarget : SettingsRestore.Target {
        val calls = ArrayList<String>()

        override fun putCompression(settings: CompressionSettings) {
            calls.add("compression")
        }

        override fun putProviders(favourites: List<String>, enabled: List<String>, order: List<String>) {
            calls.add("providers")
        }

        override fun putDisplay(textZoomPercent: Int, maxActiveWebViews: Int) {
            calls.add("display")
        }

        override fun putGroups(expanded: List<String>) {
            calls.add("groups")
        }

        override fun putDarkSites(hosts: List<String>) {
            calls.add("darkSites")
        }

        override fun putUserAgentExceptions(json: String) {
            calls.add("userAgentExceptions")
        }

        override fun putCaptureAutoScroll(enabled: Boolean) {
            calls.add("captureAutoScroll")
        }

        override fun putHealedSelectors(selectors: List<BackupSelector>) {
            calls.add("healedSelectors")
        }

        override fun putCooldowns(cooldowns: List<BackupCooldown>) {
            calls.add("cooldowns")
        }

        override fun putSiteScripts(entries: List<SiteScript>) {
            calls.add("siteScripts")
        }

        override fun putPrompts(prompts: List<SavedPrompt>) {
            calls.add("prompts")
        }
    }

    private fun backup() = SettingsBackup(
        compression = CompressionSettings(apiProfiles = emptyList()),
        favouriteProviders = listOf("chatgpt"),
        enabledProviders = listOf("chatgpt"),
        serviceOrder = listOf("chatgpt"),
        textZoomPercent = 110,
        maxActiveWebViews = 3,
        openSettingsGroups = listOf("handoff"),
        darkSiteHosts = listOf("example.invalid"),
        userAgentExceptionsJson = "{}",
        captureAutoScrollEnabled = false,
        healedSelectors = listOf(BackupSelector("gemini", "div.turn", 1L, 9)),
        providerCooldowns = listOf(BackupCooldown("https://a.invalid", 429, 2L, 60_000L)),
        siteScripts = listOf(SiteScript(host = "example.com", css = "body{}", js = "", enabled = true)),
        savedPrompts = listOf(SavedPrompt(id = "prompt_1", title = "Tutor", text = "Explain it plainly."))
    )

    @Test
    fun aRefusedRestoreWritesNothingAtAll() {
        // The codec's own refusal, passed straight through: every store stays as it is, and the sentence the
        // screen shows is the reason the codec gave, not a second one written here.
        val target = RecordingTarget()
        val refused = SettingsBackupCodec.decode("not a backup\n")
        val sentence = SettingsRestore.apply(refused, target)
        assertEquals("no store was written", emptyList<String>(), target.calls)
        assertTrue("the reason is the codec's", sentence.contains("not a MultiAI settings backup"))
    }

    @Test
    fun aFullRestoreWritesEveryStoreAndSaysSo() {
        val target = RecordingTarget()
        val ok = SettingsBackupCodec.decode(SettingsBackupCodec.encode(backup())) as SettingsBackupResult.Ok
        val sentence = SettingsRestore.apply(ok, target)
        assertEquals(
            listOf(
                "compression", "providers", "display", "groups",
                "darkSites", "userAgentExceptions", "captureAutoScroll",
                "healedSelectors", "cooldowns", "siteScripts", "prompts"
            ),
            target.calls
        )
        assertEquals("Settings restored from the backup: all 11 groups.", sentence)
    }

    @Test
    fun aRestoreFromAnOlderFileSkipsTheThreeStoresItCannotCarry() {
        // A v1 document decodes with defaults for the three version-2 stores. Writing those defaults over the
        // person's current ones would be the silent change the round exists to prevent, so the restore must not
        // touch them - and the sentence must name them.
        val v1 = SettingsBackupCodec.encode(backup())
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
        val ok = SettingsBackupCodec.decode(v1) as SettingsBackupResult.Ok
        val target = RecordingTarget()
        val sentence = SettingsRestore.apply(ok, target)
        assertEquals(
            listOf("compression", "providers", "display", "groups", "darkSites", "userAgentExceptions"),
            target.calls
        )
        assertEquals(
            "Settings restored from the backup, except capture.autoScrollEnabled, selectors.healed, cooldowns, " +
                "siteScripts, prompts: this file was written by an older version of the app and does not carry " +
                "them, so they were left as they are.",
            sentence
        )
    }

    @Test
    fun aRestoreFromAVersionTwoFileSkipsTheSiteScriptsAndThePrompts() {
        val v2 = SettingsBackupCodec.encode(backup())
            .split("\n")
            .filter { line -> !line.startsWith("siteScripts") && !line.startsWith("prompts") }
            .joinToString("\n", postfix = "\n")
            .replace("version=${SettingsBackupCodec.VERSION}", "version=2")
        val ok = SettingsBackupCodec.decode(v2) as SettingsBackupResult.Ok
        val target = RecordingTarget()
        val sentence = SettingsRestore.apply(ok, target)
        assertEquals(
            listOf(
                "compression", "providers", "display", "groups", "darkSites",
                "userAgentExceptions", "captureAutoScroll", "healedSelectors", "cooldowns"
            ),
            target.calls
        )
        assertEquals(
            "Settings restored from the backup, except siteScripts, prompts: this file was written by an older " +
                "version of the app and does not carry them, so they were left as they are.",
            sentence
        )
    }

    @Test
    fun aRestoreFromAVersionThreeFileSkipsOnlyThePrompts() {
        // The r350 file: it carries every store r350 shipped, so the library is the only one left alone - and
        // the sentence is the singular one, because there is one store it cannot carry.
        val v3 = SettingsBackupCodec.encode(backup())
            .split("\n")
            .filter { line -> !line.startsWith("prompts") }
            .joinToString("\n", postfix = "\n")
            .replace("version=${SettingsBackupCodec.VERSION}", "version=3")
        val ok = SettingsBackupCodec.decode(v3) as SettingsBackupResult.Ok
        val target = RecordingTarget()
        val sentence = SettingsRestore.apply(ok, target)
        assertEquals(
            listOf(
                "compression", "providers", "display", "groups", "darkSites", "userAgentExceptions",
                "captureAutoScroll", "healedSelectors", "cooldowns", "siteScripts"
            ),
            target.calls
        )
        assertEquals(
            "Settings restored from the backup, except prompts: this file was written by an older version of " +
                "the app and does not carry it, so it was left as it is.",
            sentence
        )
    }
}
