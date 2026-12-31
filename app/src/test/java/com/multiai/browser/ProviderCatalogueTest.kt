package com.multiai.browser

import com.multiai.browser.data.catalog.ProviderCatalog
import com.multiai.browser.data.catalog.ProviderCatalogue
import com.multiai.browser.data.catalog.ProviderEntry
import com.multiai.browser.scraper.ScraperProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r356: the drawer's provider list and the scraper table are one list.
 *
 * The rule under test is `ProviderCatalogue.merged`: the bundled catalogue decides which providers exist, and the
 * scraper table may only add one the bundle does not have.
 */
class ProviderCatalogueTest {

    private fun entry(id: String, label: String, group: String = "Popular") = ProviderEntry(
        id = id,
        label = label,
        url = "https://$id.example",
        freshUrl = "https://$id.example",
        group = group,
        strictQuota = false,
        profileId = id,
        accent = null
    )

    private fun shipped() = ProviderCatalog(
        version = 3,
        groupOrder = listOf("Popular", "Other"),
        entries = listOf(entry("chatgpt", "ChatGPT"), entry("claude", "Claude"), entry("gemini", "Gemini"))
    )

    private fun profile(
        id: String,
        label: String,
        hosts: List<String> = listOf("$id.example")
    ) = ScraperProfile(
        providerId = id,
        displayName = label,
        hostPatterns = hosts,
        messageTurnSelector = "div.turn",
        userMessageSelector = "div.turn.user",
        assistantMessageSelector = "div.turn.assistant",
        codeBlockSelector = "pre code",
        stripSelectors = emptyList(),
        inputSelectors = listOf("textarea")
    )

    @Test
    fun aRemoteAddedProviderAppearsInTheDrawerWithItsOwnNameAndHost() {
        val merged = ProviderCatalogue.merged(
            shipped(),
            listOf(profile("chatgpt", "ChatGPT"), profile("newchat", "New Chat"))
        )
        val added = merged.byId("newchat")
        assertTrue("the added provider must be in the list", added != null)
        assertEquals("New Chat", added?.label)
        assertEquals("https://newchat.example", added?.url)
        assertEquals("https://newchat.example", added?.freshUrl)
        assertEquals(ProviderCatalogue.REMOTE_GROUP, added?.group)
        // It is scraped with its own profile, and it claims no quota or price of its own.
        assertEquals("newchat", added?.profileId)
        assertEquals(false, added?.strictQuota)
        assertEquals(ProviderEntry.UNKNOWN, added?.pricing)
        assertEquals(ProviderEntry.UNKNOWN, added?.privacy)
        // And its group is in the order the drawer draws, or the row would be dropped from the body.
        assertTrue(merged.groupOrder.contains(ProviderCatalogue.REMOTE_GROUP))
        assertEquals(4, merged.entries.size)
    }

    @Test
    fun withNothingAddedTheShippedListIsTheSameObject() {
        // Not "looks the same": the same instance, so no field of a shipped row can have moved.
        val shipped = shipped()
        val merged = ProviderCatalogue.merged(
            shipped,
            listOf(profile("chatgpt", "ChatGPT"), profile("claude", "Claude"), profile("gemini", "Gemini"))
        )
        assertSame(shipped, merged)
        assertEquals(3, merged.entries.size)
        assertEquals(listOf("Popular", "Other"), merged.groupOrder)
        assertEquals("ChatGPT", merged.byId("chatgpt")?.label)
    }

    @Test
    fun aRemoteEntryCannotDisplaceAShippedProvider() {
        // The same id with a different name, host and group: the shipped row is what the drawer shows.
        val merged = ProviderCatalogue.merged(
            shipped(),
            listOf(profile("chatgpt", "Totally Different", hosts = listOf("elsewhere.example")))
        )
        val chatgpt = merged.byId("chatgpt")
        assertEquals("ChatGPT", chatgpt?.label)
        assertEquals("https://chatgpt.example", chatgpt?.url)
        assertEquals("Popular", chatgpt?.group)
        assertEquals(3, merged.entries.size)
        // And nothing was added at all, so the group order is the shipped one too.
        assertEquals(listOf("Popular", "Other"), merged.groupOrder)
    }

    @Test
    fun clearingTheCatalogueTakesTheAddedProviderAway() {
        val shipped = shipped()
        val withRemote = ProviderCatalogue.merged(shipped, listOf(profile("newchat", "New Chat")))
        assertTrue(withRemote.ids().contains("newchat"))
        // Clearing is the same call with the table the bundle ships: no profile for the added id.
        val cleared = ProviderCatalogue.merged(
            shipped,
            listOf(profile("chatgpt", "ChatGPT"), profile("claude", "Claude"), profile("gemini", "Gemini"))
        )
        assertSame(shipped, cleared)
        assertNull(cleared.byId("newchat"))
        assertEquals(listOf("chatgpt", "claude", "gemini"), cleared.entries.map { it.id })
    }

    @Test
    fun theGenericProfileAndAProfileWithNoHostAreNotProviders() {
        val merged = ProviderCatalogue.merged(
            shipped(),
            listOf(
                profile("generic", "Generic", hosts = emptyList()),
                profile("hostless", "Hostless", hosts = listOf("   ")),
                profile("newchat", "New Chat")
            )
        )
        assertNull("generic is a profile, not a provider", merged.byId("generic"))
        assertNull("a profile with no host cannot be opened", merged.byId("hostless"))
        assertEquals(listOf("chatgpt", "claude", "gemini", "newchat"), merged.entries.map { it.id })
    }
}
