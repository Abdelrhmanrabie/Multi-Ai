package com.multiai.browser.webview

import android.content.Context
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.core.content.edit
import com.multiai.browser.scraper.DiagnosticRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.coroutines.resume

data class CookieSwapPlan(
    val isSameProviderSwap: Boolean,
    val domainsToClear: List<String>,
    val domainsToRestore: List<String>,
    val preservedOAuthDomains: List<String>
)

/**
 * Isolates cookies and session storage across multi-account profile slots (e.g. Claude #1 vs Claude #2),
 * modeled after NativeAlpha's domain-partitioned container isolation.
 *
 * - Cross-provider switches (e.g. ChatGPT -> Gemini -> Claude -> DeepSeek) NEVER clear or call
 *   [CookieManager.removeAllCookies], preserving shared OAuth sessions (`accounts.google.com`,
 *   `google.com`, `appleid.apple.com`, `auth0.com`) and all other provider cookies untouched.
 * - Switching between two different account slots of the SAME provider domain (`#1` <-> `#2`)
 *   snapshots the outgoing slot's provider cookies, clears/restores ONLY that provider's domain
 *   cookies while awaiting completion via [suspendCancellableCoroutine], and calls
 *   [CookieManager.flush] synchronously before the target WebView loads or reloads.
 */
class SessionIsolationManager(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )
    private val cookieManager: CookieManager by lazy { CookieManager.getInstance() }
    /**
     * Set by the pool when the installed WebView can keep separate profiles. When it can, each
     * slot has its own cookie jar and there is nothing to snapshot, clear or restore.
     */
    @Volatile
    var realIsolationAvailable: Boolean = false
    private var lastAppliedSlotId: String? = null
    private var dataDirectoryConfigured = false
    private val activeSlotDomainsByTab = linkedMapOf<String, List<String>>()
    private val lastActiveSlotByProvider = loadProviderOwnerMap()

    fun tryConfigureProcessDataDirectorySuffix(suffix: String): Boolean {
        if (dataDirectoryConfigured) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        return try {
            val safeSuffix = sanitizeDirectorySuffix(suffix)
            WebView.setDataDirectorySuffix(safeSuffix)
            dataDirectoryConfigured = true
            true
        } catch (_: IllegalStateException) {
            dataDirectoryConfigured = true
            false
        }
    }

    fun buildPartitionKey(tabId: String, presetId: String): String {
        val cleanTab = tabId.replace(Regex("[^A-Za-z0-9_-]"), "_").lowercase()
        return "slot_${presetId}_$cleanTab"
    }

    fun getProviderCookieOwner(domains: List<String>): String? {
        val key = resolveProviderKey(domains) ?: return null
        return lastActiveSlotByProvider[key]
    }

    private fun setProviderCookieOwner(domains: List<String>, tabId: String) {
        val key = resolveProviderKey(domains) ?: return
        lastActiveSlotByProvider[key] = tabId
        persistProviderOwnerMap()
    }

    private fun loadProviderOwnerMap(): LinkedHashMap<String, String> {
        val result = linkedMapOf<String, String>()
        val raw = prefs.getString(KEY_PROVIDER_OWNERS, null) ?: return result
        return try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k)
                if (k.isNotBlank() && v.isNotBlank()) {
                    result[k] = v
                }
            }
            result
        } catch (_: Exception) {
            result
        }
    }

    private fun persistProviderOwnerMap() {
        val obj = JSONObject()
        lastActiveSlotByProvider.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit {
            putString(KEY_PROVIDER_OWNERS, obj.toString())
        }
    }

    /**
     * Suspends until any required same-provider cookie snapshot swap completes and flushes
     * [CookieManager] synchronously before a WebView begins loading the target URL.
     */
    suspend fun switchActiveAccountSlotAsync(
        previousTabId: String?,
        previousDomains: List<String>,
        targetTabId: String,
        targetDomains: List<String>
    ) = withContext(Dispatchers.Main) {
        if (realIsolationAvailable) {
            // Each slot owns a WebView profile, so switching slots is just switching WebViews.
            // Swapping cookies here would be the fallback path fighting the real one.
            DiagnosticRecorder.log(
                "SESSION_SWITCH",
                "profiles active, no cookie swap: target=$targetTabId"
            )
            return@withContext
        }
        DiagnosticRecorder.log(
            "SESSION_SWITCH",
            "switchActiveAccountSlotAsync: prev=$previousTabId (${previousDomains.joinToString()}), target=$targetTabId (${targetDomains.joinToString()})"
        )
        
        if (previousTabId != null && previousDomains.isNotEmpty()) {
            activeSlotDomainsByTab[previousTabId] = previousDomains
        }
        if (targetDomains.isNotEmpty()) {
            activeSlotDomainsByTab[targetTabId] = targetDomains
        }

        val currentProviderOwner = getProviderCookieOwner(targetDomains)
        
        // Skip cookie snapshotting/restoration completely for Google domains (Gemini, AI Studio)
        // CookieManager.getCookie() strips Secure/HttpOnly/SameSite flags, breaking Google auth
        val skipCookieManagement = isGoogleProviderDomains(targetDomains) || 
                                    isGoogleProviderDomains(previousDomains)
        
        DiagnosticRecorder.log(
            "SESSION_SWITCH",
            "skipCookieManagement=$skipCookieManagement, currentProviderOwner=$currentProviderOwner, isGoogleTarget=${isGoogleProviderDomains(targetDomains)}, isGooglePrev=${isGoogleProviderDomains(previousDomains)}"
        )
        
        if (!skipCookieManagement && previousTabId != null && previousTabId != targetTabId && previousDomains.isNotEmpty()) {
            DiagnosticRecorder.log("SESSION_SWITCH", "Snapshotting previous slot: $previousTabId")
            snapshotSlotCookies(previousTabId, previousDomains)
        }
        if (!skipCookieManagement && currentProviderOwner != null &&
            currentProviderOwner != targetTabId &&
            currentProviderOwner != previousTabId
        ) {
            val ownerDomains = activeSlotDomainsByTab[currentProviderOwner] ?: targetDomains
            DiagnosticRecorder.log("SESSION_SWITCH", "Snapshotting current owner slot: $currentProviderOwner")
            snapshotSlotCookies(currentProviderOwner, ownerDomains)
        }

        val plan = computeCookieSwapPlan(
            previousTabId = previousTabId,
            previousDomains = previousDomains,
            targetTabId = targetTabId,
            targetDomains = targetDomains,
            lastSlotIdForTargetProvider = currentProviderOwner
        )
        
        DiagnosticRecorder.log(
            "SESSION_SWITCH",
            "CookieSwapPlan: isSameProviderSwap=${plan.isSameProviderSwap}, domainsToClear=${plan.domainsToClear.size}, domainsToRestore=${plan.domainsToRestore.size}"
        )

        if (!skipCookieManagement && plan.isSameProviderSwap) {
            DiagnosticRecorder.log("SESSION_SWITCH", "Clearing ${plan.domainsToClear.size} domains, restoring ${plan.domainsToRestore.size} domains")
            clearDomainCookiesSuspending(plan.domainsToClear)
            restoreSlotCookiesSuspending(targetTabId, plan.domainsToRestore)
        } else if (!skipCookieManagement && (lastAppliedSlotId == null || currentProviderOwner == null)) {
            val coldRestoreDomains = if (isGoogleProviderDomains(targetDomains)) {
                targetDomains
            } else {
                targetDomains.filterNot { isSharedOAuthDomain(it) }
            }
            DiagnosticRecorder.log("SESSION_SWITCH", "Cold restore: ${coldRestoreDomains.size} domains")
            restoreSlotCookiesSuspending(targetTabId, coldRestoreDomains)
        }

        setProviderCookieOwner(targetDomains, targetTabId)
        lastAppliedSlotId = targetTabId
        
        val cookieCount = try {
            targetDomains.sumOf { domain ->
                val url = normalizeDomainUrl(domain)
                cookieManager.getCookie(url)?.split(';')?.size ?: 0
            }
        } catch (e: Exception) {
            -1
        }
        
        DiagnosticRecorder.log("SESSION_SWITCH", "Flushing CookieManager, target has ~$cookieCount cookies")
        cookieManager.flush()
        DiagnosticRecorder.log("SESSION_SWITCH", "Switch complete: now on $targetTabId")
    }

    /**
     * Synchronous helper for non-coroutine callers. Only swaps cookies when switching between two
     * different slots of the SAME provider domain; preserves shared OAuth cookies (`accounts.google.com`,
     * `google.com`, `appleid.apple.com`, `auth0.com`, Microsoft SSO) across normal cross-provider switches.
     */
    fun switchActiveAccountSlot(
        previousTabId: String?,
        previousDomains: List<String>,
        targetTabId: String,
        targetDomains: List<String>
    ) {
        if (realIsolationAvailable) {
            // Same guard as the async path. Nothing calls this today, and it must stay harmless if
            // something does: with profiles, clearing the shared jar here would sign the first
            // account out of the provider being switched away from.
            return
        }
        kotlinx.coroutines.runBlocking {
            DiagnosticRecorder.log(
                "SESSION_SWITCH_SYNC",
                "switchActiveAccountSlot: prev=$previousTabId (${previousDomains.joinToString()}), target=$targetTabId (${targetDomains.joinToString()})"
            )
        }
        
        if (previousTabId != null && previousDomains.isNotEmpty()) {
            activeSlotDomainsByTab[previousTabId] = previousDomains
        }
        if (targetDomains.isNotEmpty()) {
            activeSlotDomainsByTab[targetTabId] = targetDomains
        }

        val currentProviderOwner = getProviderCookieOwner(targetDomains)
        
        // Skip cookie snapshotting/restoration completely for Google domains (Gemini, AI Studio)
        // CookieManager.getCookie() strips Secure/HttpOnly/SameSite flags, breaking Google auth
        val skipCookieManagement = isGoogleProviderDomains(targetDomains) || 
                                    isGoogleProviderDomains(previousDomains)
        
        kotlinx.coroutines.runBlocking {
            DiagnosticRecorder.log(
                "SESSION_SWITCH_SYNC",
                "skipCookieManagement=$skipCookieManagement, currentProviderOwner=$currentProviderOwner"
            )
        }
        
        if (!skipCookieManagement && previousTabId != null && previousTabId != targetTabId && previousDomains.isNotEmpty()) {
            snapshotSlotCookies(previousTabId, previousDomains)
        }
        if (!skipCookieManagement && currentProviderOwner != null &&
            currentProviderOwner != targetTabId &&
            currentProviderOwner != previousTabId
        ) {
            val ownerDomains = activeSlotDomainsByTab[currentProviderOwner] ?: targetDomains
            snapshotSlotCookies(currentProviderOwner, ownerDomains)
        }

        val plan = computeCookieSwapPlan(
            previousTabId = previousTabId,
            previousDomains = previousDomains,
            targetTabId = targetTabId,
            targetDomains = targetDomains,
            lastSlotIdForTargetProvider = currentProviderOwner
        )

        if (!skipCookieManagement && plan.isSameProviderSwap) {
            clearDomainCookies(plan.domainsToClear)
            restoreSlotCookies(targetTabId, plan.domainsToRestore)
        } else if (!skipCookieManagement && (lastAppliedSlotId == null || currentProviderOwner == null)) {
            val coldRestoreDomains = if (isGoogleProviderDomains(targetDomains)) {
                targetDomains
            } else {
                targetDomains.filterNot { isSharedOAuthDomain(it) }
            }
            restoreSlotCookies(targetTabId, coldRestoreDomains)
        }

        setProviderCookieOwner(targetDomains, targetTabId)
        lastAppliedSlotId = targetTabId
        cookieManager.flush()
        
        kotlinx.coroutines.runBlocking {
            DiagnosticRecorder.log("SESSION_SWITCH_SYNC", "Switch complete: now on $targetTabId")
        }
    }

    fun snapshotSlotCookies(tabId: String, domains: List<String>) {
        if (domains.isNotEmpty()) {
            activeSlotDomainsByTab[tabId] = domains
        }
        val includeSharedGoogle = isGoogleProviderDomains(domains)
        val scopedDomains = if (includeSharedGoogle) {
            domains
        } else {
            domains.filterNot { isSharedOAuthDomain(it) }
        }
        val jar = JSONObject()
        scopedDomains.forEach { domain ->
            expandSubdomainCookieUrls(domain, includeSharedOAuthSubdomains = includeSharedGoogle).forEach { url ->
                val rawCookie = runCatching { cookieManager.getCookie(url) }.getOrNull().orEmpty()
                if (rawCookie.isNotBlank()) {
                    jar.put(url, rawCookie)
                }
            }
        }
        val serialized = jar.toString()
        val key = jarKey(tabId)
        if (prefs.getString(key, null) != serialized) {
            prefs.edit {
                putString(key, serialized)
            }
        }
    }

    fun restoreSlotCookies(tabId: String, domains: List<String>) {
        val rawJson = prefs.getString(jarKey(tabId), null) ?: return
        val jar = try {
            JSONObject(rawJson)
        } catch (_: Exception) {
            return
        }

        val includeSharedGoogle = isGoogleProviderDomains(domains)
        domains.forEach { domain ->
            expandSubdomainCookieUrls(domain, includeSharedOAuthSubdomains = includeSharedGoogle).forEach { url ->
                val cookieHeader = jar.optString(url)
                if (cookieHeader.isNotBlank()) {
                    parseCookiePairs(cookieHeader).forEach { pair ->
                        val (targetUrl, cookieValue) = buildCookieSetTargetAndValue(url, pair)
                        runCatching { cookieManager.setCookie(targetUrl, cookieValue) }
                    }
                }
            }
        }
        runCatching { cookieManager.flush() }
    }

    private suspend fun clearDomainCookiesSuspending(domains: List<String>) {
        val expirations = buildList {
            val seen = mutableSetOf<String>()
            domains.forEach { domain ->
                expandSubdomainCookieUrls(domain, includeSharedOAuthSubdomains = false).forEach { url ->
                    val existing = runCatching { cookieManager.getCookie(url) }.getOrNull().orEmpty()
                    if (existing.isNotBlank()) {
                        parseCookiePairs(existing).forEach { pair ->
                            val name = pair.substringBefore('=').trim()
                            if (name.isNotEmpty()) {
                                val (targetUrl, expiredCookie) = buildCookieExpireTargetAndValue(url, name)
                                if (seen.add("$targetUrl|$expiredCookie")) {
                                    add(targetUrl to expiredCookie)
                                }
                            }
                        }
                    }
                }
            }
        }
        expirations.forEach { (url, expiredCookie) ->
            suspendCancellableCoroutine { continuation ->
                try {
                    cookieManager.setCookie(url, expiredCookie) {
                        if (continuation.isActive) {
                            continuation.resume(Unit)
                        }
                    }
                } catch (_: Exception) {
                    if (continuation.isActive) {
                        continuation.resume(Unit)
                    }
                }
            }
        }
        runCatching { cookieManager.flush() }
    }

    private suspend fun restoreSlotCookiesSuspending(tabId: String, domains: List<String>) {
        val rawJson = prefs.getString(jarKey(tabId), null) ?: return
        val jar = try {
            JSONObject(rawJson)
        } catch (_: Exception) {
            return
        }

        val includeSharedGoogle = isGoogleProviderDomains(domains)
        val pendingCookies = buildList {
            domains.forEach { domain ->
                expandSubdomainCookieUrls(domain, includeSharedOAuthSubdomains = includeSharedGoogle).forEach { url ->
                    val cookieHeader = jar.optString(url)
                    if (cookieHeader.isNotBlank()) {
                        parseCookiePairs(cookieHeader).forEach { pair ->
                            add(buildCookieSetTargetAndValue(url, pair))
                        }
                    }
                }
            }
        }

        pendingCookies.forEach { (url, cookieValue) ->
            suspendCancellableCoroutine { continuation ->
                try {
                    cookieManager.setCookie(url, cookieValue) {
                        if (continuation.isActive) {
                            continuation.resume(Unit)
                        }
                    }
                } catch (_: Exception) {
                    if (continuation.isActive) {
                        continuation.resume(Unit)
                    }
                }
            }
        }
        runCatching { cookieManager.flush() }
    }

    fun saveSlotWebStorage(tabId: String, origin: String, entriesJson: String) {
        if (origin.isBlank() || entriesJson.isBlank()) return
        val existingRaw = prefs.getString(webStorageKey(tabId), null)
        val storeObj = try {
            if (existingRaw.isNullOrBlank()) JSONObject() else JSONObject(existingRaw)
        } catch (_: Exception) {
            JSONObject()
        }
        storeObj.put(origin.trim().lowercase(), entriesJson)
        val serialized = storeObj.toString()
        val key = webStorageKey(tabId)
        if (existingRaw != serialized) {
            prefs.edit {
                putString(key, serialized)
            }
        }
    }

    fun loadSlotWebStorage(tabId: String, origin: String): String? {
        if (origin.isBlank()) return null
        val existingRaw = prefs.getString(webStorageKey(tabId), null) ?: return null
        val storeObj = try {
            JSONObject(existingRaw)
        } catch (_: Exception) {
            return null
        }
        return storeObj.optString(origin.trim().lowercase()).takeIf { it.isNotBlank() }
    }

    fun clearSlotJar(tabId: String, cookieManager: CookieManager? = null) {
        val cachedDomains = activeSlotDomainsByTab.remove(tabId)
        val ownerKeysToRemove = lastActiveSlotByProvider.filterValues { it == tabId }.keys.toList()
        ownerKeysToRemove.forEach { lastActiveSlotByProvider.remove(it) }
        if (ownerKeysToRemove.isNotEmpty()) {
            persistProviderOwnerMap()
            if (!cachedDomains.isNullOrEmpty()) {
                val scrubDomains = cachedDomains.filterNot { isSharedOAuthDomain(it) }
                if (scrubDomains.isNotEmpty()) {
                    runCatching {
                        clearDomainCookies(scrubDomains, cookieManager = cookieManager)
                    }
                }
            }
        }
        prefs.edit {
            remove(jarKey(tabId))
            remove(webStorageKey(tabId))
        }
    }

    /**
     * Expires cookies for the given domains without touching anything else. Used by the per-tab
     * "clear site data" action and by the explicit Google sign-out, which is the one caller that
     * passes [includeSharedOAuthSubdomains] = true.
     */
    fun expireCookiesForDomains(
        domains: Collection<String>,
        includeSharedOAuthSubdomains: Boolean = false,
        cookieManager: CookieManager? = null
    ) {
        val cleaned = domains.map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct()
        if (cleaned.isEmpty()) return
        runCatching {
            clearDomainCookies(cleaned, includeSharedOAuthSubdomains, cookieManager)
        }
    }

    /**
     * Expires cookies for [domains]. [cookieManager] names the jar to work in: a tab's own profile
     * when profiles are available, the process-wide jar otherwise. Defaulting to the process jar
     * keeps the fallback path unchanged.
     */
    private fun clearDomainCookies(
        domains: List<String>,
        includeSharedOAuthSubdomains: Boolean = false,
        cookieManager: CookieManager? = null
    ) {
        val jar = cookieManager ?: this.cookieManager
        val seen = mutableSetOf<String>()
        domains.forEach { domain ->
            expandSubdomainCookieUrls(domain, includeSharedOAuthSubdomains).forEach { url ->
                val existing = runCatching { jar.getCookie(url) }.getOrNull().orEmpty()
                if (existing.isNotBlank()) {
                    parseCookiePairs(existing).forEach { pair ->
                        val name = pair.substringBefore('=').trim()
                        if (name.isNotEmpty()) {
                            val (targetUrl, expiredCookie) = buildCookieExpireTargetAndValue(url, name)
                            if (seen.add("$targetUrl|$expiredCookie")) {
                                runCatching { jar.setCookie(targetUrl, expiredCookie) }
                            }
                        }
                    }
                }
            }
        }
        runCatching { jar.flush() }
    }

    private fun jarKey(tabId: String): String = "cookie_jar_$tabId"
    private fun webStorageKey(tabId: String): String = "web_storage_$tabId"

    companion object {
        private const val PREFS_NAME = "multi_ai_slot_cookie_jars"
        private const val KEY_PROVIDER_OWNERS = "provider_cookie_owners"

        fun maySnapshotSlotCookies(tabId: String, currentOwner: String?): Boolean {
            return currentOwner == null || currentOwner == tabId
        }

        val SHARED_OAUTH_DOMAINS = listOf(
            "accounts.google.com",
            "google.com",
            ".google.com",
            "appleid.apple.com",
            "auth0.com",
            "login.microsoftonline.com"
        )

        fun isGoogleAuthDomain(domain: String): Boolean {
            val clean = cleanHost(domain)
            return clean == "google.com" ||
                clean == ".google.com" ||
                clean == "accounts.google.com" ||
                clean == "myaccount.google.com" ||
                clean == "consent.google.com" ||
                clean == "gemini.google.com" ||
                clean == "oauth.googleusercontent.com" ||
                clean == "apis.google.com"
        }

        fun isSharedOAuthDomain(domain: String): Boolean {
            val clean = cleanHost(domain)
            return isGoogleAuthDomain(clean) ||
                clean == "appleid.apple.com" ||
                clean == ".appleid.apple.com" ||
                clean == "auth0.com" ||
                clean == ".auth0.com" ||
                clean.endsWith(".auth0.com") ||
                clean == "login.microsoftonline.com" ||
                clean == "login.live.com"
        }

        private fun cleanHost(domain: String): String {
            return domain.trim()
                .lowercase()
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore('/')
                .substringBefore(':')
        }

        fun resolveProviderKey(domains: List<String>): String? {
            val primary = domains.firstOrNull { !isSharedOAuthDomain(it) } ?: return null
            val host = cleanHost(primary).removePrefix(".")
            return when {
                host == "chat.openai.com" || host == "chatgpt.com" || host.endsWith(".chatgpt.com") -> "chatgpt.com"
                host.contains("gemini.google.com") || host.contains("aistudio.google.com") -> "gemini.google.com"
                else -> host
            }
        }

        fun isGoogleProviderDomains(domains: List<String>): Boolean {
            return domains.any { domain ->
                val clean = cleanHost(domain)
                clean.contains("gemini.google.com") || clean.contains("aistudio.google.com")
            }
        }

        fun isSameProviderDomain(previousDomains: List<String>, targetDomains: List<String>): Boolean {
            val prevPrimary = previousDomains.filterNot { isSharedOAuthDomain(it) }
            val nextPrimary = targetDomains.filterNot { isSharedOAuthDomain(it) }
            if (prevPrimary.isEmpty() || nextPrimary.isEmpty()) return false
            return nextPrimary.any { d -> prevPrimary.any { cleanHost(it) == cleanHost(d) } }
        }

        fun computeCookieSwapPlan(
            previousTabId: String?,
            previousDomains: List<String>,
            targetTabId: String,
            targetDomains: List<String>,
            lastSlotIdForTargetProvider: String? = null
        ): CookieSwapPlan {
            val effectivePreviousSameProviderTabId = when {
                !lastSlotIdForTargetProvider.isNullOrBlank() -> lastSlotIdForTargetProvider
                previousTabId != null && isSameProviderDomain(previousDomains, targetDomains) -> previousTabId
                else -> null
            }

            val isSameProviderSwap = effectivePreviousSameProviderTabId != null &&
                effectivePreviousSameProviderTabId != targetTabId

            if (!isSameProviderSwap) {
                return CookieSwapPlan(
                    isSameProviderSwap = false,
                    domainsToClear = emptyList(),
                    domainsToRestore = emptyList(),
                    preservedOAuthDomains = SHARED_OAUTH_DOMAINS
                )
            }

            val isGoogleAccountSwap = isGoogleProviderDomains(targetDomains) &&
                (lastSlotIdForTargetProvider != null || isGoogleProviderDomains(previousDomains))

            // NEVER clear any Google domain cookies for Gemini multi-account slot swaps
            // All Google auth cookies (.google.com, gemini.google.com, consent.google.com, etc.) must remain intact
            val scopedDomains = if (isGoogleAccountSwap) {
                emptyList()  // Skip all cookie clearing for Gemini
            } else {
                targetDomains.filterNot { isSharedOAuthDomain(it) }
            }

            val preserved = if (isGoogleAccountSwap) {
                listOf("appleid.apple.com", "auth0.com", "login.microsoftonline.com")
            } else {
                SHARED_OAUTH_DOMAINS
            }

            return CookieSwapPlan(
                isSameProviderSwap = !isGoogleAccountSwap,  // Treat Gemini swaps as cross-provider to skip clearing
                domainsToClear = scopedDomains,
                domainsToRestore = scopedDomains,
                preservedOAuthDomains = preserved
            )
        }

        fun sanitizeDirectorySuffix(raw: String): String {
            return raw.replace(Regex("[^A-Za-z0-9._-]"), "_")
                .ifBlank { "default_slot" }
                .take(48)
        }

        fun normalizeDomainUrl(domainOrUrl: String): String {
            val trimmed = domainOrUrl.trim()
            return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                trimmed
            } else {
                "https://$trimmed"
            }
        }

        /**
         * Maps AI preset homeUrl to the cookie domains that must stay together for that provider.
         * 
         * Google providers (Gemini, AI Studio) return all Google auth subdomains including
         * gemini.google.com, consent.google.com, myaccount.google.com, accounts.google.com
         * to prevent cookie isolation from breaking mid-session auth.
         */
        fun domainsForPreset(homeUrl: String): List<String> {
            val host = try {
                java.net.URI(homeUrl).host ?: homeUrl
            } catch (_: Exception) {
                homeUrl
            }.lowercase()
            return when {
                host.contains("gemini.google.com") || host.contains("aistudio.google.com") -> {
                    listOf(
                        host,
                        "gemini.google.com",
                        "google.com",
                        "accounts.google.com",
                        "myaccount.google.com",
                        "consent.google.com"
                    ).distinct()
                }
                host == "chatgpt.com" || host == "chat.openai.com" -> {
                    listOf("chatgpt.com", "chat.openai.com", "accounts.google.com").distinct()
                }
                else -> {
                    listOf(host, "accounts.google.com").distinct()
                }
            }
        }

        fun parseCookiePairs(cookieHeader: String): List<String> {
            val deduped = linkedMapOf<String, String>()
            cookieHeader.split(';').forEach { segment ->
                val trimmed = segment.trim()
                val eqIndex = trimmed.indexOf('=')
                if (eqIndex > 0) {
                    val name = trimmed.substring(0, eqIndex).trim()
                    if (name.isNotEmpty()) {
                        deduped[name] = "$name=${trimmed.substring(eqIndex + 1)}"
                    }
                }
            }
            return deduped.values.toList()
        }

        fun expandSubdomainCookieUrls(
            domain: String,
            includeSharedOAuthSubdomains: Boolean = false
        ): List<String> {
            val clean = cleanHost(domain).removePrefix(".")
            if (clean.isBlank()) return emptyList()
            val primary = normalizeDomainUrl(clean)
            if (!includeSharedOAuthSubdomains && isSharedOAuthDomain(clean)) {
                return listOf(primary)
            }
            val dotSubdomain = "https://.$clean"
            return listOf(primary, dotSubdomain).distinct()
        }

        fun buildCookieSetTargetAndValue(url: String, pair: String): Pair<String, String> {
            val name = pair.substringBefore('=').trim()
            val clean = cleanHost(url)
            val bareHost = clean.removePrefix(".")
            val strictOriginUrl = "https://$bareHost"
            if (name.startsWith("__Host-", ignoreCase = false)) {
                return strictOriginUrl to "$pair; Path=/; Secure"
            }
            if (clean.startsWith(".") && bareHost.isNotBlank()) {
                return strictOriginUrl to "$pair; Domain=.$bareHost; Path=/; Secure"
            }
            return url to "$pair; Path=/; Secure"
        }

        fun buildCookieExpireTargetAndValue(url: String, cookieName: String): Pair<String, String> {
            val clean = cleanHost(url)
            val bareHost = clean.removePrefix(".")
            val strictOriginUrl = "https://$bareHost"
            if (clean.startsWith(".") && bareHost.isNotBlank() && !cookieName.startsWith("__Host-")) {
                return strictOriginUrl to "$cookieName=; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Max-Age=0; Domain=.$bareHost; Path=/"
            }
            return strictOriginUrl to "$cookieName=; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Max-Age=0; Path=/"
        }

        fun buildSnapshotWebStorageScript(): String {
            return """
                (function() {
                  try {
                    function readStorage(store) {
                      var out = {};
                      if (!store) return out;
                      for (var i = 0; i < store.length; i++) {
                        var k = store.key(i);
                        if (!k || k.indexOf('__multiai_') === 0) continue;
                        out[k] = store.getItem(k);
                      }
                      return out;
                    }
                    return JSON.stringify({
                      origin: String(window.location.origin || ''),
                      entries: readStorage(window.localStorage),
                      sessionEntries: readStorage(window.sessionStorage)
                    });
                  } catch (_) {
                    return JSON.stringify({ origin: '', entries: {}, sessionEntries: {} });
                  }
                })();
            """.trimIndent()
        }

        fun buildClearWebStorageScript(): String = buildRestoreWebStorageScript("{}")

        fun buildRestoreWebStorageScript(entriesJson: String): String {
            val safePayload = try {
                JSONObject(entriesJson).toString()
            } catch (_: Exception) {
                "{}"
            }
            return """
                (function() {
                  try {
                    var payload = $safePayload;
                    var isV2 = payload && payload.__multiai_ws_v2 === true;
                    var localEntries = isV2 ? (payload.entries || {}) : (payload || {});
                    var sessionEntries = isV2 ? (payload.sessionEntries || {}) : {};
                    function syncStorage(store, nextMap) {
                      if (!store) return;
                      var existingKeys = [];
                      for (var i = 0; i < store.length; i++) {
                        var k = store.key(i);
                        if (k && k.indexOf('__multiai_') !== 0) existingKeys.push(k);
                      }
                      for (var j = 0; j < existingKeys.length; j++) {
                        store.removeItem(existingKeys[j]);
                      }
                      Object.keys(nextMap).forEach(function(key) {
                        if (key && key.indexOf('__multiai_') !== 0) {
                          store.setItem(key, String(nextMap[key]));
                        }
                      });
                    }
                    syncStorage(window.localStorage, localEntries);
                    syncStorage(window.sessionStorage, sessionEntries);
                    return true;
                  } catch (_) {
                    return false;
                  }
                })();
            """.trimIndent()
        }
    }
}
