package com.multiai.browser

import com.multiai.browser.webview.DarkModeStrategy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Two darkening mechanisms that both touch the same pixels do not add up, they cancel: WebView's force-dark
 * repaints the page without changing its computed styles, so the filter's measurement still reads "white" and
 * inverts a page that is already dark.
 */
class DarkModeStrategyTest {

    @Test
    fun theWebViewMechanismIsNeverOn() {
        assertFalse(DarkModeStrategy.forEnabled(true).webViewForceDark)
        assertFalse(DarkModeStrategy.forEnabled(false).webViewForceDark)
    }

    @Test
    fun darkModeMeansTheFilterAndOnlyTheFilter() {
        val on = DarkModeStrategy.forEnabled(true)
        assertTrue(on.cssFilter)
        assertTrue(on.isConsistent)

        val off = DarkModeStrategy.forEnabled(false)
        assertFalse(off.cssFilter)
        assertFalse(off.webViewForceDark)
        assertTrue(off.isConsistent)
    }

    @Test
    fun theInvariantIsWhatWouldCatchTheBugComingBack() {
        // The r166 state: both on, which is what made a dark page come out light.
        assertFalse(com.multiai.browser.webview.DarkModeMechanisms(webViewForceDark = true, cssFilter = true).isConsistent)
        assertTrue(com.multiai.browser.webview.DarkModeMechanisms(webViewForceDark = true, cssFilter = false).isConsistent)
    }
}
