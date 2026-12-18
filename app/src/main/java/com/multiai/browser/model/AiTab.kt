package com.multiai.browser.model

import androidx.compose.ui.graphics.Color
import com.multiai.browser.data.local.ChatTranscriptEntity

enum class AiPreset(
    val id: String,
    val label: String,
    val homeUrl: String,
    val freshChatUrl: String,
    val accentColor: Color,
    val isStrictQuota: Boolean = false
) {
    CHATGPT(
        id = "chatgpt",
        label = "ChatGPT",
        homeUrl = "https://chatgpt.com",
        freshChatUrl = "https://chatgpt.com/",
        accentColor = Color(0xFF10A37F),
        isStrictQuota = false
    ),
    CLAUDE(
        id = "claude",
        label = "Claude",
        homeUrl = "https://claude.ai",
        freshChatUrl = "https://claude.ai/new",
        accentColor = Color(0xFFD97757),
        isStrictQuota = true
    ),
    GEMINI(
        id = "gemini",
        label = "Gemini",
        homeUrl = "https://gemini.google.com",
        freshChatUrl = "https://gemini.google.com/app",
        accentColor = Color(0xFF2563EB),
        isStrictQuota = false
    ),
    DEEPSEEK(
        id = "deepseek",
        label = "DeepSeek",
        homeUrl = "https://chat.deepseek.com",
        freshChatUrl = "https://chat.deepseek.com/",
        accentColor = Color(0xFF4F46E5),
        isStrictQuota = false
    ),
    DUCKAI(
        id = "duckai",
        label = "Duck.ai",
        homeUrl = "https://duck.ai",
        freshChatUrl = "https://duck.ai/",
        accentColor = Color(0xFFDE5833),
        isStrictQuota = false
    ),
    // r191: the web accounts, widened. He asked for the largest practical set rather than five — each of these is a
    // site a person already has an account on, opened in its own tab, with every tab feature working the same way.
    // The URLs are the sites' public chat entry points; none of them could be opened from here (no network on this
    // box), so the first one he tries is the first real check.
    GROK(
        id = "grok",
        label = "Grok",
        homeUrl = "https://grok.com",
        freshChatUrl = "https://grok.com/",
        accentColor = Color(0xFF1D1D1F)
    ),
    PERPLEXITY(
        id = "perplexity",
        label = "Perplexity",
        homeUrl = "https://www.perplexity.ai",
        freshChatUrl = "https://www.perplexity.ai/",
        accentColor = Color(0xFF20808D)
    ),
    COPILOT(
        id = "copilot",
        label = "Copilot",
        homeUrl = "https://copilot.microsoft.com",
        freshChatUrl = "https://copilot.microsoft.com/",
        accentColor = Color(0xFF0078D4)
    ),
    MISTRAL(
        id = "mistral",
        label = "Le Chat",
        homeUrl = "https://chat.mistral.ai",
        freshChatUrl = "https://chat.mistral.ai/chat",
        accentColor = Color(0xFFFF7000)
    ),
    QWEN(
        id = "qwen",
        label = "Qwen Chat",
        homeUrl = "https://chat.qwen.ai",
        freshChatUrl = "https://chat.qwen.ai/",
        accentColor = Color(0xFF615CED)
    ),
    KIMI(
        id = "kimi",
        label = "Kimi",
        homeUrl = "https://www.kimi.com",
        freshChatUrl = "https://www.kimi.com/",
        accentColor = Color(0xFF0F172A)
    ),
    ZAI(
        id = "zai",
        label = "Z.ai (GLM)",
        homeUrl = "https://chat.z.ai",
        freshChatUrl = "https://chat.z.ai/",
        accentColor = Color(0xFF0EA5E9)
    ),
    POE(
        id = "poe",
        label = "Poe",
        homeUrl = "https://poe.com",
        freshChatUrl = "https://poe.com/",
        accentColor = Color(0xFF5D3FD3)
    ),
    YOU(
        id = "you",
        label = "You.com",
        homeUrl = "https://you.com",
        freshChatUrl = "https://you.com/",
        accentColor = Color(0xFF7C3AED)
    ),
    PI(
        id = "pi",
        label = "Pi",
        homeUrl = "https://pi.ai",
        freshChatUrl = "https://pi.ai/talk",
        accentColor = Color(0xFF10B981)
    ),
    HUGGINGCHAT(
        id = "huggingchat",
        label = "HuggingChat",
        homeUrl = "https://huggingface.co/chat",
        freshChatUrl = "https://huggingface.co/chat/",
        accentColor = Color(0xFFEAB308)
    ),
    CEREBRAS(
        id = "cerebras",
        label = "Cerebras Chat",
        homeUrl = "https://cloud.cerebras.ai",
        freshChatUrl = "https://cloud.cerebras.ai/",
        accentColor = Color(0xFFF97316)
    ),
    OPENROUTER_CHAT(
        id = "openrouter-chat",
        label = "OpenRouter Chat",
        homeUrl = "https://openrouter.ai/chat",
        freshChatUrl = "https://openrouter.ai/chat",
        accentColor = Color(0xFF6366F1)
    ),
    META_AI(
        id = "meta-ai",
        label = "Meta AI",
        homeUrl = "https://www.meta.ai",
        freshChatUrl = "https://www.meta.ai/",
        accentColor = Color(0xFF0064E0)
    ),
    PHIND(
        id = "phind",
        label = "Phind",
        homeUrl = "https://www.phind.com",
        freshChatUrl = "https://www.phind.com/",
        accentColor = Color(0xFF22D3EE)
    ),
    V0(
        id = "v0",
        label = "v0",
        homeUrl = "https://v0.dev",
        freshChatUrl = "https://v0.dev/chat",
        accentColor = Color(0xFF111827)
    );

    companion object {
        /**
         * r191: the tabs a first run opens. Every preset is available from the "+" button, but opening all of them
         * at launch would put twenty-one tabs on a phone bar the first time the app is started — the widenings
         * would read as a mess rather than as a choice.
         */
        val DEFAULT_TABS: List<AiPreset> = listOf(CHATGPT, CLAUDE, GEMINI)
    }
}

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
    val preset: AiPreset,
    val customLabel: String = "${preset.label} #1",
    val currentUrl: String = preset.homeUrl,
    val title: String = customLabel,
    val progress: Int = 0,
    val isLoading: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isInitialized: Boolean = false,
    val isBusySummarizing: Boolean = false,
    val isDesktopMode: Boolean = false,
    val cookiePartitionKey: String = "slot_${preset.id}_$tabId",
    val activeChainId: String? = null,
    val nextHopNumber: Int = 1,
    val previousHandoffBrief: String? = null,
    val activeChainSourceKey: String? = null,
    val pendingChainContinuation: Boolean = false,
    val cooldownUntilEpochMs: Long? = null,
    val liveContextCharCount: Int = 0,
    val restorableDraftText: String? = null,
    val connectionError: WebViewErrorState? = null
)

data class BrowserUiState(
    val tabOrder: List<String> = AiPreset.DEFAULT_TABS.map { "${it.id}-1" },
    val activeTabId: String = "chatgpt-1",
    val activeTopicId: String = "topic-a",
    val topics: List<TopicWorkspaceUiState> = listOf(
        TopicWorkspaceUiState(
            topicId = "topic-a",
            title = "Topic A",
            activeAccountSlotId = "chatgpt-1",
            lastChatUrl = AiPreset.CHATGPT.homeUrl
        )
    ),
    val activePoolTabIds: List<String> = listOf("chatgpt-1"),
    val evictedPoolCount: Int = 0,
    val layoutMode: NavigationLayoutMode = NavigationLayoutMode.BOTTOM_BAR,
    val isExtracting: Boolean = false,
    val isCompressing: Boolean = false,
    val compressionStatusMessage: String? = null,
    val extractionTurnCount: Int = 0,
    /** Manual capture is running: the user is scrolling and turns are landing on disk. */
    val isManualCaptureActive: Boolean = false,
    val manualCaptureTurnCount: Int = 0,
    val manualCaptureReachedTop: Boolean = false,
    /**
     * The page stopped reporting: it navigated, or the WebView was evicted. What was captured is
     * already on disk, so this is a prompt to save rather than a failure.
     */
    val manualCaptureStalled: Boolean = false,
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
    val summarizationError: SummarizationErrorState? = null,
    val latestHandoffReady: HandoffReadyEvent? = null,
    val showTargetPicker: Boolean = false,
    val activeHandoffBanner: ActiveHandoffBannerState? = null,
    val autoAttachRawMdOnFileChooser: Boolean = false,
    val hasPendingFileChooserPrompt: Boolean = false,
    // ── r214: fan-out ────────────────────────────────────────────────────────
    // One question to several tabs at once, then the answers read back side by side. Kept in the
    // UI state rather than in the dialog so a rotation mid-send does not lose the targets.
    val showFanOutDialog: Boolean = false,
    val fanOutPrompt: String = "",
    val fanOutTargetIds: Set<String> = emptySet(),
    val fanOutSentTabIds: Set<String> = emptySet(),
    val isFanOutSending: Boolean = false,
    val showFanOutCompare: Boolean = false,
    val isFanOutComparing: Boolean = false,
    val fanOutResults: List<FanOutAnswer> = emptyList(),
    // r217: second opinion — this tab's answer, handed to another tab to be criticised.
    val showSecondOpinionDialog: Boolean = false,
    val secondOpinionSourceTabId: String? = null,
    val secondOpinionTargetTabId: String? = null,
    val isSecondOpinionSending: Boolean = false,
    // r218: the page is being scrolled by the app, not by the user, while a capture is running.
    val isAutoScrolling: Boolean = false,
    /** r218: the setting behind [isAutoScrolling]; off hides the menu entry and refuses the action. */
    val autoScrollCaptureEnabled: Boolean = true,
    val tabs: Map<String, TabUiState> = AiPreset.DEFAULT_TABS.associate { preset ->
        val slotId = "${preset.id}-1"
        slotId to TabUiState(
            tabId = slotId,
            preset = preset,
            customLabel = "${preset.label} #1"
        )
    }
) {
    val activeTab: TabUiState
        get() = tabs[activeTabId] ?: tabs.values.first()

    val activeTopic: TopicWorkspaceUiState
        get() = topics.firstOrNull { it.topicId == activeTopicId } ?: topics.first()

    val orderedTabs: List<TabUiState>
        get() = tabOrder.mapNotNull { tabs[it] }
}

/**
 * r214: one tab's answer inside a fan-out comparison.
 *
 * [text] is the transcript markdown the extractor produced for that tab, trimmed for display;
 * [error] is set when that tab produced nothing readable. Exactly one of the two is meaningful, and
 * [error] is never a substitute for a page that simply had no answer yet.
 */
data class FanOutAnswer(
    val tabId: String,
    val label: String,
    val presetId: String,
    val text: String,
    val error: String? = null
)
