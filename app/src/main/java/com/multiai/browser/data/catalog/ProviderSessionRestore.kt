package com.multiai.browser.data.catalog

import com.multiai.browser.data.settings.PersistedSessionState
import com.multiai.browser.model.TabUiState

/**
 * r261: turning a saved session back into tabs.
 *
 * This is the round's risky seam, so it is a pure function with a test rather than twenty lines inside the view
 * model's `init`. Two things have to be true and both are asserted:
 *
 *  * a tab saved for any provider in the catalog comes back - including the three the catalog added in r259,
 *    which a session written by an older build could not have contained and which this build must keep;
 *  * a tab saved for an id the catalog no longer has is dropped, rather than becoming a tab that renders nothing
 *    and cannot be opened again.
 *
 * The two platform-dependent pieces are passed in: the cookie partition key and the conversation-chain key. That
 * keeps this file free of Android and of the scraper, which is what lets a JVM test exercise it.
 */
object ProviderSessionRestore {

    data class Restored(
        val tabOrder: List<String>,
        val tabs: Map<String, TabUiState>,
        val activeTabId: String
    ) {
        val isEmpty: Boolean
            get() = tabOrder.isEmpty()
    }

    fun restore(
        session: PersistedSessionState,
        catalog: ProviderCatalog,
        partitionKeyFor: (tabId: String, providerId: String) -> String,
        chainKeyFor: (url: String) -> String?
    ): Restored {
        val tabs = LinkedHashMap<String, TabUiState>()
        val order = mutableListOf<String>()

        session.tabs.forEach { slot ->
            val provider = catalog.byId(slot.presetId) ?: return@forEach
            if (slot.tabId.isBlank() || tabs.containsKey(slot.tabId)) return@forEach
            order += slot.tabId
            val label = slot.customLabel.ifBlank { provider.label }
            tabs[slot.tabId] = TabUiState(
                tabId = slot.tabId,
                provider = provider,
                customLabel = label,
                // A slot saved before this round may have no URL (the field was filled from the enum then); the
                // provider's own home page is what it meant.
                currentUrl = slot.lastVisitedUrl.ifBlank { provider.url },
                title = label,
                isDesktopMode = slot.isDesktopMode,
                cookiePartitionKey = partitionKeyFor(slot.tabId, provider.id),
                activeChainId = slot.activeChainId,
                nextHopNumber = slot.nextHopNumber,
                previousHandoffBrief = slot.previousHandoffBrief,
                activeChainSourceKey = slot.activeChainSourceKey
                    ?: chainKeyFor(slot.lastVisitedUrl),
                pendingChainContinuation = slot.pendingChainContinuation,
                cooldownUntilEpochMs = slot.cooldownUntilEpochMs
            )
        }

        val activeTabId = session.activeTabId.takeIf { it in tabs }
            ?: order.firstOrNull().orEmpty()
        return Restored(tabOrder = order, tabs = tabs, activeTabId = activeTabId)
    }
}
