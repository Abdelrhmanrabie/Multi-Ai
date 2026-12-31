package com.multiai.browser

import com.multiai.browser.data.local.ChatTranscriptEntity
import com.multiai.browser.data.local.SavedTranscriptDeletion
import com.multiai.browser.data.local.TranscriptSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r345: one delete rule for one row and for a selection.
 *
 * The single-row delete left the transcript and the raw copy on disk while the selection delete removed them.
 * These cover the join: the files one row owns are the files the selection delete would remove for a selection
 * of that row, a file that is already gone is not a failure, and a file that could not be removed is said out
 * loud instead of being folded into a clean count.
 */
class SavedTranscriptDeletionTest {

    private fun row(id: Long) = ChatTranscriptEntity(
        id = id,
        providerId = "gemini",
        providerLabel = "Gemini",
        sourceUrl = "https://gemini.google.com/app/c_$id",
        pageTitle = "chat $id",
        messageCount = 12,
        codeBlockCount = 0,
        transcriptFilePath = "/transcripts/$id.md",
        previewText = "preview $id",
        rawTranscriptPath = "/transcripts/$id.raw.md",
        handoffBriefPath = null,
        handoffBriefContent = null,
        publicDownloadUri = null,
        publicHandoffUri = null,
        createdAtEpochMs = id
    )

    @Test
    fun theSingleDeleteRemovesExactlyThePathsTheSelectionDeleteWould() {
        // The rule, not a copy of it: TranscriptSelection.filesOf is what the selection delete loops over, and
        // pathsOf is that same call with a selection of one row.
        val saved = row(7)
        val paths = SavedTranscriptDeletion.pathsOf(saved)
        assertEquals(
            listOf("/transcripts/7.md", "/transcripts/7.raw.md"),
            paths
        )
        assertEquals(
            "the single delete and the selection delete agree about what this row owns",
            TranscriptSelection.filesOf(listOf(saved)),
            paths
        )
        // And both files are actually removed, with nothing left in the failure or already-gone lists.
        val outcome = SavedTranscriptDeletion.remove(paths, exists = { true }, delete = { true })
        assertEquals(paths, outcome.removed)
        assertTrue(outcome.failed.isEmpty())
        assertTrue(outcome.absent.isEmpty())
        assertEquals(
            "Deleted the conversation and 2 files. The attachment record was removed.",
            SavedTranscriptDeletion.sentence(recordDeleted = true, outcome = outcome)
        )
    }

    @Test
    fun aRowWhoseFilesAreAlreadyGoneStillDeletesCleanly() {
        // Both paths absent: nothing is a failure, and the sentence says the files were already gone rather than
        // claiming a delete that removed files or reporting one that could not.
        val paths = SavedTranscriptDeletion.pathsOf(row(8))
        val outcome = SavedTranscriptDeletion.remove(paths, exists = { false }, delete = { false })
        assertTrue(outcome.removed.isEmpty())
        assertTrue(outcome.failed.isEmpty())
        assertEquals(paths, outcome.absent)
        assertEquals(
            "Deleted the conversation. Its files were already gone. It had no attachment record.",
            SavedTranscriptDeletion.sentence(recordDeleted = false, outcome = outcome)
        )
    }

    @Test
    fun aFileThatCouldNotBeRemovedIsNamedInsteadOfCountedAsGone() {
        // The transcript goes, the raw copy does not: the sentence names the one that stayed.
        val paths = SavedTranscriptDeletion.pathsOf(row(9))
        val outcome = SavedTranscriptDeletion.remove(
            paths = paths,
            exists = { true },
            delete = { path -> path == "/transcripts/9.md" }
        )
        assertEquals(listOf("/transcripts/9.md"), outcome.removed)
        assertEquals(listOf("/transcripts/9.raw.md"), outcome.failed)
        assertEquals(
            "Deleted the conversation, but 1 file could not be removed. The attachment record was removed.",
            SavedTranscriptDeletion.sentence(recordDeleted = true, outcome = outcome)
        )
    }
}
