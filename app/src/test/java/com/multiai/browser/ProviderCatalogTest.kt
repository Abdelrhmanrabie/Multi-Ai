package com.multiai.browser

import com.multiai.browser.data.catalog.ProviderCatalog
import com.multiai.browser.data.catalog.ProviderCatalogLoader
import com.multiai.browser.data.catalog.ProviderDot
import com.multiai.browser.data.catalog.ProviderDotSource
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r259: the provider catalog and the drawer's ordering.
 *
 * The test that matters most here is [everyProfileIdHasACatalogEntry]. The catalog's `id` and
 * `scraper_profiles.json`'s `providerId` are two lists that have to agree, and nothing in the type system makes
 * them agree: a provider added to one and not the other degrades silently to the generic profile, which looks
 * like a working provider that reads nothing. This is the pairing test that stops that.
 *
 * `generic` is exempt from the pairing in both directions, because it is a profile and not a provider: it must
 * not appear in the catalog, and its absence there is not a missing entry. That distinction is written into the
 * assertions rather than assumed, because assuming it is exactly what broke a test two rounds ago.
 */
class ProviderCatalogTest {

    private val catalogFile = repoFile("src/main/assets/provider_catalog.json")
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

    private fun catalog() = ProviderCatalogLoader.parse(catalogFile.readText())

    private fun profileIds(): Set<String> {
        val root = JSONObject(profilesFile.readText())
        val array = root.getJSONArray("profiles")
        return (0 until array.length())
            .mapNotNull { array.optJSONObject(it)?.optString("providerId")?.takeIf { id -> id.isNotBlank() } }
            .toSet()
    }

    @Test
    fun theShippedCatalogParses() {
        val catalog = catalog()
        // r266: the catalog is aihub's ais.json (162 entries) plus the nine providers we kept that their
        // file does not name, in their ten categories plus one "ours only" group.
        // r337: 172 - chathub is the tenth "ours only" entry, so their file's 162 are untouched below.
        assertEquals("entries in provider_catalog.json", 172, catalog.entries.size)
        assertEquals(
            "their ten categories in their order, then the nine we kept",
            listOf(
                "chatbot", "music generator", "voice generator", "video generator", "writing helper",
                "research assistant", "translator", "presentation maker", "image generator",
                "many in one", "ours only"
            ),
            catalog.groupOrder
        )
        assertEquals(
            "labels are their names, exactly as given, so they are unique too",
            catalog.entries.size,
            catalog.entries.map { it.label }.toSet().size
        )
        for (entry in catalog.entries) {
            assertTrue("${entry.id}: url is not https", entry.url.startsWith("https://"))
            assertTrue("${entry.id}: blank label", entry.label.isNotBlank())
            assertTrue("${entry.id}: blank url", entry.url.isNotBlank())
            assertTrue("${entry.id}: unknown pricing", entry.pricing.isNotBlank())
            assertTrue("${entry.id}: unknown privacy", entry.privacy.isNotBlank())
        }
        assertEquals(
            "the ten we kept, which their file does not name",
            listOf(
                "pi", "phind", "v0", "cerebras", "felo", "liner", "copilot-gh", "joyland",
                "gemini-cloud-assist", "chathub"
            ),
            catalog.entries.filter { it.group == "ours only" }.map { it.id }
        )
        assertEquals(
            "their file's own count, untouched",
            162,
            catalog.entries.count { it.group != "ours only" }
        )
        assertEquals("every id is unique", catalog.entries.size, catalog.ids().size)
        assertTrue("the file declares a group order", catalog.groupOrder.isNotEmpty())
    }

    @Test
    fun everyProfileIdHasACatalogEntry() {
        val catalog = catalog()
        val missing = profileIds()
            .filter { it != ProviderCatalog.GENERIC_PROFILE_ID }
            .filter { it !in catalog.ids() }
        assertTrue(
            "profiles with no catalog entry, so no provider row can ever open them: $missing",
            missing.isEmpty()
        )
    }

    @Test
    fun genericIsAProfileAndNeverAProvider() {
        assertFalse(
            "generic must not be a provider row",
            ProviderCatalog.GENERIC_PROFILE_ID in catalog().ids()
        )
    }

    @Test
    fun anEntryThatNamesAProfileNamesOneThatExists() {
        val catalog = catalog()
        val profiles = profileIds()
        for (entry in catalog.entries) {
            if (!entry.hasOwnProfile()) continue
            assertTrue(
                "${entry.id} claims profile '${entry.profileId}', which scraper_profiles.json does not define",
                entry.profileId in profiles
            )
            // A profile may legitimately be shared: their catalogue lists ChatGPT Translate as a separate
            // site, and the profile it needs is chatgpt's. What must never happen is an entry whose id IS a
            // profile pointing at a different one, because then its own selectors would go silently unused.
            if (entry.id in profiles) {
                assertEquals(
                    "${entry.id} is itself a profile but points at '${entry.profileId}'",
                    entry.id,
                    entry.profileId
                )
            }
        }
    }

    @Test
    fun accentsAreWellFormedHex() {
        for (entry in catalog().entries) {
            val accent = entry.accent ?: continue
            assertTrue("${entry.id} accent '$accent' is not #RRGGBB", Regex("^#[0-9A-Fa-f]{6}$").matches(accent))
        }
    }

    @Test
    fun favouritesComeFirstInCatalogOrder() {
        val catalog = catalog()
        val shelves = ProviderCatalogLoader.arrange(
            catalog,
            favourites = setOf("zai", "chatgpt")
        )
        assertEquals(listOf("chatgpt", "zai"), shelves.favourites.map { it.id })
        assertTrue(
            "a favourite must not also appear in the body",
            shelves.groups.flatMap { it.entries }.none { it.id == "chatgpt" || it.id == "zai" }
        )
    }

    @Test
    fun theRecentShelfIsCappedAndExcludesFavourites() {
        val catalog = catalog()
        val shelves = ProviderCatalogLoader.arrange(
            catalog,
            favourites = setOf("claude"),
            recent = listOf("claude", "grok", "kimi", "qwen", "poe", "pi", "you")
        )
        assertEquals("recent is capped", ProviderCatalogLoader.RECENT_CAP, shelves.recent.size)
        assertEquals(listOf("grok", "kimi", "qwen", "poe", "pi"), shelves.recent.map { it.id })
        assertTrue(shelves.recent.none { it.id == "claude" })
    }

    @Test
    fun theBodyFollowsTheDeclaredGroupOrderAndIsAlphabeticalInside() {
        val catalog = catalog()
        val shelves = ProviderCatalogLoader.arrange(catalog)
        val titles = shelves.groups.map { it.title }
        assertEquals(catalog.groupOrder.filter { it in titles }, titles)
        for (group in shelves.groups) {
            val labels = group.entries.map { it.label.lowercase() }
            assertEquals("${group.title} is not alphabetical", labels.sorted(), labels)
        }
    }

    @Test
    fun searchFiltersEveryShelfAndTheBody() {
        val catalog = catalog()
        val shelves = ProviderCatalogLoader.arrange(catalog, query = "clau")
        val shown = shelves.allEntries().map { it.id }
        assertEquals(listOf("claude"), shown)

        val blank = ProviderCatalogLoader.arrange(catalog, query = "   ")
        assertEquals("a blank query shows everything", catalog.entries.size, blank.allEntries().size)
    }

    @Test
    fun aManualOrderOverridesTheGroupsAndUnknownsGoLast() {
        val catalog = catalog()
        val shelves = ProviderCatalogLoader.arrange(catalog, manualOrder = listOf("poe", "chatgpt"))
        assertEquals("a manual order is one flat list, not groups", 1, shelves.groups.size)
        val ids = shelves.groups.first().entries.map { it.id }
        assertEquals(listOf("poe", "chatgpt"), ids.take(2))
        assertEquals("nothing is dropped by a partial manual order", catalog.entries.size, ids.size)
    }

    @Test
    fun aGroupTheFileDidNotDeclareStillAppears() {
        val json = """
            {
              "version": 1,
              "groupOrder": ["Assistants"],
              "entries": [
                {"id": "a", "label": "A", "url": "https://a.example", "group": "Assistants"},
                {"id": "b", "label": "B", "url": "https://b.example", "group": "Brand new"}
              ]
            }
        """.trimIndent()
        val parsed = ProviderCatalogLoader.parse(json)
        assertEquals(listOf("Assistants", "Brand new"), parsed.groupOrder)
        assertEquals(2, ProviderCatalogLoader.arrange(parsed).allEntries().size)
    }

    @Test
    fun aMalformedCatalogFailsLoudly() {
        val thrown = runCatching { ProviderCatalogLoader.parse("""{"version":1}""") }.exceptionOrNull()
        assertTrue("a catalog with no entries must throw, not load empty", thrown is IllegalArgumentException)
    }

    @Test
    fun theDotPrefersTheStateTheUserCanActOn() {
        fun input(
            open: Boolean = true,
            loading: Boolean = false,
            ready: Boolean = false,
            error: Boolean = false,
            busy: Boolean = false,
            cooldown: Long? = null
        ) = ProviderDotSource.Input(
            isOpen = open,
            isLoading = loading,
            isInitialized = ready,
            hasError = error,
            isBusy = busy,
            cooldownUntilEpochMs = cooldown,
            nowMs = 1_000L
        )

        assertEquals(ProviderDot.ERROR, ProviderDotSource.dotFor(input(error = true, loading = true, busy = true)))
        assertEquals(ProviderDot.BUSY, ProviderDotSource.dotFor(input(busy = true, loading = true)))
        assertEquals(ProviderDot.LOADING, ProviderDotSource.dotFor(input(loading = true)))
        assertEquals(ProviderDot.COOLING_DOWN, ProviderDotSource.dotFor(input(cooldown = 5_000L)))
        assertEquals("an expired cooldown is not a state", ProviderDot.READY, ProviderDotSource.dotFor(input(ready = true, cooldown = 500L)))
        assertEquals(ProviderDot.READY, ProviderDotSource.dotFor(input(ready = true)))
        assertEquals(ProviderDot.IDLE, ProviderDotSource.dotFor(input(open = false)))
    }
}
