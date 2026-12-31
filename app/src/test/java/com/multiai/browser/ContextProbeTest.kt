package com.multiai.browser

import com.multiai.browser.scraper.BriefFit
import com.multiai.browser.scraper.ContextConfidence
import com.multiai.browser.scraper.ContextProbe
import com.multiai.browser.scraper.ScraperProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r286: the context probe.
 *
 * The rule under test: the probe reports what the page shows and says "unknown" for everything else. A
 * number the app cannot stand on must never reach the user, and the fit verdict must never claim a brief
 * fits when the app does not know the budget.
 */
class ContextProbeTest {

    private val profile = ScraperProfile(
        providerId = "gemini",
        displayName = "Gemini",
        hostPatterns = listOf("gemini.google.com"),
        messageTurnSelector = "message-content",
        userMessageSelector = "user-query",
        assistantMessageSelector = "model-response",
        codeBlockSelector = "pre code",
        stripSelectors = emptyList(),
        fileInputSelector = "input[type='file']"
    )

    @Test
    fun aPageThatDoesNotAnswerGivesUnknownAndNotANumber() {
        val facts = ContextProbe.fromProbe("gemini", null)
        assertNull(facts.model)
        assertNull(facts.attachmentPossible)
        assertNull(facts.contextTokens)
        assertEquals(ContextConfidence.UNKNOWN, facts.confidence)
        assertFalse(facts.knowsContextLimit)
        assertTrue(facts.reason.contains("did not answer"))
    }

    @Test
    fun theModelIsReadFromThePageWhenThePageShowsOne() {
        val facts = ContextProbe.fromProbe("gemini", """{"model":"Gemini 2.5 Pro","attachmentPossible":true,"contextTokens":null}""")
        assertEquals("Gemini 2.5 Pro", facts.model)
        assertEquals(true, facts.attachmentPossible)
        assertEquals(ContextConfidence.MEASURED, facts.confidence)
        assertNull(facts.contextTokens)
    }

    @Test
    fun anAbsentAttachmentInputIsAnAnswerRatherThanUnknown() {
        val facts = ContextProbe.fromProbe("gemini", """{"model":"","attachmentPossible":false,"contextTokens":null}""")
        assertEquals(false, facts.attachmentPossible)
        assertNull(facts.model)
        assertTrue(facts.source.contains("no file input"))
    }

    @Test
    fun anUnansweredAttachmentQuestionStaysUnknown() {
        val facts = ContextProbe.fromProbe("gemini", """{"model":"X","attachmentPossible":null,"contextTokens":null}""")
        assertNull(facts.attachmentPossible)
        assertTrue(facts.source.contains("did not answer about attachments"))
    }

    @Test
    fun withNoKnownBudgetTheVerdictSaysItDoesNotKnowAndClaimsNoFit() {
        val facts = ContextProbe.fromProbe("gemini", """{"model":"X","attachmentPossible":true,"contextTokens":null}""")
        val verdict = ContextProbe.fit(facts, briefChars = 40_000)
        assertEquals(BriefFit.UNKNOWN, verdict.fit)
        assertFalse("an unknown verdict must not be dressed as measured", verdict.isMeasured)
        assertTrue(verdict.sentence.contains("does not know"))
        assertTrue(verdict.sentence.contains("40000"))
        assertTrue(verdict.sentence.contains("cannot be promised"))
    }

    @Test
    fun aDeclaredBudgetIsUsedAndItsBoundariesHold() {
        val facts = ContextProbe.fromProbe("gemini", """{"model":"X","attachmentPossible":true,"contextTokens":100000}""")
        assertEquals(100000, facts.contextTokens)
        // Four characters per token, a quarter held back: 100k tokens -> 300k characters of budget.
        assertEquals(BriefFit.FITS, ContextProbe.fit(facts, 10_000).fit)
        assertEquals(BriefFit.TIGHT, ContextProbe.fit(facts, 200_000).fit)
        assertEquals(BriefFit.TOO_LONG, ContextProbe.fit(facts, 400_000).fit)
        assertTrue(ContextProbe.fit(facts, 400_000).isMeasured)
    }

    @Test
    fun aQuotedAnswerIsUnwrappedLikeEveryOtherEvalResult() {
        val facts = ContextProbe.fromProbe("gemini", "\"{\\\"model\\\":\\\"Q\\\",\\\"attachmentPossible\\\":true,\\\"contextTokens\\\":null}\"")
        assertEquals("Q", facts.model)
    }

    @Test
    fun anUnreadableAnswerIsUnknownRatherThanHalfParsed() {
        val facts = ContextProbe.fromProbe("gemini", "not json at all")
        assertEquals(ContextConfidence.UNKNOWN, facts.confidence)
        assertTrue(facts.reason.contains("could not be read"))
    }

    @Test
    fun theProbeScriptAsksAboutTheProfilesOwnFileInputAndNeverInventsATokenCount() {
        val script = ContextProbe.buildProbeScript(profile)
        assertTrue(script.contains("input[type='file']"))
        assertTrue(script.contains("contextTokens: null"))
        assertFalse("the probe must not compute a token number", script.contains("Math.round"))
    }

    @Test
    fun everyUnknownReasonNamesWhatCouldNotBeRead() {
        val facts = ContextProbe.fromProbe("claude", """{"model":"","attachmentPossible":null,"contextTokens":null}""")
        assertTrue(facts.source.contains("model:"))
        assertTrue(facts.source.contains("attachment:"))
        assertTrue(facts.source.contains("context size:"))
        assertTrue(facts.reason.contains("does not know"))
    }

    // ── r292: the handoff gate ───────────────────────────────────────────────────────────────────────

    /**
     * The requirement this pins: the sentence the handoff shows is the one ContextProbe.fit produced, not a
     * second calculation that could drift from it. Same inputs, same FitVerdict, both fields.
     */
    @Test
    fun theHandoffGateCarriesTheProbesOwnVerdictRatherThanASecondCalculation() {
        val answered = """{"model":"gemini-2.5-pro","attachmentPossible":true,"contextTokens":200000}"""
        val cases = listOf(
            Triple("gemini", answered, 900),
            Triple("gemini", answered, 700000),
            Triple("deepseek", null, 40000),
            Triple("chatgpt", "not json at all", 40000)
        )
        for ((providerId, raw, briefChars) in cases) {
            val facts = if (raw == null) ContextProbe.unknown(providerId, "the probe could not run")
            else ContextProbe.fromProbe(providerId, raw)
            val expected = ContextProbe.fit(facts, briefChars)
            val gate = ContextProbe.handoffGate(providerId, raw, briefChars)
            assertEquals(expected.fit, gate.verdict.fit)
            assertEquals(expected.sentence, gate.verdict.sentence)
        }
    }

    @Test
    fun anUnknownBudgetWarnsInTheAppsOwnWordsAndShowsNoNumber() {
        // Every provider in this app's profile set has an unknown budget, so this is the sentence he sees.
        val gate = ContextProbe.handoffGate("deepseek", null, briefChars = 24000, pageWillBeReplaced = true)
        assertTrue(gate.needsConfirmation)
        assertEquals(BriefFit.UNKNOWN, gate.verdict.fit)
        assertTrue(gate.verdict.sentence.contains("does not know how much context"))
        assertFalse(gate.verdict.sentence.contains("budget of about"))
        assertEquals(24000, gate.briefChars)
    }

    /**
     * Requirement: a probe that cannot run must not turn into a handoff that does not happen. No probe
     * answer, no tap - the transfer starts exactly as it did before this round.
     */
    @Test
    fun aProbeThatCouldNotRunAsksForNothingSoTheHandoffProceedsAsBefore() {
        val gate = ContextProbe.handoffGate("claude", probeRaw = null, briefChars = 40000)
        assertFalse(gate.needsConfirmation)
        assertFalse(gate.probeRan)
    }

    @Test
    fun aBriefThatFitsAMeasuredBudgetDoesNotStopTheHandoff() {
        val raw = """{"model":"gemini-2.5-pro","attachmentPossible":true,"contextTokens":200000}"""
        val gate = ContextProbe.handoffGate("gemini", raw, briefChars = 1000)
        assertEquals(BriefFit.FITS, gate.verdict.fit)
        assertFalse(gate.needsConfirmation)
        assertTrue(gate.probeRan)
    }

    @Test
    fun aBriefOverAMeasuredBudgetWarnsAndStillHandsOver() {
        val raw = """{"model":"gemini-2.5-pro","attachmentPossible":true,"contextTokens":200000}"""
        val gate = ContextProbe.handoffGate("gemini", raw, briefChars = 700000)
        assertEquals(BriefFit.TOO_LONG, gate.verdict.fit)
        assertTrue(gate.needsConfirmation)
        assertTrue(gate.verdict.sentence.contains("Shorten it or send it as an attachment"))
    }

    @Test
    fun noBriefMeansNoWarningAtAll() {
        val gate = ContextProbe.handoffGate("gemini", null, briefChars = 0, pageWillBeReplaced = true)
        assertFalse(gate.needsConfirmation)
        assertEquals(0, gate.briefChars)
    }
}
