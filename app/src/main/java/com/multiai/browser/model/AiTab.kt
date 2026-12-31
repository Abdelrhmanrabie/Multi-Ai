package com.multiai.browser.model

import com.multiai.browser.data.catalog.ProviderCatalog
import com.multiai.browser.data.catalog.ProviderEntry
import com.multiai.browser.data.local.ChatTranscriptEntity
import com.multiai.browser.data.settings.CaptureIntent
import com.multiai.browser.scraper.PendingToolApproval

// r261: the enum that used to sit here is gone. A tab's provider is a `ProviderEntry` from the bundled catalog,
// and its `id` is the identity - the same string `scraper_profiles.json` uses, the same string a saved session
// stores, and the same string the provider drawer draws. The enum was a second list of the same twenty-one
// providers, kept in step by hand; the catalog is the only list now, so a provider added there opens without
// touching this file.

enum class NavigationLayoutMode {
    BOTTOM_BAR,
    TOP_TABS
}

data class TopicWorkspaceUiState(
    val topicId: String,
    val title: String,
    val activeAccountSlotId: String,
    val lastChatUrl: String,
    val hopCount: Int = 1,
    val activeChainId: String? = null,
    val latestHandoffBrief: String? = null,
    val rawTranscriptPath: String? = null,
    val updatedAtEpochMs: Long = System.currentTimeMillis()
)

data class QuotaAlertState(
    val tabId: String,
    val providerId: String,
    val providerLabel: String,
    val reason: String,
    val detectedAtEpochMs: Long = System.currentTimeMillis()
)

data class LongChatThresholdAlertState(
    val tabId: String,
    val providerId: String,
    val providerLabel: String,
    val charCount: Int,
    val thresholdChars: Int,
    val detectedAtEpochMs: Long = System.currentTimeMillis()
)

data class QuickSummaryDialogState(
    val transcriptId: Long,
    val providerLabel: String,
    val summaryText: String,
    val chunkCount: Int,
    val chainId: String,
    val hopNumber: Int
)

data class HandoffReadyEvent(
    val transcriptId: Long,
    val sourceTabId: String,
    val sourceProviderId: String,
    val sourceProviderLabel: String,
    val rawTranscriptPath: String,
    val rawTranscriptCharCount: Int,
    val handoffBriefPath: String,
    val handoffBriefContent: String,
    val chunkCount: Int,
    val chainId: String,
    val hopNumber: Int,
    val timestampMs: Long,
    /**
     * What the brief achieved against its source, in the one line [com.multiai.browser.scraper.CompressionResult.measurementLine]
     * produces. It rides with the event rather than being recomputed at each surface, because the event is
     * what the injection path has in hand: without it, only the branch that opens the target picker could
     * report the number (r147), and every other success said "saved" and nothing else.
     */
    val briefMeasurement: String = ""
)

data class ActiveHandoffBannerState(
    val event: HandoffReadyEvent,
    val targetTabId: String,
    val targetProviderId: String,
    val targetProviderLabel: String,
    val rawFileName: String,
    val injectionSucceeded: Boolean,
    val attachRawMdMode: Boolean = false
)

const val COOLDOWN_FIVE_HOURS_MS = 5L * 60L * 60L * 1000L

data class WebViewErrorState(
    val failingUrl: String,
    val errorCode: Int = 0,
    val description: String = ""
)

data class SummarizationErrorState(
    val title: String,
    val message: String,
    val canOpenSettings: Boolean = true,
    val createdAtEpochMs: Long = System.currentTimeMillis()
)

fun formatCooldownRemaining(
    cooldownUntilEpochMs: Long?,
    nowEpochMs: Long = System.currentTimeMillis()
): String? {
    val target = cooldownUntilEpochMs ?: return null
    val remainingMs = target - nowEpochMs
    if (remainingMs <= 0L) return null
    val totalMinutes = (remainingMs / 60_000L).toInt()
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return when {
        hours > 0 -> "${hours}h ${minutes}m"
        minutes > 0 -> "${minutes}m"
        else -> "<1m"
    }
}

data class TabUiState(
    val tabId: String,
    /**
     * r261: the provider this tab is, as the catalog describes it. [ProviderEntry.id] is the identity; everything
     * else on the entry (label, URLs, accent, icon, quota flag) is data the tab reads rather than carries.
     */
    val provider: ProviderEntry,
    val customLabel: String = "${provider.label} #1",
    val currentUrl: String = provider.url,
    val title: String = customLabel,
    val progress: Int = 0,
    val isLoading: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isInitialized: Boolean = false,
    val isBusySummarizing: Boolean = false,
    val isDesktopMode: Boolean = false,
    val cookiePartitionKey: String = "slot_${provider.id}_$tabId",
    val activeChainId: String? = null,
    val nextHopNumber: Int = 1,
    val previousHandoffBrief: String? = null,
    val activeChainSourceKey: String? = null,
    val pendingChainContinuation: Boolean = false,
    val cooldownUntilEpochMs: Long? = null,
    val liveContextCharCount: Int = 0,
    val restorableDraftText: String? = null,
    val connectionError: WebViewErrorState? = null
) {
    companion object {
        /**
         * Not a provider: the value a tab carries only when the catalog could not be read at all, so that reading
         * `activeTab` on a broken build renders an empty bar instead of throwing. Nothing opens from it.
         */
        val NONE = TabUiState(
            tabId = "",
            provider = ProviderEntry.NONE,
            customLabel = "",
            title = ""
        )
    }
}

/**
 * r295: the bulk-export sheet's state - the rows it shows and the boxes that are checked.
 *
 * The rows are built from the same gathered conversations the archive is built from, so the sheet cannot
 * offer a conversation the export does not have. The conversations themselves stay in the ViewModel: a
 * row is a few strings, a conversation is its whole Markdown.
 */
data class BulkExportSelectionState(
    val rows: List<com.multiai.browser.data.export.BulkExportRow>,
    val selected: Set<Long>
) {
    val selectedCount: Int get() = selected.size
}

/**
 * r292: the handoff the probe interrupted, kept whole so confirming runs the same transfer the tap asked for.
 */
data class PendingHandoffTransfer(
    val targetTabId: String,
    val startFreshChat: Boolean,
    val attachRawMd: Boolean,
    val autoSend: Boolean,
    val gate: com.multiai.browser.scraper.HandoffGate
)

data class BrowserUiState(
    // r261: empty until [initial] builds the first-run tabs from the catalog. A bare BrowserUiState is the state
    // before the provider list is known, not a state the app runs in.
    val tabOrder: List<String> = emptyList(),
    val activeTabId: String = "",
    val activeTopicId: String = "topic-a",
    val topics: List<TopicWorkspaceUiState> = listOf(
        TopicWorkspaceUiState(
            topicId = "topic-a",
            title = "Topic A",
            activeAccountSlotId = "",
            lastChatUrl = ""
        )
    ),
    val activePoolTabIds: List<String> = emptyList(),
    val evictedPoolCount: Int = 0,
    val layoutMode: NavigationLayoutMode = NavigationLayoutMode.BOTTOM_BAR,
    val isExtracting: Boolean = false,
    val isCompressing: Boolean = false,
    val compressionStatusMessage: String? = null,
    val extractionTurnCount: Int = 0,
    /** Manual capture is running: the user is scrolling and turns are landing on disk. */
    val isManualCaptureActive: Boolean = false,
    val manualCaptureTurnCount: Int = 0,
    /**
     * The page stopped reporting: it navigated, or the WebView was evicted. What was captured is
     * already on disk, so this is a prompt to save rather than a failure.
     */
    val manualCaptureStalled: Boolean = false,
    /**
     * r240: why the running capture was started. The Save control continues that press and names
     * itself from it, so the button he presses is the button he meant.
     */
    val manualCaptureIntent: CaptureIntent? = null,
    val isInjectingHandoff: Boolean = false,
    val injectionStatusMessage: String? = null,
    val isSettingsOpen: Boolean = false,
    val isDiagnosticRecording: Boolean = false,
    val darkModeForWebsites: Boolean = true,
    val googleUaSpoofEnabled: Boolean = true,
    val showAddAccountDialog: Boolean = false,
    /**
     * True when this device's WebView can keep separate profiles per account slot. The Add Account
     * dialog says which of the two behaviours it will get instead of promising isolation always.
     */
    val showNewTopicDialog: Boolean = false,
    val showSavedBriefsArchive: Boolean = false,
    val showGoogleSignOutConfirm: Boolean = false,
    val savedTranscriptCount: Int = 0,
    val savedTranscripts: List<ChatTranscriptEntity> = emptyList(),
    val quotaAlert: QuotaAlertState? = null,
    val longChatAlert: LongChatThresholdAlertState? = null,
    val quickSummaryDialog: QuickSummaryDialogState? = null,
    /** R04b: a tool call waiting for the user's decision. Null when nothing is waiting. */
    val pendingToolApproval: PendingToolApproval? = null,
    /** R05: the last thing the MCP connect attempt said, and the tools it found. */
    val mcpStatusMessage: String = "",
    val mcpToolNames: List<String> = emptyList(),
    /** R05b: the loaded marketplace list, where it was loaded from, and the sentence about the last attempt. */
    val mcpMarketEntries: List<com.multiai.browser.scraper.McpMarketEntry> = emptyList(),
    val mcpMarketCatalogUrl: String = "",
    val mcpMarketStatus: String = "",
    /** R08: every stored memory, newest first, and the sentence about the last action on one. */
    val memories: List<com.multiai.browser.data.local.MemoryEntity> = emptyList(),
    val memoryStatus: String = "",
    val summarizationError: SummarizationErrorState? = null,
    val latestHandoffReady: HandoffReadyEvent? = null,
    val showTargetPicker: Boolean = false,
    /**
     * r292: a handoff waiting for a tap because the app cannot promise the brief fits. Null when nothing is
     * waiting. The verdict inside is the probe's own, so the dialog prints the sentence it produced.
     */
    val handoffFitWarning: PendingHandoffTransfer? = null,
    /** r295: the bulk-export selection sheet, or null when it is closed. */
    val bulkExportSelection: BulkExportSelectionState? = null,
    val activeHandoffBanner: ActiveHandoffBannerState? = null,
    val autoAttachRawMdOnFileChooser: Boolean = false,
    val hasPendingFileChooserPrompt: Boolean = false,
    // ── r214: fan-out ────────────────────────────────────────────────────────
    // One question to several tabs at once, then the answers read back side by side. Kept in the
    // UI state rather than in the dialog so a rotation mid-send does not lose the targets.
    // r217: second opinion — this tab's answer, handed to another tab to be criticised.
    val showSecondOpinionDialog: Boolean = false,
    val secondOpinionSourceTabId: String? = null,
    val secondOpinionTargetTabId: String? = null,
    val isSecondOpinionSending: Boolean = false,
    // ── r354: compare view ───────────────────────────────────────────────────
    // One prompt, two tabs, read side by side. The session lives in the state so a rotation mid-send keeps
    // what has already come back.
    val showCompareDialog: Boolean = false,
    val comparePrompt: String = "",
    val compareLeftProviderId: String? = null,
    val compareRightProviderId: String? = null,
    val compareStartFresh: Boolean = true,
    val compareSession: com.multiai.browser.data.compare.CompareSession? = null,
    val isComparing: Boolean = false,
    // ── Broadcast results, Quick Send, Prompt Queue, Outline & Find-in-Page ─
    val latestBroadcastRun: com.multiai.browser.data.export.BroadcastRun? = null,
    val showBroadcastResultsDialog: Boolean = false,
    val quickSendBarOpen: Boolean = false,
    val quickSendPrompt: String = "",
    val quickSendSelectedTabIds: Set<String> = emptySet(),
    val splitSecondaryTabId: String? = null,
    val showBookmarksDialog: Boolean = false,
    val showPersonaPickerDialog: Boolean = false,
    val showSessionDashboardDialog: Boolean = false,
    val compareBlindMode: Boolean = false,
    val compareVotedOutcome: com.multiai.browser.data.compare.ArenaOutcome? = null,
    val showArenaLeaderboardDialog: Boolean = false,
    val promptQueue: List<String> = emptyList(),
    val isPromptQueueRunning: Boolean = false,
    val promptQueueStatus: String? = null,
    val showPromptQueueDialog: Boolean = false,
    val liveOutlineItems: List<com.multiai.browser.scraper.LiveOutlineItem> = emptyList(),
    val showLiveOutlineDialog: Boolean = false,
    val findInPageOpen: Boolean = false,
    val findInPageQuery: String = "",
    val findInPageMatchIndex: Int = 0,
    val findInPageMatchTotal: Int = 0,
    // ── r355: share as a public link ─────────────────────────────────────────
    // The document is built before the dialog opens, so the confirm can name exactly what would leave.
    val showShareDialog: Boolean = false,
    val shareDocument: com.multiai.browser.data.share.ShareDocument? = null,
    // r218: the page is being scrolled by the app, not by the user, while a capture is running.
    val isAutoScrolling: Boolean = false,
    /** r218: the setting behind [isAutoScrolling]; off hides the menu entry and refuses the action. */
    val autoScrollCaptureEnabled: Boolean = true,
    val tabs: Map<String, TabUiState> = emptyMap()
) {
    val activeTab: TabUiState
        get() = tabs[activeTabId] ?: tabs.values.firstOrNull() ?: TabUiState.NONE

    val activeTopic: TopicWorkspaceUiState
        get() = topics.firstOrNull { it.topicId == activeTopicId } ?: topics.first()

    val orderedTabs: List<TabUiState>
        get() = tabOrder.mapNotNull { tabs[it] }

    companion object {
        /**
         * r191, kept: the tabs a first run opens. Every provider is available from the drawer, but opening all
         * twenty-four at launch would put twenty-four tabs on a phone bar the first time the app is started.
         */
        val DEFAULT_PROVIDER_IDS: List<String> = listOf("chatgpt", "claude", "gemini")

        /**
         * r261: the state the app starts in, built from the catalog rather than from a second list of constants.
         * A missing provider id is skipped rather than crashing, and an empty catalog produces the empty state,
         * which the screen shows as an empty browser.
         */
        fun initial(catalog: ProviderCatalog?): BrowserUiState {
            val providers = DEFAULT_PROVIDER_IDS.mapNotNull { id -> catalog?.byId(id) }
            if (providers.isEmpty()) return BrowserUiState()

            val tabs = LinkedHashMap<String, TabUiState>()
            providers.forEach { provider ->
                val slotId = "${provider.id}-1"
                tabs[slotId] = TabUiState(
                    tabId = slotId,
                    provider = provider,
                    customLabel = "${provider.label} #1"
                )
            }
            val firstSlotId = tabs.keys.first()
            return BrowserUiState(
                tabOrder = tabs.keys.toList(),
                activeTabId = firstSlotId,
                topics = listOf(
                    TopicWorkspaceUiState(
                        topicId = "topic-a",
                        title = "Topic A",
                        activeAccountSlotId = firstSlotId,
                        lastChatUrl = providers.first().url
                    )
                ),
                activePoolTabIds = listOf(firstSlotId),
                tabs = tabs
            )
        }
    }
}

