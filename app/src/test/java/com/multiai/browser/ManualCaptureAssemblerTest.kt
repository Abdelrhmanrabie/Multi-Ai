package com.multiai.browser

import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.ManualCaptureAssembler
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The manual capture writes each turn to disk as the user scrolls past it, so the file is in
 * capture order (newest first) and has no turn numbers. These tests cover the pass that turns that
 * into the same file the endpoint path produces.
 */
class ManualCaptureAssemblerTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun message(role: String, text: String) = ExtractedMessage(
        role = role,
        segments = listOf(TranscriptSegment(type = "text", language = "", content = text))
    )

    private fun spool(vararg entries: Triple<Int, Int, ExtractedMessage>): File {
        val file = folder.newFile("capture.md")
        file.writeText(
            buildString {
                entries.forEach { entry ->
                    appendLine("<!--multi-ai-turn pos=${entry.first} seq=${entry.second}-->")
                    append(TranscriptExtractor.formatTurnBody(entry.third))
                }
            },
            Charsets.UTF_8
        )
        return file
    }

    @Test
    fun turnsCapturedWhileScrollingUpAreWrittenInReadingOrder() {
        // Captured newest first, because that is what scrolling up finds.
        val file = spool(
            Triple(3000, 1, message("assistant", "third")),
            Triple(1000, 2, message("user", "first")),
            Triple(2000, 3, message("assistant", "second"))
        )

        val result = ManualCaptureAssembler.assemble(file, "# Chat\n\n")

        assertEquals(3, result.turnCount)
        val first = result.markdown.indexOf("first")
        val second = result.markdown.indexOf("second")
        val third = result.markdown.indexOf("third")
        assertTrue("first turn should come before the second", first in 0 until second)
        assertTrue("second turn should come before the third", second in 0 until third)
        assertTrue(result.markdown.contains("### Turn 1"))
        assertTrue(result.markdown.contains("### Turn 3"))
        assertTrue(!result.markdown.contains(ManualCaptureAssembler.TURN_MARKER_PREFIX))
    }

    @Test
    fun theAssembledFileMatchesWhatTheEndpointPathProduces() {
        val messages = listOf(
            message("user", "hello"),
            message("assistant", "hi there")
        )
        val file = spool(
            Triple(200, 1, messages[1]),
            Triple(100, 2, messages[0])
        )
        val header = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = "Gemini #1",
            sourceUrl = "https://gemini.google.com/app/x",
            pageTitle = "T",
            messageCount = messages.size,
            timestampMs = 0L,
            reachedHistoryBoundary = true,
            duplicateMessageCount = 0,
            extractionTier = "manual_scroll",
            usedHeuristicFallback = false,
            // r390: production passes the Parts line the bridge counted as the turns arrived, so the stand-in
            // header here passes the same one. Without it the comparison was against a header the app never writes.
            partsNote = TranscriptExtractor.partsNoteFor(messages)
        )

        val assembled = ManualCaptureAssembler.assemble(file, header)
        val expected = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "Gemini #1",
            sourceUrl = "https://gemini.google.com/app/x",
            pageTitle = "T",
            messages = messages,
            timestampMs = 0L,
            reachedHistoryBoundary = true,
            duplicateMessageCount = 0,
            extractionTier = "manual_scroll",
            usedHeuristicFallback = false
        )

        assertEquals(expected, assembled.markdown)
    }

    @Test
    fun aCaptureWithNoUsablePositionsIsReversedRatherThanLeftUpsideDown() {
        val file = spool(
            Triple(0, 1, message("assistant", "last")),
            Triple(0, 2, message("user", "first"))
        )

        val result = ManualCaptureAssembler.assemble(file, "# Chat\n\n")

        assertTrue(result.markdown.indexOf("first") < result.markdown.indexOf("last"))
    }

    @Test
    fun theFileFormatIsUnchanged() {
        val markdown = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "P",
            sourceUrl = "U",
            pageTitle = "T",
            messages = listOf(message("user", "one"), message("assistant", "two")),
            timestampMs = 0L,
            reachedHistoryBoundary = true,
            duplicateMessageCount = 0,
            extractionTier = "dom_hydrated",
            usedHeuristicFallback = false
        )

        assertTrue(markdown.startsWith("# T\n\n"))
        assertTrue(
            markdown.contains(
                "---\n\n### Turn 1\n\n**User**\n\none\n\n---\n\n### Turn 2\n\n**Assistant**\n\ntwo"
            )
        )
        assertTrue(markdown.endsWith("two\n"))
        assertTrue(markdown.contains("- **Extraction**: dom_hydrated (heuristic fallback: no)"))
    }

    @Test
    fun anEmptySpoolProducesNoFileContent() {
        val file = folder.newFile("empty.md")
        file.writeText("", Charsets.UTF_8)

        val result = ManualCaptureAssembler.assemble(file, "# Chat\n\n")

        assertEquals(0, result.turnCount)
        assertEquals("", result.markdown)
    }

    @Test
    fun aPartlyPositionedCaptureIsNotSilentlyInterleaved() {
        // r151: the fallback was taken only when every position was missing. A page that reported positions for
        // some turns and not others sorted the unknowns to 0, which put them at the top of the export in
        // capture order — out of order, silently, in the file whose whole job is fidelity.
        val file = spool(
            Triple(0, 0, message("user", "no position A")),
            Triple(120, 1, message("assistant", "position 120")),
            Triple(40, 2, message("user", "position 40"))
        )
        val result = ManualCaptureAssembler.assemble(file, "# Chat\n\n")

        assertTrue("mixed positions are not treated as document order", !result.orderedByPosition)
        assertEquals(3, result.turnCount)
        assertTrue(
            "the file says which rule it used",
            result.markdown.contains("1 of 3 turn(s) had no page position")
        )
        // Capture order, reversed: the last capture is the earliest turn.
        assertTrue(
            result.markdown.indexOf("position 40") < result.markdown.indexOf("position 120")
        )
        assertTrue(
            result.markdown.indexOf("position 120") < result.markdown.indexOf("no position A")
        )
    }

    @Test
    fun aFullyPositionedCaptureSaysNothingAboutOrdering() {
        val file = spool(
            Triple(40, 0, message("user", "first")),
            Triple(120, 1, message("assistant", "second"))
        )
        val result = ManualCaptureAssembler.assemble(file, "# Chat\n\n")
        assertTrue(result.orderedByPosition)
        assertTrue("no note when the order is known", !result.markdown.contains("had no page position"))
        assertTrue(result.markdown.indexOf("first") < result.markdown.indexOf("second"))
    }

    private fun turnJsonFor(text: String): String =
        """{"role":"user","segments":[{"type":"text","language":"","content":"%s"}]}""".format(text)


    @Test
    fun closingASessionFlushesItEvenWhileAnotherIsOpen() {
        // r152: the bridge holds a 64 KB buffered writer per session, and assembly reads the file. A session
        // nobody closes therefore keeps its last turns in memory and the spool on disk is short. Two captures
        // can be open at once (one per tab), so closing the abandoned one has to flush it while the other keeps
        // working.
        val bridge = com.multiai.browser.scraper.TranscriptStreamBridge()
        val first = folder.newFile("first.md")
        val second = folder.newFile("second.md")
        bridge.startSession("s1", first.absolutePath)
        bridge.startSession("s2", second.absolutePath)

        bridge.onTurn("s1", 1, 10, turnJsonFor("a turn that must reach the disk"))
        bridge.onTurn("s2", 1, 10, turnJsonFor("second session turn"))

        val closed = bridge.closeSession("s1")
        assertEquals(1, closed?.turns)

        val onDisk = first.readText()
        assertTrue("the closed session's turn is on disk, not in a buffer", onDisk.contains("a turn that must reach the disk"))
        assertTrue("and the other session is untouched", !onDisk.contains("second session turn"))

        bridge.abortSession("s2")
    }

    // ── r312: the count in the file is the count in the body ─────────────────────────────────────────

    @Test
    fun theHeaderCountsTheTurnsTheBodyHolds() {
        // The file he opens says "- **Messages**: N". N is now read off the assembly, so it cannot be the
        // spool's number over a body that dropped turns.
        val file = spool(
            Triple(30, 1, message("user", "second question")),
            Triple(10, 2, message("user", "first question"))
        )

        val result = ManualCaptureAssembler.assemble(file) { turnCount ->
            TranscriptExtractor.formatTranscriptHeader(
                providerLabel = "Claude",
                sourceUrl = "https://claude.ai/chat/abc",
                pageTitle = "A chat",
                messageCount = turnCount,
                timestampMs = 1_800_000_000_000L
            )
        }

        assertEquals(2, result.turnCount)
        assertTrue("the header counts the body: " + result.markdown, result.markdown.contains("- **Messages**: 2"))
        assertEquals(
            "one heading per turn, no more and no fewer",
            2,
            Regex("### Turn \\d+").findAll(result.markdown).count()
        )
    }

    @Test
    fun anAssemblyWithNoUsableTurnsLeavesTheSpoolOnDisk() {
        // A spool whose blocks hold nothing but whitespace: the markers are there, the text is not. The
        // assembler reports zero, and it must not touch the file - the caller keeps the spool as evidence
        // rather than writing an empty document over the only copy of the capture.
        val file = folder.newFile("capture_blank.md")
        val spoolBytes = """<!--multi-ai-turn pos=10 seq=1-->


<!--multi-ai-turn pos=20 seq=2-->
   
"""
        file.writeText(spoolBytes, Charsets.UTF_8)

        val result = ManualCaptureAssembler.assemble(file) { turnCount ->
            "- **Messages**: $turnCount\n"
        }

        assertEquals(0, result.turnCount)
        assertEquals("", result.markdown)
        assertEquals("the spool is untouched", spoolBytes, file.readText(Charsets.UTF_8))
    }

    @Test
    fun aTurnThatCannotBeReadIsCountedRatherThanLostSilently() {
        // The page counted this turn and handed it over; its text came back empty after the speaker label
        // was stripped, so there is no block to write. That difference is now a number on the summary.
        val bridge = com.multiai.browser.scraper.TranscriptStreamBridge()
        val target = folder.newFile("rejected.md")
        bridge.startSession("s3", target.absolutePath)

        bridge.onTurn("s3", 1, 10, turnJsonFor("a turn with real text"))
        bridge.onTurn(
            "s3",
            2,
            20,
            """{"role":"assistant","segments":[{"type":"text","language":"","content":"   "}]}"""
        )

        val closed = bridge.closeSession("s3")
        assertEquals(1, closed?.turns)
        assertEquals(1, closed?.rejectedTurns)
        assertEquals("turn_parse_failed", closed?.error)
    }
}
