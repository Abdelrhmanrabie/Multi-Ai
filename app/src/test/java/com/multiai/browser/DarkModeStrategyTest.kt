package com.multiai.browser

import com.multiai.browser.webview.DarkPageVerdict
import com.multiai.browser.webview.DarkModeStrategy
import com.multiai.browser.webview.ForcedDarkPages
import org.junit.Assert.assertEquals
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

    /**
     * r390: the rule that replaces "the filter or nothing".
     *
     * The filter used to be the only mechanism, so every page it stepped away from was left white in a dark app.
     * A page it cannot prove light now goes to the WebView's own darkening instead - and the two are still never
     * on together, which is the invariant the last test in this file exists for.
     */
    @Test
    fun aPageTheFilterCannotProveLightGetsTheWebViewDarkening() {
        val unproven = DarkModeStrategy.forPage(true, DarkPageVerdict.UNPROVEN)
        assertTrue("the WebView must darken a page the filter cannot decide", unproven.webViewForceDark)
        assertFalse("and the filter must not be on for it", unproven.cssFilter)
        assertTrue("one mechanism, not two", unproven.isConsistent)
    }

    @Test
    fun aPageTheFilterDidDecideKeepsTheFilterAndTheWebViewOff() {
        for (verdict in listOf(DarkPageVerdict.INVERTED, DarkPageVerdict.ALREADY_DARK)) {
            val mechanisms = DarkModeStrategy.forPage(true, verdict)
            assertTrue("$verdict keeps the filter as the mechanism", mechanisms.cssFilter)
            assertFalse("$verdict must not also be repainted by the WebView", mechanisms.webViewForceDark)
            assertTrue("$verdict is consistent", mechanisms.isConsistent)
        }
    }

    @Test
    fun darkModeOffWinsOverEveryVerdict() {
        for (verdict in DarkPageVerdict.values()) {
            val mechanisms = DarkModeStrategy.forPage(false, verdict)
            assertFalse("$verdict with dark mode off switches nothing on", mechanisms.cssFilter)
            assertFalse("$verdict with dark mode off switches nothing on", mechanisms.webViewForceDark)
        }
    }

    @Test
    fun theVocabularyOnTheWireIsTheOneTheScriptSends() {
        assertEquals(DarkPageVerdict.INVERTED, DarkPageVerdict.fromWire(ForcedDarkPages.VERDICT_INVERTED))
        assertEquals(DarkPageVerdict.ALREADY_DARK, DarkPageVerdict.fromWire(ForcedDarkPages.VERDICT_ALREADY_DARK))
        assertEquals(DarkPageVerdict.UNPROVEN, DarkPageVerdict.fromWire(ForcedDarkPages.VERDICT_UNPROVEN))
        // A page that sends something else is not a verdict, and nothing is applied on the strength of it.
        assertEquals(null, DarkPageVerdict.fromWire("inverted!"))
        assertEquals(null, DarkPageVerdict.fromWire(null))
    }

    @Test
    fun theInvariantIsWhatWouldCatchTheBugComingBack() {
        // The r166 state: both on, which is what made a dark page come out light.
        assertFalse(com.multiai.browser.webview.DarkModeMechanisms(webViewForceDark = true, cssFilter = true).isConsistent)
        assertTrue(com.multiai.browser.webview.DarkModeMechanisms(webViewForceDark = true, cssFilter = false).isConsistent)
    }
}
