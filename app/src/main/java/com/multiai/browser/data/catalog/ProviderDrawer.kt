package com.multiai.browser.data.catalog

/**
 * r260: what the provider drawer draws, and the two rules that decide it.
 *
 * The screen itself is a `LazyColumn` and nothing else: the ordering comes from [ProviderCatalogLoader.arrange],
 * which is the rule r259 shipped and tested, and this file only decorates its output with the two things a row
 * needs on top of the entry — the status dot and whether it is a favourite. There is deliberately no second
 * ordering here, because two orderings is how a list starts disagreeing with itself between opens.
 *
 * Everything in this file is pure Kotlin: no Context, no Compose, no Android. The drawer's rules are the part
 * that can be wrong in a way nobody sees until a phone is in someone's hand, so they are the part a JVM test
 * can reach.
 */
data class ProviderRow(
    val entry: ProviderEntry,
    val dot: ProviderDot,
    val isFavourite: Boolean
)

/**
 * r269: the whole drawer, in their shape: favourites pinned above, then the enabled providers in the user's
 * order. No group headers, no shelves of our own.
 *
 * The group model stays in [ProviderCatalogLoader] because the filter dialog still needs the category list; the
 * drawer body no longer draws it. Their body is flat (`NavigationDrawerContent.kt:371-440`) and their group
 * names only appear as filter chips.
 */
data class ProviderDrawerModel(
    val favourites: List<ProviderRow>,
    val others: List<ProviderRow>
) {
    val isEmpty: Boolean
        get() = favourites.isEmpty() && others.isEmpty()

    fun rows(): List<ProviderRow> = favourites + others
}

/**
 * What one open tab contributes to a provider's dot, as plain values.
 *
 * [com.multiai.browser.model.TabUiState] could almost be used here directly, but it carries a whole
 * [ProviderEntry], and a JVM test should not have to build one to ask a question about a dot. The mapping from a
 * tab to this happens once, in `BrowserViewModel.providerSignalsOf()`.
 */
data class ProviderTabSignal(
    val providerId: String,
    val isLoading: Boolean = false,
    val isInitialized: Boolean = false,
    val hasError: Boolean = false,
    val isBusy: Boolean = false,
    val cooldownUntilEpochMs: Long? = null
)

object ProviderDots {

    /**
     * One dot per provider that has a tab open. A provider with no tab gets no entry here and the row draws
     * `IDLE`, which is the truth: this app has no per-provider status of its own, only per-tab status.
     *
     * Several tabs on one provider are folded together by taking the most urgent state any of them is in, so a
     * failure on the second account is not hidden by an idle first one. The cooldown is the latest of them,
     * because the dot is answering "can I use this provider now", not "which tab".
     */
    fun dotsFor(tabs: List<ProviderTabSignal>, nowMs: Long): Map<String, ProviderDot> =
        tabs.groupBy { it.providerId }.mapValues { (_, providerTabs) ->
            ProviderDotSource.dotFor(
                ProviderDotSource.Input(
                    isOpen = true,
                    isLoading = providerTabs.any { it.isLoading },
                    isInitialized = providerTabs.any { it.isInitialized },
                    hasError = providerTabs.any { it.hasError },
                    isBusy = providerTabs.any { it.isBusy },
                    cooldownUntilEpochMs = providerTabs.mapNotNull { it.cooldownUntilEpochMs }.maxOrNull(),
                    nowMs = nowMs
                )
            )
        }
}

/**
 * Which tab a tap on a provider should land on.
 *
 * Tapping a provider that is already open has to focus it rather than open a second copy: the app's tabs are
 * accounts, and a drawer that added one per tap would fill the tab strip with duplicates of the same account
 * until the user cleaned up after it. A second account on the same provider is still available, through the
 * existing Add Account Tab dialog, which is where the label is chosen anyway.
 */
object ProviderOpenTarget {

    /** The tab to focus, or null when the provider has no tab open and one has to be created. */
    fun existingTab(
        providerId: String,
        tabOrder: List<String>,
        providerIdByTab: Map<String, String>,
        activeTabId: String
    ): String? {
        if (providerIdByTab[activeTabId] == providerId) return activeTabId
        return tabOrder.firstOrNull { providerIdByTab[it] == providerId }
    }
}

object ProviderDrawer {

    /**
     * The drawer's content, in their order of decisions: the enabled set, then the user's order, then
     * favourites pinned above, then the search.
     *
     * [enabled] empty means every entry, and [serviceOrder] empty means catalog order: both are how the file
     * stores "nothing chosen yet" without writing 171 ids. An id in [serviceOrder] that the catalog no longer
     * has is ignored, and an entry missing from it comes after the ordered ones in catalog order, so a provider
     * added in a later release appears without being appended to a stored list.
     */
    fun build(
        catalog: ProviderCatalog,
        favourites: Set<String> = emptySet(),
        enabled: Set<String> = emptySet(),
        serviceOrder: List<String> = emptyList(),
        query: String = "",
        filter: ProviderFilter = ProviderFilter(),
        tabs: List<ProviderTabSignal> = emptyList(),
        nowMs: Long = 0L
    ): ProviderDrawerModel {
        val needle = query.trim().lowercase()
        val visible = catalog.entries
            .filter { enabled.isEmpty() || it.id in enabled }
            .filter { filter.matches(it, isFavourite = it.id in favourites) }
        val matched = if (needle.isEmpty()) {
            visible
        } else {
            visible.filter { it.label.lowercase().contains(needle) }
        }

        // Their rule: sort by the index in the user's order, and an id that is not in it sorts last. Kotlin's
        // sortedBy is stable, so everything unordered keeps catalog order rather than shuffling between opens.
        val orderIndex = serviceOrder.withIndex().associate { it.value to it.index }
        val ordered = matched.sortedBy { orderIndex[it.id] ?: Int.MAX_VALUE }

        val dots = ProviderDots.dotsFor(tabs, nowMs)
        fun row(entry: ProviderEntry) = ProviderRow(
            entry = entry,
            dot = dots[entry.id] ?: ProviderDot.IDLE,
            isFavourite = entry.id in favourites
        )

        return ProviderDrawerModel(
            favourites = ordered.filter { it.id in favourites }.map { row(it) },
            others = ordered.filter { it.id !in favourites }.map { row(it) }
        )
    }
}
