package com.multiai.browser.data.export

import org.json.JSONObject
import java.io.File

/**
 * r302: the attachment log, kept beside the conversation it belongs to.
 *
 * The log used to live only in memory, so it died with the process and a later bulk export could not tell
 * "no files were attached" from "the app did not look" - the exact distinction r300 was built to make.
 *
 * **Where it lives.** `<transcript file>.attachments.jsonl`, next to the saved Markdown, one JSON object per
 * line. No database column and no schema change: the file is the conversation's own companion, so copying a
 * folder copies the record, deleting the folder deletes it, and nothing has to migrate. The stored Markdown
 * is never touched.
 *
 * **Why a sidecar and not a header in the Markdown.** The archive promises its conversation files are
 * byte-for-byte what was stored (r279). A header would break that promise for every file the app wrote
 * before this round, and would make an attachment record indistinguishable from conversation content.
 *
 * **Writing.** Every write is read-modify-write into `<name>.tmp` and then a rename over the target, so a
 * process death mid-write leaves the previous sidecar intact rather than a half line. A rename that fails
 * falls back to writing in place, and a sidecar that cannot be written at all leaves the app working: the
 * record is lost, the capture is not. r309: both writers take a [SavedConversationRow] rather than a path, so
 * a record cannot be written for a conversation whose row does not exist.
 *
 * **Reading.** Missing file -> [AttachmentLog.NOT_RECORDED] with the reason "no attachment record was
 * written for this conversation". Unreadable or unparseable -> NOT_RECORDED with a reason that says the
 * sidecar could not be read, because an unreadable record is not an empty one. A file with lines is read
 * line by line; a bad line is counted, not fatal, the same rule the export history uses.
 *
 * **Deleting.** r308: a record goes when the conversation it belongs to goes - the row first, the sidecar
 * second, so a record is never removed while its conversation still exists. Nothing sweeps this directory,
 * so a sidecar that outlives its row is unreachable rather than harmful: every reader here is handed a path
 * from a row.
 */
object AttachmentSidecar {

    const val SUFFIX = ".attachments.jsonl"

    /** The sidecar path for a saved transcript. */
    fun pathFor(transcriptFilePath: String): String = transcriptFilePath + SUFFIX

    /**
     * Appends one record to the log of a conversation that exists. Returns false when nothing could be
     * written, which the caller may ignore.
     *
     * r309: the row is the argument, not the path, so there is no way to append to a record for a conversation
     * that was never stored.
     */
    fun append(row: SavedConversationRow, record: AttachmentRecord): Boolean = runCatching {
        val target = File(pathFor(row.transcriptFilePath))
        val existing = if (target.exists()) target.readLines(Charsets.UTF_8) else emptyList()
        val content = (existing + record.toJsonLine()).joinToString("\n") + "\n"
        writeAtomically(target, content)
        true
    }.getOrDefault(false)

    /**
     * Replaces the sidecar with [log]. Used when a conversation is saved with records already in hand.
     *
     * r309: same reason as [append] - the row is the argument.
     */
    fun write(row: SavedConversationRow, log: AttachmentLog): Boolean = runCatching {
        if (!log.recorded) return@runCatching false
        val content = log.records.joinToString("\n") { it.toJsonLine() }
            .let { if (it.isEmpty()) "" else it + "\n" }
        writeAtomically(File(pathFor(row.transcriptFilePath)), content)
        true
    }.getOrDefault(false)

    /**
     * r308: the record's other end - it goes when the conversation it describes is deleted.
     *
     * [conversationRowDeleted] is the caller's answer to "is the row this record belongs to already gone
     * from the database?", and it is a guard rather than a hint: a record whose conversation still exists
     * cannot be rebuilt, so a delete that has not happened yet must leave the file alone. That is also why
     * the row is deleted first and this is called second. The other order loses a record for a conversation
     * that is still there when the row delete fails; this order loses nothing, because a failed row delete
     * leaves both, and a failed delete here leaves an orphan, which nothing reads - every reader passes a
     * path that came from a row, and nothing in the app lists this directory.
     *
     * Returns true when a sidecar was removed. A conversation that never had a record, or one whose record
     * is already gone, is false rather than an error. A blank path is refused, because the suffix alone
     * would name a file in the working directory. The conversation's Markdown is never touched.
     */
    fun delete(transcriptFilePath: String, conversationRowDeleted: Boolean): Boolean {
        if (!conversationRowDeleted || transcriptFilePath.isBlank()) return false
        return runCatching {
            val target = File(pathFor(transcriptFilePath))
            // A half-written sidecar is the same record, so it goes with it.
            File(target.parentFile, target.name + ".tmp").delete()
            target.exists() && target.delete()
        }.getOrDefault(false)
    }

    /**
     * What a later reader - the bulk export, most of all - can know without a WebView.
     *
     * A missing sidecar and an unreadable one are both NOT_RECORDED, and both carry a reason so a reader can
     * tell them apart. Neither is ever turned into an empty record, which would claim the app looked.
     */
    fun read(transcriptFilePath: String): AttachmentLog {
        if (transcriptFilePath.isBlank()) {
            return AttachmentLog(emptyList(), recorded = false, reason = "no transcript file was named")
        }
        val target = File(pathFor(transcriptFilePath))
        if (!target.exists()) {
            return AttachmentLog(
                emptyList(),
                recorded = false,
                reason = "no attachment record was written for this conversation"
            )
        }
        val text = runCatching { target.readText(Charsets.UTF_8) }.getOrElse { error ->
            return AttachmentLog(
                emptyList(),
                recorded = false,
                reason = "the attachment record could not be read: " +
                    (error.localizedMessage ?: "unknown error")
            )
        }
        val records = mutableListOf<AttachmentRecord>()
        var unreadableLines = 0
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val record = AttachmentRecord.fromJsonLine(trimmed)
            if (record == null) {
                unreadableLines++
            } else {
                records.add(record)
            }
        }
        if (records.isEmpty() && unreadableLines > 0) {
            return AttachmentLog(
                emptyList(),
                recorded = false,
                reason = "the attachment record could not be read: $unreadableLines line(s) were not records"
            )
        }
        return AttachmentLog(
            records,
            recorded = true,
            reason = if (unreadableLines > 0) "$unreadableLines line(s) could not be read" else null
        )
    }

    /**
     * r306: the log for a conversation built out of others - the merge path.
     *
     * Every record is kept and every turn number is dropped to 0, because a merge renumbers the turns and a
     * record pointing at turn 3 of one file would point at the wrong turn in the merged one. An untied record
     * is still listed: the document prints it in its `## Attachments` section, which is exactly where a
     * record without a turn belongs.
     *
     * [recorded] is true when **any** source was read, so merging two conversations where only one had a log
     * does not turn the merged file into "not recorded". When a source could not be read, its reason is kept
     * in the merged log's reason rather than swallowed.
     */
    fun merge(paths: List<String>): AttachmentLog {
        if (paths.isEmpty()) return AttachmentLog.NOT_RECORDED
        val records = mutableListOf<AttachmentRecord>()
        val reasons = mutableListOf<String>()
        var anyRecorded = false
        for (path in paths) {
            val log = read(path)
            if (log.recorded) anyRecorded = true
            records.addAll(log.records.map { it.copy(turn = 0) })
            log.reason?.takeIf { !log.recorded }?.let { reasons.add(it) }
        }
        if (!anyRecorded && records.isEmpty()) {
            return AttachmentLog(
                emptyList(),
                recorded = false,
                reason = reasons.firstOrNull() ?: "no attachment record was written for this conversation"
            )
        }
        return AttachmentLog(records, recorded = true, reason = reasons.firstOrNull())
    }

    private fun writeAtomically(target: File, content: String) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, target.name + ".tmp")
        temp.writeText(content, Charsets.UTF_8)
        if (!temp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            temp.delete()
        }
    }
}
