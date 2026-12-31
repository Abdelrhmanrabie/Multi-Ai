package com.multiai.browser

import com.multiai.browser.data.export.AttachmentLog
import com.multiai.browser.data.export.AttachmentRecord
import com.multiai.browser.data.export.AttachmentSidecar
import com.multiai.browser.data.export.BulkExport
import com.multiai.browser.data.export.BulkExportItem
import com.multiai.browser.data.export.SavedConversationRow
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r302: the attachment log on disk.
 *
 * The rules under test: a record survives a round trip whatever its file name holds, a missing or
 * unreadable sidecar is never turned into "there were no files", and the archive can read the record
 * without a WebView.
 */
class AttachmentSidecarTest {

    private val dir: File = File(System.getProperty("java.io.tmpdir"), "multiai-sidecar-" + System.nanoTime())
    private val transcript: String get() = File(dir, "chat_gemini.md").absolutePath

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    /**
     * r309: the writers take a row, not a path, so every test here supplies the one thing that proves a
     * conversation exists. The id is irrelevant to these tests; the path is what the record is written beside.
     */
    private fun row(path: String = transcript): SavedConversationRow =
        SavedConversationRow.afterInsert(1L, path)!!

    private fun landed(name: String = "brief.md", turn: Int = 2, attached: Boolean = true) =
        if (attached) {
            AttachmentRecord.landed(name, "paste", "Gemini", 1764004484000L, turn)
        } else {
            AttachmentRecord.didNotLand(name, "drop", "Gemini", 1764004484000L, turn)
        }

    @Test
    fun aRecordSurvivesTheRoundTrip() {
        assertTrue(AttachmentSidecar.append(row(), landed()))
        val log = AttachmentSidecar.read(transcript)
        assertTrue(log.recorded)
        val record = log.records.single()
        assertEquals("brief.md", record.fileName)
        assertTrue(record.attached)
        assertEquals("paste", record.method)
        assertEquals("Gemini", record.providerLabel)
        assertEquals(2, record.turn)
        assertEquals(1764004484000L, record.atMs)
    }

    @Test
    fun aNameWithAQuoteOrANewlineSurvivesTheRoundTrip() {
        val nasty = "weird \"name\"\nwith a newline.md"
        assertTrue(AttachmentSidecar.append(row(), landed(nasty)))
        val record = AttachmentSidecar.read(transcript).records.single()
        assertEquals(nasty, record.fileName)
    }

    @Test
    fun aFileThatDidNotLandStaysNotLanded() {
        assertTrue(AttachmentSidecar.append(row(), landed("brief.md", attached = false)))
        val record = AttachmentSidecar.read(transcript).records.single()
        assertFalse(record.attached)
        assertEquals("drop", record.method)
    }

    @Test
    fun appendingKeepsEveryRecordInOrder() {
        AttachmentSidecar.append(row(), landed("one.md", turn = 1))
        AttachmentSidecar.append(row(), landed("two.md", turn = 2))
        AttachmentSidecar.append(row(), landed("three.md", turn = 3, attached = false))
        val log = AttachmentSidecar.read(transcript)
        assertEquals(listOf("one.md", "two.md", "three.md"), log.records.map { it.fileName })
        assertEquals(2, log.landed.size)
        assertEquals(1, log.failed.size)
    }

    @Test
    fun writingALogReplacesTheSidecarRatherThanAppendingToIt() {
        AttachmentSidecar.append(row(), landed("old.md"))
        assertTrue(AttachmentSidecar.write(row(), AttachmentLog.of(listOf(landed("new.md")))))
        assertEquals(listOf("new.md"), AttachmentSidecar.read(transcript).records.map { it.fileName })
    }

    @Test
    fun aMissingSidecarIsNotAnEmptyRecordAndSaysWhy() {
        val log = AttachmentSidecar.read(transcript)
        assertFalse(log.recorded)
        assertTrue(log.records.isEmpty())
        assertTrue(log.reason!!.contains("no attachment record was written"))
        assertFalse("a missing record must not read as a denial", log.summaryLine().contains("no file was attached"))
    }

    @Test
    fun anUnreadableSidecarSaysSoRatherThanReadingAsEmpty() {
        dir.mkdirs()
        File(AttachmentSidecar.pathFor(transcript)).writeText("this is not a record\nnor is this\n", Charsets.UTF_8)
        val log = AttachmentSidecar.read(transcript)
        assertFalse(log.recorded)
        assertTrue(log.reason!!.contains("could not be read"))
        assertTrue(log.reason!!.contains("2 line(s)"))
    }

    @Test
    fun aGoodRecordWithOneBadLineKeepsTheGoodOneAndSaysOneWasUnreadable() {
        AttachmentSidecar.append(row(), landed("kept.md"))
        File(AttachmentSidecar.pathFor(transcript)).appendText("garbage line\n", Charsets.UTF_8)
        val log = AttachmentSidecar.read(transcript)
        assertTrue(log.recorded)
        assertEquals(1, log.records.size)
        assertEquals("kept.md", log.records.single().fileName)
        assertTrue(log.reason!!.contains("1 line(s) could not be read"))
    }

    @Test
    fun theWriteLeavesNoTempFileBehind() {
        AttachmentSidecar.append(row(), landed())
        val leftovers = dir.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }
        assertTrue("a half-written file must not survive: $leftovers", leftovers.isEmpty())
    }

    @Test
    fun aRecordWithNoFileNameStillReadsBackAsARecord() {
        AttachmentSidecar.append(row(), landed(""))
        val record = AttachmentSidecar.read(transcript).records.single()
        assertEquals("", record.fileName)
        assertTrue(record.attached)
    }

    @Test
    fun theArchiveReadsTheSidecarAndWritesTheRecordsIntoTheManifest() {
        AttachmentSidecar.append(row(), landed("brief.md", turn = 2))
        AttachmentSidecar.append(row(), landed("missed.md", turn = 3, attached = false))
        val item = BulkExportItem(
            id = 1,
            providerId = "gemini",
            providerLabel = "Gemini",
            title = "Chat",
            sourceUrl = "https://gemini.google.com/app/c_abc",
            createdAtEpochMs = 1764004484000L,
            messageCount = 2,
            codeBlockCount = 0,
            markdown = "# Chat\n\n### Turn 1\n\nhello\n",
            attachments = AttachmentSidecar.read(transcript)
        )
        val archive = BulkExport.buildArchive(listOf(item), 1764004484000L)
        val record = JSONObject(archive.manifestJson).getJSONArray("conversations").getJSONObject(0)
        assertTrue(record.getBoolean("attachments_recorded"))
        val attachments = record.getJSONArray("attachments")
        assertEquals(2, attachments.length())
        assertEquals("brief.md", attachments.getJSONObject(0).getString("file"))
        assertFalse(attachments.getJSONObject(1).getBoolean("attached"))
    }

    @Test
    fun aConversationWithNoSidecarKeepsTheNotRecordedFlagInTheManifest() {
        val item = BulkExportItem(
            id = 1,
            providerId = "gemini",
            providerLabel = "Gemini",
            title = "Old",
            sourceUrl = "https://gemini.google.com/app/c_old",
            createdAtEpochMs = 1764004484000L,
            messageCount = 1,
            codeBlockCount = 0,
            markdown = "# Old\n\n### Turn 1\n\nhello\n",
            attachments = AttachmentSidecar.read(transcript)
        )
        val archive = BulkExport.buildArchive(listOf(item), 1764004484000L)
        val record = JSONObject(archive.manifestJson).getJSONArray("conversations").getJSONObject(0)
        assertFalse(record.getBoolean("attachments_recorded"))
        assertEquals(0, record.getJSONArray("attachments").length())
        assertNull("the manifest does not claim to know there were no files", record.opt("attachment_note"))
    }

    // ── r306: the merge path ─────────────────────────────────────────────────────────────────────────

    @Test
    fun mergingTwoRecordedConversationsKeepsEveryRecordAndDropsTheTurnNumbers() {
        val second = File(dir, "chat_claude.md").absolutePath
        AttachmentSidecar.append(row(), landed("one.md", turn = 2))
        AttachmentSidecar.append(row(second), landed("two.md", turn = 4))
        val merged = AttachmentSidecar.merge(listOf(transcript, second))
        assertTrue(merged.recorded)
        assertEquals(listOf("one.md", "two.md"), merged.records.map { it.fileName })
        assertTrue("a merge renumbers turns, so no record may keep one", merged.records.all { it.turn == 0 })
        assertEquals(2, merged.untied.size)
    }

    @Test
    fun mergingOneRecordedAndOneUnrecordedConversationStaysRecorded() {
        val second = File(dir, "chat_claude.md").absolutePath
        AttachmentSidecar.append(row(), landed("one.md"))
        val merged = AttachmentSidecar.merge(listOf(transcript, second))
        assertTrue("one source had a log, so the merge has one", merged.recorded)
        assertEquals(1, merged.records.size)
        assertTrue(merged.reason!!.contains("no attachment record was written"))
    }

    @Test
    fun mergingTwoUnrecordedConversationsWritesNothingRatherThanAnEmptyRecord() {
        val second = File(dir, "chat_claude.md").absolutePath
        val merged = AttachmentSidecar.merge(listOf(transcript, second))
        assertFalse(merged.recorded)
        assertTrue(merged.records.isEmpty())
    }

    @Test
    fun mergingAnUnreadableSidecarKeepsTheOtherRecordsAndSaysTheOtherCouldNotBeRead() {
        val second = File(dir, "chat_claude.md").absolutePath
        AttachmentSidecar.append(row(), landed("kept.md"))
        dir.mkdirs()
        File(AttachmentSidecar.pathFor(second)).writeText("not a record\n", Charsets.UTF_8)
        val merged = AttachmentSidecar.merge(listOf(transcript, second))
        assertTrue(merged.recorded)
        assertEquals(listOf("kept.md"), merged.records.map { it.fileName })
        assertTrue(merged.reason!!.contains("could not be read"))
    }

    // ── r308: the record's lifecycle ─────────────────────────────────────────────────────────────────

    @Test
    fun deletingAConversationTakesItsRecordWithItAndLeavesTheTranscriptAlone() {
        dir.mkdirs()
        File(transcript).writeText("# Chat\n\n### Turn 1\n\nhello\n", Charsets.UTF_8)
        AttachmentSidecar.append(row(), landed("brief.md"))

        assertTrue(AttachmentSidecar.delete(transcript, conversationRowDeleted = true))

        assertFalse(File(AttachmentSidecar.pathFor(transcript)).exists())
        assertEquals(
            "the conversation's own file is not this delete's business",
            "# Chat\n\n### Turn 1\n\nhello\n",
            File(transcript).readText(Charsets.UTF_8)
        )
        val after = AttachmentSidecar.read(transcript)
        assertFalse(after.recorded)
        assertTrue(after.reason!!.contains("no attachment record was written"))
        assertFalse("a second delete of the same record is false, not an error",
            AttachmentSidecar.delete(transcript, conversationRowDeleted = true))
    }

    @Test
    fun aRecordIsNotDeletedWhileItsConversationStillExists() {
        dir.mkdirs()
        File(transcript).writeText("# Chat\n", Charsets.UTF_8)
        AttachmentSidecar.append(row(), landed("brief.md"))

        assertFalse(AttachmentSidecar.delete(transcript, conversationRowDeleted = false))

        assertTrue("a row that was not deleted leaves the record where it was",
            File(AttachmentSidecar.pathFor(transcript)).exists())
        val log = AttachmentSidecar.read(transcript)
        assertTrue(log.recorded)
        assertEquals(listOf("brief.md"), log.records.map { it.fileName })
    }

    @Test
    fun deletingAConversationThatHadNoRecordIsNotAnError() {
        dir.mkdirs()
        File(transcript).writeText("# Old\n", Charsets.UTF_8)

        assertFalse(AttachmentSidecar.delete(transcript, conversationRowDeleted = true))

        assertTrue(File(transcript).exists())
        assertEquals("# Old\n", File(transcript).readText(Charsets.UTF_8))
    }

    @Test
    fun deletingARecordAlsoRemovesTheHalfWrittenTempFile() {
        AttachmentSidecar.append(row(), landed("brief.md"))
        val half = File(AttachmentSidecar.pathFor(transcript) + ".tmp")
        half.writeText("{\"file\":\"hal", Charsets.UTF_8)

        assertTrue(AttachmentSidecar.delete(transcript, conversationRowDeleted = true))

        assertFalse("a half-written record must not outlive the record it was replacing", half.exists())
        assertTrue(dir.listFiles().orEmpty().none { it.name.contains(AttachmentSidecar.SUFFIX) })
    }

    @Test
    fun aBlankPathIsNeverTurnedIntoAFileInTheWorkingDirectory() {
        assertFalse(AttachmentSidecar.delete("", conversationRowDeleted = true))
        assertFalse(
            "the suffix alone names a relative file, so a blank path must delete nothing",
            File(AttachmentSidecar.pathFor("")).exists()
        )
    }

    @Test
    fun aRecordIsFoundByItsPathAndNeverByLookingForTheConversation() {
        // The transcript file is never created: the record is read from the path it is handed and nothing
        // checks that a conversation is there. That is also why an orphan sidecar cannot be surfaced - there
        // is no lookup from the folder, only from a row's path.
        AttachmentSidecar.append(row(), landed("brief.md"))
        assertFalse(File(transcript).exists())

        val log = AttachmentSidecar.read(transcript)

        assertTrue(log.recorded)
        assertEquals(listOf("brief.md"), log.records.map { it.fileName })
    }
}
