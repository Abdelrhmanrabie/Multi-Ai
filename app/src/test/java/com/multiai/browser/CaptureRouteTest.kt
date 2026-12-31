package com.multiai.browser

import com.multiai.browser.data.settings.ExtractionMode
import com.multiai.browser.scraper.CaptureRoute
import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.PageDataLayer
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptSegment
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r315: the setting decides the route, and the route is in the file.
 *
 * The two claims this file pins:
 *
 * 1. MANUAL_SCROLL never touches the endpoint tiers, and ENDPOINT_ONLY falls back to the scroll capture
 *    instead of refusing. The decision is `CaptureRoute.plan`, which is pure, so it is tested here rather
 *    than inferred from the ViewModel.
 * 2. Every route writes its name into the saved file's header, so which route produced an artefact is a fact
 *    about the artefact. A header built without a mode has no such line, which is what keeps every caller
 *    that predates this round unchanged.
 */
class CaptureRouteTest {

    private val timestamp = 1764004484000L

    private fun messages() = listOf(
        ExtractedMessage(
            role = "user",
            segments = listOf(TranscriptSegment(type = "text", language = "", content = "hello"))
        )
    )

    // ── the decision ──────────────────────────────────────────────────────────────────────────────

    @Test
    fun endpointOnlyTriesTheEndpointAndThenContinuesAsAScrollCapture() {
        val plan = CaptureRoute.plan(ExtractionMode.ENDPOINT_ONLY)
        assertTrue("ENDPOINT_ONLY must attempt the provider's own read", plan.endpointFirst)
        assertEquals(
            "a scroll capture in this mode says it is the fallback, not the mode",
            CaptureRoute.MODE_ENDPOINT_FELL_BACK,
            plan.captureMode
        )
    }

    @Test
    fun manualScrollNeverTouchesTheEndpointTier() {
        val plan = CaptureRoute.plan(ExtractionMode.MANUAL_SCROLL)
        assertFalse(
            "MANUAL_SCROLL must not read the provider's own data at all",
            plan.endpointFirst
        )
        assertEquals(CaptureRoute.MODE_MANUAL_SCROLL, plan.captureMode)
    }

    @Test
    fun everyModeHasItsOwnRouteName() {
        val names = listOf(
            CaptureRoute.MODE_PAGE_DATA,
            CaptureRoute.MODE_SESSION_API,
            CaptureRoute.MODE_ENDPOINT_FELL_BACK,
            CaptureRoute.MODE_MANUAL_SCROLL
        )
        assertEquals("two routes must not share a name", names.size, names.toSet().size)
    }

    // ── the file says which route produced it ────────────────────────────────────────────────────

    @Test
    fun everyRouteNameReachesTheHeader() {
        for (mode in listOf(
            CaptureRoute.MODE_PAGE_DATA,
            CaptureRoute.MODE_SESSION_API,
            CaptureRoute.MODE_ENDPOINT_FELL_BACK,
            CaptureRoute.MODE_MANUAL_SCROLL
        )) {
            val markdown = TranscriptExtractor.formatTranscriptMarkdown(
                providerLabel = "Claude",
                sourceUrl = "https://claude.ai/chat/abc",
                pageTitle = "A chat",
                messages = messages(),
                timestampMs = timestamp,
                extractionTier = "manual_scroll",
                captureMode = mode
            )
            assertTrue("$mode must be in the file", markdown.contains("- **Capture mode**: $mode"))
        }
    }

    @Test
    fun aHeaderWithoutAModeHasNoModeLine() {
        // Every caller that predates r315 passes nothing, and their files must not grow a line that says
        // "null" or an empty value.
        val markdown = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "Claude",
            sourceUrl = "https://claude.ai/chat/abc",
            pageTitle = "A chat",
            messages = messages(),
            timestampMs = timestamp,
            extractionTier = "dom_hydrated"
        )
        assertFalse(markdown.contains("Capture mode"))
    }

    @Test
    fun theManualHeaderTakesTheModeTheSessionStartedWith() {
        val header = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = "Mistral",
            sourceUrl = "https://chat.mistral.ai/chat/abc",
            pageTitle = "A chat",
            messageCount = 3,
            timestampMs = timestamp,
            extractionTier = "manual_scroll",
            captureMode = CaptureRoute.MODE_ENDPOINT_FELL_BACK
        )
        assertTrue(header.contains("- **Capture mode**: endpoint_only (fell back to scroll)"))
    }

    @Test
    fun theDomTierNamesTheSessionApiRouteWhenItIsTheOneThatAnswered() {
        val parsed = TranscriptExtractor.parseEvaluateJavascriptResult(
            rawEvalResult = JSONObject().apply {
                put("title", "A chat")
                put("url", "https://chatgpt.com/c/abcdefab-1234-5678-9abc-def012345678")
                put(
                    "messages",
                    org.json.JSONArray().put(
                        JSONObject().apply {
                            put("role", "user")
                            put("segments", org.json.JSONArray().put(
                                JSONObject().put("type", "text").put("content", "hello")
                            ))
                        }
                    )
                )
            }.toString(),
            providerId = "chatgpt",
            providerLabel = "ChatGPT",
            fallbackUrl = "https://chatgpt.com",
            fallbackTitle = "ChatGPT",
            timestampMs = timestamp,
            captureMode = CaptureRoute.MODE_SESSION_API
        )
        assertTrue(parsed.markdownContent.contains("- **Capture mode**: endpoint_only (session api)"))
    }

    @Test
    fun aDataLayerTranscriptNamesThePageDataRoute() {
        val payload = JSONObject().apply {
            put("title", "A thread")
            put("chat_messages", org.json.JSONArray().put(
                JSONObject().put("sender", "user").put("text", "hello")
            ))
        }.toString()
        val status = JSONObject().apply {
            put("done", true)
            put("ok", true)
            put("provider", "perplexity")
            put("source", "perplexity_rest_thread")
            put("error", "")
            put("status", 200)
            put("payloadLength", payload.length)
            put("payload", payload)
        }.toString()
        val transcript = PageDataLayer.parseStatus(
            status, "perplexity", "Perplexity", "https://www.perplexity.ai/search/x", "Perplexity", timestamp
        )
        assertTrue(
            "a data-layer file must say the page's data produced it",
            transcript!!.markdownContent.contains("- **Capture mode**: endpoint_only (page data layer)")
        )
    }
}
