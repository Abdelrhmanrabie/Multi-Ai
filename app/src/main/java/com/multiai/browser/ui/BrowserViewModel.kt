package com.multiai.browser.ui

import android.Manifest
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.multiai.browser.data.compare.AnswerWait
import com.multiai.browser.data.compare.SecondOpinion
import com.multiai.browser.data.catalog.ProviderCatalog
import com.multiai.browser.data.catalog.ProviderCatalogRepository
import com.multiai.browser.data.catalog.ProviderDrawer
import com.multiai.browser.data.catalog.ProviderFilter
import com.multiai.browser.data.catalog.ProviderDrawerModel
import com.multiai.browser.data.catalog.ProviderManageModel
import com.multiai.browser.data.catalog.ProviderManagement
import com.multiai.browser.data.catalog.ProviderOpenTarget
import com.multiai.browser.data.catalog.ProviderSessionRestore
import com.multiai.browser.data.catalog.ProviderTabSignal
import com.multiai.browser.data.export.TranscriptExporter
import com.multiai.browser.data.export.pdf.PdfBlocks
import com.multiai.browser.data.export.pdf.PdfLayout
import com.multiai.browser.data.export.pdf.TranscriptPdfWriter
import com.multiai.browser.data.export.image.ImageRenderLoop
import com.multiai.browser.data.export.image.TranscriptImageRenderer
import com.multiai.browser.data.local.BrowserDatabase
import com.multiai.browser.data.local.ChatTranscriptEntity
import com.multiai.browser.data.local.SavedTranscriptDeletion
import com.multiai.browser.data.local.TranscriptSelection
import com.multiai.browser.data.local.TopicEntity
import com.multiai.browser.data.settings.CompressionSettings
import com.multiai.browser.data.settings.HealedSelectors
import com.multiai.browser.data.settings.SettingsBackup
import com.multiai.browser.data.settings.SettingsBackupCodec
import com.multiai.browser.data.settings.SettingsBackupResult
import com.multiai.browser.data.settings.SettingsGroupPreferences
import com.multiai.browser.data.settings.DisplayPreferences
import com.multiai.browser.data.settings.DisplaySettings
import com.multiai.browser.data.settings.ApiProfile
import com.multiai.browser.data.settings.CaptureIntent
import com.multiai.browser.data.settings.CaptureIntentRules
import com.multiai.browser.data.MemoryService
import com.multiai.browser.data.MemoryStore
import com.multiai.browser.data.local.MemoryEntity
import com.multiai.browser.data.settings.CompressionSettingsRepository
import com.multiai.browser.data.settings.PersistedSessionState
import com.multiai.browser.data.settings.PersistedTabSlot
import com.multiai.browser.data.settings.ProviderPreferences
import com.multiai.browser.data.settings.SessionStateRepository
import com.multiai.browser.model.ActiveHandoffBannerState
import com.multiai.browser.data.catalog.ProviderEntry
import com.multiai.browser.model.BrowserUiState
import com.multiai.browser.model.BulkExportSelectionState
import com.multiai.browser.model.COOLDOWN_FIVE_HOURS_MS
import com.multiai.browser.notify.ReplyNotifier
import com.multiai.browser.model.HandoffReadyEvent
import com.multiai.browser.model.LongChatThresholdAlertState
import com.multiai.browser.model.NavigationLayoutMode
import com.multiai.browser.model.PendingHandoffTransfer
import com.multiai.browser.model.QuickSummaryDialogState
import com.multiai.browser.model.QuotaAlertState
import com.multiai.browser.model.SummarizationErrorState
import com.multiai.browser.model.TabUiState
import com.multiai.browser.model.TopicWorkspaceUiState
import com.multiai.browser.model.WebViewErrorState
import com.multiai.browser.scraper.AnswerClipboardCapture
import com.multiai.browser.scraper.CompressionService
import com.multiai.browser.scraper.DataLayerBudget
import com.multiai.browser.scraper.ConnectionTestResult
import com.multiai.browser.scraper.DiagnosticRecorder
import com.multiai.browser.scraper.ExtractedTranscript
import com.multiai.browser.scraper.SelectorHealing
import com.multiai.browser.scraper.SelectorTier
import com.multiai.browser.scraper.AttachMethod
import com.multiai.browser.scraper.AttachmentRotation
import com.multiai.browser.scraper.AttachmentRotationState
import com.multiai.browser.scraper.AttachmentScripts
import com.multiai.browser.scraper.HandoffInjector
import com.multiai.browser.scraper.KimiAuth
import com.multiai.browser.scraper.InMemoryToolPermissionStore
import com.multiai.browser.scraper.McpClient
import com.multiai.browser.scraper.McpInstallPlan
import com.multiai.browser.scraper.McpMarketCatalog
import com.multiai.browser.scraper.McpMarketInstall
import com.multiai.browser.scraper.McpServerConfig
import com.multiai.browser.scraper.McpTools
import com.multiai.browser.scraper.McpTransportKind
import com.multiai.browser.scraper.ModelDiscovery
import com.multiai.browser.scraper.InPageAbandonReason
import com.multiai.browser.scraper.InPageToolWatcher
import com.multiai.browser.scraper.InPageTools
import com.multiai.browser.scraper.BingWebSearchTransport
import com.multiai.browser.scraper.ToolExecutor
import com.multiai.browser.scraper.WebSearchTool
import com.multiai.browser.scraper.InPageWatchOutcome
import com.multiai.browser.scraper.PageAddress
import com.multiai.browser.scraper.PageContext
import com.multiai.browser.scraper.PageContextSource
import com.multiai.browser.scraper.PageContextTool
import com.multiai.browser.scraper.PageDataLayer
import com.multiai.browser.scraper.HydrationBudget
import com.multiai.browser.scraper.TranscriptCompleteness
import com.multiai.browser.scraper.ContextProbe
import com.multiai.browser.data.export.ExportHistoryLog
import com.multiai.browser.data.export.AttachmentLog
import com.multiai.browser.data.export.AttachmentSidecar
import com.multiai.browser.data.export.AttachmentRecord
import com.multiai.browser.data.export.ConversationSave
import com.multiai.browser.data.export.SavedConversationRow
import com.multiai.browser.data.export.ExportRecord
import com.multiai.browser.data.export.ExportState
import com.multiai.browser.data.export.ExportHistoryStore
import com.multiai.browser.scraper.PendingToolApproval
import com.multiai.browser.scraper.ScraperConfigRepository
import com.multiai.browser.scraper.SupportedModelsResult
import com.multiai.browser.scraper.ToolApprovalDecision
import com.multiai.browser.scraper.ToolApprovalGate
import com.multiai.browser.scraper.ToolApprovalQueue
import com.multiai.browser.scraper.ToolPermissionStore
import com.multiai.browser.scraper.ToolRegistry
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.UserAgentExceptionsRepository
import com.multiai.browser.scraper.WebTabSummarizerDelegate
import com.multiai.browser.scraper.ChunkedTranscriptBridge
import com.multiai.browser.webview.TabSiteDataClearResult
import com.multiai.browser.webview.WebViewEventListener
import com.multiai.browser.webview.ComposerSubmit
import com.multiai.browser.webview.DesktopViewport
import com.multiai.browser.webview.WebViewPool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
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
import com.multiai.browser.data.compare.ArenaOutcome
import com.multiai.browser.data.compare.ArenaStatsCodec
import com.multiai.browser.data.compare.ArenaStatsStore
import com.multiai.browser.data.compare.CompareHistoryStore
import com.multiai.browser.data.compare.ProviderArenaStanding
import com.multiai.browser.data.compare.SavedCompareRecord
import com.multiai.browser.data.export.MultiFormatExporter
import com.multiai.browser.data.settings.AppLanguage
import com.multiai.browser.data.settings.ConversationBookmark
import com.multiai.browser.data.settings.ConversationBookmarkStore
import com.multiai.browser.data.settings.PromptQueueCodec
import com.multiai.browser.data.settings.PromptQueueStore
import com.multiai.browser.data.settings.SystemPersona
import com.multiai.browser.data.settings.UrlPrivacyCleaner
import com.multiai.browser.data.settings.WorkspaceDataBackupCodec
import com.multiai.browser.data.settings.WorkspaceDataSnapshot
import com.multiai.browser.data.settings.SystemPersonaStore
import com.multiai.browser.data.settings.SystemPersonas
import com.multiai.browser.scraper.LivePageOutline
import org.json.JSONObject
import java.io.File

enum class PendingFileChooserAction {
    ATTACH_RAW_MD,
    CHOOSE_OTHER_FILE,
    CANCEL
}

class BrowserViewModel(application: Application) :
    AndroidViewModel(application),
    WebViewEventListener,
    WebTabSummarizerDelegate {

    /**
     * r261: the provider catalog, read once at construction and before the first state exists - because the first
     * state IS the catalog's first-run tabs. A 6 KB asset read, the same kind of synchronous read this class
     * already does for preferences. Null only if the asset is missing from the build.
     */
    private val providerCatalogRepository = ProviderCatalogRepository(application.applicationContext)

    /**
     * r356: the bundled catalogue, kept apart from the one in use. It is what "which providers exist" means, and
     * the merged list below is always derived from it - so clearing a remote catalogue cannot leave a trace.
     */
    private val shippedProviderCatalog: ProviderCatalog? =
        runCatching { providerCatalogRepository.catalog() }.getOrNull()

    /**
     * r356: the catalogue the app actually shows - the bundled one plus any provider a remote catalogue added.
     * A `var` rather than a `val` because it is rebuilt when the scraper table changes; every reader below
     * (`providerEntries`, the drawer, the manage screen, `openProvider`) already reads this one field, which is
     * what makes the drawer and the scraper agree by construction instead of by two lists being kept in step.
     */
    @Volatile
    private var providerCatalog: ProviderCatalog? = shippedProviderCatalog

    private val _uiState = MutableStateFlow(BrowserUiState.initial(providerCatalog))
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    private val _popupWebView = MutableStateFlow<WebView?>(null)
    val popupWebView: StateFlow<WebView?> = _popupWebView.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 6)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    /**
     * r377: the sentence the capture screen keeps after a save that lost pages, or null.
     *
     * Held here rather than in the screen so a rotation, or leaving the screen and coming back while the app is
     * alive, keeps it. It is state, not a snackbar: a snackbar is gone in seconds and cannot be read again.
     */
    private val _captureNotice = MutableStateFlow<CaptureNotice?>(null)
    val captureNotice: StateFlow<CaptureNotice?> = _captureNotice.asStateFlow()

    /** r377: the person has read the notice; it keeps its sentence and stops being drawn. */
    fun dismissCaptureNotice() {
        _captureNotice.value = _captureNotice.value?.dismiss()
    }

    /**
     * r377: after a save, the screen says what the file says, or nothing.
     *
     * The sentence is the transcript's own [com.multiai.browser.scraper.ExtractedTranscript.partialNote], which is the
     * string written into the file's header, so the two cannot disagree. A complete capture has no note and this
     * clears whatever the last save left behind.
     */
    private fun rememberCaptureShortfall(transcript: ExtractedTranscript) {
        _captureNotice.value = CaptureNotice.afterSave(transcript)
    }

    var launchSystemFileChooser: ((ValueCallback<Array<Uri>>?, WebChromeClient.FileChooserParams?) -> Boolean)? = null
    var launchAudioPermissionPrompt: (() -> Unit)? = null

    /**
     * r390: the notification permission is asked for when the app is about to post its first notice, not on the
     * first launch. Before this it was requested before the person had done anything, with no explanation, which
     * is a prompt people decline out of reflex - and a declined prompt cannot be asked again.
     */
    var launchNotificationPermissionPrompt: (() -> Unit)? = null
    var launchCreateMarkdownDocument: ((suggestedFileName: String, markdownContent: String) -> Unit)? = null

    /**
     * r293: the picker export that has been handed over and not yet answered.
     *
     * Built at handover, when the file name and the bytes are known, and written only when the picker's own
     * callback reports back - so a cancelled picker records nothing, because nothing left the app.
     */
    private var pendingPickerRecord: ExportRecord? = null

    /**
     * r295: the conversations the selection sheet is showing, kept as the exact list the archive is built
     * from. Held here rather than in the UI state because it carries every stored conversation's Markdown,
     * and the sheet only needs the rows.
     */
    private var bulkExportCandidates: List<com.multiai.browser.data.export.BulkExportItem> = emptyList()

    /**
     * r300: what the app attached in each tab, as the rotation reported it.
     *
     * Written only by [attachMarkdownWithRotation], which is the one place that knows whether the page ever
     * showed the file's name. A tab with no entry has no record at all - which the document and the manifest
     * state as "not recorded", never as "no files".
     */
    private val attachmentLogs = mutableMapOf<String, AttachmentLog>()

    private fun attachmentLogFor(tabId: String): AttachmentLog = attachmentLogs[tabId] ?: AttachmentLog.NOT_RECORDED

    /**
     * r302: the saved conversation this tab last wrote, so a record can be written beside it.
     *
     * r309: it holds the row, not its path. Both record writers take a [SavedConversationRow], so a tab can
     * only append to a conversation that was stored, and the delete path clears the entry by its path.
     */
    private val transcriptPathsByTab = mutableMapOf<String, SavedConversationRow>()

    /**
     * r306: the merge path's log. Both sources are read, every record is kept, and turn numbers are dropped
     * because the merge renumbers them; a source that had no log contributes nothing rather than a claim.
     *
     * r309: the merged conversation's row is the argument, so a merge whose row was never stored writes no
     * record.
     */
    private fun writeMergedAttachmentSidecar(
        row: SavedConversationRow,
        first: ChatTranscriptEntity,
        second: ChatTranscriptEntity
    ) {
        val merged = AttachmentSidecar.merge(listOf(first.transcriptFilePath, second.transcriptFilePath))
        if (!merged.recorded) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { AttachmentSidecar.write(row, merged) }
        }
    }

    /**
     * r302: writes the tab's log beside the saved conversation.
     *
     * Called when a conversation is saved and, through [recordAttachment], when a file is recorded after the
     * save. A tab with no record writes nothing, and a write that fails leaves the capture untouched: the
     * sidecar is a record of the conversation, never a condition of keeping it.
     *
     * r309: the row is the argument. There is no path overload, so nothing can write a record for a
     * conversation that was not stored.
     */
    private fun persistAttachmentSidecar(tabId: String, row: SavedConversationRow) {
        transcriptPathsByTab[tabId] = row
        val log = attachmentLogs[tabId] ?: return
        if (!log.recorded) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { AttachmentSidecar.write(row, log) }
        }
    }

    private fun recordAttachment(tabId: String, record: AttachmentRecord) {
        val existing = attachmentLogs[tabId]?.records.orEmpty()
        attachmentLogs[tabId] = AttachmentLog.of(existing + record)
        // r302: if this tab's conversation is already on disk, the record goes beside it now; otherwise it
        // goes when the conversation is next saved.
        transcriptPathsByTab[tabId]?.let { row ->
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { AttachmentSidecar.append(row, record) }
            }
        }
        DiagnosticRecorder.logSync(
            "ATTACH_RECORD",
            record.providerLabel + ": " + record.fileName + (if (record.attached) " attached" else " did not land")
        )
    }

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
    /**
     * What the app has learned about each provider by being refused by it (r158).
     */
    private val providerCooldowns = com.multiai.browser.data.settings.ProviderCooldowns(
        java.io.File(application.filesDir, "provider-cooldowns.tsv")
    )

    // ── r260: the provider drawer ────────────────────────────────────────────
    /** Favourites and the recent list: two short id lists in their own preferences file. */
    private val providerPreferences = ProviderPreferences(application.applicationContext)
    /**
     * r277: the selectors this app learned from pages only the structural fallback could read. Kept per provider,
     * written after a capture, and only ever a candidate: see [SelectorHealing].
     */
    private val healedSelectors = HealedSelectors(application.applicationContext)
    // r274: the two display settings. Read once here, applied to the pool, and written back on change.
    private val displayPreferences = DisplayPreferences(application.applicationContext)
    private val _displaySettings = MutableStateFlow(displayPreferences.load())
    val displaySettings: StateFlow<DisplaySettings> = _displaySettings.asStateFlow()

    private val _providerDrawer = MutableStateFlow<ProviderDrawerModel?>(null)

    /**
     * What the drawer draws. Null only when the catalog could not be read: since r261 the catalog is read in the
     * constructor, so the drawer has content from the first frame that has a provider list at all.
     */
    val providerDrawer: StateFlow<ProviderDrawerModel?> = _providerDrawer.asStateFlow()

    /** r261: every provider in the catalog, in catalog order. Empty only when the asset could not be read. */
    val providerEntries: List<ProviderEntry>
        get() = providerCatalog?.entries.orEmpty()

    private val _providerQuery = MutableStateFlow("")
    val providerQuery: StateFlow<String> = _providerQuery.asStateFlow()

    // r271: their four filter dimensions. In memory, not in the prefs file: see the round's report for why
    // this one is a stated deviation from their app, which stores the selection.
    private val _providerFilter = MutableStateFlow(ProviderFilter())
    val providerFilter: StateFlow<ProviderFilter> = _providerFilter.asStateFlow()

    // r273: the manage screen reads the whole catalogue plus the two stored lists, and the shell opens it from
    // Settings. Both are view state, not session state: a relaunch comes back on the browser, not in a form.
    private val _providerManage = MutableStateFlow<ProviderManageModel?>(null)
    val providerManage: StateFlow<ProviderManageModel?> = _providerManage.asStateFlow()
    private val _isProviderManageOpen = MutableStateFlow(false)
    val isProviderManageOpen: StateFlow<Boolean> = _isProviderManageOpen.asStateFlow()

    private var providerFavourites: Set<String> = emptySet()
    // r269: their two lists. Enabled empty means every entry; order empty means catalog order.
    private var providerEnabled: Set<String> = emptySet()
    private var providerServiceOrder: List<String> = emptyList()
    private var providerNowMs: Long = 0L

    init {
        providerFavourites = providerPreferences.favourites()
        providerEnabled = providerPreferences.enabledIds()
        providerServiceOrder = providerPreferences.serviceOrder()
        providerNowMs = System.currentTimeMillis()
        if (providerCatalog == null) {
            // A catalog that cannot be read is a build mistake: no providers, no first-run tabs, nothing for the
            // drawer to list. Said out loud rather than papered over with a second hard-coded provider list.
            _snackbarEvents.tryEmit("The provider list could not be read from this build.")
        } else {
            rebuildProviderDrawer()
        }
        // The dot is the only part of the drawer that changes while the drawer is shut, so it is the only thing
        // worth recomputing: the signals are compared first, and an unrelated state change (a progress tick, a
        // snackbar) does not rebuild the list.
        _uiState
            .map { state -> providerSignalsOf(state.tabs) }
            .distinctUntilChanged()
            .onEach { rebuildProviderDrawer() }
            .launchIn(viewModelScope)
    }

    /**
     * R04b: the one tool this build ships, the policy that decides when it may run, and the sheet it asks
     * through.
     *
     * The registry holds exactly one read-only tool. Nothing here can click, type, navigate or download:
     * [PageContextTool] has one source that returns two strings, so it cannot express an action at all.
     */
    private val pageContextSource = PageContextSource {
        val tab = _uiState.value.activeTab
        if (tab.currentUrl.isBlank()) {
            null
        } else {
            PageContext(
                url = tab.currentUrl,
                title = tab.title,
                // R06c: the origin only, unless the user turned the full address on. A chat's address
                // identifies the conversation, and this result goes to a provider that never saw it.
                includeFullUrl = settingsRepository.getCurrent().inPageToolFullUrlEnabled
            )
        }
    }
    private val pageContextTool = PageContextTool(pageContextSource)

    /**
     * R07: the second in-page tool, and the only one that reaches the network.
     *
     * No key, no account: one unauthenticated GET to a server-rendered result page. Its own client with short
     * timeouts, because a search that hangs is worse than a search that fails - the watch is waiting on it.
     */
    private val webSearchClient: okhttp3.OkHttpClient = okhttp3.OkHttpClient.Builder()
        .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    private val webSearchTool = WebSearchTool(BingWebSearchTransport(webSearchClient))

    /**
     * R06: the text the app types into a provider's page, with the in-page tool protocol in front of it when
     * the switch is on.
     *
     * With the switch off this returns [text] itself, so the composer gets exactly the bytes it got before
     * this round. With it on the preamble goes in front, in the composer, unsent: every handoff this is used
     * on stops there and waits for the user to press Send, so the words the app is putting in front of the
     * model are on screen before the model sees them.
     *
     * It is deliberately not used on the summariser turn or the fan-out: both click Send themselves, and a
     * preamble nobody read before it went is exactly what this round must not ship.
     */
    private fun withInPageTools(text: String, tools: List<ToolExecutor>): String = InPageTools.composeOutgoing(
        text = text,
        enabled = settingsRepository.getCurrent().inPageToolsEnabled,
        tools = tools.map { it.definition }
    )

    /**
     * R06b: the watch that makes the switch real, and the only one that may be running.
     *
     * A handoff returns as soon as the text is in the box, so the watch is a job of its own rather than a
     * continuation of that call. There is at most one: a second handoff bumps [inPageToolWatchToken], which
     * both cancels the old job and makes its next tick return [InPageAbandonReason.CANCELLED] even if the
     * cancellation lands between two awaits.
     */
    private var inPageToolWatchJob: Job? = null

    @Volatile
    private var inPageToolWatchToken: Int = 0

    private fun cancelInPageToolWatch() {
        inPageToolWatchToken++
        inPageToolWatchJob?.cancel()
        inPageToolWatchJob = null
    }

    /** The assistant turns on a tab, or null when the page could not be read at all this tick. */
    private suspend fun readAssistantBubblesForWatch(
        tabId: String,
        profile: com.multiai.browser.scraper.ScraperProfile
    ): List<String>? {
        val raw = webViewPool.evaluateJavascriptAsync(
            tabId,
            CompressionService.buildDirectAssistantBubbleReaderScript(profile)
        ) ?: return null
        return CompressionService.parseDirectAssistantBubblesResult(raw).bubbles
    }

    private fun startInPageToolWatch(
        targetTabId: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        label: String,
        baseline: List<String>,
        tools: List<ToolExecutor>,
        sourceTabId: String,
        targetOriginAtStart: String,
        sourceUrlAtStart: String
    ) {
        cancelInPageToolWatch()
        val token = inPageToolWatchToken
        inPageToolWatchJob = viewModelScope.launch {
            val outcome = InPageToolWatcher(tools = tools).watch(
                baseline = baseline,
                readBubbles = { readAssistantBubblesForWatch(targetTabId, profile) },
                typeMessage = { message ->
                    // Types into the composer and stops there, the same way the brief was typed. The user
                    // presses Send; the app never does.
                runCatching { injectSummarizerPrompt(targetTabId, profile, message, label) }
                    .onFailure { err ->
                        // r256: when the guard stopped this, its sentence is the useful part; the watcher's
                        // generic "could not be typed" line is not. Shown here because the watcher's lambda
                        // is a Boolean and cannot carry a reason.
                        val sentence = err.message
                        if (sentence != null) _snackbarEvents.tryEmit(label + ": " + sentence)
                    }
                    .isSuccess
                },
                isCancelled = {
                    inPageToolWatchToken != token ||
                        !_uiState.value.tabs.containsKey(targetTabId) ||
                        !_uiState.value.tabs.containsKey(sourceTabId)
                },
                // R06c: a result must not land in a conversation the user did not agree to. The target is
                // watched by origin and the source by exact address; a provider account switch that keeps both
                // the site and the conversation is not observable from here, and that limit is stated in the
                // report rather than papered over.
                pageChanged = {
                    PageAddress.originOf(_uiState.value.tabs[targetTabId]?.currentUrl.orEmpty()) !=
                        targetOriginAtStart ||
                        _uiState.value.tabs[sourceTabId]?.currentUrl.orEmpty() != sourceUrlAtStart
                }
            )
            val sentence = when (outcome) {
                is InPageWatchOutcome.Stopped -> outcome.sentence
                // A cancelled watch is not news: the user did the cancelling.
                is InPageWatchOutcome.Abandoned ->
                    if (outcome.reason == InPageAbandonReason.CANCELLED) "" else outcome.sentence
            }
            if (sentence.isNotEmpty()) {
                _snackbarEvents.tryEmit(label + ": " + sentence)
            }
        }
    }

    /**
     * R05: the connected MCP server, if any, and its tools as executors.
     *
     * The registry is rebuilt per request from these two, so a server connected after the service was
     * constructed is still declared and still gated. Nothing here is created until the user connects.
     */
    private val mcpHttpClient: okhttp3.OkHttpClient = okhttp3.OkHttpClient.Builder()
        .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(90, java.util.concurrent.TimeUnit.SECONDS)
        .build()
    @Volatile
    private var mcpClient: McpClient? = null
    @Volatile
    private var mcpRegistry: ToolRegistry = ToolRegistry.EMPTY
    private val toolRegistryProvider: () -> ToolRegistry = {
        ToolRegistry.EMPTY.with(pageContextTool).plus(mcpRegistry)
    }
    private val toolApprovals = ToolApprovalQueue()
    private val toolPermissions: ToolPermissionStore = InMemoryToolPermissionStore()
    @Volatile
    private var pendingToolDecision: kotlinx.coroutines.CompletableDeferred<ToolApprovalDecision>? = null

    /**
     * The sheet as a suspension point.
     *
     * Reference: OmniAndroid `ui/chat/ChatTurnEngine.kt:151` `approve: suspend (ToolCall, String) -> Boolean`
     * — the request waits here until the user answers. The provider and tab labels are added because the same
     * provider can be open in two tabs, and a sheet that says only "Claude" does not say which conversation
     * asked for the page.
     */
    private val toolApprovalGate = ToolApprovalGate { pending ->
        val enriched = pending.copy(
            providerLabel = CompressionService.externalApiLabel(pending.providerBaseUrl),
            tabLabel = _uiState.value.activeTab.customLabel
        )
        val decision = kotlinx.coroutines.CompletableDeferred<ToolApprovalDecision>()
        pendingToolDecision = decision
        _uiState.update { it.copy(pendingToolApproval = enriched) }
        try {
            decision.await()
        } finally {
            pendingToolDecision = null
            _uiState.update { it.copy(pendingToolApproval = null) }
        }
    }

    private val compressionService = CompressionService(
        onProviderRefused = { baseUrl, status, retryAfterMs ->
            providerCooldowns.record(baseUrl, status, retryAfterMs)
        },
        onProviderAnswered = { baseUrl -> providerCooldowns.recordSuccess(baseUrl) },
        providerCooldowns = providerCooldowns,
        // R04b: the registry holds one read-only tool; the switch in settings decides whether a request
        // declares it, so with the switch off the body is exactly what R04a sent.
        toolsProvider = toolRegistryProvider,
        permissionStore = toolPermissions,
        approvalGate = toolApprovalGate,
        // R08: memories ride in the system prompt of a request the user already triggered. The lambda reads
        // the service lazily because it is built after this constructor call, and it runs only per request.
        memoryContextProvider = { query -> memoryService.contextFor(query) },
        onToolCallPending = { pending, _ ->
            // The only outcome a tool call can have here: a record. The visible line is not emitted from
            // here on purpose — it travels as the exception message, so the existing failure surface shows
            // it exactly once instead of twice.
            toolApprovals.record(pending)
        }
    )
    private val database = BrowserDatabase.getInstance(application)
    private val memoryDao = database.memoryDao()

    /**
     * R08: the memory rules, over the Room table. Local only: nothing leaves the device except as the block
     * that goes into a request the user triggered, and every row can be read and deleted from Settings.
     */
    private val memoryService = MemoryService(
        store = object : MemoryStore {
            override suspend fun insert(memory: MemoryEntity): Long = memoryDao.insert(memory)
            override suspend fun all(): List<MemoryEntity> = memoryDao.all()
            override suspend fun count(): Int = memoryDao.count()
            override suspend fun deleteById(id: Long) = memoryDao.deleteById(id)
            override suspend fun deleteAll() = memoryDao.deleteAll()
        }
    )
    private val transcriptDao = database.chatTranscriptDao()
    private val topicDao = database.topicDao()
    private val transcriptExporter = TranscriptExporter(application.applicationContext)
    /**
     * Receives turns from the manual-capture script and appends each one to the transcript file as
     * it is captured, so an eviction costs the turn in flight and nothing else.
     */
    private val transcriptStreamBridge = com.multiai.browser.scraper.TranscriptStreamBridge()

    /**
     * r240: the capture remembers the press that started it. The rules that turn that press into a
     * destination live in data/settings/CaptureIntentRules.kt, where they are tested without a screen.
     */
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
        /** What the press that started this capture asked for; the Save control continues it. */
        val intent: CaptureIntent,
        val profile: com.multiai.browser.scraper.ScraperProfile,
        /** The generation the renderer resolved, when the page reported one. */
        val matchedSelectorVersion: String? = null,
        /** r315: which mode started this capture, so the finished file can say so. */
        val captureMode: String = com.multiai.browser.scraper.CaptureRoute.MODE_MANUAL_SCROLL
    )

    private var manualCaptureSession: ManualCaptureSession? = null
    private var manualCapturePollJob: Job? = null
    val webViewPool = WebViewPool(
        appContext = application.applicationContext,
        scraperConfigRepository = scraperConfigRepository,
        transcriptExporter = transcriptExporter,
        listener = this,
        userAgentExceptions = userAgentExceptionsRepository
    ).also { pool ->
        // r274: the reading size and the keep-alive cap are applied the moment the pool exists, before the first
        // tab is created, so a page never opens at the wrong size and then jumps. They were in the init block
        // first, which does not compile: a property declared below the init block cannot be read from it.
        pool.setTextZoomPercent(_displaySettings.value.textZoomPercent)
        pool.setMaxActiveWebViews(_displaySettings.value.maxActiveWebViews)
    }

    /**
     * r169: the sites dark mode must not touch, and the store behind them. Assigned here rather than inside the
     * pool so the pool keeps knowing nothing about preferences.
     */
    private val darkSiteOverrides = com.multiai.browser.webview.DarkSiteOverrides(
        com.multiai.browser.data.settings.DarkSitePreferences(application)
    ).also { overrides -> webViewPool.darkSiteOverrides = overrides }

    /**
     * r350: the stylesheet and script a person attached to a host, and the store behind them.
     *
     * The list starts as whatever is stored and ships empty: a host with no entry is a page the app does not
     * touch. The provider the pool calls on `onPageFinished` reads this state, so turning an entry off takes
     * effect on the next page load and turning it on does the same.
     */
    private val siteScriptStore =
        com.multiai.browser.data.settings.SiteScriptStore(application.applicationContext)
    private val _siteScripts = MutableStateFlow(siteScriptStore.load())
    val siteScripts: StateFlow<List<com.multiai.browser.data.settings.SiteScript>> = _siteScripts.asStateFlow()

    init {
        webViewPool.siteScriptProvider = { url ->
            com.multiai.browser.data.settings.SiteScriptMatch.entryFor(_siteScripts.value, url)
        }
    }

    /** r350: store the entries and re-read them, so the next page load uses what the screen just saved. */
    fun saveSiteScripts(entries: List<com.multiai.browser.data.settings.SiteScript>) {
        siteScriptStore.save(entries)
        _siteScripts.value = entries
    }

    /**
     * r351: the saved prompts, and the store behind them. Empty is the shipped state.
     */
    private val promptLibraryStore =
        com.multiai.browser.data.settings.PromptLibraryStore(application.applicationContext)
    private val _savedPrompts = MutableStateFlow(promptLibraryStore.load())
    val savedPrompts: StateFlow<List<com.multiai.browser.data.settings.SavedPrompt>> =
        _savedPrompts.asStateFlow()

    fun saveSavedPrompts(prompts: List<com.multiai.browser.data.settings.SavedPrompt>) {
        promptLibraryStore.save(prompts)
        _savedPrompts.value = prompts
    }

    /**
     * r352: the remote provider catalogue.
     *
     * The cache is read at startup and applied to the selector repository: one local read, no network. A fetch
     * happens only when the person asks for one, so opening the app sends nothing anywhere. What a remote file
     * can and cannot change is [com.multiai.browser.scraper.RemoteCatalogue]'s rule, and the settings screen
     * repeats it in one sentence.
     */
    private val remoteCatalogueCache =
        com.multiai.browser.scraper.RemoteCataloguePrefsCache(application.applicationContext)
    private val remoteCatalogueRefresher = com.multiai.browser.scraper.RemoteCatalogueRefresher(
        source = com.multiai.browser.scraper.HttpRemoteCatalogueSource(),
        cache = remoteCatalogueCache,
        shipped = { scraperConfigRepository.loadConfig() }
    )
    private val _catalogueUrl = MutableStateFlow(remoteCatalogueCache.load()?.sourceUrl.orEmpty())
    val catalogueUrl: StateFlow<String> = _catalogueUrl.asStateFlow()
    private val _catalogueStatus = MutableStateFlow("")
    val catalogueStatus: StateFlow<String> = _catalogueStatus.asStateFlow()

    init {
        // r352: apply what was already accepted, off the main thread, with no network involved.
        viewModelScope.launch {
            _catalogueStatus.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val cached = runCatching { remoteCatalogueCache.load() }.getOrNull()
                if (cached != null) scraperConfigRepository.setRemoteCatalogue(cached.text)
                describeCatalogue()
            }
            // r356: whatever table that left in use, the provider list is derived from it here.
            applyProviderCatalogue()
        }
    }

    /**
     * r356: rebuild the provider list from the scraper table in use, then rebuild the screens that show it.
     *
     * The bundled catalogue decides which providers exist; the scraper table may only add one the bundle does not
     * have (`ProviderCatalogue.merged`). Called at startup, after a remote catalogue is accepted, and after one is
     * cleared - the three moments the table changes.
     */
    private fun applyProviderCatalogue() {
        val shipped = shippedProviderCatalog ?: return
        val profiles = runCatching { scraperConfigRepository.loadConfig().profiles }.getOrDefault(emptyList())
        providerCatalog = com.multiai.browser.data.catalog.ProviderCatalogue.merged(shipped, profiles)
        rebuildProviderDrawer()
        rebuildProviderManage()
    }

    fun setCatalogueUrl(url: String) {
        _catalogueUrl.value = url
    }

    /** One sentence for the settings screen: which table is in use, and where it came from. */
    fun describeCatalogue(): String {
        val config = scraperConfigRepository.loadConfig()
        val cached = runCatching { remoteCatalogueCache.load() }.getOrNull()
        val base = when (scraperConfigRepository.lastOrigin) {
            com.multiai.browser.scraper.CatalogueOrigin.EDITED ->
                "Your edited selector file is in use (catalogue v" + config.version + ")."
            com.multiai.browser.scraper.CatalogueOrigin.REMOTE -> {
                val fetched = cached?.fetchedAtMs?.takeIf { it > 0L }?.let { formatCatalogueTime(it) }
                "Remote catalogue v" + config.version + " from " + cached?.sourceUrl.orEmpty() +
                    (if (fetched != null) ", fetched " + fetched else "") + "."
            }
            com.multiai.browser.scraper.CatalogueOrigin.SHIPPED ->
                "Shipped catalogue v" + config.version + " is in use."
        }
        val warning = scraperConfigRepository.lastLoadWarning
        return if (warning.isNullOrBlank()) base else base + " " + warning
    }

    private fun formatCatalogueTime(epochMs: Long): String =
        java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(epochMs))

    /**
     * r352: fetch [url] and keep it only if it is accepted. A failure or a refusal changes nothing: the table in
     * use stays and the snackbar says what happened.
     */
    fun refreshRemoteCatalogue() {
        val url = _catalogueUrl.value.trim()
        if (url.isEmpty()) {
            _snackbarEvents.tryEmit("Paste the address of a catalogue file first.")
            return
        }
        viewModelScope.launch {
            _catalogueStatus.value = "Fetching " + url + "..."
            val outcome = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                remoteCatalogueRefresher.refresh(url)
            }
            when (outcome) {
                is com.multiai.browser.scraper.RemoteCatalogueRefresh.Accepted -> {
                    val status = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        scraperConfigRepository.setRemoteCatalogue(remoteCatalogueCache.load()?.text)
                        scraperConfigRepository.loadConfig(forceReload = true)
                        describeCatalogue()
                    }
                    _catalogueStatus.value = status
                    applyProviderCatalogue()
                    _snackbarEvents.tryEmit(
                        "Remote catalogue v" + outcome.version + " accepted. Nothing else changed."
                    )
                    DiagnosticRecorder.log(
                        "REMOTE_CATALOGUE",
                        "accepted v" + outcome.version + " from " + outcome.sourceUrl
                    )
                }
                is com.multiai.browser.scraper.RemoteCatalogueRefresh.Rejected -> {
                    _catalogueStatus.value = describeCatalogue()
                    _snackbarEvents.tryEmit("Remote catalogue refused: " + outcome.reason)
                    DiagnosticRecorder.log("REMOTE_CATALOGUE", "refused: " + outcome.reason)
                }
                is com.multiai.browser.scraper.RemoteCatalogueRefresh.Failed -> {
                    _catalogueStatus.value = describeCatalogue()
                    _snackbarEvents.tryEmit("Could not fetch the catalogue: " + outcome.reason)
                    DiagnosticRecorder.log("REMOTE_CATALOGUE", "fetch failed: " + outcome.reason)
                }
            }
        }
    }

    /** r352: forget the accepted remote file and go back to the shipped table. */
    fun clearRemoteCatalogue() {
        viewModelScope.launch {
            val status = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                remoteCatalogueCache.clear()
                scraperConfigRepository.setRemoteCatalogue(null)
                scraperConfigRepository.loadConfig(forceReload = true)
                describeCatalogue()
            }
            _catalogueStatus.value = status
            applyProviderCatalogue()
            _snackbarEvents.tryEmit("Back to the shipped catalogue.")
        }
    }

    /**
     * r351: put a saved prompt into the active tab's own input.
     *
     * The input is found by the same script the handoff uses ([HandoffInjector.buildInjectPromptScript]), so a
     * textarea and a contenteditable are handled by the code that already handles both. `appendIfNotEmpty` is
     * on: a box that already holds text keeps it and gets the prompt after it, because replacing would destroy
     * what the person typed. Nothing is sent - the script sets the text and stops, and the person presses send.
     */
    fun insertSavedPrompt(prompt: com.multiai.browser.data.settings.SavedPrompt) {
        val state = _uiState.value
        val activeTab = state.tabs[state.activeTabId] ?: state.activeTab
        val text = prompt.text
        if (text.isBlank()) {
            _snackbarEvents.tryEmit("That prompt has no text to insert.")
            return
        }
        viewModelScope.launch {
            val profile = scraperConfigRepository.getProfile(
                providerId = activeTab.provider.id,
                currentUrl = activeTab.currentUrl
            )
            val script = HandoffInjector.buildInjectPromptScript(
                profile = profile,
                promptText = text,
                appendIfNotEmpty = true
            )
            val raw = runCatching {
                webViewPool.evaluateJavascriptAsync(activeTab.tabId, script)
            }.getOrNull()
            val parsed = HandoffInjector.parseInjectionResult(raw)
            DiagnosticRecorder.log(
                "PROMPT_INSERT",
                activeTab.provider.id + ": " + (if (parsed.injected) "inserted" else "failed") +
                    " (" + (parsed.reason ?: "no reason given") + ")"
            )
            _snackbarEvents.tryEmit(
                if (parsed.injected) {
                    "Prompt inserted into the page. Nothing was sent."
                } else {
                    "Could not find the input box (" + (parsed.reason ?: "try focusing it") + ")."
                }
            )
        }
    }

    /** Inserts a saved prompt into the active tab and immediately submits it through [sendPromptToTabOutcome]. */
    fun insertAndSendPrompt(prompt: com.multiai.browser.data.settings.SavedPrompt) {
        val state = _uiState.value
        val activeTab = state.tabs[state.activeTabId] ?: state.activeTab
        val text = prompt.text.trim()
        if (text.isBlank()) {
            _snackbarEvents.tryEmit("That prompt has no text to send.")
            return
        }
        viewModelScope.launch {
            val outcome = sendPromptToTabOutcome(activeTab.tabId, text, startFresh = false)
            _snackbarEvents.tryEmit(
                when (outcome) {
                    is com.multiai.browser.data.compare.SendOutcome.Sent ->
                        "Sent prompt to ${activeTab.customLabel}."
                    is com.multiai.browser.data.compare.SendOutcome.Failed ->
                        "Could not send prompt: ${outcome.reason}"
                }
            )
        }
    }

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

    private val compareHistoryStore = CompareHistoryStore(application.applicationContext)
    private val _compareHistory = MutableStateFlow(compareHistoryStore.load())
    val compareHistory: StateFlow<List<SavedCompareRecord>> = _compareHistory.asStateFlow()

    private val arenaStatsStore = ArenaStatsStore(application.applicationContext)
    private val _arenaStandings = MutableStateFlow(ArenaStatsCodec.computeStandings(arenaStatsStore.loadVotes()))
    val arenaStandings: StateFlow<List<ProviderArenaStanding>> = _arenaStandings.asStateFlow()
    private val _arenaTotalVotes = MutableStateFlow(arenaStatsStore.loadVotes().size)
    val arenaTotalVotes: StateFlow<Int> = _arenaTotalVotes.asStateFlow()

    private val personaStore = SystemPersonaStore(application.applicationContext)
    private val _activePersona = MutableStateFlow(
        SystemPersonas.resolve(personaStore.selectedId(), personaStore.customInstruction())
    )
    val activePersona: StateFlow<SystemPersona> = _activePersona.asStateFlow()

    private val _customPersonaInstruction = MutableStateFlow(personaStore.customInstruction())
    val customPersonaInstruction: StateFlow<String> = _customPersonaInstruction.asStateFlow()

    private val bookmarkStore = ConversationBookmarkStore(application.applicationContext)
    private val _bookmarks = MutableStateFlow(bookmarkStore.load())
    val bookmarks: StateFlow<List<ConversationBookmark>> = _bookmarks.asStateFlow()

    private val promptQueueStore = PromptQueueStore(application.applicationContext)

    init {
        val persistedQueue = promptQueueStore.load()
        if (persistedQueue.isNotEmpty()) {
            _uiState.update { it.copy(promptQueue = persistedQueue) }
        }
        viewModelScope.launch(Dispatchers.IO) {
            pruneOldExportCacheFiles(getApplication<Application>().cacheDir)
        }
    }

    private fun pruneOldExportCacheFiles(cacheDir: File) {
        val exportsDir = File(cacheDir, "exports")
        if (!exportsDir.isDirectory) return
        val cutoff = System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L
        exportsDir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() in 1 until cutoff) {
                runCatching { file.delete() }
            }
        }
    }

    @Volatile
    private var isAppInForeground: Boolean = true
    private var promptQueueJob: Job? = null

    val compressionSettings: StateFlow<CompressionSettings> = settingsRepository.settings

    private val lastQuotaAlertEpochByTab = mutableMapOf<String, Long>()
    private val lastLongChatAlertEpochByTab = mutableMapOf<String, Long>()
    private val lastThresholdAlertCharCountByTab = mutableMapOf<String, Int>()
    private val lastTransientNoticeEpochByTab = mutableMapOf<String, Long>()
    private var activeOperationJob: Job? = null

    /**
     * r284: the last transcript this app produced, kept so "save this chat as an image" has something to
     * draw without running the extraction a second time. Set wherever a transcript is completed.
     */
    private var lastTranscript: ExtractedTranscript? = null

    /** r215: one pending "reply finished" check per tab, replaced every time that tab grows. */
    private val replyFinishedJobs = mutableMapOf<String, Job>()
    private var activeInjectionJob: Job? = null
    private var injectionGeneration = 0L
    private var persistSessionJob: Job? = null

    init {
        // R08: the memory screen reads what is in the table, so it is loaded once at start.
        viewModelScope.launch { refreshMemories() }
        viewModelScope.launch {
            val restored = withContext(Dispatchers.IO) {
                sessionStateRepository.loadSession()
            }
            if (restored != null && restored.tabs.isNotEmpty()) {
                // r261: the ids in the file are the catalog's ids, so a session saved by a build that had no
                // entry for a provider still restores if this build does, and one for an id this build does not
                // have is dropped instead of becoming an unopenable tab. ProviderSessionRestore owns both rules.
                val restoredSession = providerCatalog?.let { catalog ->
                    ProviderSessionRestore.restore(
                        session = restored,
                        catalog = catalog,
                        partitionKeyFor = { tabId, providerId ->
                            webViewPool.sessionIsolationManager.buildPartitionKey(tabId, providerId)
                        },
                        chainKeyFor = { url -> CompressionService.normalizeConversationChainKey(url) }
                    )
                }
                if (restoredSession != null && !restoredSession.isEmpty) {
                    _uiState.update { state ->
                        state.copy(
                            tabOrder = restoredSession.tabOrder,
                            activeTabId = restoredSession.activeTabId,
                            activeTopicId = restored.activeTopicId.ifBlank { state.activeTopicId },
                            layoutMode = restored.layoutMode,
                            darkModeForWebsites = restored.darkModeForWebsites,
                            autoScrollCaptureEnabled = capturePreferences.isAutoScrollEnabled(),
                            tabs = restoredSession.tabs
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
        val nextSplit = if (currentState.splitSecondaryTabId == tabId) {
            currentState.activeTabId
        } else {
            currentState.splitSecondaryTabId
        }
        webViewPool.setSplitSecondaryTab(nextSplit)
        _uiState.update { state ->
            state.copy(activeTabId = tabId, splitSecondaryTabId = nextSplit)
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
        return scraperConfigRepository.getProfile(tab.provider.id, tab.currentUrl)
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
            lastChatUrl = resolvedSlot.provider.url,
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
                currentUrl = resolvedSlot.provider.url,
                activeChainId = null,
                nextHopNumber = 1,
                previousHandoffBrief = null,
                activeChainSourceKey = CompressionService.normalizeConversationChainKey(resolvedSlot.provider.url),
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
                        lastChatUrl = resolvedSlot.provider.url,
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
                webViewPool.loadUrl(resolvedSlot.tabId, resolvedSlot.provider.url)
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
            _snackbarEvents.tryEmit("At least one topic has to stay.")
            return
        }
        val remaining = state.topics.filterNot { it.topicId == topicId }
        if (remaining.size == state.topics.size) return
        val nextActive = if (state.activeTopicId == topicId) remaining.first().topicId
        else state.activeTopicId
        _uiState.update { it.copy(topics = remaining, activeTopicId = nextActive) }
        viewModelScope.launch(Dispatchers.IO) { topicDao.deleteById(topicId) }
        _snackbarEvents.tryEmit("Topic deleted.")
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
        val resumeUrl = targetTopic.lastChatUrl.ifBlank { targetSlot.provider.url }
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

    fun addAccountSlot(provider: ProviderEntry, rawLabel: String) {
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
        val existingCount = currentState.tabs.values.count { it.provider == provider }
        val nextIndex = existingCount + 1
        var candidateId = "${provider.id}-$nextIndex"
        var suffix = nextIndex
        while (currentState.tabs.containsKey(candidateId)) {
            suffix += 1
            candidateId = "${provider.id}-$suffix"
        }

        val cleanLabel = rawLabel.trim().ifBlank { "${provider.label} #$nextIndex" }
        val partitionKey = webViewPool.sessionIsolationManager.buildPartitionKey(candidateId, provider.id)
        val newTab = TabUiState(
            tabId = candidateId,
            provider = provider,
            customLabel = cleanLabel,
            currentUrl = provider.url,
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

    /** The drawer was opened: reload the two stored lists and refresh the clock the cooldown dot uses. */
    fun onProviderDrawerOpened(nowMs: Long = System.currentTimeMillis()) {
        providerFavourites = providerPreferences.favourites()
        providerEnabled = providerPreferences.enabledIds()
        providerServiceOrder = providerPreferences.serviceOrder()
        providerNowMs = nowMs
        rebuildProviderDrawer()
    }

    /** The screen's own ticker, so a cooldown dot stops saying "cooling down" once the cooldown has passed. */
    fun onProviderDrawerTick(nowMs: Long) {
        if (nowMs == providerNowMs) return
        providerNowMs = nowMs
        if (_providerDrawer.value != null) rebuildProviderDrawer()
    }

    /**
     * r274: the reading size. It applies to the pages that are open as well as the ones that are not, because a
     * setting that only affects the next tab reads as broken on the tab you are looking at.
     */
    fun setWebTextZoom(percent: Int) {
        val clamped = DisplaySettings.clampTextZoom(percent)
        if (clamped == _displaySettings.value.textZoomPercent) return
        displayPreferences.setTextZoomPercent(clamped)
        webViewPool.setTextZoomPercent(clamped)
        _displaySettings.value = _displaySettings.value.copy(textZoomPercent = clamped)
    }

    /**
     * r274: the keep-alive cap. Lowering it evicts now, through the pool's own eviction path, so a tab that leaves
     * keeps its cookies and its URL exactly as it does when a new tab pushes it out.
     */
    fun setMaxKeepAliveWebViews(count: Int) {
        val clamped = DisplaySettings.clampKeepAlive(count)
        if (clamped == _displaySettings.value.maxActiveWebViews) return
        displayPreferences.setMaxActiveWebViews(clamped)
        webViewPool.setMaxActiveWebViews(clamped)
        _displaySettings.value = _displaySettings.value.copy(maxActiveWebViews = clamped)
        syncPoolState()
    }

    fun setAppInForeground(inForeground: Boolean) {
        isAppInForeground = inForeground
    }

    fun setAppLanguage(language: AppLanguage) {
        if (language == _displaySettings.value.appLanguage) return
        displayPreferences.setAppLanguage(language)
        _displaySettings.value = _displaySettings.value.copy(appLanguage = language)
        _snackbarEvents.tryEmit(
            if (language == AppLanguage.ARABIC) "تم تغيير لغة الواجهة إلى العربية" else "Interface language set to English"
        )
    }

    fun setDynamicColorEnabled(enabled: Boolean) {
        if (enabled == _displaySettings.value.dynamicColorEnabled) return
        displayPreferences.setDynamicColorEnabled(enabled)
        _displaySettings.value = _displaySettings.value.copy(dynamicColorEnabled = enabled)
    }

    fun setPrivacyHideRecentsEnabled(enabled: Boolean) {
        if (enabled == _displaySettings.value.privacyHideRecentsEnabled) return
        displayPreferences.setPrivacyHideRecentsEnabled(enabled)
        _displaySettings.value = _displaySettings.value.copy(privacyHideRecentsEnabled = enabled)
    }

    fun setPrivacyScreenLockEnabled(enabled: Boolean) {
        if (enabled == _displaySettings.value.privacyScreenLockEnabled) return
        displayPreferences.setPrivacyScreenLockEnabled(enabled)
        _displaySettings.value = _displaySettings.value.copy(privacyScreenLockEnabled = enabled)
    }

    fun setCompareBlindMode(blind: Boolean) {
        _uiState.update { it.copy(compareBlindMode = blind) }
    }

    fun receiveExternalPromptText(rawText: String) {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return
        _uiState.update { state ->
            val defaults = if (state.quickSendSelectedTabIds.isEmpty()) {
                state.orderedTabs.filter { it.provider.id.isNotBlank() }.map { it.tabId }.toSet()
            } else {
                state.quickSendSelectedTabIds
            }
            state.copy(
                isSettingsOpen = false,
                showCompareDialog = false,
                quickSendBarOpen = true,
                quickSendPrompt = cleaned,
                quickSendSelectedTabIds = defaults
            )
        }
    }

    fun openQuickSendBarFromShortcut() {
        _uiState.update { state ->
            val defaults = if (state.quickSendSelectedTabIds.isEmpty()) {
                state.orderedTabs.filter { it.provider.id.isNotBlank() }.map { it.tabId }.toSet()
            } else {
                state.quickSendSelectedTabIds
            }
            state.copy(
                isSettingsOpen = false,
                quickSendBarOpen = true,
                quickSendSelectedTabIds = defaults
            )
        }
    }

    fun buildWorkspaceJsonBackup(): String = WorkspaceDataBackupCodec.encode(
        WorkspaceDataSnapshot(
            bookmarks = _bookmarks.value,
            savedPrompts = _savedPrompts.value,
            compareHistory = _compareHistory.value,
            arenaVotes = arenaStatsStore.loadVotes(),
            promptQueue = _uiState.value.promptQueue,
            appLanguage = _displaySettings.value.appLanguage,
            dynamicColorEnabled = _displaySettings.value.dynamicColorEnabled,
            privacyHideRecentsEnabled = _displaySettings.value.privacyHideRecentsEnabled,
            privacyScreenLockEnabled = _displaySettings.value.privacyScreenLockEnabled,
            selectedPersonaId = _activePersona.value.id,
            customPersonaInstruction = _customPersonaInstruction.value
        )
    )

    fun restoreWorkspaceJsonBackup(rawJson: String): String {
        val snapshot = when (val decoded = WorkspaceDataBackupCodec.decodeResult(rawJson)) {
            is WorkspaceDataBackupCodec.Result.Refused -> return decoded.reason
            is WorkspaceDataBackupCodec.Result.Restored -> decoded.snapshot
        }
        _bookmarks.value = bookmarkStore.replaceAll(snapshot.bookmarks)
        saveSavedPrompts(snapshot.savedPrompts)
        _compareHistory.value = compareHistoryStore.replaceAll(snapshot.compareHistory)
        val votes = arenaStatsStore.replaceAll(snapshot.arenaVotes)
        _arenaStandings.value = ArenaStatsCodec.computeStandings(votes)
        _arenaTotalVotes.value = votes.size
        // Replacing the queue while a queue run is in flight would let the running coroutine pick up the
        // restored prompts and send them. Stop the old run first and restore a clean idle queue state.
        promptQueueJob?.cancel()
        promptQueueJob = null
        promptQueueStore.save(snapshot.promptQueue)
        displayPreferences.setAppLanguage(snapshot.appLanguage)
        displayPreferences.setDynamicColorEnabled(snapshot.dynamicColorEnabled)
        displayPreferences.setPrivacyHideRecentsEnabled(snapshot.privacyHideRecentsEnabled)
        displayPreferences.setPrivacyScreenLockEnabled(snapshot.privacyScreenLockEnabled)
        personaStore.setCustomInstruction(snapshot.customPersonaInstruction)
        personaStore.setSelectedId(snapshot.selectedPersonaId)
        _customPersonaInstruction.value = snapshot.customPersonaInstruction
        _activePersona.value = SystemPersonas.resolve(
            snapshot.selectedPersonaId,
            snapshot.customPersonaInstruction
        )
        _displaySettings.value = _displaySettings.value.copy(
            appLanguage = snapshot.appLanguage,
            dynamicColorEnabled = snapshot.dynamicColorEnabled,
            privacyHideRecentsEnabled = snapshot.privacyHideRecentsEnabled,
            privacyScreenLockEnabled = snapshot.privacyScreenLockEnabled
        )
        _uiState.update {
            it.copy(
                promptQueue = snapshot.promptQueue,
                isPromptQueueRunning = false,
                promptQueueStatus = null
            )
        }
        return "Workspace restored: ${snapshot.bookmarks.size} bookmarks, ${snapshot.savedPrompts.size} prompts, ${snapshot.compareHistory.size} compares, ${votes.size} Arena votes."
    }

    // ── Split-Screen Dual WebView ────────────────────────────────────────────

    fun toggleSplitView() {
        val state = _uiState.value
        if (state.splitSecondaryTabId != null) {
            webViewPool.setSplitSecondaryTab(null)
            _uiState.update { it.copy(splitSecondaryTabId = null) }
            _snackbarEvents.tryEmit("Exited split screen")
            return
        }
        val secondTab = state.orderedTabs.firstOrNull { it.tabId != state.activeTabId }
        if (secondTab == null) {
            _snackbarEvents.tryEmit("Open a second tab first to use split screen.")
            return
        }
        webViewPool.setSplitSecondaryTab(secondTab.tabId)
        _uiState.update { it.copy(splitSecondaryTabId = secondTab.tabId) }
        viewModelScope.launch {
            ensureTabInitializedAsync(secondTab.tabId, protectedTabId = state.activeTabId)
        }
        _snackbarEvents.tryEmit("Split screen: ${state.activeTab.customLabel} + ${secondTab.customLabel}")
    }

    fun openTabInSplitView(tabId: String) {
        val state = _uiState.value
        val target = state.tabs[tabId] ?: return
        if (tabId == state.activeTabId) return
        webViewPool.setSplitSecondaryTab(tabId)
        _uiState.update { it.copy(splitSecondaryTabId = tabId) }
        viewModelScope.launch {
            ensureTabInitializedAsync(tabId, protectedTabId = state.activeTabId)
        }
        _snackbarEvents.tryEmit("Split screen: ${state.activeTab.customLabel} + ${target.customLabel}")
    }

    fun openSessionDashboard() {
        _uiState.update { it.copy(showSessionDashboardDialog = true) }
    }

    fun dismissSessionDashboard() {
        _uiState.update { it.copy(showSessionDashboardDialog = false) }
    }

    fun sendAnswerToQuickBar(providerLabel: String, answer: String) {
        val trimmed = answer.trim()
        if (trimmed.isEmpty()) return
        val excerpt = if (trimmed.length > 1200) trimmed.take(1200) + "…" else trimmed
        val draft = "Based on $providerLabel's reply:\n\"$excerpt\"\n\nFollow-up: "
        _uiState.update { state ->
            val defaults = if (state.quickSendSelectedTabIds.isEmpty()) {
                state.orderedTabs.filter { it.provider.id.isNotBlank() }.map { it.tabId }.toSet()
            } else {
                state.quickSendSelectedTabIds
            }
            state.copy(
                showBroadcastResultsDialog = false,
                showCompareDialog = false,
                quickSendBarOpen = true,
                quickSendPrompt = draft,
                quickSendSelectedTabIds = defaults
            )
        }
    }

    fun swapSplitViewPanes() {
        val state = _uiState.value
        val secondId = state.splitSecondaryTabId ?: return
        if (secondId == state.activeTabId || !state.tabs.containsKey(secondId)) return
        webViewPool.setSplitSecondaryTab(state.activeTabId)
        _uiState.update {
            it.copy(
                activeTabId = secondId,
                splitSecondaryTabId = state.activeTabId
            )
        }
    }

    // ── Pinned Conversation Bookmarks ────────────────────────────────────────

    fun bookmarkActiveChat() {
        val tab = _uiState.value.activeTab
        val rawUrl = (webViewPool.getTabUrl(tab.tabId) ?: tab.currentUrl).trim()
        if (rawUrl.isBlank() || rawUrl == "about:blank") {
            _snackbarEvents.tryEmit("Load a conversation page before bookmarking.")
            return
        }
        val url = UrlPrivacyCleaner.stripTrackers(rawUrl)
        val entry = ConversationBookmark(
            id = "bm_${System.currentTimeMillis()}",
            providerId = tab.provider.id,
            providerLabel = tab.customLabel.ifBlank { tab.provider.label },
            title = tab.title.ifBlank { tab.customLabel },
            url = url,
            createdAtMs = System.currentTimeMillis()
        )
        _bookmarks.value = bookmarkStore.addOrUpdate(entry)
        _snackbarEvents.tryEmit("Bookmarked: ${entry.title.take(40)}")
    }

    fun openBookmarksDialog() {
        _uiState.update { it.copy(showBookmarksDialog = true) }
    }

    fun dismissBookmarksDialog() {
        _uiState.update { it.copy(showBookmarksDialog = false) }
    }

    fun openBookmark(bookmark: ConversationBookmark) {
        _uiState.update { it.copy(showBookmarksDialog = false) }
        viewModelScope.launch {
            val tabId = ensureTabForProvider(bookmark.providerId) ?: _uiState.value.activeTabId
            selectTab(tabId)
            ensureTabInitializedAsync(tabId)
            webViewPool.loadUrl(tabId, bookmark.url)
        }
    }

    fun deleteBookmark(id: String) {
        _bookmarks.value = bookmarkStore.remove(id)
    }

    fun clearBookmarks() {
        bookmarkStore.clear()
        _bookmarks.value = emptyList()
        _snackbarEvents.tryEmit("Cleared all bookmarks")
    }

    // ── Personas Picker & Prompt Pack Export ─────────────────────────────────

    fun openPersonaPicker() {
        _uiState.update { it.copy(showPersonaPickerDialog = true) }
    }

    fun dismissPersonaPicker() {
        _uiState.update { it.copy(showPersonaPickerDialog = false) }
    }

    fun selectSystemPersona(personaId: String) {
        personaStore.setSelectedId(personaId)
        val resolved = SystemPersonas.resolve(personaId, personaStore.customInstruction())
        _activePersona.value = resolved
        _snackbarEvents.tryEmit(
            if (resolved.instruction.isBlank()) "Persona cleared (Default)"
            else "Persona: ${resolved.name}"
        )
    }

    fun saveCustomPersonaInstruction(instruction: String) {
        val clean = instruction.trim()
        if (clean.isEmpty()) return
        personaStore.setCustomInstruction(clean)
        personaStore.setSelectedId(SystemPersonas.CUSTOM_ID)
        _customPersonaInstruction.value = clean
        _activePersona.value = SystemPersonas.resolve(SystemPersonas.CUSTOM_ID, clean)
        _snackbarEvents.tryEmit("Custom persona activated")
    }

    fun sharePromptLibraryJson(jsonPack: String) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val exported = withContext(Dispatchers.IO) {
                transcriptExporter.exportBinaryDownload(
                    fileName = "multiai_prompts_${transcriptExporter.buildTimestampString()}.json",
                    mimeType = "application/json",
                    bytes = jsonPack.toByteArray(Charsets.UTF_8),
                    publishToDownloads = true,
                    recordHistory = true
                )
            }
            _snackbarEvents.tryEmit("Exported ${exported.fileName}")
            val uri = runCatching {
                FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", File(exported.internalFilePath))
            }.getOrNull()
            if (uri != null) {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, exported.fileName)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val chooser = Intent.createChooser(shareIntent, "Share Prompt Pack").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { app.startActivity(chooser) }
            }
        }
    }

    fun trimBackgroundWebViews() {
        webViewPool.evictBackgroundTabsOnLowMemory()
        syncPoolState()
        _snackbarEvents.tryEmit("Freed background WebView RAM")
    }

    fun openArenaLeaderboard() {
        _uiState.update { it.copy(showArenaLeaderboardDialog = true) }
    }

    fun dismissArenaLeaderboard() {
        _uiState.update { it.copy(showArenaLeaderboardDialog = false) }
    }

    fun cycleSystemPersona() {
        val list = SystemPersonas.BUILTIN
        val curIndex = list.indexOfFirst { it.id == _activePersona.value.id }
        val next = list[(curIndex + 1) % list.size]
        personaStore.setSelectedId(next.id)
        _activePersona.value = next
        _snackbarEvents.tryEmit(
            if (next.instruction.isBlank()) "Persona cleared (Default)"
            else "Persona: ${next.name}"
        )
    }

    fun voteCompareOutcome(outcome: ArenaOutcome) {
        val session = _uiState.value.compareSession ?: return
        if (_uiState.value.compareVotedOutcome != null) return
        val updated = arenaStatsStore.recordVote(session, outcome)
        _arenaStandings.value = ArenaStatsCodec.computeStandings(updated)
        _arenaTotalVotes.value = updated.size
        _uiState.update { it.copy(compareVotedOutcome = outcome) }
        val msg = when (outcome) {
            ArenaOutcome.LEFT_WIN -> "Recorded win for ${session.left.providerLabel}"
            ArenaOutcome.RIGHT_WIN -> "Recorded win for ${session.right.providerLabel}"
            ArenaOutcome.TIE -> "Recorded tie between ${session.left.providerLabel} & ${session.right.providerLabel}"
        }
        _snackbarEvents.tryEmit(msg)
    }

    fun resetArenaStats() {
        arenaStatsStore.clear()
        _arenaStandings.value = emptyList()
        _arenaTotalVotes.value = 0
        _uiState.update { it.copy(compareVotedOutcome = null) }
        _snackbarEvents.tryEmit("Cleared Arena Leaderboard votes")
    }

    private fun notifyReplyIfAway(tabId: String, summaryLabel: String) {
        val app = getApplication<Application>()
        if (!isAppInForeground || tabId != _uiState.value.activeTabId) {
            if (ReplyNotifier.canPost(app)) {
                ReplyNotifier.notifyReplyFinished(app, tabId, summaryLabel)
            }
        }
    }

    /** r274: Settings' "Clear all cache": cookies, local storage, the HTTP cache. Not the tabs, not the briefs. */
    fun clearAllSiteData() {
        webViewPool.clearAllSiteData { ok ->
            _snackbarEvents.tryEmit(
                if (ok) {
                    "Cleared every site's cookies and cache."
                } else {
                    "Some of the site data could not be cleared."
                }
            )
        }
    }

    /**
     * r275: the document the Backup row writes.
     *
     * Every store the app has that changes what it does, in one text: the compression settings in full (API keys
     * included), the two provider lists and the favourites, the two display settings, which settings groups are
     * open, the dark-mode exceptions and the UA exceptions, and - since r349 - the capture scroll preference, the
     * selectors the app learned from pages and what it learned by being refused. If a store is ever added and not
     * listed here, the round-trip test on the codec is what is meant to catch it, and the report says so.
     */
    fun settingsBackupText(): String = SettingsBackupCodec.encode(
        SettingsBackup(
            compression = settingsRepository.getCurrent(),
            favouriteProviders = providerPreferences.favourites().sorted(),
            enabledProviders = providerPreferences.enabledIds().sorted(),
            serviceOrder = providerPreferences.serviceOrder(),
            textZoomPercent = _displaySettings.value.textZoomPercent,
            maxActiveWebViews = _displaySettings.value.maxActiveWebViews,
            openSettingsGroups = SettingsGroupPreferences(getApplication<android.app.Application>().applicationContext).expanded().sorted(),
            darkSiteHosts = darkSiteOverrides.hosts().sorted(),
            userAgentExceptionsJson = userAgentExceptionsRepository.getEditableJsonText(),
            // r349: the three stores version 1 could not carry - the capture preference, the selectors the app
            // learned from pages, and what it learned by being refused. A backup without them restores a phone
            // that has to relearn both.
            captureAutoScrollEnabled = capturePreferences.isAutoScrollEnabled(),
            healedSelectors = healedSelectors.load().values.map { record ->
                com.multiai.browser.data.settings.BackupSelector(
                    providerId = record.providerId,
                    selector = record.selector,
                    savedAtEpochMs = record.savedAtEpochMs,
                    turnsSeen = record.turnsSeen
                )
            }.sortedBy { it.providerId },
            providerCooldowns = providerCooldowns.snapshot().map { cooldown ->
                com.multiai.browser.data.settings.BackupCooldown(
                    baseUrl = cooldown.baseUrl,
                    status = cooldown.status,
                    atEpochMs = cooldown.atEpochMs,
                    retryAfterMs = cooldown.retryAfterMs
                )
            }.sortedBy { it.baseUrl },
            siteScripts = _siteScripts.value,
            savedPrompts = _savedPrompts.value
        )
    )

    /**
     * r275: apply a backup, or refuse it. Returns the sentence the screen shows.
     *
     * The codec has already refused anything it does not fully understand, so by the time this runs the document
     * is complete; the writes are the whole state, and the lists the drawer and the manage screen read are
     * reloaded so nothing keeps showing the old set.
     */
    fun restoreSettingsBackup(text: String): String {
        val result = SettingsBackupCodec.decode(text)
        // r349: the writes live in SettingsRestore, so "a refused restore changes nothing" is a rule with a test
        // rather than a property of the order of the lines below. On a refusal this call writes nothing and its
        // sentence is the codec's own reason.
        val sentence = com.multiai.browser.data.settings.SettingsRestore.apply(result, settingsRestoreTarget())
        if (result !is SettingsBackupResult.Ok) return sentence

        providerFavourites = providerPreferences.favourites()
        providerEnabled = providerPreferences.enabledIds()
        providerServiceOrder = providerPreferences.serviceOrder()
        rebuildProviderDrawer()
        return sentence
    }

    /** r349: the app's stores, behind the interface a restore writes through. */
    private fun settingsRestoreTarget(): com.multiai.browser.data.settings.SettingsRestore.Target =
        object : com.multiai.browser.data.settings.SettingsRestore.Target {
            override fun putCompression(settings: CompressionSettings) {
                settingsRepository.saveSettings(settings)
            }

            override fun putProviders(favourites: List<String>, enabled: List<String>, order: List<String>) {
                providerPreferences.setFavourites(favourites.toSet())
                providerPreferences.setEnabledIds(enabled.toSet())
                providerPreferences.setServiceOrder(order)
            }

            override fun putDisplay(textZoomPercent: Int, maxActiveWebViews: Int) {
                displayPreferences.setTextZoomPercent(textZoomPercent)
                displayPreferences.setMaxActiveWebViews(maxActiveWebViews)
                webViewPool.setTextZoomPercent(textZoomPercent)
                webViewPool.setMaxActiveWebViews(maxActiveWebViews)
                _displaySettings.value = _displaySettings.value.copy(
                    textZoomPercent = DisplaySettings.clampTextZoom(textZoomPercent),
                    maxActiveWebViews = DisplaySettings.clampKeepAlive(maxActiveWebViews)
                )
            }

            override fun putGroups(expanded: List<String>) {
                SettingsGroupPreferences(
                    getApplication<android.app.Application>().applicationContext
                ).restore(expanded.toSet())
            }

            override fun putDarkSites(hosts: List<String>) {
                _keptLightHosts.value = darkSiteOverrides.replaceHosts(hosts.toSet())
            }

            override fun putUserAgentExceptions(json: String) {
                runCatching { userAgentExceptionsRepository.saveEditableJson(json) }
            }

            override fun putCaptureAutoScroll(enabled: Boolean) {
                capturePreferences.setAutoScrollEnabled(enabled)
            }

            override fun putHealedSelectors(selectors: List<com.multiai.browser.data.settings.BackupSelector>) {
                healedSelectors.forgetAll()
                selectors.forEach { record ->
                    healedSelectors.put(
                        com.multiai.browser.scraper.HealedSelector(
                            providerId = record.providerId,
                            selector = record.selector,
                            savedAtEpochMs = record.savedAtEpochMs,
                            turnsSeen = record.turnsSeen
                        )
                    )
                }
            }

            override fun putSiteScripts(entries: List<com.multiai.browser.data.settings.SiteScript>) {
                saveSiteScripts(entries)
            }

            override fun putPrompts(prompts: List<com.multiai.browser.data.settings.SavedPrompt>) {
                saveSavedPrompts(prompts)
            }

            override fun putCooldowns(cooldowns: List<com.multiai.browser.data.settings.BackupCooldown>) {
                providerCooldowns.clear()
                cooldowns.forEach { cooldown ->
                    providerCooldowns.record(
                        baseUrl = cooldown.baseUrl,
                        status = cooldown.status,
                        retryAfterMs = cooldown.retryAfterMs,
                        atEpochMs = cooldown.atEpochMs
                    )
                }
            }
        }

    fun setProviderQuery(query: String) {
        if (query == _providerQuery.value) return
        _providerQuery.value = query
        rebuildProviderDrawer()
    }

    /** r271: the filter dialog's result. A no-op when nothing changed, so the list does not rebuild for free. */
    fun setProviderFilter(filter: ProviderFilter) {
        if (filter == _providerFilter.value) return
        _providerFilter.value = filter
        rebuildProviderDrawer()
    }

    fun toggleProviderFavourite(providerId: String) {
        val id = providerId.trim()
        if (id.isEmpty()) return
        providerPreferences.setFavourite(id, id !in providerFavourites)
        providerFavourites = providerPreferences.favourites()
        rebuildProviderDrawer()
    }

    /**
     * A row was tapped.
     *
     * Both outcomes go through paths that already exist: [selectTab] for a provider that is already open, and
     * [addAccountSlot] for one that is not. The drawer adds no way to open a provider that the rest of the app
     * does not already know how to handle, which is the whole reason this round can touch the open path at all.
     */
    fun openProvider(providerId: String) {
        // r261: the catalog is the only list of providers now, so this is the whole lookup. Every entry in it can
        // open a tab; an id that is not in it was not drawn as a row in the first place.
        val provider = providerCatalog?.byId(providerId)
        if (provider == null) {
            _snackbarEvents.tryEmit("$providerId is not in this build's provider list.")
            return
        }

        val state = _uiState.value
        val existing = ProviderOpenTarget.existingTab(
            providerId = providerId,
            tabOrder = state.tabOrder,
            providerIdByTab = state.tabs.mapValues { (_, tab) -> tab.provider.id },
            activeTabId = state.activeTabId
        )
        if (existing != null) {
            selectTab(existing)
        } else {
            // The empty label lets addAccountSlot name the tab itself ("Claude #2"), which is the same default
            // the Add Account Tab dialog starts with.
            addAccountSlot(provider, "")
        }
        rebuildProviderDrawer()
    }

    private fun providerSignalsOf(tabs: Map<String, TabUiState>): List<ProviderTabSignal> =
        tabs.values.map { tab ->
            ProviderTabSignal(
                providerId = tab.provider.id,
                isLoading = tab.isLoading,
                isInitialized = tab.isInitialized,
                hasError = tab.connectionError != null,
                isBusy = tab.isBusySummarizing,
                cooldownUntilEpochMs = tab.cooldownUntilEpochMs
            )
        }

    private fun rebuildProviderDrawer() {
        val catalog = providerCatalog ?: return
        _providerDrawer.value = ProviderDrawer.build(
            catalog = catalog,
            favourites = providerFavourites,
            enabled = providerEnabled,
            serviceOrder = providerServiceOrder,
            query = _providerQuery.value,
            filter = _providerFilter.value,
            tabs = providerSignalsOf(_uiState.value.tabs),
            nowMs = providerNowMs
        )
        rebuildProviderManage()
    }

    /**
     * r273: the manage screen's copy of the same facts. The whole catalogue, including the services that are
     * switched off: the drawer lists the enabled ones, this screen lists everything, and a switched-off service
     * that vanished from here would be the deletion the row is not.
     */
    private fun rebuildProviderManage() {
        val catalog = providerCatalog ?: return
        // r289: the confidence of each provider's selectors, read from the profiles themselves. A profile
        // that was never opened says so, and that sentence is what the screen prints next to its details.
        val selectorLabels = catalog.entries.mapNotNull { entry ->
            val profile = runCatching {
                scraperConfigRepository.getProfile(providerId = entry.id, currentUrl = entry.freshUrl)
            }.getOrNull()
            profile?.selectorConfidenceLabel()?.let { label -> entry.id to label }
        }.toMap()
        _providerManage.value = ProviderManageModel(
            providers = ProviderManagement.ordered(catalog.entries, providerServiceOrder),
            enabledIds = providerEnabled,
            serviceOrder = providerServiceOrder,
            favourites = providerFavourites,
            selectors = selectorLabels
        )
    }

    fun openProviderManage() {
        rebuildProviderManage()
        _isProviderManageOpen.value = true
    }

    fun closeProviderManage() {
        _isProviderManageOpen.value = false
    }

    /**
     * r273: switch a service off or on.
     *
     * Their rule is kept as written: the last enabled service cannot be switched off, because a drawer with
     * nothing in it is indistinguishable from a build that lost its catalogue. The refusal is a sentence, not a
     * disabled switch the user has to explain to himself.
     */
    fun setProviderEnabled(providerId: String, enabled: Boolean) {
        val catalog = providerCatalog ?: return
        val ids = catalog.entries.map { it.id }
        val next = ProviderManagement.withEnabled(providerEnabled, ids, providerId, enabled)
        if (next == null) {
            _snackbarEvents.tryEmit(
                if (enabled) {
                    "$providerId is not in this build's provider list."
                } else {
                    "Keep at least one AI service switched on."
                }
            )
            return
        }
        if (next == providerEnabled) return
        providerPreferences.setEnabledIds(next)
        providerEnabled = providerPreferences.enabledIds()
        rebuildProviderDrawer()
    }

    /** The way back from a switch-off, in one tap: the file stores "everything on" as an empty set. */
    fun enableAllProviders() {
        if (providerEnabled.isEmpty()) return
        providerPreferences.setEnabledIds(emptySet())
        providerEnabled = providerPreferences.enabledIds()
        rebuildProviderDrawer()
    }

    /**
     * r273: move a service one place in the user's order. The stored order is always the full list of catalogue
     * ids after a move, so a move inside a filtered list cannot drop the ids the filter hid.
     */
    fun moveProvider(providerId: String, delta: Int) {
        val catalog = providerCatalog ?: return
        val ids = catalog.entries.map { it.id }
        val next = ProviderManagement.withMove(providerServiceOrder, ids, providerId, delta)
        if (next == providerServiceOrder) return
        providerPreferences.setServiceOrder(next)
        providerServiceOrder = providerPreferences.serviceOrder()
        rebuildProviderDrawer()
    }

    /** r273: back to the catalogue's own order, which is what an empty stored order means. */
    fun resetProviderOrder() {
        if (providerServiceOrder.isEmpty()) return
        providerPreferences.setServiceOrder(emptyList())
        providerServiceOrder = providerPreferences.serviceOrder()
        rebuildProviderDrawer()
    }

    /**
     * r272: scroll the page back to the top. The shell has no tab strip and no address bar, so the one gesture
     * the old bar had for this is gone; he asked for it by name.
     *
     * It scrolls the document and any inner scroll container that is actually scrolled, because a chat page is
     * usually a div, not the body. Nothing is reported back: a scroll that cannot happen (no WebView yet) is not
     * a failure worth a snackbar.
     */
    fun scrollActiveTabToTop() {
        val tabId = _uiState.value.activeTabId
        webViewPool.evaluateJavascript(tabId, SCROLL_TO_TOP_SCRIPT) { }
    }

    fun scrollActiveTabToBottom() {
        val tabId = _uiState.value.activeTabId
        webViewPool.evaluateJavascript(tabId, SCROLL_TO_BOTTOM_SCRIPT) { }
    }

    fun openFindInPage() {
        _uiState.update {
            it.copy(findInPageOpen = true, findInPageMatchIndex = 0, findInPageMatchTotal = 0)
        }
    }

    fun closeFindInPage() {
        val tabId = _uiState.value.activeTabId
        webViewPool.clearFindInPage(tabId)
        _uiState.update {
            it.copy(
                findInPageOpen = false,
                findInPageQuery = "",
                findInPageMatchIndex = 0,
                findInPageMatchTotal = 0
            )
        }
    }

    fun updateFindInPageQuery(query: String) {
        val tabId = _uiState.value.activeTabId
        _uiState.update { it.copy(findInPageQuery = query) }
        webViewPool.findInPage(tabId, query) { activeIndex, total ->
            _uiState.update {
                if (!it.findInPageOpen) it
                else it.copy(findInPageMatchIndex = activeIndex, findInPageMatchTotal = total)
            }
        }
    }

    fun findNextInPage(forward: Boolean) {
        val tabId = _uiState.value.activeTabId
        webViewPool.findNextInPage(tabId, forward)
    }

    fun copyTextToClipboard(label: String, text: String, feedback: String = "Copied to clipboard") {
        val clean = text.trim()
        if (clean.isEmpty()) {
            _snackbarEvents.tryEmit("Nothing to copy.")
            return
        }
        val app = getApplication<Application>()
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, clean))
        _snackbarEvents.tryEmit(feedback)
    }

    fun copyLastReplyActiveTab() {
        val tab = _uiState.value.activeTab
        if (tab.tabId.isBlank()) return
        viewModelScope.launch {
            val profile = scraperConfigRepository.getProfile(tab.provider.id, tab.currentUrl)
            val transcript = runCatching {
                readTranscriptForCompare(
                    tabId = tab.tabId,
                    providerId = tab.provider.id,
                    providerLabel = tab.customLabel,
                    fallbackUrl = tab.currentUrl,
                    fallbackTitle = tab.provider.label,
                    profile = profile,
                    timestampMs = System.currentTimeMillis()
                )
            }.getOrNull()
            var answer = transcript?.messages
                ?.lastOrNull { it.role.equals("assistant", ignoreCase = true) }
                ?.segments
                ?.joinToString("\n") { it.content }
                ?.trim()
                .orEmpty()
            if (answer.isBlank()) {
                val clickRaw = runCatching {
                    webViewPool.evaluateJavascriptAsync(tab.tabId, AnswerClipboardCapture.captureScript())
                }.getOrNull()
                if (clickRaw != null) {
                    delay(250L)
                    val readRaw = runCatching {
                        webViewPool.evaluateJavascriptAsync(tab.tabId, AnswerClipboardCapture.readScript())
                    }.getOrNull()
                    val captured = runCatching {
                        parseEvalJsonObject(readRaw.orEmpty())?.optString("text")
                    }.getOrNull()
                    val classified = AnswerClipboardCapture.classify(captured, sentPrompt = null)
                    if (classified is AnswerClipboardCapture.Result.Captured) {
                        answer = classified.text
                    }
                }
            }
            if (answer.isBlank()) {
                _snackbarEvents.tryEmit("Could not read a reply from ${tab.customLabel} yet.")
            } else {
                copyTextToClipboard("${tab.customLabel} reply", answer, "Copied last reply from ${tab.customLabel}")
            }
        }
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
        val nextSplitTabId = currentState.splitSecondaryTabId?.takeIf {
            it != tabId && it != nextActiveId && nextTabs.containsKey(it)
        }
        webViewPool.setSplitSecondaryTab(nextSplitTabId)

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
                splitSecondaryTabId = nextSplitTabId,
                quickSendSelectedTabIds = state.quickSendSelectedTabIds - tabId,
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
        desktopCheckTabId = if (nextDesktop) active.tabId else null
        webViewPool.setDesktopMode(active.tabId, nextDesktop)
        schedulePersistSession()
        // r394: mobile mode says what it always said. Desktop mode waits for the page to answer how wide it laid
        // out, because the agent string is not the thing he was looking at - the layout is. See
        // onDesktopLayoutChecked for the sentence that goes out instead.
        if (!nextDesktop) {
            _snackbarEvents.tryEmit("${active.customLabel}: Mobile User-Agent restored")
        }
    }

    /**
     * r394: desktop mode reports what the page did, not what the toggle asked for.
     *
     * A responsive page with `width=device-width` lays out at the phone's width whatever the user agent says, so
     * "Desktop enabled" over a phone layout was a claim the app could not back. The page's own `innerWidth` is the
     * evidence, and this is where it becomes the sentence.
     */
    override fun onDesktopLayoutChecked(tabId: String, verdict: DesktopViewport.Verdict) {
        // One sentence per toggle: a tab that reloads later in desktop mode is checked again but not announced.
        if (desktopCheckTabId != tabId) return
        desktopCheckTabId = null
        val tab = _uiState.value.tabs[tabId] ?: return
        val message = when (verdict) {
            is DesktopViewport.Verdict.Desktop ->
                tab.customLabel + ": desktop layout at " + verdict.width + "px"
            else -> tab.customLabel + ": desktop site is on, but " +
                (DesktopViewport.honestNote(verdict) ?: "the page did not confirm a desktop layout")
        }
        _snackbarEvents.tryEmit(message)
    }

    /** r394: the tab whose desktop toggle is waiting for its page to report a layout width. */
    private var desktopCheckTabId: String? = null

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

    /**
     * r403: empties the kept-light list in one step.
     *
     * The list was only ever written from the menu, one site at a time, so a host added months ago could not be
     * removed without visiting that site again and toggling it back. The settings screen now shows the list, and
     * this is the one action that surface needs. It re-syncs the pool for the same reason the toggle does: the
     * filter is applied when a page finishes loading.
     */
    fun clearKeptLightSites() {
        if (_keptLightHosts.value.isEmpty()) return
        _keptLightHosts.value = darkSiteOverrides.replaceHosts(emptySet())
        webViewPool.syncDarkModeSettings()
        _snackbarEvents.tryEmit("Every site follows dark mode again")
    }

    fun removeKeptLightHost(host: String) {
        val updated = darkSiteOverrides.setHostExcluded(host, excluded = false)
        _keptLightHosts.value = updated
        webViewPool.syncDarkModeSettings()
        _snackbarEvents.tryEmit("Removed $host from light-mode list")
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

    /**
     * r364: the Cancel control, and the only thing that stops an endpoint read.
     *
     * The read has no deadline, so this flag is what the poll loop checks between two status reads. The sentence
     * says which of the two states the read was in, because "cancelled" alone leaves the person wondering whether
     * the chat had been read and thrown away.
     */
    fun stopCurrentOperation() {
        val operation = activeOperationJob
        val injection = activeInjectionJob
        if (operation?.isActive != true && injection?.isActive != true) return
        val wasEndpointRead = _uiState.value.isExtracting && !_uiState.value.isManualCaptureActive
        val answered = endpointStatus == "ok"
        val label = _uiState.value.activeTab.customLabel.ifBlank { _uiState.value.activeTab.provider.label }
        captureCancelRequested = true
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
        _snackbarEvents.tryEmit(
            if (wasEndpointRead) {
                com.multiai.browser.scraper.DataLayerBudget.cancelMessage(label, answered)
            } else {
                "Stopped the active operation"
            }
        )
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
                
                _snackbarEvents.tryEmit(
                    "Stopping the summary. Saving the chat itself as a file ($turnCount turns)..."
                )
                
                // Run extraction script immediately to get whatever is harvested
                val profile = scraperConfigRepository.getProfile(
                    providerId = currentTab.provider.id,
                    currentUrl = currentTab.currentUrl
                )
                
                val extractionScriptResult = withTimeoutOrNull(5_000L) {
                    webViewPool.evaluateJavascriptAsync(
                        activeTabId,
                        TranscriptExtractor.buildExtractionScript(profile, healedSelectorFor(profile.providerId))
                    )
                }
                
                if (extractionScriptResult.isNullOrBlank()) {
                    _snackbarEvents.tryEmit("No turns captured yet")
                    return@launch
                }
                
                val transcript = try {
                    TranscriptExtractor.parseEvaluateJavascriptResult(
                        rawEvalResult = extractionScriptResult,
                        providerId = currentTab.provider.id,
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
                    "Captured ${transcript.messages.size} messages from ${currentTab.provider.id}" +
                        " (selectors: ${transcript.matchedSelectorVersion ?: "profile default"})" +
                        " (tier: ${transcript.matchedTier ?: "unknown"})"
                )
                // r277: the page's own proposal, kept when the structural fallback is what read it.
                maybeHealSelector(currentTab.provider.id, transcript)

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
                    ConversationSave.insertThenRecord(
                        transcriptFilePath = exportResult.internalFilePath,
                        insert = {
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
                        },
                        record = { row -> persistAttachmentSidecar(currentTab.tabId, row) }
                    )
                }
                
                val suggestedName = transcriptExporter.buildChatMarkdownFileName(
                    providerName = currentTab.provider.label,
                    timestampMs = timestampMs
                )
                if (launchCreateMarkdownDocument != null) {
                    val content = withContext(Dispatchers.IO) {
                        runCatching { File(exportResult.internalFilePath).readText(Charsets.UTF_8) }
                            .getOrElse { transcript.markdownContent }
                    }
                    handMarkdownToPicker(suggestedName, content, currentTab.provider.label)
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
     * Asks the provider for its model list and reports what would actually be sent.
     *
     * This used to echo the configured model back, because [SupportedModelsResult] had no producer: the
     * settings screen said "Fetch Supported Models" and the answer was the setting itself. The list now
     * comes from the provider ([CompressionService.listModels]), and a provider that cannot list keeps the
     * model already configured and says so in one line ([ModelDiscovery.resolve]).
     *
     * Nothing here writes a model back into the profile: discovery reports, the user chooses. Switching a
     * saved model on the user's behalf would be the same silent-change bug as the Settings Save that reset
     * fields nobody touched (r237).
     */
    fun fetchSupportedModels(
        profile: ApiProfile,
        onResult: (SupportedModelsResult?, String?) -> Unit
    ) {
        viewModelScope.launch {
            val result = compressionService.listModels(profile)
            val fallbackModel = profile.modelName.trim().ifEmpty {
                CompressionSettings.presetById(profile.providerId)?.modelName.orEmpty()
                    .ifEmpty { profile.providerFormat.defaultModel }
            }
            val resolution = ModelDiscovery.resolve(
                result = result,
                configuredModel = profile.modelName,
                fallbackModel = fallbackModel
            )
            when (result) {
                is SupportedModelsResult.Success -> onResult(
                    SupportedModelsResult.Success(resolution.models),
                    null
                )
                is SupportedModelsResult.Error -> onResult(
                    SupportedModelsResult.Error(resolution.message),
                    null
                )
            }
        }
    }

    /**
     * The tool calls waiting for a decision. Always empty in this build: nothing offers a tool, so nothing
     * can be called. The accessor exists so R04b's approval sheet has one place to read from, and so a test
     * can prove a recorded call never leaves [com.multiai.browser.scraper.ToolCallState.AWAITING_APPROVAL].
     */
    fun pendingToolApprovals(): List<PendingToolApproval> = toolApprovals.pending()

    /**
     * R05: connects to one remote MCP server, lists its tools and registers them beside the built-in tool.
     *
     * Reference: OmniAndroid `mcp/McpClient.kt:32` `connect()`, `:42` `listTools()`. The status line is the
     * whole user-visible result: a server that answers with no tools says so rather than looking connected.
     */
    fun connectMcpServer(url: String, transportName: String) {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) {
            _uiState.update { it.copy(mcpStatusMessage = "Enter the server's URL first.", mcpToolNames = emptyList()) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(mcpStatusMessage = "Connecting…", mcpToolNames = emptyList()) }
            val config = McpServerConfig(
                name = trimmed,
                url = trimmed,
                transport = McpTransportKind.fromWire(transportName)
            )
            try {
                mcpClient?.close()
                val client = McpClient(config, McpClient.transportFor(mcpHttpClient, config))
                client.connect()
                val tools = client.listTools()
                mcpClient = client
                mcpRegistry = McpTools.registryFor(client, tools)
                val names = McpTools.namesOf(tools)
                _uiState.update {
                    it.copy(
                        mcpStatusMessage = if (tools.isEmpty()) {
                            "Connected. The server offers no tools."
                        } else {
                            "Connected. " + tools.size + " tools: " + names.joinToString(", ")
                        },
                        mcpToolNames = names
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mcpClient = null
                mcpRegistry = ToolRegistry.EMPTY
                _uiState.update {
                    it.copy(
                        mcpStatusMessage = e.localizedMessage?.takeIf { it.isNotBlank() }
                            ?: "The MCP server could not be reached.",
                        mcpToolNames = emptyList()
                    )
                }
            }
        }
    }

    /**
     * R05b: loads a marketplace list from a URL the user supplies.
     *
     * Reference: OmniAndroid `ui/MainViewModel.kt:3839` `refreshMcpMarket(url)` — the same three guards (no
     * URL, not http(s), empty answer), the same "no servers in it" outcome, and the same rule that the
     * catalog is never bundled in the app.
     */
    fun loadMcpMarket(url: String) {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) {
            _uiState.update { it.copy(mcpMarketStatus = "Enter a marketplace list URL first.") }
            return
        }
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            _uiState.update { it.copy(mcpMarketStatus = "The marketplace list address must be an http or https URL.") }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(mcpMarketStatus = "Loading…", mcpMarketEntries = emptyList(), mcpMarketCatalogUrl = trimmed)
            }
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val request = okhttp3.Request.Builder().url(trimmed).get().build()
                    mcpHttpClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            throw IllegalStateException("HTTP " + response.code + " loading the list")
                        }
                        response.body?.string().orEmpty()
                    }
                }
            }
            outcome.onSuccess { body ->
                runCatching { McpMarketCatalog.parse(body) }
                    .onSuccess { entries ->
                        _uiState.update {
                            it.copy(
                                mcpMarketEntries = entries,
                                mcpMarketStatus = if (entries.isEmpty()) {
                                    "That list has no servers in it."
                                } else {
                                    entries.size.toString() + " servers in the list."
                                }
                            )
                        }
                    }
                    .onFailure { failure ->
                        _uiState.update { it.copy(mcpMarketStatus = failure.message ?: "That list could not be read.") }
                    }
            }.onFailure { failure ->
                _uiState.update {
                    it.copy(mcpMarketStatus = failure.message ?: "Could not load the marketplace list.")
                }
            }
        }
    }

    /**
     * R05b: installs one entry, which means writing its URL and transport into settings and nothing else.
     *
     * No connect, no approval, no tool registered: the tools of an entry the user has not connected cannot
     * reach the registry, and the registry is only consulted when a request is built with the switch on.
     * Reference: OmniAndroid `ui/MainViewModel.kt:3885` `installMcpMarketEntry`, whose refusal sentence is
     * shown verbatim before anything is written.
     */
    fun installMcpMarketEntry(entryId: String) {
        val entry = _uiState.value.mcpMarketEntries.firstOrNull { it.id == entryId }
        if (entry == null) {
            _uiState.update { it.copy(mcpMarketStatus = "That entry is not in the loaded list any more.") }
            return
        }
        when (val plan = McpMarketInstall.plan(entry)) {
            is McpInstallPlan.Refused -> {
                _uiState.update { it.copy(mcpMarketStatus = "Not installed: " + plan.reason) }
            }
            is McpInstallPlan.Installable -> {
                val current = settingsRepository.getCurrent()
                settingsRepository.saveSettings(
                    current.copy(
                        mcpServerUrl = plan.config.url,
                        mcpTransport = plan.config.transport.wireName
                    )
                )
                _uiState.update {
                    it.copy(mcpMarketStatus = "Installed " + entry.name + ". Press Connect to use it.")
                }
            }
        }
    }

    /**
     * R08: remembers a note the user typed, stamped with the tab he typed it in.
     *
     * turnIndex 0 means "typed by hand, not taken from a turn" — there is no silent extraction anywhere in
     * this build, so a memory always has a person behind it.
     */
    fun rememberMemory(content: String) {
        val tab = _uiState.value.activeTab
        viewModelScope.launch {
            val id = memoryService.remember(
                content = content,
                providerId = tab.provider.id,
                providerLabel = tab.customLabel,
                tabId = tab.tabId,
                turnIndex = 0,
                sourceUrl = tab.currentUrl
            )
            _uiState.update {
                it.copy(
                    memoryStatus = if (id > 0L) {
                        "Remembered."
                    } else {
                        "Nothing was saved: the note was empty."
                    }
                )
            }
            refreshMemories()
        }
    }

    fun forgetMemory(id: Long) {
        viewModelScope.launch {
            memoryService.forget(id)
            _uiState.update { it.copy(memoryStatus = "Deleted.") }
            refreshMemories()
        }
    }

    fun forgetAllMemories() {
        viewModelScope.launch {
            memoryService.forgetAll()
            _uiState.update { it.copy(memoryStatus = "All memories deleted.") }
            refreshMemories()
        }
    }

    private suspend fun refreshMemories() {
        val memories = memoryService.all()
        _uiState.update { it.copy(memories = memories) }
    }

    /** Closes the session and drops its tools, so a disconnected server is not declared to a provider. */
    fun disconnectMcpServer() {
        viewModelScope.launch {
            runCatching { mcpClient?.close() }
            mcpClient = null
            mcpRegistry = ToolRegistry.EMPTY
            _uiState.update { it.copy(mcpStatusMessage = "Disconnected.", mcpToolNames = emptyList()) }
        }
    }

    /** The user said yes to the call on screen. Reference: the true branch of ChatTurnEngine.kt:162. */
    fun approvePendingToolCall() {
        pendingToolDecision?.complete(ToolApprovalDecision.APPROVED)
    }

    /** The user said no. Reference: the false branch of ChatTurnEngine.kt:162, which returns a failure. */
    fun denyPendingToolCall() {
        pendingToolDecision?.complete(ToolApprovalDecision.DENIED)
    }

    fun getEditableScraperProfilesJson(): String {
        return scraperConfigRepository.getEditableJsonText()
    }

    /**
     * r325: the reason the selector file was rejected the last time it was read, or null.
     *
     * Reads the file that is on disk now rather than a cached answer: the Settings screen shows the file's own
     * text, and a warning about an older version of it would be a statement about something the user can no
     * longer see. Nothing is stored - the value comes from `ScraperConfigRepository.lastLoadWarning`, which the
     * next successful load, save or reset clears.
     */
    fun scraperConfigWarning(): String? {
        val reloadFailure = runCatching {
            scraperConfigRepository.loadConfig(forceReload = true)
        }.exceptionOrNull()
        // Both files unreadable is a worse case than a rejected edit, and it has no repository warning to
        // carry: the exception is the reason, so it is the reason the row shows.
        return reloadFailure?.localizedMessage ?: scraperConfigRepository.lastLoadWarning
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

    fun reloadBypassCacheActiveTab() {
        val active = _uiState.value.activeTab
        _uiState.update { state ->
            val current = state.tabs[active.tabId] ?: return@update state
            state.copy(tabs = state.tabs + (active.tabId to current.copy(connectionError = null)))
        }
        webViewPool.reloadBypassCache(active.tabId)
        _snackbarEvents.tryEmit("Reloaded ${active.customLabel} without cache")
    }

    fun resetActiveTabToProviderHome() {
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
                        currentUrl = active.provider.url,
                        activeChainId = null,
                        nextHopNumber = 1,
                        previousHandoffBrief = null,
                        activeChainSourceKey = CompressionService.normalizeConversationChainKey(active.provider.url),
                        pendingChainContinuation = false,
                        connectionError = null,
                        liveContextCharCount = 0
                    )
                )
            )
        }
        schedulePersistSession()
        viewModelScope.launch {
            webViewPool.loadHome(active.tabId, active.provider)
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
                tab.provider == sourceTab.provider &&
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

    /**
     * r240: the one Save control a running capture shows, in the top bar and on the hint pill.
     *
     * It continues whichever press started the capture instead of assuming a download. A capture
     * started by Summarize finishes as a summary, one started by Extract & Transfer finishes as a
     * handoff, and only one started by Download Chat as Markdown writes a file. The press that was
     * already made is the user's answer to "what does Save mean here", so nothing is asked twice.
     */
    fun saveManualCapture() {
        val session = manualCaptureSession ?: return
        if (session.tabId != _uiState.value.activeTabId) {
            // The capture lives on the tab that was active when it started; finishing it from
            // another tab would assemble a different conversation's transcript.
            _snackbarEvents.tryEmit("Switch back to that tab to save its capture.")
            return
        }
        val route = CaptureIntentRules.saveRoute(session.intent)
        if (route.downloadRawTranscript) {
            downloadActiveTabAsMarkdown()
        } else {
            runExtractAndCompress(
                targetTabId = session.tabId,
                openTargetPicker = route.openTargetPicker
            )
        }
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
            providerId = activeTab.provider.id,
            currentUrl = activeTab.currentUrl
        )
        // R06b: this path is not wrapped by the in-page protocol. A re-injected brief comes from a saved
        // transcript, so there is no live source page for the one tool to read, and a preamble offering a tool
        // that answers nothing is worse than no preamble.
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
                    // r372: written beside the target and renamed, so a merge cut off part way cannot leave a file
                    // that claims to be a whole conversation.
                    com.multiai.browser.data.export.AtomicFileWrite.write(target, result.markdown)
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
            // r309: the row first, the record second, and the record's writer only ever receives the row the
            // insert returned. A merged file whose row was never written leaves no record behind, and the
            // order cannot be reversed without the id not existing yet.
            val rowWritten = withContext(Dispatchers.IO) {
                try {
                    ConversationSave.insertThenRecord(
                        transcriptFilePath = file.absolutePath,
                        insert = {
                            transcriptDao.insert(entity)
                        },
                        record = { row -> writeMergedAttachmentSidecar(row, first, second) }
                    )
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                }
            }
            if (!rowWritten) {
                // The merged file was made in this call out of two sources that are still where they were,
                // so a merge that never became a conversation leaves no file behind. Merging again rebuilds
                // it; neither capture is touched.
                runCatching { file.delete() }
                _snackbarEvents.tryEmit("Could not save the merged conversation. Nothing was merged.")
                return@launch
            }
            _snackbarEvents.tryEmit(
                "Merged into one transcript: ${result.turnCount} turns, " +
                    "${result.addedFromSecond} added from the second capture."
            )
        }
    }

    /**
     * r308: the one place a saved conversation is deleted.
     *
     * Before this round there was no such place: [ChatTranscriptDao.deleteById] existed and nothing called
     * it, so a conversation stayed in Saved Briefs for as long as the app was installed and its attachment
     * record had no reason to ever go. This is the delete site, and the record goes with the row.
     *
     * The row is deleted first and the record second, on purpose. A record whose conversation still exists
     * cannot be rebuilt, so it is never removed on the strength of a row delete that has not happened: a
     * failed row delete leaves both, and only a failed record delete leaves the orphan, which nothing can
     * read because every reader takes its path from a row.
     *
     * r345: the row's files go too. The Markdown this app wrote for the conversation, and the raw copy beside
     * it, are the chat; leaving them behind after the row is gone means the person who deleted a saved chat
     * still has its transcript on the phone, which is the app disagreeing with itself. The paths come from
     * [SavedTranscriptDeletion.pathsOf], which is [TranscriptSelection.filesOf] for one row, so this delete and
     * the selection delete cannot disagree about what a chat owns.
     */
    fun deleteSavedConversation(transcript: ChatTranscriptEntity) {
        viewModelScope.launch {
            val rowDeleted = withContext(Dispatchers.IO) {
                try {
                    transcriptDao.deleteById(transcript.id)
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                }
            }
            if (!rowDeleted) {
                _snackbarEvents.tryEmit("Could not delete that conversation. Nothing was removed.")
                return@launch
            }
            // A tab whose saved path is gone must not append to a record that no longer has a row, and a
            // selection sheet already holding this conversation must not be able to export it.
            transcriptPathsByTab.entries.removeAll { it.value.transcriptFilePath == transcript.transcriptFilePath }
            bulkExportCandidates = bulkExportCandidates.filterNot { it.id == transcript.id }
            val recordDeleted = withContext(Dispatchers.IO) {
                AttachmentSidecar.delete(transcript.transcriptFilePath, conversationRowDeleted = true)
            }
            // r345: the files the row points at, by the selection delete's own rule, so deleting one chat and
            // deleting a selection of one chat leave the phone in the same state.
            val outcome = withContext(Dispatchers.IO) {
                SavedTranscriptDeletion.remove(
                    paths = SavedTranscriptDeletion.pathsOf(transcript),
                    exists = { path -> File(path).isFile },
                    delete = { path -> File(path).delete() }
                )
            }
            DiagnosticRecorder.logSync(
                "CONVERSATION_DELETE",
                transcript.providerLabel + ": row deleted, attachment record " +
                    (if (recordDeleted) "deleted" else "absent") + ", files removed " +
                    outcome.removed.size + ", failed " + outcome.failed.size +
                    ", already gone " + outcome.absent.size
            )
            _snackbarEvents.tryEmit(SavedTranscriptDeletion.sentence(recordDeleted, outcome))
        }
    }

    /**
     * r343: delete the rows the person selected, and the transcript files those rows point at.
     *
     * r345: the single-row delete now removes the same files for one row, through [SavedTranscriptDeletion], so the
     * two deletes agree instead of differing by how many rows were picked. Each row is deleted before its files, for
     * the reason the single delete gives: a record whose conversation still exists cannot be rebuilt, an orphan file
     * can be deleted again.
     */
    fun deleteSavedConversations(transcripts: List<ChatTranscriptEntity>) {
        if (transcripts.isEmpty()) return
        viewModelScope.launch {
            var deleted = 0
            var filesRemoved = 0
            var filesFailed = 0
            for (transcript in transcripts) {
                val rowDeleted = withContext(Dispatchers.IO) {
                    try {
                        transcriptDao.deleteById(transcript.id)
                        true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        false
                    }
                }
                if (!rowDeleted) continue
                deleted += 1
                transcriptPathsByTab.entries.removeAll { it.value.transcriptFilePath == transcript.transcriptFilePath }
                bulkExportCandidates = bulkExportCandidates.filterNot { it.id == transcript.id }
                val files = TranscriptSelection.filesOf(listOf(transcript))
                val outcome = withContext(Dispatchers.IO) {
                    AttachmentSidecar.delete(transcript.transcriptFilePath, conversationRowDeleted = true)
                    var removed = 0
                    var failed = 0
                    for (path in files) {
                        val file = File(path)
                        if (!file.isFile) continue
                        if (file.delete()) removed += 1 else failed += 1
                    }
                    removed to failed
                }
                filesRemoved += outcome.first
                filesFailed += outcome.second
            }
            DiagnosticRecorder.logSync(
                "CONVERSATION_DELETE_MANY",
                "asked ${transcripts.size}, rows deleted $deleted, files removed $filesRemoved, files failed $filesFailed"
            )
            _snackbarEvents.tryEmit(
                when {
                    deleted == 0 -> "Could not delete those conversations. Nothing was removed."
                    filesFailed > 0 ->
                        "Deleted $deleted saved chat${if (deleted == 1) "" else "s"}; $filesFailed file" +
                            "${if (filesFailed == 1) "" else "s"} could not be removed."
                    else ->
                        "Deleted $deleted saved chat${if (deleted == 1) "" else "s"} and $filesRemoved file" +
                            "${if (filesRemoved == 1) "" else "s"}."
                }
            )
        }
    }

    /**
     * r343: the selection as one Markdown file, in library order, so a batch leaves the app as one document instead of
     * one share per chat.
     */
    fun exportSavedTranscripts(transcripts: List<ChatTranscriptEntity>) {
        if (transcripts.isEmpty()) return
        val stamp = java.text.SimpleDateFormat("MMM d, yyyy HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(System.currentTimeMillis()))
        val content = buildString {
            append("# MultiAI saved chats\n\n")
            append("${transcripts.size} conversation${if (transcripts.size == 1) "" else "s"} exported ")
            append(stamp)
            append("\n")
            for (row in transcripts) {
                append("\n\n---\n\n")
                append("## ${row.pageTitle.ifBlank { row.providerLabel }}\n\n")
                append("_${row.providerLabel} · ${row.messageCount} messages_\n\n")
                val body = if (row.transcriptFilePath.isNotBlank()) {
                    runCatching { File(row.transcriptFilePath).readText(Charsets.UTF_8) }.getOrNull()
                } else null
                append(body ?: row.previewText)
            }
        }
        val name = TranscriptSelection.exportFileName(transcripts.size, System.currentTimeMillis())
        if (handMarkdownToPicker(name, content, "Saved chats")) return
        _snackbarEvents.tryEmit("Could not open the file picker for the export")
    }

    fun exportOrShareSavedTranscript(transcript: ChatTranscriptEntity) {
        val suggestedName = transcriptExporter.buildChatMarkdownFileName(
            providerName = transcript.providerLabel,
            timestampMs = transcript.createdAtEpochMs
        )
        val content = if (transcript.transcriptFilePath.isNotBlank()) {
            runCatching { File(transcript.transcriptFilePath).readText(Charsets.UTF_8) }.getOrElse { transcript.previewText }
        } else {
            transcript.previewText
        }
        if (handMarkdownToPicker(suggestedName, content, transcript.providerLabel)) return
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

    /**
     * r346: the saved conversation as a PDF.
     *
     * The document is the saved Markdown, laid out: [PdfBlocks] turns that file into the blocks a page can
     * hold, [PdfLayout] decides where each line falls and where a break may land, and [TranscriptPdfWriter]
     * draws what the layout returned. Nothing is re-read from the page and nothing is invented here, so the
     * PDF says what the Markdown says - the same title, the same provider and date, the same turns.
     *
     * A row whose file is gone says so instead of writing a PDF with a title and no conversation: the layout
     * of an empty document would be a page claiming to be a chat.
     */
    fun exportSavedTranscriptAsPdf(transcript: ChatTranscriptEntity) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val name = transcriptExporter.buildChatPdfFileName(
                providerName = transcript.providerLabel,
                timestampMs = transcript.createdAtEpochMs
            )
            // The file is read off the main thread: a long conversation is a large file, and laying it out is
            // the work this round added, not a reason to block the list it was tapped in.
            val markdown = withContext(Dispatchers.IO) {
                if (transcript.transcriptFilePath.isNotBlank()) {
                    runCatching { File(transcript.transcriptFilePath).readText(Charsets.UTF_8) }.getOrNull()
                } else {
                    null
                }
            }
            if (markdown.isNullOrBlank()) {
                _snackbarEvents.tryEmit("The transcript file is not on disk, so there is nothing to lay out.")
                return@launch
            }
            val written = withContext(Dispatchers.IO) {
                runCatching {
                    val geometry = PdfLayout.Geometry()
                    val layout = PdfLayout.layout(
                        blocks = PdfBlocks.fromMarkdown(markdown),
                        geometry = geometry,
                        measure = TranscriptPdfWriter.measure(geometry)
                    )
                    val file = File(File(app.cacheDir, "exports").apply { mkdirs() }, name)
                    TranscriptPdfWriter.write(layout, file)
                    file to layout.pages.size
                }.getOrNull()
            }
            if (written == null) {
                _snackbarEvents.tryEmit("Could not lay out that conversation as a PDF.")
                return@launch
            }
            val (file, pages) = written
            val uri = runCatching {
                FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
            }.getOrNull()
            if (uri == null) {
                _snackbarEvents.tryEmit("The PDF was written but could not be shared.")
                return@launch
            }
            _snackbarEvents.tryEmit(
                "PDF ready: " + pages + " page" + (if (pages == 1) "" else "s") + "."
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(shareIntent, "Share $name").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(chooser)
        }
    }

    /**
     * r347: the saved conversation as one image, or as several when it is too tall for one.
     *
     * The rule that decides how many is [ImageLayout], which is pure and tested: it packs the turns into
     * images at turn boundaries, caps each image by the pixel budget and the viewer limit, and refuses - with
     * a sentence naming the limit - when a single turn is taller than any image may be. This method measures
     * nothing and decides nothing: it reads the file, asks the renderer for a plan, writes one part at a time
     * and shares them. A refusal is shown to the person and nothing is written, because a cut conversation that
     * looks whole is the failure this round is about.
     *
     * r348: the parts are drawn, written and recycled one at a time ([ImageRenderLoop]). Holding them all was
     * the difference between an export and an out-of-memory crash on a long chat - see
     * [TranscriptImageRenderer] for the arithmetic.
     */
    fun exportSavedTranscriptAsImage(transcript: ChatTranscriptEntity) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val markdown = withContext(Dispatchers.IO) {
                if (transcript.transcriptFilePath.isNotBlank()) {
                    runCatching { File(transcript.transcriptFilePath).readText(Charsets.UTF_8) }.getOrNull()
                } else {
                    null
                }
            }
            if (markdown.isNullOrBlank()) {
                _snackbarEvents.tryEmit("The transcript file is not on disk, so there is nothing to draw.")
                return@launch
            }
            val rendered = withContext(Dispatchers.IO) {
                runCatching { TranscriptImageRenderer.plan(PdfBlocks.fromMarkdown(markdown)) }.getOrNull()
            }
            when (rendered) {
                null -> {
                    _snackbarEvents.tryEmit("Could not draw that conversation as an image.")
                }
                is TranscriptImageRenderer.Refused -> {
                    DiagnosticRecorder.logSync("IMAGE_EXPORT_REFUSED", rendered.refusal.message)
                    _snackbarEvents.tryEmit(rendered.refusal.message)
                }
                is TranscriptImageRenderer.Planned -> {
                    val names = transcriptExporter.buildChatImageFileNames(
                        providerName = transcript.providerLabel,
                        timestampMs = transcript.createdAtEpochMs,
                        count = rendered.parts.size
                    )
                    val files = withContext(Dispatchers.IO) {
                        runCatching {
                            val dir = File(app.cacheDir, "exports").apply { mkdirs() }
                            val written = ArrayList<File>()
                            // One part in memory at a time: drawn, compressed, recycled, and only then the next.
                            ImageRenderLoop.run(
                                count = rendered.parts.size,
                                draw = { index -> TranscriptImageRenderer.drawPart(rendered, index) },
                                emit = { index, bitmap ->
                                    val file = File(dir, names[index])
                                    file.outputStream().use { out ->
                                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                                    }
                                    written.add(file)
                                },
                                release = { bitmap -> bitmap.recycle() }
                            )
                            written
                        }.getOrNull()
                    }
                    if (files.isNullOrEmpty()) {
                        _snackbarEvents.tryEmit("Could not write the images.")
                        return@launch
                    }
                    val uris = files.mapNotNull { file ->
                        runCatching {
                            FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
                        }.getOrNull()
                    }
                    if (uris.isEmpty()) {
                        _snackbarEvents.tryEmit("The images were written but could not be shared.")
                        return@launch
                    }
                    _snackbarEvents.tryEmit(
                        if (uris.size == 1) {
                            "Image ready."
                        } else {
                            uris.size.toString() + " images ready, one per part."
                        }
                    )
                    val shareIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                        type = "image/png"
                        putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    val chooser = Intent.createChooser(shareIntent, "Share images").apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    app.startActivity(chooser)
                }
            }
        }
    }

    fun exportSavedTranscriptAsHtml(transcript: ChatTranscriptEntity) {
        exportSavedTranscriptFormatted(
            transcript = transcript,
            extension = "html",
            mimeType = "text/html"
        ) { md ->
            MultiFormatExporter.toHtml(
                markdown = md,
                providerLabel = transcript.providerLabel,
                sourceUrl = transcript.sourceUrl
            )
        }
    }

    fun exportSavedTranscriptAsJson(transcript: ChatTranscriptEntity) {
        exportSavedTranscriptFormatted(
            transcript = transcript,
            extension = "json",
            mimeType = "application/json"
        ) { md ->
            MultiFormatExporter.toJson(
                markdown = md,
                providerLabel = transcript.providerLabel,
                sourceUrl = transcript.sourceUrl,
                savedAtMs = transcript.createdAtEpochMs
            )
        }
    }

    private fun exportSavedTranscriptFormatted(
        transcript: ChatTranscriptEntity,
        extension: String,
        mimeType: String,
        transform: (String) -> String
    ) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val markdown = withContext(Dispatchers.IO) {
                if (transcript.transcriptFilePath.isNotBlank()) {
                    runCatching { File(transcript.transcriptFilePath).readText(Charsets.UTF_8) }.getOrNull()
                } else {
                    null
                }
            }
            if (markdown.isNullOrBlank()) {
                _snackbarEvents.tryEmit("The transcript file is not on disk.")
                return@launch
            }
            val safeProvider = transcript.providerLabel
                .replace(Regex("[^A-Za-z0-9]+"), "_")
                .trim('_')
                .ifBlank { "AI" }
            val fileName = "Chat_${safeProvider}_${transcriptExporter.buildTimestampString(transcript.createdAtEpochMs)}.$extension"
            val payload = withContext(Dispatchers.Default) { transform(markdown) }
            val exported = withContext(Dispatchers.IO) {
                transcriptExporter.exportBinaryDownload(
                    fileName = fileName,
                    mimeType = mimeType,
                    bytes = payload.toByteArray(Charsets.UTF_8),
                    publishToDownloads = true,
                    recordHistory = true
                )
            }
            _snackbarEvents.tryEmit(
                if (exported.publicDownloadUri != null) {
                    "Saved ${exported.fileName} to Downloads."
                } else {
                    "Saved ${exported.fileName}."
                }
            )
            val uri = runCatching {
                FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", File(exported.internalFilePath))
            }.getOrNull()
            if (uri != null) {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, exported.fileName)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val chooser = Intent.createChooser(shareIntent, "Share ${exported.fileName}").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { app.startActivity(chooser) }
            }
        }
    }

    fun copyActiveChatUrl() {
        val rawUrl = webViewPool.getTabUrl(_uiState.value.activeTabId) ?: _uiState.value.activeTab.currentUrl
        val activeUrl = UrlPrivacyCleaner.stripTrackers(rawUrl)
        val app = getApplication<Application>()
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("AI Chat URL", activeUrl))
        _snackbarEvents.tryEmit("Copied clean chat URL")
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
            providerId = activeTab.provider.id,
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
            providerId = targetTab.provider.id,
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
                // r364: no deadline around the capture. It ends when it has the transcript, when the page says
                // it failed, or when the person cancels - never on a clock. His words: any chat can be captured
                // however long it is, and the Cancel control is the way out.
                val outcome = obtainTranscript(
                    tabId = targetTab.tabId,
                    providerId = targetTab.provider.id,
                    providerLabel = targetTab.customLabel,
                    fallbackUrl = targetTab.currentUrl,
                    fallbackTitle = targetTab.title,
                    profile = profile,
                    timestampMs = timestampMs,
                    chainId = chainId,
                    hopNumber = hopNumber,
                    intent = CaptureIntent.DOWNLOAD
                )

                // Manual capture has only started: the instruction is on screen and the user is
                // scrolling, so there is no transcript to save yet.
                if (outcome is ExtractionOutcome.CaptureStarted) return@launch
                // r329: the page is not the provider's, so the read never started. Say which page and why.
                if (outcome is ExtractionOutcome.Refused) {
                    _uiState.update { it.copy(isExtracting = false, compressionStatusMessage = null) }
                    _snackbarEvents.tryEmit(outcome.refusal.sentence())
                    return@launch
                }
                removeExtractionHelpers(targetTab.tabId)
                val transcript = (outcome as? ExtractionOutcome.Ready)?.transcript
                
                if (outcome is ExtractionOutcome.Failed) {
                    _snackbarEvents.tryEmit(outcome.reason)
                    return@launch
                }
                if (transcript == null) {
                    // r358: reaching this means no route produced a transcript and none of them said why,
                    // which is itself a fact worth logging. r364: and there is no clock left to blame, so the
                    // sentence names the one fact instead of a timeout that did not happen.
                    DiagnosticRecorder.logSync("CAPTURE_NO_TRANSCRIPT", "no outcome carried a reason")
                    _snackbarEvents.tryEmit(
                        com.multiai.browser.scraper.CaptureOutcome.reasonFor(
                            providerLabel = targetTab.customLabel.ifBlank { targetTab.provider.label },
                            endpointAnswered = false,
                            endpointMessageCount = 0,
                            scrollRan = false,
                            scrollMessageCount = 0
                        )
                    )
                    return@launch
                }

                // A streamed transcript was never held in memory, so the page-versus-capture count
                // cannot be compared here. Its completeness signal is whether the user reached the
                // top, which the capture reported when it was finalised.
                if (transcript.streamedTurnCount == 0) {
                    val verdict = assessTranscript(targetTab.tabId, profile, transcript)
                    if (!verdict.complete) {
                        // r312: the sentence is the verdict's, so a page whose turns could not be read
                        // is told that instead of being told to scroll.
                        // r364: there is no timeout any more, so the verdict's sentence is the whole refusal.
                        _snackbarEvents.tryEmit(
                            describeRefusal(
                                com.multiai.browser.scraper.TranscriptCompleteness.refusalMessage(verdict),
                                verdict
                            )
                        )
                        return@launch
                    }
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
                    ConversationSave.insertThenRecord(
                        transcriptFilePath = rawExport.internalFilePath,
                        insert = {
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
                        },
                        record = { row -> persistAttachmentSidecar(targetTab.tabId, row) }
                    )
                }

                // r377: the person who just pressed save is told, in the file's own words, when the capture lost
                // pages. A complete capture carries no note, which is how a notice from an earlier save is cleared.
                rememberCaptureShortfall(transcript)

                val suggestedName = transcriptExporter.buildChatMarkdownFileName(
                    providerName = targetTab.provider.label,
                    timestampMs = timestampMs
                )
                // r280: the same conversation as a document a person would keep. The transcript above is
                // unchanged - everything that reads it (the brief, the handoff, the database row) keeps
                // reading the same bytes - and this is written beside it, carrying its own completeness
                // verdict and the reason for it instead of leaving that to a file name.
                lastTranscript = transcript
                // r300: the document carries what this tab's rotation actually did with any files.
                val documentFacts = com.multiai.browser.data.export.ConversationDocument
                    .factsFrom(transcript, timestampMs)
                    .copy(attachments = attachmentLogFor(targetTab.tabId))
                // r389: a streamed capture keeps its turns in the file, so a document built from the transcript in
                // memory would be an empty shell beside a full transcript. For those runs the transcript file is the
                // artifact, and saying so is better than writing a document with no conversation in it.
                val documentResult = if (transcript.streamedTurnCount > 0) {
                    DiagnosticRecorder.logSync(
                        "CONVERSATION_DOCUMENT_SKIPPED",
                        targetTab.provider.id + ": streamed capture, the transcript file is the artifact"
                    )
                    null
                } else {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            transcriptExporter.exportBinaryDownload(
                                fileName = com.multiai.browser.data.export.ConversationDocument
                                    .fileName(documentFacts),
                                mimeType = "text/markdown",
                                bytes = com.multiai.browser.data.export.ConversationDocument
                                    .build(documentFacts)
                                    .toByteArray(Charsets.UTF_8),
                                publishToDownloads = true
                            )
                        }
                    }.getOrNull()
                }
                DiagnosticRecorder.logSync(
                    "CONVERSATION_DOCUMENT",
                    targetTab.provider.id + ": " + documentFacts.completeness.label +
                        " (" + documentFacts.completeness.reason + ")"
                )
                if (launchCreateMarkdownDocument != null) {
                    // Read from disk — avoids holding the entire markdown in memory twice.
                    val content = withContext(Dispatchers.IO) {
                        runCatching { File(rawExport.internalFilePath).readText(Charsets.UTF_8) }
                            .getOrElse { transcript.markdownContent }
                    }
                    handMarkdownToPicker(suggestedName, content, targetTab.provider.label)
                    _snackbarEvents.tryEmit(
                        if (documentResult != null) {
                            "Saved the transcript, and ${documentResult.fileName} as a document"
                        } else {
                            "Saved the transcript. The document could not be written."
                        }
                    )
                } else {
                    // r390: the destination is the one the exporter actually used, and "to Downloads" was wrong
                    // twice over. A transcript is published to Documents/MultiAI (r229), and a streamed or manual
                    // capture's rawExport is the file the bridge already wrote, so it has no public copy at all.
                    val transcriptWhere = rawExport.publicLocation?.let { "to $it" } ?: "inside the app only"
                    val documentWhere = when {
                        documentResult == null -> null
                        documentResult.publicLocation != null -> "to " + documentResult.publicLocation
                        else -> "inside the app only"
                    }
                    _snackbarEvents.tryEmit(
                        when {
                            documentResult != null && documentWhere == transcriptWhere ->
                                "Saved ${rawExport.fileName} and ${documentResult.fileName} $transcriptWhere"
                            documentResult != null ->
                                "Saved ${rawExport.fileName} $transcriptWhere, and " +
                                    "${documentResult.fileName} $documentWhere"
                            else -> "Saved ${rawExport.fileName} $transcriptWhere"
                        }
                    )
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

    /**
     * r279: every stored conversation in one archive.
     *
     * Each row is read from disk exactly as it was stored, and each one gets its own completeness verdict
     * from that file (see [com.multiai.browser.data.export.BulkExport.assess]) - a batch does not have a
     * completeness, the conversations in it do. The archive itself is built off the main thread and written
     * through the same MediaStore path a single download uses.
     */
    /**
     * r295: the bulk export now starts with a choice.
     *
     * This function gathers the stored conversations once - the same gather the archive is built from, so
     * there is one source of truth for "which conversations exist" - and opens the selection sheet with
     * everything checked. The archive itself is built in [confirmBulkExport] from that same list, filtered
     * by the boxes the user left checked; nothing here writes a file.
     *
     * A conversation whose stored file cannot be read is kept in the list with the read error attached, so
     * the sheet can say so and the manifest can record it. It is never dropped, and never filed as empty.
     */
    fun exportAllTranscripts() {
        if (_uiState.value.isExtracting) return
        viewModelScope.launch {
            val stored = withContext(Dispatchers.IO) {
                runCatching { transcriptDao.observeAll().first() }.getOrDefault(emptyList())
            }
            if (stored.isEmpty()) {
                _snackbarEvents.tryEmit("There is nothing to export yet. Save a chat first.")
                return@launch
            }
            val items = withContext(Dispatchers.IO) {
                stored.map { row ->
                    var readError: String? = null
                    val markdown = runCatching {
                        File(row.transcriptFilePath).readText(Charsets.UTF_8)
                    }.getOrElse { error ->
                        readError = error.localizedMessage ?: "the stored file could not be opened"
                        ""
                    }
                    com.multiai.browser.data.export.BulkExportItem(
                        id = row.id,
                        providerId = row.providerId,
                        providerLabel = row.providerLabel,
                        title = row.pageTitle,
                        sourceUrl = row.sourceUrl,
                        createdAtEpochMs = row.createdAtEpochMs,
                        messageCount = row.messageCount,
                        codeBlockCount = row.codeBlockCount,
                        markdown = markdown,
                        readError = readError,
                        // r302: the record a later export can read without a WebView.
                        attachments = AttachmentSidecar.read(row.transcriptFilePath)
                    )
                }
            }
            bulkExportCandidates = items
            val rows = com.multiai.browser.data.export.BulkExportSelection.rows(items)
            _uiState.update {
                it.copy(
                    bulkExportSelection = BulkExportSelectionState(
                        rows = rows,
                        selected = com.multiai.browser.data.export.BulkExportSelection.allSelected(rows)
                    )
                )
            }
        }
    }

    /** r295: one checkbox. */
    fun toggleBulkExportRow(id: Long) {
        _uiState.update { state ->
            val selection = state.bulkExportSelection ?: return@update state
            state.copy(
                bulkExportSelection = selection.copy(
                    selected = com.multiai.browser.data.export.BulkExportSelection.toggle(selection.selected, id)
                )
            )
        }
    }

    /** r295: the select-all box, which clears everything when everything is already checked. */
    fun toggleAllBulkExportRows() {
        _uiState.update { state ->
            val selection = state.bulkExportSelection ?: return@update state
            state.copy(
                bulkExportSelection = selection.copy(
                    selected = com.multiai.browser.data.export.BulkExportSelection
                        .selectAllOrNone(selection.rows, selection.selected)
                )
            )
        }
    }

    fun dismissBulkExportSelection() {
        _uiState.update { it.copy(bulkExportSelection = null) }
    }

    /**
     * r295: build the archive from the boxes that are checked.
     *
     * The candidates are the ones [exportAllTranscripts] gathered; this does not read the database again,
     * so the archive cannot contain a conversation the sheet never showed. The available count travels with
     * the archive, so its manifest and README say "N of M" whenever the selection is partial.
     */
    fun confirmBulkExport() {
        val selection = _uiState.value.bulkExportSelection ?: return
        if (selection.selected.isEmpty()) {
            _snackbarEvents.tryEmit("Nothing is checked, so nothing would be exported. Check a chat first.")
            return
        }
        val items = bulkExportCandidates
        _uiState.update { it.copy(bulkExportSelection = null) }
        viewModelScope.launch {
            val chosen = com.multiai.browser.data.export.BulkExportSelection.selectedItems(items, selection.selected)
            val archive = withContext(Dispatchers.Default) {
                com.multiai.browser.data.export.BulkExport.buildArchive(
                    items = chosen,
                    availableCount = selection.rows.size
                )
            }
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    transcriptExporter.exportBinaryDownload(
                        fileName = archive.fileName,
                        mimeType = "application/zip",
                        bytes = archive.bytes,
                        publishToDownloads = true
                    )
                }
            }.getOrNull()
            DiagnosticRecorder.logSync(
                "BULK_EXPORT",
                archive.conversationCount.toString() + " of " + archive.availableCount + " conversations: " +
                    archive.partialCount + " partial, " + archive.unknownCount + " unknown"
            )
            if (result == null) {
                _snackbarEvents.tryEmit("The archive could not be written. Nothing was exported.")
                return@launch
            }
            // r378: no file says it is whole, so the sentence names the two things the archive can say. The manifest
            // gives each conversation's own reason, which is where the detail belongs.
            _snackbarEvents.tryEmit(
                "Exported " + archive.conversationCount + " of " + archive.availableCount +
                    " conversations to " + result.fileName + ": " +
                    archive.partialCount + " partial, " + archive.unknownCount +
                    " whose files do not say they are whole. The manifest gives each one's reason."
            )
        }
    }

    /**
     * r284: the conversation as images a person could send.
     *
     * The geometry is computed by [com.multiai.browser.data.export.ChatImageLayout] and tested; the
     * renderer only draws the rows it is handed. Nothing is cut silently: when the conversation does not
     * fit, the last page says how many turns are in the image and where the rest is, and every page carries
     * the completeness verdict so an image cannot look whole when the capture was partial.
     */
    fun saveActiveChatAsImage() {
        val state = _uiState.value
        if (state.isExtracting || state.isCompressing) return
        val transcript = lastTranscript
        if (transcript == null || (transcript.messages.isEmpty() && transcript.transcriptFilePath.isBlank())) {
            _snackbarEvents.tryEmit(
                "Save this chat as Markdown first: the image is drawn from the transcript, and there is " +
                    "none yet. Nothing was saved."
            )
            return
        }
        val timestampMs = System.currentTimeMillis()
        viewModelScope.launch {
            _uiState.update { it.copy(compressionStatusMessage = "Drawing this chat as an image...") }
            try {
                if (transcript.messages.isEmpty() && transcript.transcriptFilePath.isNotBlank()) {
                    val markdown = withContext(Dispatchers.IO) {
                        runCatching { File(transcript.transcriptFilePath).readText(Charsets.UTF_8) }.getOrNull()
                    }
                    if (markdown.isNullOrBlank()) {
                        _snackbarEvents.tryEmit("The transcript file is empty or unreadable, so no image was saved.")
                        return@launch
                    }
                    val rendered = withContext(Dispatchers.Default) {
                        runCatching { TranscriptImageRenderer.plan(PdfBlocks.fromMarkdown(markdown)) }.getOrNull()
                    }
                    when (rendered) {
                        null -> _snackbarEvents.tryEmit("Could not draw that conversation as an image.")
                        is TranscriptImageRenderer.Refused -> {
                            DiagnosticRecorder.logSync("IMAGE_EXPORT_REFUSED", rendered.refusal.message)
                            _snackbarEvents.tryEmit(rendered.refusal.message)
                        }
                        is TranscriptImageRenderer.Planned -> {
                            val names = transcriptExporter.buildChatImageFileNames(
                                providerName = transcript.providerLabel,
                                timestampMs = timestampMs,
                                count = rendered.parts.size
                            )
                            val written = withContext(Dispatchers.IO) {
                                val results = ArrayList<com.multiai.browser.data.export.ExportResult>()
                                ImageRenderLoop.run(
                                    count = rendered.parts.size,
                                    draw = { index -> TranscriptImageRenderer.drawPart(rendered, index) },
                                    emit = { index, bitmap ->
                                        val bytes = java.io.ByteArrayOutputStream().use { out ->
                                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                                            out.toByteArray()
                                        }
                                        results.add(
                                            transcriptExporter.exportBinaryDownload(
                                                fileName = names[index],
                                                mimeType = "image/png",
                                                bytes = bytes,
                                                publishToDownloads = true
                                            )
                                        )
                                    },
                                    release = { bitmap -> bitmap.recycle() }
                                )
                                results
                            }
                            val inDownloads = written.count { it.publicDownloadUri != null }
                            val where = when {
                                inDownloads == written.size -> "to Downloads"
                                inDownloads == 0 -> "inside the app only, because the copies in Downloads could not be written"
                                else -> "to Downloads (" + (written.size - inDownloads) + " of them only inside the app)"
                            }
                            _snackbarEvents.tryEmit(
                                if (written.isEmpty()) "No image pages were written."
                                else "Saved ${written.size} image pages $where"
                            )
                        }
                    }
                    return@launch
                }
                // r305: the image carries the same attachment log the document does.
                val facts = com.multiai.browser.data.export.ConversationDocument
                    .factsFrom(transcript, timestampMs)
                    .copy(attachments = attachmentLogFor(state.activeTab.tabId))
                val image = withContext(Dispatchers.Default) {
                    com.multiai.browser.data.export.ChatImageLayout.layout(facts)
                }
                val bitmaps = withContext(Dispatchers.Default) {
                    com.multiai.browser.data.export.ChatImageRenderer.render(image)
                }
                val baseName = com.multiai.browser.data.export.ConversationDocument
                    .fileName(facts)
                    .removeSuffix(".md")
                val written = withContext(Dispatchers.IO) {
                    bitmaps.mapIndexed { index, bitmap ->
                        val bytes = java.io.ByteArrayOutputStream().use { out ->
                            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                            out.toByteArray()
                        }
                        transcriptExporter.exportBinaryDownload(
                            fileName = baseName + "_page" + (index + 1) + ".png",
                            mimeType = "image/png",
                            bytes = bytes,
                            publishToDownloads = true
                        )
                    }
                }
                DiagnosticRecorder.logSync(
                    "CHAT_IMAGE",
                    written.size.toString() + " pages, " + image.turnsRendered + " of " +
                        image.turnsTotal + " turns, truncated=" + image.truncated
                )
                // r390: "to Downloads" is only true for the pages whose public copy exists.
                val inDownloads = written.count { it.publicDownloadUri != null }
                val where = when {
                    inDownloads == written.size -> "to Downloads"
                    inDownloads == 0 -> "inside the app only, because the copies in Downloads could not be written"
                    else -> "to Downloads (" + (written.size - inDownloads) + " of them only inside the app, " +
                        "because their copies in Downloads could not be written)"
                }
                _snackbarEvents.tryEmit(
                    when {
                        written.isEmpty() -> "No image pages were written."
                        image.truncated ->
                            "Saved " + written.size + " image pages " + where + " with " + image.turnsRendered +
                                " of " + image.turnsTotal + " turns. The rest is in the document, not in the image."
                        else -> "Saved " + written.size + " image pages " + where
                    }
                )
            } finally {
                _uiState.update { it.copy(compressionStatusMessage = null) }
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
            if (!handMarkdownToPicker(suggestedName, content, handoff.sourceProviderLabel)) {
                // r390: this used to print the app's own path (/data/user/0/...), which is not a place a person
                // can open. What is true is that the file is in the app and no picker was available to hand it on.
                _snackbarEvents.tryEmit(
                    "This device has no file picker available, so the transcript was kept inside the app only. " +
                        "It is in the app's saved chats."
                )
            }
        }
    }

    /**
     * r293: every picker write goes through here, so it leaves a record.
     *
     * Before this round the four picker paths called the launcher directly and wrote nothing to the export
     * history, so a transcript saved through the system dialog was missing from the record entirely. The
     * record is built here, at handover, and completed in [onMarkdownDocumentSaved] from the picker's own
     * answer. Returns false when there is no launcher, so each caller keeps its existing fallback.
     */
    private fun handMarkdownToPicker(suggestedName: String, content: String, label: String): Boolean {
        val launcher = launchCreateMarkdownDocument ?: return false
        pendingPickerRecord = ExportHistoryLog.pickerRecord(
            fileName = suggestedName,
            bytes = content.toByteArray(Charsets.UTF_8).size,
            label = label,
            atMs = System.currentTimeMillis()
        )
        launcher.invoke(suggestedName, content)
        return true
    }

    /** r293: one line in the export history, written off the main thread like every other export record. */
    private fun recordPickerExport(record: ExportRecord) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                ExportHistoryStore(getApplication<Application>().applicationContext).record(record)
            }
        }
    }

    fun onMarkdownDocumentSaved(
        saved: Boolean,
        cancelled: Boolean,
        suggestedName: String?,
        errorMessage: String? = null
    ) {
        // r293: the picker answered, so the record is completed from its answer and no longer pending.
        val pending = pendingPickerRecord
        pendingPickerRecord = null
        when {
            saved -> {
                if (pending != null) recordPickerExport(pending)
                _snackbarEvents.tryEmit("Saved ${suggestedName ?: "chat transcript"} (.md)")
            }
            cancelled -> _snackbarEvents.tryEmit("Markdown export cancelled")
            else -> {
                if (pending != null) recordPickerExport(pending.copy(state = ExportState.FAILED))
                _snackbarEvents.tryEmit(
                    "Could not save Markdown file: ${errorMessage ?: "Unknown error"}"
                )
            }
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

    /**
     * r238: the summarize-only path ended at a dialog whose only actions were Copy and Close, so a
     * summary could never reach another provider from the screen that shows it. This opens the
     * transfer sheet over the brief that is already in state.
     */
    fun transferFromQuickSummary() {
        val hasHandoff = _uiState.value.latestHandoffReady != null
        _uiState.update { it.copy(quickSummaryDialog = null, showTargetPicker = hasHandoff) }
        if (!hasHandoff) {
            _snackbarEvents.tryEmit("Nothing to transfer yet: summarize the conversation first.")
        }
    }

    fun dismissTargetPicker() {
        _uiState.update { it.copy(showTargetPicker = false) }
    }

    fun openTargetPicker() {
        if (_uiState.value.latestHandoffReady != null) {
            _uiState.update { it.copy(showTargetPicker = true) }
        }
    }

/**
     * r214: fills one tab's composer with [prompt] and clicks that tab's own send button.
     *
     * Returns false only when the composer never became usable or the text did not survive injection,
     * so the caller can name the tab that missed rather than reporting a silent partial send. It never
     * throws: one uncooperative site must not abort the rest of the fan-out.
     */
    private suspend fun sendPromptToTab(
        tabId: String,
        prompt: String,
        startFresh: Boolean = false
    ): Boolean = sendPromptToTabOutcome(tabId, prompt, startFresh = startFresh) is com.multiai.browser.data.compare.SendOutcome.Sent

    /**
     * r354/r405: the same send, answering with its reason instead of a bare false.
     *
     * Only reloads `freshUrl` when [startFresh] is true or the tab has not yet loaded a real provider URL,
     * and waits briefly after triggering a load so the ready-check does not inspect a dying pre-navigation DOM.
     */
    private suspend fun sendPromptToTabOutcome(
        tabId: String,
        prompt: String,
        startFresh: Boolean = false
    ): com.multiai.browser.data.compare.SendOutcome {
        val tab = _uiState.value.tabs[tabId]
            ?: return com.multiai.browser.data.compare.SendOutcome.Failed("there is no tab " + tabId)
        return try {
            ensureTabInitializedAsync(tabId)
            val liveUrl = webViewPool.getTabUrl(tabId).orEmpty()
            val needsFreshLoad = startFresh || liveUrl.isBlank() || liveUrl == "about:blank"
            if (needsFreshLoad) {
                webViewPool.loadUrl(tabId, tab.provider.freshUrl)
                delay(400L)
            }
            val profile = scraperConfigRepository.getProfile(
                providerId = tab.provider.id,
                currentUrl = if (needsFreshLoad) tab.provider.freshUrl else liveUrl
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
                com.multiai.browser.data.compare.SendOutcome.Failed(
                    "the composer never became usable, so nothing was typed"
                )
            } else {
                val selectorsJson = org.json.JSONArray(
                    profile.inputSelectors.ifEmpty { com.multiai.browser.scraper.ScraperProfile.DEFAULT_INPUT_SELECTORS }
                ).toString()
                val typed = ComposerSubmit.parseTyped(
                    webViewPool.evaluateJavascriptAsync(
                        tabId,
                        ComposerSubmit.typeScript(org.json.JSONObject.quote(prompt), selectorsJson)
                    )
                )
                val typingProblem = ComposerSubmit.typingOutcome(typed)
                DiagnosticRecorder.logSync(
                    "COMPOSER_SUBMIT",
                    "tab=" + tabId + " found=" + typed.found + " typed=" + typed.typed +
                        " route=" + typed.route + " stale=" + typed.stale + " foreign=" + typed.foreign +
                        " counts=[" + typed.counts + "] samples=[" + typed.samples + "]" +
                        (if (typed.shadowHosts == 0) "" else " shadowHosts=" + typed.shadowHosts) +
                        " frames=" + typed.frames + "/" + typed.reachableFrames +
                        (if (typed.error.isBlank()) "" else " error=" + typed.error)
                )
                val injected = typingProblem == null
                val blockedReason: String? = typingProblem?.let { ComposerSubmit.sentence(it) }
                if (!injected) {
                    com.multiai.browser.data.compare.SendOutcome.Failed(
                        blockedReason ?: "the text did not survive injection, so nothing was sent"
                    )
                } else {
                    when (val submitted = submitComposer(tabId, profile, prompt)) {
                        is ComposerSubmit.Outcome.Sent ->
                            com.multiai.browser.data.compare.SendOutcome.Sent
                        else -> com.multiai.browser.data.compare.SendOutcome.Failed(
                            ComposerSubmit.sentence(submitted)
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            // r412: cancellation is not a send failure. Swallowing it here made a paused prompt queue
            // print "Stopped: Job was cancelled" and overwrite the Paused status the user was shown.
            throw e
        } catch (t: Throwable) {
            com.multiai.browser.data.compare.SendOutcome.Failed(
                t.localizedMessage ?: "the send failed and gave no reason"
            )
        }
    }

    /**
     * r398/r405: presses send through [ComposerSubmit]'s chain and reports which rung, if any, actually sent.
     */
    private suspend fun submitComposer(
        tabId: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        prompt: String
    ): ComposerSubmit.Outcome {
        val selectors = org.json.JSONArray(
            profile.inputSelectors.ifEmpty { com.multiai.browser.scraper.ScraperProfile.DEFAULT_INPUT_SELECTORS }
        ).toString()
        val preparedRaw = webViewPool.evaluateJavascriptAsync(
            tabId,
            ComposerSubmit.prepareScript(selectors, org.json.JSONObject.quote(prompt))
        )
        val prepared = ComposerSubmit.parsePrepared(preparedRaw)
        DiagnosticRecorder.logSync(
            "COMPOSER_SUBMIT",
            "tab=" + tabId + " prepare found=" + prepared.found +
                (if (prepared.counts.isBlank()) "" else " counts=[" + prepared.counts + "]") +
                " frames=" + prepared.frames + "/" + prepared.reachableFrames +
                (if (prepared.shadowHosts == 0) "" else " shadowHosts=" + prepared.shadowHosts) +
                (if (prepared.error.isBlank()) "" else " error=" + prepared.error)
        )
        if (!prepared.found) {
            return ComposerSubmit.Outcome.ComposerLost(
                reason = when {
                    preparedRaw.isNullOrBlank() -> "the page did not answer"
                    prepared.error.isNotBlank() -> prepared.error
                    !ComposerSubmit.isReadablePreparedResponse(preparedRaw) ->
                        "the page answered with something this app could not read"
                    else -> ""
                },
                counts = prepared.counts,
                frames = prepared.frames,
                reachableFrames = prepared.reachableFrames,
                shadowHosts = prepared.shadowHosts
            )
        }
        var lastFired: ComposerSubmit.Outcome? = null
        for (rung in ComposerSubmit.Rung.values()) {
            var fireResult = ComposerSubmit.parseFireResult(
                webViewPool.evaluateJavascriptAsync(tabId, ComposerSubmit.fireScript(rung))
            )
            if (!fireResult.fired && fireResult.disabled) {
                delay(ComposerSubmit.DISABLED_RETRY_WAIT_MS)
                fireResult = ComposerSubmit.parseFireResult(
                    webViewPool.evaluateJavascriptAsync(tabId, ComposerSubmit.fireScript(rung))
                )
            }
            if (!fireResult.fired) continue
            delay(ComposerSubmit.CORROBORATE_WAIT_MS)
            val corroboration = ComposerSubmit.parseCorroboration(
                webViewPool.evaluateJavascriptAsync(tabId, ComposerSubmit.checkScript())
            )
            val outcome = ComposerSubmit.outcome(rung, true, corroboration)
            DiagnosticRecorder.logSync(
                "COMPOSER_SUBMIT",
                "tab=" + tabId + " rung=" + rung.wire + " outcome=" + outcome.javaClass.simpleName +
                    " composerLen=" + (corroboration?.composerLen ?: -1) +
                    " growth=" + (corroboration?.growth ?: -1)
            )
            if (outcome is ComposerSubmit.Outcome.Sent) return outcome
            lastFired = outcome
        }
        return lastFired ?: ComposerSubmit.Outcome.NoControl
    }

    /**
     * r320: a DOM read that sweeps the history first.
     *
     * The sweep is the only producer of `window.__multiAiHydratedTurnSnapshots`, and the extraction script
     * consumes it (`TranscriptExtractor.buildExtractionScript`, the `capturedSnapshots` line) to keep turns a
     * virtualized list has already recycled. Until this round nothing in `app/src/main` ever started the
     * sweep: both builders were unreachable, and the one with the better selectors could not have run if it
     * had been reached.
     *
     * This is the caller that owns them. The fan-out compare reads a tab programmatically, with nobody
     * scrolling it, so on a long conversation the turns above the viewport are exactly the ones missing. The
     * sweep is bounded by [budgetMs] and the read happens whether the sweep finished, hit the ceiling, or
     * reported that the page has nothing to scroll - a read is never skipped because hydration was slow.
     */
    private data class DomRead(
        val raw: String?,
        /** r321: how much of the page had rendered, or null when the measurement itself failed. */
        val hydration: com.multiai.browser.scraper.HydrationCheck.Report?,
        /** r361: what the sweep said about the history it reached, or null when no sweep ran. */
        val sweep: SweepVerdict? = null
    )

    /**
     * r361: what the history sweep reported about how far back it got.
     *
     * The sweep already told the page whether it reached the history boundary and why it stopped
     * ([TranscriptExtractor.buildHydrationStatusScript]); nothing in Kotlin read it, so a DOM read that stopped at
     * the sweep's own ceiling, or on its clock, produced a transcript with no note at all. On a long conversation
     * that file read as the whole conversation. This is the missing read.
     */
    private data class SweepVerdict(
        val reachedHistoryBoundary: Boolean,
        val completionReason: String,
        val elapsedMs: Long,
        val iterations: Int,
        val turns: Int
    )

    private suspend fun readDomWithHydration(
        tabId: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        budgetMs: Long = DOM_HYDRATION_BUDGET_MS
    ): DomRead {
        val startRaw = try {
            webViewPool.evaluateJavascriptAsync(
                tabId,
                TranscriptExtractor.buildHydrationAndExtractionScript(budgetMs),
                timeoutMs = 15_000L
            )
        } catch (t: Throwable) {
            null
        }
        val started = parseEvalJsonObject(startRaw ?: "")?.optBoolean("started", false) == true
        // r361: the last status the page reported is what says whether the sweep reached the history boundary, so
        // it is kept rather than dropped on the floor after the loop checks `done`.
        var lastStatus: org.json.JSONObject? = null
        if (started) {
            val statusScript = TranscriptExtractor.buildHydrationStatusScript()
            // r361: the sweep may run past [budgetMs] while the page keeps growing (see HydrationBudget), so the
            // poll waits for the ceiling that rule allows instead of cutting the sweep off at the base budget.
            val pollCeiling = HydrationBudget.hardCeilingFor(budgetMs) + DOM_HYDRATION_POLL_GRACE_MS
            val finished = withTimeoutOrNull(pollCeiling) {
                while (true) {
                    delay(250L)
                    val status = try {
                        parseEvalJsonObject(webViewPool.evaluateJavascriptAsync(tabId, statusScript) ?: "")
                    } catch (t: Throwable) {
                        null
                    }
                    if (status != null) lastStatus = status
                    if (status == null || status.optBoolean("done", true)) break
                }
                true
            }
            if (finished != true) {
                // The read still happens: a partial sweep beats no transcript, and the status the page
                // reports is what the file records about how much of the history was rendered.
                DiagnosticRecorder.log("DOM_HYDRATION_TIMEOUT", "sweep did not finish in ${budgetMs}ms")
                runCatching { webViewPool.evaluateJavascriptAsync(tabId, TranscriptExtractor.buildCancelHydrationScript()) }
            }
        }
        val raw = webViewPool.evaluateJavascriptAsync(
            tabId,
            TranscriptExtractor.buildExtractionScript(profile, healedSelectorFor(profile.providerId)),
            timeoutMs = 45_000L
        )
        val sweep = lastStatus?.let { status ->
            SweepVerdict(
                reachedHistoryBoundary = status.optBoolean("historyBoundaryReached", false),
                completionReason = status.optString("completionReason", ""),
                elapsedMs = status.optLong("elapsedMs", 0L),
                iterations = status.optInt("iterations", 0),
                turns = status.optInt("capturedTurnCount", 0)
            )
        }
        // r321: measured after the read, so it describes the page the extraction actually saw.
        return DomRead(raw = raw, hydration = measureHydration(tabId, profile), sweep = sweep)
    }

    /**
     * r323: one measurement, one place.
     *
     * Two paths now report hydration - the programmatic DOM read (r321) and the manual capture (r323) - and
     * they must measure the same way or their files cannot be compared. A failed measurement returns null, and
     * the file then says nothing about hydration rather than claiming everything was loaded.
     */
    private suspend fun measureHydration(
        tabId: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        expectedUrl: String? = null
    ): com.multiai.browser.scraper.HydrationCheck.Report? = try {
        val raw = webViewPool.evaluateJavascriptAsync(
            tabId,
            TranscriptExtractor.buildHydrationQualityScript(
                profile,
                healedSelectorFor(profile.providerId)
            ),
            timeoutMs = 10_000L
        )
        // r323: a tab that moved between the capture and this measurement must not lend its numbers to the
        // file. Refusing leaves the report null, which writes no hydration line.
        if (com.multiai.browser.scraper.HydrationCheck.matchesPage(raw, expectedUrl)) {
            // r324: the set the page was measured with travels with the numbers, so the file can say when the
            // set is not this provider's own.
            com.multiai.browser.scraper.HydrationCheck.parse(
                raw,
                com.multiai.browser.scraper.ProviderRenderSets.forProvider(profile.providerId)
            )
        } else {
            DiagnosticRecorder.logSync(
                "HYDRATION_PAGE_MISMATCH",
                "measured page is not the captured page; hydration line omitted"
            )
            null
        }
    } catch (t: Throwable) {
        null
    }

/** r217: one tab's answer, session API first and the page's DOM second; null when neither answered. */
    /**
     * r389: how large a streamed capture may be before this app refuses to read it back into memory.
     *
     * The compare and share paths hand the whole conversation to a model, so they need the text as one string and
     * there is no way around that. 24 MB of file is 24 million characters, which covers his conversation several
     * times over; past it the read is refused and said out loud, rather than the app dying while it builds a prompt
     * no model would accept anyway.
     */
    private val streamedCompareMaxBytes = 24L * 1024L * 1024L

    /**
     * r389: the transcript with its text filled in from the file, for the callers that need the text itself.
     *
     * A streamed capture keeps its turns in the file, so [com.multiai.browser.scraper.ExtractedTranscript.markdownContent]
     * is empty on purpose. The second-opinion and share paths are the two places that genuinely need the whole
     * conversation in memory, and they are both a deliberate press by the person holding the phone.
     */
    private fun markdownForCompare(transcript: ExtractedTranscript): ExtractedTranscript {
        if (transcript.markdownContent.isNotBlank()) return transcript
        if (transcript.transcriptFilePath.isBlank()) return transcript
        val file = File(transcript.transcriptFilePath)
        if (!file.isFile) return transcript
        if (file.length() > streamedCompareMaxBytes) {
            DiagnosticRecorder.logSync(
                "COMPARE_TOO_LARGE",
                transcript.providerId + ": " + file.length() + " bytes is over the " + streamedCompareMaxBytes +
                    "-byte limit for reading a streamed capture back into memory"
            )
            return transcript
        }
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return transcript
        return transcript.copy(markdownContent = text)
    }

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
            // r389: a streamed read carries its turns in the file and reports them through `streamedTurnCount`,
            // so counting `messages` here would have sent every long Gemini conversation down the DOM path.
            if (viaEndpoint != null && viaEndpoint.effectiveMessageCount > 0) {
                return@withTimeoutOrNull markdownForCompare(viaEndpoint)
            }
            // r320: the DOM fallback sweeps the history first, so the turns the page recycled are in the read.
            // r321: the same read now carries how many assistant turns still looked unhydrated, so a file
            // says both what it could not classify and what may not have loaded.
            val domRead = try {
                readDomWithHydration(tabId, profile)
            } catch (t: Throwable) {
                null
            }
            val domRaw = domRead?.raw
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
                        timestampMs = timestampMs,
                        hydration = domRead?.hydration,
                        // r361: a sweep that stopped before the history boundary makes this a partial capture,
                        // and the file says so instead of reading as the whole conversation. When the clock is
                        // what stopped it, the note names the seconds rather than "limit reached".
                        reachedHistoryBoundary = domRead?.sweep?.reachedHistoryBoundary ?: true,
                        historyBoundaryNote = domRead?.sweep?.let { sweep ->
                            when {
                                sweep.reachedHistoryBoundary -> null
                                HydrationBudget.stoppedOnClock(sweep.completionReason) ->
                                    HydrationBudget.clockLimitNote(sweep.elapsedMs)
                                HydrationBudget.stoppedAtIterationLimit(sweep.completionReason) ->
                                    HydrationBudget.iterationLimitNote(sweep.iterations, sweep.turns)
                                else -> null
                            }
                        }
                    )
                }
                if (parsed.messages.isEmpty()) null else {
                    maybeHealSelector(providerId, parsed)
                    parsed
                }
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

    /**
     * r285: one question, every other open provider.
     *
     * The question is the last one asked in the active tab - the thing the user just typed - so there is no
     * new input surface to get wrong. Every other open AI tab is asked the same text, and each answer is
     * read back from that tab and filed under it. A tab that could not be sent to, or that was sent to and
     * read back empty, keeps its section in the document with the reason: a broadcast never reports fewer
     * providers than it asked, and never gives one provider's words to another.
     */
    /**
     * r286: what this page will accept, said honestly.
     *
     * The probe reads three things from the page: the model label it can see, whether the profile's file
     * input exists, and whether the page states a context size (none does). What it cannot read it reports
     * as unknown - the app never shows a token number it guessed, and the fit verdict says so in words
     * rather than claiming the brief fits.
     */
    /**
     * r287: the export history, and the copy of it that survives the app being cleared.
     *
     * The record is written by the exporter itself on every write, so every path that leaves the app is
     * recorded without a call site to forget. This action reads it back, says what it holds, and writes the
     * public mirror - a full rewrite, because an append to a file the app cannot read back would fork the
     * history. The mirror is not recorded as an export of its own: it is the record.
     */
    fun writeExportHistory() {
        viewModelScope.launch {
            val parsed = withContext(Dispatchers.IO) {
                runCatching { ExportHistoryStore(getApplication<Application>().applicationContext).read() }
                    .getOrDefault(ExportHistoryLog.ParsedHistory(emptyList(), 0))
            }
            val summary = ExportHistoryLog.summarize(parsed)
            val mirror = runCatching {
                withContext(Dispatchers.IO) {
                    val store = ExportHistoryStore(getApplication<Application>().applicationContext)
                    transcriptExporter.exportBinaryDownload(
                        fileName = ExportHistoryStore.MIRROR_FILE_NAME,
                        mimeType = "application/json",
                        bytes = store.mirrorContent(),
                        publishToDownloads = true,
                        recordHistory = false
                    )
                }
            }.getOrNull()
            DiagnosticRecorder.logSync("EXPORT_HISTORY", summary)
            // r390: exportBinaryDownload returns a result even when the public copy failed, so the claim is
            // made from publicDownloadUri rather than from the result existing.
            _snackbarEvents.tryEmit(
                when {
                    mirror == null -> summary + " The public copy could not be written."
                    mirror.publicLocation == null -> summary + " " + mirror.fileName +
                        " was saved inside the app only: the public copy could not be written."
                    else -> summary + " Copied to " + mirror.publicLocation + " as " + mirror.fileName + "."
                }
            )
        }
    }

    fun probeActiveTabContext() {
        val tab = _uiState.value.activeTab
        val profile = scraperConfigRepository.getProfile(
            providerId = tab.provider.id,
            currentUrl = tab.currentUrl
        )
        viewModelScope.launch {
            val raw = runCatching {
                webViewPool.evaluateJavascriptAsync(tab.tabId, ContextProbe.buildProbeScript(profile))
            }.getOrNull()
            val facts = ContextProbe.fromProbe(tab.provider.id, raw)
            val verdict = ContextProbe.fit(facts, briefChars = 0)
            DiagnosticRecorder.logSync(
                "CONTEXT_PROBE",
                tab.provider.id + ": confidence=" + facts.confidence.name.lowercase() +
                    " model=" + (facts.model ?: "unknown") +
                    " attachment=" + (facts.attachmentPossible?.toString() ?: "unknown") +
                    " tokens=" + (facts.contextTokens?.toString() ?: "unknown")
            )
            _snackbarEvents.tryEmit(
                buildString {
                    append(tab.customLabel)
                    append(": ")
                    append(if (facts.model != null) "model " + facts.model + ". " else "the model is not readable. ")
                    append(
                        when (facts.attachmentPossible) {
                            true -> "Attachments are possible. "
                            false -> "This page shows no attachment input. "
                            null -> "Whether an attachment is possible is unknown. "
                        }
                    )
                    append(verdict.sentence)
                }
            )
        }
    }

    fun broadcastLastQuestion() {
        val state = _uiState.value
        if (state.isExtracting || state.isCompressing || state.isSecondOpinionSending) return
        val source = state.activeTab
        val targets = com.multiai.browser.data.export.Broadcast.targets(
            state.tabs.values
                .filter { it.tabId != source.tabId && it.provider.id.isNotBlank() }
                .map { tab ->
                    com.multiai.browser.data.export.BroadcastTarget(
                        tabId = tab.tabId,
                        providerId = tab.provider.id,
                        providerLabel = tab.customLabel.ifBlank { tab.provider.label }
                    )
                }
        )
        if (targets.isEmpty()) {
            _snackbarEvents.tryEmit(
                "Open another AI tab first: a broadcast asks the providers that are already open. " +
                    "Nothing was sent."
            )
            return
        }
        activeOperationJob = viewModelScope.launch {
            _uiState.update {
                it.copy(compressionStatusMessage = "Reading last question from ${source.customLabel}...")
            }
            val sourceProfile = scraperConfigRepository.getProfile(
                providerId = source.provider.id,
                currentUrl = source.currentUrl
            )
            val sourceTranscript = runCatching {
                readTranscriptForCompare(
                    tabId = source.tabId,
                    providerId = source.provider.id,
                    providerLabel = source.customLabel,
                    fallbackUrl = source.currentUrl,
                    fallbackTitle = source.title,
                    profile = sourceProfile,
                    timestampMs = System.currentTimeMillis()
                )
            }.getOrNull()
            val question = sourceTranscript?.messages
                ?.lastOrNull { it.role.equals("user", ignoreCase = true) }
                ?.segments
                ?.joinToString("\n") { it.content }
                ?.trim()
                .orEmpty()
            if (question.isBlank()) {
                _uiState.update { it.copy(compressionStatusMessage = null) }
                _snackbarEvents.tryEmit(
                    "There is no question to broadcast: the active tab's transcript has no user turn " +
                        "this app can read. Nothing was sent."
                )
                return@launch
            }
            executeBroadcastQuestion(question, targets, source.tabId)
        }
    }

    private suspend fun executeBroadcastQuestion(
        question: String,
        targets: List<com.multiai.browser.data.export.BroadcastTarget>,
        sourceTabId: String
    ) {
        _uiState.update {
            it.copy(compressionStatusMessage = "Asking " + targets.size + " providers the same question...")
        }
        try {
            val startedAtMs = System.currentTimeMillis()
            val deadlineAtMs = startedAtMs + com.multiai.browser.data.export.Broadcast.DEADLINE_MS
            val stoppedAtDeadline = java.util.concurrent.atomic.AtomicBoolean(false)
            // r412: broadcast is a fan-out, not a queue. Every target is asked and awaited on its own clock
            // at the same time, so a slow provider cannot delay the next provider's send or make the
            // provider asked later look slower than it was.
            webViewPool.setSummarizingTabs(targets.map { it.tabId }.toSet())
            val results = try {
                coroutineScope {
                    val jobs = targets.map { target ->
                        async<com.multiai.browser.data.export.BroadcastResult?> {
                            val remainingForSend = deadlineAtMs - System.currentTimeMillis()
                            if (remainingForSend <= 0L) {
                                stoppedAtDeadline.set(true)
                                return@async null
                            }
                            val before = pageTextLength(target.tabId)
                            val targetStartedAt = System.currentTimeMillis()
                            var sendTimedOut = false
                            val sendOutcome = try {
                                withTimeoutOrNull(remainingForSend) {
                                    sendPromptToTabOutcome(target.tabId, question, startFresh = false)
                                } ?: run {
                                    sendTimedOut = true
                                    null
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                com.multiai.browser.data.compare.SendOutcome.Failed(
                                    e.localizedMessage ?: "send failed"
                                )
                            }
                            if (sendTimedOut || sendOutcome == null) {
                                stoppedAtDeadline.set(true)
                                return@async com.multiai.browser.data.export.BroadcastResult(
                                    tabId = target.tabId,
                                    sent = false,
                                    answer = "",
                                    reason = "the broadcast stopped at its time limit while this provider was " +
                                        "still being sent the question",
                                    timedOut = true
                                )
                            }
                            if (sendOutcome is com.multiai.browser.data.compare.SendOutcome.Failed) {
                                return@async com.multiai.browser.data.export.BroadcastResult(
                                    tabId = target.tabId,
                                    sent = false,
                                    answer = "",
                                    reason = sendOutcome.reason,
                                    latencyMs = (System.currentTimeMillis() - targetStartedAt)
                                        .coerceAtLeast(1L)
                                )
                            }
                            val tab = _uiState.value.tabs[target.tabId]
                            val profile = scraperConfigRepository.getProfile(
                                providerId = target.providerId,
                                currentUrl = tab?.currentUrl.orEmpty()
                            )
                            val remainingForRead = deadlineAtMs - System.currentTimeMillis()
                            var readTimedOut = remainingForRead <= 0L
                            val verdict = if (readTimedOut) {
                                null
                            } else {
                                try {
                                    withTimeoutOrNull(remainingForRead) {
                                        awaitAnswer(
                                            tabId = target.tabId,
                                            providerId = target.providerId,
                                            providerLabel = target.providerLabel,
                                            fallbackUrl = tab?.currentUrl.orEmpty(),
                                            fallbackTitle = tab?.title ?: target.providerLabel,
                                            profile = profile,
                                            beforeLength = before
                                        )
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    null
                                }
                            }
                            val targetElapsed = (System.currentTimeMillis() - targetStartedAt)
                                .coerceAtLeast(1L)
                            if (verdict == null && System.currentTimeMillis() >= deadlineAtMs) readTimedOut = true
                            when {
                                readTimedOut -> {
                                    stoppedAtDeadline.set(true)
                                    com.multiai.browser.data.export.BroadcastResult(
                                        tabId = target.tabId,
                                        sent = true,
                                        answer = "",
                                        reason = "the broadcast stopped at its time limit while this provider was " +
                                            "still answering",
                                        timedOut = true,
                                        latencyMs = targetElapsed
                                    )
                                }
                                verdict is AnswerWait.Verdict.Read -> {
                                    com.multiai.browser.data.export.BroadcastResult(
                                        tabId = target.tabId,
                                        sent = true,
                                        answer = verdict.text,
                                        reason = "",
                                        latencyMs = targetElapsed
                                    )
                                }
                                else -> {
                                    com.multiai.browser.data.export.BroadcastResult(
                                        tabId = target.tabId,
                                        sent = true,
                                        answer = "",
                                        reason = verdict?.let { AnswerWait.sentence(it) }
                                            ?: "the prompt was sent, and no answer was read back",
                                        latencyMs = targetElapsed
                                    )
                                }
                            }
                        }
                    }
                    jobs.mapNotNull { it.await() }
                }
            } finally {
                webViewPool.setSummarizingTabs(emptySet())
            }

            val run = com.multiai.browser.data.export.Broadcast.run(
                question = question,
                targets = targets,
                results = results,
                startedAtMs = startedAtMs,
                stoppedAtDeadline = stoppedAtDeadline.get()
            )
            _uiState.update {
                it.copy(latestBroadcastRun = run, showBroadcastResultsDialog = true)
            }
            val written = runCatching {
                withContext(Dispatchers.IO) {
                    transcriptExporter.exportMarkdown(
                        markdownContent = run.markdown(),
                        timestampMs = startedAtMs,
                        publishToDownloads = true
                    )
                }
            }.getOrNull()
            DiagnosticRecorder.logSync("BROADCAST", run.summaryLine())
            notifyReplyIfAway(sourceTabId, run.summaryLine())
            _snackbarEvents.tryEmit(
                if (written != null) run.summaryLine() + ". Saved " + written.fileName + "."
                else run.summaryLine() + ". The document could not be written."
            )
        } finally {
            _uiState.update { it.copy(compressionStatusMessage = null) }
        }
    }

    fun retrySilentBroadcastTargets(run: com.multiai.browser.data.export.BroadcastRun) {
        val state = _uiState.value
        if (state.isExtracting || state.isCompressing || state.isSecondOpinionSending) return
        val silentTargets = run.answers
            .filter { it.state != com.multiai.browser.data.export.BroadcastState.ANSWERED }
            .map { it.target }
            .filter { it.tabId in state.tabs }
        if (silentTargets.isEmpty()) {
            _snackbarEvents.tryEmit("No open failed tabs remain to retry.")
            return
        }
        val sourceTabId = state.activeTabId
        _uiState.update { it.copy(showBroadcastResultsDialog = false) }
        activeOperationJob = viewModelScope.launch {
            executeBroadcastQuestion(run.question, silentTargets, sourceTabId)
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
        _snackbarEvents.tryEmit("Reading " + source.customLabel + "'s last question and answer...")
        activeOperationJob = viewModelScope.launch {
            val profile = scraperConfigRepository.getProfile(
                providerId = source.provider.id,
                currentUrl = source.currentUrl
            )
            val transcript = readTranscriptForCompare(
                tabId = sourceId,
                providerId = source.provider.id,
                providerLabel = source.customLabel,
                fallbackUrl = source.currentUrl,
                fallbackTitle = source.provider.label,
                profile = profile,
                timestampMs = System.currentTimeMillis()
            )
            // r396: the exchange, not just the answer. A model that is handed an answer to a question it never
            // saw can only grade the prose; handed the question too, it can answer it. He asked for exactly that.
            val exchange = transcript?.messages
                ?.map { message ->
                    SecondOpinion.Turn(
                        role = message.role,
                        text = message.segments.joinToString("\n") { it.content }
                    )
                }
                ?.let(SecondOpinion::pickExchange)
            if (exchange == null) {
                _uiState.update { it.copy(isSecondOpinionSending = false) }
                _snackbarEvents.tryEmit(
                    "Could not read a question and an answer from " + source.customLabel + ", so nothing was " +
                        "sent. A conversation this app has not captured yet usually needs a scroll capture first."
                )
                return@launch
            }
            // He has to see it happen: the tab that receives the prompt comes to the front before the send, so
            // the send button press, the typing and the answer are all in view rather than behind the other tab.
            selectTab(targetId)
            val outcome = sendPromptToTabOutcome(
                targetId,
                SecondOpinion.buildPrompt(source.customLabel, exchange)
            )
            _uiState.update { it.copy(isSecondOpinionSending = false) }
            _snackbarEvents.tryEmit(
                when (outcome) {
                    is com.multiai.browser.data.compare.SendOutcome.Sent ->
                        "Sent " + source.customLabel + "'s question and answer to " + target.customLabel +
                            ", and its tab is in front."
                    is com.multiai.browser.data.compare.SendOutcome.Failed ->
                        "Read " + source.customLabel + "'s exchange, but could not send it to " +
                            target.customLabel + ": " + outcome.reason + ". Its tab is in front."
                }
            )
        }
    }

    // ── r354: the compare view ───────────────────────────────────────────────
    // One prompt, two tabs that are already open, both sent through sendPromptToTabOutcome - the same path the
    // fan-out and the second opinion use. Nothing here talks to a provider any other way.

    fun dismissBroadcastResultsDialog() {
        _uiState.update { it.copy(showBroadcastResultsDialog = false) }
    }

    fun openCompareDialog() {
        _uiState.update { state ->
            val defaultLeft = state.compareLeftProviderId
                ?: state.activeTab.provider.id.takeIf { it.isNotBlank() && it != "generic" }
            val defaultRight = state.compareRightProviderId
                ?: state.orderedTabs.firstOrNull {
                    it.provider.id.isNotBlank() && it.provider.id != "generic" && it.provider.id != defaultLeft
                }?.provider?.id
            state.copy(
                showCompareDialog = true,
                compareLeftProviderId = defaultLeft,
                compareRightProviderId = defaultRight
            )
        }
    }

    fun dismissCompareDialog() {
        _uiState.update { it.copy(showCompareDialog = false) }
    }

    fun setComparePrompt(text: String) {
        _uiState.update { it.copy(comparePrompt = text) }
    }

    fun selectCompareProvider(left: Boolean, providerId: String) {
        _uiState.update {
            if (left) it.copy(compareLeftProviderId = providerId) else it.copy(compareRightProviderId = providerId)
        }
    }

    fun setCompareStartFresh(startFresh: Boolean) {
        _uiState.update { it.copy(compareStartFresh = startFresh) }
    }

    fun swapCompareProviders() {
        _uiState.update {
            it.copy(
                compareLeftProviderId = it.compareRightProviderId,
                compareRightProviderId = it.compareLeftProviderId
            )
        }
    }

    fun jumpToCompareTab(tabId: String) {
        if (tabId.isBlank()) return
        _uiState.update { it.copy(showCompareDialog = false, showBroadcastResultsDialog = false) }
        selectTab(tabId)
    }

    fun askJudgeOnComparison(judgeProviderId: String) {
        val session = _uiState.value.compareSession ?: return
        val judgePrompt = com.multiai.browser.data.compare.CompareRules.judgePrompt(session)
        if (judgePrompt == null) {
            _snackbarEvents.tryEmit("Both sides need a completed answer before asking a judge model.")
            return
        }
        viewModelScope.launch {
            val tabId = ensureTabForProvider(judgeProviderId)
            if (tabId == null) {
                _snackbarEvents.tryEmit("Could not open $judgeProviderId to judge the comparison.")
                return@launch
            }
            _uiState.update { it.copy(showCompareDialog = false) }
            selectTab(tabId)
            val outcome = sendPromptToTabOutcome(tabId, judgePrompt, startFresh = true)
            _snackbarEvents.tryEmit(
                when (outcome) {
                    is com.multiai.browser.data.compare.SendOutcome.Sent ->
                        "Sent both answers to $judgeProviderId for comparison."
                    is com.multiai.browser.data.compare.SendOutcome.Failed ->
                        "Opened $judgeProviderId, but could not send: ${outcome.reason}"
                }
            )
        }
    }

    /**
     * r357: the tab a side uses - the one already open for that provider, or one opened for it now.
     */
    private suspend fun ensureTabForProvider(
        providerId: String,
        protectedTabId: String? = null
    ): String? {
        val existing = _uiState.value.tabs.values.firstOrNull { it.provider.id == providerId }?.tabId
        if (existing != null) {
            ensureTabInitializedAsync(existing, protectedTabId = protectedTabId)
            return existing
        }
        openProvider(providerId)
        repeat(20) {
            val tab = _uiState.value.tabs.values.firstOrNull { it.provider.id == providerId }
            if (tab != null) {
                ensureTabInitializedAsync(tab.tabId, protectedTabId = protectedTabId)
                return tab.tabId
            }
            kotlinx.coroutines.delay(150L)
        }
        return null
    }

    /**
     * r354/r405: send the same text to both chosen tabs in parallel and read each side back.
     */
    fun startComparison() {
        val state = _uiState.value
        if (state.isComparing) return
        val available = providerCatalog?.entries?.map { it.id } ?: emptyList()
        val plan = when (
            val result = com.multiai.browser.data.compare.CompareRules.plan(
                prompt = state.comparePrompt,
                leftProviderId = state.compareLeftProviderId,
                rightProviderId = state.compareRightProviderId,
                availableProviderIds = available
            )
        ) {
            is com.multiai.browser.data.compare.ComparePlanResult.Refused -> {
                _snackbarEvents.tryEmit(result.reason)
                return
            }
            is com.multiai.browser.data.compare.ComparePlanResult.Ready -> result.plan
        }
        val startFresh = state.compareStartFresh
        val outgoingPrompt = SystemPersonas.applyPrefix(_activePersona.value, plan.prompt)
        _uiState.update { it.copy(isComparing = true, compareVotedOutcome = null) }
        viewModelScope.launch {
            val leftTabId = ensureTabForProvider(plan.leftProviderId)
            val rightTabId = ensureTabForProvider(plan.rightProviderId, protectedTabId = leftTabId)
            if (leftTabId == null || rightTabId == null) {
                val missingId = if (leftTabId == null) plan.leftProviderId else plan.rightProviderId
                val label = providerCatalog?.byId(missingId)?.label ?: missingId
                _uiState.update { it.copy(isComparing = false, compareSession = null) }
                _snackbarEvents.tryEmit(
                    com.multiai.browser.data.compare.CompareRules.openRefusedSentence(label)
                )
                DiagnosticRecorder.logSync("COMPARE", "refused: could not open " + missingId)
                return@launch
            }
            // Keep both tabs visible (alpha 0.01f for background) and unpaused while sending & waiting.
            webViewPool.setSummarizingTabs(setOf(leftTabId, rightTabId))
            try {
                val session = com.multiai.browser.data.compare.CompareRules
                    .session(plan) { id -> providerCatalog?.byId(id)?.label ?: id }
                val startedSession = session.copy(
                    left = com.multiai.browser.data.compare.CompareRules.sending(
                        session.left.copy(tabId = leftTabId)
                    ),
                    right = com.multiai.browser.data.compare.CompareRules.sending(
                        session.right.copy(tabId = rightTabId)
                    )
                )
                _uiState.update { it.copy(compareSession = startedSession) }
                val sessionMutex = Mutex()

                suspend fun runSide(tabId: String, isLeft: Boolean) {
                    val tab = _uiState.value.tabs[tabId]
                    val settledSide = if (tab == null) {
                        val base = if (isLeft) startedSession.left else startedSession.right
                        com.multiai.browser.data.compare.CompareRules.failed(
                            base,
                            "the tab closed before it was sent"
                        )
                    } else {
                        val sideStartedAt = System.currentTimeMillis()
                        val profile = scraperConfigRepository.getProfile(tab.provider.id, tab.currentUrl)
                        val before = pageTextLength(tab.tabId)
                        val outcome = withTimeoutOrNull(AnswerWait.SEND_CEILING_MS) {
                            sendPromptToTabOutcome(tab.tabId, outgoingPrompt, startFresh = startFresh)
                        }
                        val verdict = when {
                            outcome == null -> AnswerWait.Verdict.SendTimedOut(AnswerWait.SEND_CEILING_MS)
                            outcome is com.multiai.browser.data.compare.SendOutcome.Failed ->
                                AnswerWait.Verdict.SendFailed(outcome.reason)
                            else -> awaitAnswer(
                                tabId = tab.tabId,
                                providerId = tab.provider.id,
                                providerLabel = tab.customLabel,
                                fallbackUrl = tab.currentUrl,
                                fallbackTitle = tab.provider.label,
                                profile = profile,
                                beforeLength = before
                            )
                        }
                        val elapsed = (System.currentTimeMillis() - sideStartedAt).coerceAtLeast(1L)
                        val base = if (isLeft) startedSession.left else startedSession.right
                        com.multiai.browser.data.compare.CompareRules.fromVerdict(base, verdict, elapsed)
                    }
                    sessionMutex.withLock {
                        _uiState.update { ui ->
                            val cur = ui.compareSession ?: startedSession
                            val next = if (isLeft) cur.copy(left = settledSide) else cur.copy(right = settledSide)
                            ui.copy(compareSession = next)
                        }
                    }
                }

                if (webViewPool.currentMaxActiveWebViews() >= 2) {
                    coroutineScope {
                        val leftJob = async { runSide(leftTabId, isLeft = true) }
                        val rightJob = async { runSide(rightTabId, isLeft = false) }
                        leftJob.await()
                        rightJob.await()
                    }
                } else {
                    runSide(leftTabId, isLeft = true)
                    runSide(rightTabId, isLeft = false)
                }

                val finalSession = _uiState.value.compareSession ?: startedSession
                if (finalSession.settled && finalSession.sides.any { it.status == com.multiai.browser.data.compare.CompareSideStatus.ANSWERED }) {
                    _compareHistory.value = compareHistoryStore.append(finalSession)
                }
                _uiState.update { it.copy(isComparing = false) }
                _snackbarEvents.tryEmit(
                    if (finalSession.settled) "The comparison is ready." else "The comparison did not finish."
                )
                notifyReplyIfAway(
                    leftTabId,
                    "Compare: ${finalSession.left.providerLabel} vs ${finalSession.right.providerLabel}"
                )
                DiagnosticRecorder.logSync(
                    "COMPARE",
                    finalSession.sides.joinToString(" · ") { it.providerLabel + ": " + it.status.name.lowercase() }
                )
            } finally {
                webViewPool.setSummarizingTabs(emptySet())
                _uiState.update { it.copy(isComparing = false) }
            }
        }
    }

    fun restoreCompareFromHistory(record: SavedCompareRecord) {
        _uiState.update {
            it.copy(
                comparePrompt = record.session.prompt,
                compareLeftProviderId = record.session.left.providerId.ifBlank { it.compareLeftProviderId },
                compareRightProviderId = record.session.right.providerId.ifBlank { it.compareRightProviderId },
                compareSession = record.session,
                compareVotedOutcome = null,
                showCompareDialog = true
            )
        }
    }

    fun clearCompareHistory() {
        compareHistoryStore.clear()
        _compareHistory.value = emptyList()
        _snackbarEvents.tryEmit("Cleared comparison history.")
    }

    // ── ChatHub-style Quick Send Bar ─────────────────────────────────────────

    fun toggleQuickSendBar() {
        _uiState.update { state ->
            val nextOpen = !state.quickSendBarOpen
            val defaults = if (state.quickSendSelectedTabIds.isEmpty()) {
                state.orderedTabs.filter { it.provider.id.isNotBlank() }.map { it.tabId }.toSet()
            } else {
                state.quickSendSelectedTabIds.filterTo(LinkedHashSet()) { it in state.tabs }
            }
            state.copy(
                quickSendBarOpen = nextOpen,
                quickSendSelectedTabIds = defaults
            )
        }
    }

    fun toggleQuickSendTarget(tabId: String) {
        _uiState.update { state ->
            val current = if (state.quickSendSelectedTabIds.isEmpty()) {
                state.orderedTabs.filter { it.provider.id.isNotBlank() }.map { it.tabId }.toSet()
            } else {
                state.quickSendSelectedTabIds
            }
            val next = if (tabId in current) current - tabId else current + tabId
            state.copy(quickSendSelectedTabIds = next)
        }
    }

    fun setQuickSendPrompt(text: String) {
        _uiState.update { it.copy(quickSendPrompt = text) }
    }

    fun sendQuickPromptToActiveTab() {
        val state = _uiState.value
        val raw = state.quickSendPrompt.trim()
        if (raw.isBlank()) {
            _snackbarEvents.tryEmit("Write a prompt first.")
            return
        }
        val prompt = SystemPersonas.applyPrefix(_activePersona.value, raw)
        val activeTab = state.activeTab
        _uiState.update { it.copy(quickSendPrompt = "") }
        viewModelScope.launch {
            val outcome = sendPromptToTabOutcome(activeTab.tabId, prompt, startFresh = false)
            _snackbarEvents.tryEmit(
                when (outcome) {
                    is com.multiai.browser.data.compare.SendOutcome.Sent ->
                        "Sent to ${activeTab.customLabel}."
                    is com.multiai.browser.data.compare.SendOutcome.Failed ->
                        "Could not send: ${outcome.reason}"
                }
            )
        }
    }

    fun openCompareWithQuickPrompt() {
        val prompt = _uiState.value.quickSendPrompt.trim()
        _uiState.update { state ->
            val defaultLeft = state.compareLeftProviderId
                ?: state.activeTab.provider.id.takeIf { it.isNotBlank() && it != "generic" }
            val defaultRight = state.compareRightProviderId
                ?: state.orderedTabs.firstOrNull {
                    it.provider.id.isNotBlank() && it.provider.id != "generic" && it.provider.id != defaultLeft
                }?.provider?.id
            state.copy(
                quickSendBarOpen = false,
                comparePrompt = if (prompt.isNotBlank()) prompt else state.comparePrompt,
                compareLeftProviderId = defaultLeft,
                compareRightProviderId = defaultRight,
                compareVotedOutcome = null,
                showCompareDialog = true
            )
        }
    }

    fun broadcastQuickPrompt() {
        val state = _uiState.value
        if (state.isExtracting || state.isCompressing || state.isSecondOpinionSending) return
        val raw = state.quickSendPrompt.trim()
        if (raw.isBlank()) {
            _snackbarEvents.tryEmit("Write a prompt to broadcast first.")
            return
        }
        val selected = state.quickSendSelectedTabIds
        val candidateTabs = state.orderedTabs
            .filter { it.provider.id.isNotBlank() }
            .filter { selected.isEmpty() || it.tabId in selected }
        val targets = com.multiai.browser.data.export.Broadcast.targets(
            candidateTabs.map { tab ->
                com.multiai.browser.data.export.BroadcastTarget(
                    tabId = tab.tabId,
                    providerId = tab.provider.id,
                    providerLabel = tab.customLabel.ifBlank { tab.provider.label }
                )
            }
        )
        if (targets.isEmpty()) {
            _snackbarEvents.tryEmit("Select at least one open AI tab to broadcast to.")
            return
        }
        val prompt = SystemPersonas.applyPrefix(_activePersona.value, raw)
        val sourceTabId = state.activeTabId
        _uiState.update { it.copy(quickSendPrompt = "", quickSendBarOpen = false) }
        activeOperationJob = viewModelScope.launch {
            executeBroadcastQuestion(prompt, targets, sourceTabId)
        }
    }

    fun exportBroadcastRunAsHtml(run: com.multiai.browser.data.export.BroadcastRun) {
        exportFormattedPayload(
            baseName = "Broadcast_${transcriptExporter.buildTimestampString(run.startedAtMs)}",
            extension = "html",
            mimeType = "text/html"
        ) {
            MultiFormatExporter.toHtml(run, heading = "Broadcast")
        }
    }

    fun exportBroadcastRunAsJson(run: com.multiai.browser.data.export.BroadcastRun) {
        exportFormattedPayload(
            baseName = "Broadcast_${transcriptExporter.buildTimestampString(run.startedAtMs)}",
            extension = "json",
            mimeType = "application/json"
        ) {
            MultiFormatExporter.toJson(
                run = run,
                format = MultiFormatExporter.FORMAT_BROADCAST_JSON,
                exportTitle = "Broadcast"
            )
        }
    }

    fun exportComparisonAsHtml() {
        val session = _uiState.value.compareSession ?: return
        val startedAt = System.currentTimeMillis()
        val run = com.multiai.browser.data.compare.CompareRules.document(session, startedAt)
        exportFormattedPayload(
            baseName = "Compare_${transcriptExporter.buildTimestampString(startedAt)}",
            extension = "html",
            mimeType = "text/html"
        ) {
            MultiFormatExporter.toHtml(run, heading = "Comparison")
        }
    }

    fun exportComparisonAsJson() {
        val session = _uiState.value.compareSession ?: return
        val startedAt = System.currentTimeMillis()
        val run = com.multiai.browser.data.compare.CompareRules.document(session, startedAt)
        exportFormattedPayload(
            baseName = "Compare_${transcriptExporter.buildTimestampString(startedAt)}",
            extension = "json",
            mimeType = "application/json"
        ) {
            MultiFormatExporter.toJson(
                run = run,
                format = MultiFormatExporter.FORMAT_COMPARE_JSON,
                exportTitle = "Comparison"
            )
        }
    }

    private fun exportRawMarkdownAsFormat(
        markdown: String,
        baseName: String,
        providerLabel: String,
        sourceUrl: String,
        timestampMs: Long,
        extension: String,
        mimeType: String
    ) {
        exportFormattedPayload(baseName, extension, mimeType) {
            if (extension == "html") {
                MultiFormatExporter.toHtml(markdown, providerLabel, sourceUrl)
            } else {
                MultiFormatExporter.toJson(markdown, providerLabel, sourceUrl, timestampMs)
            }
        }
    }

    private fun exportFormattedPayload(
        baseName: String,
        extension: String,
        mimeType: String,
        buildPayload: suspend () -> String
    ) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val payload = withContext(Dispatchers.Default) { buildPayload() }
            val exported = withContext(Dispatchers.IO) {
                transcriptExporter.exportBinaryDownload(
                    fileName = "$baseName.$extension",
                    mimeType = mimeType,
                    bytes = payload.toByteArray(Charsets.UTF_8),
                    publishToDownloads = true,
                    recordHistory = true
                )
            }
            _snackbarEvents.tryEmit("Saved ${exported.fileName}.")
            val uri = runCatching {
                FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", File(exported.internalFilePath))
            }.getOrNull()
            if (uri != null) {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, exported.fileName)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val chooser = Intent.createChooser(shareIntent, "Share ${exported.fileName}").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { app.startActivity(chooser) }
            }
        }
    }

    // ── Ophel-style Sequential Prompt Queue ──────────────────────────────────

    fun openPromptQueueDialog() {
        _uiState.update { it.copy(showPromptQueueDialog = true) }
    }

    fun dismissPromptQueueDialog() {
        _uiState.update { it.copy(showPromptQueueDialog = false) }
    }

    fun addPromptToQueue(prompt: String) {
        val clean = prompt.trim()
        if (clean.isEmpty()) return
        // r412: persistence caps at MAX_ITEMS; keep the in-memory queue on that same limit so a prompt that
        // was accepted into state cannot silently disappear after the next restart.
        if (_uiState.value.promptQueue.size >= PromptQueueCodec.MAX_ITEMS) {
            _snackbarEvents.tryEmit(
                "Queue is full (${PromptQueueCodec.MAX_ITEMS} prompts). Remove one before adding another."
            )
            return
        }
        _uiState.update { state ->
            val updated = state.promptQueue + clean
            promptQueueStore.save(updated)
            state.copy(promptQueue = updated)
        }
    }

    fun movePromptInQueue(fromIndex: Int, toIndex: Int) {
        _uiState.update { state ->
            if (fromIndex !in state.promptQueue.indices || toIndex !in state.promptQueue.indices) return@update state
            val mutable = state.promptQueue.toMutableList()
            val item = mutable.removeAt(fromIndex)
            mutable.add(toIndex, item)
            promptQueueStore.save(mutable)
            state.copy(promptQueue = mutable)
        }
    }

    fun removePromptFromQueue(index: Int) {
        _uiState.update { state ->
            if (index !in state.promptQueue.indices) return@update state
            val updated = state.promptQueue.filterIndexed { i, _ -> i != index }
            promptQueueStore.save(updated)
            state.copy(promptQueue = updated)
        }
    }

    fun clearPromptQueue() {
        promptQueueJob?.cancel()
        promptQueueStore.save(emptyList())
        _uiState.update {
            it.copy(
                promptQueue = emptyList(),
                isPromptQueueRunning = false,
                promptQueueStatus = null
            )
        }
    }

    fun startPromptQueue() {
        val state = _uiState.value
        if (state.isPromptQueueRunning || state.promptQueue.isEmpty()) return
        promptQueueJob?.cancel()
        promptQueueJob = viewModelScope.launch {
            // r412: read the target tab inside the coroutine, not from the state captured before launch.
            // The active tab can change or close between the tap and the moment this job starts.
            val tab = _uiState.value.tabs[_uiState.value.activeTabId]
            if (tab == null) {
                _uiState.update {
                    it.copy(isPromptQueueRunning = false, promptQueueStatus = "Stopped: target tab closed")
                }
                return@launch
            }
            val tabId = tab.tabId
            webViewPool.setSummarizingTabs(setOf(tabId))
            _uiState.update { it.copy(isPromptQueueRunning = true, promptQueueStatus = "Starting queue...") }
            var completed = 0
            try {
                while (true) {
                    if (tabId !in _uiState.value.tabs) {
                        _uiState.update { it.copy(promptQueueStatus = "Stopped: target tab closed") }
                        return@launch
                    }
                    val currentQueue = _uiState.value.promptQueue
                    val nextPrompt = currentQueue.firstOrNull() ?: break
                    _uiState.update {
                        it.copy(
                            promptQueueStatus = "Sending ${completed + 1} (${currentQueue.size} remaining)..."
                        )
                    }
                    val before = pageTextLength(tabId)
                    val outcome = sendPromptToTabOutcome(tabId, nextPrompt, startFresh = false)
                    if (outcome is com.multiai.browser.data.compare.SendOutcome.Failed) {
                        _uiState.update {
                            it.copy(
                                isPromptQueueRunning = false,
                                promptQueueStatus = "Stopped: ${outcome.reason}"
                            )
                        }
                        _snackbarEvents.tryEmit("Prompt queue stopped: ${outcome.reason}")
                        return@launch
                    }
                    _uiState.update {
                        val remaining = it.promptQueue.drop(1)
                        promptQueueStore.save(remaining)
                        it.copy(
                            promptQueue = remaining,
                            promptQueueStatus = "Waiting for reply to finish..."
                        )
                    }
                    val currentTab = _uiState.value.tabs[tabId] ?: tab
                    val profile = scraperConfigRepository.getProfile(currentTab.provider.id, currentTab.currentUrl)
                    val verdict = awaitAnswer(
                        tabId = tabId,
                        providerId = currentTab.provider.id,
                        providerLabel = currentTab.customLabel,
                        fallbackUrl = currentTab.currentUrl,
                        fallbackTitle = currentTab.title,
                        profile = profile,
                        beforeLength = before
                    )
                    if (verdict is AnswerWait.Verdict.TabClosed) {
                        _uiState.update { it.copy(promptQueueStatus = "Stopped: target tab closed") }
                        return@launch
                    }
                    completed++
                }
                _uiState.update {
                    it.copy(
                        isPromptQueueRunning = false,
                        promptQueueStatus = "Finished $completed queued prompt${if (completed == 1) "" else "s"}."
                    )
                }
                notifyReplyIfAway(tabId, "Prompt queue ($completed completed)")
                _snackbarEvents.tryEmit("Finished $completed queued prompt(s) on ${tab.customLabel}.")
            } finally {
                webViewPool.setSummarizingTabs(emptySet())
                _uiState.update { it.copy(isPromptQueueRunning = false) }
            }
        }
    }

    fun stopPromptQueue() {
        promptQueueJob?.cancel()
        promptQueueJob = null
        _uiState.update {
            it.copy(isPromptQueueRunning = false, promptQueueStatus = "Paused by user.")
        }
    }

    // ── Ophel-style Live In-Page Chat Outline ────────────────────────────────

    fun openLiveOutlineDialog() {
        _uiState.update { it.copy(showLiveOutlineDialog = true) }
        refreshLiveOutline()
    }

    fun dismissLiveOutlineDialog() {
        _uiState.update { it.copy(showLiveOutlineDialog = false) }
    }

    fun refreshLiveOutline() {
        val tab = _uiState.value.activeTab
        val profile = scraperConfigRepository.getProfile(tab.provider.id, tab.currentUrl)
        viewModelScope.launch {
            val raw = runCatching {
                webViewPool.evaluateJavascriptAsync(tab.tabId, LivePageOutline.extractScript(profile))
            }.getOrNull()
            val items = LivePageOutline.parseItems(raw)
            _uiState.update { it.copy(liveOutlineItems = items) }
        }
    }

    fun jumpToLiveOutlineItem(index: Int) {
        val tabId = _uiState.value.activeTabId
        _uiState.update { it.copy(showLiveOutlineDialog = false) }
        webViewPool.evaluateJavascript(tabId, LivePageOutline.jumpScript(index)) {}
    }

    /**
     * r397: waits for the answer instead of looking once.
     *
     * The old code read the tab the instant the send came back, so a model that took a second to answer was
     * reported as having answered nothing - his Duck.ai screenshot, where the reply was on the page while the app
     * said it was not. This polls the page's own text length every [AnswerWait.POLL_INTERVAL_MS] for up to
     * [AnswerWait.ANSWER_WINDOW_MS], and only reads the conversation when the page has actually grown: the reader
     * is expensive, and asking it thirty times to say "nothing yet" is not a wait, it is a spin.
     *
     * The growth is also the evidence that separates the two facts the old sentence ran together: a page that grew
     * and produced no readable turn means the model answered and the reader missed it, which is this app's fault
     * and says so; a page that never grew means nothing was answered.
     */
    private suspend fun awaitAnswer(
        tabId: String,
        providerId: String,
        providerLabel: String,
        fallbackUrl: String,
        fallbackTitle: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        beforeLength: Int
    ): AnswerWait.Verdict {
        var waited = 0L
        var growth = 0
        var lastAnswer: String? = null
        while (waited < AnswerWait.ANSWER_WINDOW_MS) {
            delay(AnswerWait.POLL_INTERVAL_MS)
            waited += AnswerWait.POLL_INTERVAL_MS
            // r412: a closed tab has no page to grow and no answer to read; waiting out the whole window
            // would hold a comparison slot or a prompt queue run for nothing.
            if (tabId !in _uiState.value.tabs) {
                DiagnosticRecorder.logSync("COMPARE", "tab closed while waiting for " + providerId)
                return AnswerWait.Verdict.TabClosed
            }
            val now = pageTextLength(tabId)
            growth = (now - beforeLength).coerceAtLeast(0)
            // Nothing has been written yet: one more poll, and no transcript read in the meantime.
            if (growth < AnswerWait.GROWTH_THRESHOLD) continue
            val turns = runCatching {
                readTranscriptForCompare(
                    tabId = tabId,
                    providerId = providerId,
                    providerLabel = providerLabel,
                    fallbackUrl = fallbackUrl,
                    fallbackTitle = fallbackTitle,
                    profile = profile,
                    timestampMs = System.currentTimeMillis()
                )?.messages?.map { message ->
                    message.role to message.segments.joinToString("\n") { it.content }
                }
            }.getOrNull()
            lastAnswer = AnswerWait.lastAnswer(turns.orEmpty())
            if (!lastAnswer.isNullOrBlank()) {
                DiagnosticRecorder.logSync("COMPARE", "answer read from " + providerId + " after " + waited + "ms")
                return AnswerWait.Verdict.Read(lastAnswer!!)
            }
            // The page grew and the reader found nothing in it. Give it one more poll in case the turn is still
            // rendering, then stop: waiting longer cannot make a selector match.
            if (waited >= AnswerWait.POLL_INTERVAL_MS * 2) break
        }
        DiagnosticRecorder.logSync(
            "COMPARE",
            "no answer from " + providerId + " after " + waited + "ms growth=" + growth
        )
        return AnswerWait.verdict(lastAnswer, growth, waited)
    }

    /** r397: how much text the page is showing, which is the cheapest evidence that a model wrote something. */
    private suspend fun pageTextLength(tabId: String): Int {
        val raw = runCatching {
            webViewPool.evaluateJavascriptAsync(
                tabId,
                "(function(){ try { return String((document.body && document.body.innerText || '').length); } " +
                    "catch (e) { return '-1'; } })()"
            )
        }.getOrNull() ?: return 0
        return raw.trim().trim('"').toIntOrNull() ?: 0
    }

    // ── r355: share as a public link ─────────────────────────────────────────
    // Off by default. The document is built first, the confirm names it, and the gate refuses before anything
    // leaves - including, today, because this build has no share host at all.

    private val shareStore =
        com.multiai.browser.data.share.ShareStore(application.applicationContext)
    private val _shareEnabled = MutableStateFlow(shareStore.enabled())
    val shareEnabled: StateFlow<Boolean> = _shareEnabled.asStateFlow()

    fun setSharingEnabled(on: Boolean) {
        shareStore.setEnabled(on)
        _shareEnabled.value = on
        _snackbarEvents.tryEmit(
            if (on) "Sharing is on. The action appears in the menu, and nothing is sent until you confirm it."
            else "Sharing is off. The share action is gone."
        )
    }

    /** r355: read the active tab and build exactly what a share would send, before any confirm is shown. */
    fun openShareDialog() {
        val tab = _uiState.value.activeTab
        viewModelScope.launch {
            val profile = scraperConfigRepository.getProfile(tab.provider.id, tab.currentUrl)
            val transcript = runCatching {
                readTranscriptForCompare(
                    tabId = tab.tabId,
                    providerId = tab.provider.id,
                    providerLabel = tab.customLabel,
                    fallbackUrl = tab.currentUrl,
                    fallbackTitle = tab.provider.label,
                    profile = profile,
                    timestampMs = System.currentTimeMillis()
                )
            }.getOrNull()
            val text = transcript?.markdownContent?.trim().orEmpty()
            if (text.isEmpty()) {
                _snackbarEvents.tryEmit("Could not read this conversation, so there is nothing to share.")
                return@launch
            }
            val document = com.multiai.browser.data.share.ShareDocument.of(
                title = tab.title.ifBlank { tab.customLabel },
                providerLabel = tab.provider.label,
                sourceUrl = tab.currentUrl,
                text = text
            )
            _uiState.update { it.copy(showShareDialog = true, shareDocument = document) }
        }
    }

    fun dismissShareDialog() {
        _uiState.update { it.copy(showShareDialog = false, shareDocument = null) }
    }

    /**
     * r355: the person answered the confirm with yes. The gate is asked first and it is the only path to an
     * upload; with no host configured it refuses with the sentence the screen shows.
     */
    fun confirmShare() {
        val document = _uiState.value.shareDocument ?: return
        val destination = com.multiai.browser.data.share.ShareDestination.NONE
        val alreadySharedAt = shareStore.alreadyShared()[document.fingerprint]
        when (
            val verdict = com.multiai.browser.data.share.ShareRules.gate(
                shareEnabled = _shareEnabled.value,
                confirmed = true,
                document = document,
                destination = destination,
                alreadySharedAtMs = alreadySharedAt
            )
        ) {
            is com.multiai.browser.data.share.ShareGateResult.Refused -> {
                _snackbarEvents.tryEmit(verdict.reason)
                DiagnosticRecorder.logSync("SHARE", "refused: " + verdict.reason)
                return
            }
            is com.multiai.browser.data.share.ShareGateResult.Allowed -> Unit
        }
        viewModelScope.launch {
            val uploaded = com.multiai.browser.data.share.NoShareHost.upload(document, destination)
            uploaded.fold(
                onSuccess = { id ->
                    shareStore.recordShared(document.fingerprint, System.currentTimeMillis())
                    val link = com.multiai.browser.data.share.ShareRules.linkFor(destination, id).orEmpty()
                    _uiState.update { it.copy(showShareDialog = false, shareDocument = null) }
                    _snackbarEvents.tryEmit("Shared: " + link)
                },
                onFailure = { error ->
                    _snackbarEvents.tryEmit(
                        "The upload failed: " + (error.localizedMessage ?: "no reason was given")
                    )
                    DiagnosticRecorder.logSync("SHARE", "upload failed: " + error.localizedMessage)
                }
            )
        }
    }

    /**
     * r354: one document for the comparison, through the broadcast machinery that already writes one file for
     * several providers (`Broadcast.run`), so there is no second writer.
     */
    fun saveComparisonDocument() {
        val session = _uiState.value.compareSession ?: return
        val startedAt = System.currentTimeMillis()
        val run = com.multiai.browser.data.compare.CompareRules.document(session, startedAt)
        viewModelScope.launch {
            val written = runCatching {
                withContext(Dispatchers.IO) {
                    transcriptExporter.exportMarkdown(
                        markdownContent = run.markdown(),
                        timestampMs = startedAt,
                        publishToDownloads = true
                    )
                }
            }.getOrNull()
            _snackbarEvents.tryEmit(
                if (written != null) {
                    run.summaryLine() + ". Saved " + written.fileName + "."
                } else {
                    "The comparison document could not be written."
                }
            )
        }
    }

    /** r217: the review instruction. The answer goes in whole up to the cap, because a truncated answer draws false criticism. */
    // r396: `buildCritiquePrompt` is gone. It carried the other model's answer and nothing else, which asked the
    // second model to grade prose it could not check; [SecondOpinion.buildPrompt] carries the question as well.

    // ── r218: auto-scroll capture ───────────────────────────────────────────
    // The manual-scroll path already captures one turn at a time as the page moves; what it needed was a
    // hand. This walks the conversation to the top on a timer and then finishes through the ordinary
    // extraction path, so the file, the compression and the handoff are the same ones the second press of
    // a manual capture produces.
    fun startAutoScrollCapture() {
        val state = _uiState.value
        if (!state.autoScrollCaptureEnabled) {
            _snackbarEvents.tryEmit("Auto-scroll is turned off in Settings.")
            return
        }
        if (state.isAutoScrolling || state.isExtracting || state.isCompressing) return
        val tab = state.activeTab
        val profile = scraperConfigRepository.getProfile(tab.provider.id, tab.currentUrl)
        val timestampMs = System.currentTimeMillis()
        val chainId = tab.activeChainId ?: "chain_$timestampMs"
        activeOperationJob = viewModelScope.launch {
            if (manualCaptureSession?.tabId != tab.tabId) {
                startManualCapture(
                    tabId = tab.tabId,
                    providerId = tab.provider.id,
                    providerLabel = tab.customLabel,
                    fallbackUrl = tab.currentUrl,
                    fallbackTitle = tab.provider.label,
                    profile = profile,
                    timestampMs = timestampMs,
                    chainId = chainId,
                    hopNumber = tab.nextHopNumber,
                    intent = CaptureIntent.SUMMARIZE
                )
            }
            if (manualCaptureSession?.tabId != tab.tabId) return@launch
            _uiState.update { it.copy(isAutoScrolling = true) }
            _snackbarEvents.tryEmit("Scrolling the conversation up to the top...")
            driveAutoScroll(tab.tabId)
            _uiState.update { it.copy(isAutoScrolling = false) }
            // Finishing goes through the same call the Save press uses, so everything downstream is shared.
            runExtractAndCompress(targetTabId = tab.tabId, openTargetPicker = false)
        }
    }

    /**
     * r218: one step per call, using the scroller the capture script already resolved.
     *
     * r364: it never stops by itself. There is no top to reach and no step ceiling and no deadline: it keeps
     * scrolling up, a pause at a time, until the capture is cancelled or saved - which is the only way any capture
     * ends now. It returns when the person stops it, and it returns quietly on a page that stops answering, because
     * a capture that has already collected turns must still be saveable.
     */
    private suspend fun driveAutoScroll(tabId: String) {
        // r365: the loop is AutoScrollLoop, where a step source that never stops can be driven by a test. This
        // function is the page half - one scroll step, and the pause the loop asks for - so a ceiling or a deadline
        // re-introduced here would have to be re-introduced in a place that has neither.
        val exit = com.multiai.browser.scraper.AutoScrollLoop.run(
            isCancelled = { captureCancelRequested },
            hasSession = { manualCaptureSession != null },
            step = { autoScrollStep(tabId) },
            pause = { delay(it) }
        )
        DiagnosticRecorder.log("AUTO_SCROLL_EXIT", exit.name)
    }

    /**
     * r365: one scroll step.
     *
     * `answered = false` is a page that did not answer at all; the loop treats that as its third and last exit, so a
     * capture that has already collected turns stays saveable.
     */
    private suspend fun autoScrollStep(tabId: String): com.multiai.browser.scraper.AutoScrollLoop.Step {
        val raw = try {
            webViewPool.evaluateJavascriptAsync(tabId, AUTO_SCROLL_STEP_SCRIPT)
        } catch (t: Throwable) {
            null
        }
        val obj = raw?.let { parseEvalJsonObject(it) }
            ?: return com.multiai.browser.scraper.AutoScrollLoop.Step(
                atTop = false,
                pageLoading = false,
                answered = false
            )
        return com.multiai.browser.scraper.AutoScrollLoop.Step(
            atTop = obj.optBoolean("atTop", false),
            pageLoading = obj.optBoolean("pageLoading", false),
            answered = true
        )
    }

    /** r218: the settings switch. Persisted, and mirrored into the UI state so the menu can follow it. */
    fun setAutoScrollCaptureEnabled(enabled: Boolean) {
        capturePreferences.setAutoScrollEnabled(enabled)
        _uiState.update { it.copy(autoScrollCaptureEnabled = enabled) }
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

    fun dismissHandoffBanner() {
        _uiState.update { it.copy(activeHandoffBanner = null) }
    }

    fun setAutoAttachRawMd(enabled: Boolean) {
        _uiState.update { it.copy(autoAttachRawMdOnFileChooser = enabled) }
    }

    /**
     * r292: the handoff asks the probe before it types.
     *
     * The probe reads the target page, ContextProbe.fit turns that into one sentence, and when the app
     * cannot promise the brief fits the sentence is shown and the transfer waits for a tap. Nothing here
     * refuses a handoff: confirmHandoffTransfer runs the same transfer whatever the verdict said. When the
     * probe cannot run at all the transfer starts immediately, exactly as it did before this round, so a
     * probe failure never becomes a handoff failure.
     */
    fun transferHandoffToTarget(
        targetTabId: String,
        startFreshChat: Boolean,
        attachRawMd: Boolean = false,
        autoSend: Boolean = false
    ) {
        val handoff = _uiState.value.latestHandoffReady ?: return
        val targetTab = _uiState.value.tabs[targetTabId] ?: return
        val briefChars = handoff.handoffBriefContent?.length ?: 0
        if (startFreshChat) {
            // The fresh page has not loaded, so there is nothing to probe and nothing is claimed about the
            // page currently in front of the user.
            val gate = ContextProbe.handoffGate(
                providerId = targetTab.provider.id,
                probeRaw = null,
                briefChars = briefChars,
                pageWillBeReplaced = true
            )
            if (gate.needsConfirmation) {
                _uiState.update {
                    it.copy(
                        handoffFitWarning = PendingHandoffTransfer(
                            targetTabId, startFreshChat, attachRawMd, autoSend, gate
                        )
                    )
                }
                return
            }
            performHandoffTransfer(targetTabId, startFreshChat, attachRawMd, autoSend)
            return
        }
        val probeProfile = scraperConfigRepository.getProfile(
            providerId = targetTab.provider.id,
            currentUrl = targetTab.currentUrl
        )
        viewModelScope.launch {
            val raw = runCatching {
                webViewPool.evaluateJavascriptAsync(
                    targetTabId,
                    ContextProbe.buildProbeScript(probeProfile)
                )
            }.getOrNull()
            val gate = ContextProbe.handoffGate(
                providerId = targetTab.provider.id,
                probeRaw = raw,
                briefChars = briefChars
            )
            if (gate.needsConfirmation) {
                _uiState.update {
                    it.copy(
                        handoffFitWarning = PendingHandoffTransfer(
                            targetTabId, startFreshChat, attachRawMd, autoSend, gate
                        )
                    )
                }
                return@launch
            }
            performHandoffTransfer(targetTabId, startFreshChat, attachRawMd, autoSend)
        }
    }

    /** r292: the tap the warning waited for. Runs the same transfer the picker asked for. */
    fun confirmHandoffTransfer() {
        val pending = _uiState.value.handoffFitWarning ?: return
        _uiState.update { it.copy(handoffFitWarning = null) }
        performHandoffTransfer(
            pending.targetTabId, pending.startFreshChat, pending.attachRawMd, pending.autoSend
        )
    }

    /** r292: the warning dismissed. Nothing was typed and nothing was lost. */
    fun dismissHandoffTransferWarning() {
        _uiState.update { it.copy(handoffFitWarning = null) }
    }

    private fun performHandoffTransfer(
        targetTabId: String,
        startFreshChat: Boolean,
        attachRawMd: Boolean = false,
        autoSend: Boolean = false
    ) {
        val handoff = _uiState.value.latestHandoffReady ?: return
        val targetTab = _uiState.value.tabs[targetTabId] ?: return
        val targetProvider = targetTab.provider

        val targetUrl = if (startFreshChat) targetProvider.freshUrl else targetTab.currentUrl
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
                    webViewPool.loadUrl(targetTabId, targetProvider.freshUrl)
                    delay(350L)
                }

                val profile = scraperConfigRepository.getProfile(
                    providerId = targetProvider.id,
                    currentUrl = _uiState.value.tabs[targetTabId]?.currentUrl ?: targetProvider.url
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
                var promptText = HandoffInjector.buildTransferPrompt(
                    handoffBriefContent = handoff.handoffBriefContent,
                    sourceProviderLabel = handoff.sourceProviderLabel,
                    rawTranscriptFileName = rawFileName,
                    attachRawMd = attachRawMd
                )
                val targetLabel = targetTab.customLabel
                val hopNumber = handoff.hopNumber
                var fileAttached = false
                if (attachRawMd) {
                    // r276: three ways, one at a time, and the file's name on the page is what decides.
                    val attachOutcome = attachMarkdownWithRotation(
                        tabId = targetTabId,
                        profile = profile,
                        filePath = handoff.rawTranscriptPath,
                        providerLabel = targetLabel,
                        turn = hopNumber
                    )
                    fileAttached = attachOutcome.attached
                    if (fileAttached) {
                        _uiState.update { it.copy(autoAttachRawMdOnFileChooser = false) }
                        attachOutcome.method?.let { method ->
                            _snackbarEvents.tryEmit(AttachmentRotation.successSentence(targetLabel, method))
                        }
                    } else {
                        // r237: an attachment the target will not take is not a reason to abandon the transfer.
                        // This used to throw, so a provider with no file chooser got no brief at all - the exact
                        // "it did not move my chat" outcome, caused by the optional half of the handoff.
                        _snackbarEvents.tryEmit(AttachmentRotation.failureSentence(targetLabel, rawFileName))
                        // The prompt must not promise an attachment that is not there.
                        promptText = HandoffInjector.buildTransferPrompt(
                            handoffBriefContent = handoff.handoffBriefContent,
                            sourceProviderLabel = handoff.sourceProviderLabel,
                            rawTranscriptFileName = rawFileName,
                            attachRawMd = false
                        )
                    }
                }

                // R06: the preamble goes into the composer with the brief, unsent, so it is on screen before
                // the model sees it. With the switch off this is the same string it was.
                val inPageToolsOn = settingsRepository.getCurrent().inPageToolsEnabled
                // R06b: the tool reads the chat this transfer came FROM. During a handoff the page in front of
                // the model is the target, so a tool that reported "the page you are on" would report the
                // conversation the user is leaving - and the model would believe it was looking at something
                // relevant to the brief it was just given.
                val sourceTab = _uiState.value.tabs[handoff.sourceTabId]
                val inPageTool = PageContextTool(
                    source = PageContextSource {
                        PageContext(
                            url = sourceTab?.currentUrl.orEmpty(),
                            title = sourceTab?.title.orEmpty(),
                            note = PageContextTool.SOURCE_CHAT_NOTE,
                            providerLabel = handoff.sourceProviderLabel,
                            includeFullUrl = settingsRepository.getCurrent().inPageToolFullUrlEnabled
                        )
                    },
                    description = PageContextTool.SOURCE_CHAT_DESCRIPTION
                )
                // The baseline is read before anything is typed, so a reply that was already on the page can
                // never be mistaken for this message's answer and run as if the model had just asked.
                val inPageBaseline = if (inPageToolsOn) {
                    readAssistantBubblesForWatch(targetTabId, profile).orEmpty()
                } else {
                    emptyList()
                }
                // R06c: what "the same page" means for the watch. The target is compared by origin, because a
                // provider rewrites its own address when the first message is sent (chatgpt.com/ becomes
                // /c/<id>) and an exact compare would cancel the watch on the user's own Send. The source is
                // compared exactly: nothing in a handoff navigates it, so a change there is the user's doing.
                val targetOriginAtStart = PageAddress.originOf(targetTab.currentUrl)
                val sourceUrlAtStart = sourceTab?.currentUrl.orEmpty()
                // R07: the tools this run can actually execute, and no others. A tool the app cannot run is
                // never advertised, because the model would call it and the user would read a failure.
                val inPageTools: List<ToolExecutor> = listOf(inPageTool, webSearchTool)
                promptText = withInPageTools(promptText, inPageTools)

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

                    if (attemptResult.blockedByDraft) {
                        // r256: the composer already holds his text. Nothing was typed, there is nothing to
                        // verify, and a retry would only re-read the same paragraph, so stop here with the
                        // guard's sentence rather than the measured-failure line.
                        injectResult = attemptResult.copy(attempts = attempts)
                        break
                    }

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
                    if (!HandoffInjector.shouldRetryInjection(
                            attempts,
                            attemptResult.injected,
                            attemptResult.blockedByDraft
                        )
                    ) break
                }
                if (!injectResult.injected && !injectResult.blockedByDraft) {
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
                            targetProviderId = targetProvider.id,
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
                    if (inPageToolsOn) {
                        startInPageToolWatch(
                            targetTabId = targetTabId,
                            profile = profile,
                            label = targetTab.customLabel,
                            baseline = inPageBaseline,
                            tools = inPageTools,
                            sourceTabId = handoff.sourceTabId,
                            targetOriginAtStart = targetOriginAtStart,
                            sourceUrlAtStart = sourceUrlAtStart
                        )
                    } else {
                        cancelInPageToolWatch()
                    }
                } else {
                    // Nothing was typed, so there is nothing to watch for.
                    cancelInPageToolWatch()
                    val hint = if (!isReady) {
                        "page timed out waiting for the input box"
                    } else {
                        injectResult.reason ?: "selector mismatch"
                    }
                    if (injectResult.blockedByDraft) {
                        // r256: the guard's sentence already says what happened and what to do. The generic
                        // "use Re-inject Brief" hint would be wrong advice here, because re-injecting hits the
                        // same paragraph and stops again.
                        _snackbarEvents.tryEmit(hint)
                    } else {
                        _snackbarEvents.tryEmit(
                            "Could not confirm the brief in ${targetTab.customLabel} ($hint). Use Re-inject Brief, or paste it manually."
                        )
                    }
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
            providerId = activeTab.provider.id,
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
            val outcome = attachMarkdownWithRotation(
                tabId = activeTab.tabId,
                profile = profile,
                filePath = banner.event.rawTranscriptPath,
                providerLabel = activeTab.customLabel
            )
            if (outcome.attached) {
                _uiState.update { it.copy(autoAttachRawMdOnFileChooser = false) }
            }
            val attachMethod = outcome.method
            _snackbarEvents.tryEmit(
                if (outcome.attached && attachMethod != null) {
                    AttachmentRotation.successSentence(activeTab.customLabel, attachMethod)
                } else {
                    AttachmentRotation.failureSentence(activeTab.customLabel, rawMdName)
                }
            )
        }
    }

    fun reinjectActiveHandoffBrief() {
        val banner = _uiState.value.activeHandoffBanner ?: return
        val activeTab = _uiState.value.tabs[banner.targetTabId] ?: _uiState.value.activeTab
        val profile = scraperConfigRepository.getProfile(
            providerId = activeTab.provider.id,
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

    /**
     * r278: the page's own data layer, read before any DOM is touched, or null when it cannot answer.
     *
     * Gemini, DeepSeek, Perplexity, Claude and ChatGPT hold the conversation in the page's own state. The reader asks the page
     * for it with the page's own credentials, and [PageDataLayer] parses the body here, where it can be tested
     * against a recorded payload without a device. Null is the whole contract: the caller then runs exactly the
     * path it ran before this round. Every failure is named in the diagnostic log rather than retried.
     */
    private suspend fun readPageDataLayer(
        tabId: String,
        providerId: String,
        providerLabel: String,
        fallbackUrl: String,
        fallbackTitle: String,
        timestampMs: Long
    ): ExtractedTranscript? = withContext(Dispatchers.Main) {
        val mechanism = PageDataLayer.mechanismFor(providerId) ?: return@withContext null
        // r344: this read's outcome is the only one the fallback may describe.
        captureCancelRequested = false
        endpointStatus = null
        DiagnosticRecorder.log("DATA_LAYER_START", "$providerId via ${mechanism.label}")
        val startObj = runCatching {
            webViewPool.evaluateJavascriptAsync(tabId, PageDataLayer.buildReadScript(providerId))
                ?.let { parseEvalJsonObject(it) }
        }.getOrNull()
        if ((startObj?.optBoolean("supported") ?: false) != true) {
            // r384: a skip is a reason, not an absence. Leaving endpointStatus null here is what turned every one
            // of these four exits into "the page did not answer the read at all" in the fallback's sentence.
            val skipReason = startObj?.optString("reason").orEmpty().ifBlank { "no_answer" }
            endpointStatus = PageDataLayer.describeSkip(skipReason)
            DiagnosticRecorder.log(
                "DATA_LAYER_SKIP",
                "$providerId: no data layer on this page ($skipReason)"
            )
            return@withContext null
        }
        var start = startObj
        // r344: the retry re-issues the same read, so the token this attempt picked has to outlive the
        // block that picked it.
        var pickedToken: String? = null
        // r338: a reader whose credential has to be chosen asks for a second start. Kimi's page holds several
        // tokens and only one of them may be usable, so the page hands back the candidates and Kotlin picks
        // (KimiAuth), where a test can reach the rule.
        if (start?.optBoolean("needsToken") == true) {
            val candidates = KimiAuth.candidates(start.optJSONArray("candidates"))
            val picked = KimiAuth.pick(candidates, System.currentTimeMillis())
            if (picked == null) {
                endpointStatus = PageDataLayer.describeSkip("no_usable_token")
                DiagnosticRecorder.log(
                    "DATA_LAYER_SKIP",
                    "$providerId: no usable token among ${candidates.size} candidate(s)"
                )
                return@withContext null
            }
            val pickedKey = candidates.firstOrNull { it.token == picked }?.key.orEmpty()
            DiagnosticRecorder.log(
                "DATA_LAYER_TOKEN",
                "$providerId: ${candidates.size} candidate(s), picked $pickedKey"
            )
            pickedToken = picked
            start = runCatching {
                webViewPool.evaluateJavascriptAsync(tabId, PageDataLayer.buildReadScript(providerId, picked))
                    ?.let { parseEvalJsonObject(it) }
            }.getOrNull()
        }
        if ((start?.optBoolean("started") ?: false) != true) {
            val skipReason = start?.optString("reason").orEmpty().ifBlank { "not_started" }
            endpointStatus = PageDataLayer.describeSkip(skipReason)
            DiagnosticRecorder.log(
                "DATA_LAYER_SKIP",
                "$providerId: $skipReason"
            )
            return@withContext null
        }
        val statusScript = PageDataLayer.buildStatusScript()
        // r364: there is no deadline any more. The read runs until the page answers or the person cancels; his
        // words are that a capture must never be cut by a clock, and that endpoint mode gets a Cancel control so a
        // read that would run forever can still be stopped. The retry stays, because it fires on a *failure the
        // page reported*, not on a wait.
        var rawStatus: String? = null
        var attempt = 1
        // r385: the stall this read ended on, if it ended on one, and how long it ran.
        var stalledStatus: String? = null
        var waitedMs = 0L
        while (attempt <= DataLayerBudget.MAX_ATTEMPTS) {
            if (attempt > 1) {
                // A retry has to re-issue the page's own read: watching the state the first attempt left
                // behind would only watch a state that is already finished or already broken.
                val restarted = runCatching {
                    webViewPool.evaluateJavascriptAsync(
                        tabId,
                        PageDataLayer.buildReadScript(providerId, pickedToken)
                    )?.let { parseEvalJsonObject(it) }
                }.getOrNull()
                if ((restarted?.optBoolean("started") ?: false) != true) {
                    DiagnosticRecorder.log(
                        "DATA_LAYER_SKIP",
                        "$providerId: retry $attempt could not restart the read " +
                            "(${restarted?.optString("reason").orEmpty().ifBlank { "no answer" }})"
                    )
                    break
                }
            }
            val polled = pollDataLayerStatus(tabId, statusScript)
            waitedMs = polled.waitedMs
            if (polled.stop == com.multiai.browser.scraper.CapturePoll.Stop.CANCELLED) {
                // The person stopped it. Nothing retries after that.
                break
            }
            if (polled.stalled) {
                // r385: the read stopped making progress. Re-issuing it is the only thing this side can do, and it
                // is what clears a wedged script or a token the page has since replaced; after the last attempt the
                // read is over and the fallback names the stall.
                stalledStatus = com.multiai.browser.scraper.CaptureStall.statusWord(
                    polled.stallStop,
                    polled.waitedMs
                )
                DiagnosticRecorder.log(
                    "DATA_LAYER_STALL",
                    "$providerId: $stalledStatus, attempt $attempt of " + DataLayerBudget.MAX_ATTEMPTS
                )
                attempt++
                continue
            }
            rawStatus = polled.lastStatus
            // r384: the retry this function's own comment has promised since r364, which the loop never ran:
            // `attempt` was never incremented and the loop left after the first poll whatever the page said. It
            // fires on a failure the page reported and on nothing else - an empty payload is an answer, and a
            // cancelled read never reaches this line. Restarting re-reads the page's own token, which is the point:
            // the common Gemini failure is a token that expired between the page loading and the press.
            val polledStatus = PageDataLayer.describeStatus(polled.lastStatus)
            if (!DataLayerBudget.retryAfterFailure(polledStatus)) break
            DiagnosticRecorder.log(
                "DATA_LAYER_RETRY",
                "$providerId: the page reported its own read failed ($polledStatus), attempt $attempt of " +
                    DataLayerBudget.MAX_ATTEMPTS
            )
            attempt++
        }
        if (rawStatus == null && stalledStatus != null) {
            // r385: the read ended on silence, not on an answer. This is the ending his log could not show: the
            // attempt started, nothing came back, and no decision was ever written.
            endpointStatus = stalledStatus
            DiagnosticRecorder.log(
                "DATA_LAYER_STALLED",
                "$providerId: $stalledStatus after $waitedMs ms; the read is over"
            )
            return@withContext null
        }
        val transcript = withContext(Dispatchers.Default) {
            PageDataLayer.parseStatus(
                rawStatus = rawStatus,
                providerId = providerId,
                providerLabel = providerLabel,
                fallbackUrl = fallbackUrl,
                fallbackTitle = fallbackTitle,
                timestampMs = timestampMs
            )
        }
        if (transcript == null) {
            // r359: keep the page's own verdict. It already distinguishes a payload over the cap from an empty
            // one, a read that never finished and an error the page reported; this is where that knowledge was
            // being thrown away.
            endpointStatus = PageDataLayer.describeStatusFor(providerId, rawStatus)
            DiagnosticRecorder.log("DATA_LAYER_EMPTY", "$providerId: $endpointStatus")
            return@withContext null
        }
        DiagnosticRecorder.log(
            "DATA_LAYER_OK",
            "$providerId: ${transcript.messages.size} messages from ${mechanism.label}"
        )
        // r386: Gemini hands back a cursor for the older history with every page. When there is one the read
        // continues past the first page; when there is not, the conversation fits in one page and nothing below
        // changes - which is why the single-page case that works on his phone stays byte-identical.
        if (mechanism == com.multiai.browser.scraper.DataLayerMechanism.GEMINI) {
            val firstPayload = PageDataLayer.payloadOf(rawStatus)
            val firstCursor = PageDataLayer.geminiCursor(firstPayload)
            // r387: a first page is not allowed to call itself the whole conversation just because no cursor came
            // back. A full page with no cursor is a case where truncation and completeness look identical, so it
            // goes down the same path as a continuation and ends with a file that says it could not be sure.
            val ending = PageDataLayer.geminiEnding(transcript.messages.size, firstCursor != null)
            if (ending != PageDataLayer.GeminiEnding.COMPLETE) {
                return@withContext continueGeminiHistory(
                    tabId = tabId,
                    providerId = providerId,
                    providerLabel = providerLabel,
                    fallbackUrl = fallbackUrl,
                    timestampMs = timestampMs,
                    firstPayload = firstPayload,
                    firstCursor = firstCursor,
                    firstTranscript = transcript,
                    unverifiedEnd = ending == PageDataLayer.GeminiEnding.UNVERIFIED,
                    frameSignature = com.multiai.browser.scraper.CaptureOutcome.statusObject(rawStatus)
                        ?.optString("frameSig").orEmpty()
                )
            }
        }
        // r360 said here that a read which stopped exactly on the provider's page boundary was one page of the
        // conversation and that this build could not ask for the next one. r386 can ask, so the sentence is no
        // longer true and is no longer shown: a 200-message read with no cursor is a conversation that fits in one
        // page, and a 200-message read with a cursor now continues instead of stopping. The count is still logged,
        // because it is the number that tells a reader the read landed on the boundary.
        if (PageDataLayer.looksLikeOnePage(providerId, transcript.messages.size)) {
            DiagnosticRecorder.logSync(
                "DATA_LAYER_PAGE_BOUNDARY",
                "$providerId: " + transcript.messages.size + " messages, exactly one page"
            )
        }
        captureCancelRequested = false
        transcript
    }

    /** r344: one read's endpoint timeout, kept so the fallback's own failure can name both paths. */
    /**
     * r344: the last endpoint read that ran out of budget, or null when the last one answered. Read by the
     * scroll path's refusal sentences, cleared when a read succeeds or a new one starts.
     */
    /**
     * r364: set by the Cancel control, read by the endpoint poll. There is no timeout to race it any more, so this
     * flag is the only thing that stops a read the page has not finished.
     */
    private var captureCancelRequested = false


    /**
     * r359: what [PageDataLayer.describeStatus] said about the last endpoint read, so the sentence the person
     * reads names the actual cause - payload over the cap, empty payload, a read that never finished, an error
     * the page reported - instead of "no messages".
     */
    private var endpointStatus: String? = null

    /**
     * r384: one line per capture press in the always-on capture ledger.
     *
     * Deliberately not `DiagnosticRecorder`: that recorder is off by default and every line it is given is dropped
     * before it is written, which is how the fallback stayed invisible for two rounds. This writes on IO, keeps the
     * last [com.multiai.browser.scraper.CaptureRouteLedger.MAX_LINES] attempts, and a write that fails is swallowed
     * - a ledger is evidence, never a reason to end a capture.
     */
    private suspend fun recordCaptureRoute(
        providerId: String,
        mode: String,
        endpointStatus: String,
        endpointMessages: Int,
        decision: String,
        phase: String = com.multiai.browser.scraper.CaptureRouteLedger.PHASE_END,
        waitedMs: Long = 0L,
        waitingOn: String = ""
    ) {
        withContext(Dispatchers.IO) {
            com.multiai.browser.scraper.CaptureRouteLedger.record(
                context = getApplication<Application>(),
                attempt = com.multiai.browser.scraper.CaptureRouteLedger.Attempt(
                    providerId = providerId,
                    mode = mode,
                    endpointStatus = endpointStatus,
                    endpointMessages = endpointMessages,
                    decision = decision,
                    phase = phase,
                    waitedMs = waitedMs,
                    waitingOn = waitingOn
                )
            )
        }
    }

    /**
     * r364: poll one read until the page answers or the person cancels - and for no other reason.
     *
     * Null now means "cancelled", not "timed out": there is no deadline to pass. [DataLayerBudget.shouldStop] is the
     * whole rule, and it has no clock in it.
     */
    private suspend fun pollDataLayerStatus(
        tabId: String,
        statusScript: String
    ): com.multiai.browser.scraper.CapturePoll.Result =
        com.multiai.browser.scraper.CapturePoll.untilFinished(
            isCancelled = { captureCancelRequested },
            readStatus = { runCatching { webViewPool.evaluateJavascriptAsync(tabId, statusScript) }.getOrNull() },
            // r358: a status that could not be read is not a finished read. The old `?: true` treated one failed
            // evaluate as "done" and returned a null payload, which the caller reported as a timeout.
            isFinished = { raw -> com.multiai.browser.scraper.CaptureOutcome.isFinished(raw) },
            // r385: what the page says it is doing, so silence can be told from a read that is still working.
            waitOf = { raw -> com.multiai.browser.scraper.CaptureOutcome.waitOf(raw) },
            pause = { delay(it) },
            now = { System.currentTimeMillis() }
        )

    /** r386: one page of a Gemini conversation, or the reason it could not be read. */
    private data class GeminiPage(val payload: String, val stop: String)

    /**
     * r386: fetches one continuation page and returns its payload, or the reason there is none.
     *
     * The page script is the same one the first page uses, with the cursor in slot 2 of its `f.req` argument; the
     * status poll is [pollDataLayerStatus], so the r385 stall rule applies to every page and not only the first.
     * The reason strings are the app's own vocabulary - `http_500`, `stalled_silent:24000`, `skipped:no_at_token` -
     * because they end up in the saved file's note and in the ledger.
     */
    private suspend fun readGeminiPage(tabId: String, providerId: String, cursor: String): GeminiPage {
        val startRaw = runCatching {
            webViewPool.evaluateJavascriptAsync(
                tabId,
                PageDataLayer.buildReadScript(providerId, null, cursor)
            )
        }.getOrNull()
        val startObj = parseEvalJsonObject(startRaw ?: "")
        if ((startObj?.optBoolean("supported") ?: false) != true) {
            return GeminiPage("", PageDataLayer.describeSkip("no_data_layer"))
        }
        if ((startObj?.optBoolean("started") ?: false) != true) {
            val reason = startObj?.optString("reason").orEmpty().ifBlank { "not_started" }
            return GeminiPage("", PageDataLayer.describeSkip(reason))
        }
        val polled = pollDataLayerStatus(tabId, PageDataLayer.buildStatusScript())
        if (polled.stop != com.multiai.browser.scraper.CapturePoll.Stop.FINISHED) {
            val word = if (polled.stalled) {
                com.multiai.browser.scraper.CaptureStall.statusWord(polled.stallStop, polled.waitedMs)
            } else {
                "no_status"
            }
            return GeminiPage("", word)
        }
        val status = polled.lastStatus ?: return GeminiPage("", "no_status")
        val parsed = com.multiai.browser.scraper.CaptureOutcome.statusObject(status)
        if (parsed?.optBoolean("ok") != true) {
            val code = parsed?.optString("error").orEmpty().ifBlank { "failed" }
            // One vocabulary: every page failure is an `error:<code>`, the shape describeStatus already uses, so the
            // note and the ledger cannot disagree about what went wrong.
            return GeminiPage("", if (code.startsWith("error:")) code else "error:" + code)
        }
        val payload = PageDataLayer.payloadOf(status)
        if (payload.isBlank()) return GeminiPage("", "empty_payload")
        return GeminiPage(payload, PageDataLayer.GEMINI_STOP_OK)
    }

    /** r386: one ledger line per page, so a run that stops early says where it stopped. */
    private suspend fun recordGeminiPage(
        modeName: String,
        providerId: String,
        page: Int,
        messages: Int
    ) {
        recordCaptureRoute(
            providerId = providerId,
            mode = modeName,
            endpointStatus = "page:" + page,
            endpointMessages = messages,
            decision = com.multiai.browser.scraper.CaptureRouteLedger.DECISION_ENDPOINT,
            waitingOn = "page_answer"
        )
    }

    /**
     * r386: reads a Gemini conversation page by page until the provider says it is done, a budget is reached, or a
     * page fails - and always ends with a transcript of everything that was read.
     *
     * The order of the endings matters. The provider's own cursor is the authority: an absent cursor means there is
     * no older history and the file is the whole conversation. Everything else is a shortfall, and the file says
     * which one: a cursor that came back unchanged (the server is not advancing), a page with a cursor and no turns,
     * the character budget, the page guard, or the person's cancel.
     *
     * Each page's payload is appended to [com.multiai.browser.scraper.GeminiPageSpool] as it arrives, so a process
     * death mid-run leaves the pages on disk rather than in a heap that is gone.
     *
     * r389: from the second page on, the turns themselves are written to the file as they are accepted, by
     * [com.multiai.browser.scraper.GeminiTranscriptStream]. The first page is held until a second one arrives,
     * because a run of one page is the case that already worked and it keeps its old shape exactly; the moment a
     * second page lands, the held page is written out and every later page follows it. What stays in memory is one
     * page plus the one turn whose position the next page decides - so the peak no longer depends on how long the
     * conversation is, which is what makes a hundred-million-character budget survivable on a phone.
     */
    private suspend fun continueGeminiHistory(
        tabId: String,
        providerId: String,
        providerLabel: String,
        fallbackUrl: String,
        timestampMs: Long,
        firstPayload: String,
        firstCursor: String?,
        firstTranscript: ExtractedTranscript,
        unverifiedEnd: Boolean,
        frameSignature: String
    ): ExtractedTranscript {
        val modeName = com.multiai.browser.scraper.CaptureRoute.modeName(
            com.multiai.browser.data.settings.ExtractionMode.ENDPOINT_ONLY
        )
        val spool = com.multiai.browser.scraper.GeminiPageSpool.file(getApplication<Application>(), timestampMs)
        val firstRead = withContext(Dispatchers.Default) { PageDataLayer.readGeminiPages(firstPayload) }
        // r389: the pages read so far. It holds the first page until a second one arrives, and is emptied the moment
        // the stream opens, because from then on the file is the record.
        val held = ArrayList<List<com.multiai.browser.scraper.ExtractedMessage>>()
        held.add(firstTranscript.messages)
        var stream: com.multiai.browser.scraper.GeminiTranscriptStream? = null
        var streamRefused = false
        var lostPages = firstRead.lostPages
        var requestedPages = firstRead.requested
        // r388: counted in transcript text, not in raw payload - see GEMINI_MAX_TRANSCRIPT_CHARS.
        var chars = PageDataLayer.transcriptChars(firstTranscript.messages)
        var pages = 1
        var cursor: String? = firstCursor
        // r387: the ending the run starts from. With no cursor to follow, the loop below leaves on its first check
        // and this is what the file says: either the provider had nothing older (never reached here) or the page was
        // full and could not be verified.
        var stop = if (unverifiedEnd) {
            com.multiai.browser.scraper.PageDataLayer.GEMINI_STOP_UNVERIFIED_END
        } else {
            com.multiai.browser.scraper.PageDataLayer.GEMINI_STOP_END
        }
        // r389: a page goes to the file once one is open, and into [held] until then. A stream that cannot be
        // created is not a failed capture: the run keeps the r388 shape, which builds the transcript in memory.
        fun accept(messages: List<com.multiai.browser.scraper.ExtractedMessage>) {
            if (streamRefused) {
                held.add(messages)
                return
            }
            val open = stream
            if (open != null) {
                open.acceptPage(messages)
                return
            }
            val opened = com.multiai.browser.scraper.GeminiTranscriptStream.open(
                directory = java.io.File(getApplication<Application>().filesDir, "transcripts"),
                fileName = transcriptExporter.buildTimestampFileName(timestampMs),
                providerLabel = providerLabel
            )
            if (opened == null) {
                streamRefused = true
                held.add(messages)
                return
            }
            stream = opened
            held.forEach { page -> opened.acceptPage(page) }
            held.clear()
            opened.acceptPage(messages)
        }
        runCatching { com.multiai.browser.scraper.GeminiPageSpool.append(spool, firstPayload) }
        recordGeminiPage(modeName, providerId, pages, firstTranscript.messages.size)
        while (true) {
            if (captureCancelRequested) {
                stop = com.multiai.browser.scraper.PageDataLayer.GEMINI_STOP_CANCELLED
                break
            }
            if (pages >= com.multiai.browser.scraper.PageDataLayer.GEMINI_MAX_PAGES) {
                stop = com.multiai.browser.scraper.PageDataLayer.GEMINI_STOP_PAGE_CAP
                break
            }
            if (chars >= com.multiai.browser.scraper.PageDataLayer.GEMINI_MAX_TRANSCRIPT_CHARS) {
                stop = com.multiai.browser.scraper.PageDataLayer.GEMINI_STOP_CHAR_CAP
                break
            }
            val request = cursor ?: break
            // r386: paced on purpose. Each page is a POST from a phone against a service that is not ours.
            delay(com.multiai.browser.scraper.PageDataLayer.GEMINI_PAGE_PACING_MS)
            val page = readGeminiPage(tabId, providerId, request)
            if (page.stop != com.multiai.browser.scraper.PageDataLayer.GEMINI_STOP_OK) {
                stop = page.stop
                break
            }
            val read = withContext(Dispatchers.Default) { PageDataLayer.readGeminiPages(page.payload) }
            if (read.messages.isEmpty()) {
                stop = com.multiai.browser.scraper.PageDataLayer.GEMINI_STOP_EMPTY_PAGE
                break
            }
            pages++
            chars += PageDataLayer.transcriptChars(read.messages)
            lostPages += read.lostPages
            requestedPages += read.requested
            accept(read.messages)
            runCatching { com.multiai.browser.scraper.GeminiPageSpool.append(spool, page.payload) }
            recordGeminiPage(modeName, providerId, pages, read.messages.size)
            val next = PageDataLayer.geminiCursor(page.payload)
            if (next == null) {
                stop = com.multiai.browser.scraper.PageDataLayer.GEMINI_STOP_END
                break
            }
            if (next == request) {
                stop = com.multiai.browser.scraper.PageDataLayer.GEMINI_STOP_REPEATED_CURSOR
                break
            }
            cursor = next
        }
        // r389: the file is finished before anything is reported, because the counts the header, the ledger and the
        // screen carry have to be the counts the file actually holds. The header is written last, so it states the
        // page count, the message count and the reason for stopping - and a run that stopped early says so in the
        // file itself, which is the property this round must not lose.
        var streamedTurns = 0
        var streamedPath = ""
        var streamedPreview = ""
        var streamedCodeBlocks = 0
        var closed = false
        // r390: a run whose final header could not be written still has its turns on disk. These three carry that
        // file, so the run hands it over as the transcript instead of reporting an empty capture.
        var unfinishedPath = ""
        var unfinishedPreview = ""
        var unfinishedCodeBlocks = 0
        var streamedStopNote: String? = null
        val open = stream
        if (open != null) {
            streamedTurns = open.finish()
            streamedStopNote = PageDataLayer.geminiStopNote(providerLabel, pages, streamedTurns, stop)
            val streamedLostNote = if (lostPages > 0) {
                PageDataLayer.lostPagesNote(providerLabel, lostPages, requestedPages)
            } else {
                null
            }
            val streamedNote = listOfNotNull(streamedStopNote, streamedLostNote).joinToString(" ")
                .ifBlank { null }
            if (streamedTurns > 0) {
                val header = TranscriptExtractor.formatTranscriptHeader(
                    providerLabel = providerLabel,
                    sourceUrl = fallbackUrl,
                    pageTitle = firstTranscript.pageTitle,
                    messageCount = streamedTurns,
                    timestampMs = timestampMs,
                    reachedHistoryBoundary = streamedNote == null,
                    historyBoundaryNote = streamedNote,
                    duplicateMessageCount = 0,
                    extractionTier = PageDataLayer.TIER,
                    usedHeuristicFallback = false,
                    dataLayerSource = com.multiai.browser.scraper.DataLayerMechanism.GEMINI.label,
                    captureMode = com.multiai.browser.scraper.CaptureRoute.MODE_PAGE_DATA,
                    integrityNote = com.multiai.browser.scraper.TranscriptIntegrity
                        .noTaxonomyLine(streamedTurns),
                    // r389b: the ending that is evidence says so in the file, in words.
                    endNote = if (stop == com.multiai.browser.scraper.PageDataLayer.GEMINI_STOP_END) {
                        PageDataLayer.GEMINI_END_NOTE
                    } else {
                        null
                    },
                    // r390: the stream does not keep the turns, so it counts their part kinds as they go by and
                    // hands the line over here. A streamed file that said nothing about its parts was the one
                    // capture route still silent about what it held.
                    partsNote = open.partsNote()
                )
                closed = open.close(header)
                if (closed) {
                    streamedPath = open.path
                    streamedPreview = open.preview
                    streamedCodeBlocks = open.codeBlocks
                }
            }
            if (!closed) {
                // r390: the in-progress file is kept as what it is - a readable record of the pages that did arrive,
                // under a header that says the capture never finished - and when it holds turns it IS this run's
                // transcript. The old fallback rebuilt the transcript from the in-memory page list, which the stream
                // had already cleared (see the `held.clear()` above), so a run that failed at the last write reported
                // an empty capture while its turns sat on disk, and the ledger recorded zero messages for it.
                open.abort(delete = streamedTurns == 0)
                if (streamedTurns > 0) {
                    unfinishedPath = open.path
                    unfinishedPreview = open.preview
                    unfinishedCodeBlocks = open.codeBlocks
                }
                val kept = if (streamedTurns > 0) {
                    "the in-progress file is kept and is this run's transcript"
                } else {
                    "nothing was written, so there is no file to keep"
                }
                DiagnosticRecorder.logSync(
                    "GEMINI_STREAM_FAILED",
                    "$providerId: the final header could not be written for $streamedTurns turn(s); $kept"
                )
            }
        }
        val merged = if (closed || unfinishedPath.isNotEmpty()) {
            null
        } else {
            withContext(Dispatchers.Default) {
                PageDataLayer.buildGeminiTranscript(
                    providerId = providerId,
                    providerLabel = providerLabel,
                    sourceUrl = fallbackUrl,
                    pageTitle = firstTranscript.pageTitle,
                    timestampMs = timestampMs,
                    // r390: `held` is empty when the stream consumed it, so a close that failed with nothing to
                    // write (every turn merged away as a duplicate) would have merged an empty list and reported a
                    // capture that found nothing. The first page is what this run certainly read, so the partial
                    // transcript is built from it, with the stop note saying it stopped early.
                    pages = if (held.isEmpty()) listOf(firstTranscript.messages) else held,
                    stop = stop,
                    lostPages = lostPages,
                    requestedPages = requestedPages
                )
            }
        }
        com.multiai.browser.scraper.GeminiPageSpool.delete(spool)
        val finalCount = if (closed || unfinishedPath.isNotEmpty()) {
            streamedTurns
        } else {
            merged?.messages?.size ?: firstTranscript.messages.size
        }
        // r386: the run's ending is what the ledger and the screen name. The page count is here because a run that
        // stopped at a budget is a fact about the capture, not about the conversation.
        endpointStatus = "pages:" + pages + " stop:" + stop
        if (stop == com.multiai.browser.scraper.PageDataLayer.GEMINI_STOP_UNVERIFIED_END) {
            // r387: the one line that answers "where is the cursor" without another round of guessing. The payload's
            // shape, never its content, so the log can be sent as it is.
            DiagnosticRecorder.logSync(
                "DATA_LAYER_UNVERIFIED_END",
                "$providerId: " + PageDataLayer.geminiPayloadShape(firstPayload)
            )
        }
        recordCaptureRoute(
            providerId = providerId,
            mode = modeName,
            // r388: the closing line carries the run's size in the measure the budget counts, so a stop at the
            // budget says how much text was kept rather than how much packaging it arrived in.
            endpointStatus = if (stop == com.multiai.browser.scraper.PageDataLayer.GEMINI_STOP_UNVERIFIED_END) {
                // r387: body shape and frame shape, so one line of the ledger says whether the page marker exists at
                // all and, if it does, which position this build is not reading.
                "stop:" + stop + "," + PageDataLayer.geminiPayloadShape(firstPayload) +
                    (if (frameSignature.isBlank()) "" else ";frame=" + frameSignature) + ",chars=" + chars
            } else {
                "stop:" + stop + ",chars=" + chars
            },
            endpointMessages = finalCount,
            decision = com.multiai.browser.scraper.CaptureRouteLedger.DECISION_ENDPOINT,
            waitingOn = "page_answer"
        )
        val fileNote = when {
            closed -> ", written to file as read"
            unfinishedPath.isNotEmpty() -> ", left as an unfinished file"
            else -> ""
        }
        DiagnosticRecorder.log(
            "DATA_LAYER_PAGES",
            "$providerId: $pages page(s), $finalCount messages, $chars chars of transcript text, " +
                "stop=$stop" + fileNote
        )
        if (closed) {
            // r389: the turns are in the file, not in this object. Everything downstream that needs the text reads
            // it from [ExtractedTranscript.transcriptFilePath], which is the contract the manual capture already uses.
            return ExtractedTranscript(
                providerId = providerId,
                providerLabel = providerLabel,
                sourceUrl = fallbackUrl,
                pageTitle = firstTranscript.pageTitle,
                messages = emptyList(),
                codeBlockCount = streamedCodeBlocks,
                markdownContent = "",
                usedHeuristicFallback = false,
                extractionTier = PageDataLayer.TIER,
                dataLayerSource = com.multiai.browser.scraper.DataLayerMechanism.GEMINI.label,
                transcriptFilePath = streamedPath,
                previewText = streamedPreview,
                rawMessageCount = streamedTurns,
                duplicateMessageCount = 0,
                streamedTurnCount = streamedTurns,
                partialNote = PageDataLayer.geminiStopNote(providerLabel, pages, streamedTurns, stop)
                    ?: if (lostPages > 0) {
                        PageDataLayer.lostPagesNote(providerLabel, lostPages, requestedPages)
                    } else {
                        null
                    }
            )
        }
        if (unfinishedPath.isNotEmpty()) {
            // r390: the same contract as a closed stream, with the one fact that differs stated in the file and in
            // this note: the file still opens with "Capture in progress", so it has no turn numbers and does not
            // say how the conversation ended. Its turns are everything that had been read when the write failed.
            val unfinishedNote = "The app could not write this file's final header, so it still opens with " +
                "\"Capture in progress\": its turns carry no turn numbers and the file does not say how the " +
                "conversation ended. What it holds is every turn that had been read when the write failed."
            return ExtractedTranscript(
                providerId = providerId,
                providerLabel = providerLabel,
                sourceUrl = fallbackUrl,
                pageTitle = firstTranscript.pageTitle,
                messages = emptyList(),
                codeBlockCount = unfinishedCodeBlocks,
                markdownContent = "",
                usedHeuristicFallback = false,
                extractionTier = PageDataLayer.TIER,
                dataLayerSource = com.multiai.browser.scraper.DataLayerMechanism.GEMINI.label,
                transcriptFilePath = unfinishedPath,
                previewText = unfinishedPreview,
                rawMessageCount = streamedTurns,
                duplicateMessageCount = 0,
                streamedTurnCount = streamedTurns,
                partialNote = listOfNotNull(streamedStopNote, unfinishedNote).joinToString(" ")
            )
        }
        return merged ?: firstTranscript
    }

    /** r277: the healed selector for this provider, if a page ever taught us one. */
    private fun healedSelectorFor(providerId: String): String? =
        runCatching { healedSelectors.selectorFor(providerId) }.getOrNull()

    /**
     * r277: keep the page's own proposal when the structural fallback is what read it.
     *
     * Only the structural tier heals, only with enough turns to be a conversation rather than a stray node, and
     * only when the proposal passes [SelectorHealing.acceptable] - a selector that matches half the page is a guess,
     * not a description of the turns. The profile's selectors are never touched: they stay the tier that runs the
     * moment this one stops matching.
     */
    private fun maybeHealSelector(providerId: String, transcript: ExtractedTranscript) {
        if (transcript.matchedTier != SelectorTier.STRUCTURAL.label) return
        val record = SelectorHealing.record(
            providerId = providerId,
            proposedSelector = transcript.proposedSelector,
            turns = transcript.messages.size,
            nowMs = System.currentTimeMillis()
        ) ?: return
        runCatching { healedSelectors.put(record) }
        DiagnosticRecorder.logSync(
            "SELECTOR_HEAL",
            "$providerId: stored ${record.selector} after ${record.turnsSeen} turns"
        )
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

    /** r276: what the rotation ended up doing, so the caller can say which way the file landed. */
    private data class AttachOutcome(val attached: Boolean, val method: AttachMethod?)

    /**
     * r276: deliver the file by the three ways, in order, and stop on the one the page actually shows.
     *
     * The picker first, because it is the only path that hands the page a real content URI. Then a paste, then a
     * drop, each given [AttachmentRotation.UPLOAD_GRACE_MS] to appear before the next is tried, and each tried at
     * most once: a method that has been dispatched is never dispatched again, so a paste that quietly worked cannot
     * be followed by a drop that puts a second copy of the brief in the chat.
     *
     * Success is the file's name appearing on the page. Not the event being accepted, not the input's change
     * handler firing: those say what we sent, and the question is what the page kept.
     */
    private suspend fun attachMarkdownWithRotation(
        tabId: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        filePath: String,
        providerLabel: String,
        /** r300: the turn this file belongs to, when the caller knows it. 0 means it could not be tied. */
        turn: Int = 0
    ): AttachOutcome {
        val file = File(filePath).takeIf { it.exists() } ?: return AttachOutcome(false, null)
        val content = runCatching { file.readText() }.getOrNull() ?: return AttachOutcome(false, null)
        var state = AttachmentRotationState()
        val deadline = System.currentTimeMillis() + AttachmentRotation.TOTAL_BUDGET_MS

        while (System.currentTimeMillis() < deadline) {
            val now = System.currentTimeMillis()
            val method = AttachmentRotation.nextMethod(state, now) ?: break
            state = AttachmentRotation.recordAttempt(state, method, now)
            when (method) {
                AttachMethod.CHOOSER -> attachMarkdownThroughNativeChooser(
                    tabId = tabId,
                    profile = profile,
                    filePath = filePath
                )
                AttachMethod.PASTE, AttachMethod.DROP -> {
                    val script = AttachmentScripts.methodScript(profile, file.name, content, method)
                    runCatching { webViewPool.evaluateJavascriptAsync(tabId, script) }
                }
            }
            // r276: the diagnostic log is where the per-provider answer lives, so a build can be told which way
            // each provider actually took the file - and whether the drop path earns its place.
            DiagnosticRecorder.logSync("ATTACH", "$providerLabel: tried ${method.name.lowercase()}")
            if (attachmentNamesFound(tabId, file.name)) {
                state = AttachmentRotation.recordVerified(state, method)
                DiagnosticRecorder.logSync(
                    "ATTACH",
                    "$providerLabel: the file's name is on the page after ${method.name.lowercase()}"
                )
                // r300: the record is written here, where the page's own answer is, and nowhere else.
                recordAttachment(
                    tabId,
                    AttachmentRecord.landed(
                        fileName = file.name,
                        method = method.name.lowercase(),
                        providerLabel = providerLabel,
                        atMs = System.currentTimeMillis(),
                        turn = turn
                    )
                )
                return AttachOutcome(true, method)
            }
            // The upload is asynchronous: give it its grace before deciding it did not happen.
            val waited = System.currentTimeMillis() - state.lastAttemptAtMs
            val remaining = AttachmentRotation.UPLOAD_GRACE_MS - waited
            if (remaining > 0) delay(remaining)
        }
        DiagnosticRecorder.logSync(
            "ATTACH",
            "$providerLabel: none of the three ways landed the file, the brief goes without it"
        )
        // r300: a rotation that ended without the name on the page is recorded as what it is. The r276 rule
        // survives into the record: this file did not land, and the document says so.
        recordAttachment(
            tabId,
            AttachmentRecord.didNotLand(
                fileName = file.name,
                lastMethodTried = state.attempted.lastOrNull()?.name?.lowercase().orEmpty(),
                providerLabel = providerLabel,
                atMs = System.currentTimeMillis(),
                turn = turn
            )
        )
        return AttachOutcome(false, state.attempted.lastOrNull())
    }

    /** r276: the names the page shows right now. An unreadable answer is a "no", not a "maybe". */
    private suspend fun attachmentNamesFound(tabId: String, fileName: String): Boolean {
        val raw = runCatching {
            webViewPool.evaluateJavascriptAsync(tabId, AttachmentScripts.namesScript(fileName))
        }.getOrNull() ?: return false
        val obj = parseEvalJsonObject(raw) ?: return false
        return obj.optBoolean("found", false)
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
     * r344, cut down at r364: the refusal sentence, and nothing added to it.
     *
     * It used to append the scroll path's half when an endpoint read had timed out. There is no timeout now, so
     * there is nothing to append and no second path that "ran out of budget" - the refusal says the one fact that
     * happened, which is what [com.multiai.browser.scraper.TranscriptCompleteness.refusalMessage] already produces.
     */
    /**
     * r344 gave this a second half: when an endpoint read had timed out, the refusal named both paths. r364
     * removes the timeout, so there is no second fact to add and the verdict's own sentence is the whole answer.
     * It stays a function so the two call sites keep one shape and the next change has one place to land.
     */
    private fun describeRefusal(
        refusal: String,
        @Suppress("UNUSED_PARAMETER") verdict: com.multiai.browser.scraper.TranscriptCompleteness.Verdict
    ): String = refusal

    /**
     * A half-captured conversation is worse than a failed extraction, because it looks complete, and
     * a duplicated one is worse still because it inflates every count downstream. Both sides of the
     * comparison count *distinct* texts, so a page that shows the same turn five times does not
     * demand five turns, and five copies in the transcript cannot satisfy the count.
     */
    private suspend fun assessTranscript(
        tabId: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        transcript: com.multiai.browser.scraper.ExtractedTranscript
    ): com.multiai.browser.scraper.TranscriptCompleteness.Verdict {
        // Duplicated capture shows up as two identical neighbouring messages. The parser drops
        // those; if one survived, the transcript is not trustworthy.
        val keys = transcript.messages.map { message ->
            message.role to message.segments.joinToString("\n") { it.content.trim() }.trim()
        }
        for (index in 1 until keys.size) {
            if (keys[index] == keys[index - 1]) {
                return com.multiai.browser.scraper.TranscriptCompleteness.Verdict(
                    complete = false,
                    reason = "two neighbouring turns are identical, so a capture was repeated"
                )
            }
        }

        // r312: the rule itself is pure and lives in TranscriptCompleteness, so the case that was wrong -
        // a capture holding nothing being certified complete - is a test rather than a reading of this
        // function. An empty capture now fails here whatever the page says, which is the guard that was
        // missing when a header-only file reached him.
        val capturedUserTexts = transcript.messages
            .filter { it.role.equals("user", ignoreCase = true) }
            .map { message -> message.segments.joinToString("\n") { it.content.trim() }.trim() }
        if (transcript.messages.isEmpty()) {
            DiagnosticRecorder.logSync(
                "COMPLETENESS",
                "refused: the capture holds no messages, so it cannot be complete"
            )
            // Same rule as everywhere else: the empty capture is judged, not special-cased here, so
            // there is one sentence for it and one test for it.
            // r363: and when the extractor said which selector missed, that is the sentence - it names the provider
            // and the role, where "the capture holds no messages" names neither.
            return com.multiai.browser.scraper.TranscriptCompleteness.judge(
                capturedMessageCount = 0,
                capturedUserTexts = emptyList(),
                visibleUserTexts = emptyList()
            ).copy(selectorMiss = selectorMissSentence(profile, transcript.selectorMiss))
        }

        val selector = profile.userMessageSelector.ifBlank { profile.messageTurnSelector }
        if (selector.isBlank()) {
            return TranscriptCompleteness
                .judge(transcript.messages.size, capturedUserTexts, emptyList())
        }
        // r361: the probe used to stop at 400 turns and hand that slice back as if it were the page. On a
        // conversation with more prompts than that, a capture holding exactly 400 was certified complete against
        // a page holding hundreds more - a silent cut at a round number, in the check that exists to catch them.
        // The script now counts every distinct prompt on the page and sends the first PROBE_TEXT_LIMIT of them.
        val raw = webViewPool.evaluateJavascriptAsync(
            tabId,
            TranscriptCompleteness.probeScript(selector)
        ) ?: return TranscriptCompleteness.judge(
            // The page could not be asked - a reloaded tab, a replaced WebView, a bridge that is gone.
            // That is not evidence of completeness, so the question is judged without a probe: a capture
            // that holds messages is kept, and an empty one is refused by the same rule as everywhere else.
            capturedMessageCount = transcript.messages.size,
            capturedUserTexts = capturedUserTexts,
            visibleUserTexts = emptyList()
        )

        val probe = TranscriptCompleteness.parseProbe(raw)
        val verdict = TranscriptCompleteness.judge(
            capturedMessageCount = transcript.messages.size,
            capturedUserTexts = capturedUserTexts,
            // r312 fix: the probe collects a Set; judge takes a List. The verdict compares distinct texts, so the
            // conversion is the whole fix.
            visibleUserTexts = probe.texts.toList(),
            // r361: the page's own distinct count, so the comparison is against the conversation and not against
            // the slice of it that fitted in one message.
            visibleDistinctTotal = probe.total
        )
        if (!verdict.complete) {
            DiagnosticRecorder.logSync(
                "COMPLETENESS",
                "incomplete: " + verdict.reason + " (" + profile.providerId + ")"
            )
        }
        return verdict
    }

    /**
     * r363: which selector missed, in words, or null when the extractor did not report a miss.
     *
     * Two different facts, two different sentences: a role whose selector the profile does not have at all, and a
     * selector that exists and matched nothing. The second is how a provider redesign shows up, so it names the
     * selector that was tried.
     */
    private fun selectorMissSentence(
        profile: com.multiai.browser.scraper.ScraperProfile,
        reportedRole: String?
    ): String? {
        if (reportedRole != null) {
            val selector = com.multiai.browser.scraper.ExtractionSelectors.selectorForRole(profile, reportedRole)
            if (selector.isNotBlank()) {
                return com.multiai.browser.scraper.ExtractionSelectors.missMessage(
                    profile.displayName,
                    reportedRole,
                    selector
                )
            }
            return com.multiai.browser.scraper.ExtractionSelectors.missingSelectorMessage(
                profile.displayName,
                reportedRole
            )
        }
        val missing = com.multiai.browser.scraper.ExtractionSelectors.missingRoles(profile)
        if (missing.isNotEmpty()) {
            return com.multiai.browser.scraper.ExtractionSelectors.missingSelectorMessage(
                profile.displayName,
                missing.first()
            )
        }
        return null
    }

    private sealed interface ExtractionOutcome {
        data class Ready(
            val transcript: com.multiai.browser.scraper.ExtractedTranscript
        ) : ExtractionOutcome

        object CaptureStarted : ExtractionOutcome

        /**
         * r329: the capture gate refused the page before any read. [refusal] carries the sentence the user sees,
         * so the reason is the same wherever a capture can start.
         */
        data class Refused(
            val refusal: com.multiai.browser.scraper.CaptureGate.Refusal
        ) : ExtractionOutcome

        /**
         * r358: the capture ran and produced no transcript, and [reason] says which of the ways that happened.
         *
         * Before this, every one of them reached the screen as the same "did not finish loading within 3
         * minutes" sentence, so a slow page, an empty payload and an empty scroll read were indistinguishable.
         */
        data class Failed(val reason: String) : ExtractionOutcome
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
        hopNumber: Int,
        intent: CaptureIntent
    ): ExtractionOutcome {
        // r377: a new capture clears the last one's notice, whatever route it ends up taking. Without this a notice
        // left by a partial save would still be on screen after a scroll save that has no pages at all.
        _captureNotice.value = null
        // r329: the capture gate. A tab that has left the provider's pages is refused here, before any read, so a
        // profile with no selectors for the page never gets to try - and the user is told why, instead of reading
        // "the chat history did not finish loading" after a read that could not have worked.
        val refusal = com.multiai.browser.scraper.CaptureGate.refusal(profile, providerLabel, fallbackUrl)
        if (refusal != null) {
            DiagnosticRecorder.log(
                "CAPTURE_REFUSED",
                providerId + ": page " + refusal.page + " is not " + refusal.hostRule
            )
            return ExtractionOutcome.Refused(refusal)
        }

        // r315: the mode decides the route, and CaptureRoute is the one place that decides it. ENDPOINT_ONLY
        // reads the provider's own data and, when nothing answers, continues with the scroll capture instead
        // of refusing; MANUAL_SCROLL never touches the endpoint tier at all.
        val captureSetting = settingsRepository.getCurrent().extractionMode
        val plan = com.multiai.browser.scraper.CaptureRoute.plan(captureSetting)
        val modeName = com.multiai.browser.scraper.CaptureRoute.modeName(captureSetting)
        if (plan.endpointFirst) {
            // r385: the start of the attempt is written before the read, so an attempt that never reaches a decision
            // still leaves a line. His diagnostic file showed a read that started and simply stopped, and the ledger
            // had nothing to say about it because it only ever wrote decisions.
            val endpointStartedAt = System.currentTimeMillis()
            recordCaptureRoute(
                providerId = providerId,
                mode = modeName,
                endpointStatus = "pending",
                endpointMessages = 0,
                decision = com.multiai.browser.scraper.CaptureRouteLedger.DECISION_PENDING,
                phase = com.multiai.browser.scraper.CaptureRouteLedger.PHASE_START,
                waitingOn = "endpoint_read"
            )
            val viaEndpoint = extractTranscriptWithHydration(
                tabId = tabId,
                providerId = providerId,
                providerLabel = providerLabel,
                fallbackUrl = fallbackUrl,
                fallbackTitle = fallbackTitle,
                profile = profile,
                timestampMs = timestampMs
            )
            if (viaEndpoint != null) {
                recordCaptureRoute(
                    providerId = providerId,
                    mode = modeName,
                    // The tier that actually answered: "page_data" or "session_api". `endpointStatus` is null on a
                    // read that worked, because it is only ever set by a read that did not.
                    endpointStatus = viaEndpoint.extractionTier,
                    endpointMessages = viaEndpoint.messages.size,
                    decision = com.multiai.browser.scraper.CaptureRouteLedger.DECISION_ENDPOINT,
                    waitedMs = System.currentTimeMillis() - endpointStartedAt,
                    waitingOn = "page_answer"
                )
                return ExtractionOutcome.Ready(viaEndpoint)
            }
            // r384: the fallback speaks, and it is recorded whether or not diagnostic recording is on.
            //
            // Until now this branch wrote one line to DiagnosticRecorder, which is off unless the person starts it,
            // and then dropped them into a scroll capture with nothing on screen. A fallback that hides its reason
            // is why "the endpoint method stopped working" could not be answered from the app: the app knew the
            // reason (`endpointStatus`) and told nobody. The notice is the sentence, the ledger is the record he can
            // send, and the diagnostic log keeps its own line for anyone reading that file.
            val fallbackStatus = endpointStatus ?: "no_status"
            recordCaptureRoute(
                providerId = providerId,
                mode = modeName,
                endpointStatus = fallbackStatus,
                endpointMessages = 0,
                decision = com.multiai.browser.scraper.CaptureRouteLedger.DECISION_FELL_BACK,
                waitedMs = System.currentTimeMillis() - endpointStartedAt,
                waitingOn = com.multiai.browser.scraper.CaptureOutcome.waitingOn(fallbackStatus)
            )
            DiagnosticRecorder.log(
                "CAPTURE_FALLBACK",
                "$providerId: no endpoint answered ($fallbackStatus), continuing with the scroll capture"
            )
            _captureNotice.value = CaptureNotice(
                com.multiai.browser.scraper.CaptureOutcome.fallbackMessage(providerLabel, fallbackStatus)
            )
            _uiState.update { it.copy(compressionStatusMessage = null) }
        } else {
            // r384: a scroll capture the mode itself asked for is recorded too, so the log answers the first
            // question a report like his raises: which mode was the app actually in when he pressed.
            recordCaptureRoute(
                providerId = providerId,
                mode = modeName,
                endpointStatus = "not_attempted",
                endpointMessages = 0,
                decision = com.multiai.browser.scraper.CaptureRouteLedger.DECISION_SCROLL_ONLY
            )
        }
        val scroll = scrollCapture(
            tabId = tabId,
            providerId = providerId,
            providerLabel = providerLabel,
            fallbackUrl = fallbackUrl,
            fallbackTitle = fallbackTitle,
            profile = profile,
            timestampMs = timestampMs,
            chainId = chainId,
            hopNumber = hopNumber,
            intent = intent,
            captureMode = plan.captureMode
        )
        // r358: the fallback always ends in a capture or in the sentence that says what happened. A scroll
        // capture that produced nothing is reported as such, instead of reaching the caller as a null that
        // the screen turns into "did not finish loading".
        if (scroll is ExtractionOutcome.Ready) {
            val produced = scroll.transcript.messages.size
            val streamed = scroll.transcript.streamedTurnCount
            if (produced == 0 && streamed == 0) {
                val reason = com.multiai.browser.scraper.CaptureOutcome.reasonForStatus(
                    providerLabel = providerLabel,
                    status = if (plan.endpointFirst) (endpointStatus ?: "no_status") else "no_status",
                    scrollRan = true,
                    scrollMessageCount = 0
                )
                DiagnosticRecorder.logSync("CAPTURE_EMPTY", providerId + ": " + reason)
                return ExtractionOutcome.Failed(reason)
            }
        }
        return scroll
    }

    /**
     * r315: the scroll capture, and the only route MANUAL_SCROLL takes.
     *
     * The page's data layer is not read here. The setting says this mode never reads the provider's own data,
     * and a read that answered silently would produce a file whose mode line was a lie.
     */
    private suspend fun scrollCapture(
        tabId: String,
        providerId: String,
        providerLabel: String,
        fallbackUrl: String,
        fallbackTitle: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        timestampMs: Long,
        chainId: String,
        hopNumber: Int,
        intent: CaptureIntent,
        captureMode: String
    ): ExtractionOutcome {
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
                hopNumber = hopNumber,
                intent = intent,
                captureMode = captureMode
            )
            return ExtractionOutcome.CaptureStarted
        }
        val transcript = finishManualCapture()
        return if (transcript == null) {
            ExtractionOutcome.CaptureStarted
        } else {
            ExtractionOutcome.Ready(transcript)
        }
    }

    private suspend fun startManualCapture(
        tabId: String,
        providerId: String,
        providerLabel: String,
        fallbackUrl: String,
        fallbackTitle: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        timestampMs: Long,
        chainId: String,
        hopNumber: Int,
        intent: CaptureIntent,
        captureMode: String = com.multiai.browser.scraper.CaptureRoute.MODE_MANUAL_SCROLL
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
            TranscriptExtractor.buildManualCaptureScript(
                profile = profile,
                sessionId = sessionId,
                healedSelector = healedSelectorFor(profile.providerId),
                // r310: the capture selectors come from the table in scraper_profiles.json, not from a
                // literal in the script. The profile's own rows are resolved against the page inside it.
                capture = scraperConfigRepository.captureDefaults()
            )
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
            intent = intent,
            profile = profile,
            captureMode = captureMode,
            matchedSelectorVersion = startObj?.optString("matchedVersion")
                ?.takeIf { it.isNotBlank() && it != "null" }
        )
        _uiState.update {
            it.copy(
                isManualCaptureActive = true,
                manualCaptureTurnCount = 0,
                manualCaptureStalled = false,
                manualCaptureIntent = intent
            )
        }
        _snackbarEvents.tryEmit(
            "Manual capture is on. Scroll up to the top of the conversation, then press " +
                "${CaptureIntentRules.instructionVerb(intent)}."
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
        // r364: there is no top any more. The capture ends because the person pressed save or X, so what the save
        // sentence can say about the page is whether it was still loading, and whether it hit its own ceiling.
        val limitReached = stopObj?.optBoolean("limitReached", false) ?: false
        val pageTurnCount = stopObj?.optInt("captured", -1) ?: -1
        // r361: the page's own report that it was still fetching when the capture ended, and the ceiling this
        // capture actually stopped at. Both go into the sentence and into the file, because "saved 200 turns" over
        // a page that was still loading is the same lie as a silent cut.
        val pageStillLoading = stopObj?.optBoolean("pageLoading", false) ?: false
        val turnCeiling = stopObj?.optInt("limit", 0) ?: 0
        webViewPool.removeJavascriptInterface(session.tabId, "TranscriptStreamBridge")
        val summary = withContext(Dispatchers.IO) {
            transcriptStreamBridge.closeSession(session.sessionId)
        }
        _uiState.update {
            it.copy(
                isManualCaptureActive = false,
                manualCaptureTurnCount = 0,
                manualCaptureStalled = false,
                manualCaptureIntent = null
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
                    // r312 fix: summary is nullable in this branch - the condition that reaches here is
                    // `summary == null || summary.turns == 0`, so it is not smart-cast.
                    val rejected = summary?.rejectedTurns ?: 0
                    if (rejected > 0) {
                        append(", and ").append(rejected)
                            .append(" of the turns it did hand over had no readable text")
                    }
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

        // r323: measured here, after the stop and before assembly, because this is the last moment the page
        // is still the conversation the capture read. The turns streamed during the scroll were measured when
        // they arrived, which is exactly when a turn may still have been rendering; the honest report is the
        // page as it ended up, so that is what the file carries. It costs one synchronous pass over the turns
        // and cannot fail the save: a null report writes no hydration line.
        val hydration = measureHydration(session.tabId, session.profile, session.sourceUrl)

        // r312: the header is built from the count the body will actually hold, not from the spool's count.
        // Before this round the file said "- **Messages**: 12" over a body that held nothing, because the
        // header was written first and the assembler was allowed to drop every block.
        val assembled = withContext(Dispatchers.IO) {
            val result = com.multiai.browser.scraper.ManualCaptureAssembler.assemble(summary.file) { turnCount ->
                TranscriptExtractor.formatTranscriptHeader(
                    providerLabel = session.providerLabel,
                    sourceUrl = session.sourceUrl,
                    pageTitle = session.pageTitle,
                    messageCount = turnCount,
                    timestampMs = session.timestampMs,
                    // r364: a capture that stopped at its ceiling, or while the page was still loading older
                    // turns, is partial - and one the person ended while the page was quiet is not.
                    // r365: both of these are values in CaptureOutcome now, so a test can assert every
                    // combination instead of reading this expression.
                    reachedHistoryBoundary = com.multiai.browser.scraper.CaptureOutcome.reachedHistoryBoundary(
                        pageStillLoading = pageStillLoading,
                        limitReached = limitReached
                    ),
                    historyBoundaryNote = com.multiai.browser.scraper.CaptureOutcome.historyBoundaryNote(
                        pageStillLoading = pageStillLoading,
                        limitReached = limitReached,
                        turnCeiling = turnCeiling
                    ),
                    duplicateMessageCount = 0,
                    extractionTier = "manual_scroll",
                    usedHeuristicFallback = false,
                    selectorVersion = session.matchedSelectorVersion,
                    captureMode = session.captureMode,
                    // r390: the spool holds rendered bodies, so the kinds of part were counted by the bridge as
                    // each turn arrived; the file says what it holds on this route too.
                    partsNote = summary.partsNote,
                    hydration = hydration,
                    hydrationMoment = "when the capture ended"
                )
            }
            // r312: an empty assembly must not be written over the spool. The spool is the capture; a file
            // written from nothing would delete the turns that did arrive and leave an empty document
            // behind, which is the worst of both.
            if (result.turnCount > 0) {
                // r372: this is the file a very long scroll capture produces, so it is the one most likely to be cut
                // off by a kill or a full disk. Written beside the target and renamed: the file is either the whole
                // assembled capture or what was there before, never a body that stops part way under a header that
                // claims the whole conversation.
                val assembledFile = java.io.File(session.destPath)
                if (!com.multiai.browser.data.export.AtomicFileWrite.write(assembledFile, result.markdown)) {
                    assembledFile.writeText(result.markdown, Charsets.UTF_8)
                }
            }
            result
        }

        if (assembled.turnCount == 0) {
            // The page counted turns, the bridge accepted them, and none of them produced a block this app
            // can write. Say which of the three numbers is which instead of claiming a save.
            DiagnosticRecorder.logSync(
                "MANUAL_CAPTURE_EMPTY",
                session.providerId + ": written=" + summary.turns + " rejected=" +
                    summary.rejectedTurns + " assembled=0"
            )
            _snackbarEvents.tryEmit(
                "Manual capture read " + summary.turns + " turn(s) from the page, but none of them produced " +
                    "any text, so nothing was saved. The partial file is kept on the phone as evidence."
            )
            return null
        }

        val turns = assembled.turnCount
        // r361: the sentence moved into CaptureOutcome so it can be tested, and so the ceiling and the "the page
        // was still loading" fact are in it with their real numbers instead of the word "ceiling".
        _snackbarEvents.tryEmit(
            com.multiai.browser.scraper.CaptureOutcome.manualCaptureSaveMessage(
                turns = turns,
                ceiling = turnCeiling,
                limitReached = limitReached,
                pageStillLoading = pageStillLoading,
                rejectedTurns = summary.rejectedTurns
            )
        )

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
                    manualCaptureStalled = false,
                    manualCaptureIntent = null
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
    ): ExtractedTranscript? = withContext(Dispatchers.Main) {
        DiagnosticRecorder.logFunctionEntry("extractTranscriptWithHydration", mapOf(
            "tabId" to tabId,
            "providerId" to providerId,
            "providerLabel" to providerLabel,
            "url" to fallbackUrl
        ))
        
        // Tier 0 (r278, Claude added r313): the page's own data layer. It runs first and stands aside; the
        // tiers below are untouched and run whenever it cannot answer.
        readPageDataLayer(
            tabId = tabId,
            providerId = providerId,
            providerLabel = providerLabel,
            fallbackUrl = fallbackUrl,
            fallbackTitle = fallbackTitle,
            timestampMs = timestampMs
        )?.let { viaDataLayer ->
            DiagnosticRecorder.logFunctionExit(
                "extractTranscriptWithHydration",
                "datalayer:${viaDataLayer.messages.size}msgs"
            )
            return@withContext viaDataLayer
        }

        // Tier 1: Fast read-only same-origin session-API fetch (ChatGPT, Claude). DeepSeek's read is
        // the page data layer above (r291), which runs first and returns before this line.
        DiagnosticRecorder.log("TIER1_START", "Attempting Tier 1 extraction for $providerId")
        // r390: the profile travels in, because the instant harvest now takes a turn's role from these selectors
        // instead of assuming the assistant wrote everything it could not identify.
        val tier1Script = TranscriptExtractor.buildSessionApiFetchScript(providerId, profile)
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
            // r364: this read had a 3_800 ms cap. That was a timeout on a capture - on a long conversation the
            // session-API fetch is still working at 3.8 s, so the read was thrown away and the capture fell
            // through to the DOM tier for no reason the person could see. It now runs until the page reports
            // its own read finished, or until the person cancels; the Cancel button is the only clock.
            var tier1Payload: String? = null
            while (true) {
                if (captureCancelRequested) {
                    DiagnosticRecorder.log("TIER1_CANCELLED", "Stopped by the user before the page answered")
                    break
                }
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
                    tier1Payload = if (ok && payload.isNotBlank()) payload else null
                    break
                }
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
                        timestampMs = timestampMs,
                        captureMode = com.multiai.browser.scraper.CaptureRoute.MODE_SESSION_API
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
                // r364: there is no poll timeout any more, so this line says the two things that can still be
                // true here: the page answered without a payload, or the person cancelled the read.
                DiagnosticRecorder.log("TIER1_NO_PAYLOAD", "Tier 1 returned no payload, or the read was cancelled")
            }
        } else {
            DiagnosticRecorder.log("TIER1_SKIP", "Tier 1 not supported, proceeding to Tier 2")
        }

        // r315: nothing answered. The caller decides what happens next: ENDPOINT_ONLY continues with the
        // scroll capture, and every other flow treats null as "no transcript here". The old refusal lived
        // here and made ENDPOINT_ONLY save nothing on a provider without an endpoint.
        DiagnosticRecorder.log("TIER1_UNAVAILABLE", "No endpoint payload for $providerId")
        null
    }

    // ── r238: the Web-Tab summarizer delegate ────────────────────────────────
    //
    // CompressionService has always asked for a delegate and, until now, only tests ever supplied
    // one: compressViaWebTab threw "Web-Tab AI summarizer is not available in this context" on every
    // real device, so the summarizer half of the handoff never ran once. This is that missing half.
    // It drives one logged-in tab the way transferHandoffToTarget drives a target tab, then reads the
    // answer with the reader scripts CompressionService already ships.
    //
    // Every failure names what failed. None of them returns null or the source text: a "summary" that
    // is quietly the transcript is worse than no summary, because the next provider would be handed
    // the same conversation the compression existed to avoid.

    override suspend fun summarizeViaWebTab(
        summarizerTabId: String,
        promptText: String,
        onProgress: (String) -> Unit
    ): String? = runSummarizerTurn(
        summarizerTabId = summarizerTabId,
        inlinePromptText = promptText,
        fileAttachmentPromptText = null,
        transcriptMarkdownContent = null,
        fileName = null,
        preferFileAttachment = false,
        onProgress = onProgress
    )

    override suspend fun summarizeViaWebTabWithTranscriptFile(
        summarizerTabId: String,
        inlinePromptText: String,
        fileAttachmentPromptText: String,
        transcriptMarkdownContent: String,
        fileName: String,
        preferFileAttachment: Boolean,
        onProgress: (String) -> Unit
    ): String? = runSummarizerTurn(
        summarizerTabId = summarizerTabId,
        inlinePromptText = inlinePromptText,
        fileAttachmentPromptText = fileAttachmentPromptText,
        transcriptMarkdownContent = transcriptMarkdownContent,
        fileName = fileName,
        preferFileAttachment = preferFileAttachment,
        onProgress = onProgress
    )

    private suspend fun runSummarizerTurn(
        summarizerTabId: String,
        inlinePromptText: String,
        fileAttachmentPromptText: String?,
        transcriptMarkdownContent: String?,
        fileName: String?,
        preferFileAttachment: Boolean,
        onProgress: (String) -> Unit
    ): String {
        val tabId = summarizerTabId.trim()
        if (tabId.isBlank()) {
            throw IllegalStateException(
                "No summarizer tab is selected. Open Settings, choose the AI account that should write " +
                    "the summary, and try again."
            )
        }
        val summarizerTab = _uiState.value.tabs[tabId]
            ?: throw IllegalStateException(
                "Summarizer tab \"$tabId\" is not open (open tabs: " +
                    _uiState.value.tabs.keys.joinToString(", ") +
                    "). Open that provider's account tab, or choose another in Settings."
            )
        val profile = scraperConfigRepository.getProfile(
            providerId = summarizerTab.provider.id,
            currentUrl = summarizerTab.provider.freshUrl
        )
        val previousActiveTabId = _uiState.value.activeTabId
        // Summarizing a chat with the very tab that holds it must not open a fresh chat there: that
        // would throw the conversation away in front of the user. That tab keeps its thread.
        val summarizerIsSourceTab = previousActiveTabId == tabId
        try {
            if (!summarizerIsSourceTab) {
                // The host pauses every tab that is not the active one, and a paused WebView does not
                // lay out, so its composer would never pass the ready check. Making the summarizer the
                // active tab is what keeps it rendering; the tab the user was on comes back below.
                _uiState.update { it.copy(activeTabId = tabId) }
            }
            val baselineBubbles = prepareSummarizerTab(
                tabId = tabId,
                tab = summarizerTab,
                profile = profile,
                keepCurrentConversation = summarizerIsSourceTab,
                onProgress = onProgress
            )

            var promptToInject = inlinePromptText
            val attachmentPrompt = fileAttachmentPromptText?.takeIf { it.isNotBlank() }
            val attachmentContent = transcriptMarkdownContent?.takeIf { it.isNotBlank() }
            val attachmentFileName = fileName?.takeIf { it.isNotBlank() }
            if (preferFileAttachment &&
                attachmentPrompt != null &&
                attachmentContent != null &&
                attachmentFileName != null
            ) {
                onProgress("Attaching $attachmentFileName to ${summarizerTab.customLabel}...")
                val transcriptFile = withContext(Dispatchers.IO) {
                    File(getApplication<Application>().cacheDir, attachmentFileName).apply {
                        writeText(attachmentContent, Charsets.UTF_8)
                    }
                }
                val outcome = attachMarkdownWithRotation(
                    tabId = tabId,
                    profile = profile,
                    filePath = transcriptFile.absolutePath,
                    providerLabel = summarizerTab.customLabel
                )
                if (outcome.attached) {
                    promptToInject = attachmentPrompt
                    outcome.method?.let { method ->
                        onProgress(AttachmentRotation.successSentence(summarizerTab.customLabel, method))
                    }
                } else {
                    // The page never took the file. The inline prompt carries the same transcript, so
                    // the request is still the one CompressionService built; only the delivery
                    // changed, and the user is told so instead of waiting on a file that is not there.
                    onProgress(
                        "${summarizerTab.customLabel} did not accept the transcript file; sending it inline instead."
                    )
                }
            }

            injectSummarizerPrompt(tabId, profile, promptToInject, summarizerTab.customLabel)
            clickSummarizerSend(tabId, profile, summarizerTab.customLabel)
            onProgress("Reading the brief from ${summarizerTab.customLabel}...")
            return pollSummarizerReply(
                tabId = tabId,
                profile = profile,
                sentPromptText = promptToInject,
                baselineBubbles = baselineBubbles,
                label = summarizerTab.customLabel,
                onProgress = onProgress
            )
        } finally {
            // The summarizer had to be the visible tab for its WebView to render, so the tab the user
            // was on comes back here even when the summarization failed.
            if (!summarizerIsSourceTab) {
                _uiState.update { state ->
                    if (state.tabs.containsKey(previousActiveTabId)) {
                        state.copy(activeTabId = previousActiveTabId)
                    } else {
                        state
                    }
                }
                runCatching { ensureTabInitializedAsync(previousActiveTabId) }
            }
        }
    }

    /**
     * Brings the summarizer tab to a fresh chat and returns the assistant bubbles already on it, so
     * the reply this run produces can be told apart from anything the page was showing before.
     */
    private suspend fun prepareSummarizerTab(
        tabId: String,
        tab: TabUiState,
        profile: com.multiai.browser.scraper.ScraperProfile,
        keepCurrentConversation: Boolean,
        onProgress: (String) -> Unit
    ): List<String> {
        // getOrCreateAsync also makes this tab the pool's active slot, which is what resumes a
        // background WebView. A paused WebView does not lay out, and a composer that does not lay
        // out never passes the ready check.
        ensureTabInitializedAsync(tabId)
        if (!keepCurrentConversation && !isOnFreshChat(tab.currentUrl, tab.provider.freshUrl)) {
            onProgress("Opening a fresh chat in ${tab.customLabel}...")
            webViewPool.loadUrl(tabId, tab.provider.freshUrl)
            delay(SUMMARIZER_SETTLE_MS)
        }
        onProgress("Waiting for the ${tab.customLabel} prompt box...")
        val readyScript = HandoffInjector.buildReadyCheckScript(profile)
        val ready = withTimeoutOrNull(SUMMARIZER_READY_TIMEOUT_MS) {
            while (true) {
                if (_uiState.value.tabs[tabId]?.isLoading != true) {
                    val eval = webViewPool.evaluateJavascriptAsync(tabId, readyScript)
                    if (HandoffInjector.parseReadyCheckResult(eval)) return@withTimeoutOrNull true
                }
                delay(250L)
            }
            @Suppress("UNREACHABLE_CODE")
            false
        } ?: false
        if (!ready) {
            throw IllegalStateException(
                "${tab.customLabel} did not show a prompt box within " +
                    "${SUMMARIZER_READY_TIMEOUT_MS / 1000}s. Open that tab, check that you are signed " +
                    "in, then summarize again."
            )
        }
        return readSummarizerBubbles(tabId, profile, tab.customLabel)
    }

    /** A fresh chat is the point of a summarizer tab: an old thread there would answer with its own history. */
    private fun isOnFreshChat(currentUrl: String, freshChatUrl: String): Boolean {
        if (currentUrl.isBlank()) return false
        return CompressionService.normalizeConversationChainKey(currentUrl) ==
            CompressionService.normalizeConversationChainKey(freshChatUrl)
    }

    private suspend fun readSummarizerBubbles(
        tabId: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        label: String
    ): List<String> {
        val raw = webViewPool.evaluateJavascriptAsync(
            tabId,
            CompressionService.buildDirectAssistantBubbleReaderScript(profile)
        ) ?: throw IllegalStateException(
            "$label stopped answering while its replies were being read. The tab may have been " +
                "closed or reloaded."
        )
        return CompressionService.parseDirectAssistantBubblesResult(raw).bubbles
    }

    /**
     * Fills the summarizer's composer and reads it back before believing the fill, the same way the
     * transfer path does. One retry, because a rich editor can accept the events and then drop the
     * text when its own state settles.
     */
    private suspend fun injectSummarizerPrompt(
        tabId: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        promptText: String,
        label: String
    ) {
        val injectScript = HandoffInjector.buildInjectPromptScript(profile, promptText)
        val verifyScript = HandoffInjector.buildVerifyPromptScript(profile, promptText)
        var attempts = 0
        var measured = 0
        var expected = promptText.length
        while (true) {
            attempts++
            val injectOutcome = HandoffInjector.parseInjectionResult(
                webViewPool.evaluateJavascriptAsync(tabId, injectScript)
            )
            if (injectOutcome.blockedByDraft) {
                // r256: the composer already holds his text. Stop before the verify loop, because nothing
                // was typed and a retry would only re-read the same paragraph. An in-page tool result comes
                // through this function, so the guard covers that path without the watcher knowing it exists.
                throw IllegalStateException(
                    injectOutcome.reason ?: "the message box already has text in it, so nothing was typed"
                )
            }
            delay(if (attempts == 1) 450L else 650L)
            val verify = HandoffInjector.parseVerifyPromptResult(
                webViewPool.evaluateJavascriptAsync(tabId, verifyScript)
            )
            if (verify != null) {
                measured = verify.measuredLength
                expected = verify.expectedLength
                if (verify.present) return
            }
            if (!HandoffInjector.shouldRetryInjection(attempts, false, injectOutcome.blockedByDraft)) break
        }
        throw IllegalStateException(
            "$label did not keep the summarization prompt: " +
                HandoffInjector.injectionFailureReason(measured, expected, attempts) +
                ". No summary was requested."
        )
    }

    private suspend fun clickSummarizerSend(
        tabId: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        label: String
    ) {
        val submitScript = CompressionService.buildClickSubmitScript(profile)
        var disabledSendSeen = false
        for (attempt in 1..4) {
            delay(if (attempt == 1) 180L else 250L)
            val raw = webViewPool.evaluateJavascriptAsync(tabId, submitScript)
                ?: throw IllegalStateException(
                    "$label stopped answering before Send could be pressed. No summary was requested."
                )
            val parsed = parseEvalJsonObject(raw)
                ?: throw IllegalStateException(
                    "$label returned an unreadable answer when Send was pressed. No summary was requested."
                )
            if (parsed.optBoolean("submitted", false)) return
            disabledSendSeen = disabledSendSeen || parsed.optBoolean("disabledSendFound", false)
        }
        throw IllegalStateException(
            if (disabledSendSeen) {
                "$label's Send button stayed disabled, so its composer never took the prompt. " +
                    "No summary was requested."
            } else {
                "$label has no Send button this app can find. Press Send in that tab yourself, then " +
                    "summarize again."
            }
        )
    }

    /**
     * Waits for the summarizer to stop writing, then returns the text it wrote.
     *
     * Completion is CompressionService's rule, not a second one written here: no active stop control,
     * a reply longer than a spinner, and a length that has stood still for the stability window. The
     * sent prompt is passed in so the page echoing it back is never mistaken for an answer.
     */
    private suspend fun pollSummarizerReply(
        tabId: String,
        profile: com.multiai.browser.scraper.ScraperProfile,
        sentPromptText: String,
        baselineBubbles: List<String>,
        label: String,
        onProgress: (String) -> Unit
    ): String {
        val startedAt = System.currentTimeMillis()
        var lastObservedLength = -1
        var lastLengthChangedAtMs = startedAt
        var silentPolls = 0
        while (true) {
            val now = System.currentTimeMillis()
            if (now - startedAt > SUMMARIZER_POLL_TIMEOUT_MS) {
                throw IllegalStateException(
                    "$label did not finish a reply within ${SUMMARIZER_POLL_TIMEOUT_MS / 1000}s. " +
                        "No summary was saved."
                )
            }
            val streamingRaw = webViewPool.evaluateJavascriptAsync(
                tabId,
                CompressionService.buildCheckStreamingScript()
            )
            val bubblesRaw = webViewPool.evaluateJavascriptAsync(
                tabId,
                CompressionService.buildDirectAssistantBubbleReaderScript(profile)
            )
            if (bubblesRaw == null) {
                silentPolls++
                if (silentPolls >= SUMMARIZER_SILENT_POLL_LIMIT) {
                    throw IllegalStateException(
                        "$label stopped answering while its reply was being read. No summary was saved."
                    )
                }
                delay(SUMMARIZER_POLL_INTERVAL_MS)
                continue
            }
            silentPolls = 0
            val isStreaming = streamingRaw
                ?.let { parseEvalJsonObject(it)?.optBoolean("streaming", false) }
                ?: false
            val bubbles = CompressionService.parseDirectAssistantBubblesResult(bubblesRaw).bubbles
            val evaluation = CompressionService.evaluateWebTabResponseCompletion(
                initialTurnCount = baselineBubbles.size,
                currentTurnCount = bubbles.size,
                latestAssistantText = bubbles.lastOrNull().orEmpty(),
                isStreaming = isStreaming,
                lastObservedLength = lastObservedLength,
                lastLengthChangedAtMs = lastLengthChangedAtMs,
                nowMs = now,
                initialLastAssistantText = baselineBubbles.lastOrNull().orEmpty(),
                sentPromptText = sentPromptText
            )
            lastObservedLength = evaluation.nextLastLength
            lastLengthChangedAtMs = evaluation.nextLastChangedAtMs
            if (evaluation.shouldReturnNow) {
                val extracted = CompressionService.extractNewAssistantTextFromBubbles(
                    bubbles = bubbles,
                    baselineBubbles = baselineBubbles,
                    sentPromptText = sentPromptText
                ).ifBlank { evaluation.extractedReply.orEmpty() }
                if (extracted.isBlank()) {
                    // r258: the DOM read produced nothing. Before failing, try the provider's own copy control
                    // once: it is the provider's serialisation of the answer, so it can succeed where the
                    // bubble reader found no node to read. The DOM path stays the first attempt and is
                    // untouched; this is a second attempt, not a replacement.
                    val viaCopy = readAnswerViaCopyControl(tabId, sentPromptText)
                    if (viaCopy is AnswerClipboardCapture.Result.Captured) {
                        onProgress("Read " + viaCopy.text.length + " characters from " + label + " through its copy control.")
                        return viaCopy.text
                    }
                    throw IllegalStateException(
                        label + " finished answering but no new text could be read from it (" +
                            viaCopy.sentence() + "). No summary was saved."
                    )
                }
                onProgress("Read ${extracted.length} characters from $label.")
                return extracted
            }
            delay(SUMMARIZER_POLL_INTERVAL_MS)
        }
    }

    /**
     * r258: one attempt at the provider's own copy control, used only when the DOM read produced nothing.
     *
     * The app does not touch the clipboard on either side of this: the page writes, the page's own write is
     * intercepted inside the page, and the hook is restored by the read script whether or not the click
     * produced anything. Nothing is read at any other moment, and nothing is written.
     */
    private suspend fun readAnswerViaCopyControl(
        tabId: String,
        sentPromptText: String
    ): AnswerClipboardCapture.Result {
        val captureRaw = webViewPool.evaluateJavascriptAsync(
            tabId,
            AnswerClipboardCapture.captureScript()
        )
        AnswerClipboardCapture.parseCaptureResult(captureRaw)?.let { return it }
        // The page's own copy handler may be asynchronous. One short window, not a poll: if the provider has
        // not written by then, the answer is "empty" and the caller reports that.
        delay(250L)
        val readRaw = webViewPool.evaluateJavascriptAsync(
            tabId,
            AnswerClipboardCapture.readScript()
        )
        return AnswerClipboardCapture.parseReadResult(readRaw, sentPromptText)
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
            providerId = targetTab.provider.id,
            currentUrl = targetTab.currentUrl
        )

        activeOperationJob = viewModelScope.launch {
            webViewPool.evaluateJavascriptAsync(
                targetTab.tabId,
                "window.__multiAiThresholdSuppressed = true;"
            )
            try {
                // r364: no deadline around the capture. It ends when it has the transcript, when the page says
                // it failed, or when the person cancels - never on a clock. His words: any chat can be captured
                // however long it is, and the Cancel control is the way out.
                val outcome = obtainTranscript(
                    tabId = targetTab.tabId,
                    providerId = targetTab.provider.id,
                    providerLabel = targetTab.customLabel,
                    fallbackUrl = targetTab.currentUrl,
                    fallbackTitle = targetTab.title,
                    profile = profile,
                    timestampMs = timestampMs,
                    chainId = chainId,
                    hopNumber = hopNumber,
                    intent = CaptureIntentRules.intentFor(
                        openTargetPicker = openTargetPicker,
                        autoTargetTabId = autoTargetTabId
                    )
                )

                // Manual capture has only started: the instruction is on screen and the user is
                // scrolling, so there is no transcript to save yet.
                if (outcome is ExtractionOutcome.CaptureStarted) return@launch
                // r329: the page is not the provider's, so the read never started. Say which page and why.
                if (outcome is ExtractionOutcome.Refused) {
                    _uiState.update { it.copy(isExtracting = false, compressionStatusMessage = null) }
                    _snackbarEvents.tryEmit(outcome.refusal.sentence())
                    return@launch
                }
                removeExtractionHelpers(targetTab.tabId)
                val transcript = (outcome as? ExtractionOutcome.Ready)?.transcript
                
                if (outcome is ExtractionOutcome.Failed) {
                    _snackbarEvents.tryEmit(outcome.reason)
                    return@launch
                }
                if (transcript == null) {
                    // r358: reaching this means no route produced a transcript and none of them said why,
                    // which is itself a fact worth logging. r364: and there is no clock left to blame, so the
                    // sentence names the one fact instead of a timeout that did not happen.
                    DiagnosticRecorder.logSync("CAPTURE_NO_TRANSCRIPT", "no outcome carried a reason")
                    _snackbarEvents.tryEmit(
                        com.multiai.browser.scraper.CaptureOutcome.reasonFor(
                            providerLabel = targetTab.customLabel.ifBlank { targetTab.provider.label },
                            endpointAnswered = false,
                            endpointMessageCount = 0,
                            scrollRan = false,
                            scrollMessageCount = 0
                        )
                    )
                    return@launch
                }

                // A streamed transcript was never held in memory, so the page-versus-capture count
                // cannot be compared here. Its completeness signal is whether the user reached the
                // top, which the capture reported when it was finalised.
                if (transcript.streamedTurnCount == 0) {
                    val verdict = assessTranscript(targetTab.tabId, profile, transcript)
                    if (!verdict.complete) {
                        // r312: the sentence is the verdict's, so a page whose turns could not be read
                        // is told that instead of being told to scroll.
                        // r364: there is no timeout any more, so the verdict's sentence is the whole refusal.
                        _snackbarEvents.tryEmit(
                            describeRefusal(
                                com.multiai.browser.scraper.TranscriptCompleteness.refusalMessage(verdict),
                                verdict
                            )
                        )
                        return@launch
                    }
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
                        //
                        // r237: internal only, for now. Publishing to Documents before the summary exists is what
                        // made a failed summarization look like "it saved the chat on my phone instead of moving
                        // it": the file was in Documents, the brief never existed and nothing was transferred. The
                        // publish happens after the summary succeeds, a few lines below.
                        transcriptExporter.exportMarkdown(
                            markdownContent = transcript.markdownContent,
                            timestampMs = timestampMs,
                            publishToDownloads = false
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
                        // r238: the summarizer had no delegate in the app at all, so WEB_TAB_SUMMARIZER
                        // mode threw on every device. This is the wiring, not a new capability.
                        webTabDelegate = this@BrowserViewModel,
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
                        ConversationSave.insertThenRecord(
                            transcriptFilePath = rawExport.internalFilePath,
                            insert = {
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
                            },
                            record = { row -> persistAttachmentSidecar(targetTabId, row) }
                        )
                    }
                    _uiState.update {
                        it.copy(
                            latestHandoffReady = null,
                            showTargetPicker = false,
                            quickSummaryDialog = null,
                            summarizationError = SummarizationErrorState(
                                title = "Summary failed. Nothing was saved.",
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
                // r240: a summary press now leaves nothing in Documents. A file there is indistinguishable
                // from "it worked", which is the confusion this round started from, so on a summarize press the
                // raw transcript stays in the app archive (it is still in Saved Briefs) and only a transfer
                // press publishes it, because that is the pair the other provider is handed.
                val publishRawTranscript = CaptureIntentRules.publishesRawTranscript(
                    openTargetPicker = openTargetPicker,
                    autoTargetTabId = autoTargetTabId
                )
                val publishedRawExport = if (publishRawTranscript) {
                    if (transcript.transcriptFilePath.isBlank()) {
                        withContext(Dispatchers.IO) {
                            transcriptExporter.exportMarkdown(
                                markdownContent = transcript.markdownContent,
                                timestampMs = timestampMs,
                                publishToDownloads = true
                            )
                        }
                    } else {
                        rawExport
                    }
                } else {
                    rawExport
                }
                val handoffBriefPath = briefExport.internalFilePath
                val handoffBriefContent = compressionResult.handoffBriefText
                val publicHandoffUri = briefExport.publicDownloadUri
                val handoffFileName = briefExport.fileName
                val chunkCount = compressionResult.chunkCount

                val insertedId = withContext(Dispatchers.IO) {
                    ConversationSave.insertThenRecord(
                        transcriptFilePath = publishedRawExport.internalFilePath,
                        insert = {
                            transcriptDao.insert(
                                ChatTranscriptEntity(
                                    providerId = transcript.providerId,
                                    providerLabel = transcript.providerLabel,
                                    sourceUrl = transcript.sourceUrl,
                                    pageTitle = transcript.pageTitle,
                                    messageCount = transcript.effectiveMessageCount,
                                    codeBlockCount = transcript.codeBlockCount,
                                    transcriptFilePath = publishedRawExport.internalFilePath,
                                    previewText = transcript.previewText.ifBlank { transcript.markdownContent.take(500) },
                                    rawTranscriptPath = publishedRawExport.internalFilePath,
                                    handoffBriefPath = handoffBriefPath,
                                    handoffBriefContent = handoffBriefContent,
                                    publicDownloadUri = publishedRawExport.publicDownloadUri,
                                    publicHandoffUri = publicHandoffUri,
                                    chainId = chainId,
                                    hopNumber = hopNumber,
                                    createdAtEpochMs = timestampMs
                                )
                            )
                        },
                        record = { row -> persistAttachmentSidecar(targetTabId, row) }
                    )
                }

                // r377: the same sentence as the plain save, at the other place a capture reaches the library.
                rememberCaptureShortfall(transcript)

                val event = HandoffReadyEvent(
                    transcriptId = insertedId,
                    sourceTabId = targetTab.tabId,
                    sourceProviderId = transcript.providerId,
                    sourceProviderLabel = targetTab.customLabel,
                    rawTranscriptPath = publishedRawExport.internalFilePath,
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
                            title = "Capture failed. Nothing was saved.",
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

    private suspend fun ensureTabInitializedAsync(
        tabId: String,
        protectedTabId: String? = null
    ) {
        val tab = _uiState.value.tabs[tabId] ?: return
        webViewPool.getOrCreateAsync(
            tabId = tab.tabId,
            provider = tab.provider,
            initialUrl = tab.currentUrl,
            isDesktopMode = tab.isDesktopMode,
            protectedTabId = protectedTabId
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
                        presetId = tab.provider.id,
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

    /**
     * r257: the document-start mechanism is gated on the in-page tools switch. Reading the setting here keeps
     * the pool free of the settings repository: the pool asks, this answers.
     */
    override fun isDocumentStartEnabled(): Boolean =
        settingsRepository.getCurrent().inPageToolsEnabled

    /**
     * r257: said once per process, and only when the switch is on, because that is the case where he expects
     * something that cannot run. It is one line, it does not open a sheet, and the app carries on with the
     * polling path it already had.
     */
    override fun onDocumentStartUnavailable(reason: String) {
        _snackbarEvents.tryEmit("In-page tools: " + reason)
    }

    override fun onQuotaLimitDetected(tabId: String, reason: String) {
        val stateNow = _uiState.value
        val tab = stateNow.tabs[tabId] ?: return
        if (tabId != stateNow.activeTabId) {
            return
        }
        val profile = scraperConfigRepository.getProfile(tab.provider.id)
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
                    providerId = tab.provider.id,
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
            val app = getApplication<Application>()
            if (!ReplyNotifier.canPost(app)) {
                // The first notice is the moment the permission means something, so it is the moment to ask.
                launchNotificationPermissionPrompt?.invoke()
                return@launch
            }
            ReplyNotifier.notifyReplyFinished(app, tabId, tab.customLabel)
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
        val profile = scraperConfigRepository.getProfile(tab.provider.id)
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
                    providerId = tab.provider.id,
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

        /** r238: how long the summarizer tab gets to show a usable composer before the run is called a miss. */
        private const val SUMMARIZER_READY_TIMEOUT_MS = 30_000L

        /** r238: pause after loading a fresh chat, so the composer exists before the first ready check. */
        private const val SUMMARIZER_SETTLE_MS = 900L

        /** r238: how long one summarization reply may take. A long transcript is a long answer. */
        private const val SUMMARIZER_POLL_TIMEOUT_MS = 240_000L

        /** r238: poll cadence while the summarizer writes. */
        private const val SUMMARIZER_POLL_INTERVAL_MS = 900L

        /** r238: consecutive unreadable polls before the summarizer tab is called gone. */
        private const val SUMMARIZER_SILENT_POLL_LIMIT = 8

        /** r214: ceiling for reading one tab back inside a comparison. */
        private const val FAN_OUT_COMPARE_TIMEOUT_MS = 90_000L

        /** r320: how long the DOM read waits for the history sweep before reading anyway. */
        private const val DOM_HYDRATION_BUDGET_MS = 20_000L

        /** r320: room for the last status poll to land after the sweep's own budget. */
        private const val DOM_HYDRATION_POLL_GRACE_MS = 5_000L

        /**
         * r215: how long a tab's measured chat length has to stand still before its reply counts as
         * finished. A streaming answer grows every few hundred milliseconds; four seconds of quiet is
         * longer than any gap inside one reply and shorter than a person's patience.
         */
        private const val REPLY_FINISHED_QUIET_MS = 4_000L

        /** r217: the most of an answer that is handed to the critic tab; longer ones are cut, not silently dropped. */

        /** r218: pause between two auto-scroll steps, long enough for the capture observer to render what passed. */
        // r364: the auto-scroll's step ceiling and its budget are gone. It has no ceiling and no deadline; the
        // person's save or cancel ends it, the same as a hand-driven capture.

        /**
         * r361: the pause at the top of a page that is still loading. The step delay is tuned for scrolling, not
         * for waiting on the network: a second gives the page time to render the batch it is fetching.
         */
        /**
         * r218: one upward step on the scroller the capture script already resolved, so the app scrolls the
         * same element the observer is watching. Falls back to the document for a page that scrolls the body.
         */
        private val SCROLL_TO_TOP_SCRIPT = """
            (function() {
              try {
                var moved = false;
                var doc = document.scrollingElement || document.documentElement;
                if (doc && doc.scrollTop > 0) { doc.scrollTop = 0; moved = true; }
                try { window.scrollTo(0, 0); } catch (_) {}
                var nodes = document.querySelectorAll('div, main, section');
                for (var i = 0; i < nodes.length; i++) {
                  var el = nodes[i];
                  if (el.scrollTop > 0 && el.clientHeight > 0) { el.scrollTop = 0; moved = true; }
                }
                return JSON.stringify({ moved: moved });
              } catch (e) {
                return JSON.stringify({ moved: false, error: String(e) });
              }
            })()
        """.trimIndent()

        private val SCROLL_TO_BOTTOM_SCRIPT = """
            (function() {
              try {
                var moved = false;
                var doc = document.scrollingElement || document.documentElement;
                if (doc && doc.scrollHeight > doc.clientHeight) {
                  doc.scrollTop = doc.scrollHeight;
                  moved = true;
                }
                var nodes = document.querySelectorAll('div, main, section');
                for (var i = 0; i < nodes.length; i++) {
                  var el = nodes[i];
                  if (el.clientHeight > 0 && el.scrollHeight > el.clientHeight + 20) {
                    el.scrollTop = el.scrollHeight;
                    moved = true;
                  }
                }
                return JSON.stringify({ moved: moved });
              } catch (e) {
                return JSON.stringify({ moved: false, error: String(e) });
              }
            })()
        """.trimIndent()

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
                // r361: the scroll position alone is a false top while the page is still fetching the previous
                // batch, so the step reports the capture's own loading verdict beside it.
                return JSON.stringify({
                  atTop: after <= 2,
                  top: after,
                  moved: before - after,
                  pageLoading: Boolean(s.pageLoading)
                });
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

        // r364: the extraction deadline and its sentence are gone. Nothing ends a capture on a clock any more - the
        // person's Cancel is the exit - and the sentences that name a real cause are all still here.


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

    override fun onFileDownloaded(
        fileName: String,
        outcome: com.multiai.browser.webview.FileDownloadOutcome,
        detail: String?
    ) {
        // r390: the message is the outcome. Before this, every path said "Saved download to Downloads/<name>",
        // including the one where the download had just failed to start and the one where the file was only ever
        // written inside the app.
        val message = when (outcome) {
            com.multiai.browser.webview.FileDownloadOutcome.STARTED ->
                "Download started: $fileName. Android's notification says when it finishes."
            com.multiai.browser.webview.FileDownloadOutcome.SAVED_TO_DOWNLOADS ->
                "Saved download to Downloads/$fileName"
            com.multiai.browser.webview.FileDownloadOutcome.SAVED_INSIDE_APP_ONLY ->
                "Saved $fileName inside the app only: the copy in Downloads could not be written."
            com.multiai.browser.webview.FileDownloadOutcome.FAILED ->
                "Could not save $fileName" + (detail?.takeIf { it.isNotBlank() }?.let { ": $it." } ?: ".")
        }
        _snackbarEvents.tryEmit(message)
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
