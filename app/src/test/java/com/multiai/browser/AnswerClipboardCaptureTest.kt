package com.multiai.browser

import com.multiai.browser.scraper.AnswerClipboardCapture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r258: the copy-control path.
 *
 * The mechanism is an interception inside the page: the injected script wraps
 * `navigator.clipboard.writeText`, clicks the provider's own copy control, and keeps what the page tried to
 * write. The app never calls a clipboard API, so there is nothing on the Android side to test and nothing to
 * grant: the device row is whether a real provider's control can be found and whether its write is the async
 * clipboard API or `document.execCommand`, which a page cannot observe.
 *
 * What is testable here is the decision — is what the page produced an answer? — and the shape of the two
 * scripts, which is where the privacy constraint actually lives: the hook must be installed before the click,
 * and the read must restore it.
 */
class AnswerClipboardCaptureTest {

    private val anAnswer = "The three options are: a queue, a lock, or a single writer thread. " +
        "Given your latency budget the single writer wins."

    // ---- the decision -------------------------------------------------------------------------

    @Test
    fun anAnswerIsAccepted() {
        val result = AnswerClipboardCapture.classify(anAnswer, "Summarise this chat")
        assertTrue(result is AnswerClipboardCapture.Result.Captured)
        assertEquals(anAnswer, (result as AnswerClipboardCapture.Result.Captured).text)
    }

    @Test
    fun nothingCapturedIsEmptyNotAnAnswer() {
        assertEquals(AnswerClipboardCapture.Result.Empty, AnswerClipboardCapture.classify(null, "prompt"))
        assertEquals(AnswerClipboardCapture.Result.Empty, AnswerClipboardCapture.classify("   \n\t ", "prompt"))
    }

    @Test
    fun thePageCopyingOurOwnPromptBackIsRejected() {
        val prompt = "Summarise the conversation and keep the decisions"
        val result = AnswerClipboardCapture.classify("  $prompt  ", prompt)
        assertTrue(result is AnswerClipboardCapture.Result.NotAnswerLike)
        assertTrue(
            (result as AnswerClipboardCapture.Result.NotAnswerLike).why.contains("prompt we just sent")
        )
    }

    @Test
    fun aToastIsRejectedForBeingTooShort() {
        for (label in listOf("Copied", "Copied to clipboard", "Copy", "Done!")) {
            val result = AnswerClipboardCapture.classify(label, "prompt")
            assertTrue("'$label' must not become an answer", result is AnswerClipboardCapture.Result.NotAnswerLike)
        }
    }

    @Test
    fun aShortButRealAnswerStillNeedsToClearTheFloor() {
        // The floor is a length, not a judgement: 15 characters is a label far more often than it is an answer.
        val fifteen = "a".repeat(AnswerClipboardCapture.MIN_ANSWER_CHARS - 1)
        val sixteen = "a".repeat(AnswerClipboardCapture.MIN_ANSWER_CHARS)
        assertTrue(AnswerClipboardCapture.classify(fifteen, "p") is AnswerClipboardCapture.Result.NotAnswerLike)
        assertTrue(AnswerClipboardCapture.classify(sixteen, "p") is AnswerClipboardCapture.Result.Captured)
    }

    @Test
    fun whitespaceAndZeroWidthDifferencesDoNotTurnTheEchoIntoAnAnswer() {
        val prompt = "Summarise  this chat"
        val echo = "\u200BSummarise this chat\r\n"
        assertTrue(AnswerClipboardCapture.classify(echo, prompt) is AnswerClipboardCapture.Result.NotAnswerLike)
    }

    @Test
    fun everyOutcomeHasASentence() {
        val results = listOf(
            AnswerClipboardCapture.Result.ControlNotFound(0),
            AnswerClipboardCapture.Result.Empty,
            AnswerClipboardCapture.Result.NotAnswerLike("Copied", "too short"),
            AnswerClipboardCapture.Result.PermissionRefused("NotAllowedError")
        )
        for (r in results) {
            assertTrue("${r::class.simpleName} has no sentence", r.sentence().isNotBlank())
        }
        assertEquals("", AnswerClipboardCapture.Result.Captured("anything at all here").sentence())
    }

    // ---- the scripts --------------------------------------------------------------------------

    @Test
    fun theHookIsInstalledBeforeTheControlIsClicked() {
        val script = AnswerClipboardCapture.captureScript()
        val hookAt = script.indexOf("cb.writeText = function")
        val clickAt = script.indexOf("target.click()")
        assertTrue("the script never hooks the clipboard write", hookAt >= 0)
        assertTrue("the script never clicks a control", clickAt >= 0)
        assertTrue("the hook must be in place before the click, or a synchronous write escapes it", hookAt < clickAt)
    }

    @Test
    fun theScriptOnlyEverLooksAtCopyControlsAndSkipsCodeBlockCopies() {
        val script = AnswerClipboardCapture.captureScript()
        assertTrue(script.contains("'copy'"))
        assertTrue(script.contains("'clipboard'"))
        assertTrue("a copy-code button would copy a snippet, not the answer", script.contains("copy code"))
        assertTrue("an invisible control cannot be clicked", script.contains("getBoundingClientRect"))
    }

    @Test
    fun theReadRestoresTheClipboardAndClearsTheCapture() {
        val read = AnswerClipboardCapture.readScript()
        assertTrue("the hook must be restored, or it outlives the operation", read.contains("state.restore()"))
        assertTrue("the capture must not survive into the next answer", read.contains("window[G] = null"))
        assertFalse("the read must not touch the real clipboard", read.contains("readText"))
    }

    @Test
    fun theCaptureScriptNeverReadsTheClipboard() {
        // The privacy constraint, as a test: no read API anywhere in either script.
        for (script in listOf(AnswerClipboardCapture.captureScript(), AnswerClipboardCapture.readScript())) {
            assertFalse(script.contains("readText"))
            assertFalse(script.contains("navigator.clipboard.read"))
        }
    }

    // ---- the parsers --------------------------------------------------------------------------

    @Test
    fun aPageWithNoCopyControlIsNamedNotGuessed() {
        val raw = "\"{\\\"found\\\":false,\\\"clicked\\\":false,\\\"candidates\\\":0}\""
        val result = AnswerClipboardCapture.parseCaptureResult(raw)
        assertNotNull("a missing control must be reported, not treated as success", result)
        assertEquals(0, result!!.candidates)
        assertNull(
            "a found control is not a failure",
            AnswerClipboardCapture.parseCaptureResult("\"{\\\"found\\\":true,\\\"clicked\\\":true,\\\"candidates\\\":2}\"")
        )
    }

    @Test
    fun theReadResultMapsToTheNamedOutcomes() {
        val captured = AnswerClipboardCapture.parseReadResult(
            "\"{\\\"present\\\":true,\\\"text\\\":\\\"$anAnswer\\\",\\\"clicked\\\":true,\\\"refused\\\":\\\"\\\"}\"",
            "prompt"
        )
        assertTrue(captured is AnswerClipboardCapture.Result.Captured)

        val empty = AnswerClipboardCapture.parseReadResult(
            "\"{\\\"present\\\":false,\\\"text\\\":\\\"\\\",\\\"clicked\\\":true,\\\"refused\\\":\\\"\\\"}\"",
            "prompt"
        )
        assertEquals(AnswerClipboardCapture.Result.Empty, empty)

        val refused = AnswerClipboardCapture.parseReadResult(
            "\"{\\\"present\\\":false,\\\"text\\\":\\\"\\\",\\\"clicked\\\":true,\\\"refused\\\":\\\"NotAllowedError\\\"}\"",
            "prompt"
        )
        assertTrue(refused is AnswerClipboardCapture.Result.PermissionRefused)
    }

    @Test
    fun anUnreadableEvaluationIsEmptyRatherThanACrash() {
        assertEquals(AnswerClipboardCapture.Result.Empty, AnswerClipboardCapture.parseReadResult(null, "p"))
        assertEquals(AnswerClipboardCapture.Result.Empty, AnswerClipboardCapture.parseReadResult("null", "p"))
        assertEquals(AnswerClipboardCapture.Result.Empty, AnswerClipboardCapture.parseReadResult("not json", "p"))
    }
}
