package com.multiai.browser.data.catalog

import com.multiai.browser.scraper.ScraperProfile

/**
 * r356: one list of providers, so the drawer and the scraper table cannot disagree again.
 *
 * r352 let a remote catalogue add a scraper profile, and that profile worked when a tab's host matched it - but
 * the drawer never showed it, because the drawer reads the bundled catalogue asset and the scraper table is a
 * different file. Two lists, one app, and a provider that half existed.
 *
 * The rule here is one sentence: **the bundled catalogue decides which providers exist, and the scraper table may
 * only add a provider the bundle does not have.** A profile whose id the bundle already ships changes nothing in
 * the drawer - its selectors are the scraper table's business, and its row is the bundle's.
 *
 * What a remote-added entry can do: appear in the drawer with the name its profile gives it, open on the first
 * host that profile names, and be scraped with that profile. What it cannot do: take over a shipped provider's
 * row, claim a shipped provider's host (r352 refuses that before it is stored), carry a price or privacy claim
 * (the bundle's fields are what those screens read, and a fetched file must not write them), or appear anywhere
 * once the catalogue that added it is cleared.
 */
object ProviderCatalogue {

    /** The group a remote-added provider is drawn under, so it is visible which list it came from. */
    const val REMOTE_GROUP = "From the remote catalogue"

    /**
     * [shipped] plus one entry per scraper profile the bundle does not already have.
     *
     * With nothing to add this returns [shipped] itself - the same instance - so "the shipped list is unchanged"
     * is not a claim about fields matching but a fact about the object.
     */
    fun merged(shipped: ProviderCatalog, profiles: List<ScraperProfile>): ProviderCatalog {
        val shippedIds = shipped.ids()
        val added = profiles
            .asSequence()
            .filter { profile ->
                val id = profile.providerId.trim()
                id.isNotEmpty() &&
                    id != ProviderCatalog.GENERIC_PROFILE_ID &&
                    id !in shippedIds &&
                    profile.hostPatterns.any { host -> host.isNotBlank() }
            }
            .map { profile -> entryFor(profile) }
            .distinctBy { entry -> entry.id }
            .sortedBy { entry -> entry.label.lowercase() }
            .toList()
        if (added.isEmpty()) return shipped
        return shipped.copy(
            groupOrder = shipped.groupOrder + REMOTE_GROUP,
            entries = shipped.entries + added
        )
    }

    /** The row a remote profile becomes. Nothing here is a claim the profile did not make. */
    fun entryFor(profile: ScraperProfile): ProviderEntry {
        val id = profile.providerId.trim()
        val host = profile.hostPatterns.first { it.isNotBlank() }.trim().lowercase()
        val url = if (host.startsWith("http")) host else "https://$host"
        return ProviderEntry(
            id = id,
            label = profile.displayName.trim().ifBlank { id },
            url = url,
            freshUrl = url,
            group = REMOTE_GROUP,
            // The bundle's quota flag is a statement about a provider it ships; a fetched profile carries none.
            strictQuota = false,
            profileId = id,
            accent = null
        )
    }
}
