package com.multiai.browser

import com.multiai.browser.data.catalog.ProviderCatalog
import com.multiai.browser.data.catalog.ProviderCatalogLoader
import com.multiai.browser.data.catalog.ProviderDot
import com.multiai.browser.data.catalog.ProviderDrawer
import com.multiai.browser.data.catalog.ProviderOpenTarget
import com.multiai.browser.data.catalog.ProviderTabSignal
import com.multiai.browser.data.settings.ProviderPreferenceCodec
import com.multiai.browser.data.settings.ProviderPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r260: the provider drawer.
 *
 * The drawer is a screen, and a screen cannot be tested here — there is no Compose test runtime in this build.
 * So the screen holds no rules: the ordering comes from `ProviderCatalogLoader.arrange` (r259), and the two
 * things this round adds — the status dot and the open-a-provider decision — are pure functions in
 * `data/catalog/ProviderDrawer.kt`. These tests are about those two, plus the one thing that would make the
 * drawer a lie: a row that cannot open anything.
 */
class ProviderDrawerTest {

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

    private fun catalog(): ProviderCatalog = ProviderCatalogLoader.parse(catalogFile.readText())

    private fun drawer(
        favourites: Set<String> = emptySet(),
        enabled: Set<String> = emptySet(),
        serviceOrder: List<String> = emptyList(),
        query: String = "",
        tabs: List<ProviderTabSignal> = emptyList(),
        nowMs: Long = 0L
    ) = ProviderDrawer.build(
        catalog = catalog(),
        favourites = favourites,
        enabled = enabled,
        serviceOrder = serviceOrder,
        query = query,
        tabs = tabs,
        nowMs = nowMs
    )

    /**
     * r261: every catalog entry is a row, because every catalog entry can open a tab. Before this round three of
     * them (Lumo, Dola, Google AI Studio) were named in a note at the bottom of the drawer instead, and this test
     * asserted that note's contents. The note and the assertion are both gone: what used to be a special case is
     * now the rule.
     */
    @Test
    fun everyCatalogEntryIsARow() {
        val model = drawer()
        val catalog = catalog()

        assertEquals("rows drawn", catalog.entries.size, model.rows().size)
        assertEquals(
            "the rows are the catalog, id for id",
            catalog.entries.map { it.id }.sorted(),
            model.rows().map { it.entry.id }.sorted()
        )
        assertTrue("no row is drawn twice", model.rows().map { it.entry.id }.distinct().size == model.rows().size)
    }

    /**
     * r269: the drawer is theirs. An empty enabled set means every entry (all 171 on by default), an empty order
     * means catalog order, and a non-empty order puts those ids first in that order with everything else after,
     * in catalog order, so a provider added later still appears.
     */
    @Test
    fun theDrawerIsTheEnabledSetInTheUsersOrder() {
        val all = drawer()
        assertEquals("every entry is drawn when nothing is turned off", catalog().entries.size, all.rows().size)
        assertEquals("no favourites, no favourites header", emptyList<String>(), all.favourites.map { it.entry.id })

        val two = drawer(enabled = setOf("grok", "claude"))
        assertEquals(listOf("claude", "grok"), two.others.map { it.entry.id }.sorted())

        val ordered = drawer(serviceOrder = listOf("qwen", "claude"))
        val ids = ordered.others.map { it.entry.id }
        assertEquals("the user's order comes first, in their order", listOf("qwen", "claude"), ids.take(2))
        assertEquals("everything else follows, once", catalog().entries.size, ids.size)
        assertEquals("and nothing is drawn twice", ids.size, ids.toSet().size)

        val unknown = drawer(serviceOrder = listOf("a-provider-we-removed", "claude"))
        assertEquals("an id the catalog no longer has is ignored", "claude", unknown.others.first().entry.id)
    }

    @Test
    fun aFavouriteIsFlaggedAndNeverRepeatedInTheBody() {
        val model = drawer(favourites = setOf("claude"))
        assertTrue("claude is the favourite row", model.favourites.single().isFavourite)
        assertTrue(
            "claude is not also in the body",
            model.others.none { it.entry.id == "claude" }
        )
        assertTrue("a body row is not marked favourite", model.others.none { it.isFavourite })
    }

    @Test
    fun theSearchNarrowsTheShelvesAndTheBody() {
        val model = drawer(favourites = setOf("claude", "grok"), query = "cla")
        assertEquals(listOf("claude"), model.favourites.map { it.entry.id })
        assertTrue("nothing else survives the search", model.others.isEmpty())
    }

    /**
     * Several tabs on one provider fold into one dot, and the most urgent state wins. A second account that
     * failed must not be hidden behind a first account that is fine — that dot is the only thing on the row that
     * says something is wrong.
     */
    @Test
    fun theDotFoldsEveryTabOfAProvider() {
        val error = ProviderTabSignal(providerId = "claude", hasError = true, isInitialized = true)
        val busy = ProviderTabSignal(providerId = "claude", isBusy = true, isInitialized = true)
        val loading = ProviderTabSignal(providerId = "claude", isLoading = true)
        val ready = ProviderTabSignal(providerId = "claude", isInitialized = true)
        val cooling = ProviderTabSignal(providerId = "claude", cooldownUntilEpochMs = 5_000L)

        fun dot(vararg tabs: ProviderTabSignal, nowMs: Long = 0L): ProviderDot =
            drawer(tabs = tabs.toList(), nowMs = nowMs).rows()
                .first { it.entry.id == "claude" }.dot

        assertEquals("an error outranks a run in progress", ProviderDot.ERROR, dot(error, busy))
        assertEquals("a run in progress outranks loading", ProviderDot.BUSY, dot(busy, loading))
        assertEquals("loading outranks a cooldown", ProviderDot.LOADING, dot(loading, cooling))
        assertEquals("a cooldown outranks ready", ProviderDot.COOLING_DOWN, dot(cooling, ready))
        assertEquals("an initialised tab is ready", ProviderDot.READY, dot(ready))
        assertEquals("a cooldown that has passed is not a cooldown", ProviderDot.READY, dot(cooling, ready, nowMs = 5_000L))
        assertEquals("no tab at all is idle", ProviderDot.IDLE, drawer().rows().first { it.entry.id == "claude" }.dot)
    }

    @Test
    fun aTapOnAnOpenProviderFocusesItsTab() {
        val providerIdByTab = mapOf("claude-1" to "claude", "claude-2" to "claude", "chatgpt-1" to "chatgpt")
        val order = listOf("chatgpt-1", "claude-1", "claude-2")

        assertEquals(
            "the active tab wins when it is already that provider",
            "claude-2",
            ProviderOpenTarget.existingTab("claude", order, providerIdByTab, activeTabId = "claude-2")
        )
        assertEquals(
            "otherwise the first tab of that provider",
            "claude-1",
            ProviderOpenTarget.existingTab("claude", order, providerIdByTab, activeTabId = "chatgpt-1")
        )
        assertNull(
            "a provider with no tab has nothing to focus",
            ProviderOpenTarget.existingTab("grok", order, providerIdByTab, activeTabId = "chatgpt-1")
        )
        assertNull(
            "a tab that is no longer in the order cannot be focused",
            ProviderOpenTarget.existingTab("grok", order, providerIdByTab + ("grok-1" to "grok"), activeTabId = "chatgpt-1")
        )
    }

    @Test
    fun theTwoStoredListsRoundTripAsIds() {
        assertEquals(listOf("claude", "grok"), ProviderPreferenceCodec.decodeIds(" claude , grok ,, claude "))
        assertEquals("claude,grok", ProviderPreferenceCodec.encodeIds(listOf("claude", " grok ", "claude")))
        assertTrue("nothing stored is an empty list", ProviderPreferenceCodec.decodeIds(null).isEmpty())
        assertTrue("an empty string is an empty list", ProviderPreferenceCodec.decodeIds("  ").isEmpty())
    }


    /**
     * The shelf shows five even though ten are stored, because favouriting entries leaves holes: a favourite is
     * never repeated in the body.
     */
}
