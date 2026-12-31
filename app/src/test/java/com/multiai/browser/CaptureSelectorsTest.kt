package com.multiai.browser

import com.multiai.browser.scraper.CaptureSelectors
import com.multiai.browser.scraper.ScraperConfigRepository
import com.multiai.browser.scraper.ScraperProfile
import com.multiai.browser.scraper.TranscriptExtractor
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r310: row 1 of the comparison map, the capture side.
 *
 * The extraction path already read a versioned table; the selectors that decide which nodes are turns while
 * the page is scrolled were string literals inside the injected script, so a provider redesign meant editing
 * `TranscriptExtractor.kt`. These tests hold the three things the round claims:
 *
 * 1. The baseline is exactly the string that was inline before the round, so the move changed nothing.
 *    -> `theBaselineIsExactlyTheStringThatWasInlineInTheScript`, `theScriptCarriesTheBaselineFromTheTable`.
 * 2. A provider release is one entry in `scraper_profiles.json`, and a page that matches no entry keeps the
 *    baseline. -> `aProviderReleaseIsOneEntryAndTheNewestMatchingRowWins`, `aPageThatMatchesNoRowGetsTheBaseline`.
 * 3. A bad entry fails at load with a message naming the row and the field, not silently at capture.
 *    -> `aBadCaptureRowStopsTheLoadAndSaysWhichRowAndField`, `anUnusableEditedFileFallsBackToTheBundledTable`.
 *
 * The JSON is read from disk because a JVM unit test has no AssetManager, the same way
 * `ExclusionDiscoveryTest` reads it.
 */
class CaptureSelectorsTest {

    private val profilesFile = repoFile("src/main/assets/scraper_profiles.json")

    private fun repoFile(relative: String): File {
        val root = File(System.getProperty("user.dir") ?: ".")
        val candidates = listOf(
            File(relative),
            File(root, relative),
            File(root, "app/$relative"),
            File(root.parentFile ?: root, "app/$relative")
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError(
                "could not find $relative from ${root.absolutePath}; tried " +
                    candidates.joinToString { it.absolutePath }
            )
    }

    private fun profile() = ScraperProfile(
        providerId = "chatgpt",
        displayName = "ChatGPT",
        hostPatterns = listOf("chatgpt.com"),
        messageTurnSelector = "[data-turn]",
        userMessageSelector = "[data-turn='user']",
        assistantMessageSelector = "[data-turn='assistant']",
        codeBlockSelector = "pre code",
        stripSelectors = emptyList()
    )

    private fun row(label: String, releasedAt: String, turn: String) = CaptureSelectors(
        label = label,
        releasedAt = releasedAt,
        turnSelector = turn,
        scrollRootSelector = "main"
    )

    // ── 1. the baseline is the string that was inline ────────────────────────────────────────────────

    @Test
    fun theBaselineIsExactlyTheStringThatWasInlineInTheScript() {
        // Copied from the literal that buildManualCaptureScript carried before r310. If someone "tidies"
        // the baseline, this fails rather than the capture quietly watching different nodes.
        assertEquals(
            "[data-turn-key], [data-turn-id-container], article[data-testid^=\"conversation-turn-\"]",
            CaptureSelectors.SHIPPED.turnSelector
        )
        assertEquals(
            "[data-app-action-timeline-scroll], [data-scroll-root], main, " +
                "[class*=\"overflow-y-auto\"], [class*=\"overflow-auto\"]",
            CaptureSelectors.SHIPPED.scrollRootSelector
        )
        // The two the hydration scripts use, kept in the same generation so the app has one description
        // of what a turn looks like rather than three.
        assertEquals(
            "[role=\"progressbar\"], mat-spinner, .loading, [aria-busy=\"true\"], " +
                "[data-chatgpt-conversation-selection-target] > div > [role=\"status\"]",
            CaptureSelectors.SHIPPED.spinnerSelector
        )
        assertEquals(
            listOf(
                "[data-testid*=\"conversation-start\" i]",
                "[data-testid*=\"start-of-conversation\" i]",
                "[data-testid*=\"history-start\" i]",
                "[data-testid*=\"chat-beginning\" i]"
            ),
            CaptureSelectors.SHIPPED.historyStartSelectors
        )
        assertTrue(CaptureSelectors.SHIPPED.isUsable())
    }

    @Test
    fun theScriptCarriesTheBaselineFromTheTable() {
        val script = TranscriptExtractor.buildManualCaptureScript(profile(), "ses_1")

        // No literal assignment left: the script asks the config for the selector.
        assertFalse(
            "the turn selector must not be a literal in the script",
            script.contains("var TURN_SELECTOR = '")
        )
        assertTrue(script.contains("var TURN_SELECTOR = CAPTURE.turnSelector;"))
        assertTrue(script.contains("var SCROLL_ROOT_SELECTOR = CAPTURE.scrollRootSelector;"))
        assertTrue(script.contains("document.querySelectorAll(SCROLL_ROOT_SELECTOR)"))

        // And the baseline itself travels in the config the script reads, so the page uses the same string
        // this test pinned above.
        assertTrue(script.contains(JSONObject.quote(CaptureSelectors.SHIPPED.turnSelector)))
        assertTrue(script.contains(JSONObject.quote(CaptureSelectors.SHIPPED.scrollRootSelector)))
    }

    @Test
    fun aProfileWithNoRowsEmitsNoResolverForThem() {
        val script = TranscriptExtractor.buildManualCaptureScript(profile(), "ses_2")
        assertFalse(script.contains("\"captureVersions\":"))
        // The baseline is still there, which is what every page gets today.
        assertTrue(script.contains("\"capture\":{"))
    }

    // ── 2. a release is an entry, and no match means the baseline ────────────────────────────────────

    @Test
    fun aProviderReleaseIsOneEntryAndTheNewestMatchingRowWins() {
        val older = row("2026-03-legacy", "2026-03", "article.turn")
        val newer = row("2026-12-redesign", "2026-12", "[data-turn-v2]")
        val script = TranscriptExtractor.buildManualCaptureScript(
            profile = profile().copy(captureVersions = listOf(older, newer)),
            sessionId = "ses_3"
        )

        assertTrue(script.contains("\"captureVersions\":["))
        val newerAt = script.indexOf("2026-12-redesign")
        val olderAt = script.indexOf("2026-03-legacy")
        assertTrue("both labels must be present", newerAt >= 0 && olderAt >= 0)
        assertTrue("newest must be emitted first", newerAt < olderAt)

        // The page decides which one applies, and it is the newest that matches.
        assertEquals(
            older,
            CaptureSelectors.choose(listOf(older, newer), CaptureSelectors.SHIPPED) { it.label == older.label }
        )
    }

    @Test
    fun aPageThatMatchesNoRowGetsTheBaseline() {
        val rows = listOf(row("2026-12-redesign", "2026-12", "[data-turn-v2]"))
        assertEquals(
            "a page no row describes must keep the selectors the app shipped",
            CaptureSelectors.SHIPPED,
            CaptureSelectors.choose(rows, CaptureSelectors.SHIPPED) { false }
        )
    }

    // ── 3. a bad entry fails at load, and says where ─────────────────────────────────────────────────

    private fun configJson(profileExtra: String = "", captureDefaults: String? = null) = """
        {
          "version": 14,
          ${captureDefaults?.let { "\"captureDefaults\": $it," } ?: ""}
          "profiles": [
            {
              "providerId": "chatgpt",
              "displayName": "ChatGPT",
              "hostPatterns": ["chatgpt.com"],
              "messageTurnSelector": "[data-turn]",
              "userMessageSelector": "[data-turn='user']",
              "assistantMessageSelector": "[data-turn='assistant']",
              "codeBlockSelector": "pre code",
              "stripSelectors": []
              $profileExtra
            }
          ]
        }
    """.trimIndent()

    private fun failureMessage(json: String): String = try {
        ScraperConfigRepository.parseConfigJson(json)
        throw AssertionError("this config should not have parsed")
    } catch (e: IllegalArgumentException) {
        e.localizedMessage ?: ""
    }

    @Test
    fun aBadCaptureRowStopsTheLoadAndSaysWhichRowAndField() {
        val noTurn = failureMessage(
            configJson(
                ""","captureVersions": [
                    { "label": "2026-12-redesign", "releasedAt": "2026-12",
                      "turnSelector": "", "scrollRootSelector": "main" }
                ]"""
            )
        )
        assertTrue("must name the profile and the row: $noTurn", noTurn.contains("chatgpt"))
        assertTrue(noTurn.contains("captureVersions[0]"))
        assertTrue("must name the field: $noTurn", noTurn.contains("turnSelector"))

        val badRelease = failureMessage(
            configJson(
                ""","captureVersions": [
                    { "label": "2026-12-redesign", "releasedAt": "December",
                      "turnSelector": "[data-turn-v2]", "scrollRootSelector": "main" }
                ]"""
            )
        )
        assertTrue(badRelease.contains("releasedAt"))

        val noLabel = failureMessage(
            configJson(""","captureVersions": [{ "releasedAt": "2026-12", "turnSelector": "[x]" }]""")
        )
        assertTrue(noLabel.contains("label"))

        val duplicated = failureMessage(
            configJson(
                ""","captureVersions": [
                    { "label": "2026-12-redesign", "releasedAt": "2026-12",
                      "turnSelector": "[data-turn-v2]", "scrollRootSelector": "main" },
                    { "label": "2026-12-redesign", "releasedAt": "2026-11",
                      "turnSelector": "[data-turn-v1]", "scrollRootSelector": "main" }
                ]"""
            )
        )
        assertTrue("two rows with one label is ambiguous: $duplicated", duplicated.contains("two rows labelled"))

        val badDefaults = failureMessage(
            configJson(captureDefaults = """{ "label": "baseline", "releasedAt": "2026-12", "turnSelector": "[x]" }""")
        )
        assertTrue(badDefaults.contains("captureDefaults"))
        assertTrue(badDefaults.contains("scrollRootSelector"))
    }

    @Test
    fun anUnusableEditedFileFallsBackToTheBundledTableAndSaysWhy() {
        val bundled = profilesFile.readText()

        val broken = ScraperConfigRepository.parseWithFallback("{ not json", { bundled })
        assertNotNull("a broken edited file is reported, not swallowed", broken.warning)
        assertTrue(broken.config.profiles.isNotEmpty())

        val good = ScraperConfigRepository.parseWithFallback(bundled, { bundled })
        assertNull("a usable file produces no warning", good.warning)

        val bothBroken = try {
            ScraperConfigRepository.parseWithFallback("{ not json", { "also not json" })
            throw AssertionError("two unreadable tables must not resolve to a config")
        } catch (e: IllegalArgumentException) {
            e.localizedMessage ?: ""
        }
        assertTrue(bothBroken.contains("neither the edited selector file nor the bundled one"))
    }

    // ── the shipped file ─────────────────────────────────────────────────────────────────────────────

    @Test
    fun theShippedFileAndTheKotlinBaselineAgree() {
        val shipped = ScraperConfigRepository.parseConfigJson(profilesFile.readText())

        assertEquals(
            "the file's captureDefaults must be the same generation the app falls back to, " +
                "or the two drift apart quietly",
            CaptureSelectors.SHIPPED,
            shipped.captureDefaults
        )
        // Today no provider has a capture row, which is why this move cannot change what any page gets:
        // the baseline is the only generation that exists.
        val withRows = shipped.profiles.filter { it.captureVersions.isNotEmpty() }.map { it.providerId }
        assertEquals("profiles carrying capture rows: $withRows", emptyList<String>(), withRows)
    }
}
