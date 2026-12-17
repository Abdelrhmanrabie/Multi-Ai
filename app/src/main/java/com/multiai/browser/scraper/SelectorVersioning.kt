package com.multiai.browser.scraper

/**
 * Versioned selectors, adopted from the two strongest transcript exporters
 * ([revivalstack/ai-chat-exporter], [rashidazarang/chatgpt-chat-exporter]).
 *
 * The problem this solves is specific. Our profiles are already data, not code — `scraper_profiles.json`
 * holds one selector string per role per provider, and it is editable in Settings. But it is one string
 * with no history: when a provider ships a redesign, that string is wrong for every page at once, and
 * the only recovery is a generic heuristic or a hand edit. A versioned table keeps the previous
 * generation's selectors alongside the new ones, so a page that has not been migrated yet still reads,
 * and a redesign is a row appended rather than a string replaced.
 *
 * Deliberately not here: any notion of *when* a version applies. The page is the authority — a version
 * is chosen because its selector actually matched, not because a date says it should. Dates are for
 * ordering candidates, which is why they are text (`2026-11`) and compared as text.
 *
 * [revivalstack/ai-chat-exporter]: https://github.com/revivalstack/ai-chat-exporter
 * [rashidazarang/chatgpt-chat-exporter]: https://github.com/rashidazarang/chatgpt-chat-exporter/
 */
data class SelectorVersion(
    /** Human label for the generation, e.g. `2026-11-turns`. Never parsed. */
    val label: String,
    /** Sortable release marker, `YYYY-MM`. Text, compared as text; no date library involved. */
    val releasedAt: String,
    val messageTurnSelector: String,
    val userMessageSelector: String,
    val assistantMessageSelector: String,
    val codeBlockSelector: String
) {
    /**
     * Whether this version can describe a page at all. The assistant selector is required, not
     * optional: a version that can find the turns but not the answers extracts the user's own words
     * back to them, which reads like a successful capture of a conversation that was never captured.
     */
    fun hasSelectors(): Boolean =
        messageTurnSelector.isNotBlank() && assistantMessageSelector.isNotBlank()
}

object SelectorVersioning {

    /**
     * Newest first, by [SelectorVersion.releasedAt] then label, so an array written in any order still
     * resolves to the same candidate list. Ordering by position instead would make the file's history
     * depend on where someone happened to append a line.
     */
    fun newestFirst(versions: List<SelectorVersion>): List<SelectorVersion> =
        versions.sortedWith(
            compareByDescending<SelectorVersion> { it.releasedAt.trim() }
                .thenByDescending { it.label.trim() }
        )

    /**
     * The newest version whose selector the page actually satisfies, or null when none does.
     *
     * [matches] is supplied by the caller because it needs a live page. Keeping it a parameter is what
     * makes this decision testable: the rule ("newest that matches, otherwise nothing") is the part
     * that goes wrong, and it is pure.
     */
    fun choose(
        versions: List<SelectorVersion>,
        matches: (SelectorVersion) -> Boolean
    ): SelectorVersion? = newestFirst(versions).firstOrNull { matches(it) }
}
