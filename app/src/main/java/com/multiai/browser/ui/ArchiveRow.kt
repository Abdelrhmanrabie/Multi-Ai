package com.multiai.browser.ui

import com.multiai.browser.data.export.PreviewLine
import com.multiai.browser.data.local.ChatTranscriptEntity

/**
 * r381: what one row of the saved-conversations archive says, as a value instead of text built while drawing.
 *
 * **Why it is a value.** The archive built every row's text while it built every row: 300 saved conversations meant
 * 300 preview renderings before the dialog could be read, on the main thread, whether or not the person scrolled. The
 * list is a `LazyColumn` now, so a row off screen is not composed at all, and this function runs once per row that is
 * on screen. The list shape is the one aihub renders its saved services with
 * (`app/src/main/java/com/foss/aihub/ui/screens/ManageAiServicesScreen.kt:291`, a `LazyColumn` with
 * `itemsIndexed(items = displayList, key = { _, service -> service.name })`; GPL-3.0, pattern followed, no code
 * copied).
 *
 * **What is not here.** The checkbox, the buttons and the drawing are Compose. This holds the three pieces of text a
 * row shows, plus the one sentence that says the capture is short, so a JVM test can say what a row reads without a
 * screen.
 */
data class ArchiveRow(
    /** The heading: which provider, and which hop of a chain this capture is. */
    val title: String,
    /** The line under it: when it was saved, and how many turns the record says it holds. */
    val meta: String,
    /** [PreviewLine.of] of the stored preview, or an empty string when the capture stored nothing to preview. */
    val previewLine: String,
    /**
     * The sentence this capture's own file carries about being short, or null when the file says nothing.
     *
     * It is passed in rather than composed here. It comes from
     * [com.multiai.browser.data.export.TranscriptLibrary.shortfall], which reads the file's own lost-pages note and the
     * r372 case of a header that claims more turns than the file holds - the same string the library and the capture
     * screen show. A row that wrote its own sentence could disagree with both.
     */
    val shortfall: String?
) {

    companion object {

        /**
         * One row, from its record plus the two facts that are not on the record: the time formatter, because the
         * format belongs to the screen, and the shortfall sentence, because it lives in the file.
         *
         * [formatTime] is the last parameter so a call site can pass it as a trailing lambda, and no existing argument
         * can be re-bound by a later one being added.
         */
        fun of(
            entity: ChatTranscriptEntity,
            shortfall: String?,
            formatTime: (Long) -> String
        ): ArchiveRow = ArchiveRow(
            title = entity.providerLabel + " · Hop #" + entity.hopNumber,
            meta = formatTime(entity.createdAtEpochMs) + " · " + entity.messageCount + " msgs",
            previewLine = PreviewLine.of(entity.previewText),
            shortfall = shortfall?.trim()?.takeIf { it.isNotEmpty() }
        )
    }
}
