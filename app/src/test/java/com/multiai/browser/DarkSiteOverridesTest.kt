package com.multiai.browser

import com.multiai.browser.webview.DarkSiteOverrides
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A per-site override is only useful if it applies to the whole site: a page that has to be excluded again on
 * every path is a page the user gives up on.
 */
class DarkSiteOverridesTest {

    private class MemoryStorage(var hosts: Set<String> = emptySet()) : DarkSiteOverrides.Storage {
        override fun read(): Set<String> = hosts
        override fun write(hosts: Set<String>) { this.hosts = hosts }
    }

    @Test
    fun theSameSiteIsTheSameHostHoweverItIsSpelled() {
        assertEquals("example.com", DarkSiteOverrides.hostOf("https://example.com/a/b?c=1"))
        assertEquals("example.com", DarkSiteOverrides.hostOf("https://www.example.com"))
        assertEquals("example.com", DarkSiteOverrides.hostOf("example.com/path"))
        assertEquals("example.com", DarkSiteOverrides.hostOf("http://EXAMPLE.com:8080/x"))
        assertNull(DarkSiteOverrides.hostOf("about:blank"))
        assertNull(DarkSiteOverrides.hostOf("data:text/html,hi"))
        assertNull(DarkSiteOverrides.hostOf(null))
        assertNull(DarkSiteOverrides.hostOf(""))
    }

    @Test
    fun excludingASiteCoversEveryPageOnIt() {
        val store = DarkSiteOverrides(MemoryStorage())
        store.setExcluded("https://www.example.com/some/page", excluded = true)
        assertTrue(store.isExcluded("https://example.com/another/page"))
        assertTrue(store.isExcluded("http://EXAMPLE.com"))
        assertFalse(store.isExcluded("https://other.com"))
        // One entry, not one per spelling.
        assertEquals(setOf("example.com"), store.hosts())
    }

    @Test
    fun pressingItTwiceDoesNotToggleBack() {
        val store = DarkSiteOverrides(MemoryStorage())
        store.setExcluded("https://example.com", excluded = true)
        store.setExcluded("https://example.com", excluded = true)
        assertTrue(store.isExcluded("https://example.com"))
        assertEquals(setOf("example.com"), store.hosts())
    }

    @Test
    fun includingAgainRemovesIt() {
        val store = DarkSiteOverrides(MemoryStorage())
        store.setExcluded("https://example.com", excluded = true)
        store.setExcluded("https://example.com", excluded = false)
        assertFalse(store.isExcluded("https://example.com"))
        assertTrue(store.hosts().isEmpty())
    }

    @Test
    fun aUrlWithNoHostIsNeverExcludedAndNeverWrites() {
        val storage = MemoryStorage(setOf("example.com"))
        val store = DarkSiteOverrides(storage)
        assertFalse(store.isExcluded("about:blank"))
        store.setExcluded("about:blank", excluded = true)
        assertEquals(setOf("example.com"), storage.hosts)
    }

    @Test
    fun localhostIsAHostEvenWithoutADot() {
        assertEquals("localhost", DarkSiteOverrides.hostOf("http://localhost:8080/x"))
        assertTrue(DarkSiteOverrides(MemoryStorage()).setHostExcluded("localhost", true).contains("localhost"))
    }
}
