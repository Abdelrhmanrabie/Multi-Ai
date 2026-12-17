package com.multiai.browser.webview

import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.multiai.browser.scraper.DiagnosticRecorder

/**
 * Per-account WebView profiles, which is what "isolated account tab" is supposed to mean.
 *
 * WebView's multi-profile API gives every profile its own cookie store, storage, cache and service
 * worker registry, so two accounts on the same provider can be signed in at the same time. The app
 * used to approximate this by snapshotting and swapping the one process-wide cookie jar, which
 * cannot work for two accounts on the same domain and was skipped entirely for Google hosts.
 *
 * The API is a **WebView provider** feature, not an OS level: [WebViewFeature.isFeatureSupported]
 * answers for the WebView actually installed on the device. Where it is missing, the app keeps the
 * old snapshot behaviour and the UI says so, because a slot that claims isolation while sharing one
 * jar is worse than one that admits it.
 */
class AccountProfiles {

    /** True when the installed WebView can keep separate profiles. */
    val isRealIsolationAvailable: Boolean by lazy {
        runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        }.getOrDefault(false)
    }

    /**
     * Binds [webView] to the profile named [profileName] and reports whether the binding took.
     *
     * Must run before the WebView loads anything. The read-back check matters: a provider that
     * claims the feature but silently ignores the call would leave the tab on the default jar, and
     * the caller uses this result to decide what to tell the user.
     */
    fun bindProfile(webView: WebView, profileName: String): Boolean {
        if (!isRealIsolationAvailable) return false
        return runCatching {
            if (profileName != DEFAULT_PROFILE_NAME) {
                ProfileStore.getInstance().getOrCreateProfile(profileName)
            }
            WebViewCompat.setProfile(webView, profileName)
            WebViewCompat.getProfile(webView).name == profileName
        }.onFailure {
            DiagnosticRecorder.logSync(
                "ACCOUNT_PROFILE",
                "bindProfile($profileName) failed: ${it.javaClass.simpleName}: ${it.message}"
            )
        }.getOrDefault(false)
    }

    /**
     * The profile a tab belongs to: the default one for the first tab of each provider, so an
     * existing sign-in survives the upgrade, and a profile named from the partition key for every
     * added account. One rule, used everywhere a WebView is created, including OAuth popups.
     */
    fun profileNameForTab(tabId: String, partitionKey: String): String =
        if (tabId.endsWith("-1")) DEFAULT_PROFILE_NAME else partitionKey

    /** The cookie manager for [webView]: its profile's, or the process-wide one as a fallback. */
    fun cookieManagerFor(webView: WebView): CookieManager {
        if (!isRealIsolationAvailable) return CookieManager.getInstance()
        return runCatching { WebViewCompat.getProfile(webView).cookieManager }.getOrElse { error ->
            // A silent fallback here would put an isolated tab on the shared jar while every
            // setting we apply still looks correct, which is the hardest kind of bug to see.
            DiagnosticRecorder.logSync(
                "ACCOUNT_PROFILE",
                "cookieManagerFor fell back to the process jar: " +
                    error.javaClass.simpleName + ": " + error.message
            )
            CookieManager.getInstance()
        }
    }

    /**
     * Flushes every profile's cookie store, not just the process-wide one.
     *
     * [CookieManager.getInstance] only knows the default profile, so flushing it writes the first
     * account's cookies and leaves every added account's cookies in memory. When Android then kills
     * the app, those accounts come back signed out, which is how a working sign-in turns into a
     * "sign in again" between sessions.
     */
    fun flushAllProfiles() {
        runCatching { CookieManager.getInstance().flush() }
        if (!isRealIsolationAvailable) return
        runCatching {
            val store = ProfileStore.getInstance()
            store.getAllProfileNames().forEach { name ->
                runCatching { store.getProfile(name)?.cookieManager?.flush() }
            }
        }.onFailure {
            DiagnosticRecorder.logSync(
                "ACCOUNT_PROFILE",
                "flushAllProfiles failed: " + it.javaClass.simpleName + ": " + it.message
            )
        }
    }

    /**
     * The profile's site-data store for [webView], or null when profiles are not available.
     *
     * Clearing one tab must delete that tab's profile storage, not the default profile's. Using
     * the process-wide store here would wipe the other account's data and leave the tab's own
     * localStorage in place, which is the exact failure this class exists to prevent.
     */
    fun webStorageFor(webView: WebView): WebStorage? {
        if (!isRealIsolationAvailable) return null
        return runCatching { WebViewCompat.getProfile(webView).webStorage }.getOrNull()
    }

    /**
     * Deletes a profile's stored data. Only called when an account slot is closed: doing this on
     * eviction would sign the user out of that account.
     */
    fun deleteProfile(profileName: String): Boolean {
        if (!isRealIsolationAvailable) return false
        if (profileName == DEFAULT_PROFILE_NAME) return false
        return runCatching { ProfileStore.getInstance().deleteProfile(profileName) }
            .onFailure {
                DiagnosticRecorder.logSync(
                    "ACCOUNT_PROFILE",
                    "deleteProfile($profileName) failed: ${it.javaClass.simpleName}: ${it.message}"
                )
            }
            .getOrDefault(false)
    }

    companion object {
        /**
         * The profile every WebView starts on. The first slot of each provider stays here so that
         * an existing signed-in session survives the upgrade that introduced this class.
         */
        const val DEFAULT_PROFILE_NAME = "Default"
    }
}
