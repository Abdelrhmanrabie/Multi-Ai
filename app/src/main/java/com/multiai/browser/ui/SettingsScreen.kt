@file:OptIn(ExperimentalMaterial3Api::class)

package com.multiai.browser.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import android.widget.Toast
import com.multiai.browser.data.settings.AppLanguage
import com.multiai.browser.data.settings.AppStrings
import com.multiai.browser.data.settings.CompressionSettings
import com.multiai.browser.data.settings.DisplaySettings
import com.multiai.browser.data.settings.SettingsBackupCodec
import com.multiai.browser.data.settings.SettingsCatalog
import com.multiai.browser.data.settings.SettingsGroup
import com.multiai.browser.data.settings.SettingsGroupId
import com.multiai.browser.data.settings.SettingsGroupPreferences
import com.multiai.browser.data.settings.SettingsGroupState
import com.multiai.browser.data.settings.SummarizerTabChoice
import com.multiai.browser.data.settings.SummarizerTabChoices
import com.multiai.browser.data.settings.PresetMenuEntry
import com.multiai.browser.data.settings.ExtractionMode
import com.multiai.browser.data.settings.ApiProfile
import com.multiai.browser.data.MemoryContext
import com.multiai.browser.data.local.MemoryEntity
import com.multiai.browser.scraper.ConnectionTestResult
import com.multiai.browser.ui.components.MenuBottomInset
import com.multiai.browser.ui.components.SettingsActionRow
import com.multiai.browser.ui.components.SettingsCard
import com.multiai.browser.ui.components.SettingsChoiceRow
import com.multiai.browser.ui.components.SettingsRow
import com.multiai.browser.scraper.ConfigLoadWarning
import kotlinx.coroutines.delay
import com.multiai.browser.scraper.McpMarketEntry
import com.multiai.browser.scraper.McpMarketInstall
import com.multiai.browser.scraper.McpMarketLine
import com.multiai.browser.scraper.SupportedModelsResult

@Composable
fun SettingsScreen(
    currentSettings: CompressionSettings,
    /**
     * r239: the tabs that are open right now, so the summarizer can be chosen instead of being the
     * hard-coded "deepseek-1". Passed in rather than read here: this screen has no pool and no tab list.
     */
    summarizerTabs: List<SummarizerTabChoice> = emptyList(),
    darkModeForWebsites: Boolean,
    onToggleDarkModeForWebsites: (Boolean) -> Unit,
    /**
     * r403: the sites "Keep this site light" has been used on.
     *
     * The list was stored and written from the menu, one site at a time, and had no surface here at all, so a
     * person could add a site to it and never see the list again. It is passed in like every other value on this
     * screen: this screen reads no store of its own.
     */
    keptLightHosts: List<String> = emptyList(),
    onRemoveKeptLightHost: (String) -> Unit = {},
    onClearKeptLightHosts: () -> Unit = {},
    appLanguage: com.multiai.browser.data.settings.AppLanguage =
        com.multiai.browser.data.settings.AppLanguage.ENGLISH,
    onChangeAppLanguage: (com.multiai.browser.data.settings.AppLanguage) -> Unit = {},
    dynamicColorEnabled: Boolean = true,
    onToggleDynamicColor: (Boolean) -> Unit = {},
    privacyHideRecentsEnabled: Boolean = false,
    onTogglePrivacyHideRecents: (Boolean) -> Unit = {},
    privacyScreenLockEnabled: Boolean = false,
    onTogglePrivacyScreenLock: (Boolean) -> Unit = {},
    googleUaSpoofEnabled: Boolean = true,
    onToggleGoogleUaSpoof: (Boolean) -> Unit = {},
    autoScrollCaptureEnabled: Boolean = true,
    onToggleAutoScrollCapture: (Boolean) -> Unit = {},
    /**
     * r350: the stylesheet and script attached to each host. Passed in like the other settings: this screen
     * reads no store of its own.
     */
    siteScripts: List<com.multiai.browser.data.settings.SiteScript> = emptyList(),
    onChangeSiteScripts: (List<com.multiai.browser.data.settings.SiteScript>) -> Unit = {},
    /** r351: the saved prompt library. Insert puts one into the active tab's input and sends nothing. */
    savedPrompts: List<com.multiai.browser.data.settings.SavedPrompt> = emptyList(),
    onChangeSavedPrompts: (List<com.multiai.browser.data.settings.SavedPrompt>) -> Unit = {},
    onInsertPrompt: (com.multiai.browser.data.settings.SavedPrompt) -> Unit = {},
    scraperProfilesJson: String,
    /**
     * r325: why the selector file on disk was not used, or null when it was. The repository has carried this
     * since r310 and nothing showed it; it is passed in rather than read here because this screen has no
     * repository, the same way every other value on it arrives.
     */
    scraperConfigWarning: String? = null,
    onSaveScraperProfilesJson: (String) -> String?,
    onResetScraperProfilesToDefaults: () -> String,
    userAgentExceptionsJson: String = "",
    onSaveUserAgentExceptionsJson: (String) -> String? = { null },
    /** r352: the provider catalogue fetched from an address the person names. */
    /** r355: sharing a conversation as a public link. Off until this is turned on. */
    shareEnabled: Boolean = false,
    onSetSharingEnabled: (Boolean) -> Unit = {},
    catalogueStatus: String = "",
    catalogueUrl: String = "",
    onChangeCatalogueUrl: (String) -> Unit = {},
    onRefreshCatalogue: () -> Unit = {},
    onClearCatalogue: () -> Unit = {},
    onResetUserAgentExceptionsToDefaults: () -> String = { "" },
    onSaveSettings: (CompressionSettings) -> Unit,
    onResetDefaults: () -> Unit,
    onNavigateBack: () -> Unit,
    /** r273: the manage screen, where services are switched off and reordered. */
    onOpenProviderManage: () -> Unit = {},
    /** r274: the reading size for every page, in percent, and the keep-alive cap. Both live in DisplayPreferences. */
    webTextZoomPercent: Int = 100,
    onChangeWebTextZoom: (Int) -> Unit = {},
    maxKeepAliveWebViews: Int = 2,
    onChangeMaxKeepAlive: (Int) -> Unit = {},
    /** r274: Settings' "Clear all cache". */
    onClearAllCache: () -> Unit = {},
    /** r275: the backup document to write, and the reader that applies one. Both return a sentence for the user. */
    onBuildSettingsBackup: () -> String = { "" },
    onRestoreSettingsBackup: (String) -> String = { "" },
    onBuildWorkspaceJsonBackup: () -> String = { "{}" },
    onRestoreWorkspaceJsonBackup: (String) -> String = { "" },
    isDiagnosticRecording: Boolean = false,
    onStartDiagnosticRecording: () -> Unit = {},
    onStopDiagnosticRecording: () -> Unit = {},
    onDownloadDiagnosticLog: () -> Unit = {},
    onClearDiagnosticLog: () -> Unit = {},
    onTestConnection: (ApiProfile, (ConnectionTestResult) -> Unit) -> Unit = { _, cb ->
        cb(ConnectionTestResult(false, "Connection testing unavailable"))
    },
    onFetchModels: (ApiProfile, (SupportedModelsResult?, String?) -> Unit) -> Unit = { _, cb ->
        cb(null, "Model discovery unavailable")
    },
    /** R05: the last thing the MCP connect attempt said, the tools it found, and the two actions. */
    mcpStatusMessage: String = "",
    mcpToolNames: List<String> = emptyList(),
    onConnectMcp: (String, String) -> Unit = { _, _ -> },
    onDisconnectMcp: () -> Unit = {},
    /** R05b: the loaded marketplace list, where it came from, the last sentence, and the two actions. */
    mcpMarketEntries: List<McpMarketEntry> = emptyList(),
    mcpMarketCatalogUrl: String = "",
    mcpMarketStatus: String = "",
    onLoadMcpMarket: (String) -> Unit = {},
    onInstallMcpMarket: (String) -> Unit = {},
    /** R08: every stored memory, the last sentence, and the three actions. */
    memories: List<MemoryEntity> = emptyList(),
    memoryStatus: String = "",
    onRememberMemory: (String) -> Unit = {},
    onForgetMemory: (Long) -> Unit = {},
    onForgetAllMemories: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    // r274: deliberately not keyed on currentSettings. Auto-save changes that object on every toggle, and a
    // keyed remember would re-seed this from the saved profiles and throw away a half-typed one.
    var apiProfiles by remember { mutableStateOf(currentSettings.apiProfiles) }
    var modelCatalog by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    val context = LocalContext.current
    var modelFetchMessages by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var connectionTestMessages by remember { mutableStateOf<Map<String, ConnectionTestResult>>(emptyMap()) }
    var loadingModelProfiles by remember { mutableStateOf(setOf<String>()) }
    var testingProfiles by remember { mutableStateOf(setOf<String>()) }
    var showProviderMenuFor by remember { mutableStateOf<String?>(null) }
    var showAddProviderMenu by remember { mutableStateOf(false) }
    // r155: a filter over the provider menu, not a saved setting — it decides what this picker shows, so it
    // resets with the screen and never changes which profiles run.
    var freeProvidersOnly by remember { mutableStateOf(false) }
    var chunkSizeText by remember(currentSettings) {
        mutableStateOf(currentSettings.chunkSizeChars.toString())
    }
    var targetBudgetText by remember(currentSettings) {
        mutableStateOf(currentSettings.targetBudgetChars.toString())
    }
    var verbatimTailText by remember(currentSettings) {
        mutableStateOf(currentSettings.verbatimTailTurns.toString())
    }
    var autoContinueSameProvider by remember(currentSettings) {
        mutableStateOf(currentSettings.autoContinueSameProvider)
    }
    // r156: a promise about money, so it is a saved setting and not a filter like the picker's.
    var freeOnlyMode by remember(currentSettings) {
        mutableStateOf(currentSettings.freeOnlyMode)
    }
    // R04b: off unless he turns it on. With it off the request body is what it was before tools existed.
    var toolCallingEnabled by remember(currentSettings) {
        mutableStateOf(currentSettings.toolCallingEnabled)
    }
    // R06: off unless he turns it on. With it off the message typed into a page is the one it always was.
    var inPageToolsEnabled by remember(currentSettings) {
        mutableStateOf(currentSettings.inPageToolsEnabled)
    }
    // R06c: off unless he turns it on. Off means a tool result carries the chat's site, not its address.
    var inPageToolFullUrlEnabled by remember(currentSettings) {
        mutableStateOf(currentSettings.inPageToolFullUrlEnabled)
    }
    // R05: the MCP endpoint, kept as text so Connect can use what is on screen before Save.
    var mcpUrl by remember { mutableStateOf(currentSettings.mcpServerUrl) }
    var mcpTransportName by remember { mutableStateOf(currentSettings.mcpTransport) }
    // R05b: the catalog address is not a setting; it is where this list was loaded from.
    var marketUrl by remember { mutableStateOf("") }
    // R08: the note being typed. Cleared after a successful Remember.
    var memoryDraft by remember { mutableStateOf("") }
    var extractionMode by remember(currentSettings) {
        mutableStateOf(currentSettings.extractionMode)
    }
    // r239: the chosen summarizer tab. Kept as its own piece of state so the picker can show a tab that
    // is closed right now, and so Save writes this value through the copy at the bottom of the screen.
    var summarizerTabId by remember(currentSettings) {
        mutableStateOf(currentSettings.summarizerTabId)
    }
    var showSummarizerTabMenu by remember { mutableStateOf(false) }
    val summarizerTabRows = SummarizerTabChoices.build(summarizerTabs, summarizerTabId)
    val summarizerTabIsClosed = SummarizerTabChoices.storedTabIsClosed(
        openTabIds = summarizerTabs.map { it.tabId },
        storedTabId = summarizerTabId
    )
    var showApiKeyProfiles by remember { mutableStateOf(setOf<String>()) }
    var showSelectorEditor by remember { mutableStateOf(false) }
    var editableScraperJson by remember(scraperProfilesJson) { mutableStateOf(scraperProfilesJson) }
    // r325: the selector-file warning as this screen shows it. Seeded from the value the screen was opened
    // with, and cleared by a save that succeeded, because the file that was just saved is the one in use -
    // the repository clears its own copy for the same reason. Nothing is stored beyond this screen.
    var configWarning by remember(scraperConfigWarning) { mutableStateOf(scraperConfigWarning) }
    var selectorErrorMessage by remember { mutableStateOf<String?>(null) }
    var showUserAgentEditor by remember { mutableStateOf(false) }
    var editableUserAgentJson by remember(userAgentExceptionsJson) {
        mutableStateOf(userAgentExceptionsJson)
    }
    var userAgentErrorMessage by remember { mutableStateOf<String?>(null) }

    // r265: which headings are open. Ids in their own preferences file (never indices), so the screen opens
    // the way he left it after leaving it or after the process is killed. Several may be open at once: a
    // settings screen is not a menu you walk through, and closing the budget while the summarizer picker is
    // open would make him hold the first in his head to compare them.
    val groupPreferences = remember(context) { SettingsGroupPreferences(context) }
    var openGroups by remember { mutableStateOf(groupPreferences.expanded()) }
    // r267: Reset Defaults is one tap from Save in the pinned bar, so it asks before it wipes anything.
    var showResetConfirm by remember { mutableStateOf(false) }

    fun toggleGroup(id: SettingsGroupId) {
        val isOpen = id.storageId in openGroups
        openGroups = if (isOpen) openGroups - id.storageId else openGroups + id.storageId
        groupPreferences.setExpanded(id, !isOpen)
    }

    fun updateProfile(id: String, transform: (ApiProfile) -> ApiProfile) {
        apiProfiles = apiProfiles.map { if (it.id == id) transform(it) else it }
        modelFetchMessages = modelFetchMessages - id
        connectionTestMessages = connectionTestMessages - id
    }

    fun moveProfile(index: Int, destination: Int) {
        if (destination !in apiProfiles.indices) return
        val reordered = apiProfiles.toMutableList()
        val profile = reordered.removeAt(index)
        reordered.add(destination, profile)
        apiProfiles = reordered
    }

    // r274: their screen has no Save. Every simple value commits the moment it changes; the multi-field editors
    // (API profiles, MCP, scraper selectors, UA exceptions) keep an explicit save, because auto-saving a
    // half-typed base URL or a half-pasted key is how a working provider becomes a broken one.
    //
    // The copy starts from currentSettings and writes only the fields this screen shows: r237's rule, and the
    // reason a save here still cannot reset the fields it does not edit.
    val commitSimple: () -> Unit = {
        val parsedChunk = chunkSizeText.toIntOrNull()
            ?: CompressionSettings.DEFAULT_CHUNK_SIZE_CHARS
        val parsedBudget = targetBudgetText.toIntOrNull()
            ?: CompressionSettings.DEFAULT_TARGET_BUDGET_CHARS
        val parsedTailTurns = verbatimTailText.toIntOrNull()
            ?: CompressionSettings.DEFAULT_VERBATIM_TAIL_TURNS
        onSaveSettings(
            currentSettings.copy(
                extractionMode = extractionMode,
                chunkSizeChars = parsedChunk,
                targetBudgetChars = parsedBudget,
                autoContinueSameProvider = autoContinueSameProvider,
                freeOnlyMode = freeOnlyMode,
                toolCallingEnabled = toolCallingEnabled,
                inPageToolsEnabled = inPageToolsEnabled,
                inPageToolFullUrlEnabled = inPageToolFullUrlEnabled,
                mcpServerUrl = mcpUrl,
                mcpTransport = mcpTransportName,
                summarizerTabId = summarizerTabId,
                verbatimTailTurns = parsedTailTurns
            )
        )
    }

    /** The editors' save: the same object plus the API profiles. The "Save" row in the profiles block calls it. */
    val commitProfiles: () -> Unit = {
        onSaveSettings(currentSettings.copy(apiProfiles = apiProfiles))
    }

    // The first pass through this effect is the screen opening, not a change: committing there would write the
    // values back over themselves on every visit.
    var autoSaveArmed by remember { mutableStateOf(false) }
    LaunchedEffect(
        chunkSizeText,
        targetBudgetText,
        verbatimTailText,
        autoContinueSameProvider,
        freeOnlyMode,
        toolCallingEnabled,
        inPageToolsEnabled,
        inPageToolFullUrlEnabled,
        extractionMode,
        summarizerTabId,
        mcpUrl,
        mcpTransportName
    ) {
        if (!autoSaveArmed) {
            autoSaveArmed = true
            return@LaunchedEffect
        }
        // A numeric field that does not parse yet is mid-edit; committing then would write the default over what
        // he is typing. The commit waits for a value it can read, and for 600 ms of quiet so a burst of keystrokes
        // is one write.
        if (chunkSizeText.toIntOrNull() == null ||
            targetBudgetText.toIntOrNull() == null ||
            verbatimTailText.toIntOrNull() == null
        ) {
            return@LaunchedEffect
        }
        delay(600)
        commitSimple()
    }

    // r275: the two file pickers. The file is written by the system picker, so it lands wherever he points it;
    // it is plain text with his API keys in it, and the row that makes it says so.
    var pendingRestoreText by remember { mutableStateOf<String?>(null) }
    val backupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            val text = onBuildSettingsBackup()
            val written = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
            }.isSuccess
            Toast.makeText(
                context,
                if (written) {
                    "Backup saved. It contains your API keys in clear text."
                } else {
                    "The backup could not be written."
                },
                Toast.LENGTH_LONG
            ).show()
        }
    }
    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
            if (text == null) {
                Toast.makeText(context, "That file could not be read.", Toast.LENGTH_LONG).show()
            } else {
                // Nothing is applied until the confirm below: a restore is the destructive direction.
                pendingRestoreText = text
            }
        }
    }
    val workspaceExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            val json = onBuildWorkspaceJsonBackup()
            val written = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            }.isSuccess
            Toast.makeText(
                context,
                if (written) "Workspace JSON backup saved." else "Could not write workspace JSON.",
                Toast.LENGTH_LONG
            ).show()
        }
    }
    val workspaceImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val json = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
            val msg = if (json == null) "Could not read workspace JSON." else onRestoreWorkspaceJsonBackup(json)
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }

    BackHandler(onBack = onNavigateBack)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = AppStrings.tr(appLanguage, "Settings", "الإعدادات"),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = AppStrings.tr(
                                appLanguage,
                                "Workspace, privacy, appearance & models",
                                "الواجهة، الخصوصية، المظهر وإعدادات النماذج"
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back to browser"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // r265: the values the collapsed headings show. Everything here is already in this screen's
            // state or in currentSettings: no file reads, no queries, nothing that can lag the controls.
            val groupState = SettingsGroupState(
                enabledProfileNames = apiProfiles.filter { it.enabled }.map { it.name },
                profileTotal = apiProfiles.size,
                chunkChars = chunkSizeText.toIntOrNull() ?: CompressionSettings.DEFAULT_CHUNK_SIZE_CHARS,
                autoContinue = autoContinueSameProvider,
                failoverProviders = CompressionSettings.failoverChain(currentSettings).size,
                freeOnly = freeOnlyMode,
                toolSwitchesOn = listOf(toolCallingEnabled, inPageToolsEnabled, inPageToolFullUrlEnabled)
                    .count { it },
                mcpToolCount = mcpToolNames.size,
                memoryCount = memories.size,
                extractionMode = extractionMode.displayName,
                darkMode = darkModeForWebsites,
                googleSpoof = googleUaSpoofEnabled,
                recording = isDiagnosticRecording
            )

            // r273: their "Manage AI services" row (aihub `ui/screens/SettingsScreen.kt:511-535`). It sits above the groups
            // because it is the only row here that is a place rather than a value.
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenProviderManage() },
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = AppStrings.tr(appLanguage, "Manage AI services", "إدارة خدمات الذكاء الاصطناعي"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = AppStrings.tr(
                                appLanguage,
                                "Switch services off, or put them in your order.",
                                "تفعيل أو إيقاف المزودين وتغيير ترتيبهم في القائمة."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = AppStrings.tr(appLanguage, "Manage", "إدارة"),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            SettingsGroupHeader(
                group = SettingsCatalog.group(SettingsGroupId.HANDOFF),
                stateLine = SettingsCatalog.stateLine(SettingsGroupId.HANDOFF, groupState),
                expanded = SettingsGroupId.HANDOFF.storageId in openGroups,
                appLanguage = appLanguage,
                onToggle = { toggleGroup(SettingsGroupId.HANDOFF) }
            )
            if (SettingsGroupId.HANDOFF.storageId in openGroups) {

            Text(
                text = "How the handoff brief gets written: the open tab that does it in place, the API keys it falls back to, and the size it aims for.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text(
                text = "Summarizer tab",
                style = MaterialTheme.typography.labelLarge
            )

            Text(
                text = "The open tab that writes the handoff brief. It must be a signed-in AI account. " +
                    "Summarizing a chat with the same tab that holds it keeps that chat instead of opening a new one.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Box {
                OutlinedButton(
                    onClick = { showSummarizerTabMenu = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = SummarizerTabChoices.buttonLabel(
                            rows = summarizerTabRows,
                            storedTabId = summarizerTabId
                        )
                    )
                }
                DropdownMenu(
                    expanded = showSummarizerTabMenu,
                    onDismissRequest = { showSummarizerTabMenu = false }
                ) {
                    summarizerTabRows.forEach { row ->
                        DropdownMenuItem(
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        text = row.title,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Text(
                                        text = if (row.isOpen) row.tabId else "${row.tabId} · not open",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            onClick = {
                                summarizerTabId = row.tabId
                                showSummarizerTabMenu = false
                            }
                        )
                    }
                    // r393: room for the navigation bar, so the last row is not under it.
                    MenuBottomInset()
                }
            }

            Text(
                text = SummarizerTabChoices.closedTabHint(summarizerTabId),
                style = MaterialTheme.typography.bodySmall,
                color = if (summarizerTabIsClosed) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )

            Text(
                text = "API Profiles · priority order",
                style = MaterialTheme.typography.labelLarge
            )

            Text(
                text = "Summaries use only the enabled API profiles below. Profiles run in priority order and continue at the failed chunk when an API is rate limited or unavailable. API keys are stored in encrypted app preferences.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Surface(
                shape = MaterialTheme.shapes.large,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Show free providers only",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Shows only providers with a free tier, so you never land on a paid key by mistake.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = freeProvidersOnly,
                        onCheckedChange = { freeProvidersOnly = it }
                    )
                }
                }
            }

            // r274: the profiles are a form, not a switch, so they keep their own save.
            SettingsCard {
                SettingsActionRow(
                    title = "API profiles",
                    description = "Saved when you tap Save, not while you type. A half-typed base URL is never written.",
                    actionLabel = "Save",
                    onClick = commitProfiles
                )
            }

            Box {
                OutlinedButton(
                    onClick = { showAddProviderMenu = true },
                    enabled = apiProfiles.size < CompressionSettings.MAX_API_PROFILES
                ) { Text("Add API Profile") }
                DropdownMenu(
                    expanded = showAddProviderMenu,
                    onDismissRequest = { showAddProviderMenu = false }
                ) {
                    // r155: the groups and their order come from the settings object, so this menu and any
                    // future one cannot disagree about which providers are free.
                    CompressionSettings.addProviderMenu(freeOnly = freeProvidersOnly).forEach { entry ->
                        when (entry) {
                            is PresetMenuEntry.Heading -> DropdownMenuItem(
                                text = {
                                    Text(
                                        text = entry.text,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                },
                                onClick = {},
                                enabled = false
                            )
                            is PresetMenuEntry.Provider -> DropdownMenuItem(
                                text = { Text(entry.preset.label) },
                                onClick = {
                                    if (apiProfiles.size < CompressionSettings.MAX_API_PROFILES) {
                                        apiProfiles = apiProfiles + ApiProfile.fromPreset(entry.preset)
                                    }
                                    showAddProviderMenu = false
                                }
                            )
                        }
                    }
                    // r393: room for the navigation bar, so the last row is not under it.
                    MenuBottomInset()
                }
            }

            if (apiProfiles.isEmpty()) {
                Text(
                    text = "Add at least one API profile before summarizing a chat.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            apiProfiles.forEachIndexed { index, profile ->
                Surface(
                    shape = MaterialTheme.shapes.large,
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TextField(
                                value = profile.name,
                                onValueChange = { value -> updateProfile(profile.id) { it.copy(name = value) } },
                                label = { Text("API #${index + 1} profile name") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = profile.enabled,
                                onCheckedChange = { value -> updateProfile(profile.id) { it.copy(enabled = value) } }
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                OutlinedButton(
                                    onClick = { showProviderMenuFor = profile.id },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(CompressionSettings.presetById(profile.providerId)?.label ?: "Custom provider") }
                                DropdownMenu(
                                    expanded = showProviderMenuFor == profile.id,
                                    onDismissRequest = { showProviderMenuFor = null }
                                ) {
                                    CompressionSettings.PRESETS.forEach { preset ->
                                        DropdownMenuItem(
                                            text = { Text(preset.label) },
                                            onClick = {
                                                updateProfile(profile.id) {
                                                    val shouldRename = it.name == CompressionSettings.presetById(it.providerId)?.label
                                                    it.copy(
                                                        name = if (shouldRename) preset.label else it.name,
                                                        providerId = preset.id,
                                                        providerFormat = preset.providerFormat,
                                                        baseUrl = preset.baseUrl,
                                                        apiKey = "",
                                                        modelName = preset.modelName
                                                    )
                                                }
                                                showProviderMenuFor = null
                                            }
                                        )
                                    }
                                    // r393: room for the navigation bar, so the last row is not under it.
                                    MenuBottomInset()
                                }
                            }
                            OutlinedButton(onClick = { moveProfile(index, index - 1) }, enabled = index > 0) { Text("↑") }
                            OutlinedButton(onClick = { moveProfile(index, index + 1) }, enabled = index < apiProfiles.lastIndex) { Text("↓") }
                            TextButton(onClick = { apiProfiles = apiProfiles.filterNot { it.id == profile.id } }) { Text("Remove") }
                        }

                        // r155: a provider the user has not keyed yet links to the page that issues the key,
                        // because "add a profile" without "here is where the key comes from" is where a user
                        // who is not paying gives up.
                        val presetForProfile = CompressionSettings.presetById(profile.providerId)
                        if (presetForProfile != null && presetForProfile.keyUrl.isNotBlank() && profile.apiKey.isBlank()) {
                            val uriHandler = LocalUriHandler.current
                            TextButton(onClick = { uriHandler.openUri(presetForProfile.keyUrl) }) {
                                Text(
                                    text = if (presetForProfile.freeTier) "Free tier · get a key" else "Get a key",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }

                        OutlinedTextField(
                            value = profile.baseUrl,
                            onValueChange = { value -> updateProfile(profile.id) { it.copy(baseUrl = value) } },
                            label = { Text("Base URL") },
                            placeholder = { Text("https://provider.example/v1") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = profile.apiKey,
                            onValueChange = { value -> updateProfile(profile.id) { it.copy(apiKey = value) } },
                            label = { Text("API key") },
                            visualTransformation = if (profile.id in showApiKeyProfiles) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        showApiKeyProfiles = if (profile.id in showApiKeyProfiles) {
                                            showApiKeyProfiles - profile.id
                                        } else {
                                            showApiKeyProfiles + profile.id
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (profile.id in showApiKeyProfiles) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = if (profile.id in showApiKeyProfiles) "Hide API key" else "Show API key"
                                    )
                                }
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = profile.modelName,
                            onValueChange = { value -> updateProfile(profile.id) { it.copy(modelName = value) } },
                            label = { Text("Model ID · type to search or enter manually") },
                            placeholder = { Text("${CompressionSettings.presetById(profile.providerId)?.modelName.orEmpty()}") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        val matchingModels = modelCatalog[profile.id].orEmpty().filter { model ->
                            profile.modelName.isBlank() || model.contains(profile.modelName.trim(), ignoreCase = true)
                        }
                        if (matchingModels.isNotEmpty()) {
                            Text(
                                text = "${matchingModels.size} matching supported models · select one or keep your manual model ID",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                matchingModels.take(8).forEach { model ->
                                    TextButton(
                                        onClick = { updateProfile(profile.id) { it.copy(modelName = model) } },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(model, modifier = Modifier.fillMaxWidth())
                                    }
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    loadingModelProfiles = loadingModelProfiles + profile.id
                                    modelFetchMessages = modelFetchMessages - profile.id
                                    onFetchModels(profile) { result, error ->
                                        loadingModelProfiles = loadingModelProfiles - profile.id
                                        when (result) {
                                            is SupportedModelsResult.Success -> {
                                                modelCatalog = modelCatalog + (profile.id to result.models)
                                                modelFetchMessages = modelFetchMessages + (profile.id to "Found ${result.models.size} models")
                                            }
                                            is SupportedModelsResult.Error -> {
                                                modelFetchMessages = modelFetchMessages + (profile.id to result.message)
                                            }
                                            null -> {
                                                modelFetchMessages = modelFetchMessages + (profile.id to (error ?: "Model discovery failed."))
                                            }
                                        }
                                    }
                                },
                                enabled = profile.id !in loadingModelProfiles
                            ) {
                                Text(if (profile.id in loadingModelProfiles) "Loading models…" else "Fetch Supported Models")
                            }
                            OutlinedButton(
                                onClick = {
                                    testingProfiles = testingProfiles + profile.id
                                    connectionTestMessages = connectionTestMessages - profile.id
                                    onTestConnection(profile) { result ->
                                        testingProfiles = testingProfiles - profile.id
                                        connectionTestMessages = connectionTestMessages + (profile.id to result)
                                    }
                                },
                                enabled = profile.id !in testingProfiles
                            ) {
                                Text(if (profile.id in testingProfiles) "Testing…" else "Test Connection")
                            }
                        }
                        modelFetchMessages[profile.id]?.let { message ->
                            Text(message, style = MaterialTheme.typography.bodySmall)
                        }
                        connectionTestMessages[profile.id]?.let { result ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = if (result.ok) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = result.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (result.ok) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = "Compression budget",
                style = MaterialTheme.typography.labelLarge
            )

            Surface(
                shape = MaterialTheme.shapes.large,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                OutlinedTextField(
                    value = chunkSizeText,
                    onValueChange = { input ->
                        chunkSizeText = input.filter { it.isDigit() }
                    },
                    label = { Text("Chunk Size (characters)") },
                    supportingText = {
                        Text("Long transcripts exceeding this threshold split along turn boundaries.")
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = targetBudgetText,
                    onValueChange = { input ->
                        targetBudgetText = input.filter { it.isDigit() }
                    },
                    label = { Text("Target Handoff Budget (characters)") },
                    supportingText = {
                        val estTokens = ((targetBudgetText.toIntOrNull()
                            ?: CompressionSettings.DEFAULT_TARGET_BUDGET_CHARS) / 3.8).toInt()
                        Text("Adaptive Cline/Roo token budget (4,000–60,000 chars · ~$estTokens tokens) so briefs fit destination quotas without truncation.")
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = verbatimTailText,
                    onValueChange = { input ->
                        verbatimTailText = input.filter { it.isDigit() }
                    },
                    label = { Text("Verbatim Tail Window (turns)") },
                    supportingText = {
                        Text("Operit Tier-2 recent turns kept 100% untouched at the bottom (2–12 turns; adapts down automatically if budget is tight).")
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                }
            }

            }

            SettingsGroupHeader(
                group = SettingsCatalog.group(SettingsGroupId.CAPTURE),
                stateLine = SettingsCatalog.stateLine(SettingsGroupId.CAPTURE, groupState),
                expanded = SettingsGroupId.CAPTURE.storageId in openGroups,
                appLanguage = appLanguage,
                onToggle = { toggleGroup(SettingsGroupId.CAPTURE) }
            )
            if (SettingsGroupId.CAPTURE.storageId in openGroups) {

            Text(
                text = "Extraction mode",
                style = MaterialTheme.typography.labelLarge
            )

            Surface(
                shape = MaterialTheme.shapes.large,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ExtractionMode.entries.forEach { option ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = extractionMode == option,
                                    role = Role.RadioButton,
                                    onClick = { extractionMode = option }
                                ),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            RadioButton(
                                selected = extractionMode == option,
                                onClick = null
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = option.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = option.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    Text(
                        text = "Used by Save and by Extract & Transfer. The saved file records which " +
                            "path produced it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            }

            SettingsGroupHeader(
                group = SettingsCatalog.group(SettingsGroupId.SENDING),
                stateLine = SettingsCatalog.stateLine(SettingsGroupId.SENDING, groupState),
                expanded = SettingsGroupId.SENDING.storageId in openGroups,
                appLanguage = appLanguage,
                onToggle = { toggleGroup(SettingsGroupId.SENDING) }
            )
            if (SettingsGroupId.SENDING.storageId in openGroups) {

            SettingsCard {
                SettingsChoiceRow(
                    title = "Pages kept in memory",
                    description = "How many services stay loaded at once. More is faster switching and more memory; the oldest page is unloaded first and comes back when you return to it.",
                    options = DisplaySettings.KEEP_ALIVE_CHOICES.map { it.toString() },
                    selectedIndex = DisplaySettings.keepAliveIndex(maxKeepAliveWebViews),
                    onSelect = { index -> onChangeMaxKeepAlive(DisplaySettings.KEEP_ALIVE_CHOICES[index]) }
                )
            }

            Text(
                text = "What happens when a provider refuses, is rate limited, or runs out of quota.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Surface(
                shape = MaterialTheme.shapes.large,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Auto-Continue to Same-Provider Account (#1 \u2192 #2)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Only rotates to another non-cooldown slot of the exact same AI provider and auto-clicks Send. Never switches providers automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = autoContinueSameProvider,
                        onCheckedChange = { autoContinueSameProvider = it }
                    )
                }
            }

            Text(
                text = "Provider status",
                style = MaterialTheme.typography.labelLarge
            )

            Text(
                text = "What the app has learned by being refused. A provider that is out of quota or rate limited is skipped until it is due back.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // r189: free-only mode removes providers from the list, and a shorter list with no reason beside it reads
            // as "the app forgot my providers". The count comes from the same rule the chain uses (r178), so the
            // sentence cannot disagree with what a request will actually do.

            Surface(
                shape = MaterialTheme.shapes.large,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                run {
                    val skipped = com.multiai.browser.data.settings.CompressionSettings
                        .freeOnlySkippedCount(currentSettings)
                    if (skipped > 0) {
                        Text(
                            text = if (skipped == 1) {
                                "Free-only mode is on, so 1 configured provider is left out of this list."
                            } else {
                                "Free-only mode is on, so $skipped configured providers are left out of this list."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                run {
                    val context = LocalContext.current
                    val cooldowns = remember {
                        com.multiai.browser.data.settings.ProviderCooldowns(
                            java.io.File(context.filesDir, "provider-cooldowns.tsv")
                        )
                    }
                    // r177: the state text is a countdown ("again in about 12 min"), so it has to be recomputed while
                    // the screen is open — read once, it froze at the number it had when the screen opened, and a
                    // provider that had come back stayed red until the user left and returned. A cooldown really
                    // does change only when a request fails, but the *remaining* time changes every second.
                    var now by remember { mutableStateOf(System.currentTimeMillis()) }
                    LaunchedEffect(Unit) {
                        while (true) {
                            kotlinx.coroutines.delay(30_000)
                            now = System.currentTimeMillis()
                        }
                    }
                    val endpoints = remember(currentSettings) {
                        CompressionSettings.failoverChain(currentSettings)
                    }
                    if (endpoints.isEmpty()) {
                        Text(
                            text = "No provider is configured yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        // r163: numbered in the order the request will actually walk them, so the screen answers
                        // "which one is tried first" and not only "which ones are configured".
                        cooldowns.statusRows(endpoints, now).forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "${row.position}.",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = row.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    // r183: a ready provider that answered last says so, because it is first in the
                                    // walk for that reason and the screen used to leave the reason implicit.
                                    text = row.state ?: row.lastGoodLabel(now) ?: "ready",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (row.ready) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    }
                                )
                                // r186: a resting provider can be cleared by hand. A 402 with no Retry-After is kept
                                // until something replaces it, and the user often knows the quota has reset before
                                // the app does. Until now the only way out was clearing every provider's record.
                                if (!row.ready) {
                                    TextButton(onClick = {
                                        cooldowns.clearFor(row.baseUrl)
                                        now = System.currentTimeMillis()
                                    }) {
                                        Text("Try again", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                    }
                }
                }
            }

            }

            SettingsGroupHeader(
                group = SettingsCatalog.group(SettingsGroupId.SPENDING),
                stateLine = SettingsCatalog.stateLine(SettingsGroupId.SPENDING, groupState),
                expanded = SettingsGroupId.SPENDING.storageId in openGroups,
                appLanguage = appLanguage,
                onToggle = { toggleGroup(SettingsGroupId.SPENDING) }
            )
            if (SettingsGroupId.SPENDING.storageId in openGroups) {

            Text(
                text = "A promise about money, checked before every request leaves the app.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Surface(
                shape = MaterialTheme.shapes.large,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Free-only mode",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = com.multiai.browser.data.settings.CompressionSettings.freeOnlyRuleSentence() +
                                " This is the promise checked before a request leaves the app, not the list " +
                                "filter in Summary.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = freeOnlyMode,
                        onCheckedChange = { freeOnlyMode = it }
                    )
                }
            }

            }

            SettingsGroupHeader(
                group = SettingsCatalog.group(SettingsGroupId.TOOLS),
                stateLine = SettingsCatalog.stateLine(SettingsGroupId.TOOLS, groupState),
                expanded = SettingsGroupId.TOOLS.storageId in openGroups,
                appLanguage = appLanguage,
                onToggle = { toggleGroup(SettingsGroupId.TOOLS) }
            )
            if (SettingsGroupId.TOOLS.storageId in openGroups) {
            Surface(
                shape = MaterialTheme.shapes.large,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Let the summarizer read the active tab's address",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Off by default. When on, the summarizer may ask for the address and title of the tab you have open, and every request shows you what it asked for before anything is read. It cannot click, type, navigate or download. With this off, requests are sent exactly as they were before this setting existed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = toolCallingEnabled,
                        onCheckedChange = { toolCallingEnabled = it }
                    )
                }
            }

            Surface(
                shape = MaterialTheme.shapes.large,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Let a web page ask for the page it is in",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Off by default. When on, the message the app types into a provider's page starts with a short block of instructions telling that page's model it may ask for the address and title of the chat being transferred, or ask the app to search the web for it (up to five results, through a search page that needs no account). Every message is typed into the box and never sent: you read it in the composer and press Send yourself. With this off, the message is exactly the one the app typed before this setting existed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = inPageToolsEnabled,
                        onCheckedChange = { inPageToolsEnabled = it }
                    )
                }
            }

            Surface(
                shape = MaterialTheme.shapes.large,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Send the chat's full address, not just its site",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Off by default, and off is the safe answer: a chat's full address can identify which conversation it is, and the provider receiving the tool result has no use for it. Turning this on sends the whole address anyway.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = inPageToolFullUrlEnabled,
                        onCheckedChange = { inPageToolFullUrlEnabled = it }
                    )
                }
            }

            Surface(
                shape = MaterialTheme.shapes.large,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Remote MCP server",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Connect to a server that speaks MCP over HTTP and its tools join the switch above, behind the same approval. Nothing is connected until you press Connect, and its tools are only declared when that switch is on.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = mcpUrl,
                        onValueChange = { mcpUrl = it },
                        label = { Text("Server URL") },
                        placeholder = { Text("https://example.com/mcp") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { mcpTransportName = "streamable-http" },
                            enabled = mcpTransportName != "streamable-http"
                        ) { Text("Streamable HTTP") }
                        OutlinedButton(
                            onClick = { mcpTransportName = "sse" },
                            enabled = mcpTransportName != "sse"
                        ) { Text("SSE") }
                    }
                    Text(
                        text = "stdio is not supported in this build yet: an Android child process needs the server shipped as a native library, which is an ABI choice nobody has agreed to.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { onConnectMcp(mcpUrl, mcpTransportName) },
                            enabled = mcpUrl.isNotBlank()
                        ) { Text("Connect") }
                        OutlinedButton(onClick = onDisconnectMcp) { Text("Disconnect") }
                    }
                    if (mcpStatusMessage.isNotBlank()) {
                        Text(mcpStatusMessage, style = MaterialTheme.typography.bodySmall)
                    }
                    if (mcpToolNames.isNotEmpty()) {
                        Text(
                            text = mcpToolNames.joinToString(", "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    HorizontalDivider()
                    Text(
                        text = "Marketplace",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Loads a list from an address you trust. Nothing is bundled with the app: the list is data from outside it, and installing an entry only fills in the server URL above. Nothing connects until you press Connect.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = marketUrl,
                        onValueChange = { marketUrl = it },
                        label = { Text("Marketplace list URL") },
                        placeholder = { Text("https://example.com/mcp-servers.json") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = { onLoadMcpMarket(marketUrl) },
                        enabled = marketUrl.isNotBlank()
                    ) { Text("Load list") }
                    if (mcpMarketStatus.isNotBlank()) {
                        Text(mcpMarketStatus, style = MaterialTheme.typography.bodySmall)
                    }
                    mcpMarketEntries.forEach { entry ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = McpMarketLine.describe(entry, mcpMarketCatalogUrl),
                                style = MaterialTheme.typography.bodySmall
                            )
                            when {
                                !entry.isRemote -> OutlinedButton(
                                    onClick = { },
                                    enabled = false
                                ) { Text("Not supported here") }
                                McpMarketInstall.isInstalled(currentSettings.mcpServerUrl, entry) -> Text(
                                    text = "Installed",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                else -> OutlinedButton(
                                    onClick = { onInstallMcpMarket(entry.id) }
                                ) { Text("Install") }
                            }
                        }
                    }
                }
            }

            }

            SettingsGroupHeader(
                group = SettingsCatalog.group(SettingsGroupId.MEMORY),
                stateLine = SettingsCatalog.stateLine(SettingsGroupId.MEMORY, groupState),
                expanded = SettingsGroupId.MEMORY.storageId in openGroups,
                appLanguage = appLanguage,
                onToggle = { toggleGroup(SettingsGroupId.MEMORY) }
            )
            if (SettingsGroupId.MEMORY.storageId in openGroups) {
            Surface(
                shape = MaterialTheme.shapes.large,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Memory",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Notes you asked the app to remember. They live in this app's own database and are shown to a provider only as part of a request you started. Everything stored is listed below, and you can delete any of it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = memoryDraft,
                        onValueChange = { memoryDraft = it },
                        label = { Text("Something to remember") },
                        singleLine = false,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                onRememberMemory(memoryDraft)
                                memoryDraft = ""
                            },
                            enabled = memoryDraft.isNotBlank()
                        ) { Text("Remember this") }
                        OutlinedButton(
                            onClick = onForgetAllMemories,
                            enabled = memories.isNotEmpty()
                        ) { Text("Delete all") }
                    }
                    if (memoryStatus.isNotBlank()) {
                        Text(memoryStatus, style = MaterialTheme.typography.bodySmall)
                    }
                    if (memories.isEmpty()) {
                        Text(
                            text = "Nothing is stored yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    memories.forEach { memory ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(memory.content, style = MaterialTheme.typography.bodySmall)
                            Text(
                                text = MemoryContext.provenanceOf(memory),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(onClick = { onForgetMemory(memory.id) }) { Text("Delete") }
                        }
                    }
                }
            }

            }

            SettingsGroupHeader(
                group = SettingsCatalog.group(SettingsGroupId.APPEARANCE),
                stateLine = SettingsCatalog.stateLine(SettingsGroupId.APPEARANCE, groupState),
                expanded = SettingsGroupId.APPEARANCE.storageId in openGroups,
                appLanguage = appLanguage,
                onToggle = { toggleGroup(SettingsGroupId.APPEARANCE) }
            )
            if (SettingsGroupId.APPEARANCE.storageId in openGroups) {

            SettingsCard {
                SettingsChoiceRow(
                    title = AppStrings.tr(appLanguage, "Language", "اللغة / Language"),
                    description = AppStrings.tr(
                        appLanguage,
                        "App interface language and RTL layout.",
                        "لغة واجهة التطبيق واتجاه العرض من اليمين لليسار."
                    ),
                    options = AppLanguage.values().map { it.label },
                    selectedIndex = AppLanguage.values()
                        .indexOf(appLanguage)
                        .coerceAtLeast(0),
                    onSelect = { index ->
                        onChangeAppLanguage(AppLanguage.values()[index])
                    }
                )
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                SettingsChoiceRow(
                    title = AppStrings.tr(appLanguage, "Page text size", "حجم خط الصفحات"),
                    description = AppStrings.tr(
                        appLanguage,
                        "How large a page's own text is drawn, on every service.",
                        "نسبة تكبير النصوص داخل صفحات المواقع المفتوحة."
                    ),
                    options = DisplaySettings.TEXT_ZOOM_CHOICES.map { "$it%" },
                    selectedIndex = DisplaySettings.textZoomIndex(webTextZoomPercent),
                    onSelect = { index -> onChangeWebTextZoom(DisplaySettings.TEXT_ZOOM_CHOICES[index]) }
                )
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                SettingsRow(
                    title = AppStrings.tr(appLanguage, "Dynamic Colors (Material You)", "الألوان الديناميكية (Material You)"),
                    description = AppStrings.tr(
                        appLanguage,
                        "Adapt app accent palette from your Android wallpaper on Android 12+.",
                        "تكييف ألوان التطبيق تلقائياً مع خلفية الهاتف."
                    )
                ) {
                    Switch(
                        checked = dynamicColorEnabled,
                        onCheckedChange = onToggleDynamicColor
                    )
                }
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                SettingsRow(
                    title = AppStrings.tr(appLanguage, "Dark Mode for Websites", "الوضع الداكن للمواقع"),
                    description = AppStrings.tr(
                        appLanguage,
                        "Enforces WebView algorithmic darkening, #121212 surface, and native site dark themes.",
                        "فرض الوضع الداكن على واجهات المواقع وسطوح المتصفح."
                    )
                ) {
                    Switch(
                        checked = darkModeForWebsites,
                        onCheckedChange = onToggleDarkModeForWebsites
                    )
                }
            }

            SettingsCard {
                SettingsRow(
                    title = AppStrings.tr(appLanguage, "Hide preview in Recents (FLAG_SECURE)", "إخفاء المعاينة ومنع التصوير (FLAG_SECURE)"),
                    description = AppStrings.tr(
                        appLanguage,
                        "Blocks screenshots and blurs app preview in Android Recents.",
                        "يمنع أخذ لقطات شاشة ويخفي محتوى التطبيق في قائمة التطبيقات المفتوحة."
                    )
                ) {
                    Switch(
                        checked = privacyHideRecentsEnabled,
                        onCheckedChange = onTogglePrivacyHideRecents
                    )
                }
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                SettingsRow(
                    title = AppStrings.tr(appLanguage, "App lock (Biometric / Device PIN)", "قفل التطبيق (البصمة / رمز الهاتف)"),
                    description = AppStrings.tr(
                        appLanguage,
                        "Require fingerprint, face, or device PIN when returning to Multi-AI.",
                        "طلب البصمة أو رمز القفل عند فتح أو العودة للتطبيق."
                    )
                ) {
                    Switch(
                        checked = privacyScreenLockEnabled,
                        onCheckedChange = onTogglePrivacyScreenLock
                    )
                }
            }

            // r403/r405: the kept-light list with per-host removal beside Clear.
            SettingsCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = AppStrings.tr(appLanguage, "Sites kept light", "مواقع مستثناة من الوضع الداكن"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = if (keptLightHosts.isEmpty()) {
                                    "No site is kept light. Keep this site light, in the menu, adds the page you are on."
                                } else {
                                    "Dark mode is off on these sites. Tap a host to re-enable dark mode."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (keptLightHosts.isNotEmpty()) {
                            TextButton(onClick = onClearKeptLightHosts) { Text("Clear") }
                        }
                    }
                    keptLightHosts.forEach { host ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = host,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { onRemoveKeptLightHost(host) }) {
                                Text("Remove")
                            }
                        }
                    }
                }
            }

            // r351: the prompt library. A prompt is a title and its text; insert puts it in the page's own
            // input and sends nothing, and delete is immediate because the text is the person's own.
            Text(
                text = "Prompt library",
                style = MaterialTheme.typography.labelLarge
            )
            Surface(
                shape = MaterialTheme.shapes.large,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Saved prompts are inserted into the active tab's own input. Inserting sends " +
                            "nothing: you still press send.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    savedPrompts.forEachIndexed { index, prompt ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = prompt.title,
                                onValueChange = { value ->
                                    onChangeSavedPrompts(
                                        savedPrompts.toMutableList().also {
                                            it[index] = prompt.copy(title = value)
                                        }
                                    )
                                },
                                label = { Text("Title") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = prompt.text,
                                onValueChange = { value ->
                                    onChangeSavedPrompts(
                                        savedPrompts.toMutableList().also {
                                            it[index] = prompt.copy(text = value)
                                        }
                                    )
                                },
                                label = { Text("Prompt") },
                                minLines = 3,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = { onInsertPrompt(prompt) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Insert", maxLines = 1)
                                }
                                TextButton(onClick = {
                                    onChangeSavedPrompts(
                                        savedPrompts.toMutableList().also { it.removeAt(index) }
                                    )
                                }) {
                                    Text("Delete")
                                }
                            }
                        }
                    }
                    TextButton(onClick = {
                        onChangeSavedPrompts(
                            savedPrompts + com.multiai.browser.data.settings.SavedPrompt(
                                id = "prompt_" + System.currentTimeMillis(),
                                title = "",
                                text = ""
                            )
                        )
                    }) {
                        Text("Add a prompt")
                    }
                }
            }

            // r350: per-site stylesheet and script. Off by default: the list starts empty, a new row starts
            // with both fields empty, and nothing is injected for a host until its row is switched on.
            Text(
                text = "Site styles and scripts",
                style = MaterialTheme.typography.labelLarge
            )
            Surface(
                shape = MaterialTheme.shapes.large,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "A script added here runs inside the page, with the page's own access: it can " +
                            "read what that site shows you and act as you on it. Only add a script you have " +
                            "read yourself. A stylesheet only changes how the page looks.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    siteScripts.forEachIndexed { index, entry ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = entry.host,
                                    onValueChange = { value ->
                                        onChangeSiteScripts(
                                            siteScripts.toMutableList().also { it[index] = entry.copy(host = value) }
                                        )
                                    },
                                    label = { Text("Host") },
                                    placeholder = { Text("example.com or *.example.com") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                Switch(
                                    checked = entry.enabled,
                                    onCheckedChange = { value ->
                                        onChangeSiteScripts(
                                            siteScripts.toMutableList().also { it[index] = entry.copy(enabled = value) }
                                        )
                                    }
                                )
                                TextButton(onClick = {
                                    onChangeSiteScripts(siteScripts.toMutableList().also { it.removeAt(index) })
                                }) {
                                    Text("Remove")
                                }
                            }
                            OutlinedTextField(
                                value = entry.css,
                                onValueChange = { value ->
                                    onChangeSiteScripts(
                                        siteScripts.toMutableList().also { it[index] = entry.copy(css = value) }
                                    )
                                },
                                label = { Text("Stylesheet (optional)") },
                                minLines = 2,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = entry.js,
                                onValueChange = { value ->
                                    onChangeSiteScripts(
                                        siteScripts.toMutableList().also { it[index] = entry.copy(js = value) }
                                    )
                                },
                                label = { Text("Script (optional, runs with the page's access)") },
                                minLines = 2,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    TextButton(onClick = {
                        onChangeSiteScripts(
                            siteScripts + com.multiai.browser.data.settings.SiteScript(host = "", enabled = false)
                        )
                    }) {
                        Text("Add a site")
                    }
                }
            }

            Text(
                text = "Sign-in",
                style = MaterialTheme.typography.labelLarge
            )

            SettingsCard {
                SettingsRow(
                    title = "Google Sign-In Workaround",
                    description = "Hides the WebView from the user agent so Google sign-in sometimes gets through Gemini. It is not a supported path: it fails on some accounts and can stop working at any time. Off sends an honest user agent. Applies on each tab's next page load."
                ) {
                    Switch(
                        checked = googleUaSpoofEnabled,
                        onCheckedChange = onToggleGoogleUaSpoof
                    )
                }
            }

            }

            SettingsGroupHeader(
                group = SettingsCatalog.group(SettingsGroupId.DIAGNOSTICS),
                stateLine = SettingsCatalog.stateLine(SettingsGroupId.DIAGNOSTICS, groupState),
                expanded = SettingsGroupId.DIAGNOSTICS.storageId in openGroups,
                appLanguage = appLanguage,
                onToggle = { toggleGroup(SettingsGroupId.DIAGNOSTICS) }
            )
            if (SettingsGroupId.DIAGNOSTICS.storageId in openGroups) {

            SettingsCard {
                SettingsActionRow(
                    title = AppStrings.tr(appLanguage, "Clear all cache", "مسح كل الكاش وبيانات المواقع"),
                    description = "Cookies, local storage and the page cache for every site. Your tabs, briefs and memories are not touched.",
                    actionLabel = AppStrings.tr(appLanguage, "Clear", "مسح"),
                    onClick = onClearAllCache
                )
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                // r275: the backup rows. The description says the one thing a user must know before saving one.
                SettingsActionRow(
                    title = AppStrings.tr(appLanguage, "Back up settings", "نسخ احتياطي للإعدادات"),
                    description = "Every setting, both provider lists and the API keys, in one text file. It contains your API keys in clear text, so save it somewhere you trust and not in a shared folder.",
                    actionLabel = AppStrings.tr(appLanguage, "Save", "حفظ"),
                    onClick = { backupLauncher.launch(SettingsBackupCodec.FILE_NAME) }
                )
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                SettingsActionRow(
                    title = AppStrings.tr(appLanguage, "Restore settings", "استعادة الإعدادات"),
                    description = "Replaces every setting on this screen, both provider lists, the display settings and the sign-in exceptions with what is in the file. It asks first, and it refuses a file it does not fully understand.",
                    actionLabel = AppStrings.tr(appLanguage, "Restore", "استعادة"),
                    onClick = { restoreLauncher.launch(arrayOf("text/plain", "application/octet-stream")) }
                )
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                SettingsActionRow(
                    title = AppStrings.tr(appLanguage, "Export workspace JSON", "تصدير مساحة العمل (JSON)"),
                    description = "Saves Bookmarks, Prompts, Compare History, Arena Elo votes, Prompt Queue, Personas & UI preferences.",
                    actionLabel = AppStrings.tr(appLanguage, "Export", "تصدير"),
                    onClick = { workspaceExportLauncher.launch(com.multiai.browser.data.settings.WorkspaceDataBackupCodec.FILE_NAME) }
                )
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                SettingsActionRow(
                    title = AppStrings.tr(appLanguage, "Import workspace JSON", "استيراد مساحة العمل (JSON)"),
                    description = "Restores Bookmarks, Prompts, Compare History, Arena Leaderboard, Queue & Personas from a workspace JSON file.",
                    actionLabel = AppStrings.tr(appLanguage, "Import", "استيراد"),
                    onClick = { workspaceImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
                )
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                // r274: Reset Defaults left the footer with the footer. A destructive action belongs next to the
                // other repair actions, and it still asks before it wipes anything (r267).
                SettingsActionRow(
                    title = AppStrings.tr(appLanguage, "Reset all settings to defaults", "إعادة ضبط الإعدادات للوضع الافتراضي"),
                    description = "Puts every summariser setting back to how the app ships. It asks first.",
                    actionLabel = AppStrings.tr(appLanguage, "Reset", "ضبط"),
                    isDestructive = true,
                    onClick = { showResetConfirm = true }
                )
            }

            Text(
                text = "Diagnostic recording",
                style = MaterialTheme.typography.labelLarge
            )

            SettingsCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "Enable Diagnostic Logging",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Records extraction steps, JS calls, DOM state, and errors with timestamps.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = isDiagnosticRecording,
                            onCheckedChange = { enabled ->
                                if (enabled) {
                                    onStartDiagnosticRecording()
                                    Toast.makeText(context, "Diagnostic recording ON", Toast.LENGTH_SHORT).show()
                                } else {
                                    onStopDiagnosticRecording()
                                    Toast.makeText(context, "Diagnostic recording OFF", Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    }
                    
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDownloadDiagnosticLog,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Download Log")
                        }
                        
                        OutlinedButton(
                            onClick = onClearDiagnosticLog,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Clear")
                        }
                    }
                }
            }

            Text(
                text = "User agent exceptions",
                style = MaterialTheme.typography.labelLarge
            )

            Text(
                text = "Hosts listed here get the WebView's own user agent instead of the reduced " +
                    "Chrome one. Add a site here when it misbehaves with the Chrome string. " +
                    "Saved to filesDir/user_agent_exceptions.json and applied to every tab " +
                    "immediately.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedButton(
                onClick = { showUserAgentEditor = !showUserAgentEditor },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    if (showUserAgentEditor) "Hide User Agent Exceptions"
                    else "Edit User Agent Exceptions"
                )
            }

            if (showUserAgentEditor) {
                OutlinedTextField(
                    value = editableUserAgentJson,
                    onValueChange = {
                        editableUserAgentJson = it
                        userAgentErrorMessage = null
                    },
                    label = { Text("user_agent_exceptions.json") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 280.dp)
                )

                userAgentErrorMessage?.let { errorMsg ->
                    Text(
                        text = errorMsg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            editableUserAgentJson = onResetUserAgentExceptionsToDefaults()
                            userAgentErrorMessage = null
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Reset to Defaults")
                    }
                    Button(
                        onClick = {
                            userAgentErrorMessage =
                                onSaveUserAgentExceptionsJson(editableUserAgentJson)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save exceptions")
                    }
                }
            }

            Text(
                text = "Scraper selectors",
                style = MaterialTheme.typography.labelLarge
            )

            Text(
                text = "Live-edit filesDir/scraper_profiles.json (seeded from bundled assets) to fix changed AI provider CSS selectors without rebuilding the APK.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // r352: the remote provider catalogue. The status line is the repository's own answer about which
            // table is in use; the two buttons are a fetch and a way back.
            // r355: the sharing switch. Off by default, and with it off the share action does not exist in the
            // menu at all, so a person who never turns this on never sees the action.
            Text(
                text = "Share a conversation",
                style = MaterialTheme.typography.labelLarge
            )
            Text(
                text = if (shareEnabled) {
                    "On. Sharing is a menu action you confirm each time: the confirm names the conversation, how " +
                        "much text it is, and where it goes. This build has no share host yet, so the confirm " +
                        "says nothing will be uploaded."
                } else {
                    "Off. The share action is not in the menu at all. Turning this on adds it; it never shares " +
                        "anything by itself."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = { onSetSharingEnabled(true) },
                    enabled = !shareEnabled,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Turn sharing on")
                }
                OutlinedButton(
                    onClick = { onSetSharingEnabled(false) },
                    enabled = shareEnabled,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Turn sharing off")
                }
            }

            Text(
                text = "Provider catalogue",
                style = MaterialTheme.typography.labelLarge
            )
            Text(
                text = "A catalogue file can update how a provider's page is read, and can add a provider this " +
                    "build does not ship. It cannot change the address of a provider that already works here, " +
                    "and it carries no endpoint, no API address and no key: those are yours, in Handoff. " +
                    "Nothing is fetched until you paste an address and press refresh.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (catalogueStatus.isNotBlank()) {
                SettingsCard {
                    SettingsRow(title = "Live now", description = catalogueStatus) {}
                }
            }
            OutlinedTextField(
                value = catalogueUrl,
                onValueChange = onChangeCatalogueUrl,
                label = { Text("Catalogue address (https)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = onRefreshCatalogue,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Refresh catalogue")
                }
                OutlinedButton(
                    onClick = onClearCatalogue,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Back to shipped")
                }
            }

            // r325: the warning the app already produced and never showed. It sits above the editor button
            // because the editor is where the fix happens, and it disappears on its own once the file parses:
            // no dismissal, nothing stored, just the repository's own state rendered in their row shape.
            ConfigLoadWarning.sentence(configWarning)?.let { warningSentence ->
                SettingsCard {
                    SettingsRow(
                        title = ConfigLoadWarning.TITLE,
                        description = warningSentence
                    ) {}
                }
            }

            OutlinedButton(
                onClick = { showSelectorEditor = !showSelectorEditor },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    if (showSelectorEditor) "Hide Scraper Selectors Editor"
                    else "Edit Scraper Selectors"
                )
            }

            if (showSelectorEditor) {
                OutlinedTextField(
                    value = editableScraperJson,
                    onValueChange = {
                        editableScraperJson = it
                        selectorErrorMessage = null
                    },
                    label = { Text("scraper_profiles.json") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 220.dp, max = 360.dp)
                )

                selectorErrorMessage?.let { errorMsg ->
                    Text(
                        text = errorMsg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            editableScraperJson = onResetScraperProfilesToDefaults()
                            selectorErrorMessage = null
                            // r325: the reset writes the bundled file, so no rejection of the old one survives.
                            configWarning = null
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Reset to Defaults")
                    }
                    Button(
                        onClick = {
                            selectorErrorMessage = onSaveScraperProfilesJson(editableScraperJson)
                            // r325: a save that succeeded makes the old reason untrue, so the row goes with it.
                            if (selectorErrorMessage == null) configWarning = null
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save selectors")
                    }
                }
            }

            }

        }
    }

    if (pendingRestoreText != null) {
        AlertDialog(
            onDismissRequest = { pendingRestoreText = null },
            title = { Text("Restore settings from this file?") },
            text = {
                Text(
                    "This replaces every setting on this screen, the API profiles and their keys, the provider " +
                        "lists and favourites, the page size and keep-alive cap, the dark-mode exceptions and the " +
                        "UA exceptions. Nothing is merged and nothing is kept. If the file is not a complete " +
                        "backup from this app, nothing changes and it tells you why."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val text = pendingRestoreText
                    pendingRestoreText = null
                    if (text != null) {
                        val sentence = onRestoreSettingsBackup(text)
                        Toast.makeText(context, sentence, Toast.LENGTH_LONG).show()
                        // Every field here is seeded from the settings object, so the honest state after a
                        // restore is a fresh screen, the same as after a reset.
                        onNavigateBack()
                    }
                }) { Text("Restore") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestoreText = null }) { Text("Cancel") }
            }
        )
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("Reset every setting?") },
            text = {
                Text(
                    "Every setting on this screen goes back to its default: API profiles, budgets, " +
                        "switches, the MCP server and the summarizer tab. Your saved briefs, memory and " +
                        "the files on disk are not touched. This cannot be undone."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetConfirm = false
                        onResetDefaults()
                        // r274: every field on this screen is seeded from the settings object, so the honest way
                        // back from a reset is a fresh screen rather than stale local copies of the old values.
                        onNavigateBack()
                    }
                ) {
                    Text("Reset everything")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("Cancel") }
            }
        )
    }
}


/**
 * r265: one heading. It draws the group's title and, when the group is closed, one short line saying what
 * is inside it, so a collapsed settings screen is a list he can read rather than eight blind rows.
 *
 * The whole row is the target and the chevron is decoration: a header is not a control, it only opens and
 * closes, so the icon carries no content description of its own and the click label says which way it goes.
 */
@Composable
private fun SettingsGroupHeader(
    group: SettingsGroup,
    stateLine: String,
    expanded: Boolean,
    appLanguage: AppLanguage = AppLanguage.ENGLISH,
    onToggle: () -> Unit
) {
    val displayTitle = if (appLanguage == AppLanguage.ARABIC) {
        when (group.id) {
            SettingsGroupId.HANDOFF -> "التلخيص ونقل السياق"
            SettingsGroupId.CAPTURE -> "التقاط المحادثات"
            SettingsGroupId.SENDING -> "الإرسال والتبديل التلقائي"
            SettingsGroupId.SPENDING -> "الاستهلاك والنماذج المجانية"
            SettingsGroupId.TOOLS -> "الأدوات و MCP"
            SettingsGroupId.MEMORY -> "الذاكرة المحفوظة"
            SettingsGroupId.APPEARANCE -> "المظهر، اللغة والخصوصية"
            SettingsGroupId.DIAGNOSTICS -> "النسخ الاحتياطي والتشخيص"
        }
    } else {
        group.title
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                onClickLabel = if (expanded) "Collapse $displayTitle" else "Expand $displayTitle"
            ) { onToggle() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (stateLine.isNotBlank()) {
                    Text(
                        text = stateLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Icon(
                imageVector = if (expanded) {
                    Icons.Rounded.KeyboardArrowUp
                } else {
                    Icons.Rounded.KeyboardArrowDown
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}
