package com.multiai.browser

import com.multiai.browser.data.export.AttachmentLog
import com.multiai.browser.data.export.AttachmentRecord
import com.multiai.browser.data.export.AttachmentSidecar
import com.multiai.browser.data.export.ConversationSave
import com.multiai.browser.data.export.SavedConversationRow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r309: the row before the record, as a value rather than a habit.
 *
 * The rules under test: the record is written after the insert and for the row that insert returned, an insert
 * that stored nothing or threw writes no record, and a row can only be made from an id that can name one. The
 * first test is the one that fails if the two steps are swapped, because it reads the order they happened in.
 */
class ConversationSaveTest {

    private val dir: File = File(System.getProperty("java.io.tmpdir"), "multiai-save-" + System.nanoTime())
    private val transcript: String get() = File(dir, "chat_gemini.md").absolutePath

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun landed(name: String = "brief.md") =
        AttachmentRecord.landed(name, "paste", "Gemini", 1764004484000L, 2)

    @Test
    fun theRecordIsWrittenAfterTheInsertAndForTheRowTheInsertReturned() {
        val order = mutableListOf<String>()

        val returned = ConversationSave.insertThenRecord(
            transcriptFilePath = transcript,
            insert = {
                order += "insert"
                42L
            },
            record = { row -> order += "record:${row.id}" }
        )

        assertEquals("the insert runs first, then the record", listOf("insert", "record:42"), order)
        assertEquals("the caller still gets the id the insert returned", 42L, returned)
    }

    @Test
    fun anInsertThatThrewWritesNoRecord() {
        var recorded = false
        var thrown = false

        try {
            ConversationSave.insertThenRecord(
                transcriptFilePath = transcript,
                insert = { throw IllegalStateException("the row could not be stored") },
                record = { recorded = true }
            )
        } catch (e: IllegalStateException) {
            thrown = true
        }

        assertTrue("the insert's failure is the caller's to handle, not this function's to swallow", thrown)
        assertFalse("no row, so no record", recorded)
        assertFalse(File(AttachmentSidecar.pathFor(transcript)).exists())
    }

    @Test
    fun anInsertThatStoredNothingWritesNoRecord() {
        var recorded = false

        val returned = ConversationSave.insertThenRecord(
            transcriptFilePath = transcript,
            insert = { 0L },
            record = { recorded = true }
        )

        assertEquals(0L, returned)
        assertFalse("an id that cannot name a row is not a row", recorded)
        assertFalse(File(AttachmentSidecar.pathFor(transcript)).exists())
    }

    @Test
    fun aRowNeedsAnIdThatCanNameARowAndAFileToSitBeside() {
        assertNull(SavedConversationRow.afterInsert(0L, transcript))
        assertNull(SavedConversationRow.afterInsert(-1L, transcript))
        assertNull(
            "a record for a blank path would be a file in the working directory",
            SavedConversationRow.afterInsert(7L, "")
        )

        val row = SavedConversationRow.afterInsert(7L, transcript)!!
        assertEquals(7L, row.id)
        assertEquals(transcript, row.transcriptFilePath)
    }

    @Test
    fun theRecordGoesBesideTheRowAndNotBesideAnotherPath() {
        dir.mkdirs()
        val other = File(dir, "chat_claude.md").absolutePath
        val row = SavedConversationRow.afterInsert(3L, transcript)!!

        assertTrue(AttachmentSidecar.write(row, AttachmentLog.of(listOf(landed()))))

        assertTrue(File(AttachmentSidecar.pathFor(transcript)).exists())
        assertFalse(
            "a record must not land beside a conversation it was not written for",
            File(AttachmentSidecar.pathFor(other)).exists()
        )
        assertEquals(listOf("brief.md"), AttachmentSidecar.read(transcript).records.map { it.fileName })
    }
}
