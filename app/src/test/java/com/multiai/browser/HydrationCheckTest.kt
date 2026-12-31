package com.multiai.browser

import com.multiai.browser.scraper.HydrationCheck
import com.multiai.browser.scraper.ScraperProfile
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptIntegrity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r321: the per-turn hydration verdict, ported from ophel's `isAssistantBodyNodeHydrated`
 * (`ophel/src/adapters/chatgpt.ts:5284`), `isRichContentHydrated` (`:5270`) and
 * `hasVisibleLoadingIndicatorInside` (`:5256`).
 *
 * Every threshold is pinned by feeding a measurement one pixel or one character either side of the number
 * ophel writes, with the number written out here rather than referenced from the constant. That is deliberate:
 * a test that compares a value against the constant it came from passes whatever the constant says, which is
 * how r320's SPINNER_SELECTOR mutation went through five green tests. Here, changing 48 to 50 in production
 * fails `aBodyUnder48PixelsIsUnhydrated` on the next run.
 */
class HydrationCheckTest {

    private fun m(
        heightPx: Int = 200,
        textLength: Int = 400,
        richContentHeightPx: Int = 0,
        loadingIndicatorVisible: Boolean = false,
        hasContentBlock: Boolean = false
    ) = HydrationCheck.Measurement(
        heightPx = heightPx,
        textLength = textLength,
        richContentHeightPx = richContentHeightPx,
        loadingIndicatorVisible = loadingIndicatorVisible,
        hasContentBlock = hasContentBlock
    )

    @Test
    fun aBodyUnder48PixelsIsUnhydrated() {
        val under = HydrationCheck.judge(listOf(m(heightPx = 47, textLength = 500)))
        assertEquals(1, under.unhydrated.size)
        assertTrue(under.unhydrated[0].reason.contains("47 px"))
        assertTrue(under.unhydrated[0].reason.contains("48 px"))

        val at = HydrationCheck.judge(listOf(m(heightPx = 48, textLength = 24)))
        assertTrue(at.complete)
    }

    @Test
    fun twentyFourCharactersIsTheTextThreshold() {
        val under = HydrationCheck.judge(listOf(m(heightPx = 60, textLength = 23)))
        assertEquals(1, under.unhydrated.size)
        assertTrue(under.unhydrated[0].reason.contains("23 character(s)"))

        val at = HydrationCheck.judge(listOf(m(heightPx = 60, textLength = 24)))
        assertTrue(at.complete)
    }

    @Test
    fun aTallBodyWithAnyTextIsHydrated() {
        assertTrue(HydrationCheck.judge(listOf(m(heightPx = 180, textLength = 1))).complete)
        assertEquals(1, HydrationCheck.judge(listOf(m(heightPx = 179, textLength = 1))).unhydrated.size)
    }

    @Test
    fun richContentOf24PixelsHydrates() {
        assertTrue(
            "a 24 px rendered block is enough",
            HydrationCheck.judge(listOf(m(heightPx = 60, textLength = 0, richContentHeightPx = 24))).complete
        )
        assertEquals(
            "23 px is not",
            1,
            HydrationCheck.judge(listOf(m(heightPx = 60, textLength = 0, richContentHeightPx = 23))).unhydrated.size
        )
    }

    @Test
    fun aVisibleLoadingIndicatorWinsOverEverythingElse() {
        val report = HydrationCheck.judge(
            listOf(m(heightPx = 900, textLength = 5000, richContentHeightPx = 400, loadingIndicatorVisible = true))
        )
        assertEquals(1, report.unhydrated.size)
        assertTrue(report.unhydrated[0].reason.contains("loading indicator"))
    }

    @Test
    fun aRenderedBlockIsEnough() {
        assertTrue(
            HydrationCheck.judge(listOf(m(heightPx = 60, textLength = 3, hasContentBlock = true))).complete
        )
    }

    @Test
    fun theSummaryLineSaysHowManyLoaded() {
        val report = HydrationCheck.judge(listOf(m(), m(heightPx = 10), m()))
        assertEquals(
            "- **Hydration**: 2 of 3 assistant turns looked loaded (not complete)",
            HydrationCheck.summaryLine(report)
        )
        assertEquals(
            "- **Hydration**: 3 of 3 assistant turns looked loaded",
            HydrationCheck.summaryLine(HydrationCheck.judge(listOf(m(), m(), m())))
        )
    }

    @Test
    fun aReadThatMeasuredNothingSaysSo() {
        val empty = HydrationCheck.parse(null)
        assertEquals(0, empty.totalTurns)
        assertFalse(HydrationCheck.summaryLine(empty).contains("of 0"))
        assertTrue(HydrationCheck.summaryLine(empty).contains("no assistant turns were measured"))

        assertEquals(0, HydrationCheck.parse("not json").totalTurns)
        assertEquals(0, HydrationCheck.parse("{\"turns\":[]}").totalTurns)
    }

    @Test
    fun aWrappedResultFromTheWebViewIsRead() {
        // evaluateJavascriptAsync hands back the script's return value as a JSON string literal, not as the
        // object, so the report has to be readable from exactly that shape.
        val payload = "{\"turns\":[{\"h\":10,\"t\":1},{\"h\":300,\"t\":800}]}"
        val wrapped = org.json.JSONObject.quote(payload)
        val report = HydrationCheck.parse(wrapped)
        assertEquals(2, report.totalTurns)
        assertEquals(1, report.unhydrated.size)
        assertEquals(1, report.unhydrated[0].turnNumber)
    }

    @Test
    fun theWarningNamesTheTurnAndTheReason() {
        val report = HydrationCheck.judge(listOf(m(), m(heightPx = 12, textLength = 2)))
        val lines = HydrationCheck.warningLines(report)
        assertEquals(1, report.unhydrated.size)
        assertTrue(lines[0].contains("1 assistant turn(s) still looked unhydrated"))
        assertTrue(lines[2].startsWith("- assistant turn 2: "))
        assertTrue(lines[2].contains("12 px"))
        assertTrue(HydrationCheck.warningLines(HydrationCheck.judge(listOf(m()))).isEmpty())
    }

    @Test
    fun theHeaderCarriesBothLines() {
        val integrity = TranscriptIntegrity.of(
            totalBlocks = 3,
            classifiedBlocks = 2,
            unknown = listOf(
                TranscriptIntegrity.UnknownBlock(messageUuid = "abc12345", hint = "block:video", preview = "x")
            )
        )
        val hydration = HydrationCheck.judge(listOf(m(), m(heightPx = 9)))
        val header = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = "ChatGPT",
            sourceUrl = "https://chatgpt.com/c/1",
            pageTitle = "A chat",
            messageCount = 2,
            integrity = integrity,
            hydration = hydration
        )
        assertTrue("the block line is there", header.contains("**Integrity**"))
        assertTrue("the hydration line is there", header.contains("**Hydration**: 1 of 2 assistant turns looked loaded"))
        assertTrue("and the turn is named", header.contains("- assistant turn 2: "))
    }

    @Test
    fun theMomentIsWhateverTheCallerSaysItIs() {
        val report = HydrationCheck.judge(listOf(m(), m(heightPx = 9)))
        assertTrue(HydrationCheck.warningLines(report)[0].contains("when this page was read"))
        assertTrue(
            HydrationCheck.warningLines(report, "when the capture ended")[0]
                .contains("when the capture ended")
        )
    }

    @Test
    fun aManualCaptureHeaderSaysWhenItMeasured() {
        val hydration = HydrationCheck.judge(listOf(m(), m(heightPx = 9)))
        val header = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = "ChatGPT",
            sourceUrl = "https://chatgpt.com/c/1",
            pageTitle = "A chat",
            messageCount = 2,
            extractionTier = "manual_scroll",
            hydration = hydration,
            hydrationMoment = "when the capture ended"
        )
        assertTrue(header.contains("**Hydration**: 1 of 2 assistant turns looked loaded"))
        assertTrue(header.contains("still looked unhydrated when the capture ended"))
        assertFalse("the manual path must not claim a moment it did not measure at", header.contains("when this page was read"))
    }

    @Test
    fun aMeasurementOfAnotherPageIsRefused() {
        val here = org.json.JSONObject.quote(
            "{\"url\":\"https://chatgpt.com/c/abc?x=1\",\"turns\":[{\"h\":300,\"t\":900}]}"
        )
        // Same conversation: the query string changes between two visits and does not make it another page.
        assertTrue(HydrationCheck.matchesPage(here, "https://chatgpt.com/c/abc"))
        assertTrue(HydrationCheck.matchesPage(here, "https://chatgpt.com/c/abc/"))
        // Another conversation, another site, and a payload that cannot be confirmed.
        assertFalse(HydrationCheck.matchesPage(here, "https://chatgpt.com/c/other"))
        assertFalse(HydrationCheck.matchesPage(here, "https://claude.ai/c/abc"))
        assertFalse(HydrationCheck.matchesPage("{\"turns\":[]}", "https://chatgpt.com/c/abc"))
        // No expectation means nothing to check, which is the programmatic read's case.
        assertTrue(HydrationCheck.matchesPage(here, null))
    }

    @Test
    fun theMeasurementScriptSaysWhichPageItMeasured() {
        val profile = ScraperProfile(
            providerId = "chatgpt",
            displayName = "ChatGPT",
            hostPatterns = listOf("chatgpt.com"),
            messageTurnSelector = ".turn-x",
            userMessageSelector = ".ask-x",
            assistantMessageSelector = ".answer-y",
            codeBlockSelector = "pre code",
            stripSelectors = emptyList()
        )
        val script = TranscriptExtractor.buildHydrationQualityScript(profile)
        assertTrue(script.contains("window.location.href"))
        assertTrue(script.contains("JSON.stringify({ url: pageUrl, turns: out })"))
    }

    @Test
    fun theMeasurementScriptAsksForTheProfilesOwnSelectors() {        val profile = ScraperProfile(
            providerId = "chatgpt",
            displayName = "ChatGPT",
            hostPatterns = listOf("chatgpt.com"),
            messageTurnSelector = ".turn-x",
            userMessageSelector = ".ask-x",
            assistantMessageSelector = ".answer-y",
            codeBlockSelector = "pre code",
            stripSelectors = emptyList()
        )
        val script = TranscriptExtractor.buildHydrationQualityScript(profile)
        assertTrue(script.contains("var TURN_SELECTOR = '.turn-x';"))
        assertTrue(script.contains("var ASSISTANT_SELECTOR = '.answer-y';"))
        // The three measurement inputs ophel uses, written out so a change to any of them is visible here.
        assertTrue(script.contains("pre, table, img, canvas, .cm-editor, .katex"))
        assertTrue(script.contains("[data-loading-indicator]"))
        assertTrue(script.contains("closest('button, header, form')"))
    }

    @Test
    fun aQuoteInASelectorIsEscapedIntoTheScript() {
        val profile = ScraperProfile(
            providerId = "x",
            displayName = "X",
            hostPatterns = listOf("x.example"),
            messageTurnSelector = "[data-turn]",
            userMessageSelector = "[data-role='user']",
            assistantMessageSelector = "[data-role='assistant']",
            codeBlockSelector = "pre",
            stripSelectors = emptyList()
        )
        val script = TranscriptExtractor.buildHydrationQualityScript(profile)
        assertTrue(
            "the quote is escaped, not left to end the JavaScript string",
            script.contains("var ASSISTANT_SELECTOR = '[data-role=\\'assistant\\']';")
        )
    }
}
