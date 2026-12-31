package com.multiai.browser

import com.multiai.browser.data.export.BulkExport
import com.multiai.browser.data.export.BulkExportItem
import com.multiai.browser.data.export.Completeness
import com.multiai.browser.scraper.TranscriptExtractor
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r279: the bulk export archive.
 *
 * The archive is the deliverable the user keeps, so the tests read it back the way a later reader would:
 * unzip it, parse the manifest, and check that every file the manifest names is there with the checksum it
 * claims.
 */
class BulkExportTest {

    private val exportedAt = 1764004484000L

    private fun item(
        id: Long,
        title: String = "Chat $id",
        provider: String = "gemini",
        createdAt: Long = 1764000000000L + id,
        markdown: String = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "Gemini",
            sourceUrl = "https://gemini.google.com/app/c_$id",
            pageTitle = title,
            messages = listOf(
                com.multiai.browser.scraper.ExtractedMessage(
                    role = "user",
                    segments = listOf(
                        com.multiai.browser.scraper.TranscriptSegment("text", "", "question $id")
                    )
                )
            ),
            timestampMs = 1764000000000L + id
        ),
        messageCount: Int = 1
    ) = BulkExportItem(
        id = id,
        providerId = provider,
        providerLabel = provider.replaceFirstChar { it.uppercase() },
        title = title,
        sourceUrl = "https://example.com/$id",
        createdAtEpochMs = createdAt,
        messageCount = messageCount,
        codeBlockCount = 0,
        markdown = markdown
    )

    @Test
    fun theManifestNamesItsSchemaAndVersionFirst() {
        val archive = BulkExport.buildArchive(listOf(item(1)), exportedAt)
        val manifest = JSONObject(archive.manifestJson)
        assertEquals(BulkExport.SCHEMA, manifest.getString("schema"))
        assertEquals(BulkExport.FORMAT_VERSION, manifest.getInt("format_version"))
        assertEquals(1, manifest.getInt("conversation_count"))
        assertEquals(1, manifest.getJSONArray("conversations").length())
    }

    @Test
    fun everyConversationGetsItsOwnCompletenessVerdict() {
        val partial = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "Gemini",
            sourceUrl = "https://gemini.google.com/app/c_2",
            pageTitle = "Partial",
            messages = listOf(
                com.multiai.browser.scraper.ExtractedMessage(
                    role = "user",
                    segments = listOf(
                        com.multiai.browser.scraper.TranscriptSegment("text", "", "only turn")
                    )
                )
            ),
            timestampMs = exportedAt,
            reachedHistoryBoundary = false
        )
        val items = listOf(
            item(1, title = "Whole"),
            item(2, title = "Cut short", markdown = partial),
            item(3, title = "Nothing", markdown = "", messageCount = 0)
        )
        val archive = BulkExport.buildArchive(items, exportedAt)
        // r378: "Whole" has no note, and a file that says nothing is unknown, not complete. Nothing in the archive is
        // ever called complete, because no saved file says it is.
        assertEquals(0, archive.completeCount)
        assertEquals(1, archive.partialCount)
        assertEquals(2, archive.unknownCount)

        val records = JSONObject(archive.manifestJson).getJSONArray("conversations")
        val byTitle = (0 until records.length()).associate { index ->
            val record = records.getJSONObject(index)
            record.getString("title") to record.getString("completeness")
        }
        assertEquals("unknown", byTitle["Whole"])
        assertEquals("partial", byTitle["Cut short"])
        assertEquals("unknown", byTitle["Nothing"])
    }

    @Test
    fun theArchiveOpensWithAPlainUnzipAndHoldsTheStoredMarkdownVerbatim() {
        val first = item(1)
        val archive = BulkExport.buildArchive(listOf(first), exportedAt)
        val names = BulkExport.entryNames(archive.bytes)
        assertTrue(names.contains(BulkExport.MANIFEST_ENTRY))
        assertTrue(names.contains(BulkExport.README_ENTRY))
        assertTrue(names.contains("conversations/001-chat-1.md"))
        // The file is byte-for-byte what the app stored: a bulk export is not a second rendering.
        assertEquals(first.markdown, BulkExport.readEntry(archive.bytes, "conversations/001-chat-1.md"))
    }

    @Test
    fun theManifestChecksumMatchesTheFileItNames() {
        val archive = BulkExport.buildArchive(listOf(item(7)), exportedAt)
        val record = JSONObject(archive.manifestJson).getJSONArray("conversations").getJSONObject(0)
        val entryName = record.getString("file")
        val content = BulkExport.readEntry(archive.bytes, entryName)
        assertNotNull(content)
        val bytes = content!!.toByteArray(Charsets.UTF_8)
        assertEquals(bytes.size, record.getInt("bytes"))
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        val hex = digest.joinToString("") { "%02x".format(it) }
        assertEquals(hex, record.getString("sha256"))
    }

    @Test
    fun twoConversationsWithTheSameTitleDoNotOverwriteEachOther() {
        val archive = BulkExport.buildArchive(
            listOf(item(1, title = "Same"), item(2, title = "Same")),
            exportedAt
        )
        val names = BulkExport.entryNames(archive.bytes).filter { it.startsWith("conversations/") }
        assertEquals(2, names.size)
        assertEquals(names.size, names.toSet().size)
    }

    @Test
    fun anArabicTitleKeepsItsRealNameInTheManifestAndAnAsciiFileName() {
        val archive = BulkExport.buildArchive(listOf(item(1, title = "محادثة عن الراتب")), exportedAt)
        val record = JSONObject(archive.manifestJson).getJSONArray("conversations").getJSONObject(0)
        assertEquals("محادثة عن الراتب", record.getString("title"))
        val entryName = record.getString("file")
        assertTrue(entryName, entryName.startsWith("conversations/001-gemini.md"))
        assertNotNull(BulkExport.readEntry(archive.bytes, entryName))
    }

    @Test
    fun theArchiveIsOrderedByWhenEachConversationWasCreated() {
        val archive = BulkExport.buildArchive(
            listOf(
                item(1, title = "Second", createdAt = 1764000002000L),
                item(2, title = "First", createdAt = 1764000001000L)
            ),
            exportedAt
        )
        val records = JSONObject(archive.manifestJson).getJSONArray("conversations")
        assertEquals("First", records.getJSONObject(0).getString("title"))
        assertEquals("Second", records.getJSONObject(1).getString("title"))
    }

    @Test
    fun anEmptySelectionStillProducesAReadableArchive() {
        val archive = BulkExport.buildArchive(emptyList(), exportedAt)
        assertEquals(0, archive.conversationCount)
        assertEquals(0, archive.completeCount)
        val manifest = JSONObject(archive.manifestJson)
        assertEquals(0, manifest.getInt("conversation_count"))
        assertEquals(0, manifest.getJSONArray("conversations").length())
        assertTrue(BulkExport.readEntry(archive.bytes, BulkExport.README_ENTRY)!!.contains("Format version: 2"))
    }

    @Test
    fun theReadmeTellsALaterReaderHowToOpenIt() {
        val readme = BulkExport.readEntry(BulkExport.buildArchive(listOf(item(1)), exportedAt).bytes, BulkExport.README_ENTRY)
        assertNotNull(readme)
        assertTrue(readme!!.contains(BulkExport.MANIFEST_ENTRY))
        assertTrue(readme.contains(BulkExport.CONVERSATIONS_DIR))
        assertTrue(readme.contains("Completeness is per conversation"))
        assertTrue(readme.contains("UTF-8"))
    }

    @Test
    fun aMissingFileIsUnknownRatherThanCompleteWithNothingInIt() {
        assertEquals(Completeness.State.UNKNOWN, BulkExport.assess(5, "").state)
        assertEquals(Completeness.State.UNKNOWN, BulkExport.assess(0, "# heading\n").state)
        assertEquals(
            Completeness.State.PARTIAL,
            BulkExport.assess(3, "# t\n\n> **Note:** " + TranscriptExtractor.HISTORY_BOUNDARY_WARNING + "; oldest turns may be omitted from this export.\n").state
        )
        // r378: a file with no note is unknown. It used to be called complete here, which is the claim this round
        // removes: nothing in a saved conversation says it is whole.
        assertEquals(Completeness.State.UNKNOWN, BulkExport.assess(3, "# t\n\n### Turn 1\n").state)
    }

    @Test
    fun theFileNameCarriesTheExportTimeAndTheZipExtension() {
        val archive = BulkExport.buildArchive(listOf(item(1)), exportedAt)
        assertTrue(archive.fileName.startsWith("MultiAI_chats_"))
        assertTrue(archive.fileName.endsWith(".zip"))
    }

    // ── r295: the selection ──────────────────────────────────────────────────────────────────────────

    @Test
    fun theManifestAndTheReadmeSayChosenOutOfHowManyExist() {
        val archive = BulkExport.buildArchive(
            items = listOf(item(1), item(2)),
            exportedAtMs = exportedAt,
            availableCount = 5
        )
        val manifest = JSONObject(archive.manifestJson)
        assertEquals(2, manifest.getInt("conversation_count"))
        assertEquals(5, manifest.getInt("available_count"))
        assertTrue("a partial selection must say so", manifest.getBoolean("selection_is_partial"))
        assertEquals(5, archive.availableCount)
        assertTrue(archive.selectionIsPartial)
        val readme = BulkExport.readEntry(archive.bytes, BulkExport.README_ENTRY)!!
        assertTrue(
            "the README must not let a selection read as the whole library",
            readme.contains("Conversations: 2 of 5 stored")
        )
    }

    @Test
    fun anArchiveOfEverythingIsNotMarkedAsASelection() {
        val archive = BulkExport.buildArchive(listOf(item(1), item(2)), exportedAt)
        val manifest = JSONObject(archive.manifestJson)
        assertEquals(2, manifest.getInt("available_count"))
        assertTrue(!manifest.getBoolean("selection_is_partial"))
        val readme = BulkExport.readEntry(archive.bytes, BulkExport.README_ENTRY)!!
        assertTrue(readme.contains("every conversation this app had stored"))
    }

    @Test
    fun aFileThatCouldNotBeReadIsRecordedAsUnreadableRatherThanEmpty() {
        val broken = item(3).copy(readError = "permission denied")
        val archive = BulkExport.buildArchive(listOf(broken), exportedAt)
        val record = JSONObject(archive.manifestJson).getJSONArray("conversations").getJSONObject(0)
        assertEquals("unknown", record.getString("completeness"))
        assertTrue(
            "an unreadable file is not an empty one",
            record.getString("completeness_reason").contains("could not be read: permission denied")
        )
        assertEquals(1, archive.unknownCount)
    }
}
