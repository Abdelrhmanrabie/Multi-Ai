package com.multiai.browser.ui

import android.Manifest
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.multiai.browser.data.export.TranscriptExporter
import com.multiai.browser.data.local.BrowserDatabase
import com.multiai.browser.data.local.ChatTranscriptEntity
import com.multiai.browser.data.local.TopicEntity
import com.multiai.browser.data.settings.CompressionSettings
import com.multiai.browser.data.settings.ApiProfile
import com.multiai.browser.data.settings.CompressionSettingsRepository
import com.multiai.browser.data.settings.PersistedSessionState
import com.multiai.browser.data.settings.PersistedTabSlot
import com.multiai.browser.data.settings.SessionStateRepository
import com.multiai.browser.model.ActiveHandoffBannerState
import com.multiai.browser.model.AiPreset
import com.multiai.browser.model.BrowserUiState
import com.multiai.browser.model.COOLDOWN_FIVE_HOURS_MS
import com.multiai.browser.model.FanOutAnswer
import com.multiai.browser.notify.ReplyNotifier
import com.multiai.browser.model.HandoffReadyEvent
import com.multiai.browser.model.LongChatThresholdAlertState
import com.multiai.browser.model.NavigationLayoutMode
import com.multiai.browser.model.QuickSummaryDialogState
import com.multiai.browser.model.QuotaAlertState
import com.multiai.browser.model.SummarizationErrorState
import com.multiai.browser.model.TabUiState
import com.multiai.browser.model.TopicWorkspaceUiState
import com.multiai.browser.model.WebViewErrorState
import com.multiai.browser.scraper.CompressionService
import com.multiai.browser.scraper.ConnectionTestResult
import com.multiai.browser.scraper.DiagnosticRecorder
import com.multiai.browser.scraper.HandoffInjector
import com.multiai.browser.scraper.ScraperConfigRepository
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.UserAgentExceptionsRepository
import com.multiai.browser.scraper.ChunkedTranscriptBridge
import com.multiai.browser.webview.TabSiteDataClearResult
import com.multiai.browser.webview.WebViewEventListener
import com.multiai.browser.webview.WebViewPool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File

enum class PendingFileChooserAction {
    ATTACH_RAW_MD,
    CHOOSE_OTHER_FILE,
    CANCEL
}

class BrowserViewModel(application: Application) : AndroidViewModel(application), WebViewEventListener {

    private val _uiState = MutableStateFlow(BrowserUiState())
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    private val _popupWebView = MutableStateFlow<WebView?>(null)
    val popupWebView: StateFlow<WebView?> = _popupWebView.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 6)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    var launchSystemFileChooser: ((ValueCallback<Array<Uri>>?, WebChromeClient.FileChooserParams?) -> Boolean)? = null
    var launchAudioPermissionPrompt: (() -> Unit)? = null
    var launchCreateMarkdownDocument: ((suggestedFileName: String, markdownContent: String) -> Unit)? = null

    private var heldFilePathCallback: ValueCallback<Array<Uri>>? = null
    private var heldFileChooserParams: WebChromeClient.FileChooserParams? = null
    private var pendingAudioPermissionRequest: PermissionRequest? = null
    @Volatile
    private var pendingMarkdownFilePath: String? = null
    @Volatile
    private var pendingMarkdownFileTabId: String? = null
    private val markdownFileChooserMutex = Mutex()

    private val scraperConfigRepository = ScraperConfigRepository(application.applicationContext)
    private val settingsRepository = CompressionSettingsRepository(application.applicationContext)
    private val sessionStateRepository = SessionStateRepository(application.applicationContext)
    private val userAgentExceptionsRepository =
        UserAgentExceptionsRepository(application.applicationContext)
    /** r218: whether the app may scroll a conversation by itself while capturing it. */
    private val capturePreferences =
        com.multiai.browser.data.settings.CapturePreferences(application.applicationContext)
    /** What the app has learned about each provider by being refused by it (r158). */
    private val providerCooldowns = com.multiai.browser.data.settings.ProviderCooldowns(
        java.io.File(application.filesDir, "provider-cooldowns.tsv")
    )

    private val compressionService = CompressionService(
        onProviderRefused = { baseUrl, status, retryAfterMs ->
            providerCooldowns.record(baseUrl, status, retryAfterMs)
        },
        onProviderAnswered = { baseUrl -> providerCooldowns.recordSuccess(baseUrl) },
        providerCooldowns = providerCooldowns
    )
    private val database = BrowserDatabase.getInstance(application)
    private val transcriptDao = database.chatTranscriptDao()
    private val topicDao = database.topicDao()
    private val transcriptExporter = TranscriptExporter(application.applicationContext)
    /**
     * Receives turns from the manual-capture script and appends each one to the transcript file as
     * it is captured, so an eviction costs the turn in flight and nothing else.
     */
    private val transcriptStreamBridge = com.multiai.browser.scraper.TranscriptStreamBridge()

    private data class ManualCaptureSession(
        val sessionId: String,
        val tabId: String,
        val destPath: String,
        val providerId: String,
        val providerLabel: String,
        val sourceUrl: String,
        val pageTitle: String,
        val timestampMs: Long,
        val chainId: String,
        val hopNumber: Int,
        val profile: com.multiai.browser.scraper.ScraperProfile,
        /** The generation the renderer resolved, when the page reported one. */
        val matchedSelectorVersion: String? = null
    )

    private var manualCaptureSession: ManualCaptureSession? = null
    private var manualCapturePollJob: Job? = null
    val webViewPool = WebViewPool(
        appContext = application.applicationContext,
        scraperConfigRepository = scraperConfigRepository,
        transcriptExporter = transcriptExporter,
        listener = this,
        userAgentExceptions = userAgentExceptionsRepository
    )

    /**
     * r169: the sites dark mode must not touch, and the store behind them. Assigned here rather than inside the
     * pool so the pool keeps knowing nothing about preferences.
     */
    private val darkSiteOverrides = com.multiai.browser.webview.DarkSiteOverrides(
        com.multiai.browser.data.settings.DarkSitePreferences(application)
    ).also { overrides -> webViewPool.darkSiteOverrides = overrides }

    /**
     * r170: the excluded hosts, as state.
     *
     * r169 exposed `isActiveSiteKeptLight()` as a plain function read during composition. Nothing about it was
     * observable, so pressing the toggle wrote the preference and re-injected the page while the button's icon
     * stayed on the old value until some unrelated state change happened to recompose the bar — a control that
     * says one thing and does another. The set is the state now.
     */
    private val _keptLightHosts = MutableStateFlow(darkSiteOverrides.hosts())
    val keptLightHosts: StateFlow<Set<String>> = _keptLightHosts.asStateFlow()

    val compressionSettings: StateFlow<CompressionSettings> = settingsRepository.settings

    private val lastQuotaAlertEpochByTab = mutableMapOf<String, Long>()
    private val lastLongChatAlertEpochByTab = mutableMapOf<String, Long>()
    private val lastThresholdAlertCharCountByTab = mutableMapOf<String, Int>()
    private val lastTransientNoticeEpochByTab = mutableMapOf<String, Long>()
    private var activeOperationJob: Job? = null

    /** r215: one pending "reply finished" check per tab, replaced every time that tab grows. */
    private val replyFinishedJobs = mutableMapOf<String, Job>()
    private var activeInjectionJob: Job? = null
    private var injectionGeneration = 0L
    private var persistSessionJob: Job? = null

    init {
        viewModelScope.launch {
            val restored = withContext(Dispatchers.IO) {
                sessionStateRepository.loadSession()
            }
            if (restored != null && restored.tabs.isNotEmpty()) {
                val restoredTabs = linkedMapOf<String, TabUiState>()
                val restoredOrder = mutableListOf<String>()
                restored.tabs.forEach { slot ->
                    val preset = AiPreset.entries.firstOrNull { it.id == slot.presetId } ?: return@forEach
                    restoredOrder += slot.tabId
                    restoredTabs[slot.tabId] = TabUiState(
                        tabId = slot.tabId,
                        preset = preset,
                        customLabel = slot.customLabel,
                        currentUrl = slot.lastVisitedUrl,
                        title = slot.customLabel,
                        isDesktopMode = slot.isDesktopMode,
                        cookiePartitionKey = webViewPool.sessionIsolationManager.buildPartitionKey(slot.tabId, preset.id),
                        activeChainId = slot.activeChainId,
                        nextHopNumber = slot.nextHopNumber,
                        previousHandoffBrief = slot.previousHandoffBrief,
                        activeChainSourceKey = slot.activeChainSourceKey
                            ?: CompressionService.normalizeConversationChainKey(slot.lastVisitedUrl),
                        pendingChainContinuation = slot.pendingChainContinuation,
                        cooldownUntilEpochMs = slot.cooldownUntilEpochMs
                    )
                }
                if (restoredOrder.isNotEmpty()) {
                    _uiState.update { state ->
                        state.copy(
                            tabOrder = restoredOrder,
                            activeTabId = restored.activeTabId,
                            activeTopicId = restored.activeTopicId.ifBlank { state.activeTopicId },
                            layoutMode = restored.layoutMode,
                            darkModeForWebsites = restored.darkModeForWebsites,
                            autoScrollCaptureEnabled = capturePreferences.isAutoScrollEnabled(),
                            tabs = restoredTabs
                        )
                    }
                    webViewPool.setDarkModeForWebsites(restored.darkModeForWebsites)
                } else {
                    webViewPool.setDarkModeForWebsites(_uiState.value.darkModeForWebsites)
                }
            } else {
                webViewPool.setDarkModeForWebsites(_uiState.value.darkModeForWebsites)
            }
            // r218: the setting lives in its own preferences file, so it is read whatever the session did.
            _uiState.update { it.copy(autoScrollCaptureEnabled = capturePreferences.isAutoScrollEnabled()) }

            val restoredUaSpoof = restored?.googleUaSpoof ?: _uiState.value.googleUaSpoofEnabled
            _uiState.update { it.copy(googleUaSpoofEnabled = restoredUaSpoof) }
            webViewPool.setGoogleUaSpoofEnabled(restoredUaSpoof)

            withContext(Dispatchers.IO) {
                if (topicDao.count() == 0) {
                    val activeTab = _uiState.value.activeTab
                    topicDao.upsert(
                        TopicEntity(
                            topicId = "topic-a",
                            title = "Topic A",
                            activeAccountSlotId = activeTab.tabId,
                            lastChatUrl = activeTab.currentUrl,
                            hopCount = activeTab.nextHopNumber,
                            activeChainId = activeTab.activeChainId,
                            latestHandoffBrief = activeTab.previousHandoffBrief
                        )
                    )
                }
            }

            ensureTabInitializedAsync(_uiState.value.activeTabId)
        }

        topicDao.observeAll()
            .onEach { entities ->
                if (entities.isNotEmpty()) {
                    _uiState.update { state ->
                        val mapped = sortTopicsStable(
                            entities.map { entity ->
                                TopicWorkspaceUiState(
                                    topicId = entity.topicId,
                                    title = entity.title,
                                    activeAccountSlotId = entity.activeAccountSlotId,
                                    lastChatUrl = entity.lastChatUrl,
                                    hopCount = entity.hopCount,
                                    activeChainId = entity.activeChainId,
                                    latestHandoffBrief = entity.latestHandoffBrief,
                                    rawTranscriptPath = entity.rawTranscriptPath,
                                    updatedAtEpochMs = entity.updatedAtEpochMs
                                )
                            }
                        )
                        val resolvedActiveTopic = if (mapped.any { it.topicId == state.activeTopicId }) {
                            state.activeTopicId
                        } else {
                            mapped.first().topicId
                        }
                        state.copy(
                            topics = mapped,
                            activeTopicId = resolvedActiveTopic
                        )
                    }
                }
            }
            .launchIn(viewModelScope)

        transcriptDao.observeCount()
            .onEach { count ->
                _uiState.update { it.copy(savedTranscriptCount = count) }
            }
            .launchIn(viewModelScope)

        transcriptDao.observeAll()
            .onEach { entities ->
                _uiState.update { it.copy(savedTranscripts = entities) }
            }
            .launchIn(viewModelScope)

        DiagnosticRecorder.isRecording
            .onEach { recording ->
                _uiState.update { it.copy(isDiagnosticRecording = recording) }
            }
            .launchIn(viewModelScope)
    }

    fun selectTab(tabId: String) {
        val currentState = _uiState.value
        if (tabId == currentState.activeTabId || !currentState.tabs.containsKey(tabId)) return
        _uiState.update { state ->
            state.copy(activeTabId = tabId)
        }
        val activeTab = _uiState.value.activeTab
        updateActiveTopicSnapshot(
            activeAccountSlotId = activeTab.tabId,
            lastChatUrl = activeTab.currentUrl
        )
        schedulePersistSession()
        viewModelScope.launch {
            ensureTabInitializedAsync(tabId)
        }
    }

    fun getActiveLongChatThresholdChars(tabId: String = _uiState.value.activeTabId): Int {
        val tab = _uiState.value.tabs[tabId] ?: return 25_000
        return scraperConfigRepository.getProfile(tab.preset.id, tab.currentUrl)
            .quotaTriggers
            .longChatThresholdChars
    }

    fun openNewTopicDialog() {
        _uiState.update { it.copy(showNewTopicDialog = true) }
    }

    fun dismissNewTopicDialog() {
        _uiState.update { it.copy(showNewTopicDialog = false) }
    }

    fun createTopic(rawTitle: String, initialSlotId: String) {
        val currentState = _uiState.value
        if (currentState.isExtracting || currentState.isCompressing || currentState.isInjectingHandoff) {
            _snackbarEvents.tryEmit("Please wait for the active AI operation to finish.")
            return
        }
        val outgoingTopic = currentState.activeTopic
        val outgoingTab = currentState.activeTab
        val resolvedSlot = currentState.tabs[initialSlotId] ?: outgoingTab
        val alreadyInitialized = webViewPool.getIfInitialized(resolvedSlot.tabId) != null
        val cleanTitle = rawTitle.trim().ifBlank { "Topic ${currentState.topics.size + 1}" }
        val newTopicId = "topic-${System.currentTimeMillis()}"
        val now = System.currentTimeMillis()

        val savedOutgoing = TopicEntity(
            topicId = outgoingTopic.topicId,
            title = outgoingTopic.title,
            activeAccountSlotId = outgoingTab.tabId,
            lastChatUrl = outgoingTab.currentUrl,
            hopCount = outgoingTab.nextHopNumber,
            activeChainId = outgoingTab.activeChainId,
            latestHandoffBrief = outgoingTab.previousHandoffBrief,
            rawTranscriptPath = outgoingTopic.rawTranscriptPath,
            updatedAtEpochMs = outgoingTopic.updatedAtEpochMs
        )
        val createdEntity = TopicEntity(
            topicId = newTopicId,
            title = cleanTitle,
            activeAccountSlotId = resolvedSlot.tabId,
            lastChatUrl = resolvedSlot.preset.homeUrl,
            hopCount = 1,
            activeChainId = null,
            latestHandoffBrief = null,
            rawTranscriptPath = null,
            updatedAtEpochMs = now
        )

        viewModelScope.launch(Dispatchers.IO) {
            topicDao.upsert(savedOutgoing)
            topicDao.upsert(createdEntity)
        }

        _uiState.update { state ->
            val updatedSlot = resolvedSlot.copy(
                currentUrl = resolvedSlot.preset.homeUrl,
                activeChainId = null,
                nextHopNumber = 1,
                previousHandoffBrief = null,
                activeChainSourceKey = CompressionService.normalizeConversationChainKey(resolvedSlot.preset.homeUrl),
                pendingChainContinuation = false,
                liveContextCharCount = 0,
                restorableDraftText = null
            )
            state.copy(
                showNewTopicDialog = false,
                quotaAlert = null,
                longChatAlert = null,
                showTargetPicker = false,
                activeHandoffBanner = null,
                activeTopicId = newTopicId,
                activeTabId = resolvedSlot.tabId,
                tabs = state.tabs + (resolvedSlot.tabId to updatedSlot),
                topics = sortTopicsStable(
                    state.topics + TopicWorkspaceUiState(
                        topicId = newTopicId,
                        title = cleanTitle,
                        activeAccountSlotId = resolvedSlot.tabId,
                        lastChatUrl = resolvedSlot.preset.homeUrl,
                        hopCount = 1,
                        updatedAtEpochMs = now
                    )
                )
            )
        }
        schedulePersistSession()
        viewModelScope.launch {
            ensureTabInitializedAsync(resolvedSlot.tabId)
            if (alreadyInitialized) {
                webViewPool.loadUrl(resolvedSlot.tabId, resolvedSlot.preset.homeUrl)
            }
        }
        _snackbarEvents.tryEmit("Created workspace \"$cleanTitle\" on ${resolvedSlot.customLabel}")
    }

    /**
     * r221: remove a workspace topic.
     *
     * The conversations themselves live in the provider tabs and are untouched; what is deleted is the
     * topic's record of which account slot and which chat URL it was on. One topic always stays, because
     * the app has no meaningful state without a workspace to show.
     */
    fun deleteTopic(topicId: String) {
        val state = _uiState.value
        if (state.topics.size <= 1) {
            _snackbarEvents.tryEmit("لازم يفضل topic واحد على الأقل.")
            return
        }
        val remaining = state.topics.filterNot { it.topicId == topicId }
        if (remaining.size == state.topics.size) return
        val nextActive = if (state.activeTopicId == topicId) remaining.first().topicId
        else state.activeTopicId
        _uiState.update { it.copy(topics = remaining, activeTopicId = nextActive) }
        viewModelScope.launch(Dispatchers.IO) { topicDao.deleteById(topicId) }
        _snackbarEvents.tryEmit("الـtopic اتمسح.")
    }

    fun selectTopic(targetTopicId: String) {
        val currentState = _uiState.value
        if (targetTopicId == currentState.activeTopicId) return
        if (currentState.isExtracting || currentState.isCompressing || currentState.isInjectingHandoff) {
            _snackbarEvents.tryEmit("Please wait for the active AI operation to finish.")
            return
        }
        val targetTopic = currentState.topics.firstOrNull { it.topicId == targetTopicId } ?: return
        val outgoingTopic = currentState.activeTopic
        val outgoingTab = currentState.activeTab

        val savedOutgoing = TopicEntity(
            topicId = outgoingTopic.topicId,
            title = outgoingTopic.title,
            activeAccountSlotId = outgoingTab.tabId,
            lastChatUrl = outgoingTab.currentUrl,
            hopCount = outgoingTab.nextHopNumber,
            activeChainId = outgoingTab.activeChainId,
            latestHandoffBrief = outgoingTab.previousHandoffBrief,
            rawTranscriptPath = outgoingTopic.rawTranscriptPath,
            updatedAtEpochMs = outgoingTopic.updatedAtEpochMs
        )
        viewModelScope.launch(Dispatchers.IO) {
            topicDao.upsert(savedOutgoing)
        }

        val resolvedSlotId = if (currentState.tabs.containsKey(targetTopic.activeAccountSlotId)) {
            targetTopic.activeAccountSlotId
        } else {
            currentState.activeTabId
        }
        val targetSlot = currentState.tabs[resolvedSlotId] ?: currentState.activeTab
        val resumeUrl = targetTopic.lastChatUrl.ifBlank { targetSlot.preset.homeUrl }
        val needsUrlLoad = targetSlot.currentUrl != resumeUrl

        _uiState.update { state ->
            val updatedTopics = state.topics.map { t ->
                if (t.topicId == outgoingTopic.topicId) {
                    t.copy(
                        activeAccountSlotId = outgoingTab.tabId,
                        lastChatUrl = outgoingTab.currentUrl,
                        hopCount = outgoingTab.nextHopNumber,
                        activeChainId = outgoingTab.activeChainId,
                        latestHandoffBrief = outgoingTab.previousHandoffBrief
                    )
                } else {
                    t
                }
            }
            val updatedSlot = targetSlot.copy(
                currentUrl = resumeUrl,
                activeChainId = targetTopic.activeChainId,
                nextHopNumber = targetTopic.hopCount,
                previousHandoffBrief = targetTopic.latestHandoffBrief,
                activeChainSourceKey = CompressionService.normalizeConversationChainKey(resumeUrl),
                pendingChainContinuation = false
            )
            state.copy(
                quotaAlert = null,
                longChatAlert = null,
                showTargetPicker = false,
                activeHandoffBanner = null,
                topics = sortTopicsStable(updatedTopics),
                activeTopicId = targetTopicId,
                activeTabId = resolvedSlotId,
                tabs = state.tabs + (resolvedSlotId to updatedSlot)
            )
        }

        schedulePersistSession()
        viewModelScope.launch {
            ensureTabInitializedAsync(resolvedSlotId)
            if (needsUrlLoad) {
                webViewPool.loadUrl(resolvedSlotId, resumeUrl)
            }
        }
        _snackbarEvents.tryEmit(
            "Switched to \"${targetTopic.title}\" · ${targetSlot.customLabel} (Hop #${targetTopic.hopCount})"
        )
    }

    fun openAddAccountDialog() {
        _uiState.update { it.copy(showAddAccountDialog = true) }
    }

    fun dismissAddAccountDialog() {
        _uiState.update { it.copy(showAddAccountDialog = false) }
    }

    fun addAccountSlot(preset: AiPreset, rawLabel: String) {
        if (!webViewPool.accountProfiles.isRealIsolationAvailable) {
            // The dialog promises a second, separately signed-in account, so a slot that would
            // share the first one's jar is not added at all. The old snapshot-and-swap path could
            // not keep that promise for two accounts on one provider, which is why it is gone
            // rather than offered as a quiet fallback.
            _snackbarEvents.tryEmit(
                "This device's WebView cannot keep separate accounts. Update Android System WebView and try again."
            )
            return
        }
        val currentState = _uiState.value
        val existingCount = currentState.tabs.values.count { it.preset == preset }
        val nextIndex = existingCount + 1
        var candidateId = "${preset.id}-$nextIndex"
        var suffix = nextIndex
        while (currentState.tabs.containsKey(candidateId)) {
            suffix += 1
            candidateId = "${preset.id}-$suffix"
        }

        val cleanLabel = rawLabel.trim().ifBlank { "${preset.label} #$nextIndex" }
        val partitionKey = webViewPool.sessionIsolationManager.buildPartitionKey(candidateId, preset.id)
        val newTab = TabUiState(
            tabId = candidateId,
            preset = preset,
            customLabel = cleanLabel,
            currentUrl = preset.homeUrl,
            title = cleanLabel,
            cookiePartitionKey = partitionKey
        )

        _uiState.update { state ->
            state.copy(
                showAddAccountDialog = false,
                tabOrder = state.tabOrder + candidateId,
                activeTabId = candidateId,
                tabs = state.tabs + (candidateId to newTab)
            )
        }
        schedulePersistSession()
        viewModelScope.launch {
            ensureTabInitializedAsync(candidateId)
        }
        _snackbarEvents.tryEmit("Added $cleanLabel with its own WebView profile")
    }

    fun closeActiveAccountSlot() {
        removeAccountSlot(_uiState.value.activeTabId)
    }

    fun removeAccountSlot(tabId: String) {
        val currentState = _uiState.value
        if (currentState.tabOrder.size <= 1) {
            _snackbarEvents.tryEmit("At least one AI account tab must remain open.")
            return
        }
        val removed = currentState.tabs[tabId] ?: return
        if (
            currentState.isExtracting ||
            currentState.isCompressing ||
            currentState.isInjectingHandoff
        ) {
            _snackbarEvents.tryEmit("Wait until ${removed.customLabel} finishes active AI tasks before closing.")
            return
        }
        val nextOrder = currentState.tabOrder.filter { it != tabId }
        val nextTabs = currentState.tabs - tabId
        val nextActiveId = if (currentState.activeTabId == tabId) {
            nextOrder.first()
        } else {
            currentState.activeTabId
        }
        val remappedFallbackUrl = nextTabs[nextActiveId]?.currentUrl

        lastQuotaAlertEpochByTab.remove(tabId)
        lastTransientNoticeEpochByTab.remove(tabId)
        lastLongChatAlertEpochByTab.remove(tabId)
        lastThresholdAlertCharCountByTab.remove(tabId)

        val updatedTopicsForDb = mutableListOf<TopicEntity>()
        _uiState.update { state ->
            val remappedTopics = state.topics.map { topic ->
                if (topic.activeAccountSlotId == tabId) {
                    val updated = topic.copy(
                        activeAccountSlotId = nextActiveId,
                        lastChatUrl = remappedFallbackUrl ?: topic.lastChatUrl
                    )
                    updatedTopicsForDb += TopicEntity(
                        topicId = updated.topicId,
                        title = updated.title,
                        activeAccountSlotId = updated.activeAccountSlotId,
                        lastChatUrl = updated.lastChatUrl,
                        hopCount = updated.hopCount,
                        activeChainId = updated.activeChainId,
                        latestHandoffBrief = updated.latestHandoffBrief,
                        rawTranscriptPath = updated.rawTranscriptPath,
                        updatedAtEpochMs = updated.updatedAtEpochMs
                    )
                    updated
                } else {
                    topic
                }
            }
            val nextBanner = state.activeHandoffBanner?.takeUnless {
                it.targetTabId == tabId || it.event.sourceTabId == tabId
            }
            state.copy(
                tabOrder = nextOrder,
                tabs = nextTabs,
                activeTabId = nextActiveId,
                topics = sortTopicsStable(remappedTopics),
                quotaAlert = state.quotaAlert?.takeUnless { it.tabId == tabId },
                longChatAlert = state.longChatAlert?.takeUnless { it.tabId == tabId },
                activeHandoffBanner = nextBanner
            )
        }
        if (updatedTopicsForDb.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                updatedTopicsForDb.forEach { topicDao.upsert(it) }
            }
        }
        viewModelScope.launch {
            webViewPool.destroyTab(tabId)
            // Only now that the WebView is gone: the profile API refuses to delete a profile a
            // live WebView is still using. This wipes that account's cookies and storage.
            webViewPool.deleteAccountProfile(removed.cookiePartitionKey)
            ensureTabInitializedAsync(nextActiveId)
        }
        schedulePersistSession()
        _snackbarEvents.tryEmit("Closed ${removed.customLabel}")
    }

    fun toggleDesktopModeActiveTab() {
        val active = _uiState.value.activeTab
        val nextDesktop = !active.isDesktopMode
        _uiState.update { state ->
            val current = state.tabs[active.tabId] ?: return@update state
            state.copy(
                tabs = state.tabs + (active.tabId to current.copy(isDesktopMode = nextDesktop))
            )
        }
        webViewPool.setDesktopMode(active.tabId, nextDesktop)
        schedulePersistSession()
        _snackbarEvents.tryEmit(
            if (nextDesktop) "${active.customLabel}: Desktop User-Agent enabled"
            else "${active.customLabel}: Mobile User-Agent restored"
        )
    }

    /** The active page's host, or null for a page with no site (about:, data:). */
    fun activeSiteHost(): String? =
        com.multiai.browser.webview.DarkSiteOverrides.hostOf(_uiState.value.activeTab.currentUrl)

    /**
     * Excludes the active site from forced dark mode, or brings it back.
     *
     * The page has to be re-injected for the change to show: the filter is applied when a page finishes
     * loading, so flipping the setting without reapplying would look like nothing happened until a reload.
     */
    fun toggleActiveSiteKeptLight() {
        val active = _uiState.value.activeTab
        val host = com.multiai.browser.webview.DarkSiteOverrides.hostOf(active.currentUrl)
        if (host == null) {
            _snackbarEvents.tryEmit("This page has no site to exclude")
            return
        }
        val nowExcluded = !darkSiteOverrides.isExcluded(active.currentUrl)
        _keptLightHosts.value = darkSiteOverrides.setExcluded(active.currentUrl, nowExcluded)
        webViewPool.syncDarkModeSettings()
        _snackbarEvents.tryEmit(
            if (nowExcluded) "$host will stay light in dark mode" else "$host follows dark mode again"
        )
    }

    fun toggleNavigationLayout() {
        _uiState.update { state ->
            val nextMode = if (state.layoutMode == NavigationLayoutMode.BOTTOM_BAR) {
                NavigationLayoutMode.TOP_TABS
            } else {
                NavigationLayoutMode.BOTTOM_BAR
            }
            state.copy(layoutMode = nextMode)
        }
        schedulePersistSession()
    }

    fun openSettings() {
        _uiState.update { it.copy(isSettingsOpen = true) }
    }

    fun closeSettings() {
        _uiState.update { it.copy(isSettingsOpen = false) }
    }
    
    fun startDiagnosticRecording() {
        viewModelScope.launch {
            DiagnosticRecorder.startRecording()
            _snackbarEvents.tryEmit("Diagnostic recording started")
        }
    }
    
    fun stopDiagnosticRecording() {
        viewModelScope.launch {
            val fileName = DiagnosticRecorder.stopRecording()
            if (fileName != null) {
                _snackbarEvents.tryEmit("Recording stopped: $fileName")
            }
        }
    }
    
    fun downloadDiagnosticLog() {
        viewModelScope.launch(Dispatchers.IO) {
            when (val result = DiagnosticRecorder.saveToDownloads(getApplication())) {
                is DiagnosticRecorder.SaveResult.Success -> {
                    _snackbarEvents.tryEmit("Log saved: ${result.fileName}")
                }
                is DiagnosticRecorder.SaveResult.Error -> {
                    if (result.message == "No logs recorded yet") {
                        _snackbarEvents.tryEmit("No logs recorded yet")
                    } else {
                        _snackbarEvents.tryEmit("Failed to save log: ${result.message}")
                    }
                }
            }
        }
    }
    
    fun clearDiagnosticLog() {
        viewModelScope.launch {
            DiagnosticRecorder.clearLog()
            _snackbarEvents.tryEmit("Diagnostic log cleared")
        }
    }

    fun toggleSettings() {
        _uiState.update { it.copy(isSettingsOpen = !it.isSettingsOpen) }
    }

    fun saveCompressionSettings(updated: CompressionSettings) {
        settingsRepository.saveSettings(updated)
        val enabledCount = updated.apiProfiles.count { it.enabled }
        _snackbarEvents.tryEmit("Compression settings saved ($enabledCount enabled API profile${if (enabledCount == 1) "" else "s"})")
    }

    fun resetCompressionSettings() {
        settingsRepository.resetDefaults()
        _snackbarEvents.tryEmit("Compression settings reset to defaults")
    }

    fun dismissSummarizationError() {
        _uiState.update { it.copy(summarizationError = null) }
    }

    fun stopCurrentOperation() {
        val operation = activeOperationJob
        val injection = activeInjectionJob
        if (operation?.isActive != true && injection?.isActive != true) return
        compressionService.cancelActiveRequests()
        operation?.cancel(CancellationException("Stopped by user"))
        injection?.cancel(CancellationException("Stopped by user"))
        webViewPool.setSummarizingTabs(emptySet())
        
        // Unconditionally reset UI state on Main thread - don't wait for finally blocks
        viewModelScope.launch(Dispatchers.Main) {
            _uiState.update {
                it.copy(
                    isExtracting = false,
                    isCompressing = false,
                    isInjectingHandoff = false,
                    compressionStatusMessage = null,
                    injectionStatusMessage = null,
                    extractionTurnCount = 0
                )
            }
            activeOperationJob = null
            activeInjectionJob = null
            
            // Cancel any pending extraction JS and chunked transcript delivery
            val activeTabId = _uiState.value.activeTabId
            webViewPool.evaluateJavascriptAsync(
                activeTabId,
                """
                (function() {
                  if (window.__multiAiHydrationState) {
                    window.__multiAiHydrationState.done = true;
                    if (window.__multiAiHydrationState.timer) clearTimeout(window.__multiAiHydrationState.timer);
                  }
                  if (window.__abortExtraction) window.__abortExtraction = true;
                  return true;
                })();
                """.trimIndent()
            )
        }
        _snackbarEvents.tryEmit("Stopped the active operation")
    }
    
    fun saveNowAndExport() {
        // Save whatever has been harvested so far during extraction
        val operation = activeOperationJob
        if (operation?.isActive != true || !_uiState.value.isExtracting) return
        
        // Cancel the ongoing operation and immediately export what we have
        viewModelScope.launch(Dispatchers.Main) {
            try {
                operation.cancel()
                
                val activeTabId = _uiState.value.activeTabId
                val currentTab = _uiState.value.activeTab
                val timestampMs = System.currentTimeMillis()
                val turnCount = _uiState.value.extractionTurnCount
                
                _snackbarEvents.tryEmit("Saving $turnCount turns...")
                
                // Run extraction script immediately to get whatever is harvested
                val profile = scraperConfigRepository.getProfile(
                    providerId = currentTab.preset.id,
                    currentUrl = currentTab.currentUrl
                )
                
                val extractionScriptResult = withTimeoutOrNull(5_000L) {
                    webViewPool.evaluateJavascriptAsync(
                        activeTabId,
                        TranscriptExtractor.buildExtractionScript(profile)
                    )
                }
                
                if (extractionScriptResult.isNullOrBlank()) {
                    _snackbarEvents.tryEmit("No turns captured yet")
                    return@launch
                }
                
                val transcript = try {
                    TranscriptExtractor.parseEvaluateJavascriptResult(
                        rawEvalResult = extractionScriptResult,
                        providerId = currentTab.preset.id,
                        providerLabel = currentTab.customLabel,
                        fallbackUrl = currentTab.currentUrl,
                        fallbackTitle = currentTab.title,
                        timestampMs = timestampMs
                    )
                } catch (e: Exception) {
                    _snackbarEvents.tryEmit("Parse failed: ${e.message}")
                    return@launch
                }
                
                // Which selector generation produced this capture, in the file a bug report carries. Without
                // it, "the extraction was wrong" cannot be told apart from "the old selectors were still in
                // force", which is the question the versioned table exists to answer.
                DiagnosticRecorder.log(
                    "EXTRACTION_COMPLETE",
                    "Captured ${transcript.messages.size} messages from ${currentTab.preset.id}" +
                        " (selectors: ${transcript.matchedSelectorVersion ?: "profile default"})"
                )

                if (transcript.messages.isEmpty()) {
                    _snackbarEvents.tryEmit("No messages found")
                    return@launch
                }
                
                // Export to markdown file. The user asked for this file, so it also lands in
                // public Downloads.
                val exportResult = withContext(Dispatchers.IO) {
                    transcriptExporter.exportMarkdown(
                        markdownContent = transcript.markdownContent,
                        timestampMs = timestampMs,
                        publishToDownloads = true
                    )
                }
                
                // Save to database
                withContext(Dispatchers.IO) {
                    transcriptDao.insert(
                        ChatTranscriptEntity(
                            providerId = transcript.providerId,
                            providerLabel = transcript.providerLabel,
                            sourceUrl = transcript.sourceUrl,
                            pageTitle = transcript.pageTitle,
                            messageCount = transcript.effectiveMessageCount,
                            codeBlockCount = transcript.codeBlockCount,
                            transcriptFilePath = exportResult.internalFilePath,
                            previewText = transcript.previewText.ifBlank { transcript.markdownContent.take(500) },
                            rawTranscriptPath = exportResult.internalFilePath,
                            handoffBriefPath = null,
                            handoffBriefContent = null,
                            publicDownloadUri = exportResult.publicDownloadUri,
                            publicHandoffUri = null,
                            chainId = currentTab.activeChainId ?: "chain_$timestampMs",
                            hopNumber = currentTab.nextHopNumber,
                            createdAtEpochMs = timestampMs
                        )
                    )
                }
                
                val suggestedName = transcriptExporter.buildChatMarkdownFileName(
                    providerName = currentTab.preset.label,
                    timestampMs = timestampMs
                )
                val launcher = launchCreateMarkdownDocument
                if (launcher != null) {
                    val content = withContext(Dispatchers.IO) {
                        runCatching { File(exportResult.internalFilePath).readText(Charsets.UTF_8) }
                            .getOrElse { transcript.markdownContent }
                    }
                    launcher.invoke(suggestedName, content)
                } else {
                    _snackbarEvents.tryEmit(
                        if (transcript.duplicateMessageCount > 0) {
                            "Saved ${transcript.messages.size} turns to ${exportResult.fileName} " +
                                "(${transcript.duplicateMessageCount} duplicate captures dropped)"
                        } else {
                            "Saved ${transcript.messages.size} turns to ${exportResult.fileName}"
                        }
                    )
                }
            } catch (e: CancellationException) {
                // Expected when cancelling
            } catch (e: Exception) {
                _snackbarEvents.tryEmit("Save failed: ${e.localizedMessage ?: e.message}")
            } finally {
                withContext(NonCancellable) {
                    _uiState.update {
                        it.copy(
                            isExtracting = false,
                            compressionStatusMessage = null,
                            extractionTurnCount = 0
                        )
                    }
                    activeOperationJob = null
                }
            }
        }
    }

    fun testCompressionConnection(
        profile: ApiProfile,
        onResult: (ConnectionTestResult) -> Unit
    ) {
        viewModelScope.launch {
            val result = compressionService.testConnection(profile)
            onResult(result)
        }
    }

    /**
     * There is no model-discovery endpoint here: the app sends whichever model name is configured.
     * This reports exactly that, instead of a service call that only echoed the setting back.
     */
    fun fetchSupportedModels(
        profile: ApiProfile,
        onResult: (com.multiai.browser.scraper.SupportedModelsResult?, String?) -> Unit
    ) {
        val configured = profile.modelName.trim()
        if (configured.isBlank()) {
            onResult(null, "No model name is set for this profile.")
            return
        }
        onResult(com.multiai.browser.scraper.SupportedModelsResult.Success(listOf(configured)), null)
    }

    fun getEditableScraperProfilesJson(): String {
        return scraperConfigRepository.getEditableJsonText()
    }

    fun saveScraperProfilesJson(rawJson: String): String? {
        return try {
            scraperConfigRepository.saveEditableJson(rawJson)
            _snackbarEvents.tryEmit("Saved live scraper_profiles.json selectors")
            null
        } catch (e: Exception) {
            e.localizedMessage ?: "Invalid scraper_profiles.json format"
        }
    }

    fun resetScraperProfilesToDefaults(): String {
        val defaults = scraperConfigRepository.resetToBundledDefaults()
        _snackbarEvents.tryEmit("Reset scraper_profiles.json to bundled defaults")
        return defaults
    }

    fun markActiveTabCooldownFiveHours() {
        val active = _uiState.value.activeTab
        markTabCooldown(active.tabId, COOLDOWN_FIVE_HOURS_MS)
        _snackbarEvents.tryEmit("${active.customLabel} marked on 5h cooldown")
    }

    fun clearTabCooldown(tabId: String) {
        val tab = _uiState.value.tabs[tabId] ?: return
        _uiState.update { state ->
            val current = state.tabs[tabId] ?: return@update state
            state.copy(tabs = state.tabs + (tabId to current.copy(cooldownUntilEpochMs = null)))
        }
        schedulePersistSession()
        _snackbarEvents.tryEmit("Cleared cooldown for ${tab.customLabel}")
    }

    private fun markTabCooldown(tabId: String, durationMs: Long = COOLDOWN_FIVE_HOURS_MS) {
        val until = System.currentTimeMillis() + durationMs
        _uiState.update { state ->
            val current = state.tabs[tabId] ?: return@update state
            state.copy(tabs = state.tabs + (tabId to current.copy(cooldownUntilEpochMs = until)))
        }
        schedulePersistSession()
    }

    fun retryActiveTabConnection() {
        val active = _uiState.value.activeTab
        val error = active.connectionError
        _uiState.update { state ->
            val current = state.tabs[active.tabId] ?: return@update state
            state.copy(tabs = state.tabs + (active.tabId to current.copy(connectionError = null)))
        }
        viewModelScope.launch {
            ensureTabInitializedAsync(active.tabId)
            val failingUrl = error?.failingUrl?.takeIf { it.isNotBlank() }
            if (failingUrl != null && webViewPool.getIfInitialized(active.tabId)?.url.isNullOrBlank()) {
                webViewPool.loadUrl(active.tabId, failingUrl)
            } else {
                webViewPool.reload(active.tabId)
            }
        }
    }

    fun goBackInActiveTab() {
        webViewPool.goBack(_uiState.value.activeTabId)
    }

    fun goForwardInActiveTab() {
        webViewPool.goForward(_uiState.value.activeTabId)
    }

    fun reloadOrStopActiveTab() {
        val active = _uiState.value.activeTab
        if (active.isLoading) {
            webViewPool.stopLoading(active.tabId)
        } else {
            _uiState.update { state ->
                val current = state.tabs[active.tabId] ?: return@update state
                state.copy(tabs = state.tabs + (active.tabId to current.copy(connectionError = null)))
            }
            webViewPool.reload(active.tabId)
        }
    }

    fun resetActiveTabToPresetHome() {
        val currentState = _uiState.value
        if (currentState.isExtracting || currentState.isCompressing || currentState.isInjectingHandoff) {
            _snackbarEvents.tryEmit("Please wait for the active AI operation to finish.")
            return
        }
        val active = currentState.activeTab
        lastThresholdAlertCharCountByTab.remove(active.tabId)
        _uiState.update { state ->
            val current = state.tabs[active.tabId] ?: return@update state
            state.copy(
                tabs = state.tabs + (
                    active.tabId to current.copy(
                        currentUrl = active.preset.homeUrl,
                        activeChainId = null,
                        nextHopNumber = 1,
                        previousHandoffBrief = null,
                        activeChainSourceKey = CompressionService.normalizeConversationChainKey(active.preset.homeUrl),
                        pendingChainContinuation = false,
                        connectionError = null,
                        liveContextCharCount = 0
                    )
                )
            )
        }
        schedulePersistSession()
        viewModelScope.launch {
            webViewPool.loadHome(active.tabId, active.preset)
        }
    }

    fun dismissQuotaAlert() {
        _uiState.update { it.copy(quotaAlert = null) }
    }

    fun extractAndTransferFromQuotaAlert() {
        val alertTabId = _uiState.value.quotaAlert?.tabId
        _uiState.update { it.copy(quotaAlert = null) }
        runExtractAndCompress(targetTabId = alertTabId ?: _uiState.value.activeTabId, openTargetPicker = true)
    }

    fun dismissLongChatAlert() {
        _uiState.update { it.copy(longChatAlert = null) }
    }

    fun summarizeFromLongChatAlert() {
        val alertTabId = _uiState.value.longChatAlert?.tabId
        _uiState.update { it.copy(longChatAlert = null) }
        runExtractAndCompress(targetTabId = alertTabId ?: _uiState.value.activeTabId, openTargetPicker = false)
    }

    fun extractAndTransferFromLongChatAlert() {
        val alertTabId = _uiState.value.longChatAlert?.tabId
        _uiState.update { it.copy(longChatAlert = null) }
        runExtractAndCompress(targetTabId = alertTabId ?: _uiState.value.activeTabId, openTargetPicker = true)
    }

    fun findAvailableSameProviderSlot(
        sourceTabId: String,
        nowMs: Long = System.currentTimeMillis()
    ): TabUiState? {
        val state = _uiState.value
        val sourceTab = state.tabs[sourceTabId] ?: return null
        return state.orderedTabs.firstOrNull { tab ->
            tab.tabId != sourceTabId &&
                tab.preset == sourceTab.preset &&
                (tab.cooldownUntilEpochMs == null || tab.cooldownUntilEpochMs <= nowMs)
        }
    }

    fun continueInNextSameProviderAccountOrPicker(sourceTabId: String = _uiState.value.activeTabId) {
        _uiState.update { it.copy(quotaAlert = null, longChatAlert = null) }
        val autoEnabled = settingsRepository.getCurrent().autoContinueSameProvider
        val nextSlot = if (autoEnabled) findAvailableSameProviderSlot(sourceTabId) else null
        if (nextSlot != null) {
            runExtractAndCompress(
                targetTabId = sourceTabId,
                openTargetPicker = false,
                autoTargetTabId = nextSlot.tabId,
                autoSend = true
            )
        } else {
            runExtractAndCompress(
                targetTabId = sourceTabId,
                openTargetPicker = true
            )
        }
    }

    fun summarizeChatOnlyActiveTab() {
        runExtractAndCompress(targetTabId = _uiState.value.activeTabId, openTargetPicker = false)
    }

    fun extractAndTransferActiveTab() {
        runExtractAndCompress(targetTabId = _uiState.value.activeTabId, openTargetPicker = true)
    }

    fun openSavedBriefsArchive() {
        _uiState.update { it.copy(showSavedBriefsArchive = true) }
    }

    fun dismissSavedBriefsArchive() {
        _uiState.update { it.copy(showSavedBriefsArchive = false) }
    }

    fun reinjectSavedTranscriptIntoActiveTab(transcript: ChatTranscriptEntity) {
        val activeTab = _uiState.value.activeTab
        val transcriptContent = if (transcript.transcriptFilePath.isNotBlank()) {
            runCatching { File(transcript.transcriptFilePath).readText(Charsets.UTF_8) }.getOrElse { "" }
        } else {
            ""
        }
        val brief = transcript.handoffBriefContent?.takeIf { it.isNotBlank() }
            ?: transcriptContent.take(2000).ifBlank { transcript.previewText }
        val rawFileName = File(transcript.rawTranscriptPath).name.ifBlank { "transcript.md" }
        val profile = scraperConfigRepository.getProfile(
            providerId = activeTab.preset.id,
            currentUrl = activeTab.currentUrl
        )
        val promptText = HandoffInjector.buildTransferPrompt(
            handoffBriefContent = brief,
            sourceProviderLabel = transcript.providerLabel,
            rawTranscriptFileName = rawFileName,
            attachRawMd = false
        )
        val injectScript = HandoffInjector.buildInjectPromptScript(profile, promptText)
        _uiState.update { it.copy(showSavedBriefsArchive = false) }
        viewModelScope.launch {
            ensureTabInitializedAsync(activeTab.tabId)
            val rawResult = webViewPool.evaluateJavascriptAsync(activeTab.tabId, injectScript)
            val parsed = HandoffInjector.parseInjectionResult(rawResult)
            _snackbarEvents.tryEmit(
                if (parsed.injected) {
                    "Re-injected Hop #${transcript.hopNumber} brief into ${activeTab.customLabel}"
                } else {
                    "Could not locate prompt box in ${activeTab.customLabel} (${parsed.reason ?: "focus input"})"
                }
            )
        }
    }

    fun copySavedBrief(transcript: ChatTranscriptEntity) {
        val transcriptContent = if (transcript.transcriptFilePath.isNotBlank()) {
            runCatching { File(transcript.transcriptFilePath).readText(Charsets.UTF_8) }.getOrElse { "" }
        } else {
            ""
        }
        val text = transcript.handoffBriefContent?.takeIf { it.isNotBlank() }
            ?: transcriptContent.ifBlank { transcript.previewText }
        val app = getApplication<Application>()
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Saved Brief (${transcript.providerLabel})", text))
        _snackbarEvents.tryEmit("Copied saved brief (${transcript.providerLabel})")
    }

    /**
     * r226: joins two saved captures of the same conversation. The merged file is saved as a new transcript and
     * both sources stay where they are, so a merge that reads badly can be ignored instead of reconstructed.
     */
    fun mergeSavedTranscripts(first: ChatTranscriptEntity, second: ChatTranscriptEntity) {
        viewModelScope.launch {
            val merged = withContext(Dispatchers.IO) {
                runCatching {
                    val a = File(first.transcriptFilePath).readText(Charsets.UTF_8)
                    val b = File(second.transcriptFilePath).readText(Charsets.UTF_8)
                    // r231: both conversations are named in the file. If two different chats ever reach a merge
                    // through the explicit picker, the artifact says so instead of quietly reading as one.
                    val header = "## " + first.providerLabel + " · merged capture\n\n" +
                        "> First capture: " + first.pageTitle.ifBlank { first.sourceUrl } + "\n" +
                        "> Second capture: " + second.pageTitle.ifBlank { second.sourceUrl } + "\n\n" +
                        "> Merged from two captures on " +
                        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
                            .format(java.util.Date()) + ".\n\n"
                    val result = com.multiai.browser.scraper.TranscriptMerger.merge(a, b, header)
                    val dir = File(getApplication<Application>().filesDir, "transcripts").apply { mkdirs() }
                    val target = File(dir, "transcript_merged_" + System.currentTimeMillis() + ".md")
                    target.writeText(result.markdown, Charsets.UTF_8)
                    result to target
                }.getOrNull()
            }
            if (merged == null) {
                _snackbarEvents.tryEmit("Could not merge: one of the files could not be read.")
                return@launch
            }
            val (result, file) = merged
            val now = System.currentTimeMillis()
            val entity = ChatTranscriptEntity(
                providerId = first.providerId,
                providerLabel = first.providerLabel,
                sourceUrl = first.sourceUrl,
                pageTitle = first.pageTitle,
                messageCount = result.turnCount,
                codeBlockCount = 0,
                transcriptFilePath = file.absolutePath,
                previewText = result.markdown.take(500),
                rawTranscriptPath = "",
                handoffBriefPath = null,
                handoffBriefContent = null,
                publicDownloadUri = null,
                publicHandoffUri = null,
                hopNumber = first.hopNumber,
                createdAtEpochMs = now
            )
            withContext(Dispatchers.IO) { transcriptDao.insert(entity) }
            _snackbarEvents.tryEmit(
                "Merged into one transcript: ${result.turnCount} turns, " +
                    "${result.addedFromSecond} added from the second capture."
            )
        }
    }

    fun exportOrShareSavedTranscript(transcript: ChatTranscriptEntity) {
        val suggestedName = transcriptExporter.buildChatMarkdownFileName(
            providerName = transcript.providerLabel,
            timestampMs = transcript.createdAtEpochMs
        )
        val launcher = launchCreateMarkdownDocument
        if (launcher != null) {
            val content = if (transcript.transcriptFilePath.isNotBlank()) {
                runCatching { File(transcript.transcriptFilePath).readText(Charsets.UTF_8) }.getOrElse { transcript.previewText }
            } else {
                transcript.previewText
            }
            launcher.invoke(suggestedName, content)
            return
        }
        val contentUri = getShareableRawMdUri(transcript.rawTranscriptPath)
        if (contentUri != null) {
            val app = getApplication<Application>()
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/markdown"
                putExtra(Intent.EXTRA_STREAM, contentUri)
                putExtra(Intent.EXTRA_SUBJECT, suggestedName)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(shareIntent, "Share $suggestedName").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(chooser)
        } else {
            _snackbarEvents.tryEmit("Raw transcript file not available on disk")
        }
    }

    fun copyActiveChatUrl() {
        val activeUrl = _uiState.value.activeTab.currentUrl
        val app = getApplication<Application>()
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("AI Chat URL", activeUrl))
        _snackbarEvents.tryEmit("Copied chat URL")
    }

    fun openActiveChatInExternalBrowser() {
        val activeUrl = _uiState.value.activeTab.currentUrl
        val app = getApplication<Application>()
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(activeUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(intent)
        } catch (e: Exception) {
            _snackbarEvents.tryEmit("Could not open external browser: ${e.localizedMessage ?: "No browser found"}")
        }
    }

    fun restoreUnsentDraftActiveTab() {
        val activeTab = _uiState.value.activeTab
        val draftText = activeTab.restorableDraftText?.takeIf { it.isNotBlank() } ?: return
        val profile = scraperConfigRepository.getProfile(
            providerId = activeTab.preset.id,
            currentUrl = activeTab.currentUrl
        )
        val injectScript = HandoffInjector.buildInjectPromptScript(profile, draftText)
        _uiState.update { state ->
            val current = state.tabs[activeTab.tabId] ?: return@update state
            state.copy(tabs = state.tabs + (activeTab.tabId to current.copy(restorableDraftText = null)))
        }
        viewModelScope.launch {
            val rawResult = webViewPool.evaluateJavascriptAsync(activeTab.tabId, injectScript)
            val parsed = HandoffInjector.parseInjectionResult(rawResult)
            _snackbarEvents.tryEmit(
                if (parsed.injected) "Restored unsent draft" else "Draft copied back (focus input box)"
            )
        }
    }

    fun dismissUnsentDraftPill() {
        val activeTab = _uiState.value.activeTab
        _uiState.update { state ->
            val current = state.tabs[activeTab.tabId] ?: return@update state
            state.copy(tabs = state.tabs + (activeTab.tabId to current.copy(restorableDraftText = null)))
        }
        viewModelScope.launch {
            webViewPool.evaluateJavascriptAsync(
                activeTab.tabId,
                WebViewPool.buildClearDraftBackupScript(activeTab.tabId)
            )
        }
    }

    fun scrollActiveInputIntoView() {
        webViewPool.scrollActiveElementIntoView(_uiState.value.activeTabId)
    }

    fun downloadActiveTabAsMarkdown() {
        val currentState = _uiState.value
        val targetTab = currentState.activeTab
        if (currentState.isExtracting || currentState.isCompressing || currentState.isInjectingHandoff) return

        val timestampMs = System.currentTimeMillis()
        val chainId = targetTab.activeChainId ?: "chain_$timestampMs"
        val hopNumber = targetTab.nextHopNumber
        val profile = scraperConfigRepository.getProfile(
            providerId = targetTab.preset.id,
            currentUrl = targetTab.currentUrl
        )

        _uiState.update {
            it.copy(
                isExtracting = true,
                longChatAlert = null,
                compressionStatusMessage = "Preparing the transcript..."
            )
        }

        activeOperationJob = viewModelScope.launch {
            try {
                // Hydration itself is allowed 155 s, so the old 20 s ceiling guaranteed a timeout on
                // any conversation long enough to need hydration. This is that budget plus room to
                // parse and write the result.
                val outcome = withTimeoutOrNull(EXTRACTION_TIMEOUT_MS) {
                    obtainTranscript(
                        tabId = targetTab.tabId,
                        providerId = targetTab.preset.id,
                        providerLabel = targetTab.customLabel,
                        fallbackUrl = targetTab.currentUrl,
                        fallbackTitle = targetTab.title,
                        profile = profile,
                        timestampMs = timestampMs,
                        chainId = chainId,
                        hopNumber = hopNumber
                    )
                }
                // Manual capture has only started: the instruction is on screen and the user is
                // scrolling, so there is no transcript to save yet.
                if (outcome is ExtractionOutcome.CaptureStarted) return@launch
                removeExtractionHelpers(targetTab.tabId)
                val transcript = (outcome as? ExtractionOutcome.Ready)?.transcript
                
                if (transcript == null) {
                    _snackbarEvents.tryEmit(EXTRACTION_TIMEOUT_MESSAGE)
                    return@launch
                }

                // A streamed transcript was never held in memory, so the page-versus-capture count
                // cannot be compared here. Its completeness signal is whether the user reached the
                // top, which the capture reported when it was finalised.
                if (transcript.streamedTurnCount == 0 &&
                    !isTranscriptComplete(targetTab.tabId, profile, transcript)
                ) {
                    _snackbarEvents.tryEmit(
                        "Extraction looks incomplete: the page shows more messages than were " +
                            "captured. Nothing was saved. Scroll the conversation to the top and " +
                            "try again."
                    )
                    return@launch
                }

                val rawExport = if (transcript.transcriptFilePath.isNotBlank()) {
                    // Chunked bridge already wrote the file; build a compatible ExportResult.
                    com.multiai.browser.data.export.ExportResult(
                        fileName = java.io.File(transcript.transcriptFilePath).name,
                        internalFilePath = transcript.transcriptFilePath,
                        publicDownloadUri = null
                    )
                } else {
                    withContext(Dispatchers.IO) {
                        transcriptExporter.exportMarkdown(
                            markdownContent = transcript.markdownContent,
                            timestampMs = timestampMs,
                            publishToDownloads = true
                        )
                    }
                }

                withContext(Dispatchers.IO) {
                    transcriptDao.insert(
                        ChatTranscriptEntity(
                            providerId = transcript.providerId,
                            providerLabel = transcript.providerLabel,
                            sourceUrl = transcript.sourceUrl,
                            pageTitle = transcript.pageTitle,
                            messageCount = transcript.effectiveMessageCount,
                            codeBlockCount = transcript.codeBlockCount,
                            transcriptFilePath = rawExport.internalFilePath,
                            previewText = transcript.previewText.ifBlank { transcript.markdownContent.take(500) },
                            rawTranscriptPath = rawExport.internalFilePath,
                            handoffBriefPath = null,
                            handoffBriefContent = null,
                            publicDownloadUri = rawExport.publicDownloadUri,
                            publicHandoffUri = null,
                            chainId = chainId,
                            hopNumber = hopNumber,
                            createdAtEpochMs = timestampMs
                        )
                    )
                }

                val suggestedName = transcriptExporter.buildChatMarkdownFileName(
                    providerName = targetTab.preset.label,
                    timestampMs = timestampMs
                )
                val launcher = launchCreateMarkdownDocument
                if (launcher != null) {
                    // Read from disk — avoids holding the entire markdown in memory twice.
                    val content = withContext(Dispatchers.IO) {
                        runCatching { File(rawExport.internalFilePath).readText(Charsets.UTF_8) }
                            .getOrElse { transcript.markdownContent }
                    }
                    launcher.invoke(suggestedName, content)
                } else {
                    _snackbarEvents.tryEmit("Saved ${rawExport.fileName} to Downloads")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _snackbarEvents.tryEmit(
                    "Markdown export failed: ${e.localizedMessage ?: "Unknown error"}"
                )
            } finally {
                withContext(NonCancellable) {
                    try {
                        webViewPool.evaluateJavascriptAsync(
                            targetTab.tabId,
                            TranscriptExtractor.buildCancelHydrationScript()
                        )
                    } catch (_: Exception) {
                    }
                    _uiState.update {
                        it.copy(
                            isExtracting = false,
                            compressionStatusMessage = null,
                            extractionTurnCount = 0
                        )
                    }
                    activeOperationJob = null
                }
            }
        }
    }

    fun downloadHandoffMarkdown(handoff: HandoffReadyEvent) {
        viewModelScope.launch {
            val content = withContext(Dispatchers.IO) {
                File(handoff.rawTranscriptPath).takeIf { it.exists() }?.readText(Charsets.UTF_8)
            }
            if (content.isNullOrBlank()) {
                downloadActiveTabAsMarkdown()
                return@launch
            }
            val suggestedName = transcriptExporter.buildChatMarkdownFileName(
                providerName = handoff.sourceProviderLabel,
                timestampMs = handoff.timestampMs
            )
            val launcher = launchCreateMarkdownDocument
            if (launcher != null) {
                launcher.invoke(suggestedName, content)
            } else {
                _snackbarEvents.tryEmit("Saved raw transcript at ${handoff.rawTranscriptPath}")
            }
        }
    }

    fun onMarkdownDocumentSaved(
        saved: Boolean,
        cancelled: Boolean,
        suggestedName: String?,
        errorMessage: String? = null
    ) {
        when {
            saved -> _snackbarEvents.tryEmit("Saved ${suggestedName ?: "chat transcript"} (.md)")
            cancelled -> _snackbarEvents.tryEmit("Markdown export cancelled")
            else -> _snackbarEvents.tryEmit(
                "Could not save Markdown file: ${errorMessage ?: "Unknown error"}"
            )
        }
    }

    fun dismissQuickSummaryDialog() {
        _uiState.update { it.copy(quickSummaryDialog = null) }
    }

    fun copyQuickSummaryToClipboard() {
        val summary = _uiState.value.quickSummaryDialog?.summaryText ?: return
        val app = getApplication<Application>()
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Quick Chat Summary", summary))
        _snackbarEvents.tryEmit("Copied 5-section summary to clipboard")
    }

    fun dismissTargetPicker() {
        _uiState.update { it.copy(showTargetPicker = false) }
    }

    fun openTargetPicker() {
        if (_uiState.value.latestHandoffReady != null) {
            _uiState.update { it.copy(showTargetPicker = true) }
        }
    }

    // ── r214: fan-out ────────────────────────────────────────────────────────
    // One question to several tabs at once. Every target is moved to its own fresh-chat URL, its
    // composer is filled with the same text and its own send button is clicked, so each answer is an
    // independent conversation rather than one continued chain. The comparison then reads every
    // target back through the extractor this app already uses for a transfer.
    fun openFanOutDialog() {
        val all = _uiState.value.tabs.keys
        _uiState.update { state ->
            state.copy(
                showFanOutDialog = true,
                fanOutPrompt = "",
                fanOutTargetIds = state.fanOutTargetIds.ifEmpty { all }
            )
        }
    }

    /**
     * r216: text shared into this app from another one. It opens the fan-out box with the text already in
     * it rather than sending anywhere, because which tabs should get it is the user's choice and the app
     * was launched by a share, not by a send.
     */
    fun onSharedTextReceived(text: String) {
        val shared = text.trim()
        if (shared.isEmpty()) return
        _uiState.update { state ->
            state.copy(
                showFanOutDialog = true,
                fanOutPrompt = shared,
                fanOutTargetIds = state.fanOutTargetIds.ifEmpty { state.tabs.keys }
            )
        }
    }

    fun dismissFanOutDialog() {
        _uiState.update { it.copy(showFanOutDialog = false) }
    }

    fun updateFanOutPrompt(text: String) {
        _uiState.update { it.copy(fanOutPrompt = text) }
    }

    fun toggleFanOutTarget(tabId: String) {
        _uiState.update { state ->
            val next = if (tabId in state.fanOutTargetIds) {
                state.fanOutTargetIds - tabId
            } else {
                state.fanOutTargetIds + tabId
            }
            state.copy(fanOutTargetIds = next)
        }
    }

    fun selectAllFanOutTargets() {
        _uiState.update { it.copy(fanOutTargetIds = it.tabs.keys) }
    }

    fun submitFanOut() {
        val state = _uiState.value
        val prompt = state.fanOutPrompt.trim()
        if (prompt.isEmpty() || state.isFanOutSending) return
        val targets = state.fanOutTargetIds
            .mapNotNull { state.tabs[it] }
            .sortedBy { it.customLabel }
        if (targets.isEmpty()) {
            _snackbarEvents.tryEmit("اختار تبويب واحد على الأقل الأول.")
            return
        }
        _uiState.update {
            it.copy(
                showFanOutDialog = false,
                isFanOutSending = true,
                fanOutSentTabIds = emptySet(),
                fanOutResults = emptyList()
            )
        }
        activeOperationJob = viewModelScope.launch {
            val missed = mutableListOf<String>()
            for (tab in targets) {
                val ok = sendPromptToTab(tab.tabId, prompt)
                if (ok) {
                    _uiState.update { it.copy(fanOutSentTabIds = it.fanOutSentTabIds + tab.tabId) }
                } else {
                    missed += tab.customLabel
                }
            }
            val sent = _uiState.value.fanOutSentTabIds.size
            _uiState.update { it.copy(isFanOutSending = false) }
            _snackbarEvents.tryEmit(
                buildString {
                    append("اتبعت لـ ").append(sent).append(" من ").append(targets.size).append(" تبويب.")
                    if (missed.isNotEmpty()) {
                        append(" مقدرتش أوصل لـ ").append(missed.joinToString("، ")).append(".")
                    }
                    if (sent > 0) append(" افتح «قارن ردود التبويبات» لما الردود تخلص.")
                }
            )
        }
    }

    /**
     * r214: fills one tab's composer with [prompt] and clicks that tab's own send button.
     *
     * Returns false only when the composer never became usable or the text did not survive injection,
     * so the caller can name the tab that missed rather than reporting a silent partial send. It never
     * throws: one uncooperative site must not abort the rest of the fan-out.
     */
    private suspend fun sendPromptToTab(tabId: String, prompt: String): Boolean {
        val tab = _uiState.value.tabs[tabId] ?: return false
        return try {
            ensureTabInitializedAsync(tabId)
            webViewPool.loadUrl(tabId, tab.preset.freshChatUrl)
            val profile = scraperConfigRepository.getProfile(
                providerId = tab.preset.id,
                currentUrl = tab.preset.freshChatUrl
            )
            val readyScript = HandoffInjector.buildReadyCheckScript(profile)
            val ready = withTimeoutOrNull(FAN_OUT_READY_TIMEOUT_MS) {
                while (true) {
                    if (_uiState.value.tabs[tabId]?.isLoading != true) {
                        val eval = webViewPool.evaluateJavascriptAsync(tabId, readyScript)
                        if (HandoffInjector.parseReadyCheckResult(eval)) return@withTimeoutOrNull true
                    }
                    delay(300L)
                }
                @Suppress("UNREACHABLE_CODE")
                false
            } ?: false
            if (!ready) {
                false
            } else {
                // The same inject-then-read-back loop the transfer path uses. The injector's own answer is
                // taken a tick before a rich editor applies the value, so believing it alone would report a
                // send that never happened; the read-back is what makes "sent" mean the text is in the box.
                val injectScript = HandoffInjector.buildInjectPromptScript(profile, prompt)
                val verifyScript = HandoffInjector.buildVerifyPromptScript(profile, prompt)
                var injected = false
                var attempts = 0
                while (true) {
                    attempts++
                    webViewPool.evaluateJavascriptAsync(tabId, injectScript)
                    delay(if (attempts == 1) 450L else 650L)
                    val verify = HandoffInjector.parseVerifyPromptResult(
                        webViewPool.evaluateJavascriptAsync(tabId, verifyScript)
                    )
                    injected = verify?.present ?: false
                    if (injected) break
                    if (!HandoffInjector.shouldRetryInjection(attempts, false)) break
                }
                if (!injected) {
                    false
                } else {
                    val submitScript = CompressionService.buildClickSubmitScript(profile)
                    var submitted = false
                    for (attempt in 1..4) {
                        delay(if (attempt == 1) 180L else 250L)
                        val submitEval = webViewPool.evaluateJavascriptAsync(tabId, submitScript)
                        val parsed = submitEval?.let { parseEvalJsonObject(it) }
                        submitted = (parsed?.optBoolean("submitted") ?: false) == true ||
                            (parsed?.optBoolean("clicked") ?: false) == true
                        if (submitted) break
                    }
                    submitted
                }
            }
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * r214: reads every tab a fan-out reached and shows the answers side by side.
     *
     * Two tiers, the same two the app already uses elsewhere: the provider's own session API first,
     * then the page's own DOM through the generic extractor. A tab that produces neither is reported
     * by name instead of being shown empty, because an empty column reads as "the model said nothing".
     */
    fun compareFanOutAnswers() {
        val state = _uiState.value
        if (state.isFanOutComparing) return
        val ids = state.fanOutSentTabIds.ifEmpty { state.fanOutTargetIds }
        if (ids.isEmpty()) {
            _snackbarEvents.tryEmit("مفيش تبويبات في آخر fan-out. ابعت سؤال الأول.")
            return
        }
        _uiState.update {
            it.copy(showFanOutCompare = true, isFanOutComparing = true, fanOutResults = emptyList())
        }
        activeOperationJob = viewModelScope.launch {
            val collected = mutableListOf<FanOutAnswer>()
            for (tabId in ids) {
                val tab = _uiState.value.tabs[tabId] ?: continue
                val profile = scraperConfigRepository.getProfile(
                    providerId = tab.preset.id,
                    currentUrl = tab.currentUrl
                )
                val now = System.currentTimeMillis()
                val transcript = readTranscriptForCompare(
                    tabId = tabId,
                    providerId = tab.preset.id,
                    providerLabel = tab.customLabel,
                    fallbackUrl = tab.currentUrl,
                    fallbackTitle = tab.preset.label,
                    profile = profile,
                    timestampMs = now
                )
                val text = transcript?.markdownContent?.trim().orEmpty()
                collected += FanOutAnswer(
                    tabId = tabId,
                    label = tab.customLabel,
                    presetId = tab.preset.id,
                    text = text,
                    error = if (text.isEmpty()) "مفيش رد اتقرأ من التبويب ده" else null
                )
                _uiState.update { it.copy(fanOutResults = collected.toList()) }
            }
            _uiState.update { it.copy(isFanOutComparing = false) }
        }
    }

    /** r214: one tab's answer, session API first and the page's DOM second; null when neither answered. */
    private suspend fun readTranscriptForCompare(
        tabId: String,
        providerId: String,
        providerLabel: String,
        fallbackUrl: String,
        fallbackTitle: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        timestampMs: Long
    ): com.multiai.browser.scraper.ExtractedTranscript? {
        return withTimeoutOrNull(FAN_OUT_COMPARE_TIMEOUT_MS) {
            val viaEndpoint = try {
                extractTranscriptWithHydration(
                    tabId = tabId,
                    providerId = providerId,
                    providerLabel = providerLabel,
                    fallbackUrl = fallbackUrl,
                    fallbackTitle = fallbackTitle,
                    profile = profile,
                    timestampMs = timestampMs
                )
            } catch (t: Throwable) {
                null
            }
            if (viaEndpoint != null && viaEndpoint.messages.isNotEmpty()) {
                return@withTimeoutOrNull viaEndpoint
            }
            val domRaw = try {
                webViewPool.evaluateJavascriptAsync(
                    tabId,
                    TranscriptExtractor.buildExtractionScript(profile),
                    timeoutMs = 45_000L
                )
            } catch (t: Throwable) {
                null
            }
            if (domRaw.isNullOrBlank()) {
                null
            } else {
                val parsed = withContext(Dispatchers.Default) {
                    TranscriptExtractor.parseEvaluateJavascriptResult(
                        rawEvalResult = domRaw,
                        providerId = providerId,
                        providerLabel = providerLabel,
                        fallbackUrl = fallbackUrl,
                        fallbackTitle = fallbackTitle,
                        timestampMs = timestampMs
                    )
                }
                if (parsed.messages.isEmpty()) null else parsed
            }
        }
    }

    // ── r217: second opinion ────────────────────────────────────────────────
    // This tab's own answer, sent to a different tab with a review instruction. The source answer is
    // read with the same two tiers the comparison uses, so a provider whose chat cannot be read at all
    // says so instead of sending an empty review request.
    fun openSecondOpinionDialog() {
        val state = _uiState.value
        val source = state.activeTabId
        val firstOther = state.tabs.keys.firstOrNull { it != source }
        _uiState.update {
            it.copy(
                showSecondOpinionDialog = true,
                secondOpinionSourceTabId = source,
                secondOpinionTargetTabId = it.secondOpinionTargetTabId?.takeIf { id -> id != source }
                    ?: firstOther
            )
        }
    }

    fun dismissSecondOpinionDialog() {
        _uiState.update { it.copy(showSecondOpinionDialog = false) }
    }

    fun selectSecondOpinionTarget(tabId: String) {
        _uiState.update { state ->
            if (tabId == state.secondOpinionSourceTabId) state
            else state.copy(secondOpinionTargetTabId = tabId)
        }
    }

    fun submitSecondOpinion() {
        val state = _uiState.value
        if (state.isSecondOpinionSending) return
        val sourceId = state.secondOpinionSourceTabId ?: return
        val targetId = state.secondOpinionTargetTabId ?: return
        val source = state.tabs[sourceId] ?: return
        val target = state.tabs[targetId] ?: return
        if (sourceId == targetId) return
        _uiState.update { it.copy(showSecondOpinionDialog = false, isSecondOpinionSending = true) }
        _snackbarEvents.tryEmit("بقرأ رد ${source.customLabel}…")
        activeOperationJob = viewModelScope.launch {
            val profile = scraperConfigRepository.getProfile(
                providerId = source.preset.id,
                currentUrl = source.currentUrl
            )
            val transcript = readTranscriptForCompare(
                tabId = sourceId,
                providerId = source.preset.id,
                providerLabel = source.customLabel,
                fallbackUrl = source.currentUrl,
                fallbackTitle = source.preset.label,
                profile = profile,
                timestampMs = System.currentTimeMillis()
            )
            val answer = transcript?.markdownContent?.trim().orEmpty()
            if (answer.isEmpty()) {
                _uiState.update { it.copy(isSecondOpinionSending = false) }
                _snackbarEvents.tryEmit(
                    "مقدرتش أقرأ رد ${source.customLabel}. المحادثة دي غالباً محتاجة سكرول، فمفيش حاجة تتبعت."
                )
                return@launch
            }
            val sent = sendPromptToTab(targetId, buildCritiquePrompt(source.customLabel, answer))
            _uiState.update { it.copy(isSecondOpinionSending = false) }
            _snackbarEvents.tryEmit(
                if (sent) "اتبعت لـ ${target.customLabel} ينتقده."
                else "مقدرتش أوصل لـ ${target.customLabel}."
            )
        }
    }

    /** r217: the review instruction. The answer goes in whole up to the cap, because a truncated answer draws false criticism. */
    private fun buildCritiquePrompt(sourceLabel: String, answer: String): String {
        val body = if (answer.length > SECOND_OPINION_MAX_ANSWER_CHARS) {
            answer.take(SECOND_OPINION_MAX_ANSWER_CHARS)
        } else {
            answer
        }
        return "Below is an answer written by another AI assistant ($sourceLabel). " +
            "Review it critically: name what is wrong, what is unsupported or invented, what is missing, " +
            "and what you would answer differently. Be specific and blunt. Do not rewrite it unless you " +
            "are pointing at a concrete error. Reply in the same language as the answer.\n\n---\n\n" + body
    }

    // ── r218: auto-scroll capture ───────────────────────────────────────────
    // The manual-scroll path already captures one turn at a time as the page moves; what it needed was a
    // hand. This walks the conversation to the top on a timer and then finishes through the ordinary
    // extraction path, so the file, the compression and the handoff are the same ones the second press of
    // a manual capture produces.
    fun startAutoScrollCapture() {
        val state = _uiState.value
        if (!state.autoScrollCaptureEnabled) {
            _snackbarEvents.tryEmit("السكرول التلقائي مقفول من الإعدادات.")
            return
        }
        if (state.isAutoScrolling || state.isExtracting || state.isCompressing) return
        val tab = state.activeTab
        val profile = scraperConfigRepository.getProfile(tab.preset.id, tab.currentUrl)
        val timestampMs = System.currentTimeMillis()
        val chainId = tab.activeChainId ?: "chain_$timestampMs"
        activeOperationJob = viewModelScope.launch {
            if (manualCaptureSession?.tabId != tab.tabId) {
                startManualCapture(
                    tabId = tab.tabId,
                    providerId = tab.preset.id,
                    providerLabel = tab.customLabel,
                    fallbackUrl = tab.currentUrl,
                    fallbackTitle = tab.preset.label,
                    profile = profile,
                    timestampMs = timestampMs,
                    chainId = chainId,
                    hopNumber = tab.nextHopNumber
                )
            }
            if (manualCaptureSession?.tabId != tab.tabId) return@launch
            _uiState.update { it.copy(isAutoScrolling = true) }
            _snackbarEvents.tryEmit("بمشي المحادثة لوحده لحد الأول…")
            driveAutoScroll(tab.tabId)
            _uiState.update { it.copy(isAutoScrolling = false) }
            // Finishing goes through the same call the Save press uses, so everything downstream is shared.
            runExtractAndCompress(targetTabId = tab.tabId, openTargetPicker = false)
        }
    }

    /**
     * r218: one step per call, using the scroller the capture script already resolved.
     *
     * Returns when the page reports the top, when the step ceiling is reached, or when the page stops
     * answering — never throws, because a capture that has already collected turns must still be saveable.
     */
    private suspend fun driveAutoScroll(tabId: String) {
        var atTopStreak = 0
        for (step in 0 until AUTO_SCROLL_MAX_STEPS) {
            val raw = try {
                webViewPool.evaluateJavascriptAsync(tabId, AUTO_SCROLL_STEP_SCRIPT)
            } catch (t: Throwable) {
                null
            }
            val obj = raw?.let { parseEvalJsonObject(it) }
            if (obj == null) return
            val atTop = obj.optBoolean("atTop", false)
            if (atTop) {
                atTopStreak += 1
                // Two consecutive reports, because one can be read mid-layout.
                if (atTopStreak >= 2) return
            } else {
                atTopStreak = 0
            }
            delay(AUTO_SCROLL_STEP_DELAY_MS)
        }
    }

    /** r218: the settings switch. Persisted, and mirrored into the UI state so the menu can follow it. */
    fun setAutoScrollCaptureEnabled(enabled: Boolean) {
        capturePreferences.setAutoScrollEnabled(enabled)
        _uiState.update { it.copy(autoScrollCaptureEnabled = enabled) }
    }

    // ── r219: ask about the selected text ───────────────────────────────────
    // The page's own selection, read from the active tab. It opens the fan-out box rather than sending,
    // for the same reason a share does: which model should answer is the user's choice.
    fun askAboutSelection() {
        val tab = _uiState.value.activeTab
        activeOperationJob = viewModelScope.launch {
            val raw = try {
                webViewPool.evaluateJavascriptAsync(tab.tabId, SELECTED_TEXT_SCRIPT)
            } catch (t: Throwable) {
                null
            }
            val selected = decodeSelectedText(raw)
            if (selected.isBlank()) {
                _snackbarEvents.tryEmit("مفيش نص محدد في الصفحة. علّم على نص الأول.")
                return@launch
            }
            _uiState.update { state ->
                state.copy(
                    showFanOutDialog = true,
                    fanOutPrompt = "علّق على النص ده واشرحه لي، واذكر أي حاجة فيه مش دقيقة:\n\n" + selected,
                    fanOutTargetIds = state.fanOutTargetIds.ifEmpty { state.tabs.keys }
                )
            }
        }
    }

    /** r219: `evaluateJavascript` hands back a JSON string literal, so the quotes are undone here, once. */
    private fun decodeSelectedText(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == "null") return ""
        return try {
            org.json.JSONTokener(trimmed).nextValue() as? String ?: ""
        } catch (t: Throwable) {
            ""
        }
    }

    fun dismissFanOutCompare() {
        _uiState.update { it.copy(showFanOutCompare = false) }
    }

    fun dismissHandoffBanner() {
        _uiState.update { it.copy(activeHandoffBanner = null) }
    }

    fun setAutoAttachRawMd(enabled: Boolean) {
        _uiState.update { it.copy(autoAttachRawMdOnFileChooser = enabled) }
    }

    fun transferHandoffToTarget(
        targetTabId: String,
        startFreshChat: Boolean,
        attachRawMd: Boolean = false,
        autoSend: Boolean = false
    ) {
        val handoff = _uiState.value.latestHandoffReady ?: return
        val targetTab = _uiState.value.tabs[targetTabId] ?: return
        val targetPreset = targetTab.preset

        val targetUrl = if (startFreshChat) targetPreset.freshChatUrl else targetTab.currentUrl
        val now = System.currentTimeMillis()
        val normalizedTargetKey = CompressionService.normalizeConversationChainKey(targetUrl)

        _uiState.update { state ->
            val updatedTarget = targetTab.copy(
                currentUrl = targetUrl,
                activeChainId = handoff.chainId,
                nextHopNumber = handoff.hopNumber + 1,
                previousHandoffBrief = handoff.handoffBriefContent,
                activeChainSourceKey = normalizedTargetKey,
                pendingChainContinuation = startFreshChat,
                liveContextCharCount = if (startFreshChat) 0 else targetTab.liveContextCharCount,
                restorableDraftText = if (startFreshChat) null else targetTab.restorableDraftText
            )
            val updatedTopics = state.topics.map { topic ->
                if (topic.topicId == state.activeTopicId) {
                    topic.copy(
                        activeAccountSlotId = targetTabId,
                        lastChatUrl = targetUrl,
                        hopCount = handoff.hopNumber + 1,
                        activeChainId = handoff.chainId,
                        latestHandoffBrief = handoff.handoffBriefContent,
                        rawTranscriptPath = handoff.rawTranscriptPath,
                        updatedAtEpochMs = now
                    )
                } else {
                    topic
                }
            }
            state.copy(
                showTargetPicker = false,
                activeTabId = targetTabId,
                autoAttachRawMdOnFileChooser = attachRawMd,
                isInjectingHandoff = true,
                injectionStatusMessage = "Waiting for ${targetTab.customLabel} input box...",
                tabs = state.tabs + (targetTabId to updatedTarget),
                topics = updatedTopics
            )
        }
        val activeTopicNow = _uiState.value.activeTopic
        viewModelScope.launch(Dispatchers.IO) {
            topicDao.upsert(
                TopicEntity(
                    topicId = activeTopicNow.topicId,
                    title = activeTopicNow.title,
                    activeAccountSlotId = targetTabId,
                    lastChatUrl = targetUrl,
                    hopCount = handoff.hopNumber + 1,
                    activeChainId = handoff.chainId,
                    latestHandoffBrief = handoff.handoffBriefContent,
                    rawTranscriptPath = handoff.rawTranscriptPath,
                    updatedAtEpochMs = now
                )
            )
        }

        schedulePersistSession()

        activeInjectionJob?.cancel()
        val thisInjectionGeneration = ++injectionGeneration
        activeInjectionJob = viewModelScope.launch {
            try {
                ensureTabInitializedAsync(targetTabId)
                if (startFreshChat) {
                    webViewPool.loadUrl(targetTabId, targetPreset.freshChatUrl)
                    delay(350L)
                }

                val profile = scraperConfigRepository.getProfile(
                    providerId = targetPreset.id,
                    currentUrl = _uiState.value.tabs[targetTabId]?.currentUrl ?: targetPreset.homeUrl
                )
                val readyScript = HandoffInjector.buildReadyCheckScript(profile)

                val isReady = withTimeoutOrNull(15_000L) {
                    while (true) {
                        val tabLoading = _uiState.value.tabs[targetTabId]?.isLoading == true
                        if (!tabLoading) {
                            val eval = webViewPool.evaluateJavascriptAsync(targetTabId, readyScript)
                            if (HandoffInjector.parseReadyCheckResult(eval)) {
                                return@withTimeoutOrNull true
                            }
                        }
                        delay(250L)
                    }
                    @Suppress("UNREACHABLE_CODE")
                    false
                } ?: false

                val rawFileName = File(handoff.rawTranscriptPath).name
                val promptText = HandoffInjector.buildTransferPrompt(
                    handoffBriefContent = handoff.handoffBriefContent,
                    sourceProviderLabel = handoff.sourceProviderLabel,
                    rawTranscriptFileName = rawFileName,
                    attachRawMd = attachRawMd
                )
                val targetLabel = targetTab.customLabel
                val hopNumber = handoff.hopNumber
                var fileAttached = false
                if (attachRawMd) {
                    fileAttached = attachMarkdownThroughNativeChooser(
                        tabId = targetTabId,
                        profile = profile,
                        filePath = handoff.rawTranscriptPath
                    )
                    if (fileAttached) {
                        _uiState.update { it.copy(autoAttachRawMdOnFileChooser = false) }
                    }
                    if (!fileAttached) {
                        throw IllegalStateException("Could not attach $rawFileName to $targetLabel; the provider did not take the file or did not open a compatible file chooser.")
                    }
                }

                _uiState.update {
                    it.copy(injectionStatusMessage = "Injecting Hop #$hopNumber brief into $targetLabel...")
                }

                val injectScript = HandoffInjector.buildInjectPromptScript(profile, promptText)
                val verifyScript = HandoffInjector.buildVerifyPromptScript(profile, promptText)
                var injectResult = HandoffInjector.parseInjectionResult(null)
                var attempts = 0
                var measured = 0
                var expected = promptText.length

                // Inject, then read the box back, and retry once if the editor dropped the text.
                //
                // Rich editors apply the value a tick after the event, so the injector's own read can
                // be too early; that is what the read-back is for. But a read-back that only reports
                // the failure leaves the user with a broken chain and nothing to do about it, while a
                // second injection usually lands. Bounded to one retry: a page that refuses twice will
                // refuse a third time, and the user is waiting.
                while (true) {
                    attempts++
                    val rawInjectResult = webViewPool.evaluateJavascriptAsync(targetTabId, injectScript)
                    var attemptResult = HandoffInjector.parseInjectionResult(rawInjectResult)

                    delay(if (attempts == 1) 450L else 650L)
                    val verify = HandoffInjector.parseVerifyPromptResult(
                        webViewPool.evaluateJavascriptAsync(targetTabId, verifyScript)
                    )
                    if (verify != null) {
                        measured = verify.measuredLength
                        expected = verify.expectedLength
                        attemptResult = attemptResult.copy(
                            injected = verify.present,
                            reason = if (verify.present) null else attemptResult.reason
                        )
                    }

                    injectResult = attemptResult.copy(attempts = attempts)
                    if (attemptResult.injected) break
                    if (!HandoffInjector.shouldRetryInjection(attempts, attemptResult.injected)) break
                }
                if (!injectResult.injected) {
                    injectResult = injectResult.copy(
                        reason = HandoffInjector.injectionFailureReason(measured, expected, injectResult.attempts)
                    )
                }

                var autoSendClicked = false
                if (injectResult.injected && autoSend) {
                    val submitScript = CompressionService.buildClickSubmitScript(profile)
                    for (attempt in 1..4) {
                        delay(if (attempt == 1) 180L else 250L)
                        val submitEval = webViewPool.evaluateJavascriptAsync(targetTabId, submitScript)
                        val parsed = submitEval?.let { parseEvalJsonObject(it) }
                        autoSendClicked = (parsed?.optBoolean("submitted") ?: false) == true ||
                            (parsed?.optBoolean("clicked") ?: false) == true
                        if (autoSendClicked) break
                    }
                }

                _uiState.update {
                    it.copy(
                        activeHandoffBanner = ActiveHandoffBannerState(
                            event = handoff,
                            targetTabId = targetTabId,
                            targetProviderId = targetPreset.id,
                            targetProviderLabel = targetTab.customLabel,
                            rawFileName = rawFileName,
                            injectionSucceeded = injectResult.injected,
                            attachRawMdMode = attachRawMd
                        )
                    )
                }

                if (injectResult.injected) {
                    _snackbarEvents.tryEmit(
                        (when {
                            autoSend && autoSendClicked ->
                                "Auto-continued Hop #${handoff.hopNumber + 1} on ${targetTab.customLabel} and clicked Send."
                            autoSend ->
                                "Injected Hop #${handoff.hopNumber + 1} into ${targetTab.customLabel}. Tap Send."
                            attachRawMd && fileAttached ->
                                "Brief + $rawFileName injected into ${targetTab.customLabel} (Hop #${handoff.hopNumber + 1}). Tap Send."
                            attachRawMd ->
                                "Brief injected into ${targetTab.customLabel}. FileChooser armed for $rawFileName."
                            else ->
                                "High-Density Brief injected into ${targetTab.customLabel} (Brief-Only Mode · Raw .md kept in Room DB)."
                        }) + CompressionService.measurementSuffix(handoff.briefMeasurement)
                    )
                } else {
                    val hint = if (!isReady) {
                        "page timed out waiting for the input box"
                    } else {
                        injectResult.reason ?: "selector mismatch"
                    }
                    _snackbarEvents.tryEmit(
                        "Could not confirm the brief in ${targetTab.customLabel} ($hint). Use Re-inject Brief, or paste it manually."
                    )
                }
            } finally {
                if (thisInjectionGeneration == injectionGeneration) {
                    _uiState.update {
                        it.copy(
                            isInjectingHandoff = false,
                            injectionStatusMessage = null,
                            autoAttachRawMdOnFileChooser = false
                        )
                    }
                    activeInjectionJob = null
                }
            }
        }
    }

    fun attachRawMdBackupFromBanner() {
        val banner = _uiState.value.activeHandoffBanner ?: return
        val activeTab = _uiState.value.tabs[banner.targetTabId] ?: _uiState.value.activeTab
        val profile = scraperConfigRepository.getProfile(
            providerId = activeTab.preset.id,
            currentUrl = activeTab.currentUrl
        )
        _uiState.update {
            it.copy(
                autoAttachRawMdOnFileChooser = true,
                activeHandoffBanner = it.activeHandoffBanner?.copy(attachRawMdMode = true)
            )
        }
        viewModelScope.launch {
            val rawMdName = banner.rawFileName
            val attached = attachMarkdownThroughNativeChooser(
                tabId = activeTab.tabId,
                profile = profile,
                filePath = banner.event.rawTranscriptPath
            )
            if (attached) {
                _uiState.update { it.copy(autoAttachRawMdOnFileChooser = false) }
            }
            _snackbarEvents.tryEmit(
                if (attached) "Attached $rawMdName through the provider's native file chooser."
                else "Could not attach $rawMdName; the provider did not accept a Markdown file."
            )
        }
    }

    fun reinjectActiveHandoffBrief() {
        val banner = _uiState.value.activeHandoffBanner ?: return
        val activeTab = _uiState.value.tabs[banner.targetTabId] ?: _uiState.value.activeTab
        val profile = scraperConfigRepository.getProfile(
            providerId = activeTab.preset.id,
            currentUrl = activeTab.currentUrl
        )
        val promptText = HandoffInjector.buildTransferPrompt(
            handoffBriefContent = banner.event.handoffBriefContent,
            sourceProviderLabel = banner.event.sourceProviderLabel,
            rawTranscriptFileName = banner.rawFileName,
            attachRawMd = banner.attachRawMdMode
        )
        val injectScript = HandoffInjector.buildInjectPromptScript(profile, promptText)

        viewModelScope.launch {
            val rawResult = webViewPool.evaluateJavascriptAsync(activeTab.tabId, injectScript)
            val parsed = HandoffInjector.parseInjectionResult(rawResult)
            _uiState.update {
                it.copy(
                    activeHandoffBanner = it.activeHandoffBanner?.copy(injectionSucceeded = parsed.injected)
                )
            }
            _snackbarEvents.tryEmit(
                if (parsed.injected) {
                    "Re-injected compressed brief into ${activeTab.customLabel}"
                } else {
                    "Could not locate input box (${parsed.reason ?: "try focusing prompt box"})"
                }
            )
        }
    }

    fun copyRawTranscriptPath() {
        val path = _uiState.value.activeHandoffBanner?.event?.rawTranscriptPath
            ?: _uiState.value.latestHandoffReady?.rawTranscriptPath
            ?: return
        val app = getApplication<Application>()
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Raw Markdown Transcript Path", path))
        _snackbarEvents.tryEmit("Copied path: $path")
    }

    fun shareRawTranscriptFile() {
        val banner = _uiState.value.activeHandoffBanner ?: return
        val contentUri = getShareableRawMdUri(banner.event.rawTranscriptPath)
        if (contentUri == null) {
            _snackbarEvents.tryEmit("Raw file not found at ${banner.event.rawTranscriptPath}")
            return
        }
        val app = getApplication<Application>()
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/markdown"
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_SUBJECT, banner.rawFileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(shareIntent, "Share ${banner.rawFileName}").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        app.startActivity(chooser)
    }

    fun resolvePendingFileChooser(action: PendingFileChooserAction) {
        val callback = heldFilePathCallback
        val params = heldFileChooserParams
        heldFilePathCallback = null
        heldFileChooserParams = null
        _uiState.update { it.copy(hasPendingFileChooserPrompt = false) }

        when (action) {
            PendingFileChooserAction.ATTACH_RAW_MD -> {
                val banner = _uiState.value.activeHandoffBanner
                val rawUri = banner?.let { getShareableRawMdUri(it.event.rawTranscriptPath) }
                if (rawUri != null) {
                    callback?.onReceiveValue(arrayOf(rawUri))
                    _snackbarEvents.tryEmit("Attached ${banner.rawFileName} via FileProvider")
                } else {
                    callback?.onReceiveValue(null)
                    _snackbarEvents.tryEmit("Could not resolve pending .md FileProvider URI")
                }
            }
            PendingFileChooserAction.CHOOSE_OTHER_FILE -> {
                val launched = launchSystemFileChooser?.invoke(callback, params) ?: false
                if (!launched) {
                    callback?.onReceiveValue(null)
                }
            }
            PendingFileChooserAction.CANCEL -> {
                callback?.onReceiveValue(null)
            }
        }
    }

    fun onAudioRuntimePermissionResult(granted: Boolean) {
        val request = pendingAudioPermissionRequest ?: return
        pendingAudioPermissionRequest = null
        if (granted && request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) {
            request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
            _snackbarEvents.tryEmit("Microphone access granted for AI voice mode")
        } else {
            request.deny()
            _snackbarEvents.tryEmit("Microphone permission denied")
        }
    }

    private fun getShareableRawMdUri(rawTranscriptPath: String): Uri? {
        val file = File(rawTranscriptPath)
        if (!file.exists()) return null
        val app = getApplication<Application>()
        return try {
            FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun attachMarkdownThroughNativeChooser(
        tabId: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        filePath: String
    ): Boolean {
        val file = File(filePath).takeIf { it.exists() } ?: return false
        return markdownFileChooserMutex.withLock {
            val expectedPath = file.absolutePath
            pendingMarkdownFileTabId = tabId
            pendingMarkdownFilePath = expectedPath
            try {
                withTimeoutOrNull(10_000L) {
                    while (pendingMarkdownFilePath == expectedPath) {
                        val clickScript = HandoffInjector.buildClickFileInputScript(profile)
                        val clickResult = webViewPool.evaluateJavascriptAsync(tabId, clickScript)
                        val clicked = clickResult
                            ?.let { parseEvalJsonObject(it)?.optBoolean("clicked") ?: false } == true
                        if (!clicked) return@withTimeoutOrNull false
                        val callbackDeadline = System.currentTimeMillis() + 1_200L
                        while (pendingMarkdownFilePath == expectedPath &&
                            System.currentTimeMillis() < callbackDeadline
                        ) {
                            delay(50L)
                        }
                        if (pendingMarkdownFilePath != expectedPath) {
                            return@withTimeoutOrNull verifyAttachmentLanded(tabId, file.name)
                        }
                        delay(200L)
                    }
                    true
                } == true
            } finally {
                if (pendingMarkdownFilePath == expectedPath) {
                    pendingMarkdownFilePath = null
                    pendingMarkdownFileTabId = null
                }
            }
        }
    }

    /**
     * After the native chooser hands our file to the page, look for evidence the page kept it.
     * True when the page shows the file, or when there was nothing to inspect: an inconclusive
     * check must never turn a working attach into a reported failure.
     */
    private suspend fun verifyAttachmentLanded(tabId: String, fileName: String): Boolean {
        delay(700L)
        val raw = webViewPool.evaluateJavascriptAsync(
            tabId,
            HandoffInjector.buildVerifyAttachmentScript(fileName)
        ) ?: return true
        val obj = parseEvalJsonObject(raw) ?: return true
        if (obj.optBoolean("evidence", false)) return true
        return !obj.optBoolean("checked", false)
    }

    /**
     * Puts the page's own IntersectionObserver back once extraction is done. The hook is installed
     * by the hydration script; leaving it on a provider page afterwards is exactly the page mutation
     * this app should not keep around.
     */
    private suspend fun removeExtractionHelpers(tabId: String) {
        runCatching {
            webViewPool.evaluateJavascriptAsync(
                tabId,
                TranscriptExtractor.REMOVE_INTERSECTION_HOOK_SCRIPT
            )
        }
    }

    /**
     * A half-captured conversation is worse than a failed extraction, because it looks complete, and
     * a duplicated one is worse still because it inflates every count downstream. Both sides of the
     * comparison count *distinct* texts, so a page that shows the same turn five times does not
     * demand five turns, and five copies in the transcript cannot satisfy the count.
     */
    private suspend fun isTranscriptComplete(
        tabId: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        transcript: com.multiai.browser.scraper.ExtractedTranscript
    ): Boolean {
        // Duplicated capture shows up as two identical neighbouring messages. The parser drops
        // those; if one survived, the transcript is not trustworthy.
        val keys = transcript.messages.map { message ->
            message.role to message.segments.joinToString("\n") { it.content.trim() }.trim()
        }
        for (index in 1 until keys.size) {
            if (keys[index] == keys[index - 1]) return false
        }

        val selector = profile.userMessageSelector.ifBlank { profile.messageTurnSelector }
        if (selector.isBlank()) return true
        val raw = webViewPool.evaluateJavascriptAsync(
            tabId,
            "(function(){try{var out=[];var n=document.querySelectorAll(" +
                JSONObject.quote(selector) +
                ");for(var i=0;i<n.length&&out.length<400;i++){" +
                "var t=(n[i].innerText||n[i].textContent||'').trim();" +
                "if(t)out.push(t.slice(0,200));}return JSON.stringify(out);}catch(e){return '[]';}})()"
        ) ?: return true

        val visibleDistinct = parseDistinctTexts(raw)
        if (visibleDistinct.isEmpty()) return true
        val capturedDistinct = transcript.messages
            .filter { it.role.equals("user", ignoreCase = true) }
            .map { message -> message.segments.joinToString("\n") { it.content.trim() }.trim() }
            .filter { it.isNotBlank() }
            .toSet()
        return capturedDistinct.size >= visibleDistinct.size
    }

    /** Reads the JSON array of page-side user turns that [isTranscriptComplete] asks for. */
    private fun parseDistinctTexts(rawEvalResult: String): Set<String> {
        val trimmed = rawEvalResult.trim()
        val unwrapped = if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            runCatching { JSONObject("{\"v\":$trimmed}").getString("v") }.getOrDefault(trimmed)
        } else {
            trimmed
        }
        if (unwrapped.isBlank() || unwrapped == "null") return emptySet()
        return runCatching {
            val array = org.json.JSONArray(unwrapped)
            buildSet {
                for (index in 0 until array.length()) {
                    val text = array.optString(index).trim()
                    if (text.isNotBlank()) add(text)
                }
            }
        }.getOrDefault(emptySet())
    }

    private sealed interface ExtractionOutcome {
        data class Ready(
            val transcript: com.multiai.browser.scraper.ExtractedTranscript
        ) : ExtractionOutcome

        object CaptureStarted : ExtractionOutcome
    }

    /**
     * The one place that decides how a transcript is produced.
     *
     * Manual scrolling: the first press starts a capture session and the user scrolls; the second
     * press assembles what was captured. Endpoint: one call to the provider's session API, and a
     * plain answer if that provider has none.
     */
    private suspend fun obtainTranscript(
        tabId: String,
        providerId: String,
        providerLabel: String,
        fallbackUrl: String,
        fallbackTitle: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        timestampMs: Long,
        chainId: String,
        hopNumber: Int
    ): ExtractionOutcome {
        return when (settingsRepository.getCurrent().extractionMode) {
            com.multiai.browser.data.settings.ExtractionMode.ENDPOINT_ONLY ->
                ExtractionOutcome.Ready(
                    extractTranscriptWithHydration(
                        tabId = tabId,
                        providerId = providerId,
                        providerLabel = providerLabel,
                        fallbackUrl = fallbackUrl,
                        fallbackTitle = fallbackTitle,
                        profile = profile,
                        timestampMs = timestampMs
                    )
                )

            com.multiai.browser.data.settings.ExtractionMode.MANUAL_SCROLL -> {
                val active = manualCaptureSession
                if (active == null || active.tabId != tabId) {
                    startManualCapture(
                        tabId = tabId,
                        providerId = providerId,
                        providerLabel = providerLabel,
                        fallbackUrl = fallbackUrl,
                        fallbackTitle = fallbackTitle,
                        profile = profile,
                        timestampMs = timestampMs,
                        chainId = chainId,
                        hopNumber = hopNumber
                    )
                    ExtractionOutcome.CaptureStarted
                } else {
                    val transcript = finishManualCapture()
                    if (transcript == null) {
                        ExtractionOutcome.CaptureStarted
                    } else {
                        ExtractionOutcome.Ready(transcript)
                    }
                }
            }
        }
    }

    /**
     * Starts the passive capture. Nothing here moves the page: the script only watches what the
     * user scrolls past, and every turn it sees is written to the transcript file immediately.
     */
    private suspend fun startManualCapture(
        tabId: String,
        providerId: String,
        providerLabel: String,
        fallbackUrl: String,
        fallbackTitle: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        timestampMs: Long,
        chainId: String,
        hopNumber: Int
    ) {
        val sessionId = "manual_" + timestampMs
        val destPath = java.io.File(
            getApplication<Application>().filesDir,
            "transcripts/transcript_" + timestampMs + ".md"
        ).absolutePath
        // A capture left running on another tab is not abandoned mid-write (r152). The bridge holds a 64 KB
        // buffered writer, so a session nobody closes keeps its last turns in memory and the spool file on
        // disk is short — and assembly reads the file, not the buffer. Closing it flushes what was captured
        // and leaves the spool readable; the caller has already moved to this tab, so the old capture cannot
        // be finished and the file stays as evidence rather than being deleted.
        manualCaptureSession?.takeIf { it.tabId != tabId }?.let { previous ->
            withContext(Dispatchers.IO) { transcriptStreamBridge.closeSession(previous.sessionId) }
            manualCaptureSession = null
        }
        withContext(Dispatchers.IO) {
            transcriptStreamBridge.startSession(sessionId, destPath)
        }
        // r227: the interface is bound to one WebView instance, and the instance this tab is on now may not be
        // the one that was wired before. Removing first makes the re-add unconditional instead of a duplicate
        // registration, then the page is asked whether it can see the object. The capture still works without it
        // (r224 buffers), but with it every turn takes the fast path and the count matches the file.
        webViewPool.removeJavascriptInterface(tabId, "TranscriptStreamBridge")
        webViewPool.addJavascriptInterface(tabId, transcriptStreamBridge, "TranscriptStreamBridge")

        // Install the per-turn renderer first. It is the extraction script's own code, so a turn
        // streamed here and a turn rendered by the endpoint path cannot disagree about a turn.
        val rendererInstall = webViewPool.evaluateJavascriptAsync(
            tabId,
            "window.__multiAiRendererOnly = true;" + TranscriptExtractor.buildExtractionScript(profile),
            timeoutMs = 30_000L
        )
        val rendererOk = parseEvalJsonObject(rendererInstall ?: "")
            ?.optBoolean("rendererInstalled", false) == true
        if (!rendererOk) {
            webViewPool.removeJavascriptInterface(tabId, "TranscriptStreamBridge")
            withContext(Dispatchers.IO) { transcriptStreamBridge.abortSession(sessionId) }
            _snackbarEvents.tryEmit(
                "Manual capture could not start: the page did not accept the turn renderer. " +
                    "Reload the chat and try again. Nothing was saved."
            )
            return
        }

        val startRaw = webViewPool.evaluateJavascriptAsync(
            tabId,
            TranscriptExtractor.buildManualCaptureScript(profile, sessionId)
        )
        val startObj = parseEvalJsonObject(startRaw ?: "")
        if (startObj?.optBoolean("started", false) != true) {
            val reason = startObj?.optString("error").orEmpty()
            webViewPool.removeJavascriptInterface(tabId, "TranscriptStreamBridge")
            withContext(Dispatchers.IO) { transcriptStreamBridge.abortSession(sessionId) }
            _snackbarEvents.tryEmit(
                "Manual capture could not start (" + reason + "). Nothing was saved."
            )
            return
        }

        manualCaptureSession = ManualCaptureSession(
            sessionId = sessionId,
            tabId = tabId,
            destPath = destPath,
            providerId = providerId,
            providerLabel = providerLabel,
            sourceUrl = fallbackUrl,
            pageTitle = fallbackTitle,
            timestampMs = timestampMs,
            chainId = chainId,
            hopNumber = hopNumber,
            profile = profile,
            matchedSelectorVersion = startObj?.optString("matchedVersion")
                ?.takeIf { it.isNotBlank() && it != "null" }
        )
        _uiState.update {
            it.copy(
                isManualCaptureActive = true,
                manualCaptureTurnCount = 0,
                manualCaptureReachedTop = false,
                manualCaptureStalled = false
            )
        }
        _snackbarEvents.tryEmit(
            "Manual capture is on. Scroll up to the top of the conversation, then press Save."
        )
        startManualCapturePolling(tabId)
    }

    private fun startManualCapturePolling(tabId: String) {
        manualCapturePollJob?.cancel()
        manualCapturePollJob = viewModelScope.launch(Dispatchers.Main) {
            val statusScript = TranscriptExtractor.buildManualCaptureStatusScript()
            val drainScript = TranscriptExtractor.buildManualCaptureDrainScript()
            var unansweredPolls = 0
            var stallReported = false
            while (true) {
                delay(2_000L)
                // r224: write anything the page could not hand to the Java bridge. This is what makes a
                // capture survive a reload or a replaced WebView, which used to lose every buffered turn.
                drainBufferedTurns(tabId, drainScript)
                val raw = webViewPool.evaluateJavascriptAsync(tabId, statusScript)
                val status = parseEvalJsonObject(raw ?: "")
                if (status == null) {
                    // A destroyed or navigated tab answers nothing. That is not a failure: every
                    // turn captured so far is already in the file, so say so and let the user save.
                    // Four silent polls is about eight seconds.
                    unansweredPolls += 1
                    if (unansweredPolls >= 4) {
                        _uiState.update { it.copy(manualCaptureStalled = true) }
                        if (!stallReported) {
                            stallReported = true
                            _snackbarEvents.tryEmit(
                                "The page stopped reporting. Everything captured so far is on " +
                                    "disk; press Save to keep it."
                            )
                        }
                        return@launch
                    }
                    continue
                }
                unansweredPolls = 0
                val active = status.optBoolean("active", false)
                _uiState.update { state ->
                    state.copy(
                        manualCaptureTurnCount =
                            status.optInt("captured", state.manualCaptureTurnCount),
                        manualCaptureReachedTop =
                            status.optBoolean("reachedTop", state.manualCaptureReachedTop),
                        manualCaptureStalled = state.manualCaptureStalled || !active
                    )
                }
                if (!active) {
                    if (!stallReported) {
                        stallReported = true
                        _snackbarEvents.tryEmit(
                            "The page stopped reporting. Everything captured so far is on disk; " +
                                "press Save to keep it."
                        )
                    }
                    return@launch
                }
            }
        }
    }

    /**
     * r224: drains the turns the page buffered because it could not reach the Java bridge, and writes
     * them through the same session the bridge would have used.
     */
    private suspend fun drainBufferedTurns(tabId: String, drainScript: String) {
        val session = manualCaptureSession ?: return
        if (session.tabId != tabId) return
        val raw = runCatching { webViewPool.evaluateJavascriptAsync(tabId, drainScript) }.getOrNull() ?: return
        val obj = parseEvalJsonObject(raw) ?: return
        val turns = obj.optJSONArray("turns") ?: return
        if (turns.length() == 0) return
        for (i in 0 until turns.length()) {
            val turn = turns.optJSONObject(i) ?: continue
            val payload = turn.optString("turn").takeIf { it.isNotBlank() } ?: continue
            transcriptStreamBridge.onTurn(
                session.sessionId,
                turn.optInt("seq", 0),
                turn.optInt("position", 0),
                payload
            )
        }
    }

    /**
     * Stops the watchers and turns the spool into the finished file. Returns null when nothing was
     * captured, after telling the user so.
     */
    private suspend fun finishManualCapture(): com.multiai.browser.scraper.ExtractedTranscript? {
        val session = manualCaptureSession ?: return null
        manualCaptureSession = null
        manualCapturePollJob?.cancel()
        manualCapturePollJob = null

        // r223: whether the page could still reach the bridge that writes the spool file. A reload or a
        // replaced WebView takes the interface with it, and the page then keeps counting turns that never
        // reach disk — which is exactly the "it found turns and still says it saved nothing" report. The
        // number the page believes is read here so the failure can name both sides.
        val bridgeAlive = runCatching {
            webViewPool.evaluateJavascriptAsync(
                session.tabId,
                "typeof window.TranscriptStreamBridge !== 'undefined' && window.TranscriptStreamBridge !== null"
            )
        }.getOrNull()?.trim() == "true"

        // r228: one last drain before the stop. The polling loop runs every two seconds, so whatever the page
        // buffered since the last poll would otherwise be closed out of the session and lost, which is the same failure
        // r224 was written to prevent, in the window between the final poll and Save.
        drainBufferedTurns(session.tabId, TranscriptExtractor.buildManualCaptureDrainScript())

        val stopRaw = webViewPool.evaluateJavascriptAsync(
            session.tabId,
            TranscriptExtractor.buildManualCaptureStopScript()
        )
        val stopObj = parseEvalJsonObject(stopRaw ?: "")
        val reachedTop = stopObj?.optBoolean("reachedTop", false) ?: false
        val limitReached = stopObj?.optBoolean("limitReached", false) ?: false
        val pageTurnCount = stopObj?.optInt("captured", -1) ?: -1
        webViewPool.removeJavascriptInterface(session.tabId, "TranscriptStreamBridge")
        val summary = withContext(Dispatchers.IO) {
            transcriptStreamBridge.closeSession(session.sessionId)
        }
        _uiState.update {
            it.copy(
                isManualCaptureActive = false,
                manualCaptureTurnCount = 0,
                manualCaptureReachedTop = false,
                manualCaptureStalled = false
            )
        }

        if (summary == null || summary.turns == 0) {
            // r223: name the side that failed instead of the same sentence for every cause. The page's own
            // count and the bridge's presence are the two facts that separate "the selectors found nothing"
            // from "the turns were found and never written".
            val detail = buildString {
                append("Manual capture saved nothing. ")
                if (pageTurnCount > 0) {
                    append("The page counted ").append(pageTurnCount).append(" turns but none reached the file")
                    if (!bridgeAlive) append(", and the write bridge was missing from the page")
                    append(".")
                } else {
                    append("The turn selector matched nothing on this page")
                    if (!bridgeAlive) append(", and the write bridge was missing too")
                    append(".")
                }
            }
            _snackbarEvents.tryEmit(detail)
            return null
        }

        val header = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = session.providerLabel,
            sourceUrl = session.sourceUrl,
            pageTitle = session.pageTitle,
            messageCount = summary.turns,
            timestampMs = session.timestampMs,
            reachedHistoryBoundary = reachedTop,
            duplicateMessageCount = 0,
            extractionTier = "manual_scroll",
            usedHeuristicFallback = false,
            selectorVersion = session.matchedSelectorVersion
        )
        val assembled = withContext(Dispatchers.IO) {
            val result = com.multiai.browser.scraper.ManualCaptureAssembler.assemble(
                summary.file,
                header
            )
            java.io.File(session.destPath).writeText(result.markdown, Charsets.UTF_8)
            result
        }

        val turns = assembled.turnCount
        when {
            limitReached -> _snackbarEvents.tryEmit(
                "Saved " + turns + " turns. The capture hit its turn ceiling, so the oldest " +
                    "turns may be missing."
            )
            !reachedTop -> _snackbarEvents.tryEmit(
                "Saved " + turns + " turns, but you had not reached the top of the conversation, " +
                    "so older turns may be missing."
            )
            else -> _snackbarEvents.tryEmit(
                "Saved " + turns + " turns from the start of the conversation."
            )
        }

        return com.multiai.browser.scraper.ExtractedTranscript(
            providerId = session.providerId,
            providerLabel = session.providerLabel,
            sourceUrl = session.sourceUrl,
            pageTitle = session.pageTitle,
            messages = emptyList(),
            codeBlockCount = summary.codeBlocks,
            markdownContent = "",
            usedHeuristicFallback = false,
            extractionTier = "manual_scroll",
            transcriptFilePath = session.destPath,
            previewText = summary.previewText,
            rawMessageCount = summary.turns,
            duplicateMessageCount = 0,
            streamedTurnCount = summary.turns
        )
    }

    /** Drops the capture and deletes the partial file. */
    fun cancelManualCapture() {
        val session = manualCaptureSession ?: return
        manualCaptureSession = null
        manualCapturePollJob?.cancel()
        manualCapturePollJob = null
        viewModelScope.launch(Dispatchers.Main) {
            runCatching {
                webViewPool.evaluateJavascriptAsync(
                    session.tabId,
                    TranscriptExtractor.buildManualCaptureStopScript()
                )
            }
            webViewPool.removeJavascriptInterface(session.tabId, "TranscriptStreamBridge")
            withContext(Dispatchers.IO) { transcriptStreamBridge.abortSession(session.sessionId) }
            _uiState.update {
                it.copy(
                    isManualCaptureActive = false,
                    manualCaptureTurnCount = 0,
                    manualCaptureReachedTop = false,
                    manualCaptureStalled = false
                )
            }
            _snackbarEvents.tryEmit("Manual capture cancelled. Nothing was saved.")
        }
    }

    private suspend fun extractTranscriptWithHydration(
        tabId: String,
        providerId: String,
        providerLabel: String,
        fallbackUrl: String,
        fallbackTitle: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        timestampMs: Long
    ) = withContext(Dispatchers.Main) {
        DiagnosticRecorder.logFunctionEntry("extractTranscriptWithHydration", mapOf(
            "tabId" to tabId,
            "providerId" to providerId,
            "providerLabel" to providerLabel,
            "url" to fallbackUrl
        ))
        
        // Tier 1: Fast read-only same-origin session-API fetch (ChatGPT, Claude, DeepSeek)
        DiagnosticRecorder.log("TIER1_START", "Attempting Tier 1 extraction for $providerId")
        val tier1Script = TranscriptExtractor.buildSessionApiFetchScript(providerId)
        DiagnosticRecorder.logJsEval(tabId, tier1Script, null)
        
        val tier1StartRaw = webViewPool.evaluateJavascriptAsync(tabId, tier1Script)
        DiagnosticRecorder.logJsEval(tabId, "buildSessionApiFetchScript result", tier1StartRaw)
        
        val tier1StartObj = tier1StartRaw?.let { parseEvalJsonObject(it) }
        val tier1Supported = (tier1StartObj?.optBoolean("supported") ?: false) == true &&
            (tier1StartObj?.optBoolean("started") ?: false) == true
        
        // For Gemini: extract initialTurnCount if present
        val initialTurnCount = tier1StartObj?.optInt("initialTurnCount", 0) ?: 0
        if (initialTurnCount > 0) {
            _uiState.update { it.copy(extractionTurnCount = initialTurnCount) }
            DiagnosticRecorder.updateTurnCount(initialTurnCount)
        }
        
        DiagnosticRecorder.log("TIER1_CHECK", "supported=$tier1Supported, startObj=${tier1StartObj?.toString()}")
        DiagnosticRecorder.log("TIER1_CHECK", "supported=$tier1Supported, startObj=${tier1StartObj?.toString()}")
        if (tier1Supported) {
            DiagnosticRecorder.log("TIER1_POLLING", "Tier 1 supported, polling for payload")
            val statusScript = TranscriptExtractor.buildSessionApiStatusScript()
            val tier1Payload = withTimeoutOrNull(3_800L) {
                while (true) {
                    // 250 ms is indistinguishable to a person and five times fewer round trips
                    // than the old 50 ms loop, each of which is an IPC call on the main thread.
                    delay(250L)
                    val statusRaw = webViewPool.evaluateJavascriptAsync(tabId, statusScript)
                    val statusObj = statusRaw?.let { parseEvalJsonObject(it) }
                    val done = statusObj?.optBoolean("done") ?: true
                    if (done) {
                        DiagnosticRecorder.log("TIER1_DONE", "Polling complete: ${statusObj?.toString()}")
                        val ok = (statusObj?.optBoolean("ok") ?: false) == true
                        val payload = statusObj?.optString("payload").orEmpty()
                        return@withTimeoutOrNull if (ok && payload.isNotBlank()) payload else null
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                null
            }
            if (!tier1Payload.isNullOrBlank()) {
                DiagnosticRecorder.log("TIER1_SUCCESS", "Got Tier 1 payload, length=${tier1Payload.length}")
                val parsedTier1 = withContext(Dispatchers.Default) {
                    TranscriptExtractor.parseEvaluateJavascriptResult(
                        rawEvalResult = tier1Payload,
                        providerId = providerId,
                        providerLabel = providerLabel,
                        fallbackUrl = fallbackUrl,
                        fallbackTitle = fallbackTitle,
                        timestampMs = timestampMs
                    )
                }
                if (parsedTier1.messages.isNotEmpty()) {
                    DiagnosticRecorder.log(
                        "TIER1_COMPLETE",
                        "Tier 1 succeeded with ${parsedTier1.messages.size} messages" +
                            " (selectors: ${parsedTier1.matchedSelectorVersion ?: "profile default"})"
                    )
                    DiagnosticRecorder.logFunctionExit("extractTranscriptWithHydration", "tier1:${parsedTier1.messages.size}msgs")
                    return@withContext parsedTier1
                } else {
                    DiagnosticRecorder.log("TIER1_EMPTY", "Tier 1 payload had no messages, falling through to Tier 2")
                }
            } else {
                DiagnosticRecorder.log("TIER1_TIMEOUT", "Tier 1 polling timed out or returned empty")
            }
        } else {
            DiagnosticRecorder.log("TIER1_SKIP", "Tier 1 not supported, proceeding to Tier 2")
        }

        // There is no scrolling fallback here any more. If the endpoint did not answer, the page
        // is not touched: this is the answer about the provider, and the caller decides what to
        // tell the user.
        DiagnosticRecorder.log("TIER1_UNAVAILABLE", "No endpoint payload for $providerId")
        throw IllegalStateException(ENDPOINT_ONLY_UNAVAILABLE_MESSAGE)
    }

    private fun runExtractAndCompress(
        targetTabId: String,
        openTargetPicker: Boolean,
        autoTargetTabId: String? = null,
        autoSend: Boolean = false
    ) {
        val targetTab = _uiState.value.tabs[targetTabId] ?: _uiState.value.activeTab
        if (_uiState.value.isExtracting || _uiState.value.isCompressing) return

        val timestampMs = System.currentTimeMillis()
        val chainId = targetTab.activeChainId ?: "chain_$timestampMs"
        val hopNumber = targetTab.nextHopNumber
        val priorBrief = targetTab.previousHandoffBrief

        val sourceChainKey = CompressionService.normalizeConversationChainKey(targetTab.currentUrl)
        _uiState.update { state ->
            val current = state.tabs[targetTab.tabId]
            val updatedTabs = if (current != null && current.activeChainSourceKey == null) {
                state.tabs + (targetTab.tabId to current.copy(activeChainSourceKey = sourceChainKey))
            } else {
                state.tabs
            }
            state.copy(
                tabs = updatedTabs,
                isExtracting = true,
                longChatAlert = null,
                summarizationError = null,
                compressionStatusMessage = "Preparing the transcript..."
            )
        }

        val profile = scraperConfigRepository.getProfile(
            providerId = targetTab.preset.id,
            currentUrl = targetTab.currentUrl
        )

        activeOperationJob = viewModelScope.launch {
            webViewPool.evaluateJavascriptAsync(
                targetTab.tabId,
                "window.__multiAiThresholdSuppressed = true;"
            )
            try {
                // Hydration itself is allowed 155 s, so the old 20 s ceiling guaranteed a timeout on
                // any conversation long enough to need hydration. This is that budget plus room to
                // parse and write the result.
                val outcome = withTimeoutOrNull(EXTRACTION_TIMEOUT_MS) {
                    obtainTranscript(
                        tabId = targetTab.tabId,
                        providerId = targetTab.preset.id,
                        providerLabel = targetTab.customLabel,
                        fallbackUrl = targetTab.currentUrl,
                        fallbackTitle = targetTab.title,
                        profile = profile,
                        timestampMs = timestampMs,
                        chainId = chainId,
                        hopNumber = hopNumber
                    )
                }
                // Manual capture has only started: the instruction is on screen and the user is
                // scrolling, so there is no transcript to save yet.
                if (outcome is ExtractionOutcome.CaptureStarted) return@launch
                removeExtractionHelpers(targetTab.tabId)
                val transcript = (outcome as? ExtractionOutcome.Ready)?.transcript
                
                if (transcript == null) {
                    _snackbarEvents.tryEmit(EXTRACTION_TIMEOUT_MESSAGE)
                    return@launch
                }

                // A streamed transcript was never held in memory, so the page-versus-capture count
                // cannot be compared here. Its completeness signal is whether the user reached the
                // top, which the capture reported when it was finalised.
                if (transcript.streamedTurnCount == 0 &&
                    !isTranscriptComplete(targetTab.tabId, profile, transcript)
                ) {
                    _snackbarEvents.tryEmit(
                        "Extraction looks incomplete: the page shows more messages than were " +
                            "captured. Nothing was saved. Scroll the conversation to the top and " +
                            "try again."
                    )
                    return@launch
                }

                val rawExport = if (transcript.transcriptFilePath.isNotBlank()) {
                    com.multiai.browser.data.export.ExportResult(
                        fileName = java.io.File(transcript.transcriptFilePath).name,
                        internalFilePath = transcript.transcriptFilePath,
                        publicDownloadUri = null
                    )
                } else {
                    withContext(Dispatchers.IO) {
                        // r229: a manual capture is the case he saves on purpose, so it is the one that must
                        // reach Documents/MultiAI. It used to be written to internal storage only.
                        transcriptExporter.exportMarkdown(
                            markdownContent = transcript.markdownContent,
                            timestampMs = timestampMs,
                            publishToDownloads = true
                        )
                    }
                }

                // For compression, read markdown from disk if the chunked bridge wrote it.
                val markdownForCompression = if (transcript.transcriptFilePath.isNotBlank()) {
                    withContext(Dispatchers.IO) {
                        java.io.File(transcript.transcriptFilePath).readText(Charsets.UTF_8)
                    }
                } else {
                    transcript.markdownContent
                }

                _uiState.update {
                    it.copy(
                        isExtracting = false,
                        isCompressing = true,
                        longChatAlert = null,
                        extractionTurnCount = 0,
                        compressionStatusMessage = "Summarizing conversation with AI..."
                    )
                }

                val settings = settingsRepository.getCurrent()
                // Tell the pool which tab must keep rendering while it streams a reply, so the
                // host's visibility decision does not rest only on the UI state snapshot.
                webViewPool.setSummarizingTabs(setOf(settings.summarizerTabId.trim()))
                val compressionResult = try {
                    compressionService.compressTranscript(
                        markdownTranscript = markdownForCompression,
                        settings = settings,
                        previousHandoffBrief = priorBrief,
                        chainId = chainId,
                        hopNumber = hopNumber,
                        sourceProviderLabel = targetTab.customLabel,
                        sourceUrl = targetTab.currentUrl,
                        onProgress = { status ->
                            _uiState.update { it.copy(compressionStatusMessage = status) }
                        }
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val errorMsg = e.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "API summarization failed. Check the enabled API profiles in Settings."
                    withContext(Dispatchers.IO) {
                        transcriptDao.insert(
                            ChatTranscriptEntity(
                                providerId = transcript.providerId,
                                providerLabel = transcript.providerLabel,
                                sourceUrl = transcript.sourceUrl,
                                pageTitle = transcript.pageTitle,
                                messageCount = transcript.effectiveMessageCount,
                                codeBlockCount = transcript.codeBlockCount,
                                transcriptFilePath = rawExport.internalFilePath,
                                previewText = transcript.previewText.ifBlank { transcript.markdownContent.take(500) },
                                rawTranscriptPath = rawExport.internalFilePath,
                                handoffBriefPath = null,
                                handoffBriefContent = null,
                                publicDownloadUri = rawExport.publicDownloadUri,
                                publicHandoffUri = null,
                                chainId = chainId,
                                hopNumber = hopNumber,
                                createdAtEpochMs = timestampMs
                            )
                        )
                    }
                    _uiState.update {
                        it.copy(
                            latestHandoffReady = null,
                            showTargetPicker = false,
                            quickSummaryDialog = null,
                            summarizationError = SummarizationErrorState(
                                title = "AI Summarization Failed",
                                message = errorMsg,
                                canOpenSettings = true
                            )
                        )
                    }
                    _snackbarEvents.tryEmit(errorMsg)
                    return@launch
                }

                val briefExport = withContext(Dispatchers.IO) {
                    transcriptExporter.exportHandoffBrief(
                        handoffBriefContent = compressionResult.handoffBriefText,
                        // r165: the file records which provider produced it, so the answer outlives the snackbar.
                        modeLabel = compressionResult.compressionModeLabel,
                        timestampMs = timestampMs,
                        publishToDownloads = false
                    )
                }
                val handoffBriefPath = briefExport.internalFilePath
                val handoffBriefContent = compressionResult.handoffBriefText
                val publicHandoffUri = briefExport.publicDownloadUri
                val handoffFileName = briefExport.fileName
                val chunkCount = compressionResult.chunkCount

                val insertedId = withContext(Dispatchers.IO) {
                    transcriptDao.insert(
                        ChatTranscriptEntity(
                            providerId = transcript.providerId,
                            providerLabel = transcript.providerLabel,
                            sourceUrl = transcript.sourceUrl,
                            pageTitle = transcript.pageTitle,
                            messageCount = transcript.effectiveMessageCount,
                            codeBlockCount = transcript.codeBlockCount,
                            transcriptFilePath = rawExport.internalFilePath,
                            previewText = transcript.previewText.ifBlank { transcript.markdownContent.take(500) },
                            rawTranscriptPath = rawExport.internalFilePath,
                            handoffBriefPath = handoffBriefPath,
                            handoffBriefContent = handoffBriefContent,
                            publicDownloadUri = rawExport.publicDownloadUri,
                            publicHandoffUri = publicHandoffUri,
                            chainId = chainId,
                            hopNumber = hopNumber,
                            createdAtEpochMs = timestampMs
                        )
                    )
                }

                val event = HandoffReadyEvent(
                    transcriptId = insertedId,
                    sourceTabId = targetTab.tabId,
                    sourceProviderId = transcript.providerId,
                    sourceProviderLabel = targetTab.customLabel,
                    rawTranscriptPath = rawExport.internalFilePath,
                    rawTranscriptCharCount = markdownForCompression.length,
                    handoffBriefPath = handoffBriefPath,
                    handoffBriefContent = handoffBriefContent,
                    chunkCount = chunkCount,
                    chainId = chainId,
                    hopNumber = hopNumber,
                    timestampMs = timestampMs,
                    briefMeasurement = compressionResult.measurementLine()
                )
                // Logged before the branch, not inside one of them: r146 logged it only on the path that
                // opens the target picker, so an automatic handoff and the quick-summary path — the two
                // that finish without a picker — still left no trace of what the brief achieved.
                val measurement = event.briefMeasurement
                if (measurement.isNotEmpty()) {
                    DiagnosticRecorder.log("COMPRESSION_RESULT", measurement)
                }
                if (autoTargetTabId != null) {
                    _uiState.update {
                        it.copy(
                            latestHandoffReady = event,
                            showTargetPicker = false,
                            summarizationError = null
                        )
                    }
                    transferHandoffToTarget(
                        targetTabId = autoTargetTabId,
                        startFreshChat = true,
                        attachRawMd = false,
                        autoSend = autoSend
                    )
                } else if (openTargetPicker) {
                    _uiState.update {
                        it.copy(
                            latestHandoffReady = event,
                            showTargetPicker = true,
                            summarizationError = null
                        )
                    }
                    // The measured ratio goes where the user looks: the snackbar that confirms the handoff
                    // and the diagnostic log. Both were silent about it until r146.
                    _snackbarEvents.tryEmit(
                        "Saved Hop #$hopNumber (${rawExport.fileName} & $handoffFileName) · ${compressionResult.compressionModeLabel} succeeded" +
                            CompressionService.measurementSuffix(measurement)
                    )
                } else {
                    _uiState.update {
                        it.copy(
                            latestHandoffReady = event,
                            showTargetPicker = false,
                            summarizationError = null,
                            quickSummaryDialog = QuickSummaryDialogState(
                                transcriptId = insertedId,
                                providerLabel = targetTab.customLabel,
                                summaryText = handoffBriefContent,
                                chunkCount = chunkCount,
                                chainId = chainId,
                                hopNumber = hopNumber
                            )
                        )
                    }
                    _snackbarEvents.tryEmit(
                        "Saved 5-section summary ($handoffFileName) · ${compressionResult.compressionModeLabel} succeeded" +
                            CompressionService.measurementSuffix(measurement)
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "Extraction failed"
                _uiState.update {
                    it.copy(
                        latestHandoffReady = null,
                        showTargetPicker = false,
                        quickSummaryDialog = null,
                        summarizationError = SummarizationErrorState(
                            title = "Extraction Failed",
                            message = msg,
                            canOpenSettings = false
                        )
                    )
                }
                _snackbarEvents.tryEmit("Extraction failed: $msg")
            } finally {
                withContext(NonCancellable) {
                    try {
                        webViewPool.evaluateJavascriptAsync(
                            targetTab.tabId,
                            TranscriptExtractor.buildCancelHydrationScript()
                        )
                    } catch (_: Exception) {
                    }
                    try {
                        webViewPool.evaluateJavascriptAsync(
                            targetTab.tabId,
                            "window.__multiAiThresholdSuppressed = false;"
                        )
                    } catch (_: Exception) {
                    }
                    webViewPool.setSummarizingTabs(emptySet())
                    _uiState.update {
                        it.copy(
                            isExtracting = false,
                            isCompressing = false,
                            compressionStatusMessage = null,
                            extractionTurnCount = 0
                        )
                    }
                    activeOperationJob = null
                }
            }
        }
    }

    private fun parseEvalJsonObject(rawEvalResult: String): JSONObject? {
        return try {
            val trimmed = rawEvalResult.trim()
            if (trimmed == "null" || trimmed.isEmpty()) return null
            val unwrapped = if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
                JSONObject("{\"v\":$trimmed}").getString("v")
            } else {
                trimmed
            }
            JSONObject(unwrapped)
        } catch (_: Exception) {
            null
        }
    }

    fun dismissPopupWebView() {
        val current = _popupWebView.value
        _popupWebView.value = null
        if (current != null) {
            webViewPool.teardownPopupWebView(current)
        }
    }

    private suspend fun ensureTabInitializedAsync(tabId: String) {
        val tab = _uiState.value.tabs[tabId] ?: return
        webViewPool.getOrCreateAsync(
            tabId = tab.tabId,
            preset = tab.preset,
            initialUrl = tab.currentUrl,
            isDesktopMode = tab.isDesktopMode
        )
        syncPoolState()
    }

    private fun syncPoolState() {
        val activePoolIds = webViewPool.getActivePoolTabIds()
        _uiState.update { state ->
            val updatedTabs = state.tabs.mapValues { (id, tab) ->
                tab.copy(isInitialized = activePoolIds.contains(id))
            }
            state.copy(
                activePoolTabIds = activePoolIds,
                tabs = updatedTabs
            )
        }
    }

    override fun onWebViewEvicted(tabId: String, savedUrl: String) {
        val activePoolIds = webViewPool.getActivePoolTabIds()
        _uiState.update { state ->
            val existing = state.tabs[tabId]
            val updatedTabs = if (existing != null) {
                state.tabs + (tabId to existing.copy(
                    isInitialized = false,
                    currentUrl = savedUrl.ifBlank { existing.currentUrl }
                ))
            } else {
                state.tabs
            }
            state.copy(
                tabs = updatedTabs,
                activePoolTabIds = activePoolIds,
                evictedPoolCount = state.evictedPoolCount + 1
            )
        }
        val label = _uiState.value.tabs[tabId]?.customLabel ?: tabId
        _snackbarEvents.tryEmit("RAM Guard: evicted $label WebView (session & URL saved)")
    }

    private fun updateActiveTopicSnapshot(
        activeAccountSlotId: String? = null,
        lastChatUrl: String? = null,
        latestHandoffBrief: String? = null,
        rawTranscriptPath: String? = null
    ) {
        val now = System.currentTimeMillis()
        var updatedTopic: TopicWorkspaceUiState? = null
        _uiState.update { state ->
            val nextTopics = state.topics.map { topic ->
                if (topic.topicId == state.activeTopicId) {
                    val next = topic.copy(
                        activeAccountSlotId = activeAccountSlotId ?: topic.activeAccountSlotId,
                        lastChatUrl = lastChatUrl ?: topic.lastChatUrl,
                        latestHandoffBrief = latestHandoffBrief ?: topic.latestHandoffBrief,
                        rawTranscriptPath = rawTranscriptPath ?: topic.rawTranscriptPath,
                        updatedAtEpochMs = now
                    )
                    updatedTopic = next
                    next
                } else {
                    topic
                }
            }
            state.copy(topics = nextTopics)
        }
        updatedTopic?.let { topic ->
            viewModelScope.launch(Dispatchers.IO) {
                topicDao.upsert(
                    TopicEntity(
                        topicId = topic.topicId,
                        title = topic.title,
                        activeAccountSlotId = topic.activeAccountSlotId,
                        lastChatUrl = topic.lastChatUrl,
                        hopCount = topic.hopCount,
                        activeChainId = topic.activeChainId,
                        latestHandoffBrief = topic.latestHandoffBrief,
                        rawTranscriptPath = topic.rawTranscriptPath,
                        updatedAtEpochMs = topic.updatedAtEpochMs
                    )
                )
            }
        }
    }

    fun setDarkModeForWebsites(enabled: Boolean) {
        _uiState.update { it.copy(darkModeForWebsites = enabled) }
        webViewPool.setDarkModeForWebsites(enabled)
        schedulePersistSession()
    }

    fun setGoogleUaSpoofEnabled(enabled: Boolean) {
        _uiState.update { it.copy(googleUaSpoofEnabled = enabled) }
        webViewPool.setGoogleUaSpoofEnabled(enabled)
        schedulePersistSession()
    }

    private fun schedulePersistSession() {
        persistSessionJob?.cancel()
        persistSessionJob = viewModelScope.launch(Dispatchers.IO) {
            // Every URL change used to schedule a full rewrite 250 ms later, and each write
            // rewrites the whole DataStore file. 1.5 s coalesces a burst of navigations into one.
            delay(1500L)
            val snapshot = _uiState.value
            val persisted = PersistedSessionState(
                activeTabId = snapshot.activeTabId,
                activeTopicId = snapshot.activeTopicId,
                layoutMode = snapshot.layoutMode,
                darkModeForWebsites = snapshot.darkModeForWebsites,
                googleUaSpoof = snapshot.googleUaSpoofEnabled,
                tabs = snapshot.orderedTabs.map { tab ->
                    PersistedTabSlot(
                        tabId = tab.tabId,
                        presetId = tab.preset.id,
                        customLabel = tab.customLabel,
                        lastVisitedUrl = tab.currentUrl,
                        isDesktopMode = tab.isDesktopMode,
                        activeChainId = tab.activeChainId,
                        nextHopNumber = tab.nextHopNumber,
                        // The brief can be tens of thousands of characters and it is already
                        // stored in full in the transcript row. The snapshot only needs enough of
                        // it to restore the relay, so it is capped here, not in memory.
                        previousHandoffBrief = tab.previousHandoffBrief
                            ?.take(MAX_PERSISTED_BRIEF_CHARS),
                        activeChainSourceKey = tab.activeChainSourceKey,
                        pendingChainContinuation = tab.pendingChainContinuation,
                        cooldownUntilEpochMs = tab.cooldownUntilEpochMs
                    )
                }
            )
            sessionStateRepository.saveSession(persisted)
        }
    }

    override fun onTabUpdated(
        tabId: String,
        url: String,
        title: String?,
        isLoading: Boolean,
        progress: Int,
        canGoBack: Boolean,
        canGoForward: Boolean
    ) {
        val before = _uiState.value.tabs[tabId] ?: return
        _uiState.update { state ->
            val existing = state.tabs[tabId] ?: return@update state
            val nextUrl = if (url.isBlank() || url.equals("about:blank", ignoreCase = true)) {
                existing.currentUrl
            } else {
                url
            }
            val urlChanged = nextUrl != existing.currentUrl

            val priorKey = existing.activeChainSourceKey
                ?: CompressionService.normalizeConversationChainKey(existing.currentUrl)
            val nextKey = CompressionService.normalizeConversationChainKey(nextUrl)

            var nextChainId = existing.activeChainId
            var nextHop = existing.nextHopNumber
            var nextPriorBrief = existing.previousHandoffBrief
            var nextChainSourceKey = priorKey
            var nextPendingContinuation = existing.pendingChainContinuation

            if (urlChanged && priorKey != nextKey) {
                if (existing.pendingChainContinuation &&
                    priorKey.endsWith("/__fresh__") &&
                    !nextKey.endsWith("/__fresh__")
                ) {
                    nextChainSourceKey = nextKey
                    nextPendingContinuation = false
                } else {
                    nextChainId = null
                    nextHop = 1
                    nextPriorBrief = null
                    nextChainSourceKey = nextKey
                    nextPendingContinuation = false
                }
            }

            val updated = existing.copy(
                currentUrl = nextUrl,
                title = title?.takeIf { it.isNotBlank() } ?: existing.customLabel,
                isLoading = isLoading,
                progress = progress,
                canGoBack = canGoBack,
                canGoForward = canGoForward,
                isInitialized = true,
                activeChainId = nextChainId,
                nextHopNumber = nextHop,
                previousHandoffBrief = nextPriorBrief,
                activeChainSourceKey = nextChainSourceKey,
                pendingChainContinuation = nextPendingContinuation,
                restorableDraftText = if (urlChanged && priorKey != nextKey) null else existing.restorableDraftText
            )
            state.copy(tabs = state.tabs + (tabId to updated))
        }

        // Derived from the state itself, not from variables written inside the update lambda:
        // update{} retries that lambda under contention, so those writes are not a reliable channel.
        val after = _uiState.value.tabs[tabId] ?: return
        val urlChanged = after.currentUrl != before.currentUrl
        val resolvedNextUrl = after.currentUrl
        val chainUpdated = after.activeChainSourceKey != before.activeChainSourceKey
        val updatedTabSnapshot: TabUiState? = after
        if (urlChanged) {
            if (_uiState.value.activeTopic.activeAccountSlotId == tabId) {
                val snap = updatedTabSnapshot
                if (chainUpdated && snap != null) {
                    val now = System.currentTimeMillis()
                    _uiState.update { state ->
                        state.copy(
                            topics = state.topics.map { topic ->
                                if (topic.topicId == state.activeTopicId) {
                                    topic.copy(
                                        lastChatUrl = resolvedNextUrl,
                                        hopCount = snap.nextHopNumber,
                                        activeChainId = snap.activeChainId,
                                        latestHandoffBrief = snap.previousHandoffBrief,
                                        updatedAtEpochMs = now
                                    )
                                } else {
                                    topic
                                }
                            }
                        )
                    }
                    val activeTopicNow = _uiState.value.activeTopic
                    viewModelScope.launch(Dispatchers.IO) {
                        topicDao.upsert(
                            TopicEntity(
                                topicId = activeTopicNow.topicId,
                                title = activeTopicNow.title,
                                activeAccountSlotId = activeTopicNow.activeAccountSlotId,
                                lastChatUrl = resolvedNextUrl,
                                hopCount = snap.nextHopNumber,
                                activeChainId = snap.activeChainId,
                                latestHandoffBrief = snap.previousHandoffBrief,
                                rawTranscriptPath = activeTopicNow.rawTranscriptPath,
                                updatedAtEpochMs = now
                            )
                        )
                    }
                } else {
                    updateActiveTopicSnapshot(lastChatUrl = resolvedNextUrl)
                }
            }
            schedulePersistSession()
        }
    }

    override fun onQuotaLimitDetected(tabId: String, reason: String) {
        val stateNow = _uiState.value
        val tab = stateNow.tabs[tabId] ?: return
        if (tabId != stateNow.activeTabId) {
            return
        }
        val profile = scraperConfigRepository.getProfile(tab.preset.id)
        val cooldownMs = profile.quotaTriggers.cooldownMs
        val now = System.currentTimeMillis()
        val lastFired = lastQuotaAlertEpochByTab[tabId] ?: 0L
        if (now - lastFired < cooldownMs) return
        lastQuotaAlertEpochByTab[tabId] = now

        // A detection opens the sheet and nothing else. No lockout is written and no account is
        // switched behind the user's back: a false positive used to cost five hours and move the
        // conversation to another account without asking.
        if (stateNow.isExtracting || stateNow.isCompressing || stateNow.isInjectingHandoff) return
        if (stateNow.quotaAlert != null) return

        _uiState.update { state ->
            state.copy(
                quotaAlert = QuotaAlertState(
                    tabId = tabId,
                    providerId = tab.preset.id,
                    providerLabel = tab.customLabel,
                    reason = reason,
                    detectedAtEpochMs = now
                )
            )
        }
        _snackbarEvents.tryEmit("${tab.customLabel} looks rate-limited. Choose what to do next.")
    }

    override fun onTransientError(tabId: String, reason: String) {
        val currentState = _uiState.value
        val tab = currentState.tabs[tabId] ?: return
        if (tabId != currentState.activeTabId) return
        val now = System.currentTimeMillis()
        val lastFired = lastTransientNoticeEpochByTab[tabId] ?: 0L
        if (now - lastFired < TRANSIENT_NOTICE_INTERVAL_MS) return
        lastTransientNoticeEpochByTab[tabId] = now
        _snackbarEvents.tryEmit(
            "${tab.customLabel}: \"$reason\". The tab is still usable and nothing was switched."
        )
    }

    /** Clears this tab's cookies and storage. Other tabs and the Google session are untouched. */
    fun clearActiveTabSiteData() {
        val active = _uiState.value.activeTab
        viewModelScope.launch {
            val result = runCatching { webViewPool.clearTabSiteData(active.tabId) }.getOrNull()
            _snackbarEvents.tryEmit(siteDataClearMessage(active.customLabel, result))
        }
    }

    fun requestSignOutOfGoogle() {
        _uiState.update { it.copy(showGoogleSignOutConfirm = true) }
    }

    fun dismissSignOutOfGoogle() {
        _uiState.update { it.copy(showGoogleSignOutConfirm = false) }
    }

    /** Signs out of the Google account everywhere, including the shared OAuth cookies. */
    fun confirmSignOutOfGoogle() {
        _uiState.update { it.copy(showGoogleSignOutConfirm = false) }
        viewModelScope.launch {
            val result = runCatching { webViewPool.signOutOfGoogleAccount() }.getOrNull()
            val message = if (result == null) {
                "Could not sign out of Google"
            } else {
                "Signed out of Google on ${result.domainsCleared} domains. Every tab has been reloaded."
            }
            _snackbarEvents.tryEmit(message)
        }
    }

    private fun siteDataClearMessage(label: String, result: TabSiteDataClearResult?): String = when {
        result == null -> "Could not clear site data for $label"
        result.storageCleared ->
            "Cleared cookies and storage for ${result.domainsCleared} sites in $label"
        else ->
            "Cleared cookies for ${result.domainsCleared} sites in $label. This WebView is too old " +
                "to clear local storage, so the provider may still remember the session."
    }

    fun userAgentExceptionsJson(): String =
        runCatching { userAgentExceptionsRepository.getEditableJsonText() }
            .getOrDefault(DEFAULT_USER_AGENT_EXCEPTIONS_JSON)

    fun saveUserAgentExceptionsJson(rawJson: String): String? {
        return try {
            userAgentExceptionsRepository.saveEditableJson(rawJson)
            webViewPool.refreshUserAgentForAllTabs()
            _snackbarEvents.tryEmit("Saved user_agent_exceptions.json")
            null
        } catch (e: Exception) {
            e.localizedMessage ?: "Invalid user_agent_exceptions.json format"
        }
    }

    fun resetUserAgentExceptionsToDefaults(): String {
        val defaults = runCatching { userAgentExceptionsRepository.resetToBundledDefaults() }
            .getOrDefault(DEFAULT_USER_AGENT_EXCEPTIONS_JSON)
        webViewPool.refreshUserAgentForAllTabs()
        _snackbarEvents.tryEmit("Reset user_agent_exceptions.json to bundled defaults")
        return defaults
    }

    override fun onChatLengthUpdated(tabId: String, charCount: Int) {
        val previous = _uiState.value.tabs[tabId]?.liveContextCharCount ?: 0
        _uiState.update { state ->
            val current = state.tabs[tabId] ?: return@update state
            if (current.liveContextCharCount == charCount) return@update state
            state.copy(
                tabs = state.tabs + (tabId to current.copy(liveContextCharCount = charCount))
            )
        }
        // r215: growth in a tab the user is not looking at is the start of a reply. The quiet period
        // is what turns "growing" into "finished", so the notice fires once, after the answer lands.
        if (charCount > previous && tabId != _uiState.value.activeTabId) {
            armReplyFinishedNotice(tabId, charCount)
        }
    }

    /** r215: re-armed on every growth, so only the last quiet stretch after an answer posts. */
    private fun armReplyFinishedNotice(tabId: String, charCount: Int) {
        replyFinishedJobs.remove(tabId)?.cancel()
        replyFinishedJobs[tabId] = viewModelScope.launch {
            delay(REPLY_FINISHED_QUIET_MS)
            val state = _uiState.value
            val tab = state.tabs[tabId] ?: return@launch
            if (tabId == state.activeTabId) return@launch
            if (tab.liveContextCharCount != charCount) return@launch
            ReplyNotifier.notifyReplyFinished(getApplication(), tabId, tab.customLabel)
        }
    }

    override fun onDraftBackupAvailable(tabId: String, draftText: String?) {
        val normalized = draftText?.takeIf { it.isNotBlank() }
        _uiState.update { state ->
            val current = state.tabs[tabId] ?: return@update state
            if (current.restorableDraftText == normalized) return@update state
            state.copy(
                tabs = state.tabs + (tabId to current.copy(restorableDraftText = normalized))
            )
        }
    }

    override fun onLongChatThresholdExceeded(tabId: String, charCount: Int) {
        val currentState = _uiState.value
        if (tabId != currentState.activeTabId ||
            currentState.isExtracting ||
            currentState.isCompressing ||
            currentState.isInjectingHandoff ||
            currentState.quickSummaryDialog != null ||
            currentState.showTargetPicker ||
            currentState.longChatAlert != null ||
            currentState.quotaAlert != null
        ) {
            return
        }

        val tab = currentState.tabs[tabId] ?: return
        val profile = scraperConfigRepository.getProfile(tab.preset.id)
        val thresholdChars = profile.quotaTriggers.longChatThresholdChars
        val lastAlertedChars = lastThresholdAlertCharCountByTab[tabId] ?: 0
        val requiredChars = if (lastAlertedChars > 0) {
            lastAlertedChars + LONG_CHAT_STEP_INCREMENT_CHARS
        } else {
            thresholdChars
        }
        if (charCount < requiredChars) return

        val cooldownMs = maxOf(profile.quotaTriggers.cooldownMs, 60_000L)
        val now = System.currentTimeMillis()
        val lastFired = lastLongChatAlertEpochByTab[tabId] ?: 0L
        if (now - lastFired < cooldownMs) return

        lastLongChatAlertEpochByTab[tabId] = now
        lastThresholdAlertCharCountByTab[tabId] = charCount

        _uiState.update { state ->
            state.copy(
                longChatAlert = LongChatThresholdAlertState(
                    tabId = tabId,
                    providerId = tab.preset.id,
                    providerLabel = tab.customLabel,
                    charCount = charCount,
                    thresholdChars = thresholdChars,
                    detectedAtEpochMs = now
                )
            )
        }
    }

    companion object {
        private const val LONG_CHAT_STEP_INCREMENT_CHARS = 25_000

        /** r214: how long one fan-out target gets to show a usable composer before it is called a miss. */
        private const val FAN_OUT_READY_TIMEOUT_MS = 25_000L

        /** r214: pause between filling a composer and clicking send, so the editor keeps the text. */
        private const val FAN_OUT_SUBMIT_DELAY_MS = 600L

        /** r214: ceiling for reading one tab back inside a comparison. */
        private const val FAN_OUT_COMPARE_TIMEOUT_MS = 90_000L

        /**
         * r215: how long a tab's measured chat length has to stand still before its reply counts as
         * finished. A streaming answer grows every few hundred milliseconds; four seconds of quiet is
         * longer than any gap inside one reply and shorter than a person's patience.
         */
        private const val REPLY_FINISHED_QUIET_MS = 4_000L

        /** r217: the most of an answer that is handed to the critic tab; longer ones are cut, not silently dropped. */
        private const val SECOND_OPINION_MAX_ANSWER_CHARS = 12_000

        /** r218: pause between two auto-scroll steps, long enough for the capture observer to render what passed. */
        private const val AUTO_SCROLL_STEP_DELAY_MS = 380L

        /** r218: a ceiling on steps, so a page that never reaches the top still ends and saves what it has. */
        private const val AUTO_SCROLL_MAX_STEPS = 240

        /**
         * r218: one upward step on the scroller the capture script already resolved, so the app scrolls the
         * same element the observer is watching. Falls back to the document for a page that scrolls the body.
         */
        private val AUTO_SCROLL_STEP_SCRIPT = """
            (function() {
              try {
                var s = window.__multiAiManualCapture;
                if (!s || s.stopped) return JSON.stringify({ atTop: true, reason: 'no_session' });
                var el = s.scroller || document.scrollingElement || document.documentElement;
                if (!el) return JSON.stringify({ atTop: true, reason: 'no_scroller' });
                var before = el.scrollTop || 0;
                var viewport = el.clientHeight || window.innerHeight || 600;
                var step = Math.max(200, Math.round(viewport * 0.85));
                el.scrollTop = Math.max(0, before - step);
                if (el === document.scrollingElement || el === document.documentElement) {
                  try { window.scrollBy(0, -step); } catch (_) {}
                }
                var after = el.scrollTop || 0;
                return JSON.stringify({ atTop: after <= 2, top: after, moved: before - after });
              } catch (e) {
                return JSON.stringify({ atTop: true, reason: String(e) });
              }
            })()
        """.trimIndent()

        /**
         * r219: whatever the user has selected in the page right now, or an empty string.
         *
         * Returns the string itself, not `JSON.stringify` of it. `evaluateJavascript` already JSON-encodes the
         * result, so a stringified string would come back double-encoded and one unwrap would leave the quotes
         * inside the question.
         */
        private val SELECTED_TEXT_SCRIPT = """
            (function() {
              try {
                var sel = window.getSelection ? window.getSelection() : null;
                if (!sel) return '';
                return String(sel.toString() || '').trim();
              } catch (e) {
                return '';
              }
            })()
        """.trimIndent()

        /** One transient-error notice per tab per five minutes; the bridge already debounces. */
        private const val TRANSIENT_NOTICE_INTERVAL_MS = 5 * 60_000L

        /** Upper bound on the handoff brief copied into the persisted session snapshot. */
        private const val MAX_PERSISTED_BRIEF_CHARS = 20_000

        /**
         * Ceiling for one extraction. The hydration sweep is allowed 155 s, so this is that plus
         * parsing and the chunked write. A short conversation still returns on the fast path.
         */
        private const val EXTRACTION_TIMEOUT_MS = 180_000L
        private const val ENDPOINT_ONLY_UNAVAILABLE_MESSAGE =
            "This provider has no instant endpoint. Transcript Capture is set to \"Instant " +
                "provider endpoint\", which only ChatGPT, Claude and DeepSeek support. Switch it " +
                "to \"Manual scrolling\" in Settings to capture this chat, or open one of those " +
                "providers. Nothing was saved."

        private const val EXTRACTION_TIMEOUT_MESSAGE =
            "The chat history did not finish loading within 3 minutes. Scroll to the top of the " +
                "conversation and try again, or press Save Now to keep what is already loaded."


        private const val DEFAULT_USER_AGENT_EXCEPTIONS_JSON =
            "{\n  \"version\": 1,\n  \"enabled\": true,\n  \"exceptions\": []\n}\n"

        fun sortTopicsStable(topics: List<TopicWorkspaceUiState>): List<TopicWorkspaceUiState> {
            return topics.sortedWith(
                compareBy<TopicWorkspaceUiState>(
                    { parseTopicSortOrder(it.topicId) },
                    { it.topicId }
                )
            )
        }

        private fun parseTopicSortOrder(topicId: String): Long {
            if (topicId == "topic-a") return 0L
            if (topicId.startsWith("topic-")) {
                topicId.removePrefix("topic-").toLongOrNull()?.let { return it }
            }
            return Long.MAX_VALUE
        }
    }

    override fun onAudioPermissionRequested(request: PermissionRequest) {
        val app = getApplication<Application>()
        val granted = ContextCompat.checkSelfPermission(
            app,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
            _snackbarEvents.tryEmit("Microphone enabled for AI voice mode")
        } else {
            pendingAudioPermissionRequest?.deny()
            pendingAudioPermissionRequest = request
            launchAudioPermissionPrompt?.invoke()
        }
    }

    override fun onFileDownloaded(fileName: String) {
        _snackbarEvents.tryEmit("Saved download to Downloads/$fileName")
    }

    override fun onMainFrameError(
        tabId: String,
        failingUrl: String,
        errorCode: Int,
        description: String
    ) {
        _uiState.update { state ->
            val current = state.tabs[tabId] ?: return@update state
            state.copy(
                tabs = state.tabs + (tabId to current.copy(
                    isLoading = false,
                    connectionError = WebViewErrorState(
                        failingUrl = failingUrl,
                        errorCode = errorCode,
                        description = description
                    )
                ))
            )
        }
    }

    override fun onMainFrameRecovered(tabId: String) {
        _uiState.update { state ->
            val current = state.tabs[tabId] ?: return@update state
            if (current.connectionError == null) return@update state
            state.copy(tabs = state.tabs + (tabId to current.copy(connectionError = null)))
        }
    }

    override fun onShowFileChooser(
        tabId: String,
        filePathCallback: ValueCallback<Array<Uri>>?,
        fileChooserParams: WebChromeClient.FileChooserParams?
    ): Boolean {
        val acceptsMarkdown = HandoffInjector.isFileChooserCompatibleWithMarkdown(
            fileChooserParams?.acceptTypes
        )
        val pendingPath = pendingMarkdownFilePath.takeIf { pendingMarkdownFileTabId == tabId }
        val summarizerMdUri = pendingPath?.let { getShareableRawMdUri(it) }
        if (acceptsMarkdown && summarizerMdUri != null && filePathCallback != null) {
            filePathCallback.onReceiveValue(arrayOf(summarizerMdUri))
            pendingMarkdownFilePath = null
            pendingMarkdownFileTabId = null
            _uiState.update { it.copy(autoAttachRawMdOnFileChooser = false) }
            return true
        }
        val banner = _uiState.value.activeHandoffBanner
        val shareableUri = banner?.let { getShareableRawMdUri(it.event.rawTranscriptPath) }
        if (banner != null && banner.targetTabId == tabId && acceptsMarkdown && shareableUri != null && filePathCallback != null) {
            if (_uiState.value.autoAttachRawMdOnFileChooser) {
                _uiState.update { it.copy(autoAttachRawMdOnFileChooser = false) }
                filePathCallback.onReceiveValue(arrayOf(shareableUri))
                _snackbarEvents.tryEmit("Auto-attached ${banner.rawFileName} via FileProvider")
                return true
            }
            heldFilePathCallback?.onReceiveValue(null)
            heldFilePathCallback = filePathCallback
            heldFileChooserParams = fileChooserParams
            _uiState.update { it.copy(hasPendingFileChooserPrompt = true) }
            return true
        }
        return launchSystemFileChooser?.invoke(filePathCallback, fileChooserParams) ?: false
    }

    override fun onOpenOAuthPopup(popupWebView: WebView) {
        _popupWebView.value = popupWebView
    }

    override fun onCloseOAuthPopup(popupWebView: WebView) {
        if (_popupWebView.value == popupWebView) {
            dismissPopupWebView()
        }
    }

    override fun onCleared() {
        persistSessionJob?.cancel()
        activeInjectionJob?.cancel()
        activeOperationJob?.cancel()
        compressionService.cancelActiveRequests()
        pendingMarkdownFilePath = null
        pendingMarkdownFileTabId = null
        heldFilePathCallback?.onReceiveValue(null)
        pendingAudioPermissionRequest?.deny()
        webViewPool.destroyAll()
        dismissPopupWebView()
        super.onCleared()
    }
}
