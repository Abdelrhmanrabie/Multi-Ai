package com.multiai.browser.webview

import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean

/**
 * r257: a script that runs before the page's own scripts, on every navigation.
 *
 * Why this exists: everything the app does inside a provider page today waits for the page to be ready by
 * polling the DOM from Kotlin. `evaluateJavascript` at the wrong moment lands before the composer exists
 * and has to be retried, and a feature that wants to observe the page from its first paint has no way in.
 * `WebViewCompat.addDocumentStartJavaScript` is the platform's answer: the script is queued against the
 * WebView, not the page, and runs at document start on every navigation after the call.
 *
 * This round builds the mechanism and proves it fires. Nothing is built on top of it yet: the script's only
 * job is to leave one marker object behind, and [probeScript] reads it back so a device can answer "did it
 * run, and did it run early" in one line.
 *
 * The API facts this depends on, checked against the AndroidX reference rather than remembered:
 * - `addDocumentStartJavaScript(WebView, String, Set<String>)` returns a `ScriptHandler`, and is gated by
 *   `WebViewFeature.DOCUMENT_START_SCRIPT`, enforced through `WebViewFeature.isFeatureSupported`.
 * - Each origin rule is `SCHEME "://" [HOSTNAME_PATTERN [":" PORT]]`; `*` matches every origin. We use
 *   explicit https origins only, because a rule of `*` would run our script in every third-party frame.
 * - `ScriptHandler.remove()` exists (added in androidx.webkit 1.9.0) and takes effect from the next load.
 *
 * Compile-time availability in this tree: `minSdk = 28`, `androidx.webkit = 1.14.0`, so both the call and
 * `remove()` are present. Runtime support is the device's System WebView, which is why [decide] takes
 * `featureSupported` as a parameter and why the unsupported branch is a reported outcome rather than a
 * crash.
 */
object DocumentStartInjection {

    /** Diagnostic tag: one line per install or skip, so a device log answers what happened. */
    const val TAG = "DOCUMENT_START"

    /** The global the injected script leaves behind, read back by [probeScript]. */
    const val MARKER = "__multiaiDocumentStart"

    private val saidUnsupported = AtomicBoolean(false)

    /**
     * What the mechanism decided for one WebView. Pure, so the rule is testable without a device: the
     * switch, the device's support and the tab's hosts are all parameters.
     */
    sealed class Decision {
        /** The in-page tools switch is off. Nothing is installed and nothing is reported. */
        object SwitchOff : Decision()

        /** The device's WebView is too old for the API. Reported once per process. */
        data class Unsupported(val reason: String) : Decision()

        /** The tab's preset gave us no usable host, so there is no origin to allow. */
        data class NoOrigins(val hosts: List<String>) : Decision()

        /** Install for these origins. */
        data class Install(val origins: Set<String>) : Decision()
    }

    fun decide(switchOn: Boolean, featureSupported: Boolean, hosts: List<String>): Decision = when {
        !switchOn -> Decision.SwitchOff
        !featureSupported -> Decision.Unsupported(unsupportedReason())
        else -> {
            val origins = originsFor(hosts)
            if (origins.isEmpty()) Decision.NoOrigins(hosts) else Decision.Install(origins)
        }
    }

    /**
     * Hosts to origins. Only a bare host is accepted: a path, a query or a whole URL would produce a rule
     * that never matches, and a rule that never matches is the dead switch this round must not ship.
     */
    fun originsFor(hosts: List<String>): Set<String> = hosts
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }
        .filter { !it.contains('/') && !it.contains(' ') && it.contains('.') }
        .map { "https://$it" }
        .toSet()

    /** The host of each URL, for the presets that only give us URLs. Pure: java.net.URI, not android.net.Uri. */
    fun hostsOf(urls: List<String?>): List<String> = urls.mapNotNull { raw ->
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return@mapNotNull null
        runCatching { URI(value).host }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /**
     * The script. Deliberately tiny and inert: it records that it ran and how early, and nothing else. A
     * second run on the same document (a frame, a re-entry) leaves the first record alone.
     */
    fun script(): String = """
        (function () {
          try {
            if (window.$MARKER) { return; }
            window.$MARKER = {
              readyState: String(document.readyState || ''),
              at: Date.now()
            };
          } catch (e) { }
        })();
    """.trimIndent()

    /**
     * Reads the marker back. `present` is whether the script ran; `readyState` is what the document was
     * doing when it did, and `loading` is the answer that proves it ran before the page's own scripts
     * finished. Run this through `evaluateJavascript` on a loaded page.
     */
    fun probeScript(): String = """
        (function () {
          try {
            var m = window.$MARKER;
            return JSON.stringify({
              present: !!(m && typeof m.at === 'number'),
              readyState: m ? String(m.readyState || '') : '',
              ageMs: m ? Math.max(0, Date.now() - m.at) : -1
            });
          } catch (e) {
            return JSON.stringify({ present: false, readyState: '', ageMs: -1 });
          }
        })();
    """.trimIndent()

    fun isSupported(): Boolean = runCatching {
        WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    }.getOrDefault(false)

    fun unsupportedReason(): String =
        "this device's System WebView is too old for document-start scripts, so the app will keep " +
            "waiting for the page the way it does today"

    /** True the first time it is called in this process, so the unsupported line is said once. */
    fun shouldSayUnsupportedOnce(): Boolean = saidUnsupported.compareAndSet(false, true)

    /**
     * Installs the script on one WebView. Returns null when the platform refuses, which the caller reports
     * rather than swallows. Must be called before the first `loadUrl`, because the script applies to
     * navigations after the call.
     */
    fun install(webView: WebView, origins: Set<String>): ScriptHandler? =
        install(webView, origins, script())

    /**
     * r394: the same mechanism, carrying a caller's script instead of the probe marker.
     *
     * Desktop mode needs a document-start script of its own (see [DesktopViewport]), and the API allows any number
     * of handlers per WebView, so each feature installs and removes its own rather than sharing one script that
     * every feature has to edit.
     */
    fun install(webView: WebView, origins: Set<String>, script: String): ScriptHandler? = runCatching {
        WebViewCompat.addDocumentStartJavaScript(webView, script, origins)
    }.getOrNull()

    /** Removes a handler. Takes effect from the next load; a destroyed WebView needs nothing. */
    fun remove(handler: ScriptHandler?) {
        runCatching { handler?.remove() }
    }
}
