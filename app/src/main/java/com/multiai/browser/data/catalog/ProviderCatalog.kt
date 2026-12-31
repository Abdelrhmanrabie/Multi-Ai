package com.multiai.browser.data.catalog

import org.json.JSONObject

/**
 * r259: the provider catalog.
 *
 * Until this round the provider list was an enum (`model/AiTab.kt`), twenty-one constants carrying a URL, a
 * Compose colour and a quota flag. That shape cannot hold sixty providers, and worse, its `id` is also the key
 * into `scraper_profiles.json`, so two lists had to be kept in step by hand.
 *
 * The catalog is a bundled asset that describes every provider the app can open, and since r261 it is the only
 * such list: tab creation, the drawer, the saved session and `scraper_profiles.json` all key off [ProviderEntry.id].
 *
 * The shape follows aihub's catalog (GPL-3.0, `models/AiService.kt`): entries grouped by a category, with the
 * accent colour as data rather than code. Two differences on purpose: the file is bundled rather than fetched
 * from a remote URL, and the group order is declared in the file rather than derived by sorting, so groups do
 * not move relative to each other between releases.
 */
data class ProviderEntry(
    val id: String,
    val label: String,
    val url: String,
    val freshUrl: String,
    val group: String,
    val strictQuota: Boolean,
    /** The key into `scraper_profiles.json`. `generic` means "this provider has no selectors of its own yet". */
    val profileId: String,
    /** `#RRGGBB`, or null to derive one from the id. Only the twenty-one existing providers carry one. */
    val accent: String?,
    /**
     * r261: which glyph the tab strip draws, as a name the UI maps to a vector. Data rather than a `when` on the
     * enum, because there is no enum: four providers name their own glyph and every other provider, including
     * the three r259 added, keeps the default robot - which is exactly what the enum's `else ->` branch did.
     */
    val iconKey: String = ICON_DEFAULT,
    /**
     * r266: the four fields aihub's `ais.json` carries for every entry, kept as given. They are what the
     * filter dialog filters on and what the row is built from; empty or [UNKNOWN] means their file said
     * nothing, which is true of the nine providers we kept that are not in it.
     */
    val pricing: String = UNKNOWN,
    val privacy: String = UNKNOWN,
    val loginRequired: Boolean = false,
    val bestFor: List<String> = emptyList()
) {
    /** True when this provider has selectors of its own rather than the shared generic profile. */
    fun hasOwnProfile(): Boolean = profileId != ProviderCatalog.GENERIC_PROFILE_ID

    companion object {
        const val ICON_DEFAULT = "robot"

        /** What [pricing] and [privacy] say when the source file has no entry for a provider. */
        const val UNKNOWN = "unknown"

        /**
         * Not a provider: the value a tab carries when the catalog could not be read at all, so the screen has
         * something total to render instead of throwing. No row, no tab and no drawer entry is ever built from it.
         */
        val NONE = ProviderEntry(
            id = "",
            label = "",
            url = "",
            freshUrl = "",
            group = "",
            strictQuota = false,
            profileId = ProviderCatalog.GENERIC_PROFILE_ID,
            accent = null
        )
    }
}

data class ProviderCatalog(
    val version: Int,
    val groupOrder: List<String>,
    val entries: List<ProviderEntry>
) {
    fun byId(id: String): ProviderEntry? = entries.firstOrNull { it.id == id }
    fun ids(): Set<String> = entries.map { it.id }.toSet()

    companion object {
        /**
         * The shared profile every provider without its own selectors is scraped with. It is a profile, not a
         * provider, so it never appears as a catalog entry — the same distinction that tripped a test in r253.
         */
        const val GENERIC_PROFILE_ID = "generic"
    }
}

/**
 * One shelf or group of the provider list, in the order the drawer shows it.
 */
data class ProviderGroup(val title: String, val entries: List<ProviderEntry>)

/**
 * What the provider drawer renders: a favourites shelf, a recent shelf, then the body.
 *
 * The shelves are separate lists rather than a sort applied to one list, because a body that re-sorts itself
 * moves rows under the user's thumb between opens. A new recent entry appears at the top of its shelf and the
 * body does not move at all.
 */
data class ProviderShelves(
    val favourites: List<ProviderEntry>,
    val recent: List<ProviderEntry>,
    val groups: List<ProviderGroup>
) {
    val isEmpty: Boolean
        get() = favourites.isEmpty() && recent.isEmpty() && groups.all { it.entries.isEmpty() }

    fun allEntries(): List<ProviderEntry> = favourites + recent + groups.flatMap { it.entries }
}

/**
 * The dot beside a provider row. Six states, not five: `BUSY` and `COOLING_DOWN` are ours, because our app
 * knows about a summarisation run and a provider cooldown and aihub does not.
 */
enum class ProviderDot { IDLE, LOADING, READY, ERROR, BUSY, COOLING_DOWN }

object ProviderDotSource {

    /**
     * What the app actually knows about a provider right now, taken from `TabUiState` and the tab list. Every
     * field here has a source in our code today; nothing is invented to make the dot look richer.
     */
    data class Input(
        val isOpen: Boolean,
        val isLoading: Boolean = false,
        val isInitialized: Boolean = false,
        val hasError: Boolean = false,
        val isBusy: Boolean = false,
        val cooldownUntilEpochMs: Long? = null,
        val nowMs: Long = 0L
    )

    /**
     * Precedence: a failure the user can act on first, then work in progress, then a cooldown, then readiness,
     * then "no tab open". A dot that showed LOADING over an error would hide the only state worth acting on.
     */
    fun dotFor(input: Input): ProviderDot = when {
        input.hasError -> ProviderDot.ERROR
        input.isBusy -> ProviderDot.BUSY
        input.isLoading -> ProviderDot.LOADING
        input.cooldownUntilEpochMs != null && input.cooldownUntilEpochMs > input.nowMs ->
            ProviderDot.COOLING_DOWN
        input.isOpen && input.isInitialized -> ProviderDot.READY
        else -> ProviderDot.IDLE
    }
}
