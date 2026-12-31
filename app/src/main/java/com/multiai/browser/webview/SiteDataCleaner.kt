package com.multiai.browser.webview

import android.annotation.SuppressLint
import android.webkit.WebStorage
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Deletes everything WebView holds for a site: cookies, network cache, JavaScript-readable storage
 * (localStorage, sessionStorage, IndexedDB), installed service workers and the storage of embedded
 * content, in one platform call.
 *
 * This is the only API that removes storage as well as cookies. Expiring cookies (what the app did
 * before) leaves localStorage behind, and providers such as DeepSeek keep their session token
 * there, so a "clear session" that only expires cookies leaves the user signed in.
 *
 * Two properties of the real API, from the AndroidX reference for
 * `WebStorageCompat.deleteBrowsingDataForSite` (added in androidx.webkit 1.13.0, which is why this
 * module needs 1.13.0 or newer):
 *
 * 1. It deletes at the registrable-domain level. Passing `www.example.com` deletes everything for
 *    `example.com`. So passing `gemini.google.com` deletes the whole `google.com` site, including
 *    the Google account session other tabs are using. [com.multiai.browser.webview.WebViewPool]
 *    filters those hosts out of the platform call for that reason.
 * 2. It throws [UnsupportedOperationException] when the feature is not supported, and the callback
 *    runs on the UI thread. Both are handled below: the feature is checked first, the call is made
 *    on the main dispatcher, and a throw is treated as "this domain is done".
 *
 * Requires [WebViewFeature.DELETE_BROWSING_DATA]. When the installed WebView provider is too old the
 * call reports unsupported and the caller falls back to cookies plus a JavaScript storage clear.
 */
class SiteDataCleaner {

    fun isSupported(): Boolean = try {
        WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)
    } catch (_: Exception) {
        false
    }

    /**
     * Deletes site data for each domain. Returns true when every domain completed. A domain that
     * times out or throws does not stop the rest.
     */
    @SuppressLint("RequiresFeature")
    suspend fun deleteSiteDataForDomains(
        domains: Collection<String>,
        timeoutMsPerDomain: Long = 10_000L,
        webStorage: WebStorage? = null
    ): Boolean {
        if (domains.isEmpty()) return true
        if (!isSupported()) return false

        return withContext(Dispatchers.Main) {
            val storage = webStorage ?: WebStorage.getInstance()
            var allCompleted = true
            for (domain in domains.map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct()) {
                val completed = withTimeoutOrNull(timeoutMsPerDomain) {
                    suspendCancellableCoroutine { continuation ->
                        try {
                            // Returns the feature name, which we do not need; the callback is
                            // what tells us the deletion finished.
                            WebStorageCompat.deleteBrowsingDataForSite(storage, domain) {
                                if (continuation.isActive) continuation.resume(Unit)
                            }
                        } catch (_: Exception) {
                            if (continuation.isActive) continuation.resume(Unit)
                        }
                    }
                    true
                } ?: false
                if (!completed) allCompleted = false
            }
            allCompleted
        }
    }
}
