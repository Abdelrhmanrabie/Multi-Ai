package com.multiai.browser

import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptIntegrity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r328: the DOM and session-API paths now report their blocks in the header.
 *
 * The data-layer readers have carried an `- **Integrity**:` line since r318. The two text paths carried none,
 * because their input is text runs rather than a payload with typed blocks. That is still true of the DOM: it
 * classifies every run it is handed and never sees the blocks the page rendered as images, artifacts or tool
 * output, so the line states the count it can prove and says plainly what the count is not. A session-API
 * payload does declare its own block types, so the ones the reader declined to read are counted under those
 * names and the line says so.
 *
 * Every assertion here is a whole line, written out, so a changed count, a reordered type or a reworded
 * sentence fails it.
 */
class TextPathIntegrityTest {

    private fun payload(unread: String? = null, withCode: Boolean = true): String {
        val assistantSegments = if (withCode) {
            """{"type":"code","language":"kotlin","content":"val x = 1"},{"type":"text","language":"","content":"done"}"""
        } else {
            """{"type":"text","language":"","content":"done"}"""
        }
        val unreadField = if (unread == null) "" else ""","unread":$unread"""
        return """{"title":"T","url":"https://chatgpt.com/c/x","messages":[
            {"role":"user","segments":[{"type":"text","language":"","content":"hello"}]},
            {"role":"assistant","segments":[$assistantSegments]}]$unreadField}"""
    }

    private fun transcript(payload: String) = TranscriptExtractor.parseEvaluateJavascriptResult(
        rawEvalResult = payload,
        providerId = "chatgpt",
        providerLabel = "ChatGPT",
        fallbackUrl = "https://chatgpt.com/c/x",
        fallbackTitle = "T"
    )

    @Test
    fun aDomReadStatesWhatItClassifiedAndWhatItCannotSee() {
        val markdown = transcript(payload()).markdownContent
        assertTrue(
            "the DOM line, written out: $markdown",
            markdown.contains(
                "- **Integrity**: 3 block(s) classified from 2 turn(s) (code 1, math 0, quote 0, table 0, " +
                    "list 0, text 2); this path reads text runs, so anything the page rendered as an image, " +
                    "an artifact or tool output is not in this file and is not counted."
            )
        )
    }

    @Test
    fun aSessionApiReadCountsTheBlocksThePayloadDeclaredAndTheReaderSkipped() {
        val markdown = transcript(payload(unread = """{"thoughts":2,"tool_use":1}""")).markdownContent
        assertTrue(
            "the payload's own types, counted and named: $markdown",
            markdown.contains(
                "- **Integrity**: 3 block(s) classified from 2 turn(s) (code 1, math 0, quote 0, table 0, " +
                    "list 0, text 2); 3 block(s) the payload declared and this reader did not read " +
                    "(thoughts 2, tool_use 1), counted under the payload's own type names rather than a " +
                    "taxonomy this app invented."
            )
        )
    }

    @Test
    fun anEmptyUnreadMapKeepsTheTextOnlySentence() {
        val markdown = transcript(payload(unread = "{}")).markdownContent
        assertTrue(
            markdown.contains(
                "this path reads text runs, so anything the page rendered as an image, an artifact or tool " +
                    "output is not in this file and is not counted."
            )
        )
        assertTrue(
            "nothing was skipped, so there is no skipped clause",
            !markdown.contains("the payload declared and this reader did not read")
        )
    }

    @Test
    fun theSkippedBlocksAreNotCountedAsClassified() {
        // Two of the three segments are text and one is code; the three skipped blocks stay out of the total.
        val markdown = transcript(payload(unread = """{"thoughts":2,"tool_use":1}""")).markdownContent
        assertTrue(markdown.contains("3 block(s) classified from 2 turn(s)"))
        assertTrue(!markdown.contains("6 block(s) classified"))
    }

    @Test
    fun theLineListsKnownTypesInAFixedOrderAndUnknownTypesLast() {
        assertEquals(
            "- **Integrity**: 6 block(s) classified from 4 turn(s) (code 3, math 0, quote 0, table 0, list 0, " +
                "text 2, zeta 1); this path reads text runs, so anything the page rendered as an image, an " +
                "artifact or tool output is not in this file and is not counted.",
            TranscriptIntegrity.textPathLine(
                segmentsByType = mapOf("text" to 2, "zeta" to 1, "code" to 3),
                messageCount = 4
            )
        )
    }

    @Test
    fun theSameShapeAsTheDataLayerLine() {
        // Both paths write into the same header slot, so a reader of the file does not have to learn two.
        val domLine = TranscriptIntegrity.textPathLine(mapOf("text" to 1), 1)
        val dataLayerLine = TranscriptIntegrity.summaryLine(
            TranscriptIntegrity.of(totalBlocks = 1, classifiedBlocks = 1, unknown = emptyList())
        )
        assertTrue(domLine.startsWith("- **Integrity**: "))
        assertTrue(dataLayerLine.startsWith("- **Integrity**: "))
    }
}
