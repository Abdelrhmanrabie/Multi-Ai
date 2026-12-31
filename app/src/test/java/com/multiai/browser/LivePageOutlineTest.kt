package com.multiai.browser

import com.multiai.browser.scraper.LivePageOutline
import com.multiai.browser.scraper.ScraperProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LivePageOutlineTest {

    @Test
    fun parseItemsHandlesDoubleQuotedWebViewResult() {
        val webViewString = "\"[{\\\"index\\\":0,\\\"kind\\\":\\\"turn\\\",\\\"label\\\":\\\"Explain Raft consensus\\\"},{\\\"index\\\":1,\\\"kind\\\":\\\"heading\\\",\\\"label\\\":\\\"Leader Election\\\"}]\""
        val parsed = LivePageOutline.parseItems(webViewString)
        assertEquals(2, parsed.size)
        assertEquals(0, parsed[0].index)
        assertEquals("turn", parsed[0].kind)
        assertEquals("Explain Raft consensus", parsed[0].label)
        assertEquals(1, parsed[1].index)
        assertEquals("heading", parsed[1].kind)
    }

    @Test
    fun extractAndJumpScriptsIncludeExpectedTargets() {
        val profile = ScraperProfile(
            providerId = "test",
            displayName = "Test",
            hostPatterns = listOf("example.com"),
            messageTurnSelector = ".turn",
            userMessageSelector = ".user-msg",
            assistantMessageSelector = ".assistant-msg",
            codeBlockSelector = "pre code",
            stripSelectors = emptyList()
        )
        val extract = LivePageOutline.extractScript(profile)
        assertTrue(extract.contains("\".user-msg\""))
        assertTrue(extract.contains("__multiaiOutlineNodes"))
        val jump = LivePageOutline.jumpScript(3)
        assertTrue(jump.contains("list[3]"))
        assertTrue(jump.contains("scrollIntoView"))
    }
}
