package com.multiai.browser

import com.multiai.browser.scraper.CaptureGate
import com.multiai.browser.scraper.ScraperProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * r329: the capture gate, asserted on the sentence the user sees and on the page it names.
 *
 * r322 narrowed copilot-gh to `github.com/copilot` and recorded that a copilot-gh tab which navigates to a
 * repository still resolves to its own profile through the provider-id fallback, with r312's empty-capture guard
 * as the only thing stopping a bad save. The gate runs before the read and refuses with a reason. These tests pin
 * the three values a user depends on: which pages are refused, which are not, and the exact words.
 */
class CaptureGateTest {

    private fun profile(providerId: String, label: String, hosts: List<String>) = ScraperProfile(
        providerId = providerId,
        displayName = label,
        hostPatterns = hosts,
        messageTurnSelector = "[data-message-author-role]",
        userMessageSelector = "[data-message-author-role='user']",
        assistantMessageSelector = "[data-message-author-role='assistant']",
        codeBlockSelector = "pre code",
        stripSelectors = emptyList()
    )

    private val copilot = profile("copilot-gh", "GitHub Copilot", listOf("github.com/copilot"))
    private val huggingChat = profile("huggingchat", "HuggingChat", listOf("huggingface.co/chat"))
    private val generic = profile("generic", "Any other site", emptyList())

    @Test
    fun aCopilotTabOnARepositoryIsRefusedWithThePageAndTheRule() {
        val refusal = CaptureGate.refusal(copilot, "GitHub Copilot", "https://github.com/torvalds/linux")
        assertNotNull("a repository page is not a Copilot page", refusal)
        assertEquals("github.com/torvalds/linux", refusal!!.page)
        assertEquals("github.com/copilot", refusal.hostRule)
        assertEquals(
            "This tab is on github.com/torvalds/linux, which is not a GitHub Copilot page " +
                "(GitHub Copilot pages are github.com/copilot). Nothing was captured. Open a GitHub Copilot " +
                "conversation and capture again.",
            refusal.sentence()
        )
    }

    @Test
    fun theCopilotConversationPageIsAllowed() {
        assertNull(CaptureGate.refusal(copilot, "GitHub Copilot", "https://github.com/copilot"))
        assertNull(CaptureGate.refusal(copilot, "GitHub Copilot", "https://github.com/copilot/c/1234"))
    }

    @Test
    fun aHuggingChatTabOnTheModelHubIsRefused() {
        val refusal = CaptureGate.refusal(huggingChat, "HuggingChat", "https://huggingface.co/models?search=qwen")
        assertNotNull(refusal)
        assertEquals("the query is dropped: the user does not need it to find the page", "huggingface.co/models", refusal!!.page)
        assertEquals("huggingface.co/chat", refusal.hostRule)
    }

    @Test
    fun theHuggingChatConversationPageIsAllowed() {
        assertNull(
            CaptureGate.refusal(
                huggingChat,
                "HuggingChat",
                "https://huggingface.co/chat/conversation/65f1a2b3c4d5e6f708192a3b"
            )
        )
    }

    @Test
    fun theGenericProfileIsNeverRefused() {
        // generic has no host patterns by design: it is the profile every unclaimed site falls back to.
        assertNull(CaptureGate.refusal(generic, "Any other site", "https://example.com/a/chat"))
        assertNull(CaptureGate.refusal(generic, "Any other site", "https://github.com/torvalds/linux"))
    }

    @Test
    fun aTabWithNoUsableUrlIsNotJudged() {
        assertNull(CaptureGate.refusal(copilot, "GitHub Copilot", null))
        assertNull(CaptureGate.refusal(copilot, "GitHub Copilot", "   "))
        assertNull(CaptureGate.refusal(copilot, "GitHub Copilot", "about:blank"))
        assertNull(CaptureGate.refusal(copilot, "GitHub Copilot", "chrome://settings"))
    }

    @Test
    fun aTabWithNoLabelUsesTheProfilesOwnName() {
        val refusal = CaptureGate.refusal(copilot, "  ", "https://github.com/torvalds/linux")
        assertEquals("GitHub Copilot", refusal!!.providerLabel)
        assertEquals(
            "This tab is on github.com/torvalds/linux, which is not a GitHub Copilot page " +
                "(GitHub Copilot pages are github.com/copilot). Nothing was captured. Open a GitHub Copilot " +
                "conversation and capture again.",
            refusal.sentence()
        )
    }

    @Test
    fun aRefusalNamesTheProfileItRefusedFor() {
        assertEquals("copilot-gh", CaptureGate.refusal(copilot, "GitHub Copilot", "https://github.com/x")!!.providerId)
        assertEquals("huggingchat", CaptureGate.refusal(huggingChat, "HuggingChat", "https://huggingface.co/x")!!.providerId)
    }
}
