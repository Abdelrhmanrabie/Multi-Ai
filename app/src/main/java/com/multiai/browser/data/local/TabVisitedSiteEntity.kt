package com.multiai.browser.data.local

import androidx.room.Entity

/**
 * One site a tab has visited. Clearing a tab's data needs the list of domains that tab actually
 * touched, because WebView's per-site delete takes a domain and there is no "clear this tab" API.
 *
 * Kept deliberately tiny: two text columns, composite primary key, insert-ignore so repeated
 * navigation to the same host costs nothing.
 */
@Entity(
    tableName = "tab_visited_sites",
    primaryKeys = ["tabId", "domain"]
)
data class TabVisitedSiteEntity(
    val tabId: String,
    val domain: String
)
