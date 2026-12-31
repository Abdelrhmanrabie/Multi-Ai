package com.multiai.browser

import com.multiai.browser.data.local.ChatTranscriptEntity
import com.multiai.browser.data.local.TranscriptSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r343: selecting several saved chats and acting on them.
 *
 * The selection is a set of row ids rather than a range over the visible list, so the search field from r342 and the
 * selection cannot interfere: selecting a chat, then searching, then exporting must export what was selected.
 */
class TranscriptSelectionTest {

    private fun row(id: Long, title: String = "chat $id", raw: String = "/transcripts/$id.raw.md") =
        ChatTranscriptEntity(
            id = id,
            providerId = "chatgpt",
            providerLabel = "ChatGPT",
            sourceUrl = "https://chatgpt.com/c/$id",
            pageTitle = title,
            messageCount = 4,
            codeBlockCount = 0,
            transcriptFilePath = "/transcripts/$id.md",
            previewText = "preview $id",
            rawTranscriptPath = raw,
            handoffBriefPath = null,
            handoffBriefContent = null,
            publicDownloadUri = null,
            publicHandoffUri = null,
            createdAtEpochMs = id
        )

    private val rows = listOf(row(1), row(2), row(3))

    // ── the selection state ────────────────────────────────────────────────────────────────────

    @Test
    fun aCheckboxTogglesOneRow() {
        assertEquals(setOf(5L), TranscriptSelection.toggle(emptySet(), 5))
        assertEquals(emptySet<Long>(), TranscriptSelection.toggle(setOf(5L), 5))
        assertEquals(setOf(5L, 6L), TranscriptSelection.toggle(setOf(5L), 6))
    }

    @Test
    fun selectAllCoversOnlyWhatIsOnScreenAndKeepsWhatWasAlreadyChosen() {
        // Row 1 was selected before a search narrowed the list to 2 and 3; select-all adds those two and does not
        // drop row 1, which is the whole reason the selection is an id set.
        val after = TranscriptSelection.selectAll(setOf(1L), listOf(2L, 3L))
        assertEquals(setOf(1L, 2L, 3L), after)
    }

    @Test
    fun allVisibleSelectedIsFalseForAnEmptyList() {
        assertTrue(TranscriptSelection.allVisibleSelected(setOf(2L, 3L), listOf(2L, 3L)))
        assertFalse(TranscriptSelection.allVisibleSelected(setOf(2L), listOf(2L, 3L)))
        assertFalse("all of nothing is not a selection", TranscriptSelection.allVisibleSelected(emptySet(), emptyList()))
    }

    @Test
    fun theSelectedRowsAreTheLibraryRowsInLibraryOrder() {
        // Clicked 3 then 1; the rows come back as the list has them, so an export reads like the screen.
        val selected = TranscriptSelection.selectedRows(rows, setOf(3L, 1L))
        assertEquals(listOf(1L, 3L), selected.map { it.id })
        assertTrue(TranscriptSelection.selectedRows(rows, emptySet()).isEmpty())
        assertTrue("an id that is no longer in the list selects nothing", TranscriptSelection.selectedRows(rows, setOf(9L)).isEmpty())
    }

    // ── delete ────────────────────────────────────────────────────────────────────────────────

    @Test
    fun theDeleteConfirmationNamesTheCountAndTheFiles() {
        val one = TranscriptSelection.deleteMessage(1)
        val three = TranscriptSelection.deleteMessage(3)
        assertTrue(one, one.contains("Delete 1 saved chat and the transcript files they point at"))
        assertTrue(three, three.contains("Delete 3 saved chats and the transcript files they point at"))
        assertTrue("it says the deletion cannot be undone", three.contains("cannot be undone"))
    }

    @Test
    fun theFilesToDeleteAreBothPathsOfEverySelectedRow() {
        val files = TranscriptSelection.filesOf(listOf(row(1), row(2)))
        assertEquals(
            listOf("/transcripts/1.md", "/transcripts/1.raw.md", "/transcripts/2.md", "/transcripts/2.raw.md"),
            files
        )
    }

    @Test
    fun aBlankPathIsNotAFile() {
        val files = TranscriptSelection.filesOf(listOf(row(1, raw = "")))
        assertEquals(listOf("/transcripts/1.md"), files)
    }

    // ── export ────────────────────────────────────────────────────────────────────────────────

    @Test
    fun theExportIsOneFileNamedForTheCountAndTheDay() {
        // 2026-12-23T12:00Z; the formatter is local time, which is the same calendar day here.
        val stamp = 1_798_027_200_000L
        assertEquals("multiai-saved-3-chats-2026-12-23.md", TranscriptSelection.exportFileName(3, stamp))
        assertEquals("multiai-saved-1-chat-2026-12-23.md", TranscriptSelection.exportFileName(1, stamp))
    }

    @Test
    fun theExportCarriesExactlyTheSelectedRows() {
        val selected = TranscriptSelection.selectedRows(rows, setOf(2L))
        assertEquals(1, selected.size)
        assertEquals(2L, selected[0].id)
        assertEquals(listOf("/transcripts/2.md", "/transcripts/2.raw.md"), TranscriptSelection.filesOf(selected))
    }
}
