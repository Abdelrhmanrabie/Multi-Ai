package com.multiai.browser

import com.multiai.browser.scraper.ConfigLoadWarning
import com.multiai.browser.scraper.ScraperConfigRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r325: the sentence Settings shows when the selector file was rejected.
 *
 * `ScraperConfigRepository.lastLoadWarning` was set on every rejected load since r310 and read by nothing, so
 * the reason existed and was invisible. The wording is a pure function so it can be pinned here; the row that
 * shows it is Compose and is proven by the build, not by this file.
 *
 * What this does not test, because it cannot without a Context: that `loadConfig` sets the warning. That path is
 * `parseWithFallback`, which `CaptureSelectorsTest` already pins (`broken` gives a config plus a reason, `good`
 * gives a config and no reason).
 */
class ConfigLoadWarningTest {

    @Test
    fun nothingToSayGivesNoRow() {
        assertNull(ConfigLoadWarning.sentence(null))
        assertNull(ConfigLoadWarning.sentence(""))
        assertNull(ConfigLoadWarning.sentence("   \n "))
    }

    @Test
    fun theSentenceCarriesTheParsersOwnReason() {
        val reason = "profile 'chatgpt' captureVersions[1]: 'releasedAt' must be a release month like 2026-12, was 'soon'"
        val sentence = ConfigLoadWarning.sentence(reason)
        assertTrue("the reason must survive verbatim", sentence!!.contains(reason))
        assertTrue(
            "and say that captures still work, which is the first thing the user needs to know",
            sentence.contains("built-in selector table") && sentence.contains("captures still work")
        )
    }

    @Test
    fun theReasonIsTrimmed() {
        val sentence = ConfigLoadWarning.sentence("  bad row  ")
        assertTrue(sentence!!.endsWith("bad row"))
    }

    @Test
    fun theTitleIsTheOneTheScreenShows() {
        assertEquals("Selector file not used", ConfigLoadWarning.TITLE)
    }

    @Test
    fun aBrokenEditableFileYieldsTheReasonTheRowRenders() {
        // The same path the repository takes: an unusable editable file and a bundled table behind it.
        val bundled = java.io.File("src/main/assets/scraper_profiles.json").readText()
        val outcome = ScraperConfigRepository.parseWithFallback("{ this is not json", { bundled })
        assertTrue("the bundled table is still the config", outcome.config.profiles.isNotEmpty())
        val reason = outcome.warning
        assertTrue("the load reported a reason", !reason.isNullOrBlank())
        val sentence = ConfigLoadWarning.sentence(reason)
        assertTrue(sentence!!.contains(reason!!.trim()))
    }
}
