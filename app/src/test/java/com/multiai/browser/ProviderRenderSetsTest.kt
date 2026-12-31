package com.multiai.browser

import com.multiai.browser.scraper.HydrationCheck
import com.multiai.browser.scraper.ProviderRenderSets
import com.multiai.browser.scraper.ScraperProfile
import com.multiai.browser.scraper.TranscriptExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r324: the hydration judgement is per provider, and a provider without evidence says so.
 *
 * r321 measured every page with ophel's ChatGPT rich-content selector
 * (`pre, table, img, canvas, .cm-editor, .katex`, `ophel/src/adapters/chatgpt.ts:5272`). On Claude, Gemini,
 * DeepSeek and Kimi a rendered block can be a different element, so a finished turn could still be reported
 * unhydrated - a note that cries wolf.
 *
 * Every selector below is written out in full rather than compared against the constant it came from, so
 * changing a provider's set fails this file on the next run. The citations live in `ProviderRenderSets` and in
 * the round report.
 */
class ProviderRenderSetsTest {

    private val base = "pre, table, img, canvas, .cm-editor, .katex"

    private fun profile(providerId: String, assistantSelector: String = ".answer") = ScraperProfile(
        providerId = providerId,
        displayName = providerId,
        hostPatterns = listOf("$providerId.example"),
        messageTurnSelector = ".turn",
        userMessageSelector = ".ask",
        assistantMessageSelector = assistantSelector,
        codeBlockSelector = "pre code",
        stripSelectors = emptyList()
    )

    @Test
    fun everyProviderWithEvidenceIsJudgedWithItsOwnSet() {
        assertEquals(base, ProviderRenderSets.forProvider("chatgpt").selector)
        assertEquals("$base, .artifact-block-cell", ProviderRenderSets.forProvider("claude").selector)
        assertEquals(
            "$base, code-block, xap-code-editor, code-editor, .code-editor, .monaco-editor",
            ProviderRenderSets.forProvider("gemini").selector
        )
        assertEquals("$base, .ds-think-content", ProviderRenderSets.forProvider("deepseek").selector)
        assertEquals(
            "$base, .thinking-container, .table.markdown-table",
            ProviderRenderSets.forProvider("kimi").selector
        )
        for (id in listOf("chatgpt", "claude", "gemini", "deepseek", "kimi")) {
            assertTrue("$id must carry its own evidence", ProviderRenderSets.forProvider(id).ownEvidence)
        }
    }

    @Test
    fun providersWithoutEvidenceStayOnTheBaseSetAndSaySo() {
        for (id in listOf("grok", "perplexity", "mistral", "qwen", "zai", "poe", "meta-ai", "not-a-provider")) {
            val set = ProviderRenderSets.forProvider(id)
            assertEquals("$id must stay on the base set", base, set.selector)
            assertFalse("$id must not look verified", set.ownEvidence)
            assertTrue("$id must say why in its evidence line", set.evidence.isNotBlank())
        }
    }

    @Test
    fun theScriptCarriesTheProvidersSet() {
        val claudeScript = TranscriptExtractor.buildHydrationQualityScript(profile("claude"))
        assertTrue(
            claudeScript.contains("var RICH_SELECTOR = '$base, .artifact-block-cell';")
        )
        val grokScript = TranscriptExtractor.buildHydrationQualityScript(profile("grok"))
        assertTrue(grokScript.contains("var RICH_SELECTOR = '$base';"))
        assertFalse(grokScript.contains(".artifact-block-cell"))
    }

    @Test
    fun aClaudePageWithARenderedArtifactIsNotReportedUnhydrated() {
        // The artifact is the only rendered thing on the turn: 60 px tall, no text, and a 24 px block inside
        // `.artifact-block-cell`. With the ChatGPT-only set the script reports no rich content and the turn
        // looks unhydrated; with Claude's set it reports the block and the turn is loaded.
        val claudeScript = TranscriptExtractor.buildHydrationQualityScript(profile("claude"))
        assertTrue("the measurement must ask for Claude's artifact container", claudeScript.contains(".artifact-block-cell"))

        val artifactOnly = HydrationCheck.Measurement(
            heightPx = 60,
            textLength = 0,
            richContentHeightPx = 24,
            loadingIndicatorVisible = false,
            hasContentBlock = false
        )
        assertTrue(
            "a 24 px rendered block is enough to call the turn loaded",
            HydrationCheck.judge(listOf(artifactOnly)).complete
        )
        val noBlockFound = artifactOnly.copy(richContentHeightPx = 0)
        assertEquals(
            "and with nothing found the same turn is reported, which is the case the set fixes",
            1,
            HydrationCheck.judge(listOf(noBlockFound)).unhydrated.size
        )
    }

    @Test
    fun anUnverifiedProviderSaysSoInTheLine() {
        val measurements = listOf(
            HydrationCheck.Measurement(400, 900, 0, false, false),
            HydrationCheck.Measurement(400, 900, 0, false, false)
        )
        val claudeReport = HydrationCheck.judge(measurements).copy(renderSet = ProviderRenderSets.forProvider("claude"))
        val grokReport = HydrationCheck.judge(measurements).copy(renderSet = ProviderRenderSets.forProvider("grok"))
        val unknownReport = HydrationCheck.judge(measurements).copy(renderSet = ProviderRenderSets.forProvider("mistral"))

        assertEquals(
            "- **Hydration**: 2 of 2 assistant turns looked loaded",
            HydrationCheck.summaryLine(claudeReport)
        )
        assertTrue(HydrationCheck.summaryLine(grokReport).contains("(block set unverified for this provider)"))
        assertTrue(HydrationCheck.summaryLine(unknownReport).contains("(block set unverified for this provider)"))
    }

    @Test
    fun aReportWithNoSetSaysNothingAboutVerification() {
        val report = HydrationCheck.judge(listOf(HydrationCheck.Measurement(400, 900, 0, false, false)))
        assertFalse(HydrationCheck.summaryLine(report).contains("unverified"))
    }
}
