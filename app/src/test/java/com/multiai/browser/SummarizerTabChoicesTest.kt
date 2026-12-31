package com.multiai.browser

import com.multiai.browser.data.settings.SummarizerTabChoice
import com.multiai.browser.data.settings.SummarizerTabChoices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The summarizer picker's rules, tested without a screen.
 *
 * r239: the summarizer tab used to be the constant "deepseek-1". The part that can go wrong silently is not
 * the drawing, it is the choice: a tab that is closed must not disappear from the list, must not be swapped
 * for another provider behind the user's back, and must say so. These are those rules.
 */
class SummarizerTabChoicesTest {

    private val deepseek = SummarizerTabChoice(tabId = "deepseek-1", title = "DeepSeek #1", isOpen = true)
    private val chatgpt = SummarizerTabChoice(tabId = "chatgpt-1", title = "ChatGPT #1", isOpen = true)

    @Test
    fun openTabsKeepTheirOwnOrderAndTitles() {
        val rows = SummarizerTabChoices.build(listOf(deepseek, chatgpt), storedTabId = "chatgpt-1")
        assertEquals(listOf("deepseek-1", "chatgpt-1"), rows.map { it.tabId })
        assertEquals(listOf("DeepSeek #1", "ChatGPT #1"), rows.map { it.title })
        assertTrue(rows.all { it.isOpen })
    }

    @Test
    fun aStoredTabThatIsOpenIsNotDuplicated() {
        val rows = SummarizerTabChoices.build(listOf(deepseek, chatgpt), storedTabId = "deepseek-1")
        assertEquals(2, rows.size)
        assertEquals(1, rows.count { it.tabId == "deepseek-1" })
    }

    @Test
    fun aStoredTabThatIsClosedStaysInTheListAndIsMarkedClosed() {
        val rows = SummarizerTabChoices.build(listOf(chatgpt), storedTabId = "deepseek-1")
        assertEquals(listOf("chatgpt-1", "deepseek-1"), rows.map { it.tabId })
        val stored = rows.last()
        assertFalse(stored.isOpen)
        // No other tab's title is borrowed for it: the row shows the id the app will actually use.
        assertEquals("deepseek-1", stored.title)
    }

    @Test
    fun aBlankStoredTabAddsNoRow() {
        val rows = SummarizerTabChoices.build(listOf(chatgpt), storedTabId = "   ")
        assertEquals(1, rows.size)
        assertEquals("chatgpt-1", rows.single().tabId)
    }

    @Test
    fun aTabWithNoTitleShowsItsId() {
        val untitled = SummarizerTabChoice(tabId = "qwen-2", title = "", isOpen = true)
        val rows = SummarizerTabChoices.build(listOf(untitled), storedTabId = "qwen-2")
        assertEquals("qwen-2", rows.single().title)
    }

    @Test
    fun closedMeansChosenAndNotOpen() {
        assertTrue(SummarizerTabChoices.storedTabIsClosed(listOf("chatgpt-1"), "deepseek-1"))
        assertFalse(SummarizerTabChoices.storedTabIsClosed(listOf("chatgpt-1", "deepseek-1"), "deepseek-1"))
        // Nothing chosen yet is not a closed tab: there is nothing to warn about.
        assertFalse(SummarizerTabChoices.storedTabIsClosed(listOf("chatgpt-1"), ""))
        // No tab open at all is a closed tab, not a blank choice: the stored id is still the one the
        // summarizer will look for, and the warning is the honest thing to show.
        assertTrue(SummarizerTabChoices.storedTabIsClosed(emptyList(), "deepseek-1"))
    }

    @Test
    fun theButtonSaysWhichTabAndWhenItIsClosed() {
        val rows = SummarizerTabChoices.build(listOf(chatgpt), storedTabId = "deepseek-1")
        assertEquals("deepseek-1 (not open)", SummarizerTabChoices.buttonLabel(rows, "deepseek-1"))
        assertEquals(
            "ChatGPT #1",
            SummarizerTabChoices.buttonLabel(SummarizerTabChoices.build(listOf(chatgpt), "chatgpt-1"), "chatgpt-1")
        )
        assertEquals("Choose a tab", SummarizerTabChoices.buttonLabel(rows, "  "))
    }

    @Test
    fun theHintNamesTheClosedTabInsteadOfPointingAtAnother() {
        val hint = SummarizerTabChoices.closedTabHint("deepseek-1")
        assertTrue(hint.contains("\"deepseek-1\""))
        assertTrue(hint.contains("not open"))
        // A blank choice is an instruction, not a warning.
        assertEquals(
            "Pick the tab that should write the summary.",
            SummarizerTabChoices.closedTabHint("")
        )
    }
}
