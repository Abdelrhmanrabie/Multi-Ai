package com.multiai.browser

import com.multiai.browser.data.catalog.ProviderEntry
import com.multiai.browser.data.catalog.ProviderFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r271: their filter rules, as data (`NavigationDrawerContent.kt:139-230`). The rule worth a test is the
 * category one: selecting Favorites and a category together means "favourites in that category", not "either",
 * and getting it wrong silently shows a list that is wider than the user asked for.
 */
class ProviderFilterTest {

    private fun entry(
        id: String,
        group: String = "chatbot",
        pricing: String = "free",
        privacy: String = "friendly",
        login: Boolean = false
    ) = ProviderEntry(
        id = id,
        label = id.replaceFirstChar { it.uppercase() },
        url = "https://$id.example",
        freshUrl = "https://$id.example/",
        group = group,
        strictQuota = false,
        profileId = "generic",
        accent = null,
        pricing = pricing,
        privacy = privacy,
        loginRequired = login
    )

    @Test
    fun anEmptyFilterRestrictsNothingAndCountsNothing() {
        val filter = ProviderFilter()
        assertTrue(filter.isEmpty())
        assertEquals(0, filter.activeCount(""))
        assertTrue(filter.matches(entry("a"), isFavourite = false))
        assertTrue(filter.matches(entry("a"), isFavourite = true))
    }

    @Test
    fun theSearchCountsAsOneActiveFilterAlongsideTheFourDimensions() {
        val filter = ProviderFilter(
            categories = setOf("chatbot"),
            prices = setOf("free"),
            privacy = setOf("friendly"),
            loginRequired = false
        )
        assertEquals(4, filter.activeCount(""))
        assertEquals(5, filter.activeCount("claude"))
        assertEquals(1, ProviderFilter().activeCount("claude"))
    }

    @Test
    fun favouritesAloneMeansFavouritesAndWithACategoryMeansBoth() {
        val onlyFavourites = ProviderFilter(categories = setOf(ProviderFilter.FAVOURITES_CATEGORY))
        assertTrue(onlyFavourites.matches(entry("a"), isFavourite = true))
        assertFalse(onlyFavourites.matches(entry("a"), isFavourite = false))

        val favouriteChatbots = ProviderFilter(
            categories = setOf(ProviderFilter.FAVOURITES_CATEGORY, "chatbot")
        )
        assertTrue(favouriteChatbots.matches(entry("a", group = "chatbot"), isFavourite = true))
        assertFalse(
            "a favourite outside the chosen category is not a match",
            favouriteChatbots.matches(entry("a", group = "music generator"), isFavourite = true)
        )
        assertFalse(
            "a chatbot that is not a favourite is not a match",
            favouriteChatbots.matches(entry("a", group = "chatbot"), isFavourite = false)
        )
    }

    @Test
    fun eachDimensionRestrictsOnlyItselfAndTheyCombine() {
        val filter = ProviderFilter(
            prices = setOf("free"),
            privacy = setOf("friendly"),
            loginRequired = true
        )
        assertTrue(filter.matches(entry("a", pricing = "free", privacy = "friendly", login = true), false))
        assertFalse("paid is out", filter.matches(entry("a", pricing = "paid"), false))
        assertFalse("neutral privacy is out", filter.matches(entry("a", privacy = "neutral"), false))
        assertFalse("no login is out", filter.matches(entry("a", login = false), false))

        // A dimension left empty is not a restriction, which is their rule and the reason a user can clear one
        // section without clearing the others.
        assertTrue(ProviderFilter(prices = setOf("free")).matches(entry("a", privacy = "avoid", login = true), false))
    }

    @Test
    fun theCategoryOptionsAreFavoritesFirstThenEveryGroupOnce() {
        val entries = listOf(
            entry("a", group = "chatbot"),
            entry("b", group = "chatbot"),
            entry("c", group = "music generator"),
            entry("d", group = "image generator")
        )
        assertEquals(
            listOf("Favorites", "chatbot", "image generator", "music generator"),
            ProviderFilter.categoryOptions(entries)
        )
        assertEquals(listOf("free", "paid"), ProviderFilter.priceOptions(entries + entry("e", pricing = "paid")))
        assertEquals(
            listOf("avoid", "friendly"),
            ProviderFilter.privacyOptions(entries + entry("f", privacy = "avoid"))
        )
    }
}
