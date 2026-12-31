package com.multiai.browser.data.export

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * r287: what left the app, when, where it went, and what state it was in.
 *
 * Two rules hold this file together, and both are about not lying later:
 *
 * 1. **"Saved" is a statement about the write, not about the file.** The app writes through the system
 *    picker for some paths and cannot see the destination afterwards. So a record says what was written,
 *    how many bytes, and where the app handed it - and [ExportState.WRITTEN] means the write returned,
 *    nothing more. There is no "exists" state, because this app cannot know that.
 * 2. **The record outlives the app's own storage.** The log is written to a file inside the app *and*
 *    mirrored to the public Downloads folder, so clearing the app's data does not erase the history of
 *    what was exported before it was cleared. The mirror is a full rewrite of the known records, which is
 *    why it can be rebuilt after a clear from the app's own file alone.
 *
 * The format is JSON Lines, one object per line, UTF-8: a line that fails to parse is skipped and counted
 * rather than aborting the read, so one bad line cannot hide every record after it.
 */
/**
 * r293: what a compaction folded away.
 *
 * A cap that quietly deleted old lines would make the history lie about how much was exported, so the
 * oldest records are folded into one line at the top of the file that keeps their count, the date range
 * they covered and the cap that folded them. The individual lines are gone; the fact of them is not.
 */
data class FoldedSummary(
    val records: Int,
    val oldestMs: Long,
    val newestMs: Long,
    /** The record cap in force when the fold happened, so the file says why it folded. */
    val cap: Int = 0
)

enum class ExportKind { TRANSCRIPT, DOCUMENT, ARCHIVE, IMAGE, OTHER }

/** Where the app handed the file. [PICKER] means the user chose the destination and the app cannot see it. */
enum class ExportDestination { INTERNAL, DOWNLOADS, PICKER }

/** [WRITTEN] means the write returned. Nothing here claims the file still exists. */
enum class ExportState { WRITTEN, FAILED }

data class ExportRecord(
    val atMs: Long,
    val kind: ExportKind,
    val fileName: String,
    val bytes: Int,
    val destination: ExportDestination,
    val state: ExportState,
    /** The provider or context the file came from, when the caller knew it. */
    val label: String = "",
    /** One line the reader needs, e.g. "the destination is chosen in the system picker". */
    val note: String = ""
) {
    fun toJsonLine(): String = JSONObject().apply {
        put("at", atMs)
        put("kind", kind.name.lowercase())
        put("file", fileName)
        put("bytes", bytes)
        put("destination", destination.name.lowercase())
        put("state", state.name.lowercase())
        if (label.isNotBlank()) put("label", label)
        if (note.isNotBlank()) put("note", note)
    }.toString()
}

object ExportHistoryLog {

    /** The kind a file name implies. Unknown extensions are [ExportKind.OTHER], never guessed. */
    fun kindOf(fileName: String): ExportKind {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".zip") -> ExportKind.ARCHIVE
            lower.endsWith(".png") -> ExportKind.IMAGE
            lower.endsWith(".md") -> if (lower.startsWith("broadcast_")) ExportKind.DOCUMENT else ExportKind.TRANSCRIPT
            else -> ExportKind.OTHER
        }
    }

    /**
     * r293: the cap on records the internal log keeps.
     *
     * 2000 records is roughly 200 days at ten exports a day, and roughly 400 KB on disk (a line runs
     * 150-250 bytes), which is a file this app can read and rewrite in one pass on a phone. The cap counts
     * records rather than bytes because the record is the unit that matters: a byte cap would fold a
     * thousand short records while keeping ten enormous ones.
     */
    const val MAX_RECORDS = 2000

    /**
     * r293: how far past the cap the file may grow before it is rewritten. Without the slack every export
     * at the boundary would rewrite the whole file; with it a daily exporter rewrites about once a month.
     */
    const val COMPACT_SLACK = 200

    /** Reads the log. Bad lines are counted, not fatal, and never silently dropped from the count. */
    fun parse(text: String): ParsedHistory {
        val records = mutableListOf<ExportRecord>()
        var skipped = 0
        var folded: FoldedSummary? = null
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val obj = runCatching { JSONObject(trimmed) }.getOrNull()
            if (obj == null) {
                skipped++
                continue
            }
            if (obj.has("folded")) {
                val foldedObj = obj.optJSONObject("folded")
                if (foldedObj != null) {
                    folded = mergeFolded(
                        folded,
                        FoldedSummary(
                            records = foldedObj.optInt("records", 0),
                            oldestMs = foldedObj.optLong("oldest", 0L),
                            newestMs = foldedObj.optLong("newest", 0L),
                            cap = foldedObj.optInt("cap", MAX_RECORDS)
                        )
                    )
                }
                continue
            }
            val fileName = obj.optString("file")
            if (fileName.isBlank()) {
                skipped++
                continue
            }
            records.add(
                ExportRecord(
                    atMs = obj.optLong("at", 0L),
                    kind = runCatching { ExportKind.valueOf(obj.optString("kind").uppercase()) }
                        .getOrDefault(kindOf(fileName)),
                    fileName = fileName,
                    bytes = obj.optInt("bytes", 0),
                    destination = runCatching { ExportDestination.valueOf(obj.optString("destination").uppercase()) }
                        .getOrDefault(ExportDestination.INTERNAL),
                    state = runCatching { ExportState.valueOf(obj.optString("state").uppercase()) }
                        .getOrDefault(ExportState.WRITTEN),
                    label = obj.optString("label"),
                    note = obj.optString("note")
                )
            )
        }
        return ParsedHistory(records, skipped, folded)
    }

    /**
     * r293: the line that carries what a compaction folded away. It is a line in the same file, so whoever
     * reads the history sees the fold without having to know this code exists.
     */
    fun foldedLine(folded: FoldedSummary): String = JSONObject().apply {
        put(
            "folded",
            JSONObject().apply {
                put("records", folded.records)
                put("oldest", folded.oldestMs)
                put("newest", folded.newestMs)
                put("cap", folded.cap)
            }
        )
        put(
            "note",
            "older records folded into this line by the cap of " + folded.cap +
                " records; their count and the date range they covered are kept here, their lines are not"
        )
    }.toString()

    /**
     * r293: folds everything past the newest [cap] records into one line, and returns the new file content,
     * or null when there is nothing to fold. The newest records are kept verbatim; the older ones become
     * [FoldedSummary] numbers. Nothing is dropped without the file saying so.
     */
    fun compact(text: String, cap: Int = MAX_RECORDS): String? {
        val parsed = parse(text)
        if (parsed.records.size <= cap) return null
        val keep = parsed.records.takeLast(cap)
        val foldedAway = parsed.records.dropLast(cap)
        if (foldedAway.isEmpty()) return null
        val folded = mergeFolded(
            parsed.folded,
            FoldedSummary(
                records = foldedAway.size,
                oldestMs = foldedAway.first().atMs,
                newestMs = foldedAway.last().atMs,
                cap = cap
            )
        )
        return buildString {
            append(foldedLine(folded))
            append('\n')
            for (record in keep) {
                append(record.toJsonLine())
                append('\n')
            }
        }
    }

    /**
     * r293: a file handed to the system picker.
     *
     * The destination is the user's choice inside the system dialog, so the app cannot name it; what it can
     * state is that the file left through the picker, how many bytes, and whether the picker's own callback
     * said the write returned. [state] is that callback's answer, never a guess made before it arrived.
     */
    fun pickerRecord(
        fileName: String,
        bytes: Int,
        label: String,
        atMs: Long,
        state: ExportState = ExportState.WRITTEN
    ): ExportRecord = ExportRecord(
        atMs = atMs,
        kind = kindOf(fileName),
        fileName = fileName,
        bytes = bytes,
        destination = ExportDestination.PICKER,
        state = state,
        label = label,
        note = if (state == ExportState.FAILED) {
            "the system picker reported the write failed; nothing was saved"
        } else {
            "handed to the system picker; the destination is the user's choice and the app cannot see it afterwards"
        }
    )

    private fun mergeFolded(existing: FoldedSummary?, next: FoldedSummary): FoldedSummary =
        if (existing == null) {
            next
        } else {
            FoldedSummary(
                records = existing.records + next.records,
                oldestMs = minOf(existing.oldestMs, next.oldestMs),
                newestMs = maxOf(existing.newestMs, next.newestMs),
                cap = maxOf(existing.cap, next.cap)
            )
        }

    private fun day(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))

    /**
     * The line a person reads: how many exports, of what, and where. It never says a file exists - it says
     * how many writes were recorded and how many of those were handed to the picker.
     */
    fun summarize(parsed: ParsedHistory): String {
        if (parsed.records.isEmpty()) {
            return if (parsed.skipped > 0) {
                "No export was recorded. ${parsed.skipped} line(s) in the history could not be read."
            } else {
                "No export has been recorded yet."
            }
        }
        val byKind = parsed.records.groupingBy { it.kind }.eachCount()
            .entries.sortedBy { it.key.name }
            .joinToString(", ") { (kind, count) -> "$count ${kind.name.lowercase()}" }
        val picker = parsed.records.count { it.destination == ExportDestination.PICKER }
        val failed = parsed.records.count { it.state == ExportState.FAILED }
        val newest = parsed.records.maxByOrNull { it.atMs }
        return buildString {
            append(parsed.records.size)
            append(" export(s) recorded: ")
            append(byKind)
            append(".")
            if (failed > 0) append(" $failed failed.")
            if (picker > 0) {
                append(" $picker went through the system picker, so the app cannot see where they are.")
            }
            if (newest != null) append(" Newest: ${newest.fileName}.")
            val folded = parsed.folded
            if (folded != null && folded.records > 0) {
                append(
                    " ${folded.records} older export(s) from ${day(folded.oldestMs)} to ${day(folded.newestMs)} " +
                        "are folded into one line at the top of the file, which keeps the newest ${folded.cap}."
                )
            }
            if (parsed.skipped > 0) append(" ${parsed.skipped} line(s) could not be read.")
        }
    }

    data class ParsedHistory(
        val records: List<ExportRecord>,
        val skipped: Int,
        /** r293: what a compaction folded away, or null when the file has never been folded. */
        val folded: FoldedSummary? = null
    )
}
