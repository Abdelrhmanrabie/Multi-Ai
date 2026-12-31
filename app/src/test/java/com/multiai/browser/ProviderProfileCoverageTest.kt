package com.multiai.browser

import com.multiai.browser.data.catalog.ProviderCatalogLoader
import com.multiai.browser.scraper.ScraperConfigRepository
import com.multiai.browser.scraper.ScraperProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r253: the profile file has to cover the presets the app offers.
 *
 * Before this round the file carried six profiles (five named plus `generic`) while `AiPreset` offered
 * twenty-one ids, so sixteen providers were scraped with the generic selectors and nothing in the build
 * said so. The gap was invisible in the code and only visible on a phone, which is the worst place to find
 * it. These tests make it a build failure instead.
 *
 * The rule the tests enforce is deliberately not "every provider has a profile": ten have no selector
 * evidence in any project these rounds read, and inventing selectors for them would fail silently on his
 * device. So the rule is "every provider is either profiled or listed here as generic with a reason", and
 * the list is checked against the catalog in both directions so it cannot rot in silence.
 *
 * The shipped JSON is read from disk rather than from an Android asset, because a JVM unit test has no
 * AssetManager.
 *
 * r261: the ids come from the provider catalog instead of from the enum that used to live in `AiTab.kt`.
 * That widens this test by three providers (Lumo, Dola, Google AI Studio), which is the point of the round:
 * the coverage rule now covers every provider the app can open.
 */
class ProviderProfileCoverageTest {

    private val profilesFile = repoFile("src/main/assets/scraper_profiles.json")
    private val catalogFile = repoFile("src/main/assets/provider_catalog.json")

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

    /** Every provider the app can open, from the catalog (r261). */
    private fun providerIds(): List<String> =
        ProviderCatalogLoader.parse(catalogFile.readText()).entries.map { it.id }

    private fun shippedProfiles(): List<ScraperProfile> =
        ScraperConfigRepository.parseConfigJson(profilesFile.readText()).profiles

    private fun catalogEntries() =
        ProviderCatalogLoader.parse(catalogFile.readText()).entries

    @Test
    fun theShippedFileParsesAndCarriesEveryProfile() {
        val config = ScraperConfigRepository.parseConfigJson(profilesFile.readText())
        // Counted from the file itself rather than pinned as a literal: every provider pack moves the
        // number, and a literal only teaches the next round to edit a test. What this still catches is the
        // failure it was written for - a parser that silently drops profiles the JSON actually carries.
        val rawCount = org.json.JSONObject(profilesFile.readText()).getJSONArray("profiles").length()
        assertEquals("profiles in ${profilesFile.name}", rawCount, config.profiles.size)
        // Bumped by every round that edits the file; the point is that the shipped JSON and the
        // parser agree on a version, not that the number never moves.
        // r310: the file moved to 14 for the captureDefaults block. The pin follows the shipped file -
        // a version bump is a deliberate change to the asset, not a behaviour a round may drift.
        assertEquals("schema version", 14, config.version)
    }

    @Test
    fun providerIdsAreUnique() {
        val ids = shippedProfiles().map { it.providerId }
        assertEquals("duplicate providerId in ${profilesFile.name}: $ids", ids.size, ids.toSet().size)
    }

    /**
     * r266: the catalog is aihub's `ais.json` now, 162 entries plus the nine providers we kept that their
     * file does not name. The old rule ("every provider is either profiled or listed here as generic with a
     * reason") cannot survive 153 generic entries written as prose, and a 153-line reason map would be a
     * second list to rot. The rule that still means something is the join: every entry either names a
     * profile that exists, or names `generic`, and every profile in the file is claimed by at least one
     * entry. A profile nothing uses is dead selectors; a profileId nothing defines is a tab that cannot
     * capture.
     */
    @Test
    fun everyEntryEitherNamesAProfileThatExistsOrFallsBackToGeneric() {
        val profiles = shippedProfiles().map { it.providerId }.toSet()
        val entries = catalogEntries()
        assertTrue(
            "expected at least 162 entries, parsed ${entries.size}",
            entries.size >= 162
        )
        val unknown = entries.filter {
            it.profileId != ScraperProfile.GENERIC_PROFILE_ID && it.profileId !in profiles
        }
        assertTrue(
            "entries naming a profile that does not exist: " +
                unknown.map { "${it.id}->${it.profileId}" },
            unknown.isEmpty()
        )
    }

    @Test
    fun everyProfileIsClaimedByAtLeastOneEntry() {
        val claimed = catalogEntries().map { it.profileId }.toSet()
        for (profile in shippedProfiles()) {
            if (profile.providerId == ScraperProfile.GENERIC_PROFILE_ID) continue
            assertTrue(
                "profile ${profile.providerId} is not used by any catalog entry",
                profile.providerId in claimed
            )
        }
    }

    @Test
    fun profiledEntriesAndGenericEntriesAccountForTheWholeCatalogue() {
        val entries = catalogEntries()
        val profiled = entries.filter { it.profileId != ScraperProfile.GENERIC_PROFILE_ID }
        // A floor, not a literal: r288 took the profiled entries from 17 to 26 and r289 to 38, and each pack
        // is allowed to move it. What must not happen is profiled entries quietly falling back to generic.
        assertTrue(
            "entries with a real profile: " + profiled.map { "${it.id}->${it.profileId}" },
            profiled.size >= 38
        )
        assertEquals(
            "everything else has to be generic rather than pointing at nothing",
            entries.size - profiled.size,
            entries.count { it.profileId == ScraperProfile.GENERIC_PROFILE_ID }
        )
    }

    @Test
    fun everyProfileCarriesTheSelectorsTheExtractorUses() {
        for (profile in shippedProfiles()) {
            assertTrue("${profile.providerId}: providerId blank", profile.providerId.isNotBlank())
            assertTrue("${profile.providerId}: displayName blank", profile.displayName.isNotBlank())
            // The generic profile is the catch-all: it deliberately matches any host, so it is the one
            // profile that must NOT be required to name hosts.
            if (profile.providerId != "generic") {
                assertTrue("${profile.providerId}: no host patterns", profile.hostPatterns.isNotEmpty())
            }
            assertTrue("${profile.providerId}: no turn selector", profile.messageTurnSelector.isNotBlank())
            assertTrue("${profile.providerId}: no user selector", profile.userMessageSelector.isNotBlank())
            assertTrue(
                "${profile.providerId}: no assistant selector, which reads the user's own words back",
                profile.assistantMessageSelector.isNotBlank()
            )
            assertTrue("${profile.providerId}: no code block selector", profile.codeBlockSelector.isNotBlank())
            assertTrue("${profile.providerId}: no strip selectors", profile.stripSelectors.isNotEmpty())
            assertTrue("${profile.providerId}: no input selectors", profile.inputSelectors.isNotEmpty())
        }
    }
}
