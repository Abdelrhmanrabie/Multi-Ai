package com.multiai.browser

import com.multiai.browser.scraper.ComposerDraftGuard
import com.multiai.browser.scraper.HandoffInjector
import com.multiai.browser.scraper.ScraperProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r256: the app must never type over text the user is in the middle of writing.
 *
 * Two halves. [ComposerDraftGuard] is the decision, tested directly because it is pure. The injected
 * script is the other half, and it cannot be run here (no WebView in a JVM test), so its shape is tested
 * instead: the guard has to come before anything that touches the editor, the stamp has to be written
 * after our own text, and the blocked payload has to be readable by [HandoffInjector.parseInjectionResult].
 *
 * The reason this deserves this much testing: a wrong answer here destroys the user's own words, and
 * there is no undo in the app.
 */
class ComposerDraftGuardTest {

    private fun profile(id: String = "chatgpt") = ScraperProfile(
        providerId = id,
        displayName = id,
        hostPatterns = listOf("$id.example"),
        messageTurnSelector = "",
        userMessageSelector = "",
        assistantMessageSelector = "",
        codeBlockSelector = "pre code",
        stripSelectors = emptyList(),
        inputSelectors = listOf("#prompt-textarea", "textarea", "div[contenteditable='true']")
    )

    // ---- the decision -------------------------------------------------------------------------

    @Test
    fun anEmptyComposerIsTyped() {
        assertEquals(ComposerDraftGuard.Outcome.Empty, ComposerDraftGuard.evaluate("", null, -1))
        assertEquals(ComposerDraftGuard.Outcome.Empty, ComposerDraftGuard.evaluate("   \n\t ", null, -1))
        assertEquals(ComposerDraftGuard.Outcome.Empty, ComposerDraftGuard.evaluate("\u200B", null, -1))
    }

    @Test
    fun aUserDraftStopsTheInjectionAndKeepsItsText() {
        val text = "Half a paragraph I am still writing"
        val outcome = ComposerDraftGuard.evaluate(text, ownerToken = null, writtenLength = -1)
        assertTrue("a composer holding text with no stamp must be treated as the user's", outcome is ComposerDraftGuard.Outcome.UserDraft)
        val draft = outcome as ComposerDraftGuard.Outcome.UserDraft
        assertEquals(text, draft.preview)
        assertEquals(text.length, draft.length)
    }

    @Test
    fun ourOwnUneditedTextIsOursToReplace() {
        val text = "## 1. Core Objective\nShip the draft guard"
        val outcome = ComposerDraftGuard.evaluate(
            existingText = text,
            ownerToken = ComposerDraftGuard.OWNER_TOKEN,
            writtenLength = ComposerDraftGuard.normalise(text).length
        )
        assertEquals(ComposerDraftGuard.Outcome.OursToReplace(sameRun = true), outcome)
    }

    @Test
    fun ourTextThatTheUserThenEditedStopsTheInjection() {
        val outcome = ComposerDraftGuard.evaluate(
            existingText = "## 1. Core Objective\nShip the draft guard, and also this bit I typed",
            ownerToken = ComposerDraftGuard.OWNER_TOKEN,
            writtenLength = ComposerDraftGuard.normalise("## 1. Core Objective\nShip the draft guard").length
        )
        assertTrue("an edited brief is the user's text now", outcome is ComposerDraftGuard.Outcome.UserDraft)
    }

    @Test
    fun aStampFromSomewhereElseIsNotOurs() {
        val outcome = ComposerDraftGuard.evaluate(
            existingText = "some text",
            ownerToken = "another-app",
            writtenLength = "some text".length
        )
        assertTrue(outcome is ComposerDraftGuard.Outcome.UserDraft)
    }

    @Test
    fun normalisationMatchesTheInjectedScript() {
        // The script strips zero-width characters, folds CRLF and trims before comparing. If the two
        // normalisations drift apart, a brief we wrote would look edited and the guard would block our
        // own retry.
        val raw = "  \u200Bline one\r\nline two\u200B  "
        assertEquals("line one\nline two", ComposerDraftGuard.normalise(raw))
        val outcome = ComposerDraftGuard.evaluate(
            existingText = raw,
            ownerToken = ComposerDraftGuard.OWNER_TOKEN,
            writtenLength = "line one\nline two".length
        )
        assertEquals(ComposerDraftGuard.Outcome.OursToReplace(sameRun = true), outcome)
    }

    @Test
    fun theStopSentenceSaysWhatHappenedAndWhatToDo() {
        val sentence = ComposerDraftGuard.stopMessage("my half-written note")
        assertTrue(sentence.contains("nothing was typed over it"))
        assertTrue(sentence.contains("Clear it or send it"))
        assertTrue(sentence.contains("my half-written note"))
    }

    @Test
    fun theStopSentenceQuotesAtMostEightyCharactersAndOneLine() {
        val long = "word ".repeat(60) + "\nand a second line"
        val sentence = ComposerDraftGuard.stopMessage(long)
        val quoted = sentence.substringAfter("It starts \"").substringBefore("\".")
        assertTrue("quote is ${quoted.length} characters", quoted.length <= ComposerDraftGuard.PREVIEW_CHARS)
        assertFalse("the quote must not carry the user's line breaks", quoted.contains("\n"))
    }

    // ---- the injected script ------------------------------------------------------------------

    @Test
    fun theScriptChecksTheComposerBeforeItTouchesTheEditor() {
        val script = HandoffInjector.buildInjectPromptScript(profile(), "brief text")
        val guardAt = script.indexOf("blockedByDraft")
        val focusAt = script.indexOf("target.focus(")
        val writeAt = script.indexOf("execCommand('insertText'")
        assertTrue("the script has no guard", guardAt >= 0)
        assertTrue("the guard must run before the editor is focused", guardAt < focusAt)
        assertTrue("the guard must run before anything is written", guardAt < writeAt)
    }

    @Test
    fun theScriptStampsOurOwnTextAfterWritingIt() {
        val script = HandoffInjector.buildInjectPromptScript(profile(), "brief text")
        val guardAt = script.indexOf("blockedByDraft")
        val stampAt = script.indexOf("setAttribute(OWNER_ATTR")
        assertTrue("the script never stamps what it wrote, so the next injection cannot tell it apart", stampAt > 0)
        assertTrue("the stamp must come after the guard, not before it", stampAt > guardAt)
        assertTrue(script.contains("data-multiai-owner"))
        assertTrue(script.contains("data-multiai-written-len"))
    }

    @Test
    fun everyProviderGetsTheGuardBecauseItLivesInTheSharedBuilder() {
        // The guard is in buildInjectPromptScript, which is the one function all five writing paths call.
        // If it ever moves into a caller, one provider or one path loses it silently.
        for (id in listOf("chatgpt", "claude", "gemini", "grok", "zai")) {
            val script = HandoffInjector.buildInjectPromptScript(profile(id), "brief")
            assertTrue("$id lost the guard", script.contains("blockedByDraft"))
        }
    }

    @Test
    fun aBlockedPayloadBecomesTheStopSentenceAndIsNotRetried() {
        val raw = """{"injected":false,"verified":false,"blockedByDraft":true,"matchedSelector":"#prompt-textarea","contentLength":0,"existingLength":27,"existingPreview":"my half-written paragraph","reason":"Composer already holds text this app did not type"}"""
        val parsed = HandoffInjector.parseInjectionResult(raw)
        assertFalse(parsed.injected)
        assertTrue("the guard result must be flagged, not treated as a failed injection", parsed.blockedByDraft)
        assertEquals("my half-written paragraph", parsed.existingPreview)
        assertTrue(
            "the user must get the actionable sentence, not the page's reason",
            parsed.reason!!.contains("Clear it or send it")
        )
        assertFalse(
            "a guard stop must never be retried: the retry would re-read the same paragraph",
            HandoffInjector.shouldRetryInjection(1, parsed.injected, parsed.blockedByDraft)
        )
        assertTrue(
            "an ordinary failed injection is still retried once",
            HandoffInjector.shouldRetryInjection(1, verified = false, blockedByDraft = false)
        )
    }
}
