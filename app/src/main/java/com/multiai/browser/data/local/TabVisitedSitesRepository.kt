package com.multiai.browser.data.local

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Records which sites each tab visits so a per-tab "clear site data" knows what to clear.
 *
 * Domains are normalised to the registrable domain (eTLD+1 where we can, host otherwise), because
 * WebView's per-site delete works on that granularity.
 */
class TabVisitedSitesRepository(private val dao: TabVisitedSitesDao) {

    suspend fun recordVisitedSite(tabId: String, url: String?) = withContext(Dispatchers.IO) {
        val domain = normalizeDomain(url) ?: return@withContext
        dao.insert(TabVisitedSiteEntity(tabId = tabId, domain = domain))
    }

    suspend fun getVisitedSites(tabId: String): Set<String> = withContext(Dispatchers.IO) {
        dao.getVisitedSites(tabId).toSet()
    }

    suspend fun clearTab(tabId: String) = withContext(Dispatchers.IO) {
        dao.clearTab(tabId)
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        dao.clearAll()
    }

    companion object {
        /**
         * Host only, lowercased, leading "www." dropped.
         *
         * The platform delete (`WebStorageCompat.deleteBrowsingDataForSite`) reduces whatever it is
         * given to the registrable domain itself, so `chat.deepseek.com` clears all of
         * `deepseek.com`. That also means a Google host would clear all of `google.com`, which is
         * why the caller keeps Google hosts away from that call.
         */
        fun normalizeDomain(url: String?): String? {
            if (url.isNullOrBlank()) return null
            val host = try {
                java.net.URI(url.trim()).host
            } catch (_: Exception) {
                null
            }?.lowercase() ?: return null
            val cleaned = host.removePrefix("www.").trim()
            if (cleaned.isBlank() || !cleaned.contains('.')) return null
            return cleaned
        }
    }
}
