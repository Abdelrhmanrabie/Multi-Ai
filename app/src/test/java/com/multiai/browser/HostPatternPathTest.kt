package com.multiai.browser

import com.multiai.browser.scraper.ScraperConfigRepository
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r322: a host pattern may name a path, and copilot-gh is the one profile that needs it.
 *
 * r299 shipped `copilot-gh` with `hostPatterns: ["github.com"]` and recorded the cost in its own NOTES entry:
 * "`hostPatterns` match hosts, not paths, so there is no narrower pattern to write without inventing one;
 * flagged, not worked around". The effect is that every GitHub page - a repository, an issue, a profile -
 * resolves to a chat profile, so the app can try to read one as a conversation and save an empty or wrong
 * transcript.
 *
 * The evidence for the narrower value is the entry that produced the profile
 * (`app/src/main/assets/provider_catalog.json:2863-2873`, url and freshUrl `https://github.com/copilot`) and
 * the source that URL was read from (Multi-Web-Chat, commit a4d482f, `src-tauri/src/registry.rs:26-28`,
 * `start_url: "https://github.com/copilot"`). It is a path on `github.com`, not a host of its own, so the
 * matcher is what had to learn something new.
 *
 * `noProfileClaimsAGithubRepositoryPage` is the test that fails on the r321 tree: there, `github.com` claims
 * every GitHub URL and a repository page resolves to `copilot-gh`. `everyProfileStillMatchesItsOwnCatalogueUrl`
 * is the other half of the pin: it fails on any tree where the pattern was narrowed but the matcher was not
 * taught paths, because copilot-gh would then not match its own catalogue URL.
 */
class HostPatternPathTest {

    private fun profiles(): JSONObject = JSONObject(File("src/main/assets/scraper_profiles.json").readText())

    private fun catalog(): JSONObject = JSONObject(File("src/main/assets/provider_catalog.json").readText())

    private fun profileRows(): List<JSONObject> {
        val array = profiles().getJSONArray("profiles")
        return (0 until array.length()).map { array.getJSONObject(it) }
    }

    private fun hosts(row: JSONObject): List<String> {
        val array = row.optJSONArray("hostPatterns") ?: return emptyList()
        return (0 until array.length()).map { array.optString(it) }
    }

    /** The profile a URL resolves to by the host rule alone, which is how `getProfile` uses it. */
    private fun profileFor(url: String): String? =
        profileRows()
            .firstOrNull { row -> hosts(row).any { ScraperConfigRepository.matchesHostPattern(url, it) } }
            ?.optString("providerId")

    private fun matches(url: String, pattern: String) =
        ScraperConfigRepository.matchesHostPattern(url, pattern)

    @Test
    fun noProfileClaimsAGithubRepositoryPage() {
        assertEquals(
            "a repository, issue or profile page must resolve to no chat profile",
            emptyList<String>(),
            listOf(
                "https://github.com/torvalds/linux",
                "https://github.com/torvalds/linux/issues/1",
                "https://github.com/settings/tokens",
                "https://github.com/"
            ).mapNotNull { url -> profileFor(url)?.let { "$url -> $it" } }
        )
    }

    @Test
    fun theCopilotChatPathsResolveToCopilotGh() {
        for (url in listOf(
            "https://github.com/copilot",
            "https://github.com/copilot/",
            "https://github.com/copilot/c/1234",
            "https://github.com/copilot?ref=nav"
        )) {
            assertEquals(url, "copilot-gh", profileFor(url))
        }
    }

    @Test
    fun theBundledCopilotProfileCarriesTheNarrowedPattern() {
        val row = profileRows().first { it.optString("providerId") == "copilot-gh" }
        assertEquals(listOf("github.com/copilot"), hosts(row))
        assertEquals("selectors are still unverified against a live page", false, row.optBoolean("selectorsVerified", false))
    }

    @Test
    fun aHostPatternWithoutAPathStillClaimsTheWholeHost() {
        assertTrue(matches("https://copilot.microsoft.com/chat/1", "copilot.microsoft.com"))
        assertTrue(matches("https://sub.copilot.microsoft.com/x", "copilot.microsoft.com"))
        assertTrue(matches("https://copilot.microsoft.com", "www.copilot.microsoft.com"))
        assertFalse(matches("https://copilot.microsoft.com.evil.example/x", "copilot.microsoft.com"))
    }

    @Test
    fun thePathHalfMustEndOnASegmentBoundary() {
        assertTrue(matches("https://github.com/copilot", "github.com/copilot"))
        assertTrue(matches("https://github.com/copilot/", "github.com/copilot"))
        assertTrue(matches("https://github.com/copilot/c/1", "github.com/copilot"))
        assertFalse(matches("https://github.com/copilotx", "github.com/copilot"))
        assertFalse(matches("https://github.com/a/copilot", "github.com/copilot"))
        assertFalse(matches("https://github.com", "github.com/copilot"))
        assertFalse(matches("https://gist.github.com/copilot", "github.com/copilot"))
    }

    @Test
    fun aTrailingSlashNamesTheWholeHost() {
        assertTrue(matches("https://github.com/anything/at/all", "github.com/"))
    }

    @Test
    fun theOauthHostsStillRefuseEveryPattern() {
        assertFalse(matches("https://accounts.google.com/o/oauth2/v2/auth", "google.com"))
        assertFalse(matches("https://login.microsoftonline.com/common/oauth2", "microsoftonline.com"))
    }

    @Test
    fun thePathOfAUrlIsReadWithoutQueryOrFragment() {
        assertEquals("/copilot", ScraperConfigRepository.extractPathFromUrl("https://github.com/copilot?x=1#y"))
        assertEquals("/", ScraperConfigRepository.extractPathFromUrl("https://github.com"))
        assertEquals("", ScraperConfigRepository.extractPathFromUrl(null))
    }

    @Test
    fun everyProfileStillMatchesItsOwnCatalogueUrl() {
        val entries = catalog().getJSONArray("entries")
        val freshUrlById = (0 until entries.length()).associate {
            val entry = entries.getJSONObject(it)
            entry.optString("id") to entry.optString("freshUrl")
        }
        val unmatched = profileRows()
            .filter { it.optString("providerId") != "generic" }
            .filter { row ->
                val freshUrl = freshUrlById[row.optString("providerId")]
                freshUrl.isNullOrBlank() || hosts(row).none { matches(freshUrl, it) }
            }
            .map { it.optString("providerId") }
        assertEquals(
            "a profile whose own catalogue URL does not match its host rule can never be opened from the drawer",
            emptyList<String>(),
            unmatched
        )
    }

    @Test
    fun aRepositoryUrlIsNotAProviderOriginForACopilotTab() {
        // The same rule decides whether a link belongs to the tab's provider (WebViewPool.isProviderOriginForTab),
        // so a repository link from a Copilot tab is no longer treated as the provider's own page.
        assertFalse(matches("https://github.com/torvalds/linux", "github.com/copilot"))
        assertTrue(matches("https://github.com/copilot/c/1", "github.com/copilot"))
    }
}
