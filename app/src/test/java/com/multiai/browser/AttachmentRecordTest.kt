package com.multiai.browser

import com.multiai.browser.data.export.AttachmentLog
import com.multiai.browser.data.export.AttachmentRecord
import com.multiai.browser.data.export.BulkExport
import com.multiai.browser.data.export.BulkExportItem
import com.multiai.browser.data.export.Completeness
import com.multiai.browser.data.export.ConversationDocument
import com.multiai.browser.data.export.ConversationDocumentFacts
import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.TranscriptSegment
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r300: the attachment record.
 *
 * Three rules, and each has a way of being broken quietly: a file that did not land must not be recorded as
 * attached, the record must reach the document and the manifest, and a conversation with no record must not
 * read as a conversation with no attachments.
 */
class AttachmentRecordTest {

    private fun landed(name: String = "brief.md", turn: Int = 2) =
        AttachmentRecord.landed(name, "paste", "Gemini", 1764004484000L, turn)

    private fun failed(name: String = "brief.md", turn: Int = 2) =
        AttachmentRecord.didNotLand(name, "drop", "Gemini", 1764004484000L, turn)

    // ── the record itself ────────────────────────────────────────────────────────────────────────────

    @Test
    fun aFileThatDidNotLandIsNotRecordedAsAttached() {
        val record = failed()
        assertFalse(record.attached)
        assertTrue(record.sentence.contains("did not land"))
        assertFalse("the sentence must not read as a success", record.sentence.contains("attached,"))
        assertTrue("the last method tried is still named", record.sentence.contains("drop"))
    }

    @Test
    fun aFileThatLandedSaysSoAndSaysHow() {
        val record = landed()
        assertTrue(record.attached)
        assertTrue(record.sentence.contains("attached, confirmed on the page"))
        assertTrue(record.sentence.contains("paste"))
    }

    @Test
    fun theLogSaysWhetherItLookedAtAllRatherThanOnlyWhatItFound() {
        val none = AttachmentLog.NOT_RECORDED
        assertFalse(none.recorded)
        assertTrue(none.summaryLine().contains("no attachment record was kept"))

        val lookedAndFoundNothing = AttachmentLog.of(emptyList())
        assertTrue(lookedAndFoundNothing.recorded)
        assertEquals("no file was attached in this conversation", lookedAndFoundNothing.summaryLine())

        val mixed = AttachmentLog.of(listOf(landed(), failed("other.md", turn = 3)))
        assertTrue(mixed.summaryLine().contains("1 file(s) attached"))
        assertTrue(mixed.summaryLine().contains("1 did not land"))
        assertEquals(1, mixed.forTurn(2).size)
        assertEquals(0, mixed.forTurn(9).size)
    }

    @Test
    fun aRecordWithNoTurnIsStillKeptRatherThanDropped() {
        val log = AttachmentLog.of(listOf(landed(turn = 0)))
        assertEquals(1, log.untied.size)
        assertTrue(log.summaryLine().contains("1 file(s) attached"))
    }

    // ── the document ────────────────────────────────────────────────────────────────────────────────

    private fun facts(log: AttachmentLog): ConversationDocumentFacts = ConversationDocumentFacts(
        providerId = "gemini",
        providerLabel = "Gemini",
        title = "Attachments",
        sourceUrl = "https://gemini.google.com/app/c_abc",
        savedAtMs = 1764004484000L,
        messageCount = 2,
        codeBlockCount = 0,
        extractionTier = "page_data",
        dataLayerSource = "gemini batchexecute hNvQHb",
        selectorTier = null,
        selectorVersion = null,
        healedSelector = null,
        streamedTurnCount = 0,
        completeness = Completeness.complete("every turn the page showed was captured"),
        messages = listOf(
            ExtractedMessage("user", listOf(TranscriptSegment("text", "", "here is my file"))),
            ExtractedMessage("assistant", listOf(TranscriptSegment("text", "", "read it, thanks")))
        ),
        attachments = log
    )

    @Test
    fun theDocumentShowsTheAttachmentUnderItsTurnAndInTheAttachmentsSection() {
        val document = ConversationDocument.build(facts(AttachmentLog.of(listOf(landed()))))
        assertTrue(document.contains("attachments_recorded: true"))
        assertTrue(document.contains("attachments_landed: 1"))
        assertTrue(document.contains("> Attachment: brief.md - attached, confirmed on the page (via paste)"))
        assertTrue(document.contains("## Attachments"))
        assertTrue(document.contains("_1 file(s) attached._"))
    }

    @Test
    fun aFileThatDidNotLandIsWrittenAsSuchInTheDocument() {
        val document = ConversationDocument.build(facts(AttachmentLog.of(listOf(failed()))))
        assertTrue(document.contains("attachments_not_landed: 1"))
        assertTrue(document.contains("did not land"))
        assertFalse(document.contains("attached, confirmed on the page"))
    }

    @Test
    fun aConversationWithNoRecordSaysThatRatherThanClaimingNoAttachments() {
        val document = ConversationDocument.build(facts(AttachmentLog.NOT_RECORDED))
        assertTrue(document.contains("attachments_recorded: false"))
        assertTrue(document.contains("No attachment record was kept for this conversation"))
        assertTrue(document.contains("absence of a record, not a record that there were no files"))
        assertFalse("it must not claim there were no files", document.contains("no file was attached"))
    }

    @Test
    fun aConversationThatWasLookedAtAndHadNoFilesSaysThat() {
        val document = ConversationDocument.build(facts(AttachmentLog.of(emptyList())))
        assertTrue(document.contains("attachments_recorded: true"))
        assertTrue(document.contains("_no file was attached in this conversation._"))
        assertFalse(document.contains("No attachment record was kept"))
    }

    // ── the archive ─────────────────────────────────────────────────────────────────────────────────

    @Test
    fun theManifestCarriesTheAttachmentRecordAndWhetherItWasKept() {
        val item = BulkExportItem(
            id = 1,
            providerId = "gemini",
            providerLabel = "Gemini",
            title = "Attachments",
            sourceUrl = "https://gemini.google.com/app/c_abc",
            createdAtEpochMs = 1764004484000L,
            messageCount = 2,
            codeBlockCount = 0,
            markdown = "# Attachments\n\n### Turn 1\n\nhere is my file\n",
            attachments = AttachmentLog.of(listOf(landed(), failed("other.md", turn = 3)))
        )
        val archive = BulkExport.buildArchive(listOf(item), 1764004484000L)
        val record = JSONObject(archive.manifestJson).getJSONArray("conversations").getJSONObject(0)
        assertTrue(record.getBoolean("attachments_recorded"))
        val attachments = record.getJSONArray("attachments")
        assertEquals(2, attachments.length())
        assertTrue(attachments.getJSONObject(0).getBoolean("attached"))
        assertEquals("brief.md", attachments.getJSONObject(0).getString("file"))
        assertEquals(2, attachments.getJSONObject(0).getInt("turn"))
        assertFalse(attachments.getJSONObject(1).getBoolean("attached"))
        assertEquals("drop", attachments.getJSONObject(1).getString("method"))
    }

    @Test
    fun anOldConversationSaysItsAttachmentsWereNotRecordedRatherThanThatItHadNone() {
        val item = BulkExportItem(
            id = 1,
            providerId = "gemini",
            providerLabel = "Gemini",
            title = "Old",
            sourceUrl = "https://gemini.google.com/app/c_old",
            createdAtEpochMs = 1764004484000L,
            messageCount = 1,
            codeBlockCount = 0,
            markdown = "# Old\n\n### Turn 1\n\nhello\n"
        )
        val archive = BulkExport.buildArchive(listOf(item), 1764004484000L)
        val record = JSONObject(archive.manifestJson).getJSONArray("conversations").getJSONObject(0)
        assertFalse(record.getBoolean("attachments_recorded"))
        assertEquals(0, record.getJSONArray("attachments").length())
    }

    @Test
    fun theStoredMarkdownIsNotRewrittenToCarryTheRecord() {
        val markdown = "# Attachments\n\n### Turn 1\n\nhere is my file\n"
        val item = BulkExportItem(
            id = 1,
            providerId = "gemini",
            providerLabel = "Gemini",
            title = "Attachments",
            sourceUrl = "https://gemini.google.com/app/c_abc",
            createdAtEpochMs = 1764004484000L,
            messageCount = 2,
            codeBlockCount = 0,
            markdown = markdown,
            attachments = AttachmentLog.of(listOf(landed()))
        )
        val archive = BulkExport.buildArchive(listOf(item), 1764004484000L)
        val file = BulkExport.readEntry(archive.bytes, "conversations/001-attachments.md")
        assertEquals("the stored file must be byte-for-byte what was stored", markdown, file)
    }
}
