package com.multiai.browser

import com.multiai.browser.data.settings.PromptInsertion
import com.multiai.browser.data.settings.PromptLibraryCodec
import com.multiai.browser.data.settings.PromptPackCodec
import com.multiai.browser.data.settings.SavedPrompt
import com.multiai.browser.scraper.HandoffInjector
import com.multiai.browser.scraper.ScraperProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r351: the prompt library - what one insertion puts into the page, and what the library carries between runs.
 *
 * The insertion rule is asserted on [PromptInsertion], which is the object the inject script's append branch
 * mirrors, and the script itself is asserted for the two things that would silently break that rule if they went
 * missing: the separator it embeds and the flag that turns appending on.
 */
class PromptLibraryTest {

    private fun profile() = ScraperProfile(
        providerId = "gemini",
        displayName = "Gemini",
        hostPatterns = listOf("gemini.google.com"),
        messageTurnSelector = "",
        userMessageSelector = "",
        assistantMessageSelector = "",
        codeBlockSelector = "pre code",
        stripSelectors = emptyList(),
        inputSelectors = listOf("rich-textarea div.ql-editor[contenteditable='true']")
    )

    @Test
    fun anEmptyInputGetsThePromptAndNothingElse() {
        // The prompt is stored trimmed, so the value here is the prompt exactly - no leading blank line from
        // the separator, which is the failure this assertion is aimed at.
        val prompt = SavedPrompt(id = "p1", title = "Tutor", text = "Explain it plainly.")
        assertEquals("Explain it plainly.", PromptInsertion.textFor(existing = "", prompt = prompt.text))
        assertEquals("Explain it plainly.", PromptInsertion.textFor(existing = "   \n", prompt = prompt.text))
    }

    @Test
    fun anInputThatAlreadyHasTextKeepsItAndGetsThePromptAfterIt() {
        // Two spaces and a newline are on purpose: the trailing whitespace of what the person typed is dropped,
        // and what is between the two texts is exactly one separator, not three.
        val existing = "Draft I was writing  \n"
        val prompt = SavedPrompt(id = "p1", title = "Tutor", text = "Now explain it plainly.")
        assertEquals(
            "Draft I was writing\n\nNow explain it plainly.",
            PromptInsertion.textFor(existing = existing, prompt = prompt.text)
        )
        assertEquals("\n\n", PromptInsertion.SEPARATOR)
    }

    @Test
    fun anEmptyPromptChangesNothing() {
        // The one case where insertion must be a no-op rather than a separator: a prompt with no text would
        // otherwise append a blank line to somebody's draft.
        assertEquals("Draft", PromptInsertion.textFor(existing = "Draft", prompt = ""))
        assertEquals("Draft", PromptInsertion.textFor(existing = "Draft", prompt = "  \n "))
    }

    @Test
    fun aPromptWithQuotesAndNewlinesSurvivesTheRoundTrip() {
        val nasty = SavedPrompt(
            id = "prompt_1",
            title = "Explain it \"simply\"",
            text = "You are a patient tutor.\n\nExplain \"the thing\" in plain words.\n" +
                "Use one example, e.g. C:\\temp, and stop."
        )
        val decoded = PromptLibraryCodec.decode(PromptLibraryCodec.encode(listOf(nasty)))
        assertEquals(listOf(nasty), decoded)
        assertEquals(nasty.text, decoded[0].text)
        assertEquals(nasty.title, decoded[0].title)
    }

    @Test
    fun anEmptyLibraryIsAnEmptyListAndNotAFileThatCannotBeRead() {
        assertEquals("[]", PromptLibraryCodec.encode(emptyList()))
        assertEquals(emptyList<SavedPrompt>(), PromptLibraryCodec.decode("[]"))
        assertEquals(emptyList<SavedPrompt>(), PromptLibraryCodec.decode(""))
        assertEquals(emptyList<SavedPrompt>(), PromptLibraryCodec.decode(null))
        // A hand-edited file that is not JSON reads as empty rather than throwing at startup.
        assertEquals(emptyList<SavedPrompt>(), PromptLibraryCodec.decode("not json"))
    }

    @Test
    fun aPromptWithNoTextOrNoIdIsDroppedRatherThanKeptAsARowThatDoesNothing() {
        val raw = """[{"id":"p1","title":"Tutor","text":"Explain it."},"""
        val broken = raw + """{"id":"p2","title":"Empty","text":"  "},{"id":"","title":"No id","text":"Hi"}]"""
        val decoded = PromptLibraryCodec.decode(broken)
        assertEquals(listOf("p1"), decoded.map { it.id })
        assertEquals("Explain it.", decoded[0].text)
    }

    @Test
    fun categoryAndPinnedStateRoundTripThroughCodec() {
        val prompts = listOf(
            SavedPrompt(
                id = "p_pinned",
                title = "Refactor helper",
                text = "Simplify this function.",
                category = "Coding",
                pinned = true
            )
        )
        val decoded = PromptLibraryCodec.decode(PromptLibraryCodec.encode(prompts))
        assertEquals(prompts, decoded)
        assertEquals("Coding", decoded[0].category)
        assertTrue(decoded[0].pinned)
    }

    @Test
    fun promptPackExportAndMergeDeduplicatesExistingPrompts() {
        val existing = listOf(
            SavedPrompt("p1", "Summary", "Summarize cleanly.", category = "Writing")
        )
        val pack = PromptPackCodec.exportPack(
            listOf(
                SavedPrompt("p_dup", "Summary Copy", "Summarize cleanly."),
                SavedPrompt("p2", "SQL Tuning", "Optimize {{query}}", category = "Coding", pinned = true)
            )
        )
        val (merged, added) = PromptPackCodec.importAndMerge(existing, pack)
        assertEquals(1, added)
        assertEquals(2, merged.size)
        assertEquals("SQL Tuning", merged[1].title)
        assertTrue(merged[1].pinned)
    }

    @Test
    fun theInsertScriptCarriesTheSeparatorAndTheAppendFlag() {
        // The script is the only thing that touches the page, so the two values the append rule needs are
        // asserted in it: the separator, JSON-quoted exactly as the codec would quote it, and the flag on.
        val appending = HandoffInjector.buildInjectPromptScript(
            profile = profile(),
            promptText = "Explain it plainly.",
            appendIfNotEmpty = true
        )
        assertTrue(appending.contains("var appendIfNotEmpty = true;"))
        assertTrue(appending.contains("var separator = \"\\n\\n\";"))
        // And the draft guard no longer stops an append: it stops everything else.
        assertTrue(appending.contains("draftVerdict === 'user' && !appendIfNotEmpty"))

        // The handoff's own call site is unchanged: it replaces, because a brief is the whole message.
        val replacing = HandoffInjector.buildInjectPromptScript(profile(), "brief text")
        assertTrue(replacing.contains("var appendIfNotEmpty = false;"))
        // Insertion still never sends: no submit on any path.
        assertFalse(appending.contains(".submit("))
    }
}
