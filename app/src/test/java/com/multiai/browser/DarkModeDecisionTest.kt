package com.multiai.browser

import com.multiai.browser.webview.DarkModeDecision
import com.multiai.browser.webview.DarkSiteOverrides
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r187: one rule for whether a page is darkened, used by the page-load path and by the resume sync.
 *
 * The bug this pins: the sync used the global flag, so an excluded site was darkened again on the next onResume.
 */
class DarkModeDecisionTest {

    private class Memory(private val hosts: MutableSet<String> = mutableSetOf()) : DarkSiteOverrides.Storage {
        override fun read(): Set<String> = hosts.toSet()
        override fun write(hosts: Set<String>) {
            this.hosts.clear()
            this.hosts.addAll(hosts)
        }
    }

    @Test
    fun anExcludedSiteStaysLightEvenWithDarkModeOn() {
        val overrides = DarkSiteOverrides(Memory(mutableSetOf("example.com")))
        assertFalse(DarkModeDecision.forUrl(true, overrides, "https://example.com/article"))
        assertTrue("another site is unaffected", DarkModeDecision.forUrl(true, overrides, "https://other.com/x"))
    }

    @Test
    fun turningDarkModeOffWinsOverEverything() {
        val overrides = DarkSiteOverrides(Memory(mutableSetOf("example.com")))
        assertFalse(DarkModeDecision.forUrl(false, overrides, "https://other.com/x"))
        assertFalse(DarkModeDecision.forUrl(false, null, "https://other.com/x"))
    }

    @Test
    fun noStorageMeansNothingIsExcluded() {
        assertTrue(DarkModeDecision.forUrl(true, null, "https://example.com"))
        assertTrue("a WebView with no URL yet", DarkModeDecision.forUrl(true, null, null))
    }
}
