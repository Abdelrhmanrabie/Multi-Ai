package com.multiai.browser

import com.multiai.browser.scraper.HandoffInjector
import com.multiai.browser.scraper.ScraperProfile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandoffInjectorTest {

    @Test
    fun quotaAwareRawMdDefaultAndTransferPromptWorkCorrectly() {
        // Strict-quota providers like Claude ALWAYS default OFF even below 12,000 chars
        assertFalse(HandoffInjector.shouldDefaultAttachRawMd(4_500, isStrictQuotaTarget = true))
        assertFalse(HandoffInjector.shouldDefaultAttachRawMd(15_000, isStrictQuotaTarget = true))
        // Non-strict providers only auto-suggest ON when under 12,000 chars
        assertTrue(HandoffInjector.shouldDefaultAttachRawMd(4_500, isStrictQuotaTarget = false))
        assertFalse(HandoffInjector.shouldDefaultAttachRawMd(12_000, isStrictQuotaTarget = false))
        assertFalse(HandoffInjector.shouldDefaultAttachRawMd(25_000, isStrictQuotaTarget = false))

        val briefOnlyPrompt = HandoffInjector.buildTransferPrompt(
            handoffBriefContent = "## 1. Core Objective & Current Goal\nBuild Step 5",
            sourceProviderLabel = "ChatGPT",
            rawTranscriptFileName = "chat_transcript_20261124_180000.md",
            attachRawMd = false
        )
        assertTrue(briefOnlyPrompt.contains("Brief-Only Mode"))
        assertTrue(briefOnlyPrompt.contains("## 1. Core Objective & Current Goal"))
        assertFalse(briefOnlyPrompt.contains("chat_transcript_20261124_180000.md"))

        val withRawPrompt = HandoffInjector.buildTransferPrompt(
            handoffBriefContent = "## 1. Core Objective & Current Goal\nBuild Step 5",
            sourceProviderLabel = "ChatGPT",
            rawTranscriptFileName = "chat_transcript_20261124_180000.md",
            attachRawMd = true
        )
        assertTrue(withRawPrompt.contains("transferred from ChatGPT"))
        assertTrue(withRawPrompt.contains("chat_transcript_20261124_180000.md"))
        assertTrue(withRawPrompt.contains("## 1. Core Objective & Current Goal"))
    }

    @Test
    fun injectScriptUsesNativeSetterExecCommandAndEventsWithoutAutoSubmit() {
        val profile = ScraperProfile(
            providerId = "claude",
            displayName = "Claude",
            hostPatterns = listOf("claude.ai"),
            messageTurnSelector = "",
            userMessageSelector = "",
            assistantMessageSelector = "",
            codeBlockSelector = "pre code",
            stripSelectors = emptyList(),
            inputSelectors = listOf("div.ProseMirror[contenteditable='true']", "textarea")
        )

        val script = HandoffInjector.buildInjectPromptScript(profile, "Test handoff brief")
        assertTrue(script.contains("HTMLTextAreaElement.prototype"))
        assertTrue(script.contains("execCommand('insertText'"))
        // The script resolves the constructor at runtime (`InputEvtCtor`), because a page that
        // shadows `InputEvent` would otherwise break the dispatch. The alias is the real form.
        assertTrue(script.contains("new InputEvtCtor('beforeinput'"))
        assertTrue(script.contains("new EvtCtor('change'"))
        // `keyup` goes through the same runtime-resolved constructor (`KeyEvtCtor`) as the other two,
        // for the same reason: a page that shadows `KeyboardEvent` must not break the dispatch.
        assertTrue(script.contains("new KeyEvtCtor('keyup'"))
        assertTrue(script.contains("div.ProseMirror[contenteditable='true']"))
        assertFalse(script.contains(".submit("))
    }

    @Test
    fun transferPromptStripsExternalHttpLinksCleanly() {
        val cleaned = HandoffInjector.stripExternalLinks(
            "Source: https://chatgpt.com/c/12345 and content://media/1 plus BrowserViewModel.kt"
        )
        assertFalse(cleaned.contains("https://"))
        assertFalse(cleaned.contains("content://"))
        assertTrue(cleaned.contains("BrowserViewModel.kt"))

        val prompt = HandoffInjector.buildTransferPrompt(
            handoffBriefContent = "Source Chat: https://claude.ai/chat/abc\nKeep File: HandoffInjector.kt",
            sourceProviderLabel = "Claude #1",
            rawTranscriptFileName = "chat.md",
            attachRawMd = false
        )
        assertFalse(prompt.contains("https://claude.ai"))
        assertTrue(prompt.contains("HandoffInjector.kt"))
    }

    @Test
    fun transferPromptKeepsUrlsInsideFencedCodeBlocks() {
        val cleaned = HandoffInjector.stripExternalLinks(
            "Run this:\n" +
                "```bash\n" +
                "curl https://api.example.com/v1/chat\n" +
                "```\n" +
                "Docs: https://example.com/docs"
        )
        assertTrue("code block must survive verbatim", cleaned.contains("https://api.example.com/v1/chat"))
        assertTrue(cleaned.contains("curl "))
        assertFalse("prose URL must still be removed", cleaned.contains("https://example.com/docs"))
    }

    @Test
    fun scriptsSupportShadowDomBeforeInputPasteFallbackAndDragDropAttachment() {
        val profile = ScraperProfile(
            providerId = "chatgpt",
            displayName = "ChatGPT",
            hostPatterns = listOf("chatgpt.com"),
            messageTurnSelector = "",
            userMessageSelector = "",
            assistantMessageSelector = "",
            codeBlockSelector = "pre code",
            stripSelectors = emptyList(),
            inputSelectors = listOf("#prompt-textarea", "textarea")
        )

        val readyScript = HandoffInjector.buildReadyCheckScript(profile)
        assertTrue(readyScript.contains("shadowRoot"))
        assertTrue(readyScript.contains("isVisibleEditable"))

        val injectScript = HandoffInjector.buildInjectPromptScript(profile, "Line 1\nLine 2")
        assertTrue(injectScript.contains("beforeinput"))
        assertTrue(injectScript.contains("ClipboardEvent"))
        assertTrue(injectScript.contains("_valueTracker"))
        assertTrue(injectScript.contains("collapse(false)"))

        val attachScript = HandoffInjector.buildAttachMarkdownFileScript(profile, "brief.md", "# Test")
        assertTrue(attachScript.contains("HTMLInputElement.prototype"))
        assertTrue(attachScript.contains("dragenter"))
        assertTrue(attachScript.contains("DragEvent"))
    }

    @Test
    fun upgradedScriptsCoverIframeTraversalVisibilityGuardsImeTrustedParagraphsAndMarkdownFileFilter() {
        assertTrue(HandoffInjector.isFileChooserCompatibleWithMarkdown(null))
        assertTrue(HandoffInjector.isFileChooserCompatibleWithMarkdown(emptyArray()))
        assertTrue(HandoffInjector.isFileChooserCompatibleWithMarkdown(arrayOf("*/*", "image/*")))
        assertTrue(HandoffInjector.isFileChooserCompatibleWithMarkdown(arrayOf(".md, text/markdown")))
        assertFalse(HandoffInjector.isFileChooserCompatibleWithMarkdown(arrayOf("image/*", "video/*")))

        val parsed = HandoffInjector.parseAttachmentResult(
            "{\"attached\":true,\"pasted\":true,\"pasteHandled\":false,\"inputMatched\":true,\"matchedInputCount\":1,\"hasCompatibleFileInput\":true,\"dropped\":false}"
        )
        assertTrue(parsed.attached)
        assertTrue(parsed.pasted)
        assertFalse(parsed.pasteHandled)
        assertTrue(parsed.inputMatched)
        assertTrue(parsed.matchedInputCount == 1)
        assertTrue(parsed.hasCompatibleFileInput)

        val profile = ScraperProfile(
            providerId = "gemini",
            displayName = "Gemini",
            hostPatterns = listOf("gemini.google.com"),
            messageTurnSelector = "",
            userMessageSelector = "",
            assistantMessageSelector = "",
            codeBlockSelector = "pre code",
            stripSelectors = emptyList(),
            inputSelectors = listOf("rich-textarea div.ql-editor[contenteditable='true']")
        )

        val readyScript = HandoffInjector.buildReadyCheckScript(profile)
        assertTrue(readyScript.contains("contentDocument"))
        assertTrue(readyScript.contains("getComputedStyle"))
        assertTrue(readyScript.contains("aria-disabled"))
        assertTrue(readyScript.contains("inert"))

        val injectScript = HandoffInjector.buildInjectPromptScript(profile, "Paragraph 1\n\nParagraph 2")
        assertTrue(injectScript.contains("compositionend"))
        assertTrue(injectScript.contains("didApplyPrompt"))
        assertTrue(injectScript.contains("applyTrustedParagraphDom"))
        assertTrue(injectScript.contains("ql-blank"))
        assertTrue(injectScript.contains("composed: true"))
        assertFalse(injectScript.contains("innerHTML"))
        assertFalse(injectScript.contains(".submit("))

        val attachScript = HandoffInjector.buildAttachMarkdownFileScript(profile, "handoff.md", "# Snapshot")
        assertTrue(attachScript.contains("isCompatibleFileInput"))
        assertTrue(attachScript.contains("pasteHandled"))
        assertTrue(attachScript.contains("!pasteHandled && !inputMatched"))
        assertTrue(attachScript.contains("matchedInputCount"))
        assertTrue(attachScript.contains("hasCompatibleFileInput"))

    }

    @Test
    fun aFailedReadBackEarnsExactlyOneRetryAndNeverMore() {
        // A rich editor can take the events and drop the text when its own state settles. One retry
        // fixes that; a page that refuses twice will refuse a third time, so the loop is bounded here
        // rather than at the call site.
        assertTrue(HandoffInjector.shouldRetryInjection(attempt = 1, verified = false))
        assertTrue(!HandoffInjector.shouldRetryInjection(attempt = 2, verified = false))
        assertTrue(!HandoffInjector.shouldRetryInjection(attempt = 1, verified = true))
        assertEquals(2, HandoffInjector.MAX_INJECTION_ATTEMPTS)
    }

    @Test
    fun theFailureLineSaysWhatWasMeasuredAndAfterHowManyAttempts() {
        assertEquals(
            "measured 0 of 4096 characters in the prompt box after 1 attempt",
            HandoffInjector.injectionFailureReason(measuredLength = 0, expectedLength = 4096, attempts = 1)
        )
        assertEquals(
            "measured 120 of 4096 characters in the prompt box after 2 attempts",
            HandoffInjector.injectionFailureReason(measuredLength = 120, expectedLength = 4096, attempts = 2)
        )
    }

    @Test
    fun anInjectionResultCarriesTheAttemptCountAndDefaultsToOne() {
        val parsed = HandoffInjector.parseInjectionResult(
            "{\"injected\":true,\"matchedSelector\":\"textarea\",\"contentLength\":10}"
        )
        assertTrue(parsed.injected)
        assertEquals(1, parsed.attempts)
        assertEquals(2, parsed.copy(attempts = 2).attempts)
    }
}
