package com.multiai.browser.data.settings

/**
 * One row of the summarizer-tab picker.
 *
 * r239: the summarizer tab was the constant "deepseek-1" and the Cookie-Safe Web-Tab mode is the one the
 * app ships with, so a person without that exact tab got a clear error and no way to act on it. This is
 * the choice itself, kept out of the composable so the rules below can be tested without a screen.
 */
data class SummarizerTabChoice(
    val tabId: String,
    val title: String,
    val isOpen: Boolean
)

object SummarizerTabChoices {

    /**
     * The rows to show: the open tabs in their own order, and then, when the saved tab is closed, the
     * saved one on its own.
     *
     * The stored value is never dropped here. A tab that is closed for now comes back with its id
     * intact when it is reopened, and until then the row says it is closed instead of quietly moving
     * the summary to whichever tab happens to be first.
     */
    fun build(openTabs: List<SummarizerTabChoice>, storedTabId: String): List<SummarizerTabChoice> {
        val stored = storedTabId.trim()
        val rows = openTabs
            .filter { it.tabId.isNotBlank() }
            .map { it.copy(isOpen = true, title = it.title.trim().ifBlank { it.tabId }) }
        if (stored.isEmpty() || rows.any { it.tabId == stored }) return rows
        return rows + SummarizerTabChoice(tabId = stored, title = stored, isOpen = false)
    }

    /** True when a tab was chosen and that tab is not open right now. */
    fun storedTabIsClosed(openTabIds: Collection<String>, storedTabId: String): Boolean {
        val stored = storedTabId.trim()
        if (stored.isEmpty()) return false
        return openTabIds.none { it == stored }
    }

    /** The text on the closed picker: the chosen tab's name, marked when it is not open. */
    fun buttonLabel(rows: List<SummarizerTabChoice>, storedTabId: String): String {
        val stored = storedTabId.trim()
        if (stored.isEmpty()) return "Choose a tab"
        val row = rows.firstOrNull { it.tabId == stored }
        val title = row?.title?.takeIf { it.isNotBlank() } ?: stored
        return if (row != null && !row.isOpen) "$title (not open)" else title
    }

    /** What to say under the picker when the chosen tab is closed, so the choice is not a dead end. */
    fun closedTabHint(storedTabId: String): String {
        val stored = storedTabId.trim()
        if (stored.isEmpty()) return "Pick the tab that should write the summary."
        return "\"$stored\" is not open right now. Summarizing stops and names it until you open that " +
            "tab or pick another one here."
    }
}
