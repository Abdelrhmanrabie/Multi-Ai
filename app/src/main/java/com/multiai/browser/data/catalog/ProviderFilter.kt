package com.multiai.browser.data.catalog

/**
 * r271: their filter, as data (`NavigationDrawerContent.kt:139-230`, `FilterDialog.kt:1-247`, GPL-3.0,
 * commit `521dd10a`).
 *
 * Their four dimensions and their semantics, kept exactly: an empty set in a dimension means "no restriction
 * in that dimension" rather than "nothing matches", `loginRequired` is tri-state with null meaning either, and
 * the category list carries a synthetic **Favorites** entry that is not a catalog category at all.
 *
 * Their `activeFilterCount` counts the search field as one active filter alongside the four dimensions; this
 * keeps that, because the badge is telling the user "something is narrowing this list", and a search narrows it
 * too.
 *
 * Pure: no Compose, no Context, so the matching rules are a JVM test rather than a phone check.
 */
data class ProviderFilter(
    val categories: Set<String> = emptySet(),
    val prices: Set<String> = emptySet(),
    val privacy: Set<String> = emptySet(),
    val loginRequired: Boolean? = null
) {
    /** One per dimension that is restricting, plus one for a non-blank search. */
    fun activeCount(query: String): Int {
        var count = 0
        if (query.isNotBlank()) count++
        if (categories.isNotEmpty()) count++
        if (prices.isNotEmpty()) count++
        if (privacy.isNotEmpty()) count++
        if (loginRequired != null) count++
        return count
    }

    fun isEmpty(): Boolean =
        categories.isEmpty() && prices.isEmpty() && privacy.isEmpty() && loginRequired == null

    /**
     * Their matching rule, including the one that is easy to get wrong: selecting **Favorites** and a category
     * together means "favourites in that category", not "favourites or that category". Both selections have to
     * hold.
     */
    fun matches(entry: ProviderEntry, isFavourite: Boolean): Boolean {
        val favouritesSelected = FAVOURITES_CATEGORY in categories
        val realCategories = categories.filter { it != FAVOURITES_CATEGORY }
        if (favouritesSelected && !isFavourite) return false
        if (realCategories.isNotEmpty() && realCategories.none { it.equals(entry.group, ignoreCase = true) }) {
            return false
        }
        if (prices.isNotEmpty() && prices.none { it.equals(entry.pricing, ignoreCase = true) }) return false
        if (privacy.isNotEmpty() && privacy.none { it.equals(entry.privacy, ignoreCase = true) }) return false
        if (loginRequired != null && entry.loginRequired != loginRequired) return false
        return true
    }

    companion object {
        /** Their synthetic category. It is not a catalog group and must never be offered as one. */
        const val FAVOURITES_CATEGORY = "Favorites"

        /** The categories their dialog offers: the synthetic one first, then every group the list holds. */
        fun categoryOptions(entries: List<ProviderEntry>): List<String> =
            listOf(FAVOURITES_CATEGORY) + entries.map { it.group }.distinct().sorted()

        fun priceOptions(entries: List<ProviderEntry>): List<String> =
            entries.map { it.pricing }.distinct().sorted()

        fun privacyOptions(entries: List<ProviderEntry>): List<String> =
            entries.map { it.privacy }.distinct().sorted()
    }
}
