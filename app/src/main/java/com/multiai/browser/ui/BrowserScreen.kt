@file:OptIn(
    ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package com.multiai.browser.ui

import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.multiai.browser.data.settings.CaptureIntentRules
import com.multiai.browser.data.local.TranscriptSearch
import com.multiai.browser.data.local.TranscriptSelection
import com.multiai.browser.data.settings.SummarizerTabChoice
import com.multiai.browser.model.ActiveHandoffBannerState
import com.multiai.browser.model.BulkExportSelectionState
import com.multiai.browser.data.catalog.ProviderEntry
import com.multiai.browser.model.HandoffReadyEvent
import com.multiai.browser.model.LongChatThresholdAlertState
import com.multiai.browser.model.NavigationLayoutMode
import com.multiai.browser.model.QuickSummaryDialogState
import com.multiai.browser.model.QuotaAlertState
import com.multiai.browser.model.TabUiState
import com.multiai.browser.model.formatCooldownRemaining
import com.multiai.browser.scraper.HandoffInjector
import com.multiai.browser.scraper.ToolCall
import com.multiai.browser.scraper.ToolCallSummary
import com.multiai.browser.data.catalog.AccentColors
import com.multiai.browser.data.settings.ArabicTextNormalizer
import com.multiai.browser.data.settings.CompressionSettings
import com.multiai.browser.data.settings.ProviderCooldowns
import com.multiai.browser.model.ShellAction
import com.multiai.browser.model.ShellMenuContext
import com.multiai.browser.model.ShellMenuEntry
import com.multiai.browser.model.ShellOverflow
import com.multiai.browser.model.ShellTopicChoice
import com.multiai.browser.ui.components.AboutDialog
import com.multiai.browser.ui.components.ActiveServiceRow
import com.multiai.browser.ui.components.ActiveServicesDialog
import com.multiai.browser.ui.components.AiHubStyleAppBar
import com.multiai.browser.ui.components.ArenaLeaderboardDialog
import com.multiai.browser.ui.components.BookmarksDialog
import com.multiai.browser.ui.components.BroadcastResultsDialog
import com.multiai.browser.ui.components.CaptureLedgerDialog
import com.multiai.browser.ui.components.DiagnosticRecordingBanner
import com.multiai.browser.ui.components.FindInPageBar
import com.multiai.browser.ui.components.LiveOutlineDialog
import com.multiai.browser.ui.components.MemoryDialog
import com.multiai.browser.ui.components.PersistentWebViewHost
import com.multiai.browser.ui.components.PersonaPickerDialog
import com.multiai.browser.ui.components.PromptLibraryDialog
import com.multiai.browser.ui.components.PromptQueueDialog
import com.multiai.browser.ui.components.ProviderDrawerSheet
import com.multiai.browser.ui.components.ProviderStatusDialog
import com.multiai.browser.ui.components.QuickSendBar
import com.multiai.browser.ui.components.QuickSendTargetOption
import com.multiai.browser.ui.components.SessionDashboardDialog
import com.multiai.browser.ui.components.SessionDashboardStats
import com.multiai.browser.ui.components.TranscriptReaderDialog
import com.multiai.browser.ui.ProviderManageScreen
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val shareEnabled by viewModel.shareEnabled.collectAsState()
    val keptLightHosts by viewModel.keptLightHosts.collectAsState()
    val compressionSettings by viewModel.compressionSettings.collectAsState()
    val compareHistory by viewModel.compareHistory.collectAsState()
    val arenaStandings by viewModel.arenaStandings.collectAsState()
    val arenaTotalVotes by viewModel.arenaTotalVotes.collectAsState()
    val activePersona by viewModel.activePersona.collectAsState()
    val customPersonaInstruction by viewModel.customPersonaInstruction.collectAsState()
    val bookmarks by viewModel.bookmarks.collectAsState()
    // r377: the sentence left on screen by the last save that lost pages, held in the view model so a rotation keeps it.
    val captureNotice by viewModel.captureNotice.collectAsState()
    // r274: the reading size and the keep-alive cap, for the settings rows.
    val displaySettings by viewModel.displaySettings.collectAsState()
    val popupWebView by viewModel.popupWebView.collectAsState()
    val activeTab = uiState.activeTab
    val orderedTabs = uiState.orderedTabs
    val snackbarHostState = remember { SnackbarHostState() }
    var nowEpochMs by remember { mutableStateOf(System.currentTimeMillis()) }
    // r367: the folder the capture writer already uses, so a search reads exactly the files a capture wrote.
    // r380: hoisted, because the archive's own search now reads the same folder's index.
    val searchContext = LocalContext.current
    val transcriptsDirectory = remember(searchContext) { File(searchContext.filesDir, "transcripts") }

    // ── r272: the shell's own surfaces ──────────────────────────────────────
    // Four dialogs and one menu. They are local because they are views of the session, not part of it: a rotation
    // is the only thing that has to survive them, which rememberSaveable covers.
    var showActiveServices by rememberSaveable { mutableStateOf(false) }
    var showProviderStatus by rememberSaveable { mutableStateOf(false) }
    var showMemory by rememberSaveable { mutableStateOf(false) }
    // r367: the fifth surface, and the only one that reads files the app wrote earlier rather than state it holds.
    var showTranscriptSearch by rememberSaveable { mutableStateOf(false) }
    var showPromptLibrary by rememberSaveable { mutableStateOf(false) }
    var showCaptureLedger by rememberSaveable { mutableStateOf(false) }
    var showAbout by rememberSaveable { mutableStateOf(false) }
    val savedPrompts by viewModel.savedPrompts.collectAsState()

    // ── r260: the provider drawer ────────────────────────────────────────────
    // Open or shut is local to this screen: it is not part of the session, and a rotation is the only thing that
    // has to survive it, which rememberSaveable covers. The catalog, the favourites, the recent list and the
    // search text live in the view model, because the list itself is built there from the catalog's own ordering.
    var isProviderDrawerOpen by rememberSaveable { mutableStateOf(false) }
    val providerDrawerState = rememberDrawerState(DrawerValue.Closed)
    val providerDrawerModel by viewModel.providerDrawer.collectAsState()
    // r273: the manage screen, opened from Settings and drawn over it.
    val isProviderManageOpen by viewModel.isProviderManageOpen.collectAsState()
    val providerManageModel by viewModel.providerManage.collectAsState()
    val providerQuery by viewModel.providerQuery.collectAsState()
    val providerFilter by viewModel.providerFilter.collectAsState()

    LaunchedEffect(isProviderDrawerOpen) {
        if (isProviderDrawerOpen) {
            viewModel.onProviderDrawerOpened(nowEpochMs)
            providerDrawerState.open()
        } else {
            providerDrawerState.close()
            viewModel.setProviderQuery("")
        }
    }

    // The system back gesture closes the sheet without going through the flag above, so the flag follows the
    // sheet. Without this, a back press would leave the flag saying "open" over a shut drawer, and the next tap
    // on the Providers button would do nothing.
    LaunchedEffect(providerDrawerState.isOpen) {
        if (!providerDrawerState.isOpen && isProviderDrawerOpen) isProviderDrawerOpen = false
    }

    // The cooldown dot is the one part of the list that goes stale while the drawer is shut. This rides the
    // screen's existing 30-second ticker instead of starting a second one.
    LaunchedEffect(isProviderDrawerOpen, nowEpochMs) {
        if (isProviderDrawerOpen) viewModel.onProviderDrawerTick(nowEpochMs)
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowEpochMs = System.currentTimeMillis()
        }
    }

    // r229: below API 29 the platform has no scoped storage, so writing into Documents/MultiAI needs the
    // storage permission. It is asked once, on first composition, and only on those devices; API 29+ never
    // sees this and is never asked for anything.
    val permissionContext = androidx.compose.ui.platform.LocalContext.current
    val storagePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT <= android.os.Build.VERSION_CODES.P) {
            val granted = ContextCompat.checkSelfPermission(
                permissionContext,
                android.Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!granted) {
                storagePermissionLauncher.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }

    // r230: after a capture is saved, offer to join it with an earlier capture of the same provider. He asked
    // to be given the choice between continuing the old file and starting a new one; the capture itself stays
    // untouched, and the merge is the r226 machinery, so nothing here can lose a turn either way.
    var lastSeenTranscriptId by remember { mutableStateOf<Long?>(null) }
    var mergeOffer by remember {
        mutableStateOf<Pair<com.multiai.browser.data.local.ChatTranscriptEntity, com.multiai.browser.data.local.ChatTranscriptEntity>?>(null)
    }
    LaunchedEffect(uiState.savedTranscripts) {
        val newest = uiState.savedTranscripts.maxByOrNull { it.createdAtEpochMs }
        val previous = lastSeenTranscriptId
        lastSeenTranscriptId = newest?.id
        if (newest == null || previous == null || newest.id == previous) return@LaunchedEffect
        // r231: the same conversation, not merely the same provider. Two chats on ChatGPT share a provider and
        // nothing else, and joining them would produce one file that reads like a single conversation — the
        // worst possible artifact for something whose whole job is fidelity. The conversation is identified by
        // its URL, with the query and fragment removed; when neither side recorded a URL, the page title has to
        // match before an offer is made at all.
        fun conversationKey(url: String, title: String): String {
            val clean = url.substringBefore('#').substringBefore('?').trimEnd('/')
            return if (clean.isNotBlank()) clean.lowercase() else "title:" + title.trim().lowercase()
        }
        val newestKey = conversationKey(newest.sourceUrl, newest.pageTitle)
        val earlier = uiState.savedTranscripts
            .filter {
                it.id != newest.id &&
                    it.providerId == newest.providerId &&
                    conversationKey(it.sourceUrl, it.pageTitle) == newestKey
            }
            .maxByOrNull { it.createdAtEpochMs }
        if (earlier != null) mergeOffer = newest to earlier
    }

    LaunchedEffect(viewModel) {
        viewModel.snackbarEvents.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    BackHandler(enabled = isProviderManageOpen) {
        viewModel.closeProviderManage()
    }

    BackHandler(enabled = isProviderDrawerOpen) {
        isProviderDrawerOpen = false
    }

    // r272: with the tab strip and the address bar gone, the system back press is the browser's own back and
    // nothing else. A dialog or the drawer takes the press first (each has its own handler), so this fires only
    // when the surface itself is what the user is looking at.
    BackHandler(
        enabled = !uiState.isSettingsOpen &&
            !isProviderManageOpen &&
            !isProviderDrawerOpen &&
            !showActiveServices &&
            !showProviderStatus &&
            !showMemory &&
            !showAbout &&
            activeTab.canGoBack
    ) {
        viewModel.goBackInActiveTab()
    }

    val isBusy = uiState.isExtracting || uiState.isCompressing || uiState.isInjectingHandoff
    val activeCooldownLabel = formatCooldownRemaining(activeTab.cooldownUntilEpochMs, nowEpochMs)
    val activeThresholdChars = remember(activeTab.tabId, activeTab.currentUrl, uiState.isSettingsOpen) {
        viewModel.getActiveLongChatThresholdChars(activeTab.tabId)
    }
    // r325: read when the screen opens, so the row describes the file on disk at that moment. Same key as
    // the JSON text beside it, for the same reason.
    val scraperConfigWarning = remember(uiState.isSettingsOpen) {
        if (uiState.isSettingsOpen) viewModel.scraperConfigWarning() else null
    }
    val initialScraperJson = remember(uiState.isSettingsOpen) {
        if (uiState.isSettingsOpen) viewModel.getEditableScraperProfilesJson() else ""
    }
    val initialUserAgentExceptionsJson = remember(uiState.isSettingsOpen) {
        if (uiState.isSettingsOpen) viewModel.userAgentExceptionsJson() else ""
    }
    val density = LocalDensity.current
    val isImeVisible = WindowInsets.ime.getBottom(density) > 0

    LaunchedEffect(isImeVisible, uiState.activeTabId, uiState.isSettingsOpen) {
        if (isImeVisible && !uiState.isSettingsOpen) {
            delay(180L)
            viewModel.scrollActiveInputIntoView()
        }
    }

    // ── r272: the shell ─────────────────────────────────────────────────────
    // The menu's contents are data (ShellOverflow), built from the state its labels describe, so the bar draws
    // exactly what that list says and a test can prove every function the old chrome exposed is still reachable.
    val shellProviderName = activeTab.customLabel.ifBlank { activeTab.provider.label }
    val shellTopics = remember(uiState.topics) {
        uiState.topics.map { ShellTopicChoice(it.topicId, it.title) }
    }
    val shellEntries = remember(
        shellTopics,
        uiState.activeTopicId,
        isBusy,
        uiState.isManualCaptureActive,
        uiState.manualCaptureTurnCount,
        uiState.manualCaptureIntent,
        activeCooldownLabel,
        orderedTabs.size,
        activeTab.customLabel,
        displaySettings.appLanguage
    ) {
        ShellOverflow.entries(
            ShellMenuContext(
                shareEnabled = shareEnabled,
                topics = shellTopics,
                activeTopicId = uiState.activeTopicId,
                isBusy = isBusy,
                isManualCaptureActive = uiState.isManualCaptureActive,
                manualCaptureTurns = uiState.manualCaptureTurnCount,
                manualCaptureLabel = CaptureIntentRules.menuLabel(uiState.manualCaptureIntent),
                cooldownLabel = activeCooldownLabel,
                canCloseSlot = orderedTabs.size > 1,
                slotLabel = activeTab.customLabel,
                appLanguage = displaySettings.appLanguage
            )
        )
    }
    // Their accent for the loading line, from the provider's name the way their cards take it.
    val shellAccent = remember(shellProviderName) {
        runCatching { Color(android.graphics.Color.parseColor(AccentColors.hexFromName(shellProviderName))) }
            .getOrDefault(Color(0xFF6750A4))
    }

    // Every branch calls a function that already existed: the shell adds no capability, it moves the ones the
    // address bar and the tab strip used to hold. That is what makes the sixteen-item menu honest.
    val onShellAction: (ShellMenuEntry) -> Unit = { entry ->
        when (entry.action) {
            ShellAction.RELOAD -> viewModel.reloadOrStopActiveTab()
            ShellAction.HARD_RELOAD -> viewModel.reloadBypassCacheActiveTab()
            ShellAction.BACK -> viewModel.goBackInActiveTab()
            ShellAction.FORWARD -> viewModel.goForwardInActiveTab()
            ShellAction.SCROLL_TO_TOP -> viewModel.scrollActiveTabToTop()
            ShellAction.SCROLL_TO_BOTTOM -> viewModel.scrollActiveTabToBottom()
            ShellAction.FIND_IN_PAGE -> viewModel.openFindInPage()
            ShellAction.LIVE_OUTLINE -> viewModel.openLiveOutlineDialog()
            ShellAction.HOME -> viewModel.resetActiveTabToProviderHome()
            ShellAction.DESKTOP_VIEW -> viewModel.toggleDesktopModeActiveTab()
            ShellAction.KEEP_LIGHT -> viewModel.toggleActiveSiteKeptLight()
            ShellAction.SPLIT_VIEW -> viewModel.toggleSplitView()
            ShellAction.QUICK_SEND -> viewModel.toggleQuickSendBar()
            ShellAction.PROMPT_LIBRARY -> showPromptLibrary = true
            ShellAction.PROMPT_QUEUE -> viewModel.openPromptQueueDialog()
            ShellAction.COPY_LAST_REPLY -> viewModel.copyLastReplyActiveTab()
            ShellAction.SUMMARIZE -> viewModel.summarizeChatOnlyActiveTab()
            ShellAction.SAVE_MARKDOWN -> viewModel.downloadActiveTabAsMarkdown()
            ShellAction.BULK_EXPORT -> viewModel.exportAllTranscripts()
            ShellAction.CHAT_IMAGE -> viewModel.saveActiveChatAsImage()
            ShellAction.BROADCAST -> viewModel.broadcastLastQuestion()
            ShellAction.CONTEXT_PROBE -> viewModel.probeActiveTabContext()
            ShellAction.HAND_OFF -> viewModel.extractAndTransferActiveTab()
            ShellAction.SECOND_OPINION -> viewModel.openSecondOpinionDialog()
            ShellAction.COMPARE -> viewModel.openCompareDialog()
            ShellAction.SHARE_LINK -> viewModel.openShareDialog()
            ShellAction.AUTO_SCROLL_CAPTURE -> viewModel.startAutoScrollCapture()
            ShellAction.SAVE_MANUAL_CAPTURE -> viewModel.saveManualCapture()
            ShellAction.TOPIC -> entry.payload?.let { viewModel.selectTopic(it) }
            ShellAction.NEW_TOPIC -> viewModel.openNewTopicDialog()
            // r390: the add-account dialog, reachable from a normal state. It used to open only from one alert.
            ShellAction.ADD_ACCOUNT -> viewModel.openAddAccountDialog()
            ShellAction.DELETE_TOPIC -> viewModel.deleteTopic(uiState.activeTopicId)
            ShellAction.ACTIVE_SERVICES -> showActiveServices = true
            ShellAction.PROVIDER_STATUS -> showProviderStatus = true
            ShellAction.ARENA_LEADERBOARD -> viewModel.openArenaLeaderboard()
            ShellAction.SESSION_STATS -> viewModel.openSessionDashboard()
            ShellAction.CAPTURE_LOG -> showCaptureLedger = true
            ShellAction.COOLDOWN -> {
                if (activeCooldownLabel != null) {
                    viewModel.clearTabCooldown(activeTab.tabId)
                } else {
                    viewModel.markActiveTabCooldownFiveHours()
                    nowEpochMs = System.currentTimeMillis()
                }
            }
            ShellAction.SAVED_BRIEFS -> viewModel.openSavedBriefsArchive()
            ShellAction.BOOKMARK_CHAT -> viewModel.bookmarkActiveChat()
            ShellAction.BOOKMARKS -> viewModel.openBookmarksDialog()
            ShellAction.EXPORT_HISTORY -> viewModel.writeExportHistory()
            ShellAction.TRANSCRIPT_SEARCH -> showTranscriptSearch = true
            ShellAction.MEMORY -> showMemory = true
            ShellAction.COPY_CHAT_URL -> viewModel.copyActiveChatUrl()
            ShellAction.OPEN_EXTERNAL -> viewModel.openActiveChatInExternalBrowser()
            ShellAction.SETTINGS -> viewModel.toggleSettings()
            ShellAction.CLEAR_SITE_DATA -> viewModel.clearActiveTabSiteData()
            ShellAction.SIGN_OUT_GOOGLE -> viewModel.requestSignOutOfGoogle()
            ShellAction.CLOSE_SLOT -> viewModel.closeActiveAccountSlot()
            ShellAction.ABOUT -> showAbout = true
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        // ── r272: the four surfaces the shell needs ─────────────────────────
        if (showActiveServices) {
            ActiveServicesDialog(
                rows = orderedTabs.map { tab ->
                    ActiveServiceRow(
                        tabId = tab.tabId,
                        label = tab.customLabel,
                        providerLabel = tab.provider.label,
                        isActive = tab.tabId == uiState.activeTabId,
                        inRam = tab.tabId in uiState.activePoolTabIds,
                        contextChars = tab.liveContextCharCount,
                        isDesktopMode = tab.isDesktopMode
                    )
                },
                onSelect = { tabId ->
                    viewModel.selectTab(tabId)
                    showActiveServices = false
                },
                // The last tab cannot be closed; removeAccountSlot refuses it, which is the same rule the strip had.
                onClose = { tabId -> viewModel.removeAccountSlot(tabId) },
                onCloseOthers = { keepTabId ->
                    orderedTabs.map { it.tabId }
                        .filter { it != keepTabId }
                        .forEach { viewModel.removeAccountSlot(it) }
                    viewModel.selectTab(keepTabId)
                },
                onOpenInSplit = viewModel::openTabInSplitView,
                onTrimBackgroundTabs = viewModel::trimBackgroundWebViews,
                // r390: the list of open services is where a person looks to open another one.
                onAddAccount = {
                    showActiveServices = false
                    viewModel.openAddAccountDialog()
                },
                onDismiss = { showActiveServices = false }
            )
        }

        if (showProviderStatus) {
            val appContext = LocalContext.current
            val providerCooldowns = remember(appContext) {
                ProviderCooldowns(File(appContext.filesDir, "provider-cooldowns.tsv"))
            }
            val providerChain = remember(compressionSettings) {
                CompressionSettings.failoverChain(compressionSettings)
            }
            // The state text is a countdown, so it has to be recomputed while the dialog is open, exactly as the
            // settings screen does it; read once, a provider that came back would stay red until the dialog closed.
            LaunchedEffect(showProviderStatus) {
                while (showProviderStatus) {
                    delay(30_000L)
                    nowEpochMs = System.currentTimeMillis()
                }
            }
            ProviderStatusDialog(
                rows = providerCooldowns.statusRows(providerChain, nowEpochMs),
                nowEpochMs = nowEpochMs,
                onTryAgain = { baseUrl ->
                    providerCooldowns.clearFor(baseUrl)
                    nowEpochMs = System.currentTimeMillis()
                },
                onDismiss = { showProviderStatus = false }
            )
        }

        if (showMemory) {
            MemoryDialog(
                memories = uiState.memories,
                status = uiState.memoryStatus,
                onRemember = viewModel::rememberMemory,
                onForget = viewModel::forgetMemory,
                onForgetAll = viewModel::forgetAllMemories,
                onDismiss = { showMemory = false }
            )
        }

        if (showAbout) {
            AboutDialog(onDismiss = { showAbout = false })
        }

        if (showTranscriptSearch) {
            TranscriptSearchDialog(
                onDismiss = { showTranscriptSearch = false },
                directory = transcriptsDirectory
            )
        }

        if (showPromptLibrary) {
            PromptLibraryDialog(
                onDismiss = { showPromptLibrary = false },
                savedPrompts = savedPrompts,
                onInsert = { prompt ->
                    if (uiState.quickSendBarOpen) {
                        viewModel.setQuickSendPrompt(prompt.text)
                    } else {
                        viewModel.insertSavedPrompt(prompt)
                    }
                },
                onSend = viewModel::insertAndSendPrompt,
                onSavePrompt = { prompt ->
                    if (savedPrompts.none { it.id == prompt.id }) {
                        viewModel.saveSavedPrompts(savedPrompts + prompt)
                    }
                },
                onUpdatePrompts = viewModel::saveSavedPrompts,
                onExportJsonPack = viewModel::sharePromptLibraryJson
            )
        }

        if (uiState.showBookmarksDialog) {
            BookmarksDialog(
                bookmarks = bookmarks,
                appLanguage = displaySettings.appLanguage,
                onOpenBookmark = viewModel::openBookmark,
                onDeleteBookmark = viewModel::deleteBookmark,
                onClearAll = viewModel::clearBookmarks,
                onDismiss = viewModel::dismissBookmarksDialog
            )
        }

        if (uiState.showPersonaPickerDialog) {
            PersonaPickerDialog(
                activePersona = activePersona,
                customInstructionInitial = customPersonaInstruction,
                appLanguage = displaySettings.appLanguage,
                onSelectBuiltin = viewModel::selectSystemPersona,
                onSaveCustom = viewModel::saveCustomPersonaInstruction,
                onDismiss = viewModel::dismissPersonaPicker
            )
        }

        if (uiState.showArenaLeaderboardDialog) {
            ArenaLeaderboardDialog(
                standings = arenaStandings,
                totalVotes = arenaTotalVotes,
                appLanguage = displaySettings.appLanguage,
                onCopyReport = { report ->
                    viewModel.copyTextToClipboard("Arena Leaderboard", report, "Copied Arena leaderboard")
                },
                onReset = viewModel::resetArenaStats,
                onDismiss = viewModel::dismissArenaLeaderboard
            )
        }

        if (uiState.showSessionDashboardDialog) {
            SessionDashboardDialog(
                stats = SessionDashboardStats(
                    openTabs = orderedTabs.size,
                    ramTabs = uiState.activePoolTabIds.size,
                    savedTranscripts = uiState.savedTranscripts.size,
                    savedPrompts = savedPrompts.size,
                    compareRuns = compareHistory.size,
                    arenaVotes = arenaTotalVotes,
                    bookmarks = bookmarks.size,
                    queuedPrompts = uiState.promptQueue.size,
                    blockedTrackers = viewModel.webViewPool.totalBlockedTrackersCount()
                ),
                appLanguage = displaySettings.appLanguage,
                onOpenBookmarks = {
                    viewModel.dismissSessionDashboard()
                    viewModel.openBookmarksDialog()
                },
                onOpenLeaderboard = {
                    viewModel.dismissSessionDashboard()
                    viewModel.openArenaLeaderboard()
                },
                onOpenPromptLibrary = {
                    viewModel.dismissSessionDashboard()
                    showPromptLibrary = true
                },
                onOpenPromptQueue = {
                    viewModel.dismissSessionDashboard()
                    viewModel.openPromptQueueDialog()
                },
                onTrimRam = viewModel::trimBackgroundWebViews,
                onDismiss = viewModel::dismissSessionDashboard
            )
        }

        if (uiState.showPromptQueueDialog) {
            PromptQueueDialog(
                activeTabLabel = activeTab.customLabel,
                queuedPrompts = uiState.promptQueue,
                savedPrompts = savedPrompts,
                appLanguage = displaySettings.appLanguage,
                isRunning = uiState.isPromptQueueRunning,
                statusMessage = uiState.promptQueueStatus,
                onAddPrompt = viewModel::addPromptToQueue,
                onMoveItem = viewModel::movePromptInQueue,
                onRemoveAt = viewModel::removePromptFromQueue,
                onClear = viewModel::clearPromptQueue,
                onStartQueue = viewModel::startPromptQueue,
                onStopQueue = viewModel::stopPromptQueue,
                onDismiss = viewModel::dismissPromptQueueDialog
            )
        }

        if (uiState.showLiveOutlineDialog) {
            LiveOutlineDialog(
                tabLabel = activeTab.customLabel,
                items = uiState.liveOutlineItems,
                appLanguage = displaySettings.appLanguage,
                onJump = viewModel::jumpToLiveOutlineItem,
                onRefresh = viewModel::refreshLiveOutline,
                onDismiss = viewModel::dismissLiveOutlineDialog
            )
        }

        if (showCaptureLedger) {
            CaptureLedgerDialog(
                onDismiss = { showCaptureLedger = false },
                onCopyLog = { logText ->
                    viewModel.copyTextToClipboard("Capture route log", logText, "Copied capture route log")
                }
            )
        }

        if (uiState.showBroadcastResultsDialog) {
            uiState.latestBroadcastRun?.let { run ->
                BroadcastResultsDialog(
                    run = run,
                    appLanguage = displaySettings.appLanguage,
                    onCopy = { label, text ->
                        viewModel.copyTextToClipboard(label, text, "Copied answer from $label")
                    },
                    onExportHtml = viewModel::exportBroadcastRunAsHtml,
                    onExportJson = viewModel::exportBroadcastRunAsJson,
                    onRetrySilent = viewModel::retrySilentBroadcastTargets,
                    onSendToQuickBar = viewModel::sendAnswerToQuickBar,
                    onJumpToTab = viewModel::jumpToCompareTab,
                    onDismiss = viewModel::dismissBroadcastResultsDialog
                )
            }
        }

        ModalNavigationDrawer(
            drawerState = providerDrawerState,
            // r393: on while the sheet is open, off while it is closed.
            //
            // The reason it was off is real and still holds: the page behind this is a WebView, and a drawer that
            // opens on an edge swipe steals the page's own horizontal gestures. But the flag does not only turn the
            // swipe on and off - Material3 guards the scrim's dismiss with it too, so with it permanently false the
            // dark area beside the sheet was painted and then ignored every tap. He reported exactly that: tapping
            // the empty space did nothing, and a sheet that cannot be dismissed by tapping outside it reads as part
            // of the page rather than as something laid over it.
            //
            // While the sheet is open there is no page gesture to protect: the scrim is covering the page. So the
            // flag follows the state, the scrim dismisses on tap, and a swipe from the closed state still does not
            // reach the drawer.
            gesturesEnabled = isProviderDrawerOpen,
            drawerContent = {
                ProviderDrawerSheet(
                    model = providerDrawerModel,
                    query = providerQuery,
                    onQueryChange = viewModel::setProviderQuery,
                    filter = providerFilter,
                    onFilterChange = viewModel::setProviderFilter,
                    onOpenProvider = { providerId ->
                        viewModel.openProvider(providerId)
                        isProviderDrawerOpen = false
                    },
                    onToggleFavourite = viewModel::toggleProviderFavourite,
                    onClose = { isProviderDrawerOpen = false },
                    // r270: the surface's provider, so their card raises its border and elevation on it.
                    selectedProviderId = uiState.tabs[uiState.activeTabId]?.provider?.id
                )
            }
        ) {
            Scaffold(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding(),
                // Edge-to-edge: each bar handles its own insets; Scaffold does not add extra padding.
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = {
                    if (!uiState.isSettingsOpen) {
                        SnackbarHost(hostState = snackbarHostState)
                    }
                },
                topBar = {
                    if (!uiState.isSettingsOpen) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // Show diagnostic recording banner when recording is active
                            if (uiState.isDiagnosticRecording) {
                                DiagnosticRecordingBanner(
                                    onStop = viewModel::stopDiagnosticRecording,
                                    onDownload = viewModel::downloadDiagnosticLog,
                                    applyStatusBarInset = true
                                )
                            }

                            // r272: their bar, our menu. The provider's name is the title; the apps icon opens the
                            // active-services dialog that replaced the tab strip; the three dots hold our functions.
                            AiHubStyleAppBar(
                                providerName = shellProviderName,
                                openTabCount = orderedTabs.size,
                                isLoading = activeTab.isLoading,
                                loadingProgress = activeTab.progress,
                                accentColor = shellAccent,
                                entries = shellEntries,
                                appLanguage = displaySettings.appLanguage,
                                onMenu = { isProviderDrawerOpen = true },
                                onOpenActiveServices = { showActiveServices = true },
                                onQuickSend = viewModel::toggleQuickSendBar,
                                onQuickCompare = viewModel::openCompareDialog,
                                onAction = onShellAction
                            )
                        }
                    }
                }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                PersistentWebViewHost(
                    webViewPool = viewModel.webViewPool,
                    activeTabId = uiState.activeTabId,
                    initializedTabIds = uiState.tabs
                        .filterValues { it.isInitialized }
                        .keys,
                    splitSecondaryTabId = uiState.splitSecondaryTabId,
                    splitSecondaryLabel = uiState.splitSecondaryTabId?.let { id ->
                        uiState.tabs[id]?.customLabel
                    }.orEmpty(),
                    onSwapSplitPanes = viewModel::swapSplitViewPanes,
                    onCloseSplitPane = viewModel::toggleSplitView,
                    connectionError = activeTab.connectionError,
                    onRetryConnection = viewModel::retryActiveTabConnection,
                    onResetHome = viewModel::resetActiveTabToProviderHome,
                    modifier = Modifier.fillMaxSize()
                )

                if (uiState.findInPageOpen) {
                    FindInPageBar(
                        query = uiState.findInPageQuery,
                        activeIndex = uiState.findInPageMatchIndex,
                        totalMatches = uiState.findInPageMatchTotal,
                        onQueryChange = viewModel::updateFindInPageQuery,
                        onPrev = { viewModel.findNextInPage(false) },
                        onNext = { viewModel.findNextInPage(true) },
                        onClose = viewModel::closeFindInPage,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }

                val progressStatus = when {
                    uiState.isExtracting || uiState.isCompressing -> uiState.compressionStatusMessage
                    uiState.isInjectingHandoff -> uiState.injectionStatusMessage
                    else -> null
                }

                if (!progressStatus.isNullOrBlank()) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(top = 12.dp, start = 16.dp, end = 16.dp),
                        shape = MaterialTheme.shapes.medium,
                        tonalElevation = 4.dp,
                        shadowElevation = 2.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = if (uiState.isExtracting && uiState.extractionTurnCount > 0) {
                                    "$progressStatus (${uiState.extractionTurnCount} turns)"
                                } else {
                                    progressStatus
                                },
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.weight(1f),
                                maxLines = 2
                            )
                            if (uiState.isExtracting && uiState.extractionTurnCount > 0) {
                                TextButton(onClick = viewModel::saveNowAndExport) {
                                    Text("Stop & download chat")
                                }
                            }
                            // r364: during an endpoint read this is the Cancel the person asked for - the read has
                            // no deadline, so this button is the only thing that ends it. r365: the choice of word
                            // is CaptureControl.stopButtonLabel, so the two states are values a test asserts.
                            TextButton(onClick = viewModel::stopCurrentOperation) {
                                Text(
                                    com.multiai.browser.scraper.CaptureControl.stopButtonLabel(
                                        isExtracting = uiState.isExtracting,
                                        isManualCaptureActive = uiState.isManualCaptureActive
                                    )
                                )
                            }
                        }
                    }
                }

                // r377: after a save that lost pages, the screen the person just pressed save on says so, once, in
                // the file's own words - and can be dismissed. It is a strip, not a dialog: a capture that lost a
                // page is still a good capture. It yields to the progress strip above it and clears on the next save.
                val shortfall = captureNotice?.takeIf { it.visible }
                if (progressStatus.isNullOrBlank() && shortfall != null) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(top = 12.dp, start = 16.dp, end = 16.dp),
                        shape = MaterialTheme.shapes.medium,
                        tonalElevation = 4.dp,
                        shadowElevation = 2.dp,
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = shortfall.sentence,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = viewModel::dismissCaptureNotice) {
                                Text("Dismiss")
                            }
                        }
                    }
                }

                if (!isImeVisible) {
                    if (uiState.isManualCaptureActive) {
                    ManualCaptureHint(
                        turnCount = uiState.manualCaptureTurnCount,
                        stalled = uiState.manualCaptureStalled,
                        actionVerb = CaptureIntentRules.hintVerb(uiState.manualCaptureIntent),
                        onSave = viewModel::saveManualCapture,
                        onCancel = viewModel::cancelManualCapture,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 12.dp)
                    )
                }
                uiState.activeHandoffBanner?.let { banner ->
                        HandoffReadyBanner(
                            banner = banner,
                            autoAttachEnabled = uiState.autoAttachRawMdOnFileChooser,
                            onToggleAutoAttach = viewModel::setAutoAttachRawMd,
                            onAttachRawBackup = viewModel::attachRawMdBackupFromBanner,
                            onCopyRawPath = viewModel::copyRawTranscriptPath,
                            onShareRawFile = viewModel::shareRawTranscriptFile,
                            onReinjectBrief = viewModel::reinjectActiveHandoffBrief,
                            onDismiss = viewModel::dismissHandoffBanner,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 12.dp, vertical = 84.dp)
                        )
                    } ?: activeTab.restorableDraftText?.takeIf { it.isNotBlank() }?.let {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            shape = MaterialTheme.shapes.extraLarge,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            tonalElevation = 4.dp,
                            shadowElevation = 3.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                TextButton(onClick = viewModel::restoreUnsentDraftActiveTab) {
                                    Icon(
                                        imageVector = Icons.Rounded.Restore,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.size(6.dp))
                                    Text("Restore Unsent Draft")
                                }
                                IconButton(
                                    onClick = viewModel::dismissUnsentDraftPill,
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Dismiss unsent draft",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (uiState.quickSendBarOpen) {
                    val selectedTargets = uiState.quickSendSelectedTabIds
                    val targetOptions = orderedTabs
                        .filter { it.provider.id.isNotBlank() }
                        .map { tab ->
                            QuickSendTargetOption(
                                tabId = tab.tabId,
                                label = tab.customLabel,
                                selected = selectedTargets.isEmpty() || tab.tabId in selectedTargets
                            )
                        }
                    QuickSendBar(
                        prompt = uiState.quickSendPrompt,
                        activeLabel = activeTab.customLabel,
                        openTabCount = orderedTabs.size,
                        targetOptions = targetOptions,
                        activePersona = activePersona,
                        appLanguage = displaySettings.appLanguage,
                        isSending = uiState.isComparing || !uiState.compressionStatusMessage.isNullOrBlank(),
                        onPromptChange = viewModel::setQuickSendPrompt,
                        onSendActive = viewModel::sendQuickPromptToActiveTab,
                        onSendCompare = viewModel::openCompareWithQuickPrompt,
                        onSendBroadcastAll = viewModel::broadcastQuickPrompt,
                        onToggleTarget = viewModel::toggleQuickSendTarget,
                        onCyclePersona = viewModel::cycleSystemPersona,
                        onOpenPersonaPicker = viewModel::openPersonaPicker,
                        onOpenTemplates = { showPromptLibrary = true },
                        onClose = viewModel::toggleQuickSendBar,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .imePadding()
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            }

            // r273: the manage screen sits on top of Settings, which is where it is opened from, so closing it
            // lands back on the list rather than the browser.
            if (isProviderManageOpen && providerManageModel != null) {
                ProviderManageScreen(
                    model = providerManageModel!!,
                    onBack = viewModel::closeProviderManage,
                    onToggleEnabled = viewModel::setProviderEnabled,
                    onMove = viewModel::moveProvider,
                    onEnableAll = viewModel::enableAllProviders,
                    onResetOrder = viewModel::resetProviderOrder
                )
            }

            if (uiState.isSettingsOpen && !isProviderManageOpen) {
                SettingsScreen(
                    currentSettings = compressionSettings,
                    // r239: the picker shows what is open now; the saved id is kept even when its tab is not.
                    summarizerTabs = orderedTabs.map {
                        SummarizerTabChoice(tabId = it.tabId, title = it.customLabel, isOpen = true)
                    },
                    darkModeForWebsites = uiState.darkModeForWebsites,
                    onToggleDarkModeForWebsites = viewModel::setDarkModeForWebsites,
                    keptLightHosts = keptLightHosts.sorted(),
                    onRemoveKeptLightHost = viewModel::removeKeptLightHost,
                    onClearKeptLightHosts = viewModel::clearKeptLightSites,
                    appLanguage = displaySettings.appLanguage,
                    onChangeAppLanguage = viewModel::setAppLanguage,
                    dynamicColorEnabled = displaySettings.dynamicColorEnabled,
                    onToggleDynamicColor = viewModel::setDynamicColorEnabled,
                    privacyHideRecentsEnabled = displaySettings.privacyHideRecentsEnabled,
                    onTogglePrivacyHideRecents = viewModel::setPrivacyHideRecentsEnabled,
                    privacyScreenLockEnabled = displaySettings.privacyScreenLockEnabled,
                    onTogglePrivacyScreenLock = viewModel::setPrivacyScreenLockEnabled,
                    googleUaSpoofEnabled = uiState.googleUaSpoofEnabled,
                    onToggleGoogleUaSpoof = viewModel::setGoogleUaSpoofEnabled,
                    autoScrollCaptureEnabled = uiState.autoScrollCaptureEnabled,
                    onToggleAutoScrollCapture = viewModel::setAutoScrollCaptureEnabled,
                    siteScripts = viewModel.siteScripts.collectAsState().value,
                    onChangeSiteScripts = viewModel::saveSiteScripts,
                    savedPrompts = viewModel.savedPrompts.collectAsState().value,
                    onChangeSavedPrompts = viewModel::saveSavedPrompts,
                    onInsertPrompt = viewModel::insertSavedPrompt,
                    shareEnabled = shareEnabled,
                    onSetSharingEnabled = viewModel::setSharingEnabled,
                    catalogueStatus = viewModel.catalogueStatus.collectAsState().value,
                    catalogueUrl = viewModel.catalogueUrl.collectAsState().value,
                    onChangeCatalogueUrl = viewModel::setCatalogueUrl,
                    onRefreshCatalogue = viewModel::refreshRemoteCatalogue,
                    onClearCatalogue = viewModel::clearRemoteCatalogue,
                    scraperProfilesJson = initialScraperJson,
                    scraperConfigWarning = scraperConfigWarning,
                    onSaveScraperProfilesJson = viewModel::saveScraperProfilesJson,
                    onResetScraperProfilesToDefaults = viewModel::resetScraperProfilesToDefaults,
                    userAgentExceptionsJson = initialUserAgentExceptionsJson,
                    onSaveUserAgentExceptionsJson = viewModel::saveUserAgentExceptionsJson,
                    onResetUserAgentExceptionsToDefaults = viewModel::resetUserAgentExceptionsToDefaults,
                    onSaveSettings = viewModel::saveCompressionSettings,
                    onResetDefaults = viewModel::resetCompressionSettings,
                    onNavigateBack = viewModel::closeSettings,
                    onOpenProviderManage = viewModel::openProviderManage,
                    webTextZoomPercent = displaySettings.textZoomPercent,
                    onChangeWebTextZoom = viewModel::setWebTextZoom,
                    maxKeepAliveWebViews = displaySettings.maxActiveWebViews,
                    onChangeMaxKeepAlive = viewModel::setMaxKeepAliveWebViews,
                    onClearAllCache = viewModel::clearAllSiteData,
                    onBuildSettingsBackup = viewModel::settingsBackupText,
                    onRestoreSettingsBackup = viewModel::restoreSettingsBackup,
                    onBuildWorkspaceJsonBackup = viewModel::buildWorkspaceJsonBackup,
                    onRestoreWorkspaceJsonBackup = viewModel::restoreWorkspaceJsonBackup,
                    isDiagnosticRecording = uiState.isDiagnosticRecording,
                    onStartDiagnosticRecording = viewModel::startDiagnosticRecording,
                    onStopDiagnosticRecording = viewModel::stopDiagnosticRecording,
                    onDownloadDiagnosticLog = viewModel::downloadDiagnosticLog,
                    onClearDiagnosticLog = viewModel::clearDiagnosticLog,
                    onTestConnection = viewModel::testCompressionConnection,
                    onFetchModels = viewModel::fetchSupportedModels,
                    mcpStatusMessage = uiState.mcpStatusMessage,
                    mcpToolNames = uiState.mcpToolNames,
                    onConnectMcp = viewModel::connectMcpServer,
                    onDisconnectMcp = viewModel::disconnectMcpServer,
                    mcpMarketEntries = uiState.mcpMarketEntries,
                    mcpMarketCatalogUrl = uiState.mcpMarketCatalogUrl,
                    mcpMarketStatus = uiState.mcpMarketStatus,
                    onLoadMcpMarket = viewModel::loadMcpMarket,
                    onInstallMcpMarket = viewModel::installMcpMarketEntry,
                    memories = uiState.memories,
                    memoryStatus = uiState.memoryStatus,
                    onRememberMemory = viewModel::rememberMemory,
                    onForgetMemory = viewModel::forgetMemory,
                    onForgetAllMemories = viewModel::forgetAllMemories,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .imePadding()
                ) {
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
            }
            }
        }
    }

    if (uiState.showAddAccountDialog) {
        AddAccountSlotDialog(
            existingTabs = orderedTabs,
            providers = viewModel.providerEntries,
            // r390: the device truth, asked before the person types a label rather than after the tab fails to be
            // separate. The view model refuses the slot either way; this is what makes the refusal visible up
            // front instead of a sentence that arrives after the work.
            isolationAvailable = viewModel.webViewPool.accountProfiles.isRealIsolationAvailable,
            onCreateSlot = viewModel::addAccountSlot,
            onDismiss = viewModel::dismissAddAccountDialog
        )
    }

    if (uiState.showSecondOpinionDialog) {
        SecondOpinionDialog(
            tabs = orderedTabs,
            sourceTabId = uiState.secondOpinionSourceTabId,
            targetTabId = uiState.secondOpinionTargetTabId,
            onSelectTarget = viewModel::selectSecondOpinionTarget,
            onSend = viewModel::submitSecondOpinion,
            onDismiss = viewModel::dismissSecondOpinionDialog
        )
    }

    if (uiState.showShareDialog) {
        uiState.shareDocument?.let { document ->
            ShareDialog(
                document = document,
                destination = com.multiai.browser.data.share.ShareDestination.NONE,
                confirmSentence = com.multiai.browser.data.share.ShareRules.confirmSentence(
                    document,
                    com.multiai.browser.data.share.ShareDestination.NONE
                ),
                onConfirm = viewModel::confirmShare,
                onDismiss = viewModel::dismissShareDialog
            )
        }
    }

    if (uiState.showCompareDialog) {
        CompareDialog(
            providers = viewModel.providerEntries.map { entry -> entry.id to entry.label },
            openProviderIds = orderedTabs.map { it.provider.id },
            savedPrompts = savedPrompts,
            compareHistory = compareHistory,
            activePersona = activePersona,
            appLanguage = displaySettings.appLanguage,
            blindMode = uiState.compareBlindMode,
            votedOutcome = uiState.compareVotedOutcome,
            prompt = uiState.comparePrompt,
            leftProviderId = uiState.compareLeftProviderId,
            rightProviderId = uiState.compareRightProviderId,
            startFresh = uiState.compareStartFresh,
            session = uiState.compareSession,
            isComparing = uiState.isComparing,
            onPromptChange = viewModel::setComparePrompt,
            onSelectLeft = { providerId -> viewModel.selectCompareProvider(true, providerId) },
            onSelectRight = { providerId -> viewModel.selectCompareProvider(false, providerId) },
            onToggleStartFresh = viewModel::setCompareStartFresh,
            onToggleBlindMode = viewModel::setCompareBlindMode,
            onSwapSides = viewModel::swapCompareProviders,
            onCyclePersona = viewModel::cycleSystemPersona,
            onOpenPersonaPicker = viewModel::openPersonaPicker,
            onCopyAnswer = { label, text ->
                viewModel.copyTextToClipboard(label, text, "Copied answer from $label")
            },
            onJumpToTab = viewModel::jumpToCompareTab,
            onAskJudge = viewModel::askJudgeOnComparison,
            onVoteOutcome = viewModel::voteCompareOutcome,
            onOpenLeaderboard = viewModel::openArenaLeaderboard,
            onExportHtml = viewModel::exportComparisonAsHtml,
            onExportJson = viewModel::exportComparisonAsJson,
            onRestoreHistory = viewModel::restoreCompareFromHistory,
            onClearHistory = viewModel::clearCompareHistory,
            aftercare = com.multiai.browser.data.compare.CompareRules.aftercareSentence(
                com.multiai.browser.data.compare.CompareRules.tabPlan(
                    leftProviderId = uiState.compareLeftProviderId.orEmpty(),
                    rightProviderId = uiState.compareRightProviderId.orEmpty(),
                    openTabs = uiState.tabs.mapValues { (_, tab) -> tab.provider.id }
                )
            ),
            onStart = viewModel::startComparison,
            onSaveDocument = viewModel::saveComparisonDocument,
            onDismiss = viewModel::dismissCompareDialog
        )
    }

    if (uiState.showNewTopicDialog) {
        NewTopicWorkspaceDialog(
            existingTopicsCount = uiState.topics.size,
            availableTabs = orderedTabs,
            defaultSlotId = uiState.activeTabId,
            onCreateTopic = viewModel::createTopic,
            onDismiss = viewModel::dismissNewTopicDialog
        )
    }

    uiState.quotaAlert?.let { alert ->
        QuotaTransferBottomSheet(
            alert = alert,
            onContinueSameProvider = {
                viewModel.continueInNextSameProviderAccountOrPicker(alert.tabId)
            },
            onExtractAndTransferNow = viewModel::extractAndTransferFromQuotaAlert,
            onDismiss = viewModel::dismissQuotaAlert
        )
    }

    uiState.longChatAlert?.let { alert ->
        LongChatThresholdBottomSheet(
            alert = alert,
            onContinueSameProvider = {
                viewModel.continueInNextSameProviderAccountOrPicker(alert.tabId)
            },
            onSummarizeOnly = viewModel::summarizeFromLongChatAlert,
            onExtractAndTransfer = viewModel::extractAndTransferFromLongChatAlert,
            onDismiss = viewModel::dismissLongChatAlert
        )
    }

    mergeOffer?.let { (newer, earlier) ->
        val whenText = java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.US)
            .format(java.util.Date(earlier.createdAtEpochMs))
        AlertDialog(
            onDismissRequest = { mergeOffer = null },
            title = { Text("Join this capture with the earlier one?") },
            text = {
                Text(
                    "You saved a capture of " + newer.providerLabel + ", and there is an earlier one from " +
                        whenText + " with " + earlier.messageCount + " turns. Joining keeps every turn once, " +
                        "in the order the two files agree on. Both files stay as they are."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.mergeSavedTranscripts(newer, earlier)
                    mergeOffer = null
                }) { Text("Join them") }
            },
            dismissButton = {
                TextButton(onClick = { mergeOffer = null }) { Text("Keep separate") }
            }
        )
    }

    if (uiState.showSavedBriefsArchive) {
        SavedBriefsArchiveDialog(
            transcripts = uiState.savedTranscripts,
            transcriptsDirectory = transcriptsDirectory,
            topics = uiState.topics,
            onReinject = viewModel::reinjectSavedTranscriptIntoActiveTab,
            onCopyBrief = viewModel::copySavedBrief,
            onCopyText = { label, text -> viewModel.copyTextToClipboard(label, text) },
            onExportOrShare = viewModel::exportOrShareSavedTranscript,
            onExportPdf = viewModel::exportSavedTranscriptAsPdf,
            onExportImage = viewModel::exportSavedTranscriptAsImage,
            onExportHtml = viewModel::exportSavedTranscriptAsHtml,
            onExportJson = viewModel::exportSavedTranscriptAsJson,
            onMerge = viewModel::mergeSavedTranscripts,
            onDelete = viewModel::deleteSavedConversation,
            onDeleteSelected = viewModel::deleteSavedConversations,
            onExportSelected = viewModel::exportSavedTranscripts,
            onDismiss = viewModel::dismissSavedBriefsArchive
        )
    }

    uiState.quickSummaryDialog?.let { summaryDialog ->
        QuickSummaryDialog(
            state = summaryDialog,
            onCopySummary = viewModel::copyQuickSummaryToClipboard,
            onTransferToTarget = viewModel::transferFromQuickSummary,
            onDismiss = viewModel::dismissQuickSummaryDialog
        )
    }

    // R04b: the approval sheet. It names the provider and the tab, because the same provider can be open in
    // two tabs, and it shows the call exactly as the model made it. Nothing runs until Allow is pressed.
    uiState.pendingToolApproval?.let { pending ->
        AlertDialog(
            onDismissRequest = viewModel::denyPendingToolCall,
            title = { Text("A tool call is waiting") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Provider: " + pending.providerLabel.ifBlank { pending.providerBaseUrl })
                    Text("Tab: " + pending.tabLabel.ifBlank { "unknown" })
                    Text(
                        ToolCallSummary.describe(
                            ToolCall(
                                id = pending.toolCallId,
                                name = pending.toolName,
                                argumentsJson = pending.argumentsJson
                            )
                        )
                    )
                    Text(
                        pending.argumentsJson,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "This tool only reads the address and title of the page in that tab. " +
                            "Nothing is clicked, typed, navigated or downloaded."
                    )
                }
            },
            confirmButton = {
                Button(onClick = viewModel::approvePendingToolCall) {
                    Text("Allow once")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = viewModel::denyPendingToolCall) {
                    Text("Deny")
                }
            }
        )
    }

    if (uiState.showGoogleSignOutConfirm) {
        AlertDialog(
            onDismissRequest = viewModel::dismissSignOutOfGoogle,
            title = { Text("Sign out of Google?") },
            text = {
                Text(
                    "This removes the Google account session from every tab, including Gemini and " +
                        "AI Studio, and from any provider you signed into with Google. Other " +
                        "accounts stay signed in. To clear one tab only, use Clear Site Data " +
                        "for This Tab."
                )
            },
            confirmButton = {
                Button(onClick = viewModel::confirmSignOutOfGoogle) {
                    Text("Sign out")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissSignOutOfGoogle) {
                    Text("Cancel")
                }
            }
        )
    }

    uiState.summarizationError?.let { err ->
        AlertDialog(
            onDismissRequest = viewModel::dismissSummarizationError,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = { Text(err.title) },
            text = { Text(err.message) },
            confirmButton = {
                if (err.canOpenSettings) {
                    Button(
                        onClick = {
                            viewModel.dismissSummarizationError()
                            viewModel.openSettings()
                        }
                    ) {
                        Text("Open Settings")
                    }
                } else {
                    Button(onClick = viewModel::dismissSummarizationError) {
                        Text("OK")
                    }
                }

            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissSummarizationError) {
                    Text("Dismiss")
                }
            }
        )
    }

    if (uiState.showTargetPicker) {
        uiState.latestHandoffReady?.let { handoff ->
            TargetAiTransferBottomSheet(
                handoff = handoff,
                availableTabs = orderedTabs.filter { it.tabId != handoff.sourceTabId },
                nowEpochMs = nowEpochMs,
                onSelectTarget = viewModel::transferHandoffToTarget,
                onDownloadMarkdown = { viewModel.downloadHandoffMarkdown(handoff) },
                onAddAccountInstead = {
                    viewModel.dismissTargetPicker()
                    viewModel.openAddAccountDialog()
                },
                onDismiss = viewModel::dismissTargetPicker
            )
        }
    }

    // r295: the bulk export asks which saved chats to include before it writes anything.
    uiState.bulkExportSelection?.let { selection ->
        BulkExportSelectionSheet(
            selection = selection,
            onToggle = viewModel::toggleBulkExportRow,
            onToggleAll = viewModel::toggleAllBulkExportRows,
            onExport = viewModel::confirmBulkExport,
            onDismiss = viewModel::dismissBulkExportSelection
        )
    }

    // r292: the handoff shows the probe's own verdict before it types. It warns and never blocks: the
    // confirm button hands the brief over whatever the verdict said.
    uiState.handoffFitWarning?.let { warning ->
        AlertDialog(
            onDismissRequest = viewModel::dismissHandoffTransferWarning,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null
                )
            },
            title = { Text("Hand over this brief?") },
            text = { Text(warning.gate.verdict.sentence) },
            confirmButton = {
                Button(onClick = viewModel::confirmHandoffTransfer) {
                    Text("Hand over")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissHandoffTransferWarning) {
                    Text("Cancel")
                }
            }
        )
    }

    if (uiState.hasPendingFileChooserPrompt) {
        val banner = uiState.activeHandoffBanner
        AlertDialog(
            onDismissRequest = {
                viewModel.resolvePendingFileChooser(PendingFileChooserAction.CANCEL)
            },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.AttachFile,
                    contentDescription = null
                )
            },
            title = { Text("Attach Raw Transcript (.md)?") },
            text = {
                Text(
                    text = if (banner != null) {
                        "Supply ${banner.rawFileName} via FileProvider directly to this AI upload field, or browse device files."
                    } else {
                        "Choose a file from device storage."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.resolvePendingFileChooser(PendingFileChooserAction.ATTACH_RAW_MD)
                    }
                ) {
                    Text("Attach Raw Transcript (.md)")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            viewModel.resolvePendingFileChooser(PendingFileChooserAction.CANCEL)
                        }
                    ) {
                        Text("Cancel")
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.resolvePendingFileChooser(PendingFileChooserAction.CHOOSE_OTHER_FILE)
                        }
                    ) {
                        Text("Browse Files")
                    }
                }
            }
        )
    }

    popupWebView?.let { popup ->
        OAuthPopupDialog(
            popupWebView = popup,
            onDismiss = viewModel::dismissPopupWebView
        )
    }
}

@Composable
private fun AddAccountSlotDialog(
    existingTabs: List<TabUiState>,
    providers: List<ProviderEntry>,
    /**
     * r390: whether this device's WebView can keep two accounts apart. When it cannot, the dialog says so and
     * refuses, because a second tab on the shared cookie jar is the same account twice.
     */
    isolationAvailable: Boolean = true,
    onCreateSlot: (ProviderEntry, String) -> Unit,
    onDismiss: () -> Unit
) {
    // r261: the chips are the catalog, so all twenty-four providers are offered here rather than the twenty-one
    // the enum carried. It still opens on Claude, which is the chip this dialog has always started on.
    var selectedProvider by remember(providers) {
        mutableStateOf(providers.firstOrNull { it.id == "claude" } ?: providers.firstOrNull())
    }
    val provider = selectedProvider
    val suggestedNumber = provider?.let { chosen -> existingTabs.count { it.provider == chosen } + 1 } ?: 1
    var customLabel by remember(provider) {
        mutableStateOf(provider?.let { "${it.label} #$suggestedNumber" } ?: "")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text("Add Isolated Account Tab") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // r390: the promise is only made where the device can keep it. The same sentence the view model
                // refuses with is printed here, before the person types a label, instead of after.
                Text(
                    text = if (isolationAvailable) {
                        "Each account tab gets its own WebView profile: separate cookies, " +
                            "storage and cache. Two accounts on the same provider stay signed in " +
                            "at the same time."
                    } else {
                        "This device's WebView cannot keep separate accounts, so a second tab would share the " +
                            "first one's cookies and be the same account twice. Update Android System WebView " +
                            "and try again."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isolationAvailable) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    }
                )

                if (provider == null) {
                    Text(
                        text = "This build has no provider list, so there is nothing to add.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    // Wraps, and since r262 scrolls: the catalog is 32 providers now, and 32 chips wrapped
                    // inside an AlertDialog ran past the bottom of the screen. The chips scroll in their own box
                    // so the label field and the two buttons stay where they are.
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            providers.forEach { candidate ->
                                FilterChip(
                                    selected = provider == candidate,
                                    onClick = { selectedProvider = candidate },
                                    label = { Text(candidate.label) }
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = customLabel,
                        onValueChange = { customLabel = it },
                        label = { Text("Account Label") },
                        placeholder = { Text("${provider.label} #$suggestedNumber (Work)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { provider?.let { onCreateSlot(it, customLabel) } },
                enabled = provider != null && isolationAvailable
            ) {
                Text("Add Account Tab")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun NewTopicWorkspaceDialog(
    existingTopicsCount: Int,
    availableTabs: List<TabUiState>,
    defaultSlotId: String,
    onCreateTopic: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    val suggestedTitle = "Topic ${('A' + existingTopicsCount)}"
    var topicTitle by remember { mutableStateOf(suggestedTitle) }
    var selectedSlotId by remember { mutableStateOf(defaultSlotId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text("New Topic Workspace") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Topics track their own active account slot, chat URL, hop count, and latest handoff brief independently of tabs.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = topicTitle,
                    onValueChange = { topicTitle = it },
                    label = { Text("Topic Title") },
                    placeholder = { Text(suggestedTitle) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "Initial Account Slot",
                    style = MaterialTheme.typography.labelMedium
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    availableTabs.forEach { tab ->
                        FilterChip(
                            selected = selectedSlotId == tab.tabId,
                            onClick = { selectedSlotId = tab.tabId },
                            label = { Text(tab.customLabel, maxLines = 1) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onCreateTopic(topicTitle, selectedSlotId) }) {
                Text("Create Topic")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TargetAiTransferBottomSheet(
    handoff: HandoffReadyEvent,
    availableTabs: List<TabUiState>,
    nowEpochMs: Long,
    onSelectTarget: (String, Boolean, Boolean) -> Unit,
    onDownloadMarkdown: () -> Unit,
    onAddAccountInstead: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var startFreshChat by remember { mutableStateOf(true) }
    val hasStrictQuotaTarget = remember(availableTabs) {
        availableTabs.any { it.provider.strictQuota }
    }
    var attachRawMd by remember(handoff.transcriptId, hasStrictQuotaTarget) {
        mutableStateOf(
            HandoffInjector.shouldDefaultAttachRawMd(
                rawTranscriptCharCount = handoff.rawTranscriptCharCount,
                isStrictQuotaTarget = hasStrictQuotaTarget
            )
        )
    }
    var showBriefPreview by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.SwapHoriz,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Transfer to Target AI · Hop #${handoff.hopNumber}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Text(
                text = "Compressed ${handoff.sourceProviderLabel} (${handoff.chunkCount} chunk(s), ${handoff.rawTranscriptCharCount} raw chars, Chain ${handoff.chainId}). Select any other account slot to inject the Self-Sufficient State Snapshot.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Start fresh chat URL on target account",
                    style = MaterialTheme.typography.bodyMedium
                )
                Switch(
                    checked = startFreshChat,
                    onCheckedChange = { startFreshChat = it }
                )
            }

            Surface(
                shape = MaterialTheme.shapes.small,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Attach Raw .md File (Uses More Quota)",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = attachRawMd,
                            onCheckedChange = { attachRawMd = it }
                        )
                    }
                    Text(
                        text = when {
                            handoff.rawTranscriptCharCount >= HandoffInjector.RAW_MD_AUTO_SUGGEST_CHAR_LIMIT ->
                                "Brief-Only Mode recommended (~10% tokens). Raw .md is ${handoff.rawTranscriptCharCount} chars (>=12,000) and stays saved in Room DB."
                            hasStrictQuotaTarget ->
                                "Defaults OFF (Brief-Only Mode) for strict-quota targets like Claude. Auto-suggests ON only under 12,000 chars for standard-quota targets."
                            else ->
                                "Auto-suggested ON because raw .md is under 12,000 chars (${handoff.rawTranscriptCharCount} chars)."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            OutlinedButton(
                onClick = { showBriefPreview = !showBriefPreview },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (showBriefPreview) "Hide Compressed Brief" else "Preview Compressed Brief")
            }

            if (showBriefPreview) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    tonalElevation = 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                ) {
                    Text(
                        text = handoff.handoffBriefContent,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace
                        ),
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)
                    )
                }
            }

            HorizontalDivider()

            availableTabs.forEach { targetTab ->
                val cooldown = formatCooldownRemaining(targetTab.cooldownUntilEpochMs, nowEpochMs)
                Button(
                    onClick = {
                        onSelectTarget(targetTab.tabId, startFreshChat, attachRawMd)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val baseText = if (attachRawMd) {
                        "Inject Brief + Raw .md into ${targetTab.customLabel}"
                    } else {
                        "Inject Brief-Only into ${targetTab.customLabel}"
                    }
                    Text(
                        text = if (cooldown != null) "$baseText (Cooldown $cooldown)" else baseText
                    )
                }
            }

            OutlinedButton(
                onClick = onDownloadMarkdown,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Rounded.Description,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.size(6.dp))
                Text("Download Markdown (.md)")
            }

            OutlinedButton(
                onClick = onAddAccountInstead,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.size(6.dp))
                Text("Add New Account Slot")
            }
        }
    }
}

@Composable
private fun HandoffReadyBanner(
    banner: ActiveHandoffBannerState,
    autoAttachEnabled: Boolean,
    onToggleAutoAttach: (Boolean) -> Unit,
    onAttachRawBackup: () -> Unit,
    onCopyRawPath: () -> Unit,
    onShareRawFile: () -> Unit,
    onReinjectBrief: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 6.dp,
        shadowElevation = 4.dp
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "Handoff Ready · ${banner.targetProviderLabel} (Hop #${banner.event.hopNumber + 1} armed)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (banner.attachRawMdMode) {
                                "Attach ${banner.rawFileName} before sending"
                            } else {
                                "Brief-Only Mode (~10% tokens) · ${banner.rawFileName} saved in Room DB"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss handoff banner"
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Auto-attach raw .md on file picker",
                    style = MaterialTheme.typography.labelMedium
                )
                Switch(
                    checked = autoAttachEnabled,
                    onCheckedChange = onToggleAutoAttach
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onCopyRawPath,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.size(4.dp))
                    Text("Copy Raw .md Path", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onShareRawFile,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.size(4.dp))
                    Text("Share .md File", maxLines = 1)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onAttachRawBackup,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AttachFile,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.size(4.dp))
                    Text("Attach Raw .md Backup", maxLines = 1)
                }
                Button(
                    onClick = onReinjectBrief,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.size(4.dp))
                    Text("Re-inject Brief", maxLines = 1)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuotaTransferBottomSheet(
    alert: QuotaAlertState,
    onContinueSameProvider: () -> Unit,
    onExtractAndTransferNow: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val baseProvider = alert.providerLabel.substringBefore(" #").trim().ifBlank { alert.providerId }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
                Text(
                    text = "Rate Limit Detected",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Text(
                text = "Quota limit reached on ${alert.providerLabel}. Extract, compress, and continue on another account?",
                style = MaterialTheme.typography.bodyLarge
            )

            Text(
                text = "Detected trigger: ${alert.reason}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Button(
                onClick = onContinueSameProvider,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Continue in Next $baseProvider Account")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Dismiss")
                }
                OutlinedButton(
                    onClick = onExtractAndTransferNow,
                    modifier = Modifier.weight(1.4f)
                ) {
                    Text("Choose Another AI")
                }
            }
        }
    }
}

@Composable
private fun QuickSummaryDialog(
    state: QuickSummaryDialogState,
    onCopySummary: () -> Unit,
    onTransferToTarget: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Summarize,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = "Quick Summary · ${state.providerLabel}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Saved 5-section Zero-Information-Loss summary (${state.chunkCount} chunk(s), Hop #${state.hopNumber}) to Room DB.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    shape = MaterialTheme.shapes.small,
                    tonalElevation = 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                ) {
                    Text(
                        text = state.summaryText,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace
                        ),
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)
                    )
                }
                Button(
                    onClick = onTransferToTarget,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SwapHoriz,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Transfer to another provider")
                }
            }
        },
        confirmButton = {
            Button(onClick = onCopySummary) {
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.size(6.dp))
                Text("Copy Summary")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LongChatThresholdBottomSheet(
    alert: LongChatThresholdAlertState,
    onContinueSameProvider: () -> Unit,
    onSummarizeOnly: () -> Unit,
    onExtractAndTransfer: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val baseProvider = alert.providerLabel.substringBefore(" #").trim().ifBlank { alert.providerId }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Summarize,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Long Chat Threshold Reached",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Text(
                text = "Scraped ${alert.charCount} characters on ${alert.providerLabel} (threshold: ${alert.thresholdChars}). Summarize or compress this conversation before hitting a web quota limit?",
                style = MaterialTheme.typography.bodyMedium
            )

            Button(
                onClick = onContinueSameProvider,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Continue in Next $baseProvider Account")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onSummarizeOnly,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Summarize Chat Only", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onExtractAndTransfer,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Choose Another AI", maxLines = 1)
                }
            }

            TextButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text("Dismiss")
            }
        }
    }
}

@Composable
private fun SavedBriefsArchiveDialog(
    transcripts: List<com.multiai.browser.data.local.ChatTranscriptEntity>,
    /** r380: the folder the library index describes, so a search can skip the files that cannot hold the words. */
    transcriptsDirectory: File,
    topics: List<com.multiai.browser.model.TopicWorkspaceUiState>,
    onReinject: (com.multiai.browser.data.local.ChatTranscriptEntity) -> Unit,
    onCopyBrief: (com.multiai.browser.data.local.ChatTranscriptEntity) -> Unit,
    onCopyText: (String, String) -> Unit,
    onExportOrShare: (com.multiai.browser.data.local.ChatTranscriptEntity) -> Unit,
    onExportPdf: (com.multiai.browser.data.local.ChatTranscriptEntity) -> Unit,
    onExportImage: (com.multiai.browser.data.local.ChatTranscriptEntity) -> Unit,
    onExportHtml: (com.multiai.browser.data.local.ChatTranscriptEntity) -> Unit,
    onExportJson: (com.multiai.browser.data.local.ChatTranscriptEntity) -> Unit,
    onMerge: (com.multiai.browser.data.local.ChatTranscriptEntity, com.multiai.browser.data.local.ChatTranscriptEntity) -> Unit,
    onDelete: (com.multiai.browser.data.local.ChatTranscriptEntity) -> Unit,
    onDeleteSelected: (List<com.multiai.browser.data.local.ChatTranscriptEntity>) -> Unit,
    onExportSelected: (List<com.multiai.browser.data.local.ChatTranscriptEntity>) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedTopicFilter by remember { mutableStateOf<String?>("ALL") }
    var readingTarget by remember {
        mutableStateOf<com.multiai.browser.data.local.ChatTranscriptEntity?>(null)
    }
    // r308: which conversation the confirmation is about. A delete here removes the row and its attachment
    // record and cannot be undone from the app, so it is asked once, by name and date.
    var deleteTarget by remember {
        mutableStateOf<com.multiai.browser.data.local.ChatTranscriptEntity?>(null)
    }
    var mergeSource by remember {
        mutableStateOf<com.multiai.browser.data.local.ChatTranscriptEntity?>(null)
    }
    val filteredTranscripts = remember(transcripts, topics, selectedTopicFilter) {
        if (selectedTopicFilter == null || selectedTopicFilter == "ALL") {
            transcripts
        } else {
            val selectedTopic = topics.firstOrNull { it.topicId == selectedTopicFilter }
            val chainId = selectedTopic?.activeChainId
            if (chainId.isNullOrBlank()) emptyList() else transcripts.filter { it.chainId == chainId }
        }
    }
    // r342: one query over the saved library, matched against the row's title and its transcript body. The body
    // lives in a file, so it is read here - off the main thread, and only for rows the title and preview did not
    // already match.
    var searchQuery by remember { mutableStateOf("") }
    var matchedIds by remember { mutableStateOf<List<Long>?>(null) }
    // r343: the selection is a set of row ids, so a search never changes what is selected - only what is on screen.
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var deleteSelectionTarget by remember {
        mutableStateOf<List<com.multiai.browser.data.local.ChatTranscriptEntity>?>(null)
    }
    // r381: the index is read twice in this dialog - once when it opens, for the rows' own sentences, and once per
    // search, for the sketches. One lock, so the two reads never overlap: a second read reuses the index the first just
    // wrote instead of reindexing the same files beside it.
    val libraryIndexLock = remember { Mutex() }
    LaunchedEffect(searchQuery, filteredTranscripts) {
        val needle = searchQuery.trim()
        if (needle.isEmpty()) {
            matchedIds = null
            return@LaunchedEffect
        }
        // r380: one search per pause in typing, not one per key. Without this every character typed started its own
        // full pass over the library, and a pass over the files cannot be interrupted once it has begun.
        delay(250L)
        matchedIds = withContext(Dispatchers.IO) {
            libraryIndexLock.withLock {
                // r380: the index is read for this search rather than cached for the dialog, so a capture added or
                // changed since the last search is never skipped on an old sketch. It is one file of sketches, not the
                // transcripts.
                val sketches = TranscriptSearch.sketchesOf(
                    com.multiai.browser.data.export.TranscriptLibrary.load(transcriptsDirectory)
                )
                val directIds = TranscriptSearch.filter(
                    entities = filteredTranscripts,
                    query = needle,
                    textOf = { entry -> runCatching { File(entry.transcriptFilePath).readText() }.getOrNull() },
                    mayHold = TranscriptSearch.mayHold(sketches, needle)
                ).map { it.id }.toSet()
                val normalizedIds = filteredTranscripts
                    .filter { entry ->
                        entry.id !in directIds && (
                            ArabicTextNormalizer.containsNormalized(entry.pageTitle, needle) ||
                                ArabicTextNormalizer.containsNormalized(entry.previewText, needle) ||
                                ArabicTextNormalizer.containsNormalized(
                                    runCatching { File(entry.transcriptFilePath).readText() }.getOrDefault(""),
                                    needle
                                )
                            )
                    }
                    .map { it.id }
                (directIds + normalizedIds).toList()
            }
        }
    }
    // r381: what each row's own file says about being short, read once when the archive opens. The rows draw from the
    // database while this runs, so the first screen does not wait for the library: 300 captures is one index read off
    // the main thread, and only the short ones contribute a sentence. The search still loads its own index, under the
    // same lock, so a capture changed since this read is never skipped on an old sketch.
    var shortfalls by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(transcriptsDirectory) {
        shortfalls = withContext(Dispatchers.IO) {
            libraryIndexLock.withLock {
                val index = com.multiai.browser.data.export.TranscriptLibrary.load(transcriptsDirectory)
                index.captures.mapNotNull { capture ->
                    com.multiai.browser.data.export.TranscriptLibrary.shortfall(capture)
                        ?.let { sentence -> capture.path to sentence }
                }.toMap()
            }
        }
    }
    val visibleTranscripts = matchedIds
        ?.let { ids -> filteredTranscripts.filter { it.id in ids } }
        ?: filteredTranscripts
    val formatter = remember {
        java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.getDefault())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Description,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text("Saved Briefs & History (${visibleTranscripts.size})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedTopicFilter == "ALL",
                        onClick = { selectedTopicFilter = "ALL" },
                        label = { Text("All Topics") }
                    )
                    topics.forEach { topic ->
                        FilterChip(
                            selected = selectedTopicFilter == topic.topicId,
                            onClick = { selectedTopicFilter = topic.topicId },
                            label = { Text(topic.title, maxLines = 1) }
                        )
                    }
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Search saved chats") },
                    placeholder = { Text("Title or any word in the transcript") },
                    singleLine = true,
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                if (visibleTranscripts.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val visibleIds = visibleTranscripts.map { it.id }
                        val allVisible = TranscriptSelection.allVisibleSelected(selectedIds, visibleIds)
                        Checkbox(
                            checked = allVisible,
                            onCheckedChange = {
                                selectedIds = if (allVisible) {
                                    selectedIds - visibleIds.toSet()
                                } else {
                                    TranscriptSelection.selectAll(selectedIds, visibleIds)
                                }
                            }
                        )
                        Text(
                            text = if (selectedIds.isEmpty()) {
                                "Select all"
                            } else {
                                "${selectedIds.size} selected"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        val selectedRows = TranscriptSelection.selectedRows(transcripts, selectedIds)
                        OutlinedButton(
                            onClick = { onExportSelected(selectedRows) },
                            enabled = selectedRows.isNotEmpty()
                        ) {
                            Text("Export", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { deleteSelectionTarget = selectedRows },
                            enabled = selectedRows.isNotEmpty()
                        ) {
                            Text("Delete", maxLines = 1)
                        }
                    }
                }

                if (visibleTranscripts.isEmpty()) {
                    Text(
                        // r342: an empty search is not an empty library, and saying so is the difference
                        // between "nothing matched" and "your chats are gone".
                        text = TranscriptSearch.emptyMessage(transcripts.size, searchQuery),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    // r381: a lazy list, so a row off screen is never composed. Before this the archive built every
                    // row's surface, checkbox and buttons, and rendered every preview, before the dialog could be
                    // read - 300 saved conversations meant 300 of those on the main thread.
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(visibleTranscripts, key = { it.id }) { entry ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                tonalElevation = 2.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    // r381: this row's own text, built for this row alone and only while it is on
                                    // screen. The shortfall sentence is the file's, read once for the whole list.
                                    val row = ArchiveRow.of(
                                        entity = entry,
                                        shortfall = shortfalls[entry.transcriptFilePath],
                                        formatTime = { ms -> formatter.format(java.util.Date(ms)) }
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = entry.id in selectedIds,
                                            onCheckedChange = {
                                                selectedIds = TranscriptSelection.toggle(selectedIds, entry.id)
                                            }
                                        )
                                        Text(
                                            text = row.title,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Text(
                                        text = row.meta,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    // r303: the row shows the reading, not the raw TeX. The stored previewText is
                                    // untouched; the conversion happens in ArchiveRow.of, for this row only.
                                    if (row.previewLine.isNotBlank()) {
                                        Text(
                                            text = row.previewLine,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 2
                                        )
                                    }
                                    // r381: what this capture's own file says about being short - a page it could not
                                    // read, or a header that claims more turns than the file holds. In its own words,
                                    // so the row cannot disagree with the library or the capture screen.
                                    val shortfall = row.shortfall
                                    if (shortfall != null) {
                                        Text(
                                            text = shortfall,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Button(
                                            onClick = { onReinject(entry) },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Re-inject", maxLines = 1)
                                        }
                                        OutlinedButton(
                                            onClick = { readingTarget = entry },
                                            enabled = entry.transcriptFilePath.isNotBlank(),
                                            modifier = Modifier.weight(0.8f)
                                        ) {
                                            Text("Read", maxLines = 1)
                                        }
                                        OutlinedButton(
                                            onClick = { onCopyBrief(entry) },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Copy Brief", maxLines = 1)
                                        }
                                    }
                                    // r346: the two exports sit on their own row so neither label is squeezed
                                    // into an ellipsis by the three that used to share this one.
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = { onExportOrShare(entry) },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Export .md", maxLines = 1)
                                        }
                                        OutlinedButton(
                                            onClick = { onExportPdf(entry) },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Export PDF", maxLines = 1)
                                        }
                                    }
                                    // r347: the image export gets its own full-width row, because it can be
                                    // several files and the label says so.
                                    OutlinedButton(
                                        onClick = { onExportImage(entry) },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Export as image", maxLines = 1)
                                    }
                                    // r226: only offered when there is another capture of the same provider to
                                    // join it with, so the button never opens an empty list.
                                    if (transcripts.any { it.id != entry.id && it.providerId == entry.providerId }) {
                                        OutlinedButton(
                                            onClick = { mergeSource = entry },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("Merge with another capture of this provider", maxLines = 1)
                                        }
                                    }
                                    // r308: a saved conversation can leave this list. Its attachment record
                                    // goes with it, and since r345 so do the files the row points at - this
                                    // list is the record, and a transcript left behind would outlive it.
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End
                                    ) {
                                        TextButton(onClick = { deleteTarget = entry }) {
                                            Text("Delete", color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )

    // r308: the confirmation. It names what goes and what stays, because "delete" on a row that is also a
    // file on the phone is exactly where a person guesses wrong.
    val toDelete = deleteTarget
    if (toDelete != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete this saved conversation?") },
            text = {
                Text(
                    (toDelete.pageTitle.take(60).ifBlank { "This conversation" }) + " · " +
                        formatter.format(java.util.Date(toDelete.createdAtEpochMs)) + "\n\n" +
                        "It leaves Saved Briefs and its attachment record is deleted with it. The .md file " +
                        "it was saved as stays on the phone, and a copy you already exported to Downloads " +
                        "is not touched."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(toDelete)
                    deleteTarget = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Keep it") }
            }
        )
    }

    readingTarget?.let { target ->
        TranscriptReaderDialog(
            transcript = target,
            onCopyText = onCopyText,
            onExportHtml = onExportHtml,
            onExportJson = onExportJson,
            onDismiss = { readingTarget = null }
        )
    }

    // r343: the selection's confirmation. One question for the whole batch, with the count in it, and it says
    // what goes - the rows, their attachment records and the transcript files they point at.
    val bulkDelete = deleteSelectionTarget
    if (bulkDelete != null) {
        AlertDialog(
            onDismissRequest = { deleteSelectionTarget = null },
            title = { Text("Delete ${bulkDelete.size} saved chat${if (bulkDelete.size == 1) "" else "s"}?") },
            text = {
                Text(
                    TranscriptSelection.deleteMessage(bulkDelete.size) + "\n\n" +
                        "A copy you already exported to Downloads is not touched."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteSelected(bulkDelete)
                    selectedIds = selectedIds - bulkDelete.map { it.id }.toSet()
                    deleteSelectionTarget = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteSelectionTarget = null }) { Text("Keep them") }
            }
        )
    }

    // r226: which capture to join it with. Same provider only, newest first, and never the one already picked.
    val source = mergeSource
    if (source != null) {
        val candidates = transcripts
            .filter { it.id != source.id && it.providerId == source.providerId }
            .sortedByDescending { it.createdAtEpochMs }
        AlertDialog(
            onDismissRequest = { mergeSource = null },
            title = { Text("Merge into one transcript") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Pick the other capture to join with this one. Turns that appear in both are kept " +
                            "once, in the order the two files agree on.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        candidates.forEach { other ->
                            OutlinedButton(
                                onClick = {
                                    onMerge(source, other)
                                    mergeSource = null
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                // r231: the date and the turn count cannot tell two chats on the same provider
                                // apart, and picking the wrong one is not visible until the merged file is read.
                                Text(
                                    (other.pageTitle.take(40).ifBlank { "Untitled conversation" }) + " · " +
                                        formatter.format(java.util.Date(other.createdAtEpochMs)) + " · " +
                                        other.messageCount + " msgs",
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { mergeSource = null }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OAuthPopupDialog(
    popupWebView: WebView,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                TopAppBar(
                    title = { Text("Sign in") },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close sign-in window"
                            )
                        }
                    }
                )
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = {
                        popupWebView.apply {
                            (parent as? ViewGroup)?.removeView(this)
                        }
                    }
                )
            }
        }
    }
}

/**
 * The manual-capture hint: a small translucent pill on the right edge, over the page.
 *
 * A Compose overlay, not a system window. A system overlay would need SYSTEM_ALERT_WINDOW and would
 * buy nothing here: the user is already inside the app, and the pill has to sit exactly over the
 * WebView.
 *
 * r364: there is no top to reach and nothing ends the capture but the person. The pill says how many turns have
 * been detected so far and that a tap saves them - at any point in the scroll, which was already true and is now
 * the only rule. The arrow is drawn the whole time the capture runs, because "keep scrolling" is the instruction
 * until the person decides to stop.
 */
@Composable
private fun ManualCaptureHint(
    turnCount: Int,
    stalled: Boolean,
    actionVerb: String,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val showArrow = !stalled
    val title = if (stalled) "Capture stopped" else "Scroll up"
    // r225: a tap saves whatever is captured, at any point in the scroll. r364 makes that the only way a scroll
    // capture ends, so it is offered as soon as there is a turn to write.
    val canSave = turnCount > 0 || stalled
    val subtitle = when {
        stalled -> "Tap to $actionVerb"
        turnCount > 0 -> "$turnCount turns · tap to $actionVerb"
        else -> "$turnCount turns"
    }
    Surface(
        modifier = modifier.clickable(enabled = canSave, onClick = onSave),
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.88f),
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        tonalElevation = 3.dp,
        shadowElevation = 3.dp
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 2.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (showArrow) {
                Icon(
                    imageVector = Icons.Rounded.ArrowUpward,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            IconButton(
                onClick = onCancel,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Cancel manual capture",
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

/**
 * r214: the fan-out question box. One question, and the tabs that will each get their own copy of it.
 *
 * The tab list is chips rather than a checkbox list so a long slot list still fits one screen, and the
 * send button is disabled while nothing is typed or nothing is selected — a fan-out with no target is
 * the one state that would look like it worked and did nothing.
 */
/**
 * r214: the answers from one fan-out, one block per tab.
 *
 * Each block leads with the tab it came from, because the whole point is which model said what. A tab
 * that produced nothing says so in place of its text rather than rendering an empty block, so a missing
 * answer never reads as a short one.
 */
/**
 * r217: pick which tab reviews this one's answer.
 *
 * The source is fixed to the tab that was open when the menu item was pressed, and it is shown rather
 * than selectable: a critique of an answer nobody named would be impossible to read afterwards.
 */
@Composable
private fun SecondOpinionDialog(
    tabs: List<TabUiState>,
    sourceTabId: String?,
    targetTabId: String?,
    onSelectTarget: (String) -> Unit,
    onSend: () -> Unit,
    onDismiss: () -> Unit
) {
    val sourceLabel = tabs.firstOrNull { it.tabId == sourceTabId }?.customLabel ?: "—"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Second Opinion") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Sends $sourceLabel's last question and answer to the tab you choose, asks it for its own " +
                        "answer, presses send there and brings that tab to the front.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text("Who reviews it?", style = MaterialTheme.typography.labelMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    tabs.filter { it.tabId != sourceTabId }.forEach { tab ->
                        FilterChip(
                            selected = tab.tabId == targetTabId,
                            onClick = { onSelectTarget(tab.tabId) },
                            label = { Text(tab.customLabel) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onSend, enabled = targetTabId != null) { Text("Send") }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

/**
 * r295: the selection sheet for the bulk export.
 *
 * One row per stored conversation: title, then provider, date, size, message count and the completeness
 * verdict in one detail line. A conversation whose file could not be read keeps its row and adds the read
 * failure under it, in the error colour, instead of disappearing from a list it is still part of.
 *
 * The count beside the button is the whole point of the screen: "3 of 7 selected" is visible before the
 * tap, and the manifest and README say the same numbers afterwards.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BulkExportSelectionSheet(
    selection: BulkExportSelectionState,
    onToggle: (Long) -> Unit,
    onToggleAll: () -> Unit,
    onExport: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val allChecked = com.multiai.browser.data.export.BulkExportSelection
        .allChecked(selection.rows, selection.selected)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Export saved chats",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = com.multiai.browser.data.export.BulkExportSelection
                    .countLine(selection.selectedCount, selection.rows.size),
                style = MaterialTheme.typography.bodyMedium
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleAll() }
            ) {
                Checkbox(checked = allChecked, onCheckedChange = { onToggleAll() })
                Text("Select all", style = MaterialTheme.typography.bodyMedium)
            }
            HorizontalDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
                for (row in selection.rows) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggle(row.id) }
                    ) {
                        Checkbox(
                            checked = selection.selected.contains(row.id),
                            onCheckedChange = { onToggle(row.id) }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = row.titleLine,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2
                            )
                            Text(
                                text = row.detailLine,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            row.problemLine?.let { problem ->
                                Text(
                                    text = problem,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = onExport,
                    enabled = selection.selectedCount > 0
                ) {
                    Text("Export " + selection.selectedCount + " of " + selection.rows.size)
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        }
    }
}
