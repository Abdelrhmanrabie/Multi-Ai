package com.multiai.browser

import com.multiai.browser.scraper.CaptureOutcome
import com.multiai.browser.scraper.PageDataLayer
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.ui.CaptureNotice
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r377: the screen that saved a capture says so when pages were missing, in the file's own words.
 *
 * The file has carried the sentence since r375 and the library since r376. This is the surface the person meets
 * without opening anything: the screen they were looking at when they pressed save. Three things are pinned here.
 *
 * - **The words are the file's.** The notice's sentence is `ExtractedTranscript.partialNote`, and the test asserts the
 *   saved markdown contains that exact sentence. The screen cannot drift from the file because it is not composing a
 *   second one.
 * - **A complete save says nothing, and clears.** No note means no notice, which is also how a notice left by an
 *   earlier partial save goes away.
 * - **A scroll save cannot produce one.** Scroll mode has no pages; its transcript has no note even when its file
 *   carries the r361 boundary sentence, and the test asserts the file does carry that sentence while the notice stays
 *   null.
 *
 * The last two tests read the sources, because the notice is view-model state and a composable, and a JVM test cannot
 * run either. They are what fails if the notice is ever turned back into a snackbar or stops being drawn. The files
 * are located by walking up from the working directory, and the prose is compared after normalising whitespace.
 */
class CaptureNoticeTest {

    private val timestamp = 1_700_000_000_000L

    private fun status(payload: String) = JSONObject().apply {
        put("done", true)
        put("ok", true)
        put("provider", "gemini")
        put("source", "gemini_batchexecute")
        put("error", "")
        put("status", 200)
        put("payloadLength", payload.length)
        put("payload", payload)
    }.toString()

    private fun endpointTranscript(payload: String) = PageDataLayer.parseStatus(
        status(payload),
        "gemini",
        "Gemini",
        "https://gemini.google.com/app/c_abc123",
        "Gemini",
        timestamp
    )

    private fun page(userText: String, assistantText: String) =
        GeminiPayloadFixture.page(GeminiPayloadFixture.turn(userText, assistantText))

    private fun lostPagesNote() = PageDataLayer.lostPagesNote("Gemini", 1, 2)

    /** One turn of a DOM read, in the shape `parseEvaluateJavascriptResult` reads. */
    private fun domResult() = JSONObject.quote(
        "{\"title\":\"A long conversation\",\"url\":\"https://gemini.google.com/app/9\"," +
            "\"messages\":[{\"role\":\"user\",\"segments\":[{\"type\":\"text\",\"content\":\"hello\"}]}]}"
    )

    // ── the sentence is the file's ────────────────────────────────────────────────────────────────

    @Test
    fun aSaveThatLostPagesLeavesTheFilesSentenceOnScreen() {
        val transcript = endpointTranscript(
            GeminiPayloadFixture.frames(page("how do I get paid?", "By bank transfer."), "not a page at all")
        )!!

        val notice = CaptureNotice.afterSave(transcript)

        assertNotNull("a capture that lost a page must leave a notice", notice)
        assertEquals(lostPagesNote(), notice!!.sentence)
        assertTrue(notice.visible)
        // The screen shows the file's words: the saved markdown carries the very same sentence.
        assertTrue(
            "the notice and the file must not disagree",
            transcript.markdownContent.contains(notice.sentence)
        )
    }

    @Test
    fun aCompleteSaveLeavesNoNotice() {
        val transcript = endpointTranscript(
            GeminiPayloadFixture.frames(page("newest", "newest answer"), page("oldest", "oldest answer"))
        )!!

        assertNull(transcript.partialNote)
        assertNull(CaptureNotice.afterSave(transcript))
    }

    @Test
    fun aScrollSaveCarriesNoLostPageNotice() {
        val ceiling = CaptureOutcome.historyBoundaryNote(
            pageStillLoading = false,
            limitReached = true,
            turnCeiling = 200
        )!!
        val transcript = TranscriptExtractor.parseEvaluateJavascriptResult(
            rawEvalResult = domResult(),
            providerId = "gemini",
            providerLabel = "Gemini",
            fallbackUrl = "https://gemini.google.com/app/9",
            fallbackTitle = "A long conversation",
            timestampMs = timestamp,
            reachedHistoryBoundary = false,
            historyBoundaryNote = ceiling
        )

        // The file does carry a note, because this capture is partial too - and the notice still stays null, because
        // a scroll capture has no pages to lose. Only a lost page raises this notice.
        assertTrue(transcript.markdownContent.contains("> **Note:** " + ceiling))
        assertNull(transcript.partialNote)
        assertNull(CaptureNotice.afterSave(transcript))
    }

    @Test
    fun aDismissedNoticeKeepsItsSentenceAndStopsShowing() {
        val transcript = endpointTranscript(
            GeminiPayloadFixture.frames(page("q", "a"), "not a page at all")
        )!!
        val notice = CaptureNotice.afterSave(transcript)!!

        val dismissed = notice.dismiss()

        assertFalse(dismissed.visible)
        assertEquals(notice.sentence, dismissed.sentence)
    }

    // ── the wiring, read from the sources ────────────────────────────────────────────────────────

    private fun repoFile(relative: String): File {
        val root = File(System.getProperty("user.dir") ?: ".")
        val candidates = listOf(
            File(relative),
            File(root, relative),
            File(root, "app/$relative"),
            File(root.parentFile ?: root, "app/$relative")
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError(
                "could not find $relative from ${root.absolutePath}; tried " +
                    candidates.joinToString { it.absolutePath }
            )
    }

    private fun flat(text: String) = text.replace(Regex("\\s+"), " ")

    /** One function's text, from its declaration to the next one at the same indentation. */
    private fun functionBody(source: String, name: String): String {
        val start = source.indexOf("fun " + name + "(")
        assertTrue("$name must exist in the file", start >= 0)
        val next = Regex("\\n {4}(private |internal |public )?(suspend )?fun ").find(source, start + 1)
        return source.substring(start, next?.range?.first ?: source.length)
    }

    @Test
    fun bothSaveFlowsRememberTheShortfallAndHoldItAsState() {
        val source = repoFile("src/main/java/com/multiai/browser/ui/BrowserViewModel.kt").readText()
        val plain = flat(functionBody(source, "downloadActiveTabAsMarkdown"))
        val handoff = flat(functionBody(source, "runExtractAndCompress"))

        assertTrue(
            "the plain save must remember the shortfall: " + plain.take(80),
            plain.contains("rememberCaptureShortfall(transcript)")
        )
        assertTrue(
            "the extract-and-handoff save must remember it too: " + handoff.take(80),
            handoff.contains("rememberCaptureShortfall(transcript)")
        )
        // It is state, not a one-shot event: a snackbar is gone in seconds and cannot be read again.
        assertTrue(
            "the notice must be view-model state",
            flat(source).contains("_captureNotice.value = CaptureNotice.afterSave(transcript)")
        )
        assertTrue(
            "the notice must be readable as state",
            flat(source).contains("val captureNotice: StateFlow<CaptureNotice?> = _captureNotice.asStateFlow()")
        )
        // A new capture clears the last one's notice, so a scroll save (which has no pages and no note) cannot leave a
        // stale lost-page sentence on screen. obtainTranscript is the one route every capture takes.
        assertTrue(
            "starting a capture must clear the last notice",
            flat(functionBody(source, "obtainTranscript")).contains("_captureNotice.value = null")
        )
    }

    @Test
    fun theNoticeIsDrawnOnTheCaptureScreenAndCanBeDismissed() {
        val source = flat(repoFile("src/main/java/com/multiai/browser/ui/BrowserScreen.kt").readText())

        assertTrue(
            "the screen must collect the notice",
            source.contains("val captureNotice by viewModel.captureNotice.collectAsState()")
        )
        assertTrue(
            "the screen must draw the notice while it is not dismissed",
            source.contains("captureNotice?.takeIf { it.visible }")
        )
        assertTrue(
            "the screen must draw the file's own sentence",
            source.contains("text = shortfall.sentence")
        )
        assertTrue(
            "the person must be able to dismiss it",
            source.contains("viewModel::dismissCaptureNotice")
        )
    }
}
