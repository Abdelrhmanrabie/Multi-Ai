package com.multiai.browser.ui

import com.multiai.browser.scraper.ExtractedTranscript

/**
 * r377: the sentence the capture screen keeps after a save that lost pages.
 *
 * The file has said this since r375 and the library since r376. This is the third surface, and the only one the person
 * meets without opening anything: the screen they were looking at when they pressed save.
 *
 * **The words are the file's.** [sentence] is [ExtractedTranscript.partialNote], the same string the file's header
 * carries, built once in the data layer. The screen does not compose a second sentence, so it cannot drift from the
 * file.
 *
 * **How long it lasts.** It is held as state in the view model, so a rotation, or leaving the screen and coming back
 * while the app is alive, keeps it. The person can dismiss it. It is a strip, not a dialog, so a person who never
 * looks at it will miss it, and it does not survive the app being killed: the file and the library still say it.
 *
 * **When it clears.** Every save replaces it, and a complete capture has no note, so a notice left by an earlier
 * partial capture cannot outlive the next save. A scroll capture has no pages at all and no note, which is why scroll
 * mode can never produce a false notice.
 */
data class CaptureNotice(val sentence: String, val dismissed: Boolean = false) {

    /** Whether the screen should draw it. A dismissed notice keeps its sentence and stops being drawn. */
    val visible: Boolean get() = !dismissed

    fun dismiss(): CaptureNotice = copy(dismissed = true)

    companion object {
        /**
         * What the screen shows after [transcript] was saved: the file's own sentence when the capture lost pages,
         * otherwise null, which is also how a notice from an earlier save is cleared.
         */
        fun afterSave(transcript: ExtractedTranscript): CaptureNotice? =
            transcript.partialNote?.takeIf { it.isNotBlank() }?.let { CaptureNotice(it) }
    }
}
