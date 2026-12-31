package com.multiai.browser

import com.multiai.browser.data.export.BulkExport
import com.multiai.browser.data.export.BulkExportItem
import com.multiai.browser.data.export.BulkExportSelection
import com.multiai.browser.data.export.Completeness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r295: the bulk-export selection list.
 *
 * The list is a view over the conversations the archive takes, so these tests are about three things:
 * a row exists for every conversation (including one whose file could not be read), the boxes mean what
 * they say, and what comes out of a selection is a filter over the same list rather than a second gather.
 */
class BulkExportSelectionTest {

    private fun item(
        id: Long,
        title: String = "Chat $id",
        provider: String = "gemini",
        createdAt: Long = 1764000000000L + id,
        markdown: String = "# Chat $id\n\n### Turn 1\n\nquestion $id\n",
        messageCount: Int = 1,
        readError: String? = null
    ) = BulkExportItem(
        id = id,
        providerId = provider,
        providerLabel = provider.replaceFirstChar { it.uppercase() },
        title = title,
        sourceUrl = "https://example.com/$id",
        createdAtEpochMs = createdAt,
        messageCount = messageCount,
        codeBlockCount = 0,
        markdown = markdown,
        readError = readError
    )

    @Test
    fun everyConversationGetsARowInTheOrderTheArchiveWritesThem() {
        val items = listOf(item(3, createdAt = 3000L), item(1, createdAt = 1000L), item(2, createdAt = 2000L))
        val rows = BulkExportSelection.rows(items)
        assertEquals(listOf(1L, 2L, 3L), rows.map { it.id })
        assertEquals(items.size, rows.size)
    }

    @Test
    fun aConversationWhoseFileCouldNotBeReadKeepsItsRowAndSaysWhy() {
        val rows = BulkExportSelection.rows(listOf(item(1), item(2, readError = "permission denied")))
        assertEquals("the unreadable conversation must not be hidden", 2, rows.size)
        val broken = rows.single { it.id == 2L }
        assertFalse(broken.readable)
        assertEquals("could not be read", broken.stateLabel)
        assertTrue(broken.problemLine!!.contains("permission denied"))
        assertEquals(Completeness.State.UNKNOWN, broken.completeness.state)
        val readable = rows.single { it.id == 1L }
        assertTrue(readable.readable)
        assertNull(readable.problemLine)
        // r378: the archive reads a file and never sees what the capture knew, so a file whose header says nothing
        // about its completeness is "unknown", not "complete". The assertion follows the shipped rule.
        assertEquals("unknown", readable.stateLabel)
    }

    @Test
    fun aRowCarriesProviderDateSizeMessagesAndStateInOneLine() {
        val row = BulkExportSelection.rows(listOf(item(1, markdown = "x".repeat(2048)))).single()
        assertEquals("Gemini", row.providerLabel)
        assertTrue(row.detailLine.startsWith("Gemini · "))
        assertTrue(row.detailLine.contains("2.0 KB"))
        assertTrue(row.detailLine.contains("1 message"))
        assertTrue(row.detailLine.contains("unknown"))
        assertEquals("Chat 1", row.titleLine)
    }

    @Test
    fun anUntitledConversationStillHasALineToShow() {
        val row = BulkExportSelection.rows(listOf(item(1, title = "   "))).single()
        assertEquals("(untitled conversation)", row.titleLine)
    }

    @Test
    fun theSheetStartsWithEverythingCheckedAndSelectAllClearsIt() {
        val rows = BulkExportSelection.rows(listOf(item(1), item(2), item(3)))
        val all = BulkExportSelection.allSelected(rows)
        assertEquals(setOf(1L, 2L, 3L), all)
        assertTrue(BulkExportSelection.allChecked(rows, all))
        assertEquals(emptySet<Long>(), BulkExportSelection.selectAllOrNone(rows, all))
        assertEquals(
            "select all from a partial selection checks everything",
            setOf(1L, 2L, 3L),
            BulkExportSelection.selectAllOrNone(rows, setOf(1L))
        )
    }

    @Test
    fun oneBoxFlipsOneRowAndLeavesTheRestAlone() {
        val rows = BulkExportSelection.rows(listOf(item(1), item(2)))
        val after = BulkExportSelection.toggle(BulkExportSelection.allSelected(rows), 2L)
        assertEquals(setOf(1L), after)
        assertFalse(BulkExportSelection.allChecked(rows, after))
        assertEquals(setOf(1L, 2L), BulkExportSelection.toggle(after, 2L))
    }

    @Test
    fun theExportIsAFilterOverTheSameListAndNotASecondGather() {
        val items = listOf(item(1), item(2), item(3))
        val chosen = BulkExportSelection.selectedItems(items, setOf(1L, 3L))
        assertEquals(listOf(1L, 3L), chosen.map { it.id })
        assertEquals("nothing unchecked may reach the archive", 2, chosen.size)
        val archive = BulkExport.buildArchive(chosen, availableCount = items.size)
        assertEquals(2, archive.conversationCount)
        assertEquals(3, archive.availableCount)
        assertTrue(archive.selectionIsPartial)
    }

    @Test
    fun theCountBesideTheButtonNamesBothNumbers() {
        assertEquals("3 of 7 selected", BulkExportSelection.countLine(3, 7))
        assertEquals("0 of 7 selected", BulkExportSelection.countLine(0, 7))
    }
}
