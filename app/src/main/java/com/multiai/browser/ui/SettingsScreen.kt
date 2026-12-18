@file:OptIn(ExperimentalMaterial3Api::class)

package com.multiai.browser.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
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
import com.multiai.browser.data.settings.CompressionSettings
import com.multiai.browser.data.settings.PresetMenuEntry
import com.multiai.browser.data.settings.ExtractionMode
import com.multiai.browser.data.settings.ApiProfile
import com.multiai.browser.scraper.ConnectionTestResult
import com.multiai.browser.scraper.SupportedModelsResult

@Composable
fun SettingsScreen(
    currentSettings: CompressionSettings,
    darkModeForWebsites: Boolean,
    onToggleDarkModeForWebsites: (Boolean) -> Unit,
    googleUaSpoofEnabled: Boolean = true,
    onToggleGoogleUaSpoof: (Boolean) -> Unit = {},
    autoScrollCaptureEnabled: Boolean = true,
    onToggleAutoScrollCapture: (Boolean) -> Unit = {},
    scraperProfilesJson: String,
    onSaveScraperProfilesJson: (String) -> String?,
    onResetScraperProfilesToDefaults: () -> String,
    userAgentExceptionsJson: String = "",
    onSaveUserAgentExceptionsJson: (String) -> String? = { null },
    onResetUserAgentExceptionsToDefaults: () -> String = { "" },
    onSaveSettings: (CompressionSettings) -> Unit,
    onResetDefaults: () -> Unit,
    onNavigateBack: () -> Unit,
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
    modifier: Modifier = Modifier
) {
    var apiProfiles by remember(currentSettings) { mutableStateOf(currentSettings.apiProfiles) }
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
    var extractionMode by remember(currentSettings) {
        mutableStateOf(currentSettings.extractionMode)
    }
    var showApiKeyProfiles by remember { mutableStateOf(setOf<String>()) }
    var showSelectorEditor by remember { mutableStateOf(false) }
    var editableScraperJson by remember(scraperProfilesJson) { mutableStateOf(scraperProfilesJson) }
    var selectorErrorMessage by remember { mutableStateOf<String?>(null) }
    var showUserAgentEditor by remember { mutableStateOf(false) }
    var editableUserAgentJson by remember(userAgentExceptionsJson) {
        mutableStateOf(userAgentExceptionsJson)
    }
    var userAgentErrorMessage by remember { mutableStateOf<String?>(null) }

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

    BackHandler(onBack = onNavigateBack)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Settings",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Compression · WebView · Scraper",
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
                }
            )
        }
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
            // Transcript capture mode
            Text(
                text = "Transcript Capture",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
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

            // Diagnostic Recording Section
            Text(
                text = "Diagnostic Recording",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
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
            
            HorizontalDivider()
            
            Text(
                text = "WebView Appearance",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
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
                            text = "Dark Mode for Websites",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Enforces WebView algorithmic darkening, #121212 surface, and native site dark themes.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = darkModeForWebsites,
                        onCheckedChange = onToggleDarkModeForWebsites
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
                            text = "Auto-Scroll While Capturing",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Lets a capture walk the conversation to the top by itself instead of waiting " +
                                "for you to scroll. Off keeps every capture manual.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = autoScrollCaptureEnabled,
                        onCheckedChange = onToggleAutoScrollCapture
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
                            text = "Google Sign-In Workaround",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Hides the WebView from the user agent so Google sign-in sometimes gets through Gemini. It is not a supported path: it fails on some accounts and can stop working at any time. Off sends an honest user agent. Applies on each tab's next page load.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = googleUaSpoofEnabled,
                        onCheckedChange = onToggleGoogleUaSpoof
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

            HorizontalDivider()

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
                        text = "Refuses to send a request to a provider that is not free. Local models on this device always count as free.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = freeOnlyMode,
                    onCheckedChange = { freeOnlyMode = it }
                )
            }

            HorizontalDivider()

            Text(
                text = "Provider status",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "What the app has learned by being refused. A provider that is out of quota or rate limited is skipped until it is due back.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            // r189: free-only mode removes providers from the list, and a shorter list with no reason beside it reads
            // as "the app forgot my providers". The count comes from the same rule the chain uses (r178), so the
            // sentence cannot disagree with what a request will actually do.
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

            HorizontalDivider()

            Text(
                text = "API Summarization (No Cookies)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Summaries use only the enabled API profiles below. Profiles run in priority order and continue at the failed chunk when an API is rate limited or unavailable. API keys are stored in encrypted app preferences.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "API Profiles · priority order",
                style = MaterialTheme.typography.labelLarge
            )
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
                        text = "Free providers only",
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

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onResetDefaults,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Reset Defaults")
                }
                Button(
                    onClick = {
                        val parsedChunk = chunkSizeText.toIntOrNull()
                            ?: CompressionSettings.DEFAULT_CHUNK_SIZE_CHARS
                        val parsedBudget = targetBudgetText.toIntOrNull()
                            ?: CompressionSettings.DEFAULT_TARGET_BUDGET_CHARS
                        val parsedTailTurns = verbatimTailText.toIntOrNull()
                            ?: CompressionSettings.DEFAULT_VERBATIM_TAIL_TURNS
                        onSaveSettings(
                            CompressionSettings(
                                apiProfiles = apiProfiles,
                                extractionMode = extractionMode,
                                chunkSizeChars = parsedChunk,
                                targetBudgetChars = parsedBudget,
                                autoContinueSameProvider = autoContinueSameProvider,
                                freeOnlyMode = freeOnlyMode,
                                verbatimTailTurns = parsedTailTurns
                            )
                        )
                        onNavigateBack()
                    },
                    modifier = Modifier.weight(1.4f)
                ) {
                    Text("Save Settings")
                }
            }

            HorizontalDivider()

            Text(
                text = "User Agent Exceptions",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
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
                        Text("Save")
                    }
                }
            }

            HorizontalDivider()

            Text(
                text = "Edit Scraper Selectors",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Live-edit filesDir/scraper_profiles.json (seeded from bundled assets) to fix changed AI provider CSS selectors without rebuilding the APK.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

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
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Reset to Defaults")
                    }
                    Button(
                        onClick = {
                            selectorErrorMessage = onSaveScraperProfilesJson(editableScraperJson)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save")
                    }
                }
            }
        }
    }
}
