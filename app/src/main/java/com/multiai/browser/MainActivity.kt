package com.multiai.browser

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.view.WindowManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.multiai.browser.data.settings.AppLanguage
import com.multiai.browser.data.settings.AppStrings
import com.multiai.browser.data.share.IncomingIntentRules
import com.multiai.browser.notify.ReplyNotifier
import com.multiai.browser.ui.BrowserScreen
import com.multiai.browser.ui.BrowserViewModel
import com.multiai.browser.ui.theme.MultiAiBrowserTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val browserViewModel: BrowserViewModel by viewModels()
    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null
    private var pendingMarkdownExportContent: String? = null
    private var pendingMarkdownSuggestedName: String? = null
    private var lastAppliedDarkMode: Boolean? = null
    private var isPrivacyLocked by mutableStateOf(false)
    private var hasEverPausedWithLock = false
    // The keyguard/credential confirmation is a separate activity on API 28-29 (and the fallback on newer
    // versions). Pausing for it must not count as the app going to the background, or unlocking returns to
    // onResume with hasEverPausedWithLock set and immediately locks and launches the prompt again.
    private var credentialPromptInFlight = false

    private val deviceCredentialLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        credentialPromptInFlight = false
        if (result.resultCode == Activity.RESULT_OK) {
            isPrivacyLocked = false
        }
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uris = parseFileChooserResult(result.resultCode, result.data)
        fileUploadCallback?.onReceiveValue(uris)
        fileUploadCallback = null
    }

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        browserViewModel.onAudioRuntimePermissionResult(granted)
    }

    /**
     * r215: Android 13 and later drop notifications from an app that never asked. Asked once, on first
     * launch, with no explanation screen — the permission is the whole gate.
     */
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val createMarkdownDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        val content = pendingMarkdownExportContent
        val suggestedName = pendingMarkdownSuggestedName
        pendingMarkdownExportContent = null
        pendingMarkdownSuggestedName = null
        if (uri == null || content == null) {
            browserViewModel.onMarkdownDocumentSaved(
                saved = false,
                cancelled = (uri == null),
                suggestedName = suggestedName
            )
            return@registerForActivityResult
        }

        val writeResult = runCatching {
            contentResolver.openOutputStream(uri)?.use { stream ->
                stream.write(content.toByteArray(Charsets.UTF_8))
                stream.flush()
            } ?: error("Unable to open output stream for selected Markdown destination")
        }
        browserViewModel.onMarkdownDocumentSaved(
            saved = writeResult.isSuccess,
            cancelled = false,
            suggestedName = suggestedName,
            errorMessage = writeResult.exceptionOrNull()?.localizedMessage
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        
        // Hook uncaught exceptions into DiagnosticRecorder
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            // A coroutine would not get scheduled before the process dies, so this writes
            // synchronously and flushes the buffer to app-private storage.
            com.multiai.browser.scraper.DiagnosticRecorder.logSync(
                tag = "UNCAUGHT_EXCEPTION",
                message = "thread=${thread.name}",
                throwable = throwable
            )
            com.multiai.browser.scraper.DiagnosticRecorder.flushSyncToInternalFile(this)
            defaultHandler?.uncaughtException(thread, throwable)
        }
        
        applyNightMode(browserViewModel.uiState.value.darkModeForWebsites)

        browserViewModel.launchAudioPermissionPrompt = {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }

        // r390: the prompt is not sent at launch any more. It is sent the first time the app is about to post a
        // notice, which is when the person can tell what it is for; see BrowserViewModel.armReplyFinishedNotice.
        browserViewModel.launchNotificationPermissionPrompt = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !ReplyNotifier.canPost(this)) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }


        browserViewModel.launchCreateMarkdownDocument = { suggestedFileName, markdownContent ->
            pendingMarkdownSuggestedName = suggestedFileName
            pendingMarkdownExportContent = markdownContent
            createMarkdownDocumentLauncher.launch(suggestedFileName)
        }

        browserViewModel.launchSystemFileChooser = { callback, params ->
            fileUploadCallback?.onReceiveValue(null)
            fileUploadCallback = callback
            val intent = buildSystemFileChooserIntent(params)
            try {
                fileChooserLauncher.launch(intent)
                true
            } catch (_: Exception) {
                fileUploadCallback = null
                false
            }
        }

        if (IncomingIntentRules.shouldHandleOnCreate(savedInstanceState != null)) {
            handleIncomingIntent(intent)
        }
        if (browserViewModel.displaySettings.value.privacyScreenLockEnabled) {
            isPrivacyLocked = true
        }

        setContent {
            val uiState by browserViewModel.uiState.collectAsState()
            val displaySettings by browserViewModel.displaySettings.collectAsState()
            val layoutDirection = if (displaySettings.appLanguage == AppLanguage.ARABIC) {
                LayoutDirection.Rtl
            } else {
                LayoutDirection.Ltr
            }
            LaunchedEffect(uiState.darkModeForWebsites) {
                applyNightMode(uiState.darkModeForWebsites)
            }
            LaunchedEffect(displaySettings.privacyHideRecentsEnabled) {
                if (displaySettings.privacyHideRecentsEnabled) {
                    window.setFlags(
                        WindowManager.LayoutParams.FLAG_SECURE,
                        WindowManager.LayoutParams.FLAG_SECURE
                    )
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
            LaunchedEffect(displaySettings.privacyScreenLockEnabled) {
                if (!displaySettings.privacyScreenLockEnabled) {
                    isPrivacyLocked = false
                }
            }
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                MultiAiBrowserTheme(
                    darkTheme = uiState.darkModeForWebsites,
                    dynamicColor = displaySettings.dynamicColorEnabled
                ) {
                    if (isPrivacyLocked && displaySettings.privacyScreenLockEnabled) {
                        PrivacyLockGate(
                            language = displaySettings.appLanguage,
                            onUnlock = ::authenticateAppLock
                        )
                    } else {
                        BrowserScreen(viewModel = browserViewModel)
                    }
                }
            }
        }
    }

    private fun buildSystemFileChooserIntent(params: WebChromeClient.FileChooserParams?): Intent {
        val baseIntent = try {
            params?.createIntent()
        } catch (_: Exception) {
            null
        } ?: Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }

        if (params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
            baseIntent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }

        val rawAcceptTypes = params?.acceptTypes
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        if (rawAcceptTypes.isNotEmpty()) {
            val mappedMimes = rawAcceptTypes.flatMap { token ->
                when (token.lowercase()) {
                    ".md", ".markdown" -> listOf("text/markdown", "text/plain")
                    ".txt" -> listOf("text/plain")
                    ".json" -> listOf("application/json", "text/plain")
                    ".csv" -> listOf("text/csv", "text/plain")
                    ".pdf" -> listOf("application/pdf")
                    ".png" -> listOf("image/png")
                    ".jpg", ".jpeg" -> listOf("image/jpeg")
                    ".webp" -> listOf("image/webp")
                    ".kt", ".ts", ".js", ".py" -> listOf("text/plain")
                    else -> if (token.contains('/')) listOf(token) else emptyList()
                }
            }.distinct()
            if (mappedMimes.isNotEmpty()) {
                baseIntent.type = "*/*"
                baseIntent.putExtra(Intent.EXTRA_MIME_TYPES, mappedMimes.toTypedArray())
            }
        }
        return baseIntent
    }

    private fun parseFileChooserResult(resultCode: Int, data: Intent?): Array<Uri>? {
        val standard = WebChromeClient.FileChooserParams.parseResult(resultCode, data)
        if (standard != null && standard.isNotEmpty()) {
            return standard
        }
        if (resultCode != Activity.RESULT_OK || data == null) {
            return null
        }
        val clip = data.clipData
        if (clip != null && clip.itemCount > 0) {
            val list = buildList {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { add(it) }
                }
            }
            if (list.isNotEmpty()) return list.toTypedArray()
        }
        return data.data?.let { arrayOf(it) }
    }

    /**
     * Drives the system night mode for the app, which is what `prefers-color-scheme` inside the
     * WebViews reads. The old AppCompatDelegate call is gone: this activity is a ComponentActivity
     * with a platform theme, so it could never have restyled anything.
     */
    private fun applyNightMode(darkModeEnabled: Boolean) {
        if (lastAppliedDarkMode == darkModeEnabled) return
        lastAppliedDarkMode = darkModeEnabled
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
            uiModeManager?.setApplicationNightMode(
                if (darkModeEnabled) UiModeManager.MODE_NIGHT_YES
                else UiModeManager.MODE_NIGHT_AUTO
            )
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        browserViewModel.webViewPool.syncDarkModeSettings()
    }

    override fun onResume() {
        super.onResume()
        browserViewModel.setAppInForeground(true)
        browserViewModel.webViewPool.onHostResume()
        if (browserViewModel.displaySettings.value.privacyScreenLockEnabled && hasEverPausedWithLock) {
            isPrivacyLocked = true
        }
        if (isPrivacyLocked && browserViewModel.displaySettings.value.privacyScreenLockEnabled) {
            authenticateAppLock()
        }
    }

    override fun onPause() {
        if (browserViewModel.displaySettings.value.privacyScreenLockEnabled && !credentialPromptInFlight) {
            hasEverPausedWithLock = true
        }
        browserViewModel.setAppInForeground(false)
        browserViewModel.webViewPool.onHostPause()
        super.onPause()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        @Suppress("DEPRECATION")
        val shouldEvictBackgroundTabs = level != TRIM_MEMORY_UI_HIDDEN && (
            level == TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= TRIM_MEMORY_MODERATE
            )
        if (shouldEvictBackgroundTabs) {
            browserViewModel.webViewPool.evictBackgroundTabsOnLowMemory()
        }
    }

    override fun onDestroy() {
        fileUploadCallback?.onReceiveValue(null)
        fileUploadCallback = null
        browserViewModel.launchAudioPermissionPrompt = null
        browserViewModel.launchCreateMarkdownDocument = null
        browserViewModel.launchSystemFileChooser = null
        if (isFinishing && !isChangingConfigurations) {
            browserViewModel.webViewPool.destroyAll()
        }
        super.onDestroy()
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val tabId = intent.getStringExtra(ReplyNotifier.EXTRA_TAB_ID)?.takeIf { it.isNotBlank() }
        if (tabId != null) {
            browserViewModel.selectTab(tabId)
            return
        }
        when (intent.action) {
            IncomingIntentRules.ACTION_PROCESS_TEXT -> {
                val text = IncomingIntentRules.promptText(
                    action = intent.action,
                    subject = null,
                    text = null,
                    processText = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
                )
                if (text != null) browserViewModel.receiveExternalPromptText(text)
            }
            IncomingIntentRules.ACTION_SEND -> {
                val combined = IncomingIntentRules.promptText(
                    action = intent.action,
                    subject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT),
                    text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT),
                    processText = null
                )
                if (combined != null) browserViewModel.receiveExternalPromptText(combined)
            }
            IncomingIntentRules.ACTION_SHORTCUT_QUICK_SEND -> browserViewModel.openQuickSendBarFromShortcut()
            IncomingIntentRules.ACTION_SHORTCUT_COMPARE -> browserViewModel.openCompareDialog()
            IncomingIntentRules.ACTION_SHORTCUT_QUEUE -> browserViewModel.openPromptQueueDialog()
            IncomingIntentRules.ACTION_SHORTCUT_BOOKMARKS -> browserViewModel.openBookmarksDialog()
        }
    }

    private fun authenticateAppLock() {
        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (keyguard?.isDeviceSecure == false) {
            isPrivacyLocked = false
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val prompt = BiometricPrompt.Builder(this)
                    .setTitle(AppStrings.tr(browserViewModel.displaySettings.value.appLanguage, "Unlock Multi-AI Browser", "فتح متصفح الذكاء المتعدد"))
                    .setAllowedAuthenticators(
                        BiometricManager.Authenticators.BIOMETRIC_WEAK or
                            BiometricManager.Authenticators.DEVICE_CREDENTIAL
                    )
                    .build()
                prompt.authenticate(
                    CancellationSignal(),
                    mainExecutor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                            isPrivacyLocked = false
                        }
                    }
                )
            }.onFailure { launchKeyguardFallback(keyguard) }
        } else {
            launchKeyguardFallback(keyguard)
        }
    }

    @Suppress("DEPRECATION")
    private fun launchKeyguardFallback(keyguard: KeyguardManager?) {
        val km = keyguard ?: run {
            isPrivacyLocked = false
            return
        }
        val credIntent = km.createConfirmDeviceCredentialIntent(
            AppStrings.tr(browserViewModel.displaySettings.value.appLanguage, "Unlock Multi-AI Browser", "فتح متصفح الذكاء المتعدد"),
            AppStrings.tr(browserViewModel.displaySettings.value.appLanguage, "Verify identity to view your AI chats", "تحقق من هويتك للوصول للمحادثات")
        )
        if (credIntent != null) {
            credentialPromptInFlight = true
            runCatching { deviceCredentialLauncher.launch(credIntent) }.onFailure {
                credentialPromptInFlight = false
                isPrivacyLocked = false
            }
        } else {
            isPrivacyLocked = false
        }
    }
}

@Composable
private fun PrivacyLockGate(
    language: AppLanguage,
    onUnlock: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(48.dp)
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = AppStrings.tr(language, "Multi-AI is Locked", "التطبيق مقفول لحماية خصوصيتك"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = AppStrings.tr(
                    language,
                    "Authenticate with fingerprint or device PIN to access your AI sessions.",
                    "استخدم البصمة أو رمز القفل لفتح جلسات الذكاء الاصطناعي."
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(20.dp))
            Button(onClick = onUnlock) {
                Text(AppStrings.tr(language, "Unlock", "فتح القفل"))
            }
        }
    }
}
