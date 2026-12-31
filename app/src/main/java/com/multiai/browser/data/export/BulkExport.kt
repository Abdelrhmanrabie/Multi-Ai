package com.multiai.browser.data.export

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** One stored conversation, as the archive takes it. Nothing here is read from a page. */
data class BulkExportItem(
    val id: Long,
    val providerId: String,
    val providerLabel: String,
    val title: String,
    val sourceUrl: String,
    val createdAtEpochMs: Long,
    val messageCount: Int,
    val codeBlockCount: Int,
    val markdown: String,
    val streamedTurnCount: Int = 0,
    /** r300: the files the app attached in this conversation, and whether it kept a record at all. */
    val attachments: AttachmentLog = AttachmentLog.NOT_RECORDED,
    /**
     * r295: why the stored file could not be read, or null when it was read. A conversation whose file
     * failed to read is exported with this fact in its record, instead of being filed as "empty".
     */
    val readError: String? = null
)

/**
 * What is known about one conversation's completeness, and why.
 *
 * r279: the point of this type is that the answer is per conversation. A batch of ten conversations does
 * not have a completeness; each one does, and one that stopped at the scroll ceiling must not be filed as
 * if it were whole.
 */
data class Completeness(val state: State, val reason: String, val kind: Kind = Kind.UNSPECIFIED) {
    enum class State { COMPLETE, PARTIAL, UNKNOWN }

    /**
     * r378: which fact a verdict rests on.
     *
     * The export reads a saved file, and a saved file can say three different things about itself: that some of its
     * pages could not be read ([PAGES]), that the capture stopped before the conversation's start ([STOPPED]), or that
     * its header claims more turns than it holds ([TURNS]). A file that says none of those is [NOT_STATED], which is
     * not the same as complete: no file says it is whole. [UNREADABLE], [EMPTY] and [NO_MESSAGES] are the reasons a
     * stored conversation has nothing usable in it. [UNSPECIFIED] is a verdict a caller built for itself, not one read
     * out of a file.
     */
    enum class Kind { PAGES, STOPPED, TURNS, END, NOT_STATED, UNREADABLE, EMPTY, NO_MESSAGES, UNSPECIFIED }

    /** The word the manifest and the snackbar use. */
    val label: String get() = state.name.lowercase()

    /** The word the manifest writes for [kind]. */
    val kindLabel: String get() = kind.name.lowercase()

    companion object {
        fun complete(reason: String, kind: Kind = Kind.UNSPECIFIED) = Completeness(State.COMPLETE, reason, kind)
        fun partial(reason: String, kind: Kind = Kind.UNSPECIFIED) = Completeness(State.PARTIAL, reason, kind)
        fun unknown(reason: String, kind: Kind = Kind.UNSPECIFIED) = Completeness(State.UNKNOWN, reason, kind)
    }
}

/** The archive, in memory, plus what the manifest says about it. */
data class BulkArchive(
    val fileName: String,
    val bytes: ByteArray,
    val manifestJson: String,
    val conversationCount: Int,
    /** r295: how many conversations existed when this archive was built. Equal to the count above when all were chosen. */
    val availableCount: Int = conversationCount,
    val selectionIsPartial: Boolean = false,
    /**
     * r378: how many conversations in this archive state that they are whole.
     *
     * r389b: no longer always 0. A file whose header carries the sentence [assess] recognises as evidence of the
     * end is complete, and counted here. A file that says nothing is still `unknown`, which is what most older files
     * will be.
     */
    val completeCount: Int,
    val partialCount: Int,
    val unknownCount: Int
) {
    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = bytes.contentHashCode()
}

/**
 * r279: many conversations out at once, in a format that still opens in a year.
 *
 * The format is deliberately boring: a zip, UTF-8, one plain Markdown file per conversation, and one
 * `manifest.json` that says what every file is, which reader produced it, whether the file says it is
 * whole (and which of the three shortfalls it reports), and its
 * SHA-256. Nothing in it depends on this app: any unzip tool opens it, any editor reads the Markdown, and a
 * later version of this app can read the manifest because the schema name and the format version are the
 * first two fields. A conversation file is byte-for-byte what the app already stored, so a bulk export
 * cannot become a second, subtly different rendering of the same chat.
 *
 * The archive layout is taken from chatgpt-exporter's multi-file export
 * (`chatgpt-exporter@84952cf52baef55e8d8d003650331edcfe1fcab2 src/utils/conversationFiles.ts`,
 * MIT), which keeps a `files/` directory beside the conversation files and records what a conversation
 * left out instead of failing the whole export. The per-conversation YAML metadata idea comes from
 * `ai-chat-exporter@24cde81ce7a8fe63ea97165bbf6d7d20b925ffce ai-chat-exporter.user.js` (MIT); here the
 * metadata lives in the manifest rather than in each file, so the Markdown stays exactly what was stored.
 */
object BulkExport {
    const val SCHEMA = "multiai.bulk_export"
    /**
     * 2 since r378: every record carries `completeness_kind`, and a file that says nothing about itself is `unknown`
     * rather than `complete`. A reader that knows only version 1 still reads the fields it knows.
     */
    const val FORMAT_VERSION = 2
    const val MANIFEST_ENTRY = "manifest.json"
    const val README_ENTRY = "README.txt"
    const val CONVERSATIONS_DIR = "conversations"

    /**
     * The verdict for one conversation, from the file the app stored.
     *
     * r378: the three facts a saved file can state about itself are kept apart, and the reason is the file's own
     * sentence wherever the file wrote one. A file that states none of them is `unknown`, not `complete`: nothing in a
     * transcript says it is whole, and a file written before the notes existed and a whole file written after them look
     * the same from the inside. The order below is the order of authority: what the read said it lost, then what the
     * capture said stopped it, then whether its own header count matches its body.
     *
     * One pass over [markdown]: the parse below is the same walk [TranscriptLibrary] uses to list a capture, so the
     * export and the library cannot disagree about how many turns a file holds or what it says it lost.
     */
    fun assess(
        messageCount: Int,
        markdown: String,
        streamedTurnCount: Int = 0,
        readError: String? = null
    ): Completeness {
        // r295: a file that could not be read is not an empty file, and the two must not be filed alike.
        if (readError != null) {
            return Completeness.unknown("the stored file could not be read: " + readError, Completeness.Kind.UNREADABLE)
        }
        if (markdown.isBlank()) {
            return Completeness.unknown("the stored transcript file is empty", Completeness.Kind.EMPTY)
        }
        val turns = maxOf(messageCount, streamedTurnCount)
        if (turns <= 0) {
            return Completeness.unknown("no messages were recorded", Completeness.Kind.NO_MESSAGES)
        }

        // r379: no sketch here. The archive reads the file for its header and its turn count, and a term sketch it
        // would throw away is a second pass over every exported conversation for nothing.
        val capture = TranscriptLibrary.parse("", markdown, withSketch = false)
        // 1. the read could not parse some of the conversation's pages (r375's note, recognised by r376's rule).
        val pages = capture?.partialNote
        if (pages != null) {
            return Completeness.partial(pages, Completeness.Kind.PAGES)
        }
        // 2. the capture stopped before the conversation's start. The writer puts that note above its first metadata
        // field, which is how it is told apart from the notes written into the body's opening (the chronological-order
        // line, the hydration summary, the integrity line) - those say nothing about whether the capture stopped.
        val stopped = TranscriptLibrary.headerNotes(markdown).firstOrNull { it.aboveFields }?.text
        // r389b: one sentence in that place is evidence the capture reached the conversation's own beginning, and a
        // file that carries it is complete on evidence rather than on silence. Every other note there is a stop.
        if (stopped != null && stopped == com.multiai.browser.scraper.PageDataLayer.GEMINI_END_NOTE) {
            return Completeness.complete(stopped, Completeness.Kind.END)
        }
        if (stopped != null) {
            return Completeness.partial(stopped, Completeness.Kind.STOPPED)
        }
        // 3. the header claims more turns than the body holds, which is what an interrupted write leaves.
        if (capture != null && capture.declaredMessageCount > capture.turns.size) {
            return Completeness.partial(
                "the header claims " + capture.declaredMessageCount + " turns and the file holds " +
                    capture.turns.size,
                Completeness.Kind.TURNS
            )
        }
        return Completeness.unknown(
            "the file carries no note naming lost pages, a stop, or a turn count, so it does not say whether it is " +
                "whole",
            Completeness.Kind.NOT_STATED
        )
    }

    /**
     * Builds the archive. Pure: no file system, no Android, no clock other than the timestamp it is given,
     * so the same input produces the same bytes and a test can read the zip back.
     */
    fun buildArchive(
        items: List<BulkExportItem>,
        exportedAtMs: Long = System.currentTimeMillis(),
        appLabel: String = "MultiAI",
        /**
         * r295: how many conversations exist in the app, when [items] is a selection rather than all of
         * them. The manifest and the README then say "N of M", so a partial archive cannot read as complete.
         */
        availableCount: Int = items.size
    ): BulkArchive {
        val exportedAt = isoTime(exportedAtMs)
        val ordered = items.sortedWith(compareBy({ it.createdAtEpochMs }, { it.id }))
        val usedNames = HashSet<String>()
        val records = JSONArray()
        val files = LinkedHashMap<String, ByteArray>()
        // r378: one verdict per conversation, computed once and reused for the record and for the counts. Before this
        // the archive assessed every conversation four times, so the file's text was walked four times for nothing.
        val verdicts = ordered.map { item ->
            assess(item.messageCount, item.markdown, item.streamedTurnCount, item.readError)
        }

        ordered.forEachIndexed { index, item ->
            val entryName = CONVERSATIONS_DIR + "/" + fileSlug(item, index + 1, usedNames)
            val bytes = item.markdown.toByteArray(Charsets.UTF_8)
            files[entryName] = bytes
            val completeness = verdicts[index]
            records.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("file", entryName)
                    put("provider", item.providerId)
                    put("provider_label", item.providerLabel)
                    put("title", item.title)
                    put("source_url", item.sourceUrl)
                    put("created_at", isoTime(item.createdAtEpochMs))
                    put("message_count", item.messageCount)
                    put("code_block_count", item.codeBlockCount)
                    put("bytes", bytes.size)
                    put("sha256", sha256(bytes))
                    put("completeness", completeness.label)
                    // r300: the manifest states the attachments and whether the app looked. The stored
                    // Markdown is not touched: the record lives beside it, not inside it.
                    put("attachments_recorded", item.attachments.recorded)
                    put(
                        "attachments",
                        JSONArray().apply {
                            for (record in item.attachments.records) {
                                put(
                                    JSONObject().apply {
                                        put("file", record.fileName)
                                        put("attached", record.attached)
                                        put("method", record.method)
                                        put("turn", record.turn)
                                        put("at", isoTime(record.atMs))
                                    }
                                )
                            }
                        }
                    )
                    put("completeness_reason", completeness.reason)
                    // r378: which fact the verdict rests on, so three different shortfalls cannot read as one.
                    put("completeness_kind", completeness.kindLabel)
                }
            )
        }

        val complete = verdicts.count { it.state == Completeness.State.COMPLETE }
        val partial = verdicts.count { it.state == Completeness.State.PARTIAL }
        val unknown = verdicts.count { it.state == Completeness.State.UNKNOWN }

        val manifest = JSONObject().apply {
            put("schema", SCHEMA)
            put("format_version", FORMAT_VERSION)
            put("exported_at", exportedAt)
            put("app", appLabel)
            put("conversation_count", ordered.size)
            // r295: chosen out of how many exist. Equal numbers mean everything was exported; anything else
            // is a partial archive, and the manifest says which it is rather than leaving the reader to work
            // it out from a count that could be the whole library.
            put("available_count", maxOf(availableCount, ordered.size))
            put("selection_is_partial", availableCount > ordered.size)
            put("complete_count", complete)
            put("partial_count", partial)
            put("unknown_count", unknown)
            put("conversations", records)
        }

        val payload = LinkedHashMap<String, ByteArray>()
        payload[MANIFEST_ENTRY] = manifest.toString(2).toByteArray(Charsets.UTF_8)
        payload[README_ENTRY] = readme(exportedAt, ordered.size, maxOf(availableCount, ordered.size))
            .toByteArray(Charsets.UTF_8)
        payload.putAll(files)

        return BulkArchive(
            fileName = "MultiAI_chats_" + fileNameStamp(exportedAtMs) + ".zip",
            bytes = zip(payload, exportedAtMs),
            manifestJson = manifest.toString(2),
            conversationCount = ordered.size,
            availableCount = maxOf(availableCount, ordered.size),
            selectionIsPartial = availableCount > ordered.size,
            completeCount = complete,
            partialCount = partial,
            unknownCount = unknown
        )
    }

    /** Reads one entry back out of an archive. Used by the test that proves the format opens later. */
    fun readEntry(archive: ByteArray, entryName: String): String? {
        java.util.zip.ZipInputStream(archive.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == entryName) {
                    return zip.readBytes().toString(Charsets.UTF_8)
                }
                zip.closeEntry()
            }
        }
        return null
    }

    /** Every entry name in an archive, in the order it was written. */
    fun entryNames(archive: ByteArray): List<String> {
        val names = mutableListOf<String>()
        java.util.zip.ZipInputStream(archive.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                names.add(entry.name)
                zip.closeEntry()
            }
        }
        return names
    }

    /**
     * `001-<slug>.md`. The number keeps the files in the order they were written even when two
     * conversations share a title, and the slug is ASCII-only because a file name is not the place to
     * discover that a zip tool mangles Arabic. The real title is in the manifest, and in the file's own
     * `# heading`.
     */
    private fun fileSlug(item: BulkExportItem, ordinal: Int, used: MutableSet<String>): String {
        val base = item.title
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(60)
            .ifBlank { item.providerId.lowercase().ifBlank { "chat" } }
        var candidate = "%03d-%s.md".format(ordinal, base)
        var suffix = 2
        while (!used.add(candidate)) {
            candidate = "%03d-%s-%d.md".format(ordinal, base, suffix)
            suffix++
        }
        return candidate
    }

    private fun zip(entries: Map<String, ByteArray>, timestampMs: Long): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, bytes) ->
                val entry = ZipEntry(name)
                entry.time = timestampMs
                zip.putNextEntry(entry)
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (byte in digest) sb.append("%02x".format(byte))
        return sb.toString()
    }

    private fun isoTime(timestampMs: Long): String =
        DateTimeFormatter.ISO_OFFSET_DATE_TIME
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(timestampMs))

    private fun fileNameStamp(timestampMs: Long): String =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(timestampMs))

    private fun readme(exportedAt: String, count: Int, available: Int): String = buildString {
        appendLine("MultiAI bulk export")
        appendLine("===================")
        appendLine()
        appendLine("Exported: $exportedAt")
        appendLine(
            if (available > count) {
                "Conversations: $count of $available stored (a selection, not the whole library)"
            } else {
                "Conversations: $count (every conversation this app had stored)"
            }
        )
        appendLine()
        appendLine("What is in here:")
        appendLine()
        appendLine("- $MANIFEST_ENTRY - one record per conversation: provider, title, source URL,")
        appendLine("  created time, message count, byte size, SHA-256 of the Markdown, whether that")
        appendLine("  conversation is partial or unknown, which fact that rests on, and the reason.")
        appendLine("- $CONVERSATIONS_DIR/ - one plain Markdown file per conversation, exactly as the app")
        appendLine("  stored it. Nothing here needs this app to read: any text editor opens a file.")
        appendLine()
        appendLine("Completeness is per conversation, never for the batch. Each record says")
        appendLine("\"partial\" or \"unknown\" and a \"completeness_kind\" naming which fact it rests")
        appendLine("on; the reason quotes the sentence the conversation's own file wrote:")
        appendLine()
        appendLine("- partial, kind pages: some of the conversation's pages could not be read. The")
        appendLine("  reason names how many of how many, in the file's words.")
        appendLine("- partial, kind stopped: the capture stopped before the conversation's start - at")
        appendLine("  its own ceiling, on its time limit, or while the page was still loading. The")
        appendLine("  reason is the note the file carries.")
        appendLine("- partial, kind turns: the file's header claims more turns than the file holds,")
        appendLine("  which is what a write that was cut off leaves. The reason gives both numbers.")
        appendLine("- unknown, kind not_stated: the file carries no note naming lost pages, a stop or")
        appendLine("  a turn count. That is not the same as complete: nothing in a saved")
        appendLine("  conversation says it is whole, so this archive does not say it either.")
        appendLine("- unknown, kinds unreadable, empty or no_messages: there was nothing usable to")
        appendLine("  export for that conversation.")
        appendLine()
        appendLine("Format version: $FORMAT_VERSION (schema \"$SCHEMA\"). A later version of this app")
        appendLine("reads the version first and refuses a format it does not know, rather than")
        appendLine("guessing. The files are UTF-8 with LF line endings.")
    }
}
