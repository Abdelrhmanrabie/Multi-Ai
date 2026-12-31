package com.multiai.browser.scraper

/**
 * r325: the sentence Settings shows when the selector file it was asked for could not be used.
 *
 * `ScraperConfigRepository.lastLoadWarning` has existed since r310 and is set every time the editable
 * `scraper_profiles.json` fails to parse and the bundled table takes its place. Until this round nothing read
 * it: the reason was written to the diagnostic log and to nowhere the user looks, so the one screen where a
 * person asks "why did that page read nothing" said nothing at all.
 *
 * This object is only the wording, kept out of the composable so it can be tested without Compose. It holds no
 * state and nothing is persisted: the value it renders is the repository's own, cleared by the next load that
 * succeeds, and a save or a reset now clears it too (see `ScraperConfigRepository.saveEditableJson` and
 * `resetToBundledDefaults`). There is no dismissal flag because the app has no such flag for this, and adding
 * one would be a new state rather than a read of what happened.
 */
object ConfigLoadWarning {

    /** The row's title. Short, because the reason is the description under it. */
    const val TITLE = "Selector file not used"

    /**
     * The sentence for [warning], or null when there is nothing to say.
     *
     * Null and blank both mean "the file in use is the one that was asked for", which is the state a clean
     * screen shows by showing no row at all. The reason is carried verbatim at the end, because the person who
     * edited the JSON is the one who has to fix it and the parser's own message names the row.
     */
    fun sentence(warning: String?): String? {
        val reason = warning?.trim().orEmpty()
        if (reason.isEmpty()) return null
        return "The app is reading its built-in selector table instead, so captures still work. " +
            "What was wrong with the file: " + reason
    }
}
