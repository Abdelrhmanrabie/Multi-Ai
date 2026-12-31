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
 * The filter is the first mechanism because it is the one that can be reasoned about: it measures, it skips
 * pages that are already dark, and it can be turned off per page.
 *
 * r390: it used to be the only mechanism, which made every page the filter stepped away from a page left white
 * in a dark app. Now the filter's own verdict decides, per page, which of the two paints it — see [forPage].
 * The two are still never on together; [DarkModeMechanisms.isConsistent] is that rule.
 */
data class DarkModeMechanisms(
    val webViewForceDark: Boolean,
    val cssFilter: Boolean
) {
    /** True when at most one mechanism is active. Two would fight over the same pixels. */
    val isConsistent: Boolean get() = !(webViewForceDark && cssFilter)
}

/**
 * What the injected filter decided about one page.
 *
 * [UNPROVEN] is the one that matters: it means the page's background could not be read, or is an image, so the
 * filter has no evidence that the page is light and must not invert it. It is not the same answer as
 * [ALREADY_DARK], and the difference is what picks the second mechanism.
 */
enum class DarkPageVerdict {
    /** The page measured light, so the filter inverted it. */
    INVERTED,

    /** The page measured dark, so the filter left it alone. */
    ALREADY_DARK,

    /** The page cannot be proven light, so the filter stepped away. */
    UNPROVEN;

    companion object {
        /** Reads the word the injected script sent, or null when it is not one of ours. */
        fun fromWire(value: String?): DarkPageVerdict? = when (value) {
            ForcedDarkPages.VERDICT_INVERTED -> INVERTED
            ForcedDarkPages.VERDICT_ALREADY_DARK -> ALREADY_DARK
            ForcedDarkPages.VERDICT_UNPROVEN -> UNPROVEN
            else -> null
        }
    }
}

object DarkModeStrategy {

    /**
     * What to switch on for a given dark-mode setting, before any page has been measured.
     *
     * `webViewForceDark` is false here deliberately: the filter is tried first on every page, and the WebView's
     * own darkening is only switched on for a page the filter reports it cannot decide (see [forPage]).
     */
    fun forEnabled(enabled: Boolean): DarkModeMechanisms = DarkModeMechanisms(
        webViewForceDark = false,
        cssFilter = enabled
    )

    /**
     * r390: what to switch on for a page whose verdict the filter has just reported.
     *
     * This is the rule that replaces "the filter or nothing":
     *
     *  - [DarkPageVerdict.INVERTED] and [DarkPageVerdict.ALREADY_DARK]: the filter is the mechanism for this
     *    page. It has either inverted the page or decided the page needs nothing, and in both cases the WebView
     *    must not also repaint it.
     *  - [DarkPageVerdict.UNPROVEN]: the filter has no evidence, so the WebView's own darkening takes the page.
     *    This is the second mechanism, and it is why a page the filter steps away from is no longer left white.
     *
     * A disabled setting wins over everything: with dark mode off, nothing is switched on whatever the page
     * reported.
     */
    fun forPage(enabled: Boolean, verdict: DarkPageVerdict): DarkModeMechanisms = when {
        !enabled -> DarkModeMechanisms(webViewForceDark = false, cssFilter = false)
        verdict == DarkPageVerdict.UNPROVEN -> DarkModeMechanisms(webViewForceDark = true, cssFilter = false)
        else -> DarkModeMechanisms(webViewForceDark = false, cssFilter = true)
    }
}
