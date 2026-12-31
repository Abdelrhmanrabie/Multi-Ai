package com.multiai.browser

import com.multiai.browser.data.catalog.ProviderCatalog
import com.multiai.browser.data.catalog.ProviderCatalogLoader
import com.multiai.browser.data.catalog.ProviderEntry
import com.multiai.browser.data.catalog.ProviderSessionRestore
import com.multiai.browser.data.settings.PersistedSessionState
import com.multiai.browser.data.settings.PersistedTabSlot
import com.multiai.browser.data.settings.SessionStateRepository
import com.multiai.browser.model.BrowserUiState
import com.multiai.browser.model.NavigationLayoutMode
import com.multiai.browser.model.TabUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r261: a tab's provider is the catalog id, and a saved session has to survive that.
 *
 * This is the round that could lose his tabs, so the tests are about the two ends of the same loop:
 *
 *  * what the app writes (`presetId` = the provider's catalog id, not an enum name);
 *  * what it reads back, through the real serializer and parser, for a provider the catalog gained after the
 *    session was written (Lumo) and for an id the catalog no longer has.
 *
 * The three providers r259 added are the reason this matters: they could not be saved before this round, and a
 * tab that opens and then vanishes on the next launch is worse than one that never opened.
 */
class ProviderIdentityTest {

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

    private fun slot(
        tabId: String,
        providerId: String,
        label: String = "",
        url: String = ""
    ) = PersistedTabSlot(
        tabId = tabId,
        presetId = providerId,
        customLabel = label,
        lastVisitedUrl = url
    )

    private fun session(vararg slots: PersistedTabSlot, activeTabId: String = slots.first().tabId) =
        PersistedSessionState(
            activeTabId = activeTabId,
            layoutMode = NavigationLayoutMode.BOTTOM_BAR,
            tabs = slots.toList()
        )

    private fun restore(session: PersistedSessionState) = ProviderSessionRestore.restore(
        session = session,
        catalog = catalog(),
        partitionKeyFor = { tabId, providerId -> "slot_${providerId}_$tabId" },
        chainKeyFor = { url -> url.substringBefore('#').substringBefore('?').trimEnd('/').ifBlank { null } }
    )

    @Test
    fun theFirstRunProvidersAreInTheCatalog() {
        val ids = catalog().ids()
        for (id in BrowserUiState.DEFAULT_PROVIDER_IDS) {
            assertTrue("first-run provider '$id' is not in the catalog", id in ids)
        }
    }

    /**
     * #4 of the round: a fresh install opens what it always opened. Same ids, same slots, same labels, same home
     * page - built from the catalog instead of from three enum constants.
     */
    @Test
    fun aFreshInstallOpensTheSameThreeTabs() {
        val state = BrowserUiState.initial(catalog())

        assertEquals(listOf("chatgpt-1", "claude-1", "gemini-1"), state.tabOrder)
        assertEquals("chatgpt-1", state.activeTabId)
        assertEquals(listOf("chatgpt-1"), state.activePoolTabIds)
        assertEquals("ChatGPT #1", state.activeTab.customLabel)
        assertEquals("https://chatgpt.com", state.activeTab.provider.url)
        assertEquals("chatgpt", state.activeTab.provider.id)
        assertEquals("chatgpt-1", state.activeTopic.activeAccountSlotId)
        assertEquals(
            "every first-run tab is a real catalog entry",
            listOf("chatgpt", "claude", "gemini"),
            state.orderedTabs.map { it.provider.id }
        )
    }

    @Test
    fun aBuildWithNoCatalogStartsEmptyInsteadOfCrashing() {
        val state = BrowserUiState.initial(null)
        assertTrue("no tabs", state.tabs.isEmpty())
        assertTrue("no order", state.tabOrder.isEmpty())
        // The getter has to be total: the address bar reads it on every frame, including the broken-build one.
        assertEquals("", state.activeTab.tabId)
        assertNull(state.activeTab.connectionError)
    }

    /**
     * #1 of the round: what is stored today. The field is `presetId` and the value is the provider's catalog id,
     * which is why no session file has to be rewritten - only the rule for accepting one is widened.
     */
    @Test
    fun aSavedSlotStoresTheProviderIdAndNothingElse() {
        val json = SessionStateRepository.serializeSessionJson(session(slot("lumo-1", "lumo")))
        assertTrue(
            "the stored field is the provider id: $json",
            json.contains("\"presetId\":\"lumo\"")
        )
        val parsed = SessionStateRepository.parseSessionJson(json)
        assertNotNull("the session must parse", parsed)
        assertEquals("lumo", parsed!!.tabs.single().presetId)
    }

    /** #2: a tab for a provider the catalog gained opens, and is still there after a save and a reload. */
    @Test
    fun aTabForANewProviderSurvivesASaveAndAReload() {
        val saved = SessionStateRepository.serializeSessionJson(
            session(slot("lumo-1", "lumo"), slot("claude-1", "claude"))
        )
        val reloaded = SessionStateRepository.parseSessionJson(saved)
        assertNotNull("the session must parse", reloaded)

        val restored = restore(reloaded!!)
        assertEquals(listOf("lumo-1", "claude-1"), restored.tabOrder)
        val lumo = restored.tabs.getValue("lumo-1")
        assertEquals("lumo", lumo.provider.id)
        assertEquals("https://lumo.proton.me", lumo.provider.url)
        assertEquals("Lumo", lumo.customLabel)
        assertEquals("Lumo", lumo.title)
        assertEquals("slot_lumo_lumo-1", lumo.cookiePartitionKey)
    }

    /** A stored id the catalog no longer has is dropped, rather than becoming a tab that cannot be opened. */
    @Test
    fun aTabForAProviderThisBuildDoesNotHaveIsDropped() {
        val restored = restore(session(slot("nope-1", "nope"), slot("claude-1", "claude")))
        assertEquals(listOf("claude-1"), restored.tabOrder)
        assertNull("the unknown provider is not in the tabs", restored.tabs["nope-1"])
        assertTrue("the rest of the session survives", restored.tabs.containsKey("claude-1"))
    }

    @Test
    fun theActiveTabFallsBackToTheFirstTabThatSurvived() {
        val restored = restore(
            session(slot("gone-1", "gone"), slot("claude-1", "claude"), activeTabId = "gone-1")
        )
        assertEquals("claude-1", restored.activeTabId)
    }

    @Test
    fun aSlotWithNoLabelOrUrlTakesTheProvidersOwn() {
        val restored = restore(session(slot("claude-1", "claude", label = "", url = "")))
        val tab = restored.tabs.getValue("claude-1")
        assertEquals("Claude", tab.customLabel)
        assertEquals("https://claude.ai/chat", tab.currentUrl)
    }

    /**
     * The tab strip maps an icon *name* to a vector. A name the catalog carries and the strip does not know would
     * fall back to the robot, which is survivable but silent; this makes it a build failure instead. The set here
     * mirrors `providerIcon()` in `ui/components/BrowserBars.kt`.
     */
    @Test
    fun everyIconKeyInTheCatalogIsOneTheTabStripKnows() {
        val known = setOf("robot", "psychology", "auto-awesome", "search", "whatshot")
        for (entry in catalog().entries) {
            assertTrue("${entry.id} asks for icon '${entry.iconKey}', which the tab strip does not draw", entry.iconKey in known)
        }
    }

    /** The four providers that had their own glyph keep it; nothing else changed appearance in this round. */
    @Test
    fun theProvidersWithTheirOwnGlyphStillHaveIt() {
        val catalog = catalog()
        assertEquals("psychology", catalog.byId("claude")!!.iconKey)
        assertEquals("auto-awesome", catalog.byId("gemini")!!.iconKey)
        assertEquals("search", catalog.byId("deepseek")!!.iconKey)
        assertEquals("whatshot", catalog.byId("duckai")!!.iconKey)
        assertEquals(ProviderEntry.ICON_DEFAULT, catalog.byId("chatgpt")!!.iconKey)
        assertEquals(ProviderEntry.ICON_DEFAULT, catalog.byId("lumo")!!.iconKey)
    }

    /** The identity really is the id: two tabs of one provider carry equal entries, and a different one does not. */
    @Test
    fun aTabKnowsWhichProviderItIs() {
        val catalog = catalog()
        val first = TabUiState(tabId = "claude-1", provider = catalog.byId("claude")!!)
        val second = TabUiState(tabId = "claude-2", provider = catalog.byId("claude")!!)
        val other = TabUiState(tabId = "chatgpt-1", provider = catalog.byId("chatgpt")!!)

        assertEquals("two accounts on one provider are the same provider", first.provider, second.provider)
        assertTrue("a different provider is not", first.provider != other.provider)
        assertEquals("slot_claude_claude-1", first.cookiePartitionKey)
        assertEquals("ChatGPT #1", other.customLabel)
    }
}
