package com.multiai.browser

import com.multiai.browser.webview.ComposerSubmit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r398: the send chain's decisions.
 *
 * His screenshots: "hi" in Gemini's composer with the send arrow untouched, and the app reporting a send it never
 * made. The rule that fixes it is that a rung counts only when it fires **and** the page corroborates it - the
 * composer emptied or the page grew. These tests pin the rule and the four sentences, which are the part that must
 * not read alike.
 */
class ComposerSubmitTest {

    private val emptied = ComposerSubmit.Corroboration(composerLen = 0, growth = 0)
    private val unchanged = ComposerSubmit.Corroboration(composerLen = 2, growth = 0)
    private val grew = ComposerSubmit.Corroboration(composerLen = 2, growth = 400)

    @Test
    fun aRungThatEmptiesTheComposerIsASend() {
        val outcome = ComposerSubmit.outcome(ComposerSubmit.Rung.CONTROL, fired = true, corroboration = emptied)
        assertTrue(outcome is ComposerSubmit.Outcome.Sent)
        assertEquals(ComposerSubmit.Rung.CONTROL, (outcome as ComposerSubmit.Outcome.Sent).rung)
        assertEquals("a send needs no excuse", "", ComposerSubmit.sentence(outcome))
    }

    @Test
    fun aRungThatFiresAndChangesNothingIsNotASend() {
        val outcome = ComposerSubmit.outcome(ComposerSubmit.Rung.ENTER, fired = true, corroboration = unchanged)
        assertTrue("this is his Gemini tab: Enter fired, the text stayed", outcome is ComposerSubmit.Outcome.FiredNoChange)
        val sentence = ComposerSubmit.sentence(outcome)
        assertTrue(sentence.contains("fired"))
        assertTrue(sentence.contains("nothing changed"))
        assertTrue("and it must not claim the prompt was lost", sentence.contains("still in the box"))
    }

    @Test
    fun aPageThatGrewCountsEvenIfTheComposerStillHoldsText() {
        val outcome = ComposerSubmit.outcome(ComposerSubmit.Rung.FORM, fired = true, corroboration = grew)
        assertTrue(outcome is ComposerSubmit.Outcome.Sent)
    }

    @Test
    fun aRungWithNothingToFireIsNotASend() {
        assertEquals(
            ComposerSubmit.Outcome.NoControl,
            ComposerSubmit.outcome(ComposerSubmit.Rung.FORM, fired = false, corroboration = null)
        )
    }

    @Test
    fun aPageThatCannotSayIsItsOwnVerdict() {
        val outcome = ComposerSubmit.outcome(ComposerSubmit.Rung.ADJACENT, fired = true, corroboration = null)
        assertTrue(outcome is ComposerSubmit.Outcome.Unverified)
        assertTrue(ComposerSubmit.sentence(outcome).contains("did not say"))
    }

    @Test
    fun theFourFactsDoNotShareASentence() {
        val sentences = listOf(
            ComposerSubmit.sentence(ComposerSubmit.Outcome.NoComposer),
            ComposerSubmit.sentence(ComposerSubmit.Outcome.NoControl),
            ComposerSubmit.sentence(ComposerSubmit.Outcome.FiredNoChange(ComposerSubmit.Rung.ENTER)),
            ComposerSubmit.sentence(ComposerSubmit.Outcome.Unverified(ComposerSubmit.Rung.CONTROL))
        )
        assertEquals("four facts, four sentences", 4, sentences.toSet().size)
        assertTrue("none of them is empty", sentences.none { it.isBlank() })
        assertNotEquals(sentences[1], sentences[2])
    }

    @Test
    fun theChainTriesSendControlsBeforeEnterOnMobileMarkup() {
        val order = ComposerSubmit.Rung.values().toList()
        assertEquals(
            listOf(
                ComposerSubmit.Rung.CONTROL,
                ComposerSubmit.Rung.FORM,
                ComposerSubmit.Rung.ADJACENT,
                ComposerSubmit.Rung.ENTER
            ),
            order
        )
    }

    @Test
    fun evaluateJavascriptWrappedJsonStringsAreUnwrappedAndParsed() {
        val wrappedTyped = "\"{\\\"found\\\":true,\\\"typed\\\":true,\\\"foreign\\\":false,\\\"route\\\":\\\"editor\\\",\\\"preview\\\":\\\"hello\\\"}\""
        val typed = ComposerSubmit.parseTyped(wrappedTyped)
        assertTrue("wrapped evaluateJavascript typed payload must parse", typed.found && typed.typed)
        assertEquals("editor", typed.route)
        assertEquals("hello", typed.preview)

        val wrappedPrepared = "\"{\\\"found\\\":true,\\\"counts\\\":\\\"textarea=1\\\"}\""
        val prepared = ComposerSubmit.parsePrepared(wrappedPrepared)
        assertTrue("wrapped evaluateJavascript prepared payload must parse", prepared.found)
        assertEquals("textarea=1", prepared.counts)
        assertTrue(ComposerSubmit.isReadablePreparedResponse(wrappedPrepared))

        val wrappedFire = "\"{\\\"fired\\\":true,\\\"disabled\\\":false,\\\"detail\\\":\\\"Send\\\"}\""
        val fire = ComposerSubmit.parseFireResult(wrappedFire)
        assertTrue(fire.fired)
        assertEquals("Send", fire.detail)

        val wrappedCheck = "\"{\\\"composerLen\\\":0,\\\"bodyLen\\\":420,\\\"growth\\\":65}\""
        val check = ComposerSubmit.parseCorroboration(wrappedCheck)
        assertEquals(ComposerSubmit.Corroboration(composerLen = 0, growth = 65), check)
    }

    @Test
    fun thePageAnswersAreReadAsThePageWritesThem() {
        assertEquals(true, ComposerSubmit.parseFired("{\"fired\":true,\"detail\":\"enter\"}"))
        assertEquals(false, ComposerSubmit.parseFired("{\"fired\":false,\"detail\":\"no form\"}"))
        assertEquals(false, ComposerSubmit.parseFired(null))
        assertEquals(
            ComposerSubmit.Corroboration(composerLen = 0, growth = 120),
            ComposerSubmit.parseCorroboration("{\"composerLen\":0,\"bodyLen\":900,\"growth\":120}")
        )
        assertNull("an unreadable answer is not evidence", ComposerSubmit.parseCorroboration("not json"))
        assertNull(ComposerSubmit.parseCorroboration("{\"composerLen\":-1,\"growth\":0}"))
    }

    @Test
    fun theScriptsNameEveryRungAndTheStore() {
        val form = ComposerSubmit.fireScript(ComposerSubmit.Rung.FORM)
        assertTrue(form.contains("requestSubmit"))
        assertTrue(ComposerSubmit.fireScript(ComposerSubmit.Rung.ENTER).contains("KeyboardEvent"))
        val control = ComposerSubmit.fireScript(ComposerSubmit.Rung.CONTROL)
        assertTrue("a send control is recognised by its own words", control.contains("send|submit|ask|arrow"))
        assertTrue("and the stop button is not it", control.contains("\\bstop\\b"))
        assertTrue("child icon metadata is inspected for mobile icon buttons", control.contains("mat-icon"))
        assertTrue(ComposerSubmit.prepareScript("[]", "\"hi\"").contains("__multiaiComposer"))
        assertTrue(ComposerSubmit.checkScript().contains("composerLen"))
    }

    // ── r399: finding the composer, and proving the text stayed ──────────────────────────────────────

    @Test
    fun aComposerThisAppCannotReachIsNotTheSameAsNoComposer() {
        val inFrame = ComposerSubmit.typingOutcome(
            ComposerSubmit.Typed(
                found = false, typed = false, foreign = false, preview = "", route = "",
                stale = false, frames = 2, reachableFrames = 1
            )
        )
        assertTrue(inFrame is ComposerSubmit.Outcome.ComposerInFrame)
        val sentence = ComposerSubmit.sentence(inFrame!!)
        assertTrue("it names the frames", sentence.contains("2 frame(s)"))
        assertTrue("and says it is not the same as no composer", sentence.contains("not the same"))

        val none = ComposerSubmit.typingOutcome(
            ComposerSubmit.Typed(
                found = false, typed = false, foreign = false, preview = "", route = "",
                stale = false, frames = 0, reachableFrames = 0
            )
        )
        assertEquals(ComposerSubmit.Outcome.NoComposer, none)
        assertNotEquals(ComposerSubmit.sentence(none!!), sentence)
    }

    @Test
    fun textThatDidNotStaySaysWhichRouteItTried() {
        val outcome = ComposerSubmit.typingOutcome(
            ComposerSubmit.Typed(
                found = true, typed = false, foreign = false, preview = "", route = "native-setter",
                stale = false, frames = 0, reachableFrames = 0
            )
        )
        assertTrue(outcome is ComposerSubmit.Outcome.TextDidNotStick)
        assertTrue(ComposerSubmit.sentence(outcome!!).contains("native-setter"))
    }

    @Test
    fun ourOwnLeftoverTextIsTypedOverAndAStrangersIsNot() {
        // foreign text -> refused, with its first words quoted
        val foreign = ComposerSubmit.typingOutcome(
            ComposerSubmit.Typed(
                found = true, typed = false, foreign = true, preview = "my own draft",
                route = "", stale = false, frames = 0, reachableFrames = 0
            )
        )
        assertTrue(foreign is ComposerSubmit.Outcome.ForeignDraft)
        assertTrue(ComposerSubmit.sentence(foreign!!).contains("my own draft"))
        // no problem -> null, which is what lets the send chain run
        assertEquals(
            null,
            ComposerSubmit.typingOutcome(
                ComposerSubmit.Typed(
                    found = true, typed = true, foreign = false, preview = "", route = "editor",
                    stale = false, frames = 0, reachableFrames = 0
                )
            )
        )
    }

    @Test
    fun theTypingScriptCarriesBothRoutesAndTheStalenessCheck() {
        val script = ComposerSubmit.typeScript("\"hi\"")
        assertTrue("inputs go through the native setter", script.contains("getOwnPropertyDescriptor"))
        assertTrue("editors go through execCommand", script.contains("execCommand('insertText'"))
        assertTrue("and both fire the events a framework listens for", script.contains("'input'"))
        assertTrue("a detached composer is noticed", script.contains("isConnected"))
        assertTrue("every contenteditable shape is discovered", script.contains("[contenteditable]"))
    }

    @Test
    fun aPageWithAShadowRootSaysSoInsteadOfCountingZeros() {
        val typed = ComposerSubmit.parseTyped(
            "{\"found\":false,\"frames\":0,\"reachableFrames\":0,\"counts\":\"textarea=0 contenteditable=0 " +
                "textbox=0 input=0\",\"shadowHosts\":2}"
        )
        assertEquals("the shadow hosts are read back", 2, typed.shadowHosts)
        assertEquals(
            "and the shape counts still arrive",
            "textarea=0 contenteditable=0 textbox=0 input=0",
            typed.counts
        )
        val script = ComposerSubmit.typeScript("\"hi\"")
        assertTrue("the script counts them when no shape matched", script.contains("report.shadowHosts = shadowHosts"))
        assertTrue("and still counts the frames", script.contains("report.reachableFrames = reachable"))
    }

    // ── r401: the sentence must describe what was seen, not assert about the page ───────────────────

    @Test
    fun textBoxesThatCannotBeTypedIntoAreOurLimitationNotThePages() {
        val outcome = ComposerSubmit.typingOutcome(
            ComposerSubmit.Typed(
                found = false, typed = false, foreign = false, preview = "", route = "",
                stale = false, frames = 0, reachableFrames = 0,
                counts = "textarea=0 contenteditable=1 textbox=1 input=0",
                samples = "div.ql-editor[Ask Gemini]{Ask Gemini}"
            )
        )
        assertTrue(outcome is ComposerSubmit.Outcome.FoundNoneTypeable)
        val sentence = ComposerSubmit.sentence(outcome!!)
        assertTrue("it counts what it saw", sentence.contains("contenteditable=1"))
        assertTrue("it names one of them", sentence.contains("ql-editor"))
        assertTrue("and it says the limitation is ours", sentence.contains("none of them is something this app"))
        assertNotEquals(
            "it must not read like the page having nothing",
            ComposerSubmit.sentence(ComposerSubmit.Outcome.NoComposer),
            sentence
        )
    }

    @Test
    fun aSearchThatThrewIsNotAPageWithoutAComposer() {
        val outcome = ComposerSubmit.typingOutcome(
            ComposerSubmit.Typed(
                found = false, typed = false, foreign = false, preview = "", route = "",
                stale = false, frames = 0, reachableFrames = 0,
                counts = "textarea=0 contenteditable=0 textbox=0 input=0",
                error = "getBoundingClientRect is not a function"
            )
        )
        assertTrue(outcome is ComposerSubmit.Outcome.DiscoveryFailed)
        val sentence = ComposerSubmit.sentence(outcome!!)
        assertTrue("the exception is quoted", sentence.contains("getBoundingClientRect"))
        assertNotEquals(ComposerSubmit.sentence(ComposerSubmit.Outcome.NoComposer), sentence)
    }

    @Test
    fun noComposerIsOnlySaidWhenEveryShapeWasCountedAtZero() {
        assertEquals(
            ComposerSubmit.Outcome.NoComposer,
            ComposerSubmit.typingOutcome(
                ComposerSubmit.Typed(
                    found = false, typed = false, foreign = false, preview = "", route = "",
                    stale = false, frames = 0, reachableFrames = 0,
                    counts = "textarea=0 contenteditable=0 textbox=0 input=0"
                )
            )
        )
        assertTrue(ComposerSubmit.anyShapeFound("textarea=0 contenteditable=0 textbox=1 input=0"))
        assertTrue(!ComposerSubmit.anyShapeFound("textarea=0 contenteditable=0 textbox=0 input=0"))
    }

    @Test
    fun theScriptCountsEveryShapeAndKeepsTheException() {
        val script = ComposerSubmit.typeScript("\"hi\"")
        assertTrue("all four shapes are counted", script.contains("contenteditable=") && script.contains("textbox="))
        assertTrue("the wrapper is unwrapped to the real editor", script.contains("function unwrap"))
        assertTrue("an exception is carried out, not swallowed", script.contains("report.error = String("))
        assertTrue("candidates are ranked, not filtered away", !script.contains(".filter(visible);\n            el ="))
    }

    // ── r403: the second look at the composer is read, not substring-matched ────────────────────────

    @Test
    fun aPrepareAnswerIsReadTheWayATypingAnswerIs() {
        val prepared = ComposerSubmit.parsePrepared(
            "{\"found\": false, \"frames\": 1, \"reachableFrames\": 0, \"shadowHosts\": 2, " +
                "\"counts\": \"textarea=0 contenteditable=0 textbox=0 input=0\"}"
        )
        assertTrue("it was not found", !prepared.found)
        assertEquals("frames are read with their spacing", 1, prepared.frames)
        assertEquals(0, prepared.reachableFrames)
        assertEquals("shadow hosts are read", 2, prepared.shadowHosts)
        assertEquals(
            "the shape counts are read",
            "textarea=0 contenteditable=0 textbox=0 input=0",
            prepared.counts
        )

        val thrown = ComposerSubmit.parsePrepared("{\"found\":false,\"error\":\"store is undefined\"}")
        assertTrue("an exception is carried, not swallowed", thrown.error.contains("store is undefined"))
        assertTrue("and silence reads as silence", ComposerSubmit.parsePrepared(null).error.isBlank())
    }

    @Test
    fun theSecondLookAtTheComposerIsNotAPageWithoutOne() {
        val sentence = ComposerSubmit.sentence(
            ComposerSubmit.Outcome.ComposerLost(
                reason = "", counts = "textarea=0 contenteditable=1 textbox=0 input=0",
                frames = 0, reachableFrames = 0, shadowHosts = 0
            )
        )
        assertTrue("it says the text was typed", sentence.contains("was typed"))
        assertTrue("it says what it saw afterwards", sentence.contains("contenteditable=1"))
        assertTrue(
            "it denies being a page without a composer",
            sentence.contains("not a page without a composer")
        )
        assertTrue("it never claims nothing was typed", !sentence.contains("nothing was typed"))
        assertNotEquals(
            "it must not read like the page having nothing",
            ComposerSubmit.sentence(ComposerSubmit.Outcome.NoComposer),
            sentence
        )
    }

    @Test
    fun aSecondLookThatFailedSaysHowItFailed() {
        val sentence = ComposerSubmit.sentence(
            ComposerSubmit.Outcome.ComposerLost(
                reason = "the page did not answer", counts = "",
                frames = 2, reachableFrames = 1, shadowHosts = 3
            )
        )
        assertTrue("the frames are reported", sentence.contains("2 frame(s)") && sentence.contains("1 of which"))
        assertTrue("the shadow hosts are reported", sentence.contains("3 shadow root(s)"))
        assertTrue("the reason is quoted", sentence.contains("the page did not answer"))
    }

    @Test
    fun thePrepareScriptCountsTheShapesAndTheShadowHosts() {
        val script = ComposerSubmit.prepareScript("[\"textarea\"]", "\"hi\"")
        assertTrue("it counts the four shapes", script.contains("function shapeCounts"))
        assertTrue("and reports them with a failed look", script.contains("counts: shapeCounts()"))
        assertTrue("shadow hosts were already counted there", script.contains("shadowHosts: shadow"))
        assertTrue("it still names the frames it cannot read", script.contains("reachableFrames"))
    }
}
