package com.multiai.browser.webview

/**
 * Which darkening mechanism the app uses, in one place, because using two at once is a bug that looks like a
 * feature.
 *
 * There are two ways to make a page dark, and they do not compose:
 *
 *  - **WebView's own darkening** (`isForceDarkAllowed`, `ALGORITHMIC_DARKENING`, the deprecated `FORCE_DARK`
 *    settings). The renderer repaints a light page dark. It is cheap, and it is invisible to JavaScript: the
 *    page's *computed* styles still say `background-color: white`.
 *  - **The injected CSS filter** ([ForcedDarkPages]). It measures the computed background, decides whether the
 *    page is already dark, and inverts what is not.
 *
 * Running both is worse than either. WebView darkens the page at paint time, the measurement still reads white,
 * the filter inverts an already-dark page — and the user gets a light page with dark text in dark mode. That was
 * the state after the filter was added: both were switched on by the same flag, so the new feature could undo
 * itself on exactly the pages it was meant to fix.
 *
 * The filter wins because it is the one that can be reasoned about: it measures, it skips pages that are already
 * dark, and it can be turned off per page later. The WebView mechanism is kept off.
 */
data class DarkModeMechanisms(
    val webViewForceDark: Boolean,
    val cssFilter: Boolean
) {
    /** True when at most one mechanism is active. Two would fight over the same pixels. */
    val isConsistent: Boolean get() = !(webViewForceDark && cssFilter)
}

object DarkModeStrategy {

    /**
     * What to switch on for a given dark-mode setting.
     *
     * `webViewForceDark` is false in both cases, deliberately: the filter is the mechanism, and the WebView's
     * own darkening is what makes it misbehave.
     */
    fun forEnabled(enabled: Boolean): DarkModeMechanisms = DarkModeMechanisms(
        webViewForceDark = false,
        cssFilter = enabled
    )
}
