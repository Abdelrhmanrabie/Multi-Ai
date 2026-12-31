package com.multiai.browser

import com.multiai.browser.data.export.MultiFormatExporter
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiFormatExporterTest {

    private val sampleMarkdown = """
        # Kotlin Coroutines Help

        ## Turn 1
        **User**

        How do I launch a coroutine?

        ## Turn 2
        **Assistant**

        Use `viewModelScope.launch`:

        ```kotlin
        viewModelScope.launch { fetch() }
        ```
    """.trimIndent()

    @Test
    fun toJsonIncludesMetadataTurnsAndCodeBlocks() {
        val raw = MultiFormatExporter.toJson(
            markdown = sampleMarkdown,
            providerLabel = "Claude",
            sourceUrl = "https://claude.ai/chat/123",
            savedAtMs = 1700000000000L
        )
        val obj = JSONObject(raw)
        assertEquals("multiai.transcript.json", obj.getString("format"))
        assertEquals("Kotlin Coroutines Help", obj.getString("title"))
        assertEquals("Claude", obj.getString("provider"))
        assertEquals("https://claude.ai/chat/123", obj.getString("sourceUrl"))
        val turns = obj.getJSONArray("turns")
        assertEquals(2, turns.length())
        assertEquals("user", turns.getJSONObject(0).getString("role"))
        assertEquals("assistant", turns.getJSONObject(1).getString("role"))
        val codes = turns.getJSONObject(1).getJSONArray("codeBlocks")
        assertEquals(1, codes.length())
        assertEquals("kotlin", codes.getJSONObject(0).getString("language"))
    }

    @Test
    fun toHtmlEscapesMarkupAndRendersCodeBlocks() {
        val injectedMd = sampleMarkdown + "\n\n<script>alert(1)</script>"
        val html = MultiFormatExporter.toHtml(
            markdown = injectedMd,
            providerLabel = "ChatGPT",
            sourceUrl = "https://chatgpt.com/c/abc"
        )
        assertTrue(html.contains("<!doctype html>"))
        assertTrue(html.contains("<pre><code>viewModelScope.launch { fetch() }</code></pre>"))
        assertTrue(!html.contains("<script>alert(1)</script>"))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
    }
}
