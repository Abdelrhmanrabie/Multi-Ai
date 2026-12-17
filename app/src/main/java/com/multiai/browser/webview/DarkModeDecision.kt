package com.multiai.browser.webview

/**
 * r187: whether a page gets dark mode, as one rule with two callers.
 *
 * The per-URL decision existed and the page-load paths used it, but `syncDarkModeSettings` — which runs when the
 * setting is toggled and on every `onResume` — applied the global flag to every WebView. So a site the user had
 * excluded from dark mode was darkened again the next time the app came back to the foreground, against their
 * explicit choice, and the only way to fix it was to toggle again and not leave the screen.
 *
 * Kept out of [WebViewPool] because that class needs a WebView to exist; this is the decision alone, and a test can
 * hold it without Android.
 */
object DarkModeDecision {

    /**
     * [enabled] is the setting; an excluded host wins over it, and a null [overrides] means nothing is excluded.
     */
    fun forUrl(enabled: Boolean, overrides: DarkSiteOverrides?, url: String?): Boolean =
        enabled && overrides?.isExcluded(url) != true
}
