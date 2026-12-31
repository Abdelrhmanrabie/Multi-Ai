package com.multiai.browser

import com.multiai.browser.scraper.QuotaTriggers
import com.multiai.browser.scraper.ScraperProfile
import com.multiai.browser.webview.QuotaDetectorBridge
import org.junit.Assert.assertTrue
import org.junit.Test

class QuotaDetectorTest {

    @Test
    fun generatedObserverScriptIncludesBridgeNameSelectorsAndChatExclusion() {
        val profile = ScraperProfile(
            providerId = "chatgpt",
            displayName = "ChatGPT",
            hostPatterns = listOf("chatgpt.com"),
            messageTurnSelector = "[data-message-author-role]",
            userMessageSelector = "[data-message-author-role='user']",
            assistantMessageSelector = "[data-message-author-role='assistant']",
            codeBlockSelector = "pre code, pre",
            stripSelectors = listOf("button"),
            quotaTriggers = QuotaTriggers(
                textPatterns = listOf("You've reached your limit"),
                bannerSelectors = listOf("[role='alert']"),
                transientTextPatterns = listOf("Network error"),
                cooldownMs = 30_000L,
                debounceMs = 450L,
                longChatThresholdChars = 25_000
            )
        )

        val script = QuotaDetectorBridge.buildObserverScript(profile)

        assertTrue(script.contains(QuotaDetectorBridge.BRIDGE_NAME))
        assertTrue(script.contains("onQuotaLimitDetected"))
        assertTrue(script.contains("onLongChatThresholdExceeded"))
        assertTrue(script.contains("onChatLengthUpdated"))
        assertTrue(script.contains("reportLiveContextChars"))
        assertTrue(script.contains("longChatThresholdChars"))
        assertTrue(script.contains("measureScrapedChatCharacters"))
        assertTrue(script.contains("MutationObserver"))
        assertTrue(script.contains("isIgnoredChatOrEditorNode"))
        assertTrue("transient errors need their own channel", script.contains("onTransientError"))
        assertTrue(script.contains("matchTransientPattern"))
        assertTrue("a quota alert needs a corroborating signal", script.contains("hasCorroboratingQuotaSignal"))
        assertTrue(script.contains("node.nodeType === 3 ? node.parentElement : node"))
        assertTrue(script.contains("el.isContentEditable"))
        assertTrue(script.contains(".ProseMirror, .ql-editor, [role='textbox']"))
        assertTrue(script.contains("cfg.messageTurnSelector"))
        assertTrue(script.contains("You've reached your limit"))
        assertTrue(script.contains("30000"))
        assertTrue(script.contains("25000"))
    }
}
