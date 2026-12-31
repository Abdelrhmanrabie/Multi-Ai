package com.multiai.browser.webview

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.ConsoleMessage
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebStorage
import androidx.webkit.ScriptHandler
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.multiai.browser.data.export.TranscriptExporter
import com.multiai.browser.data.local.BrowserDatabase
import com.multiai.browser.data.local.TabVisitedSitesRepository
import com.multiai.browser.data.catalog.ProviderEntry
import com.multiai.browser.scraper.DiagnosticRecorder
import com.multiai.browser.scraper.ScraperConfigRepository
import com.multiai.browser.scraper.TranscriptExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/** Outcome of a per-tab site-data clear or a Google sign-out. */
data class TabSiteDataClearResult(
    val domainsCleared: Int,
    val storageCleared: Boolean
)

/**
 * r390: what a download actually did. See [WebViewEventListener.onFileDownloaded].
 */
enum class FileDownloadOutcome { STARTED, SAVED_TO_DOWNLOADS, SAVED_INSIDE_APP_ONLY, FAILED }

interface WebViewEventListener {
    fun onTabUpdated(
        tabId: String,
        url: String,
        title: String?,
        isLoading: Boolean,
        progress: Int,
        canGoBack: Boolean,
        canGoForward: Boolean
    )

    fun onWebViewEvicted(tabId: String, savedUrl: String)

    fun onShowFileChooser(
        tabId: String,
        filePathCallback: ValueCallback<Array<Uri>>?,
        fileChooserParams: WebChromeClient.FileChooserParams?
    ): Boolean

    fun onOpenOAuthPopup(popupWebView: WebView)
    fun onCloseOAuthPopup(popupWebView: WebView)
    fun onQuotaLimitDetected(tabId: String, reason: String)

    /**
     * r257: whether the in-page tools switch is on. The document-start mechanism is gated on that switch
     * rather than a second one of its own: nothing visible is built on it yet, so a separate switch would
     * control a mechanism the user cannot see working. Default false so the mechanism is off unless a
     * caller says otherwise.
     */
    fun isDocumentStartEnabled(): Boolean = false

    /**
     * r257: said once per process when the device's WebView cannot run a document-start script. Default
     * no-op so an implementor that does not care about the line does not have to declare it.
     */
    fun onDocumentStartUnavailable(reason: String) {}

    /**
     * r394: what desktop mode actually achieved on the page that just loaded.
     *
     * The toggle used to change the user agent and say "Desktop enabled", which was true of the agent string and
     * false of the page: a responsive site lays itself out from the layout viewport, so it stayed mobile. This is
     * the page's own answer to "how wide did you lay out", reported so the toggle can say what happened instead of
     * what it intended.
     */
    fun onDesktopLayoutChecked(tabId: String, verdict: DesktopViewport.Verdict) = Unit

    /** A provider-side error that is not a quota state. Never a reason to move off the provider. */
    fun onTransientError(tabId: String, reason: String) = Unit
    fun onLongChatThresholdExceeded(tabId: String, charCount: Int)
    fun onChatLengthUpdated(tabId: String, charCount: Int)
    fun onDraftBackupAvailable(tabId: String, draftText: String?)
    fun onAudioPermissionRequested(request: PermissionRequest)

    /**
     * r390: how a download ended, in the four states the code can actually know.
     *
     * Before this round the listener was told a file name and nothing else, so every path - including the one
     * where the enqueue had just thrown - produced "Saved download to Downloads/<name>". A message may only say
     * what one of these four says, because each one is something this class has established:
     *
     * - [STARTED]: DownloadManager accepted the request. It has not finished, and may still fail; Android's own
     *   notification is what reports the outcome.
     * - [SAVED_TO_DOWNLOADS]: the bytes were written and the public Downloads row exists, which is
     *   [com.multiai.browser.data.export.ExportResult.publicDownloadUri] being non-null.
     * - [SAVED_INSIDE_APP_ONLY]: the bytes are in the app's own storage, and the Downloads copy could not be made.
     * - [FAILED]: nothing was written. [detail] says what stopped it, in words the person can read.
     */
    fun onFileDownloaded(fileName: String, outcome: FileDownloadOutcome, detail: String? = null)
    fun onMainFrameError(tabId: String, failingUrl: String, errorCode: Int, description: String)
    fun onMainFrameRecovered(tabId: String)
}

/**
 * Maintains an LRU-bounded pool of native [WebView] instances capped at [MAX_ACTIVE_WEBVIEWS] (2)
 * for mobile RAM & battery optimization.
 *
 * When a 3rd account slot is activated:
 * 1. The least-recently-used WebView's current URL and partitioned cookies are saved via
 *    [SessionIsolationManager].
 * 2. Its native Chromium view is detached and destroyed to reclaim RAM/battery immediately.
 * 3. Switching back transparently recreates and reloads that slot at its saved URL with its
 *    isolated cookie jar restored.
 */
class WebViewPool(
    private val appContext: Context,
    private val scraperConfigRepository: ScraperConfigRepository,
    private val transcriptExporter: TranscriptExporter,
    private val listener: WebViewEventListener,
    initialMaxActiveWebViews: Int = MAX_ACTIVE_WEBVIEWS,
    private val userAgentExceptions: com.multiai.browser.scraper.UserAgentExceptionsRepository =
        com.multiai.browser.scraper.UserAgentExceptionsRepository(appContext)
) {
    /**
     * r274: the keep-alive cap, changeable from Settings. It started life as a constructor constant, which is why
     * it is a var here rather than a val: the pool's eviction rules already read it on every trim, so a new cap
     * takes effect on the next trim instead of needing a second code path.
     */
    private var maxActiveWebViews: Int = initialMaxActiveWebViews.coerceAtLeast(MIN_ACTIVE_WEBVIEWS)

    /** r274: the reading size every page is loaded at, in percent. 100 is the page's own size. */
    private var textZoomPercent: Int = DEFAULT_TEXT_ZOOM_PERCENT

    private val tabVisitedSitesRepository =
        TabVisitedSitesRepository(BrowserDatabase.getInstance(appContext).tabVisitedSitesDao())
    private val siteDataCleaner = SiteDataCleaner()
    /**
     * Owned by the pool and drained in [destroyAll], so background work stops when the pool does
     * instead of outliving it the way GlobalScope did. Its children are cancelled rather than the
     * scope itself, so a pool that is reused after a teardown still records.
     */
    private val ioScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )
    private val instances = LinkedHashMap<String, WebView>()
    private val lruOrder = ArrayDeque<String>()
    private val tabProviders = LinkedHashMap<String, ProviderEntry>()
    private val tabDesktopModes = LinkedHashMap<String, Boolean>()
    private val tabLastKnownUrls = LinkedHashMap<String, String>()
    private val pausedTabIds = mutableSetOf<String>()
    private val destroyedTabIds = mutableSetOf<String>()
    private val pendingWebStorageRestoreTabs = mutableSetOf<String>()
    private val activePopups = Collections.newSetFromMap(WeakHashMap<WebView, Boolean>())
    private val closedPopups = Collections.newSetFromMap(WeakHashMap<WebView, Boolean>())
    private val blockedHostsByTab = ConcurrentHashMap<String, MutableSet<String>>()

    /**
     * r390: the dark-mode bridge of each live tab, so a settings change can forget the verdict it was holding.
     * Without that, a page whose last verdict was "unproven" would keep the WebView darkening off after dark mode
     * was switched back on, because the bridge would see the same verdict and skip the work.
     */
    private val darkModeBridges = ConcurrentHashMap<String, DarkModeBridge>()
    val sessionIsolationManager = SessionIsolationManager(appContext)

    /**
     * Per-account WebView profiles. Real isolation where the installed WebView supports it, and the
     * cookie-swapping fallback where it does not.
     */
    val accountProfiles = AccountProfiles()

    /** Tabs whose WebView actually got its own profile, so the UI can tell the truth per device. */
    private val isolatedProfileTabs = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private var activeSlotId: String? = null
    private var darkModeEnabled: Boolean = true

    /**
     * r168: sites the user has told the app to leave alone. Null until the app wires storage, in which case no
     * site is excluded and behaviour is exactly as before.
     */
    var darkSiteOverrides: DarkSiteOverrides? = null

    /**
     * r350: the per-site stylesheet and script for a URL, or null when this host has none. Null until the app
     * wires storage, so an app that never sets it injects nothing - which is the default the feature ships in.
     */
    var siteScriptProvider: ((String) -> com.multiai.browser.data.settings.SiteScript?)? = null

    /** Dark mode for this URL: the setting, minus the sites the user excluded. */
    private fun darkModeEnabledFor(url: String?): Boolean =
        DarkModeDecision.forUrl(darkModeEnabled, darkSiteOverrides, url)
    private var googleUaSpoofEnabled: Boolean = true

    init {
        // The isolation manager must know, before the first slot switch, whether each slot
        // already has its own cookie jar, so it can skip the snapshot/clear/restore dance.
        sessionIsolationManager.realIsolationAvailable = accountProfiles.isRealIsolationAvailable
    }

    init {
        runCatching {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                @Suppress("DEPRECATION")
                CookieManager.setAcceptFileSchemeCookies(false)
            }
            CookieManager.getInstance().apply {
                setAcceptCookie(true)
                flush()
            }
        }
    }

    private val summarizingTabIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    @Volatile
    private var splitSecondaryTabId: String? = null

    fun setSplitSecondaryTab(tabId: String?) {
        splitSecondaryTabId = tabId?.takeIf { it.isNotBlank() }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            (activeSlotId ?: lruOrder.lastOrNull())?.let { syncTabVisibilityAndLifecycle(it) }
        }
    }

    private fun protectedBusyAndSplitIds(): Set<String> {
        val snap = summarizingTabIds.toMutableSet()
        splitSecondaryTabId?.let { snap.add(it) }
        return snap
    }

    /**
     * Set by the ViewModel when a compression starts and cleared when it ends. The pool keeps its
     * own copy so the host's "keep the busy tab visible" decision does not depend only on the
     * caller remembering to pass the right set at the right recomposition.
     */
    fun setSummarizingTabs(tabIds: Set<String>) {
        summarizingTabIds.clear()
        summarizingTabIds.addAll(tabIds.filter { it.isNotBlank() })
        if (Looper.myLooper() == Looper.getMainLooper()) {
            (activeSlotId ?: lruOrder.lastOrNull())?.let { syncTabVisibilityAndLifecycle(it) }
        }
    }

    fun isTabBusySummarizing(tabId: String): Boolean = summarizingTabIds.contains(tabId)

    fun getTabUrl(tabId: String): String? = instances[tabId]?.url ?: tabLastKnownUrls[tabId]

    fun findInPage(tabId: String, query: String, onMatches: (activeIndex: Int, total: Int) -> Unit) {
        val wv = instances[tabId] ?: return
        wv.post {
            wv.setFindListener { activeMatchOrdinal, numberOfMatches, isDoneCounting ->
                if (isDoneCounting) {
                    onMatches(activeMatchOrdinal, numberOfMatches)
                }
            }
            if (query.isBlank()) {
                wv.clearMatches()
                onMatches(0, 0)
            } else {
                wv.findAllAsync(query)
            }
        }
    }

    fun findNextInPage(tabId: String, forward: Boolean) {
        instances[tabId]?.let { wv -> wv.post { wv.findNext(forward) } }
    }

    fun clearFindInPage(tabId: String) {
        instances[tabId]?.let { wv ->
            wv.post {
                wv.setFindListener(null)
                wv.clearMatches()
            }
        }
    }

    suspend fun getOrCreateAsync(
        tabId: String,
        provider: ProviderEntry,
        initialUrl: String = provider.url,
        isDesktopMode: Boolean = false,
        switchCookieIsolation: Boolean = true,
        protectedTabId: String? = null
    ): WebView = withContext(Dispatchers.Main) {
        if (instances.isEmpty()) {
            sessionIsolationManager.tryConfigureProcessDataDirectorySuffix("multiai_pool")
        }
        destroyedTabIds.remove(tabId)
        if (switchCookieIsolation) {
            activateSlotIsolationAsync(
                targetTabId = tabId,
                targetProvider = provider,
                updateActiveSlot = (protectedTabId == null),
                protectedTabId = protectedTabId
            )
        }
        tabProviders[tabId] = provider
        tabDesktopModes[tabId] = isDesktopMode
        if (initialUrl.isNotBlank()) {
            tabLastKnownUrls.putIfAbsent(tabId, initialUrl)
        }

        val existing = instances[tabId]
        if (existing != null) {
            // Re-enforce cookie settings on pool reuse to prevent mid-session errors
            configureCookies(existing)
            if (switchCookieIsolation) {
                val liveUrl = existing.url?.takeIf { it.isNotBlank() && it != "about:blank" } ?: initialUrl
                applyPendingWebStorageRestore(tabId, existing, liveUrl)
            }
            touchLru(tabId)
            syncTabVisibilityAndLifecycle(protectedTabId ?: tabId)
            return@withContext existing
        }

        evictOldestIfNeeded(incomingTabId = tabId, protectedTabId = protectedTabId)

        val created = createConfiguredWebView(
            tabId = tabId,
            provider = provider,
            initialUrl = initialUrl,
            isDesktopMode = isDesktopMode
        )
        instances[tabId] = created
        touchLru(tabId)
        syncTabVisibilityAndLifecycle(protectedTabId ?: tabId)
        created
    }

    /**
     * Hermit / NativeAlpha lifecycle pattern:
     * Pauses background WebViews retained inside the 2-slot LRU pool via per-instance [WebView.onPause]
     * (without calling process-global pauseTimers), stopping idle CPU/battery drain while keeping
     * the live DOM & scroll position intact with zero page reload on return via [WebView.onResume].
     * Only the selected account tab stays resumed. Background tabs keep their live DOM and scroll
     * position while pausing timers and media to reduce idle CPU and battery use.
     * 
     * Flushes cookies when switching away from a tab to prevent mid-session cookie loss.
     */
    fun syncTabVisibilityAndLifecycle(activeTabId: String) {
        val busySnapshot = protectedBusyAndSplitIds()
        instances.forEach { (tabId, webView) ->
            if (shouldKeepWebViewActive(tabId, activeTabId, busySnapshot)) {
                val wasPaused = pausedTabIds.remove(tabId)
                if (wasPaused) {
                    webView.resumeTimers()
                    webView.onResume()
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    webView.setRendererPriorityPolicy(
                        WebView.RENDERER_PRIORITY_IMPORTANT,
                        true
                    )
                }
                // Always enforce third-party cookies + flush on tab switch to prevent mid-session Google "enable cookies" errors
                configureCookies(webView)
            } else {
                if (pausedTabIds.add(tabId)) {
                    pauseWebViewWithMedia(webView)
                    // Flush cookies when switching away to prevent mid-session loss
                    accountProfiles.flushAllProfiles()
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    webView.setRendererPriorityPolicy(
                        WebView.RENDERER_PRIORITY_WAIVED,
                        true
                    )
                }
            }
        }
    }

    private fun pauseWebViewWithMedia(webView: WebView) {
        runCatching { webView.evaluateJavascript(PAUSE_MEDIA_SCRIPT, null) }
        webView.onPause()
        // Flush cookies after pausing to prevent mid-session cookie loss
        accountProfiles.flushAllProfiles()
    }

    fun isTabPaused(tabId: String): Boolean = pausedTabIds.contains(tabId)

    fun isTabDestroyed(tabId: String): Boolean = destroyedTabIds.contains(tabId)

    fun evictBackgroundTabsOnLowMemory() {
        val victims = selectLowMemoryEvictionVictims(
            lruOrder,
            activeSlotId,
            protectedBusyAndSplitIds()
        )
        victims.forEach { victimId ->
            val victimView = instances.remove(victimId)
            lruOrder.remove(victimId)
            val victimProvider = tabProviders[victimId]
            val savedUrl = victimView?.url?.takeIf { it.isNotBlank() }
                ?: tabLastKnownUrls[victimId]
                ?: victimProvider?.url.orEmpty()
            if (savedUrl.isNotBlank()) {
                tabLastKnownUrls[victimId] = savedUrl
            }
            if (victimProvider != null) {
                val victimDomains = SessionIsolationManager.domainsForPreset(victimProvider.url)
                val owner = sessionIsolationManager.getProviderCookieOwner(victimDomains)
                if (SessionIsolationManager.maySnapshotSlotCookies(victimId, owner)) {
                    sessionIsolationManager.snapshotSlotCookies(
                        tabId = victimId,
                        domains = victimDomains
                    )
                }
            }
            if (victimView != null) {
                teardownWebView(victimId, victimView)
            }
            listener.onWebViewEvicted(victimId, savedUrl)
        }
        accountProfiles.flushAllProfiles()
    }

    private fun touchLru(tabId: String) {
        lruOrder.remove(tabId)
        lruOrder.addLast(tabId)
    }

    private fun trimPoolToLimit() {
        val cap = maxActiveWebViews.coerceAtLeast(1)
        val keepIds = protectedBusyAndSplitIds()
        while (instances.size > cap) {
            val victimId = lruOrder.firstOrNull { id ->
                id != activeSlotId && id !in keepIds
            } ?: break
            val victimView = instances.remove(victimId)
            lruOrder.remove(victimId)
            val victimProvider = tabProviders[victimId]
            val savedUrl = victimView?.url?.takeIf { it.isNotBlank() }
                ?: tabLastKnownUrls[victimId]
                ?: victimProvider?.url.orEmpty()
            if (savedUrl.isNotBlank()) tabLastKnownUrls[victimId] = savedUrl
            if (victimProvider != null) {
                val victimDomains = SessionIsolationManager.domainsForPreset(victimProvider.url)
                val owner = sessionIsolationManager.getProviderCookieOwner(victimDomains)
                if (SessionIsolationManager.maySnapshotSlotCookies(victimId, owner)) {
                    sessionIsolationManager.snapshotSlotCookies(victimId, victimDomains)
                    accountProfiles.flushAllProfiles()
                }
            }
            if (victimView != null) teardownWebView(victimId, victimView)
            listener.onWebViewEvicted(victimId, savedUrl)
        }
    }

    private fun evictOldestIfNeeded(incomingTabId: String, protectedTabId: String?) {
        val cap = maxActiveWebViews.coerceAtLeast(1)
        val keepIds = protectedBusyAndSplitIds()
        while (instances.size >= cap) {
            val victimId = lruOrder.firstOrNull { id ->
                id != incomingTabId && id != protectedTabId && id !in keepIds
            } ?: break

            val victimView = instances.remove(victimId)
            lruOrder.remove(victimId)

            val victimProvider = tabProviders[victimId]
            val savedUrl = victimView?.url?.takeIf { it.isNotBlank() }
                ?: tabLastKnownUrls[victimId]
                ?: victimProvider?.url.orEmpty()
            if (savedUrl.isNotBlank()) {
                tabLastKnownUrls[victimId] = savedUrl
            }

            if (victimProvider != null) {
                val victimDomains = SessionIsolationManager.domainsForPreset(victimProvider.url)
                val owner = sessionIsolationManager.getProviderCookieOwner(victimDomains)
                if (SessionIsolationManager.maySnapshotSlotCookies(victimId, owner)) {
                    sessionIsolationManager.snapshotSlotCookies(
                        tabId = victimId,
                        domains = victimDomains
                    )
                    accountProfiles.flushAllProfiles()
                }
            }

            if (victimView != null) {
                teardownWebView(victimId, victimView)
            }

            listener.onWebViewEvicted(victimId, savedUrl)
        }
    }

    private fun teardownWebView(tabId: String, webView: WebView) {
        destroyedTabIds.add(tabId)
        isolatedProfileTabs.remove(tabId)
        pausedTabIds.remove(tabId)
        pendingWebStorageRestoreTabs.remove(tabId)
        // r257: drop the document-start handler with the tab. A destroyed WebView needs nothing, but a
        // handler left in the map pointing at a dead tab is the kind of thing that later reads as "works on
        // new tabs, silently stops on old ones".
        DocumentStartInjection.remove(documentStartHandlers.remove(tabId))
        webView.removeJavascriptInterface(QuotaDetectorBridge.BRIDGE_NAME)
        webView.removeJavascriptInterface(BLOB_BRIDGE_NAME)
        webView.removeJavascriptInterface(DRAFT_BRIDGE_NAME)
        webView.removeJavascriptInterface(ForcedDarkPages.BRIDGE_NAME)
        darkModeBridges.remove(tabId)
        teardownStandaloneWebView(webView)
    }

    private fun teardownStandaloneWebView(webView: WebView) {
        webView.stopLoading()
        webView.onPause()
        runCatching {
            webView.clearFormData()
            webView.clearHistory()
        }
        webView.webChromeClient = null
        webView.webViewClient = WebViewClient()
        webView.setDownloadListener(null)
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.removeAllViews()
        webView.destroy()
    }

    suspend fun activateSlotIsolationAsync(
        targetTabId: String,
        targetProvider: ProviderEntry,
        updateActiveSlot: Boolean = true,
        protectedTabId: String? = null
    ) {
        val prevId = activeSlotId ?: protectedTabId
        val prevProvider = prevId?.let { tabProviders[it] }
        val prevDomains = prevProvider?.let { SessionIsolationManager.domainsForPreset(it.url) }
            ?: emptyList()
        val nextDomains = SessionIsolationManager.domainsForPreset(targetProvider.url)
        val prevProviderOwnerId = sessionIsolationManager.getProviderCookieOwner(nextDomains)
        val swapPlan = SessionIsolationManager.computeCookieSwapPlan(
            previousTabId = prevId,
            previousDomains = prevDomains,
            targetTabId = targetTabId,
            targetDomains = nextDomains,
            lastSlotIdForTargetProvider = prevProviderOwnerId
        )

        val snapshotTargetForStorage = when {
            swapPlan.isSameProviderSwap && prevProviderOwnerId != null && instances[prevProviderOwnerId] != null ->
                prevProviderOwnerId
            swapPlan.isSameProviderSwap && prevId != null && instances[prevId] != null ->
                prevId
            else -> null
        }

        if (snapshotTargetForStorage != null) {
            val rawStorage = evaluateJavascriptAsync(
                snapshotTargetForStorage,
                SessionIsolationManager.buildSnapshotWebStorageScript()
            )
            saveSnapshotWebStoragePayload(snapshotTargetForStorage, rawStorage)
        }
        if (swapPlan.isSameProviderSwap) {
            pendingWebStorageRestoreTabs.add(targetTabId)
        }

        sessionIsolationManager.switchActiveAccountSlotAsync(
            previousTabId = prevId,
            previousDomains = prevDomains,
            targetTabId = targetTabId,
            targetDomains = nextDomains
        )
        if (updateActiveSlot) {
            activeSlotId = targetTabId
        } else if (activeSlotId == null && protectedTabId != null) {
            activeSlotId = protectedTabId
        }
    }

    private fun saveSnapshotWebStoragePayload(tabId: String, rawEvalResult: String?) {
        if (rawEvalResult.isNullOrBlank() || rawEvalResult == "null") return
        val unwrapped = try {
            val trimmed = rawEvalResult.trim()
            if (trimmed.startsWith("\"")) {
                org.json.JSONTokener(trimmed).nextValue() as? String
            } else {
                trimmed
            }
        } catch (_: Exception) {
            null
        } ?: return
        val obj = try { JSONObject(unwrapped) } catch (_: Exception) { return }
        val origin = obj.optString("origin")
        if (origin.isBlank()) return
        val entriesObj = obj.optJSONObject("entries")
        val sessionObj = obj.optJSONObject("sessionEntries")
        if (entriesObj == null && sessionObj == null) return
        val payload = JSONObject().apply {
            put("__multiai_ws_v2", true)
            put("entries", entriesObj ?: JSONObject())
            put("sessionEntries", sessionObj ?: JSONObject())
        }
        sessionIsolationManager.saveSlotWebStorage(tabId, origin, payload.toString())
    }

    private fun applyPendingWebStorageRestore(tabId: String, webView: WebView, currentUrl: String) {
        if (!pendingWebStorageRestoreTabs.remove(tabId)) return
        val origin = extractOrigin(currentUrl) ?: return
        val host = extractHostFromUrl(currentUrl)
        if (host != null && SessionIsolationManager.isSharedOAuthDomain(host)) return
        val entriesJson = sessionIsolationManager.loadSlotWebStorage(tabId, origin)
        val restoreScript = if (entriesJson != null) {
            SessionIsolationManager.buildRestoreWebStorageScript(entriesJson)
        } else {
            SessionIsolationManager.buildClearWebStorageScript()
        }
        webView.evaluateJavascript(restoreScript, null)
    }

    fun setDesktopMode(tabId: String, desktopMode: Boolean) {
        tabDesktopModes[tabId] = desktopMode
        val webView = instances[tabId] ?: return
        val resolvedUa = resolveUserAgentForUrl(appContext, tabLastKnownUrls[tabId], desktopMode)
        webView.settings.apply {
            userAgentString = resolvedUa
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        configureCookies(webView)
        // r394: the agent string is half of it. The layout viewport is the other half, and without it a responsive
        // page keeps its phone layout whatever the agent says - which is what he reported. The override is a
        // document-start script, so it has to be in place before the reload below, not after it.
        val provider = tabProviders[tabId]
        if (desktopMode) {
            val installed = provider != null && installDesktopViewport(webView, tabId, provider)
            if (installed) {
                desktopVerifyPending.add(tabId)
            } else {
                // Not installed: the toggle must not claim a desktop page it cannot produce. The listener says so
                // once the load it was waiting for is not going to happen.
                listener.onDesktopLayoutChecked(
                    tabId,
                    DesktopViewport.Verdict.StillMobile(
                        width = 0,
                        overrideRan = false
                    )
                )
            }
        } else {
            // Mobile mode is exactly what it was: no override, no probe, the agent string restored.
            DocumentStartInjection.remove(desktopViewportHandlers.remove(tabId))
            desktopVerifyPending.remove(tabId)
            DiagnosticRecorder.logSync(TAG_DESKTOP, "tab=" + tabId + " viewport-removed")
        }
        webView.reload()
    }

    /**
     * r274: the reading size, for the pages that are already open and the ones that are not yet.
     *
     * `textZoom` is the WebView's own percentage, not a CSS injection: it survives the page's own layout and it is
     * what the page's text actually reflows at.
     */
    fun setTextZoomPercent(percent: Int) {
        val clamped = percent.coerceIn(MIN_TEXT_ZOOM_PERCENT, MAX_TEXT_ZOOM_PERCENT)
        if (clamped == textZoomPercent) return
        textZoomPercent = clamped
        instances.values.forEach { webView ->
            runCatching { webView.settings.textZoom = clamped }
        }
    }

    fun currentTextZoomPercent(): Int = textZoomPercent

    /**
     * r274: the keep-alive cap. Lowering it trims the pool now, oldest first, through the same path a new tab
     * already uses, so a tab that leaves the pool keeps its cookies and its saved URL exactly as it does today.
     */
    fun setMaxActiveWebViews(limit: Int) {
        val next = limit.coerceIn(MIN_ACTIVE_WEBVIEWS, MAX_ACTIVE_WEBVIEWS_LIMIT)
        if (next == maxActiveWebViews) return
        maxActiveWebViews = next
        trimPoolToLimit()
    }

    fun currentMaxActiveWebViews(): Int = maxActiveWebViews

    /**
     * r274: every site's data in one action, for Settings' "Clear all cache".
     *
     * It clears what a browser's clear-cache means: cookies, local storage, the HTTP cache and the form database.
     * It does not touch the tabs, the session or the saved briefs - those are the user's work, not cache.
     */
    fun clearAllSiteData(onDone: (Boolean) -> Unit) {
        var ok = true
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
            appContext.cacheDir?.deleteRecursively()
        }.onFailure { ok = false }
        runCatching { instances.values.forEach { it.clearCache(true) } }.onFailure { ok = false }
        onDone(ok)
    }

    fun setDarkModeForWebsites(enabled: Boolean) {
        darkModeEnabled = enabled
        // No AppCompatDelegate here: this app has no AppCompatActivity and no AppCompat theme, so
        // the static call could never restyle anything. The activity drives the system night mode,
        // and the injected stylesheet plus algorithmic darkening do the rest.
        syncDarkModeSettings()
    }

    fun syncDarkModeSettings() {
        instances.entries.forEach { (tabId, webView) ->
            webView.post {
                // r390: the settings are being applied from outside, so whatever verdict the page reported is no
                // longer what is on screen; the bridge must apply the next one even if it is the same word.
                darkModeBridges[tabId]?.forget()
                // r187: per page, not one decision for every WebView. This runs on every onResume, so applying the
                // global flag here re-darkened a site the user had excluded, every time they came back to the app.
                val forThisPage = darkModeEnabledFor(webView.url)
                applyDarkModeSettings(webView, forThisPage)
                webView.evaluateJavascript(buildDarkModeInjectionScript(forThisPage), null)
            }
        }
    }

    private fun applyDarkModeSettings(webView: WebView, enabled: Boolean) {
        applyDarkMechanisms(webView, DarkModeStrategy.forEnabled(enabled))
    }

    /**
     * r390: the mechanisms themselves, so the filter's per-page verdict can switch them without a second copy of
     * this ladder. The two are never both on: [DarkModeMechanisms.isConsistent] is asserted by the caller.
     */
    private fun applyDarkMechanisms(webView: WebView, mechanisms: DarkModeMechanisms) {
        val dark = mechanisms.webViewForceDark || mechanisms.cssFilter
        webView.setBackgroundColor(if (dark) DARK_SURFACE_COLOR else Color.WHITE)
        // r167: the WebView's own darkening stays off. It repaints a light page dark without changing the
        // computed styles, so the injected filter would then measure "white", invert an already-dark page and
        // hand the user a light page in dark mode. See DarkModeStrategy.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            webView.isForceDarkAllowed = mechanisms.webViewForceDark
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(webView.settings, mechanisms.webViewForceDark)
        }
        @Suppress("DEPRECATION")
        if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            WebSettingsCompat.setForceDark(
                webView.settings,
                if (mechanisms.webViewForceDark) WebSettingsCompat.FORCE_DARK_ON else WebSettingsCompat.FORCE_DARK_OFF
            )
        }
        @Suppress("DEPRECATION")
        if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK_STRATEGY)) {
            WebSettingsCompat.setForceDarkStrategy(
                webView.settings,
                // Web-theme-only: a page that ships its own dark theme is left to it, which is the same
                // division of labour the filter uses.
                WebSettingsCompat.DARK_STRATEGY_WEB_THEME_DARKENING_ONLY
            )
        }
    }

    fun getIfInitialized(tabId: String): WebView? = instances[tabId]

    fun getActivePoolTabIds(): List<String> = lruOrder.toList()

    fun getAllInitialized(): List<Pair<String, WebView>> = instances.entries.map { it.key to it.value }

    /**
     * Register a @JavascriptInterface on the named tab's WebView.
     * Must be called on the main thread; the bridge receives calls on a background thread.
     */
    @android.annotation.SuppressLint("JavascriptInterface")
    fun addJavascriptInterface(tabId: String, obj: Any, name: String) {
        instances[tabId]?.addJavascriptInterface(obj, name)
    }

    /** Remove a previously-registered @JavascriptInterface by name. */
    /** True when this tab's WebView is on its own profile, not the shared one. */
    fun hasIsolatedProfile(tabId: String): Boolean = isolatedProfileTabs.contains(tabId)

    /**
     * Deletes the stored data of a closed account slot. The slot's WebView must already be
     * destroyed: the profile API refuses to delete a profile that a live WebView is using.
     */
    fun deleteAccountProfile(partitionKey: String) {
        accountProfiles.deleteProfile(partitionKey)
    }

    fun removeJavascriptInterface(tabId: String, name: String) {
        instances[tabId]?.removeJavascriptInterface(name)
    }

    fun goBack(tabId: String) {
        instances[tabId]?.let { webView ->
            if (webView.canGoBack()) {
                webView.goBack()
            }
        }
    }

    fun goForward(tabId: String) {
        instances[tabId]?.let { webView ->
            if (webView.canGoForward()) {
                webView.goForward()
            }
        }
    }

    fun reload(tabId: String) {
        val wv = instances[tabId] ?: return
        configureCookies(wv)
        wv.reload()
    }

    fun reloadBypassCache(tabId: String) {
        val wv = instances[tabId] ?: return
        configureCookies(wv)
        wv.clearCache(false)
        wv.reload()
    }

    fun stopLoading(tabId: String) {
        instances[tabId]?.stopLoading()
    }

    suspend fun loadHome(tabId: String, provider: ProviderEntry) {
        val isDesktop = tabDesktopModes[tabId] ?: false
        tabLastKnownUrls[tabId] = provider.url
        val wv = getOrCreateAsync(tabId, provider, provider.url, isDesktop)
        wv.settings.userAgentString = resolveUserAgentForUrl(appContext, provider.url, isDesktop)
        configureCookies(wv)
        wv.loadUrl(provider.url)
    }

    fun loadUrl(tabId: String, url: String) {
        tabLastKnownUrls[tabId] = url
        val wv = instances[tabId] ?: return
        // The user agent is decided per navigation so the exception list can apply per host.
        wv.settings.userAgentString = resolveUserAgentForUrl(appContext, url, tabDesktopModes[tabId] ?: false)
        configureCookies(wv)
        wv.loadUrl(url)
    }

    /**
     * Deletes everything this tab's sites keep: cookies, localStorage, sessionStorage, IndexedDB,
     * service workers and cache entries. Other tabs are untouched, and the user stays signed in to
     * the same account elsewhere in the app, which is the behaviour he asked for.
     */
    suspend fun clearTabSiteData(tabId: String): TabSiteDataClearResult {
        val provider = tabProviders[tabId]
        val recorded = runCatching { tabVisitedSitesRepository.getVisitedSites(tabId) }
            .getOrDefault(emptySet())
        val domains = linkedSetOf<String>().apply {
            addAll(recorded)
            provider?.let { addAll(SessionIsolationManager.domainsForPreset(it.url)) }
        }
        // The platform call deletes at the registrable-domain level: passing gemini.google.com
        // deletes everything for google.com, which would sign the user out of Google in every
        // other tab. Google hosts are left to the cookie-expiry and storage-clear paths below, which
        // is what keeps "clear this tab" from becoming "sign out everywhere".
        val platformSafeDomains = domains.filterNot { isGoogleSessionDomain(it) }
        // With per-account profiles the tab's data lives in the tab's profile, so the clear has to
        // name that profile. The process-wide stores would wipe the other account and leave this
        // tab's own storage in place.
        val tabWebView = instances[tabId]
        val tabCookieManager = tabWebView?.let { accountProfiles.cookieManagerFor(it) }
        val tabWebStorage = tabWebView?.let { accountProfiles.webStorageFor(it) }
        val storageCleared = siteDataCleaner.deleteSiteDataForDomains(
            platformSafeDomains,
            webStorage = tabWebStorage
        )
        // The shared sign-in domains (accounts.google.com and friends) are deliberately left alone
        // too: clearing one tab must not sign the user out of Google in the other tabs.
        val tabOwnedDomains = domains.filterNot { SessionIsolationManager.isSharedOAuthDomain(it) }
        sessionIsolationManager.expireCookiesForDomains(
            tabOwnedDomains,
            cookieManager = tabCookieManager
        )
        sessionIsolationManager.clearSlotJar(tabId, cookieManager = tabCookieManager)
        instances[tabId]?.let { webView ->
            runCatching { webView.evaluateJavascript(CLEAR_WEB_STORAGE_SCRIPT, null) }
        }
        runCatching { (tabCookieManager ?: CookieManager.getInstance()).flush() }
        runCatching { tabVisitedSitesRepository.clearTab(tabId) }
        instances[tabId]?.let { webView ->
            runCatching { webView.reload() }
        }
        return TabSiteDataClearResult(domainsCleared = domains.size, storageCleared = storageCleared)
    }

    /**
     * Expires the Google account session across every provider tab. Deliberately broader than a
     * tab clear: this is the explicit "sign out of Google" the user asked for, so it also removes
     * the shared accounts.google.com cookies that a tab clear protects.
     */
    suspend fun signOutOfGoogleAccount(): TabSiteDataClearResult {
        val domains = GOOGLE_SESSION_DOMAINS
        // "Sign out of Google" has to reach every account's jar. With profiles each slot keeps its
        // own cookies, so clearing only the process-wide jar would leave an isolated tab signed in
        // while the UI said the user was signed out.
        var storageCleared = siteDataCleaner.deleteSiteDataForDomains(domains)
        val cookieManagers = linkedSetOf<CookieManager>()
        runCatching { cookieManagers.add(CookieManager.getInstance()) }
        instances.values.forEach { webView ->
            accountProfiles.cookieManagerFor(webView).let { cookieManagers.add(it) }
            accountProfiles.webStorageFor(webView)?.let { webStorage ->
                if (!siteDataCleaner.deleteSiteDataForDomains(domains, webStorage = webStorage)) {
                    storageCleared = false
                }
            }
        }
        cookieManagers.forEach { manager ->
            sessionIsolationManager.expireCookiesForDomains(
                domains,
                includeSharedOAuthSubdomains = true,
                cookieManager = manager
            )
            runCatching { manager.flush() }
        }
        instances.forEach { (_, webView) ->
            runCatching { webView.evaluateJavascript(CLEAR_GOOGLE_STORAGE_SCRIPT, null) }
        }
        instances.forEach { (_, webView) ->
            runCatching { webView.reload() }
        }
        return TabSiteDataClearResult(domainsCleared = domains.size, storageCleared = storageCleared)
    }

    fun getBlockedTrackerHosts(tabId: String): Set<String> =
        blockedHostsByTab[tabId]?.toSet() ?: emptySet()

    fun totalBlockedTrackersCount(): Int =
        blockedHostsByTab.values.sumOf { it.size }

    suspend fun destroyTab(tabId: String) {
        if (activeSlotId == tabId) {
            activeSlotId = null
        }
        sessionIsolationManager.clearSlotJar(tabId)
        ioScope.launch {
            runCatching { tabVisitedSitesRepository.clearTab(tabId) }
        }
        blockedHostsByTab.remove(tabId)
        tabProviders.remove(tabId)
        tabDesktopModes.remove(tabId)
        tabLastKnownUrls.remove(tabId)
        lruOrder.remove(tabId)
        val webView = instances.remove(tabId) ?: return
        teardownWebView(tabId, webView)
    }

    fun evaluateJavascript(
        tabId: String,
        script: String,
        onResult: (String?) -> Unit
    ) {
        val webView = instances[tabId]
        if (webView == null || destroyedTabIds.contains(tabId)) {
            onResult(null)
            return
        }
        webView.evaluateJavascript(script, onResult)
    }

    suspend fun evaluateJavascriptAsync(
        tabId: String,
        script: String,
        timeoutMs: Long = DEFAULT_EVAL_TIMEOUT_MS
    ): String? = withTimeoutOrNull<String?>(timeoutMs) {
        kotlinx.coroutines.suspendCancellableCoroutine<String?> { continuation ->
            val webView = instances[tabId]
            if (webView == null || destroyedTabIds.contains(tabId)) {
                if (continuation.isActive) {
                    continuation.resumeWith(Result.success(null))
                }
                return@suspendCancellableCoroutine
            }
            webView.post {
                if (!continuation.isActive) return@post
                if (destroyedTabIds.contains(tabId) || instances[tabId] !== webView) {
                    continuation.resumeWith(Result.success(null))
                    return@post
                }
                if (tabId == activeSlotId && pausedTabIds.remove(tabId)) {
                    pausedTabIds.remove(tabId)
                    runCatching {
                        webView.resumeTimers()
                        webView.onResume()
                    }
                }
                runCatching {
                    webView.evaluateJavascript(script) { result ->
                        if (continuation.isActive) {
                            continuation.resumeWith(Result.success(result))
                        }
                    }
                }.onFailure {
                    if (continuation.isActive) {
                        continuation.resumeWith(Result.success(null))
                    }
                }
            }
        }
    }

    fun scrollActiveElementIntoView(tabId: String) {
        val webView = instances[tabId] ?: return
        webView.post {
            webView.evaluateJavascript(SCROLL_ACTIVE_ELEMENT_SCRIPT, null)
        }
    }

    fun onHostResume() {
        val activeId = activeSlotId
        instances.forEach { (tabId, webView) ->
            webView.resumeTimers()
            // r171: per URL, not per setting. An excluded site is a light page, and a light page on a dark
            // backdrop shows that backdrop while it loads and around any content shorter than the screen.
            applyDarkModeSettings(webView, darkModeEnabledFor(webView.url))
            if (activeId == null || tabId == activeId) {
                pausedTabIds.remove(tabId)
                webView.onResume()
            } else {
                pausedTabIds.add(tabId)
                pauseWebViewWithMedia(webView)
            }
        }
    }

    fun onHostPause() {
        activeSlotId?.let { slotId ->
            val domains = tabProviders[slotId]?.let { SessionIsolationManager.domainsForPreset(it.url) }
                ?: emptyList()
            val cookieOwner = sessionIsolationManager.getProviderCookieOwner(domains)
            if (domains.isNotEmpty() &&
                SessionIsolationManager.maySnapshotSlotCookies(slotId, cookieOwner)
            ) {
                sessionIsolationManager.snapshotSlotCookies(slotId, domains)
            }
        }
        accountProfiles.flushAllProfiles()
        instances.forEach { (tabId, webView) ->
            pausedTabIds.add(tabId)
            pauseWebViewWithMedia(webView)
        }
    }

    fun destroyAll() {
        onHostPause()
        activePopups.toList().forEach { popup ->
            closedPopups.add(popup)
            teardownStandaloneWebView(popup)
        }
        activePopups.clear()
        closedPopups.clear()
        instances.entries.toList().forEach { (tabId, webView) ->
            teardownWebView(tabId, webView)
        }
        instances.clear()
        lruOrder.clear()
        pausedTabIds.clear()
        tabProviders.clear()
        tabDesktopModes.clear()
        tabLastKnownUrls.clear()
        blockedHostsByTab.clear()
        activeSlotId = null
        ioScope.coroutineContext.cancelChildren()
    }

    /**
     * Google blocks OAuth inside any WebView. Stripping the `; wv` token gets some accounts past
     * that gate and fails for others, so it is a setting, not a truth. When this is off the
     * WebView sends its own honest user agent. Changing it applies on each tab's next page load.
     */
    fun setGoogleUaSpoofEnabled(enabled: Boolean) {
        if (googleUaSpoofEnabled == enabled) return
        googleUaSpoofEnabled = enabled
        instances.forEach { (tabId, webView) ->
            webView.settings.userAgentString = resolveUserAgentForUrl(
                appContext,
                tabLastKnownUrls[tabId] ?: webView.url,
                tabDesktopModes[tabId] ?: false
            )
        }
    }

    /** Re-reads the exception list and re-applies the user agent to every live tab. */
    fun refreshUserAgentForAllTabs() {
        instances.forEach { (tabId, webView) ->
            webView.settings.userAgentString = resolveUserAgentForUrl(
                appContext,
                tabLastKnownUrls[tabId] ?: webView.url,
                tabDesktopModes[tabId] ?: false
            )
        }
    }

    /**
     * Desktop mode wins. Otherwise the reduced Chrome string is used unless the feature is off or
     * the host is on the exception list, in which case the WebView's own user agent is sent.
     */
    private fun resolveUserAgentForUrl(context: Context, url: String?, isDesktopMode: Boolean): String {
        val rawUa = WebSettings.getDefaultUserAgent(context)
        if (isDesktopMode) return UserAgentSanitizer.toDesktopChromeUserAgent(rawUa)
        if (!googleUaSpoofEnabled) return rawUa
        if (!userAgentExceptions.isCustomUserAgentEnabled()) return rawUa
        val host = extractHostFromUrl(url)
        if (host != null && userAgentExceptions.isException(host)) return rawUa
        return UserAgentSanitizer.toChromeMobileUserAgent(rawUa)
    }

    /** r257: one document-start handler per live tab, removed when the tab goes. */
    private val documentStartHandlers = ConcurrentHashMap<String, ScriptHandler>()

    /**
     * r257: install the document-start script for one WebView, or say why not.
     *
     * One line per outcome in the diagnostic recorder, so a device log answers "did it install, for which
     * origins, and if not, why" without a rebuild. The unsupported case is also surfaced to the user once per
     * process, because a switch that is on while the mechanism cannot run is the dead switch this round must
     * not ship.
     */
    private fun installDocumentStart(webView: WebView, tabId: String, provider: ProviderEntry) {
        val decision = DocumentStartInjection.decide(
            switchOn = listener.isDocumentStartEnabled(),
            featureSupported = DocumentStartInjection.isSupported(),
            hosts = DocumentStartInjection.hostsOf(listOf(provider.url, provider.freshUrl))
        )
        when (decision) {
            is DocumentStartInjection.Decision.SwitchOff -> Unit
            is DocumentStartInjection.Decision.Unsupported -> {
                DiagnosticRecorder.logSync(DocumentStartInjection.TAG, "tab=" + tabId + " unsupported=true")
                if (DocumentStartInjection.shouldSayUnsupportedOnce()) {
                    listener.onDocumentStartUnavailable(decision.reason)
                }
            }
            is DocumentStartInjection.Decision.NoOrigins -> {
                DiagnosticRecorder.logSync(
                    DocumentStartInjection.TAG,
                    "tab=" + tabId + " skipped=no-origins hosts=" + decision.hosts.joinToString(",")
                )
            }
            is DocumentStartInjection.Decision.Install -> {
                val handler = DocumentStartInjection.install(webView, decision.origins)
                if (handler == null) {
                    DiagnosticRecorder.logSync(
                        DocumentStartInjection.TAG,
                        "tab=" + tabId + " install-refused origins=" + decision.origins.joinToString(",")
                    )
                    if (DocumentStartInjection.shouldSayUnsupportedOnce()) {
                        listener.onDocumentStartUnavailable(DocumentStartInjection.unsupportedReason())
                    }
                } else {
                    documentStartHandlers[tabId] = handler
                    DiagnosticRecorder.logSync(
                        DocumentStartInjection.TAG,
                        "tab=" + tabId + " installed origins=" + decision.origins.joinToString(",")
                    )
                }
            }
        }
    }

    /** r394: one desktop-viewport handler per live tab, removed when the tab goes or desktop mode goes off. */
    private val desktopViewportHandlers = ConcurrentHashMap<String, ScriptHandler>()

    /** r394: tabs whose next page load has to be checked for a desktop layout. */
    private val desktopVerifyPending = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * r394: puts the desktop layout override in place for one WebView, or says why it could not.
     *
     * The user agent alone is not desktop mode: a responsive page lays out from the layout viewport, and a phone
     * viewport keeps it a phone layout. The override is a document-start script, so it lands before the page's own
     * scripts measure anything, and it has to be installed before the reload that follows the toggle.
     *
     * Returns false when the platform will not take it, in which case desktop mode must not be claimed.
     */
    private fun installDesktopViewport(webView: WebView, tabId: String, provider: ProviderEntry): Boolean {
        val decision = DocumentStartInjection.decide(
            switchOn = true,
            featureSupported = DocumentStartInjection.isSupported(),
            hosts = DocumentStartInjection.hostsOf(listOf(provider.url, provider.freshUrl))
        )
        when (decision) {
            is DocumentStartInjection.Decision.Install -> {
                DocumentStartInjection.remove(desktopViewportHandlers.remove(tabId))
                val handler = DocumentStartInjection.install(webView, decision.origins, DesktopViewport.script())
                if (handler != null) {
                    desktopViewportHandlers[tabId] = handler
                    DiagnosticRecorder.logSync(
                        TAG_DESKTOP,
                        "tab=" + tabId + " viewport-installed origins=" + decision.origins.joinToString(",")
                    )
                    return true
                }
                DiagnosticRecorder.logSync(TAG_DESKTOP, "tab=" + tabId + " viewport-install-refused")
                return false
            }
            is DocumentStartInjection.Decision.Unsupported -> {
                DiagnosticRecorder.logSync(
                    TAG_DESKTOP,
                    "tab=" + tabId + " viewport-unsupported reason=" + decision.reason
                )
                return false
            }
            is DocumentStartInjection.Decision.NoOrigins -> {
                DiagnosticRecorder.logSync(
                    TAG_DESKTOP,
                    "tab=" + tabId + " viewport-skipped-no-origins hosts=" + decision.hosts.joinToString(",")
                )
                return false
            }
            is DocumentStartInjection.Decision.SwitchOff -> return false
        }
    }

    /** r394: reads the page's own layout width back, and hands the verdict to the listener. */
    private fun verifyDesktopLayout(webView: WebView, tabId: String) {
        runCatching {
            webView.evaluateJavascript(DesktopViewport.probeScript()) { raw ->
                if (destroyedTabIds.contains(tabId)) return@evaluateJavascript
                val verdict = DesktopViewport.verdictFrom(raw)
                DiagnosticRecorder.logSync(TAG_DESKTOP, "tab=" + tabId + " layout=" + verdict)
                listener.onDesktopLayoutChecked(tabId, verdict)
            }
        }.onFailure {
            DiagnosticRecorder.logSync(TAG_DESKTOP, "tab=" + tabId + " probe-failed " + it.message)
            listener.onDesktopLayoutChecked(tabId, DesktopViewport.Verdict.Unknown("the probe could not run"))
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun createConfiguredWebView(
        tabId: String,
        provider: ProviderEntry,
        initialUrl: String,
        isDesktopMode: Boolean
    ): WebView {
        val webView = WebView(appContext).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // The profile has to be bound before the WebView loads anything. The first slot of a
        // provider stays on the default profile so an existing sign-in survives the upgrade;
        // every added slot gets its own cookie store, storage and cache.
        val profileName = accountProfiles.profileNameForTab(
            tabId,
            sessionIsolationManager.buildPartitionKey(tabId, provider.id)
        )
        val profileBound = accountProfiles.bindProfile(webView, profileName)
        if (profileBound) {
            isolatedProfileTabs.add(tabId)
        }
        // One line per tab so a device log answers "which cookie store did this tab use" without
        // guessing. A sign-in problem is almost always a question about this line.
        DiagnosticRecorder.logSync(
            "ACCOUNT_PROFILE",
            "tab=" + tabId + " profile=" + profileName + " bound=" + profileBound
        )

        configureWebSettings(webView, appContext, isDesktopMode, initialUrl)
        configureCookies(webView)

        val slotQuotaBridge = QuotaDetectorBridge(
            onDetected = { _, reason ->
                listener.onQuotaLimitDetected(tabId, reason)
            },
            onLongChatThreshold = { _, charCount ->
                listener.onLongChatThresholdExceeded(tabId, charCount)
            },
            chatLengthListener = { _, charCount ->
                listener.onChatLengthUpdated(tabId, charCount)
            },
            transientErrorListener = { _, reason ->
                listener.onTransientError(tabId, reason)
            }
        )
        webView.addJavascriptInterface(slotQuotaBridge, QuotaDetectorBridge.BRIDGE_NAME)
        webView.addJavascriptInterface(BlobDownloadBridge(), BLOB_BRIDGE_NAME)
        webView.addJavascriptInterface(DraftBackupBridge(tabId), DRAFT_BRIDGE_NAME)
        // r390: the filter reports what it decided about this page, and a page it cannot prove light is handed to
        // the WebView's own darkening instead of being left white.
        val darkBridge = DarkModeBridge(tabId, webView)
        darkModeBridges[tabId] = darkBridge
        webView.addJavascriptInterface(darkBridge, ForcedDarkPages.BRIDGE_NAME)
        attachDownloadListener(webView)
        attachClients(webView, tabId, provider)

        // r257: document-start has to be installed before the first load, because the platform applies it to
        // navigations after the call. Per WebView, not per app: the pool destroys and recreates tabs, and a
        // handler installed once at startup would silently stop applying to the third tab.
        installDocumentStart(webView, tabId, provider)
        // r394: a tab that is already in desktop mode keeps it across a WebView that had to be recreated, and the
        // override has to be installed before this load for the same reason as above.
        if (tabDesktopModes[tabId] == true) {
            if (installDesktopViewport(webView, tabId, provider)) {
                desktopVerifyPending.add(tabId)
            }
        }

        webView.loadUrl(initialUrl)
        return webView
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebSettings(
        webView: WebView,
        context: Context,
        isDesktopMode: Boolean,
        targetUrl: String?
    ) {
        val resolvedUa = resolveUserAgentForUrl(context, targetUrl, isDesktopMode)

        // Hardware acceleration for smooth scrolling and GPU compositing.
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        webView.isVerticalScrollBarEnabled = false   // cleaner fullscreen look
        webView.isHorizontalScrollBarEnabled = false
        webView.overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        // Enable nested scrolling so the Compose NestedScrollConnection receives WebView flings.
        webView.isNestedScrollingEnabled = true

        @Suppress("DEPRECATION")
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            // Zoom: allow pinch-to-zoom but hide the on-screen zoom controls.
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            // r274: the reading size from Settings, applied at creation so a new tab opens at it.
            textZoom = textZoomPercent
            // Viewport: load in overview mode so the page fits width on first load,
            // then allow the user to zoom in. useWideViewPort ensures the meta-viewport
            // tag is honoured so AI chat UIs render at their intended mobile layout.
            loadWithOverviewMode = true
            useWideViewPort = true
            // Security: disable file access; allow content URIs for file uploads only.
            allowFileAccess = false
            allowContentAccess = true
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            saveFormData = false
            setGeolocationEnabled(false)
            // Smooth rendering: pre-raster off-screen tiles on API 23+ for fluid scrolling.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                offscreenPreRaster = true
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = true
            }
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            // Modern mobile Chrome user-agent (120-series) so AI sites serve their
            // optimised mobile builds instead of fallback / desktop markup.
            userAgentString = resolvedUa
        }
        applyDarkModeSettings(webView, darkModeEnabledFor(webView.url))
    }

    /**
     * DuckDuckGo / NativeAlpha cookie enforcement pattern:
     * Explicitly enables first-party and third-party cookies on EVERY WebView instance
     * before each load/reload/reuse to prevent mid-session Google "Please enable cookies" errors.
     * Called on creation, pool reuse, state restoration, and manual reload.
     */
    private fun configureCookies(webView: WebView) {
        runCatching {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                @Suppress("DEPRECATION")
                CookieManager.setAcceptFileSchemeCookies(false)
            }
            // No flush() here: this runs on creation, on pool reuse and on every page finish, and
            // flush() is a synchronous write of the whole cookie store. Real transitions
            // (tab switch, host pause) flush explicitly instead.
            // The tab's profile cookie manager when profiles are available: the process-wide one
            // would be the wrong jar for an isolated account.
            accountProfiles.cookieManagerFor(webView).apply {
                setAcceptCookie(true)
                setAcceptThirdPartyCookies(webView, true)
            }
        }
    }

    private fun attachDownloadListener(webView: WebView) {
        webView.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            if (url.isNullOrBlank()) return@setDownloadListener
            val guessedName = resolveDownloadFileName(url, contentDisposition, mimetype)

            when {
                url.startsWith("data:", ignoreCase = true) -> {
                    saveDataUrlToDownloads(url, guessedName, mimetype)
                }
                url.startsWith("blob:", ignoreCase = true) -> {
                    val fetchBlobScript = buildBlobFetchScript(url, guessedName, mimetype)
                    webView.evaluateJavascript(fetchBlobScript, null)
                }
                else -> {
                    // The cookie header has to come from the tab's own profile. The process-wide
                    // manager would send the first account's cookies to a download started from a
                    // second account's tab.
                    val cookies = runCatching {
                        accountProfiles.cookieManagerFor(webView).getCookie(url)
                    }.getOrNull()
                    enqueueHttpDownload(url, userAgent, mimetype, guessedName, cookies)
                }
            }
        }
    }

    private fun enqueueHttpDownload(
        url: String,
        userAgent: String?,
        mimetype: String?,
        fileName: String,
        cookies: String?
    ) {
        val dm = appContext.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
        if (dm == null) {
            listener.onFileDownloaded(
                fileName,
                FileDownloadOutcome.FAILED,
                "this device has no download service"
            )
            return
        }
        try {
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                if (!mimetype.isNullOrBlank()) setMimeType(mimetype)
                if (!cookies.isNullOrBlank()) addRequestHeader("Cookie", cookies)
                if (!userAgent.isNullOrBlank()) addRequestHeader("User-Agent", userAgent)
                setTitle(fileName)
                setDescription("Downloading AI asset to Downloads")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            }
            dm.enqueue(request)
            // r390: the enqueue is the whole truth at this point: the transfer has been accepted and has not
            // happened. The old code said "Saved" here, and said it again from the catch below.
            listener.onFileDownloaded(fileName, FileDownloadOutcome.STARTED)
        } catch (error: Exception) {
            listener.onFileDownloaded(
                fileName,
                FileDownloadOutcome.FAILED,
                error.localizedMessage ?: "the download could not be started"
            )
        }
    }

    /**
     * r390: one place decides what the app may say about a file it just wrote, so no caller can claim a Downloads
     * copy that [TranscriptExporter] did not make.
     */
    private fun reportExportOutcome(exported: com.multiai.browser.data.export.ExportResult?, fallbackName: String) {
        if (exported == null) {
            listener.onFileDownloaded(fallbackName, FileDownloadOutcome.FAILED, "the file could not be written")
            return
        }
        if (exported.publicDownloadUri != null) {
            listener.onFileDownloaded(exported.fileName, FileDownloadOutcome.SAVED_TO_DOWNLOADS)
        } else {
            listener.onFileDownloaded(exported.fileName, FileDownloadOutcome.SAVED_INSIDE_APP_ONLY)
        }
    }

    private fun saveDataUrlToDownloads(dataUrl: String, fallbackName: String, fallbackMime: String?) {
        val commaIndex = dataUrl.indexOf(',')
        if (commaIndex <= 0) {
            listener.onFileDownloaded(
                fallbackName,
                FileDownloadOutcome.FAILED,
                "the page's data link was not readable"
            )
            return
        }
        val header = dataUrl.substring(5, commaIndex)
        val body = dataUrl.substring(commaIndex + 1)
        val isBase64 = header.contains(";base64", ignoreCase = true)
        val mime = header.substringBefore(';').ifBlank { fallbackMime ?: "application/octet-stream" }
        // r390: this is called from DownloadListener, which runs on the UI thread, and a data: URL can be
        // megabytes. The decode and the write go to the IO scope and the answer comes back on the main thread.
        ioScope.launch {
            val bytes = try {
                if (isBase64) Base64.decode(body, Base64.DEFAULT)
                else Uri.decode(body).toByteArray(Charsets.UTF_8)
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    listener.onFileDownloaded(
                        fallbackName,
                        FileDownloadOutcome.FAILED,
                        "its contents could not be decoded"
                    )
                }
                return@launch
            }
            val exported = runCatching {
                transcriptExporter.exportBinaryDownload(fallbackName, mime, bytes)
            }.getOrNull()
            withContext(Dispatchers.Main) { reportExportOutcome(exported, fallbackName) }
        }
    }

    private inner class DraftBackupBridge(private val tabId: String) {
        private val mainHandler = Handler(Looper.getMainLooper())

        @JavascriptInterface
        fun onDraftBackupState(hasRestorableDraft: Boolean, draftText: String?) {
            val cleaned = draftText?.takeIf { hasRestorableDraft && it.isNotBlank() }
            mainHandler.post {
                listener.onDraftBackupAvailable(tabId, cleaned)
            }
        }
    }

    private inner class BlobDownloadBridge {
        private val mainHandler = Handler(Looper.getMainLooper())

        @JavascriptInterface
        fun onBlobData(base64Payload: String, fileName: String, mimeType: String) {
            val bytes = try {
                val clean = base64Payload.substringAfter("base64,", base64Payload)
                Base64.decode(clean, Base64.DEFAULT)
            } catch (_: Exception) {
                mainHandler.post {
                    listener.onFileDownloaded(
                        fileName,
                        FileDownloadOutcome.FAILED,
                        "the page's file data was not readable"
                    )
                }
                return
            }
            // r390: an exception from here would cross the JavascriptInterface, so a failed write is reported
            // instead of thrown.
            val exported = runCatching {
                transcriptExporter.exportBinaryDownload(fileName, mimeType, bytes)
            }.getOrNull()
            mainHandler.post {
                reportExportOutcome(exported, fileName)
            }
        }

        /** r390: the in-page fetch of a blob: URL failed, so nothing was handed over to save. */
        @JavascriptInterface
        fun onBlobFailed(fileName: String) {
            mainHandler.post {
                listener.onFileDownloaded(
                    fileName,
                    FileDownloadOutcome.FAILED,
                    "the page did not hand over the file"
                )
            }
        }
    }

    /**
     * r390: the filter's verdict about one page, and the mechanism that follows from it.
     *
     * The filter cannot be the only mechanism, because it is a guess about someone else's page and it now
     * declines to guess when it cannot measure. A page it declines is handed to the WebView's own darkening
     * here, so the two rules hold at once: nothing is inverted without evidence, and no page is left white in a
     * dark app.
     *
     * The work is done only when the mechanisms actually change. A mutation observer on a live page reports the
     * same verdict many times a minute, and setting the same WebView flags over and over is how a repaint storm
     * starts.
     */
    private inner class DarkModeBridge(
        private val tabId: String,
        private val webView: WebView
    ) {
        private val mainHandler = Handler(Looper.getMainLooper())

        /** What is on the screen for this page, so a repeated report costs nothing. */
        private var applied: DarkModeMechanisms? = null

        /** Called when something else has just applied the settings, so the next report must not be skipped. */
        fun forget() {
            applied = null
        }

        @JavascriptInterface
        fun onDarkVerdict(verdict: String, reason: String) {
            val parsed = DarkPageVerdict.fromWire(verdict) ?: return
            mainHandler.post {
                // The tab may have been evicted between the page deciding and this running.
                if (instances[tabId] !== webView) return@post
                val mechanisms = DarkModeStrategy.forPage(darkModeEnabledFor(webView.url), parsed)
                if (!mechanisms.isConsistent) {
                    DiagnosticRecorder.logSync(
                        "DARK_MODE",
                        "tab=" + tabId + " refused a pair that would fight over the same pixels"
                    )
                    return@post
                }
                if (mechanisms == applied) return@post
                applied = mechanisms
                applyDarkMechanisms(webView, mechanisms)
                DiagnosticRecorder.logSync(
                    "DARK_MODE",
                    "tab=" + tabId + " verdict=" + parsed.name.lowercase() + " (" + reason + ") filter=" +
                        mechanisms.cssFilter + " webViewDarkening=" + mechanisms.webViewForceDark
                )
            }
        }
    }

    private fun isGoogleSessionDomain(domain: String): Boolean {
        val host = domain.trim().lowercase().removePrefix("www.")
        return host == "google.com" || host.endsWith(".google.com") ||
            host == "googleusercontent.com" || host.endsWith(".googleusercontent.com")
    }

    private fun recordVisitedSite(tabId: String, url: String) {
        ioScope.launch {
            runCatching { tabVisitedSitesRepository.recordVisitedSite(tabId, url) }
        }
    }

    private fun isProviderOriginForTab(tabId: String, origin: Uri?): Boolean {
        val originUrl = origin?.toString() ?: return false
        val provider = tabProviders[tabId] ?: return false
        val profile = scraperConfigRepository.getProfile(provider.id)
        return profile.hostPatterns.any { pattern ->
            ScraperConfigRepository.matchesHostPattern(originUrl, pattern)
        }
    }

    private fun attachClients(webView: WebView, tabId: String, provider: ProviderEntry) {
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val rawUrl = uri.toString()
                val scheme = uri.scheme?.lowercase()

                if (request.isForMainFrame) {
                    val unwrappedUrl = unwrapSafeGoogleRedirectUrl(rawUrl)
                    if (unwrappedUrl != null && !unwrappedUrl.equals(rawUrl, ignoreCase = true)) {
                        view?.loadUrl(unwrappedUrl)
                        return true
                    }
                }

                if (scheme == "http") {
                    if (isLoopbackHost(uri.host)) {
                        return false
                    }
                    if (request.isForMainFrame) {
                        val upgraded = upgradeHttpToHttpsIfSafe(rawUrl, view?.url)
                        if (upgraded != null) {
                            view?.loadUrl(upgraded)
                            return true
                        }
                    }
                    // Prevent cleartext HTTP downgrades and recursive HTTPS -> HTTP loops
                    return true
                }

                if (scheme == "https") {
                    if (view != null && request.isForMainFrame) {
                        applyDarkModeSettings(view, darkModeEnabledFor(request.url.toString()))
                    }
                    return false
                }
                if (isBlockedDangerousScheme(scheme)) {
                    return true
                }

                if (scheme == "tel") {
                    return try {
                        val dialIntent = Intent(Intent.ACTION_DIAL, uri).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        appContext.startActivity(dialIntent)
                        true
                    } catch (_: Exception) {
                        true
                    }
                }

                if (scheme == "mailto") {
                    return try {
                        val sendToIntent = Intent(Intent.ACTION_SENDTO, uri).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        if (appContext.packageManager.resolveActivity(sendToIntent, 0) != null) {
                            appContext.startActivity(sendToIntent)
                        } else {
                            appContext.startActivity(
                                Intent(Intent.ACTION_VIEW, uri).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                            )
                        }
                        true
                    } catch (_: Exception) {
                        true
                    }
                }

                if (scheme == "market") {
                    return try {
                        val marketIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        appContext.startActivity(marketIntent)
                        true
                    } catch (_: Exception) {
                        true
                    }
                }

                if (scheme == "intent") {
                    try {
                        val intent = Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME).apply {
                            selector = null
                            addCategory(Intent.CATEGORY_BROWSABLE)
                            flags = (flags and Intent.FLAG_GRANT_READ_URI_PERMISSION.inv()) or
                                Intent.FLAG_ACTIVITY_NEW_TASK
                        }
                        if (appContext.packageManager.resolveActivity(intent, 0) != null) {
                            appContext.startActivity(intent)
                            return true
                        }
                    } catch (_: Exception) {
                        // Fall through to safe HTTPS fallback
                    }
                    val fallbackUrl = extractSafeIntentFallbackUrl(rawUrl)
                    if (request.isForMainFrame && fallbackUrl != null) {
                        view?.loadUrl(fallbackUrl)
                    }
                    return true
                }

                return try {
                    val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                        addCategory(Intent.CATEGORY_BROWSABLE)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    appContext.startActivity(intent)
                    true
                } catch (_: Exception) {
                    true
                }
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val req = request ?: return null
                if (!req.isForMainFrame) {
                    val subUrl = req.url?.toString()
                    val subHost = req.url?.host?.lowercase()?.removePrefix("www.")
                    if (isBlockedCleartextSubresource(subUrl) ||
                        isBlockedThirdPartyTrackerHost(subHost)
                    ) {
                        if (!subHost.isNullOrBlank()) {
                            blockedHostsByTab
                                .computeIfAbsent(tabId) { ConcurrentHashMap.newKeySet() }
                                .add(subHost)
                        }
                        return emptyBlockedWebResourceResponse()
                    }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?
            ) {
                handler?.cancel()
                if (destroyedTabIds.contains(tabId)) return
                val failingUrl = error?.url
                    ?: view?.url
                    ?: tabLastKnownUrls[tabId]
                    ?: provider.url
                listener.onMainFrameError(
                    tabId = tabId,
                    failingUrl = failingUrl,
                    errorCode = error?.primaryError ?: -1,
                    description = "Untrusted SSL certificate blocked for your security"
                )
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                if (destroyedTabIds.contains(tabId)) return
                url?.takeIf { it.isNotBlank() }?.let { recordVisitedSite(tabId, it) }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (destroyedTabIds.contains(tabId)) return
                val wv = view ?: return
                val resolvedUrl = url ?: wv.url.orEmpty()
                if (resolvedUrl.isNotBlank()) {
                    tabLastKnownUrls[tabId] = resolvedUrl
                    recordVisitedSite(tabId, resolvedUrl)
                }
                applyPendingWebStorageRestore(tabId, wv, resolvedUrl)
                // The intersection hook and the dark-mode class are injected on onPageFinished,
                // which is the first moment they can land on the document that is actually
                // showing. Injecting them here only ever hit the outgoing page.
                listener.onMainFrameRecovered(tabId)
                listener.onTabUpdated(
                    tabId = tabId,
                    url = resolvedUrl,
                    title = wv.title,
                    isLoading = true,
                    progress = wv.progress.coerceAtLeast(10),
                    canGoBack = wv.canGoBack(),
                    canGoForward = wv.canGoForward()
                )
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (destroyedTabIds.contains(tabId)) return
                
                if (DiagnosticRecorder.isEnabled()) {
                    ioScope.launch {
                        DiagnosticRecorder.log(
                            tag = "WEBVIEW_ERROR",
                            message = "url=${request?.url}, isMainFrame=${request?.isForMainFrame}, errorCode=${error?.errorCode}, desc=${error?.description}"
                        )
                    }
                }
                
                if (request?.isForMainFrame == true) {
                    val desc = error?.description?.toString().orEmpty()
                    if (desc.contains("ERR_ABORTED", ignoreCase = true)) return
                    val failingUrl = request.url?.toString()
                        ?: view?.url
                        ?: tabLastKnownUrls[tabId]
                        ?: provider.url
                    listener.onMainFrameError(
                        tabId = tabId,
                        failingUrl = failingUrl,
                        errorCode = error?.errorCode ?: -1,
                        description = desc.ifBlank { "Unable to reach AI provider" }
                    )
                }
            }
            
            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                // Only the document itself: a page pulls dozens of subresources, and an ad script
                // returning 404 is not something a diagnostic log needs to record.
                if (DiagnosticRecorder.isEnabled() && request?.isForMainFrame == true) {
                    ioScope.launch {
                        DiagnosticRecorder.log(
                            tag = "WEBVIEW_HTTP_ERROR",
                            message = "url=${request?.url}, statusCode=${errorResponse?.statusCode}, reasonPhrase=${errorResponse?.reasonPhrase}"
                        )
                    }
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (destroyedTabIds.contains(tabId)) return
                val wv = view ?: return
                val resolvedUrl = url ?: wv.url.orEmpty()
                if (resolvedUrl.isNotBlank()) {
                    tabLastKnownUrls[tabId] = resolvedUrl
                }
                val presetDomains = SessionIsolationManager.domainsForPreset(provider.url)
                val currentProviderOwner = sessionIsolationManager.getProviderCookieOwner(presetDomains)
                if (SessionIsolationManager.maySnapshotSlotCookies(tabId, currentProviderOwner)) {
                    applyPendingWebStorageRestore(tabId, wv, resolvedUrl)
                    sessionIsolationManager.snapshotSlotCookies(
                        tabId = tabId,
                        domains = presetDomains
                    )
                    val finishedHost = extractHostFromUrl(resolvedUrl)
                    if (finishedHost != null && !SessionIsolationManager.isSharedOAuthDomain(finishedHost)) {
                        wv.evaluateJavascript(SessionIsolationManager.buildSnapshotWebStorageScript()) { raw ->
                            if (!destroyedTabIds.contains(tabId)) {
                                val liveOwner = sessionIsolationManager.getProviderCookieOwner(presetDomains)
                                if (SessionIsolationManager.maySnapshotSlotCookies(tabId, liveOwner)) {
                                    saveSnapshotWebStoragePayload(tabId, raw)
                                }
                            }
                        }
                    }
                }
                // Re-assert third-party cookies for this page; the flush itself is left to the
                // real transitions so a page load does not rewrite the cookie store to disk.
                configureCookies(wv)

                // r394: a desktop-mode load is asked how wide it laid out. This is the only place the answer exists,
                // and it is the page's own number, not ours.
                if (desktopVerifyPending.remove(tabId)) {
                    verifyDesktopLayout(wv, tabId)
                }
                
                listener.onTabUpdated(
                    tabId = tabId,
                    url = resolvedUrl,
                    title = wv.title,
                    isLoading = false,
                    progress = 100,
                    canGoBack = wv.canGoBack(),
                    canGoForward = wv.canGoForward()
                )

                val profile = scraperConfigRepository.getProfile(
                    providerId = provider.id,
                    currentUrl = resolvedUrl
                )
                val observerScript = QuotaDetectorBridge.buildObserverScript(profile)
                // The IntersectionObserver hook is no longer installed on every page. The hydration
                // script installs it when an extraction starts and it is removed when it ends, so a
                // page that is only being read or scrolled is left alone.
                wv.evaluateJavascript(buildDarkModeInjectionScript(darkModeEnabledFor(url)), null)
                // r350: the site's own stylesheet and script, after the page has loaded and only when this host
                // has an entry that is turned on. A page with no entry is not touched at all.
                val siteScript = runCatching { siteScriptProvider?.invoke(resolvedUrl) }.getOrNull()
                if (siteScript != null && SiteScriptInjection.hasAnything(siteScript)) {
                    wv.evaluateJavascript(SiteScriptInjection.buildScript(siteScript), null)
                }
                wv.evaluateJavascript(observerScript, null)
                wv.evaluateJavascript(KEYBOARD_FOCUS_SCROLL_SCRIPT, null)
                wv.evaluateJavascript(buildDraftGuardianScript(tabId), null)
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                val msg = consoleMessage ?: return false
                // Errors only, and only from the tab's own page. Every console line used to spawn a
                // coroutine and a dispatch to a logger that was off, hundreds of times per page.
                if (msg.messageLevel() != ConsoleMessage.MessageLevel.ERROR) return false
                if (!DiagnosticRecorder.isEnabled()) return false
                if (!isSameOriginAsTab(msg.sourceId())) return false
                ioScope.launch {
                    DiagnosticRecorder.log(
                        tag = "JS_CONSOLE_ERROR",
                        message = "${msg.message()} [${msg.sourceId()}:${msg.lineNumber()}]"
                    )
                }
                return false
            }

            /** True when a console message came from the tab's own page, not an embedded frame. */
            private fun isSameOriginAsTab(sourceId: String?): Boolean {
                val tabHost = extractHostFromUrl(tabLastKnownUrls[tabId]) ?: return false
                val sourceHost = extractHostFromUrl(sourceId) ?: return false
                return sourceHost == tabHost || sourceHost.endsWith(".$tabHost")
            }
            
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                val wv = view ?: return
                listener.onTabUpdated(
                    tabId = tabId,
                    url = wv.url.orEmpty(),
                    title = wv.title,
                    isLoading = newProgress < 100,
                    progress = newProgress,
                    canGoBack = wv.canGoBack(),
                    canGoForward = wv.canGoForward()
                )
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                val wv = view ?: return
                listener.onTabUpdated(
                    tabId = tabId,
                    url = wv.url.orEmpty(),
                    title = title,
                    isLoading = wv.progress < 100,
                    progress = wv.progress,
                    canGoBack = wv.canGoBack(),
                    canGoForward = wv.canGoForward()
                )
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                val req = request ?: return
                if (!req.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) {
                    req.deny()
                    return
                }
                // Only the provider's own pages may ask for the microphone. A page reached by
                // following a link inside a chat, or any third-party frame, is denied silently.
                if (!isProviderOriginForTab(tabId, req.origin)) {
                    req.deny()
                    return
                }
                listener.onAudioPermissionRequested(req)
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                return listener.onShowFileChooser(tabId, filePathCallback, fileChooserParams)
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val popupWebView = createPopupWebView(tabId, provider)
                transport.webView = popupWebView
                resultMsg.sendToTarget()
                listener.onOpenOAuthPopup(popupWebView)
                return true
            }

            override fun getDefaultVideoPoster(): Bitmap {
                return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply {
                    eraseColor(Color.TRANSPARENT)
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createPopupWebView(tabId: String, provider: ProviderEntry): WebView {
        val popup = WebView(appContext)
        activePopups.add(popup)
        configureWebSettings(
            popup,
            appContext,
            isDesktopMode = tabDesktopModes[tabId] ?: false,
            targetUrl = tabLastKnownUrls[tabId]
        )
        popup.settings.setSupportMultipleWindows(false)
        instances[tabId]?.settings?.userAgentString?.takeIf { it.isNotBlank() }?.let { parentUa ->
            popup.settings.userAgentString = parentUa
        }
        // The popup has to run in the same profile as the tab that opened it. A sign-in popup left
        // on the default profile writes Google's cookies into the other account's jar, the tab
        // never sees the session, and Google answers the next request with its "cookies are
        // disabled" page. Binding before configureCookies matters: the cookie settings have to land
        // on the popup's own jar, not the process-wide one.
        val popupProfile = accountProfiles.profileNameForTab(
            tabId,
            sessionIsolationManager.buildPartitionKey(tabId, provider.id)
        )
        if (accountProfiles.bindProfile(popup, popupProfile)) {
            isolatedProfileTabs.add(tabId)
        }
        configureCookies(popup)

        popup.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val rawUrl = uri.toString()
                val scheme = uri.scheme?.lowercase()
                if (scheme == "http") {
                    if (isLoopbackHost(uri.host)) return false
                    if (request.isForMainFrame) {
                        val upgraded = upgradeHttpToHttpsIfSafe(rawUrl, view?.url)
                        if (upgraded != null) {
                            view?.loadUrl(upgraded)
                        }
                    }
                    return true
                }
                if (scheme == "https") return false
                if (isBlockedDangerousScheme(scheme)) return true
                if (scheme == "intent") {
                    val fallbackUrl = extractSafeIntentFallbackUrl(rawUrl)
                    if (request.isForMainFrame && fallbackUrl != null) {
                        view?.loadUrl(fallbackUrl)
                    }
                    return true
                }
                return true
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val req = request ?: return null
                if (!req.isForMainFrame) {
                    val subUrl = req.url?.toString()
                    val subHost = req.url?.host?.lowercase()?.removePrefix("www.")
                    if (isBlockedCleartextSubresource(subUrl) ||
                        isBlockedThirdPartyTrackerHost(subHost)
                    ) {
                        return emptyBlockedWebResourceResponse()
                    }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?
            ) {
                handler?.cancel()
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                val wv = view ?: return
                if (closedPopups.contains(wv)) return
                wv.evaluateJavascript(buildDarkModeInjectionScript(darkModeEnabledFor(url)), null)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val wv = view ?: return
                if (closedPopups.contains(wv)) return
                wv.evaluateJavascript(buildDarkModeInjectionScript(darkModeEnabledFor(url)), null)
                val presetDomains = SessionIsolationManager.domainsForPreset(provider.url)
                val currentProviderOwner = sessionIsolationManager.getProviderCookieOwner(presetDomains)
                if (SessionIsolationManager.maySnapshotSlotCookies(tabId, currentProviderOwner)) {
                    sessionIsolationManager.snapshotSlotCookies(
                        tabId = tabId,
                        domains = presetDomains
                    )
                    CookieManager.getInstance().flush()
                }

                if (isOAuthReturnToProviderDomain(url, provider.url)) {
                    wv.postDelayed({
                        if (!closedPopups.contains(wv) &&
                            isOAuthReturnToProviderDomain(wv.url ?: url, provider.url)
                        ) {
                            closeOAuthPopupSafely(wv)
                        }
                    }, 220L)
                }
            }
        }

        popup.webChromeClient = object : WebChromeClient() {
            override fun onCloseWindow(window: WebView?) {
                if (window != null) {
                    closeOAuthPopupSafely(window)
                }
            }

            override fun getDefaultVideoPoster(): Bitmap {
                return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply {
                    eraseColor(Color.TRANSPARENT)
                }
            }
        }

        return popup
    }

    private fun closeOAuthPopupSafely(popup: WebView) {
        if (!closedPopups.add(popup)) return
        activePopups.remove(popup)
        // The sign-in just finished in this popup. Its cookies have to reach disk before the popup
        // goes away, and with profiles that means every profile, not the process-wide one.
        accountProfiles.flushAllProfiles()
        listener.onCloseOAuthPopup(popup)
    }

    fun teardownPopupWebView(popup: WebView) {
        closedPopups.add(popup)
        activePopups.remove(popup)
        accountProfiles.flushAllProfiles()
        teardownStandaloneWebView(popup)
    }

    companion object {
        /** r394: one diagnostic tag for the desktop-viewport lines. */
        private const val TAG_DESKTOP = "DESKTOP_VIEWPORT"

        const val MAX_ACTIVE_WEBVIEWS = 2

        // r274: the two bounds Settings offers. The lower bound is one WebView, because a pool of zero is not a
        // browser; the upper is where a phone with a 2 GB heap starts losing pages to the system anyway.
        const val MIN_ACTIVE_WEBVIEWS = 1
        const val MAX_ACTIVE_WEBVIEWS_LIMIT = 6

        /** r274: the reading sizes the settings row offers, in percent. 100 is the page's own size. */
        const val MIN_TEXT_ZOOM_PERCENT = 70
        const val MAX_TEXT_ZOOM_PERCENT = 160
        const val DEFAULT_TEXT_ZOOM_PERCENT = 100

        /**
         * Default ceiling for one evaluateJavascript round trip. Android does not guarantee the
         * ValueCallback fires if the page navigates or the renderer dies, and an un-resumed
         * continuation hangs the caller forever. Long-running scripts pass their own value.
         */
        const val DEFAULT_EVAL_TIMEOUT_MS = 5_000L
        private const val BLOB_BRIDGE_NAME = "AndroidBlobBridge"
        private const val DRAFT_BRIDGE_NAME = "MultiAiDraftBridge"
        private val DARK_SURFACE_COLOR = Color.parseColor("#121212")

        /** Domains that hold the Google account session for the providers this app ships. */
        val GOOGLE_SESSION_DOMAINS: List<String> = listOf(
            "google.com",
            "accounts.google.com",
            "myaccount.google.com",
            "consent.google.com",
            "gemini.google.com",
            "aistudio.google.com"
        )

        /** Runs on the tab's current page, so it only ever clears that tab's own origin. */
        private const val CLEAR_WEB_STORAGE_SCRIPT =
            "(function(){try{localStorage.clear();sessionStorage.clear();return 'ok';}catch(e){return 'error';}})()"

        /** Only clears when the page really is a Google origin, so a ChatGPT tab keeps its token. */
        private const val CLEAR_GOOGLE_STORAGE_SCRIPT =
            "(function(){try{var h=location.hostname||'';" +
                "if(!/(^|\\.)google\\.com${'$'}/.test(h)&&!/(^|\\.)googleusercontent\\.com${'$'}/.test(h))return 'skip';" +
                "localStorage.clear();sessionStorage.clear();return 'cleared';}catch(e){return 'error';}})()"

        private const val PAUSE_MEDIA_SCRIPT =
            "(function(){try{document.querySelectorAll('audio,video').forEach(function(m){try{m.pause();}catch(_){}});}catch(_){}})();"

        fun resolveDownloadFileName(
            url: String,
            contentDisposition: String?,
            mimeType: String?
        ): String {
            if (!contentDisposition.isNullOrBlank()) {
                val extMatch = Regex(
                    """filename\*\s*=\s*(?:UTF-8|utf-8)?''([^;\r\n]+)""",
                    RegexOption.IGNORE_CASE
                ).find(contentDisposition)
                val rawExt = extMatch?.groupValues?.getOrNull(1)?.trim()?.trim('"', '\'')
                if (!rawExt.isNullOrBlank()) {
                    val decoded = try {
                        java.net.URLDecoder.decode(rawExt, "UTF-8")
                    } catch (_: Exception) {
                        rawExt
                    }
                    val sanitized = sanitizeDownloadFilename(decoded)
                    if (sanitized.isNotBlank()) return sanitized
                }

                val plainMatch = Regex(
                    """(?:^|[;\s])filename\s*=\s*(?:"([^"\r\n]+)"|([^;\r\n]+))""",
                    RegexOption.IGNORE_CASE
                ).find(contentDisposition)
                val rawPlain = (plainMatch?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
                    ?: plainMatch?.groupValues?.getOrNull(2))?.trim()
                if (!rawPlain.isNullOrBlank()) {
                    val decoded = try {
                        java.net.URLDecoder.decode(rawPlain, "UTF-8")
                    } catch (_: Exception) {
                        rawPlain
                    }
                    val sanitized = sanitizeDownloadFilename(decoded)
                    if (sanitized.isNotBlank()) return sanitized
                }
            }
            val guessed = try {
                URLUtil.guessFileName(url, contentDisposition, mimeType)
            } catch (_: Exception) {
                ""
            }
            return sanitizeDownloadFilename(guessed).ifBlank { "download.bin" }
        }

        private fun sanitizeDownloadFilename(raw: String): String {
            val noControl = raw.replace(Regex("[\\u0000\\r\\n]"), "").trim()
            val leaf = noControl.substringAfterLast('/').substringAfterLast('\\').trim()
            return leaf.replace(Regex("^\\.+"), "").trim()
        }

        val BLOCKED_TRACKER_DOMAINS: Set<String> = setOf(
            "google-analytics.com",
            "analytics.google.com",
            "googletagmanager.com",
            "doubleclick.net",
            "googlesyndication.com",
            "googleadservices.com",
            "connect.facebook.net",
            "hotjar.com",
            "clarity.ms",
            "fullstory.com",
            "mouseflow.com",
            "scorecardresearch.com",
            "quantserve.com"
        )

        private fun emptyBlockedWebResourceResponse(): WebResourceResponse =
            WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

        fun isLoopbackHost(host: String?): Boolean {
            val clean = host?.trim()?.lowercase()?.removePrefix("[")?.removeSuffix("]") ?: return false
            return clean == "localhost" ||
                clean == "127.0.0.1" ||
                clean == "::1" ||
                clean == "10.0.2.2"
        }

        fun isBlockedCleartextSubresource(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val parsed = try {
                java.net.URI(url)
            } catch (_: Exception) {
                return false
            }
            if (parsed.scheme?.lowercase() != "http") return false
            return !isLoopbackHost(parsed.host)
        }

        fun isBlockedThirdPartyTrackerHost(hostOrUrl: String?): Boolean {
            if (hostOrUrl.isNullOrBlank()) return false
            val clean = if (hostOrUrl.contains("://")) {
                extractHostFromUrl(hostOrUrl)
            } else {
                hostOrUrl.trim().lowercase().removePrefix("www.")
            } ?: return false
            if (clean.isBlank()) return false
            return BLOCKED_TRACKER_DOMAINS.any { tracker ->
                clean == tracker || clean.endsWith(".$tracker")
            }
        }

        fun upgradeHttpToHttpsIfSafe(rawUrl: String, currentPageUrl: String? = null): String? {
            val parsed = try {
                java.net.URI(rawUrl.trim())
            } catch (_: Exception) {
                return null
            }
            if (parsed.scheme?.lowercase() != "http") return null
            if (parsed.host.isNullOrBlank() || isLoopbackHost(parsed.host)) return null
            val upgraded = "https://" + rawUrl.trim().substring(7)
            if (!currentPageUrl.isNullOrBlank() && currentPageUrl.equals(upgraded, ignoreCase = true)) {
                return null
            }
            return upgraded
        }

        fun unwrapSafeGoogleRedirectUrl(rawUrl: String): String? {
            val parsed = try {
                java.net.URI(rawUrl.trim())
            } catch (_: Exception) {
                return null
            }
            val host = parsed.host?.lowercase()?.removePrefix("www.") ?: return null
            val path = parsed.path?.lowercase().orEmpty()
            if (host != "google.com" || path != "/url") return null
            val rawQuery = parsed.rawQuery ?: return null
            for (pair in rawQuery.split('&')) {
                val eqIdx = pair.indexOf('=')
                if (eqIdx <= 0) continue
                val key = pair.substring(0, eqIdx).lowercase()
                if (key != "q" && key != "url") continue
                val decoded = try {
                    java.net.URLDecoder.decode(pair.substring(eqIdx + 1), "UTF-8").trim()
                } catch (_: Exception) {
                    continue
                }
                val targetUri = try {
                    java.net.URI(decoded)
                } catch (_: Exception) {
                    continue
                }
                if (targetUri.scheme?.lowercase() == "https" && !targetUri.host.isNullOrBlank()) {
                    return decoded
                }
            }
            return null
        }

        fun isAllowedWebScheme(scheme: String?): Boolean {
            val s = scheme?.trim()?.lowercase() ?: return false
            return s == "http" || s == "https"
        }

        fun isBlockedDangerousScheme(scheme: String?): Boolean {
            val s = scheme?.trim()?.lowercase() ?: return true
            return s == "javascript" ||
                s == "file" ||
                s == "content" ||
                s == "data" ||
                s == "vbscript" ||
                s == "about"
        }

        fun extractSafeIntentFallbackUrl(intentUrl: String): String? {
            if (!intentUrl.startsWith("intent://", ignoreCase = true)) return null
            val match = Regex("(?:^|;)S\\.browser_fallback_url=([^;]+)").find(intentUrl) ?: return null
            val decoded = try {
                java.net.URLDecoder.decode(match.groupValues[1], "UTF-8").trim()
            } catch (_: Exception) {
                return null
            }
            val parsed = try {
                java.net.URI(decoded)
            } catch (_: Exception) {
                return null
            }
            return if (isAllowedWebScheme(parsed.scheme)) decoded else null
        }

        fun extractOrigin(url: String?): String? {
            if (url.isNullOrBlank()) return null
            return try {
                val uri = java.net.URI(url)
                val scheme = uri.scheme?.lowercase() ?: return null
                val host = uri.host?.lowercase() ?: return null
                val port = uri.port
                if (port > 0) "$scheme://$host:$port" else "$scheme://$host"
            } catch (_: Exception) {
                null
            }
        }

        fun extractHostFromUrl(url: String?): String? {
            if (url.isNullOrBlank()) return null
            return try {
                java.net.URI(url).host?.lowercase()?.removePrefix("www.")
            } catch (_: Exception) {
                null
            }
        }

        fun isOAuthReturnToProviderDomain(url: String?, providerHomeUrl: String): Boolean {
            if (url.isNullOrBlank()) return false
            val parsed = try {
                java.net.URI(url)
            } catch (_: Exception) {
                return false
            }
            val scheme = parsed.scheme?.lowercase() ?: return false
            if (scheme != "http" && scheme != "https") return false
            val host = parsed.host?.lowercase()?.removePrefix("www.") ?: return false
            if (SessionIsolationManager.isSharedOAuthDomain(host)) return false

            val providerHost = try {
                java.net.URI(providerHomeUrl).host?.lowercase()?.removePrefix("www.")
            } catch (_: Exception) {
                null
            } ?: return false

            val matchesProvider = host == providerHost ||
                host.endsWith(".$providerHost") ||
                (providerHost == "chatgpt.com" && (host == "chat.openai.com" || host.endsWith(".chatgpt.com")))
            if (!matchesProvider) return false

            val path = parsed.path?.lowercase().orEmpty()
            val query = parsed.query?.lowercase().orEmpty()
            val isIntermediateAuthStep = path.contains("/oauth") ||
                path.contains("/authorize") ||
                path.contains("/api/auth/callback") ||
                path.contains("/auth/login") ||
                path.endsWith("/login") ||
                query.contains("code=") && path.contains("/callback")
            return !isIntermediateAuthStep
        }

        fun buildDraftBackupKey(tabId: String): String = "__multiai_draft_backup_$tabId"

        fun buildClearDraftBackupScript(tabId: String): String {
            val qKey = JSONObject.quote(buildDraftBackupKey(tabId))
            return """
                (function() {
                  try {
                    if (window.localStorage) window.localStorage.removeItem($qKey);
                    if (window.$DRAFT_BRIDGE_NAME) {
                      window.$DRAFT_BRIDGE_NAME.onDraftBackupState(false, '');
                    }
                  } catch (_) {}
                })();
            """.trimIndent()
        }

        fun buildDraftGuardianScript(tabId: String): String {
            val qKey = JSONObject.quote(buildDraftBackupKey(tabId))
            return """
                (function() {
                  try {
                    var key = $qKey;
                    var EDITOR_SELECTOR = "textarea, [contenteditable='true'], [contenteditable='plaintext-only'], rich-textarea div.ql-editor, div.ProseMirror, [role='textbox']";
                    function resolveEditableTarget(node) {
                      if (!node || node.nodeType !== 1) return null;
                      try {
                        if (node.matches && node.matches(EDITOR_SELECTOR)) return node;
                        if (node.closest) {
                          var matched = node.closest(EDITOR_SELECTOR);
                          if (matched) return matched;
                        }
                      } catch (_) {}
                      if (node.isContentEditable) return node;
                      return null;
                    }
                    function readEditorText(el) {
                      if (!el) return '';
                      var tag = (el.tagName || '').toLowerCase();
                      return String(tag === 'textarea' || tag === 'input' ? (el.value || '') : (el.innerText || el.textContent || ''));
                    }
                    function findEditor() {
                      return document.querySelector(EDITOR_SELECTOR);
                    }
                    function clearBackup() {
                      try {
                        if (window.localStorage) window.localStorage.removeItem(key);
                        if (window.$DRAFT_BRIDGE_NAME) window.$DRAFT_BRIDGE_NAME.onDraftBackupState(false, '');
                      } catch (_) {}
                    }
                    function notifyRestorableIfNeeded() {
                      if (!window.localStorage) return;
                      var saved = window.localStorage.getItem(key) || '';
                      if (!saved.trim()) return;
                      var ed = findEditor();
                      var current = readEditorText(ed).trim();
                      if (!current && window.$DRAFT_BRIDGE_NAME) {
                        window.$DRAFT_BRIDGE_NAME.onDraftBackupState(true, saved);
                      }
                    }

                    if (!window.__multiAiDraftGuardianAttached) {
                      window.__multiAiDraftGuardianAttached = true;
                      var saveTimer = null;
                      document.addEventListener('input', function(e) {
                        if (e && e.isComposing) return;
                        var t = resolveEditableTarget(e && e.target);
                        if (!t) return;
                        if (saveTimer) clearTimeout(saveTimer);
                        saveTimer = setTimeout(function() {
                          try {
                            var val = readEditorText(t);
                            if (window.localStorage) {
                              if (val && val.trim().length > 0) {
                                window.localStorage.setItem(key, val);
                              } else {
                                window.localStorage.removeItem(key);
                              }
                            }
                            if (window.$DRAFT_BRIDGE_NAME) {
                              window.$DRAFT_BRIDGE_NAME.onDraftBackupState(false, '');
                            }
                          } catch (_) {}
                        }, 250);
                      }, true);

                      document.addEventListener('submit', clearBackup, true);
                      document.addEventListener('keydown', function(e) {
                        if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
                          var t = resolveEditableTarget(e && e.target);
                          if (t) {
                            setTimeout(clearBackup, 150);
                          }
                        }
                      }, true);
                      document.addEventListener('click', function(e) {
                        var btn = e.target && e.target.closest ? e.target.closest('button') : null;
                        if (!btn) return;
                        var label = ((btn.getAttribute('aria-label') || '') + ' ' + (btn.getAttribute('data-testid') || '') + ' ' + (btn.innerText || '')).toLowerCase();
                        if (/send|submit/.test(label)) {
                          setTimeout(clearBackup, 150);
                        }
                      }, true);
                    }

                    setTimeout(notifyRestorableIfNeeded, 350);
                  } catch (_) {}
                })();
            """.trimIndent()
        }

        fun buildDarkModeInjectionScript(enabled: Boolean): String {
            return if (enabled) {
                """
                    (function() {
                      try {
                        // r232: apply once per page. This script is re-sent on every resume and every page
                        // event, and a site whose own script rewrites the theme (Quora does) then fought us
                        // class by class: dark, light, dark, which is the flicker he reported. Once our
                        // markers are in place there is nothing left to add, so the second call does nothing.
                        if (window.__multiaiDarkApplied === true) return;
                        var root = document.documentElement;
                        if (root) {
                          root.classList.add('dark');
                          root.classList.remove('light');
                          root.setAttribute('data-theme', 'dark');
                          root.setAttribute('data-mode', 'dark');
                          root.style.colorScheme = 'dark';
                        }
                        if (document.head) {
                          // Only our own meta element, created with an id so it can be removed
                          // again. The site's own colour-scheme meta is left untouched.
                          if (!document.querySelector('meta[name="color-scheme"]') &&
                              !document.getElementById('__multiai_color_scheme')) {
                            var meta = document.createElement('meta');
                            meta.id = '__multiai_color_scheme';
                            meta.name = 'color-scheme';
                            meta.content = 'dark';
                            document.head.appendChild(meta);
                          }
                          if (!document.getElementById('__multiai_dark_style')) {
                            var style = document.createElement('style');
                            style.id = '__multiai_dark_style';
                            style.textContent = 'html, :root { color-scheme: dark !important; }';
                            document.head.appendChild(style);
                          }
                        }
                        window.__multiaiDarkApplied = true;
                        // The site's own preference keys are deliberately not written. Writing
                        // theme/color-theme/appearance/darkMode changed the user's settings on a
                        // third-party site, several of which sync that value server-side.
                      } catch (_) {}
                    })();
                """.trimIndent() + "\n" + ForcedDarkPages.applyScript()
            } else {
                """
                    (function() {
                      try {
                        window.__multiaiDarkApplied = false;
                        var root = document.documentElement;
                        if (root) {
                          root.classList.remove('dark');
                          root.style.colorScheme = '';
                          if (root.getAttribute('data-theme') === 'dark') {
                            root.removeAttribute('data-theme');
                          }
                          if (root.getAttribute('data-mode') === 'dark') {
                            root.removeAttribute('data-mode');
                          }
                        }
                        var injectedStyle = document.getElementById('__multiai_dark_style');
                        if (injectedStyle && injectedStyle.remove) {
                          injectedStyle.remove();
                        }
                        var injectedMeta = document.getElementById('__multiai_color_scheme');
                        if (injectedMeta && injectedMeta.remove) {
                          injectedMeta.remove();
                        }
                      } catch (_) {}
                    })();
                """.trimIndent() + "\n" + ForcedDarkPages.teardownScript()
            }
        }

        fun buildBlobFetchScript(blobUrl: String, fileName: String, mimeType: String?): String {
            val qUrl = JSONObject.quote(blobUrl)
            val qName = JSONObject.quote(fileName)
            val qMime = JSONObject.quote(mimeType ?: "application/octet-stream")
            return """
                (function() {
                  fetch($qUrl).then(function(r) { return r.blob(); }).then(function(blob) {
                    var reader = new FileReader();
                    reader.onloadend = function() {
                      if (window.$BLOB_BRIDGE_NAME && reader.result) {
                        window.$BLOB_BRIDGE_NAME.onBlobData(String(reader.result), $qName, blob.type || $qMime);
                      }
                    };
                    reader.readAsDataURL(blob);
                  }).catch(function() {
                    // r390: the old body was empty, so a failed fetch of a blob: URL was a tap that did nothing.
                    try {
                      if (window.$BLOB_BRIDGE_NAME && window.$BLOB_BRIDGE_NAME.onBlobFailed) {
                        window.$BLOB_BRIDGE_NAME.onBlobFailed($qName);
                      }
                    } catch (_) {}
                  });
                })();
            """.trimIndent()
        }

        val SCROLL_ACTIVE_ELEMENT_SCRIPT = """
            (function() {
              try {
                var el = document.activeElement;
                if (el && el !== document.body && el !== document.documentElement) {
                  el.scrollIntoView({ behavior: 'smooth', block: 'center', inline: 'nearest' });
                }
              } catch (_) {}
            })();
        """.trimIndent()

        val KEYBOARD_FOCUS_SCROLL_SCRIPT = """
            (function() {
              if (window.__multiAiImeScrollAttached) return;
              window.__multiAiImeScrollAttached = true;

              function isEditableInput(el) {
                if (!el || el.nodeType !== 1) return false;
                var tag = (el.tagName || '').toLowerCase();
                if (tag === 'textarea' || tag === 'input') return true;
                var ce = typeof el.getAttribute === 'function' ? el.getAttribute('contenteditable') : '';
                if (el.isContentEditable || ce === 'true' || ce === 'plaintext-only') return true;
                if (typeof el.getAttribute === 'function' && el.getAttribute('role') === 'textbox') return true;
                if (typeof el.closest === 'function') {
                  try {
                    if (el.closest("[contenteditable='true'], [contenteditable='plaintext-only'], [role='textbox']")) return true;
                  } catch (_) {}
                }
                return false;
              }

              function scheduleScroll(el) {
                var target = el || document.activeElement;
                if (!isEditableInput(target)) return;
                window.setTimeout(function() {
                  try {
                    if (document.activeElement && isEditableInput(document.activeElement)) {
                      document.activeElement.scrollIntoView({ behavior: 'smooth', block: 'center', inline: 'nearest' });
                    }
                  } catch (_) {}
                }, 220);
              }

              document.addEventListener('focusin', function(e) {
                scheduleScroll(e.target);
              }, true);

              if (window.visualViewport) {
                window.visualViewport.addEventListener('resize', function() {
                  scheduleScroll(document.activeElement);
                });
              }
            })();
        """.trimIndent()

        /**
         * Which tabs may be evicted under memory pressure.
         *
         * The active tab is never a victim, and neither is a tab that is summarizing: evicting it
         * destroys the WebView the brief is being read out of, so the compression fails with a cause
         * the user cannot see. The pool already tracks that set ([setSummarizingTabs]); it was simply
         * not consulted here, which is why the assertion that covered this could not compile.
         */
        fun selectLowMemoryEvictionVictims(
            lruOrder: Collection<String>,
            activeSlotId: String?,
            busySummarizingTabIds: Set<String> = emptySet()
        ): List<String> = lruOrder.filter { id ->
            id != activeSlotId && id !in busySummarizingTabIds
        }

        /** Whether a tab must be kept alive: it is the active one, or it is mid-summarization. */
        fun shouldKeepWebViewActive(
            tabId: String,
            activeTabId: String?,
            busySummarizingTabIds: Set<String> = emptySet()
        ): Boolean = tabId == activeTabId || tabId in busySummarizingTabIds
    }
}
