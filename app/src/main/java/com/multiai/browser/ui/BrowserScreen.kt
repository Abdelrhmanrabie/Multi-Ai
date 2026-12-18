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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import com.multiai.browser.model.ActiveHandoffBannerState
import com.multiai.browser.model.AiPreset
import com.multiai.browser.model.FanOutAnswer
import com.multiai.browser.model.HandoffReadyEvent
import com.multiai.browser.model.LongChatThresholdAlertState
import com.multiai.browser.model.NavigationLayoutMode
import com.multiai.browser.model.QuickSummaryDialogState
import com.multiai.browser.model.QuotaAlertState
import com.multiai.browser.model.TabUiState
import com.multiai.browser.model.formatCooldownRemaining
import com.multiai.browser.scraper.HandoffInjector
import com.multiai.browser.ui.components.BottomAiNavigationBar
import com.multiai.browser.ui.components.BrowserTopAddressBar
import com.multiai.browser.ui.components.DiagnosticRecordingBanner
import com.multiai.browser.ui.components.PersistentWebViewHost
import com.multiai.browser.ui.components.TopAiTabSwitcher
import com.multiai.browser.ui.components.TopicSwitcherBar
import kotlinx.coroutines.delay

@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val keptLightHosts by viewModel.keptLightHosts.collectAsState()
    val compressionSettings by viewModel.compressionSettings.collectAsState()
    val popupWebView by viewModel.popupWebView.collectAsState()
    val activeTab = uiState.activeTab
    val orderedTabs = uiState.orderedTabs
    val snackbarHostState = remember { SnackbarHostState() }
    var nowEpochMs by remember { mutableStateOf(System.currentTimeMillis()) }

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

    BackHandler(enabled = !uiState.isSettingsOpen && activeTab.canGoBack) {
        viewModel.goBackInActiveTab()
    }

    val isBusy = uiState.isExtracting || uiState.isCompressing || uiState.isInjectingHandoff
    val activeCooldownLabel = formatCooldownRemaining(activeTab.cooldownUntilEpochMs, nowEpochMs)
    val activeThresholdChars = remember(activeTab.tabId, activeTab.currentUrl, uiState.isSettingsOpen) {
        viewModel.getActiveLongChatThresholdChars(activeTab.tabId)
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

    // Auto-hide bottom bar: show when scrolling up, hide when scrolling down.
    var bottomBarVisible by rememberSaveable { mutableStateOf(true) }
    val bottomBarScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -8f) bottomBarVisible = false
                else if (available.y > 8f) bottomBarVisible = true
                return Offset.Zero
            }
        }
    }
    // The bar is hidden by scrolling, and the settings screen scrolls through the same nested
    // scroll connection, so scrolling inside Settings used to hide the bar and leave it hidden
    // after Settings closed. Resetting on every transition is what puts it back.
    LaunchedEffect(uiState.isSettingsOpen, isImeVisible) {
        bottomBarVisible = true
    }

    Box(modifier = modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .nestedScroll(bottomBarScrollConnection),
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
                        
                        BrowserTopAddressBar(
                            activeTab = activeTab,
                            layoutMode = uiState.layoutMode,
                            isBusy = isBusy,
                            activeTabCooldownLabel = activeCooldownLabel,
                            isSettingsOpen = uiState.isSettingsOpen,
                            onBack = viewModel::goBackInActiveTab,
                            onForward = viewModel::goForwardInActiveTab,
                            onReloadOrStop = viewModel::reloadOrStopActiveTab,
                            onResetHome = viewModel::resetActiveTabToPresetHome,
                            onToggleDesktopMode = viewModel::toggleDesktopModeActiveTab,
                            isSiteKeptLight = viewModel.activeSiteHost()?.let { host ->
                                host in keptLightHosts
                            } ?: false,
                            onToggleSiteKeptLight = viewModel::toggleActiveSiteKeptLight,
                            onToggleLayoutMode = viewModel::toggleNavigationLayout,
                            onToggleSettings = viewModel::toggleSettings,
                            onExtractAndTransfer = viewModel::extractAndTransferActiveTab,
                            isManualCaptureActive = uiState.isManualCaptureActive,
                            manualCaptureTurnCount = uiState.manualCaptureTurnCount,
                            onSaveManualCapture = viewModel::downloadActiveTabAsMarkdown,
                            onOpenFanOut = viewModel::openFanOutDialog,
                            onCompareFanOut = viewModel::compareFanOutAnswers,
                            onSecondOpinion = viewModel::openSecondOpinionDialog,
                            onAutoScrollCapture = viewModel::startAutoScrollCapture,
                            onAskAboutSelection = viewModel::askAboutSelection,
                            onQuickSummary = viewModel::summarizeChatOnlyActiveTab,
                            onDownloadMarkdown = viewModel::downloadActiveTabAsMarkdown,
                            onOpenSavedBriefs = viewModel::openSavedBriefsArchive,
                            onCopyChatUrl = viewModel::copyActiveChatUrl,
                            onOpenExternalBrowser = viewModel::openActiveChatInExternalBrowser,
                            onClearSiteData = viewModel::clearActiveTabSiteData,
                            onSignOutOfGoogle = viewModel::requestSignOutOfGoogle,
                            onToggleCooldown = {
                                if (activeCooldownLabel != null) {
                                    viewModel.clearTabCooldown(activeTab.tabId)
                                } else {
                                    viewModel.markActiveTabCooldownFiveHours()
                                    nowEpochMs = System.currentTimeMillis()
                                }
                            },
                            // r221: every tab can be closed except the last one. The old rule also refused the first slot
                            // of each preset ("-1"), which meant a web account he added could never be removed.
                            canCloseActiveSlot = orderedTabs.size > 1,
                            onCloseActiveSlot = viewModel::closeActiveAccountSlot,
                            applyStatusBarInset = !uiState.isDiagnosticRecording
                        )
                        TopicSwitcherBar(
                            topics = uiState.topics,
                            activeTopicId = uiState.activeTopicId,
                            activePoolSize = uiState.activePoolTabIds.size,
                            activeTabCooldownLabel = activeCooldownLabel,
                            liveContextCharCount = activeTab.liveContextCharCount,
                            longChatThresholdChars = activeThresholdChars,
                            onSelectTopic = viewModel::selectTopic,
                            onNewTopic = viewModel::openNewTopicDialog,
                            onDeleteTopic = viewModel::deleteTopic,
                            onMarkActiveCooldown = {
                                viewModel.markActiveTabCooldownFiveHours()
                                nowEpochMs = System.currentTimeMillis()
                            },
                            onClearActiveCooldown = {
                                viewModel.clearTabCooldown(activeTab.tabId)
                            }
                        )
                        if (uiState.layoutMode == NavigationLayoutMode.TOP_TABS) {
                            TopAiTabSwitcher(
                                tabs = orderedTabs,
                                activeTabId = uiState.activeTabId,
                                nowEpochMs = nowEpochMs,
                                onSelectTab = viewModel::selectTab,
                                onAddAccountTab = viewModel::openAddAccountDialog
                            )
                        }
                    }
                }
            },
        bottomBar = {
            if (!uiState.isSettingsOpen && !isImeVisible && uiState.layoutMode == NavigationLayoutMode.BOTTOM_BAR) {
                BottomAiNavigationBar(
                    tabs = orderedTabs,
                    activeTabId = uiState.activeTabId,
                    nowEpochMs = nowEpochMs,
                    onSelectTab = viewModel::selectTab,
                    onAddAccountTab = viewModel::openAddAccountDialog,
                    visible = bottomBarVisible
                )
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
                connectionError = activeTab.connectionError,
                onRetryConnection = viewModel::retryActiveTabConnection,
                onResetHome = viewModel::resetActiveTabToPresetHome,
                modifier = Modifier.fillMaxSize()
            )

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
                                Text("Save Now")
                            }
                        }
                        TextButton(onClick = viewModel::stopCurrentOperation) {
                            Text("Stop")
                        }
                    }
                }
            }

            if (!isImeVisible) {
                if (uiState.isManualCaptureActive) {
                ManualCaptureHint(
                    turnCount = uiState.manualCaptureTurnCount,
                    reachedTop = uiState.manualCaptureReachedTop,
                    stalled = uiState.manualCaptureStalled,
                    onSave = viewModel::downloadActiveTabAsMarkdown,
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
        }

        if (uiState.isSettingsOpen) {
            SettingsScreen(
                currentSettings = compressionSettings,
                darkModeForWebsites = uiState.darkModeForWebsites,
                onToggleDarkModeForWebsites = viewModel::setDarkModeForWebsites,
                googleUaSpoofEnabled = uiState.googleUaSpoofEnabled,
                onToggleGoogleUaSpoof = viewModel::setGoogleUaSpoofEnabled,
                autoScrollCaptureEnabled = uiState.autoScrollCaptureEnabled,
                onToggleAutoScrollCapture = viewModel::setAutoScrollCaptureEnabled,
                scraperProfilesJson = initialScraperJson,
                onSaveScraperProfilesJson = viewModel::saveScraperProfilesJson,
                onResetScraperProfilesToDefaults = viewModel::resetScraperProfilesToDefaults,
                userAgentExceptionsJson = initialUserAgentExceptionsJson,
                onSaveUserAgentExceptionsJson = viewModel::saveUserAgentExceptionsJson,
                onResetUserAgentExceptionsToDefaults = viewModel::resetUserAgentExceptionsToDefaults,
                onSaveSettings = viewModel::saveCompressionSettings,
                onResetDefaults = viewModel::resetCompressionSettings,
                onNavigateBack = viewModel::closeSettings,
                isDiagnosticRecording = uiState.isDiagnosticRecording,
                onStartDiagnosticRecording = viewModel::startDiagnosticRecording,
                onStopDiagnosticRecording = viewModel::stopDiagnosticRecording,
                onDownloadDiagnosticLog = viewModel::downloadDiagnosticLog,
                onClearDiagnosticLog = viewModel::clearDiagnosticLog,
                onTestConnection = viewModel::testCompressionConnection,
                onFetchModels = viewModel::fetchSupportedModels,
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

    if (uiState.showAddAccountDialog) {
        AddAccountSlotDialog(
            existingTabs = orderedTabs,
            onCreateSlot = viewModel::addAccountSlot,
            onDismiss = viewModel::dismissAddAccountDialog
        )
    }

    if (uiState.showFanOutDialog) {
        FanOutPromptDialog(
            tabs = orderedTabs,
            prompt = uiState.fanOutPrompt,
            selectedIds = uiState.fanOutTargetIds,
            onPromptChange = viewModel::updateFanOutPrompt,
            onToggleTarget = viewModel::toggleFanOutTarget,
            onSelectAll = viewModel::selectAllFanOutTargets,
            onSend = viewModel::submitFanOut,
            onDismiss = viewModel::dismissFanOutDialog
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

    if (uiState.showFanOutCompare) {
        FanOutCompareDialog(
            answers = uiState.fanOutResults,
            isComparing = uiState.isFanOutComparing,
            onDismiss = viewModel::dismissFanOutCompare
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
            topics = uiState.topics,
            onReinject = viewModel::reinjectSavedTranscriptIntoActiveTab,
            onCopyBrief = viewModel::copySavedBrief,
            onExportOrShare = viewModel::exportOrShareSavedTranscript,
            onMerge = viewModel::mergeSavedTranscripts,
            onDismiss = viewModel::dismissSavedBriefsArchive
        )
    }

    uiState.quickSummaryDialog?.let { summaryDialog ->
        QuickSummaryDialog(
            state = summaryDialog,
            onCopySummary = viewModel::copyQuickSummaryToClipboard,
            onDismiss = viewModel::dismissQuickSummaryDialog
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
    onCreateSlot: (AiPreset, String) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedPreset by remember { mutableStateOf(AiPreset.CLAUDE) }
    val suggestedNumber = existingTabs.count { it.preset == selectedPreset } + 1
    var customLabel by remember(selectedPreset) {
        mutableStateOf("${selectedPreset.label} #$suggestedNumber")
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
                Text(
                    text = "Each account tab gets its own WebView profile: separate cookies, " +
                        "storage and cache. Two accounts on the same provider stay signed in " +
                        "at the same time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Wraps instead of scrolling: a Row pushed the last two providers off the edge of
                // the dialog, which read as "the app only supports three providers".
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    AiPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = selectedPreset == preset,
                            onClick = { selectedPreset = preset },
                            label = { Text(preset.label) }
                        )
                    }
                }

                OutlinedTextField(
                    value = customLabel,
                    onValueChange = { customLabel = it },
                    label = { Text("Account Label") },
                    placeholder = { Text("${selectedPreset.label} #$suggestedNumber (Work)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreateSlot(selectedPreset, customLabel) }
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
        availableTabs.any { it.preset.isStrictQuota }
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
    topics: List<com.multiai.browser.model.TopicWorkspaceUiState>,
    onReinject: (com.multiai.browser.data.local.ChatTranscriptEntity) -> Unit,
    onCopyBrief: (com.multiai.browser.data.local.ChatTranscriptEntity) -> Unit,
    onExportOrShare: (com.multiai.browser.data.local.ChatTranscriptEntity) -> Unit,
    onMerge: (com.multiai.browser.data.local.ChatTranscriptEntity, com.multiai.browser.data.local.ChatTranscriptEntity) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedTopicFilter by remember { mutableStateOf<String?>("ALL") }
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
        title = { Text("Saved Briefs & History (${filteredTranscripts.size})") },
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

                if (filteredTranscripts.isEmpty()) {
                    Text(
                        text = "No saved briefs or transcripts match this topic yet. Extract or summarize any conversation to save it offline.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        filteredTranscripts.forEach { entry ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                tonalElevation = 2.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "${entry.providerLabel} · Hop #${entry.hopNumber}",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "${formatter.format(java.util.Date(entry.createdAtEpochMs))} · ${entry.messageCount} msgs",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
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
                                            onClick = { onCopyBrief(entry) },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Copy Brief", maxLines = 1)
                                        }
                                        OutlinedButton(
                                            onClick = { onExportOrShare(entry) },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Export .md", maxLines = 1)
                                        }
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
 * The arrow is the instruction. It is drawn only while there is still history above, so reaching
 * the top removes the hint by itself; the pill then reads "At the top" and a tap saves. Before the
 * top a tap does nothing, because saving early is a decision rather than an accident, and that
 * decision stays on Save in the menu.
 */
@Composable
private fun ManualCaptureHint(
    turnCount: Int,
    reachedTop: Boolean,
    stalled: Boolean,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val showArrow = !reachedTop && !stalled
    val title = when {
        stalled -> "Capture stopped"
        reachedTop -> "At the top"
        else -> "Scroll up"
    }
    // r225: a tap saves whatever is captured, at any point in the scroll. His call, and the right one:
    // reaching the very top is often impossible on a long conversation, and the turns already captured are
    // already on disk. With nothing captured the tap stays disabled, so an empty save is not offered.
    val canSave = turnCount > 0 || reachedTop || stalled
    val subtitle = when {
        stalled || reachedTop -> "Tap to save"
        turnCount > 0 -> "$turnCount turns · tap to save"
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
@Composable
private fun FanOutPromptDialog(
    tabs: List<TabUiState>,
    prompt: String,
    selectedIds: Set<String>,
    onPromptChange: (String) -> Unit,
    onToggleTarget: (String) -> Unit,
    onSelectAll: () -> Unit,
    onSend: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ask Several Tabs at Once") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "السؤال ده هيتبعت لكل تبويب مختار في محادثة جديدة لوحده، فالإجابات تبقى مستقلة وتقدر تقارنها.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = prompt,
                    onValueChange = onPromptChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("السؤال") },
                    minLines = 3,
                    maxLines = 8
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "هيتبعت لـ ${selectedIds.size} من ${tabs.size}",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(onClick = onSelectAll) { Text("الكل") }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    tabs.forEach { tab ->
                        FilterChip(
                            selected = tab.tabId in selectedIds,
                            onClick = { onToggleTarget(tab.tabId) },
                            label = { Text(tab.customLabel) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onSend,
                enabled = prompt.isNotBlank() && selectedIds.isNotEmpty()
            ) { Text("ابعت") }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}

/**
 * r214: the answers from one fan-out, one block per tab.
 *
 * Each block leads with the tab it came from, because the whole point is which model said what. A tab
 * that produced nothing says so in place of its text rather than rendering an empty block, so a missing
 * answer never reads as a short one.
 */
@Composable
private fun FanOutCompareDialog(
    answers: List<FanOutAnswer>,
    isComparing: Boolean,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Compare Tab Answers") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (isComparing) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.size(8.dp))
                        Text("بقرأ الردود…", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (answers.isEmpty() && !isComparing) {
                    Text(
                        "مفيش ردود اتقرأت. ابعت سؤال بـ fan-out الأول.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                answers.forEach { answer ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            answer.label,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (answer.error != null) {
                            Text(
                                answer.error,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        } else {
                            Text(
                                answer.text.take(1200),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        HorizontalDivider(thickness = 0.5.dp)
                    }
                }
            }
        },
        confirmButton = {
            OutlinedButton(onClick = onDismiss) { Text("تمام") }
        }
    )
}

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
                    "هقرأ رد $sourceLabel وأبعته للتبويب اللي تختاره ينتقده: يقول الغلط، اللي مش مدعوم، واللي ناقص.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text("ينتقده مين؟", style = MaterialTheme.typography.labelMedium)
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
            Button(onClick = onSend, enabled = targetTabId != null) { Text("ابعت") }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}
