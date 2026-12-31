package com.multiai.browser.data.catalog

/**
 * r273: the manage screen, as data and rules.
 *
 * Their `ManageAiServicesScreen` (`ui/screens/ManageAiServicesScreen.kt`, GPL-3.0, commit `521dd10a`) is the
 * place a service is switched off and the place the list is reordered. Both of those act on the two lists
 * [com.multiai.browser.data.settings.ProviderPreferences] has stored since r269 but nothing could edit:
 * `enabled_providers` and `provider_service_order`.
 *
 * The rules live here, in pure Kotlin, because they are the part that can be wrong in a way nobody sees until a
 * phone is in someone's hand: which ids the drawer lists, what the last switch does, and where a moved row lands.
 *
 * **Nothing here deletes a provider.** A disabled provider keeps its row, its place and its data; only the flag
 * changes, which is the difference between "switched off" and "gone" that he asked for.
 */
data class ProviderManageModel(
    /** The whole catalogue, in the user's order: disabled entries included, because the screen must show them. */
    val providers: List<ProviderEntry>,
    /** Empty means every entry. See `ProviderPreferences`. */
    val enabledIds: Set<String>,
    /** Empty means catalog order. */
    val serviceOrder: List<String>,
    val favourites: Set<String>,
    /**
     * r289: one line per provider saying whether its selectors were checked against a live page. Built from
     * the scraper profiles, because that is where the answer lives; a provider with no entry here has a
     * profile that predates the field, which means verified.
     */
    val selectors: Map<String, String> = emptyMap()
) {
    /** The label the screen prints for this provider's selectors. */
    fun selectorLabel(providerId: String): String = selectors[providerId] ?: "Verified"

    fun isEnabled(providerId: String): Boolean = ProviderManagement.isEnabled(enabledIds, providerId)

    val totalCount: Int get() = providers.size

    val enabledCount: Int get() = providers.count { isEnabled(it.id) }

    val disabledCount: Int get() = totalCount - enabledCount

    /** The drawer lists the enabled ones only; this screen lists everything. */
    fun drawerProviders(): List<ProviderEntry> = providers.filter { isEnabled(it.id) }
}

object ProviderManagement {

    fun isEnabled(enabled: Set<String>, providerId: String): Boolean =
        enabled.isEmpty() || providerId in enabled

    /** The catalogue in the user's order: ids in the stored order first, the rest in catalogue order after. */
    fun ordered(catalog: List<ProviderEntry>, serviceOrder: List<String>): List<ProviderEntry> {
        if (serviceOrder.isEmpty()) return catalog
        val index = serviceOrder.withIndex().associate { it.value to it.index }
        return catalog.sortedBy { index[it.id] ?: Int.MAX_VALUE }
    }

    /** The same rule as [ordered], on ids alone, for the move arithmetic. */
    fun orderedIds(serviceOrder: List<String>, catalogIds: List<String>): List<String> {
        if (serviceOrder.isEmpty()) return catalogIds
        val index = serviceOrder.withIndex().associate { it.value to it.index }
        return catalogIds.sortedBy { index[it] ?: Int.MAX_VALUE }
    }

    /** The stored set, expanded: empty means every entry the catalogue has. */
    fun enabledIdsFor(enabled: Set<String>, catalogIds: List<String>): Set<String> =
        if (enabled.isEmpty()) catalogIds.toSet() else enabled.filter { it in catalogIds }.toSet()

    /**
     * Their rule (`ManageAiServicesScreen.kt:310-314`), kept as written: the last enabled service can never be
     * switched off. It is the one state that would look like deletion.
     */
    fun canDisable(enabled: Set<String>, catalogIds: List<String>, providerId: String): Boolean =
        enabledIdsFor(enabled, catalogIds).size > 1

    /**
     * The set to store after a switch, or null when the change is refused.
     *
     * Normalised on the way out: a set that covers the whole catalogue is stored as empty, which is the file's
     * "everything is on" and keeps the default cheap. A switch-off that would leave nothing enabled is refused.
     */
    fun withEnabled(
        enabled: Set<String>,
        catalogIds: List<String>,
        providerId: String,
        on: Boolean
    ): Set<String>? {
        if (providerId !in catalogIds) return null
        val current = enabledIdsFor(enabled, catalogIds)
        val next = if (on) current + providerId else current - providerId
        if (next.isEmpty()) return null
        return if (next.containsAll(catalogIds)) emptySet() else next
    }

    /**
     * The order to store after a move, or the unchanged list when the move is off either end.
     *
     * The result is the full order of every catalogue id, not just the ones the screen was filtering: a move
     * inside a filtered list must not silently drop the ids the filter hid.
     */
    fun withMove(
        serviceOrder: List<String>,
        catalogIds: List<String>,
        providerId: String,
        delta: Int
    ): List<String> {
        val current = orderedIds(serviceOrder, catalogIds)
        val from = current.indexOf(providerId)
        if (from < 0) return serviceOrder
        val to = from + delta
        if (to !in current.indices) return serviceOrder
        return current.toMutableList().apply { add(to, removeAt(from)) }
    }
}
