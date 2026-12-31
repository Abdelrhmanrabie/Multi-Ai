package com.multiai.browser.data.local

/**
 * r345: deleting one saved chat, and the files its row points at.
 *
 * r343's selection delete removed the transcript and the raw copy for every row it deleted; the single-row
 * delete removed the row and its attachment record and left both files on disk, with its own KDoc saying
 * that was deliberate. Two delete buttons that leave different things behind are the worse surprise: a
 * person who deletes a saved chat from its row has deleted the chat, and a transcript still on the phone
 * afterwards is the app disagreeing with itself.
 *
 * The paths come from [TranscriptSelection.filesOf] - the same call the selection delete makes - so the two
 * cannot drift into two rules: one row's files are the selection's files for a selection of one.
 *
 * A file that is already gone is not a failure. The row is the record of the chat, so a delete that
 * reported an error because the file had been removed earlier would make a clean delete look broken.
 */
object SavedTranscriptDeletion {

    /** The files one row points at, by the selection delete's own rule. */
    fun pathsOf(row: ChatTranscriptEntity): List<String> = TranscriptSelection.filesOf(listOf(row))

    /**
     * What one delete did. [removed] and [failed] are paths it acted on, [absent] the ones that were not
     * there. Nothing in [absent] is a failure, and nothing in [failed] is hidden behind the count of the rest.
     */
    data class Outcome(
        val removed: List<String> = emptyList(),
        val failed: List<String> = emptyList(),
        val absent: List<String> = emptyList()
    )

    /**
     * Try each path once. [exists] and [delete] are passed in so the rule can be read and tested without a
     * filesystem, and so the caller keeps the decision of what counts as a file.
     */
    fun remove(
        paths: List<String>,
        exists: (String) -> Boolean,
        delete: (String) -> Boolean
    ): Outcome {
        val removed = ArrayList<String>()
        val failed = ArrayList<String>()
        val absent = ArrayList<String>()
        for (path in paths) {
            if (!exists(path)) {
                absent.add(path)
                continue
            }
            if (delete(path)) removed.add(path) else failed.add(path)
        }
        return Outcome(removed = removed, failed = failed, absent = absent)
    }

    /**
     * The sentence the snackbar shows. It says what happened to the files - including that there was nothing
     * left to remove - and it names a failure rather than reporting a clean delete over one.
     */
    fun sentence(recordDeleted: Boolean, outcome: Outcome): String {
        val head = when {
            outcome.failed.isNotEmpty() ->
                "Deleted the conversation, but " + counted(outcome.failed.size, "file") + " could not be removed."
            outcome.removed.isNotEmpty() ->
                "Deleted the conversation and " + counted(outcome.removed.size, "file") + "."
            else -> "Deleted the conversation. Its files were already gone."
        }
        val record = if (recordDeleted) {
            " The attachment record was removed."
        } else {
            " It had no attachment record."
        }
        return head + record
    }

    private fun counted(count: Int, noun: String): String = "$count $noun" + if (count == 1) "" else "s"
}
