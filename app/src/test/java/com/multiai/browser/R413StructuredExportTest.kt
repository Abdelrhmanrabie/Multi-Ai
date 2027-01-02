package com.multiai.browser

import com.multiai.browser.data.export.Broadcast
import com.multiai.browser.data.export.BroadcastResult
import com.multiai.browser.data.export.BroadcastRun
import com.multiai.browser.data.export.BroadcastTarget
import com.multiai.browser.data.export.MultiFormatExporter
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r413: Broadcast and Compare export through the structured BroadcastRun overloads.
 *
 * Their Markdown is provider sections, not Turn N blocks, so the transcript parser used to fold every
 * provider into one assistant turn. These tests pin attribution in both JSON and HTML.
 */
class R413StructuredExportTest {

    private val targets = listOf(
        BroadcastTarget(tabId = "tab_a", providerId = "chatgpt", providerLabel = "ChatGPT"),
        BroadcastTarget(tabId = "tab_b", providerId = "claude", providerLabel = "Claude")
    )

    private fun run(): BroadcastRun = Broadcast.run(
        question = "Explain coroutines",
        targets = targets,
        results = listOf(
            BroadcastResult(
                tabId = "tab_a",
                sent = true,
                answer = "Answer from A\n\n```kotlin\nval x = 1\n```",
                latencyMs = 1200L
            ),
            BroadcastResult(
                tabId = "tab_b",
                sent = true,
                answer = "",
                reason = "the model answered, but this app could not read the reply",
                latencyMs = 3400L
            )
        ),
        startedAtMs = 1_700_000_000_000L
    )

    @Test
    fun structuredJsonKeepsOneObjectPerProviderWithStateAndLatency() {
        val raw = MultiFormatExporter.toJson(run())
        val root = JSONObject(raw)
        assertEquals("multiai.broadcast.json", root.getString("format"))
        assertEquals("Explain coroutines", root.getString("question"))
        assertEquals(2, root.getInt("askedCount"))
        assertEquals(1, root.getInt("answeredCount"))
        assertEquals(1, root.getInt("silentCount"))
        assertEquals("tab_a", root.getString("fastestAnsweredTabId"))
        val answers = root.getJSONArray("answers")
        assertEquals(2, answers.length())
        val first = answers.getJSONObject(0)
        assertEquals("chatgpt", first.getString("providerId"))
        assertEquals("ChatGPT", first.getString("provider"))
        assertEquals("tab_a", first.getString("tabId"))
        assertEquals("answered", first.getString("state"))
        assertEquals(1200L, first.getLong("latencyMs"))
        assertTrue(first.getString("answer").contains("Answer from A"))
        val second = answers.getJSONObject(1)
        assertEquals("claude", second.getString("providerId"))
        assertEquals("empty", second.getString("state"))
        assertEquals("", second.getString("answer"))
        assertTrue(second.getString("reason").contains("could not read"))
        assertEquals(3400L, second.getLong("latencyMs"))
    }

    @Test
    fun compareJsonUsesItsOwnFormatAndTitleWhileKeepingBothSides() {
        val root = JSONObject(
            MultiFormatExporter.toJson(
                run = run(),
                format = MultiFormatExporter.FORMAT_COMPARE_JSON,
                exportTitle = "Comparison"
            )
        )
        assertEquals("multiai.compare.json", root.getString("format"))
        assertEquals("Comparison: Explain coroutines", root.getString("title"))
        assertEquals(2, root.getJSONArray("answers").length())
    }

    @Test
    fun structuredHtmlRendersEachProviderInItsOwnSection() {
        val html = MultiFormatExporter.toHtml(run(), heading = "Comparison")
        assertTrue(html.contains("<title>Comparison: Explain coroutines</title>"))
        val firstStart = html.indexOf("data-provider-id=\"chatgpt\"")
        val secondStart = html.indexOf("data-provider-id=\"claude\"")
        assertTrue("ChatGPT section must be rendered", firstStart >= 0)
        assertTrue("Claude section must be rendered", secondStart > firstStart)
        val firstSection = html.substring(firstStart, secondStart)
        val secondSection = html.substring(secondStart, html.indexOf("</body>"))
        assertTrue(firstSection.contains("Answer from A"))
        assertTrue(firstSection.contains("<pre><code>val x = 1</code></pre>"))
        assertFalse(firstSection.contains("could not read"))
        assertTrue(secondSection.contains("could not read"))
        assertFalse(secondSection.contains("Answer from A"))
        assertTrue(secondSection.contains("data-state=\"empty\""))
    }

    @Test
    fun structuredHtmlEscapesAnswerMarkup() {
        val unsafe = Broadcast.run(
            question = "Hi",
            targets = targets.take(1),
            results = listOf(
                BroadcastResult(
                    tabId = "tab_a",
                    sent = true,
                    answer = "<script>alert(1)</script>",
                    latencyMs = 50L
                )
            ),
            startedAtMs = 1L
        )
        val html = MultiFormatExporter.toHtml(unsafe)
        assertFalse(html.contains("<script>alert(1)</script>"))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
    }

    @Test
    fun broadcastAndCompareViewModelsUseTheStructuredExporter() {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        var vm = ""
        while (dir != null) {
            val candidate = File(dir, "app/src/main/java/com/multiai/browser/ui/BrowserViewModel.kt")
            if (candidate.isFile) {
                vm = candidate.readText().replace("\r\n", "\n")
                break
            }
            dir = dir.parentFile
        }
        assertTrue("BrowserViewModel.kt must be readable", vm.isNotEmpty())
        assertTrue(vm.contains("MultiFormatExporter.toHtml(run, heading = \"Comparison\")"))
        assertTrue(vm.contains("format = MultiFormatExporter.FORMAT_BROADCAST_JSON"))
        assertTrue(vm.contains("format = MultiFormatExporter.FORMAT_COMPARE_JSON"))
        assertFalse(
            "Broadcast/Compare exports must not flatten their Markdown through the transcript parser",
            vm.contains("markdown = run.markdown(),")
        )
    }
}
