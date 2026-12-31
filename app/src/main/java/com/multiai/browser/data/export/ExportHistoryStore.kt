package com.multiai.browser.data.export

import android.content.Context
import java.io.File

/**
 * r287: the record of what left the app, kept in two places.
 *
 * Inside the app: `filesDir/export_history.jsonl`, append-only, one line per export. That copy is what the
 * app reads back, and it is lost when the app's data is cleared.
 *
 * Outside the app: the same lines are written to the public Downloads folder on demand
 * (`MultiAI_export_history.jsonl`), so the record of what was exported survives the app being cleared. The
 * mirror is a full rewrite, never an append: an append to a file the app cannot read back would fork the
 * history into two copies that disagree.
 */
class ExportHistoryStore(private val appContext: Context) {

    fun record(record: ExportRecord) {
        synchronized(this) {
            runCatching {
                val file = internalFile()
                file.parentFile?.mkdirs()
                file.appendText(record.toJsonLine() + "\n", Charsets.UTF_8)
                compactIfOversized(file)
            }
        }
    }

    /**
     * r293: the log is append-only between compactions and capped at [ExportHistoryLog.MAX_RECORDS].
     *
     * The rewrite happens only once the file has grown [ExportHistoryLog.COMPACT_SLACK] lines past the cap,
     * so the common case is a plain append. The folded content goes to a temp file first and is renamed
     * over the log, so a process death mid-rewrite leaves the old log intact rather than a half file. The
     * fold itself is [ExportHistoryLog.compact], which keeps the newest records verbatim and leaves one
     * line at the top saying how many older ones it folded and over what dates.
     */
    private fun compactIfOversized(file: File) {
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return
        val lineCount = text.count { it == '\n' }
        if (lineCount <= ExportHistoryLog.MAX_RECORDS + ExportHistoryLog.COMPACT_SLACK) return
        val compacted = ExportHistoryLog.compact(text) ?: return
        val temp = File(file.parentFile, "$FILE_NAME.tmp")
        temp.writeText(compacted, Charsets.UTF_8)
        if (!temp.renameTo(file)) {
            file.writeText(compacted, Charsets.UTF_8)
            temp.delete()
        }
    }

    /** Everything the app has recorded, plus how many lines could not be read. */
    fun read(): ExportHistoryLog.ParsedHistory = synchronized(this) {
        val text = runCatching { internalFile().readText(Charsets.UTF_8) }.getOrDefault("")
        ExportHistoryLog.parse(text)
    }

    /** The exact bytes the public mirror is written from. */
    fun mirrorContent(): ByteArray = synchronized(this) {
        val text = runCatching { internalFile().readText(Charsets.UTF_8) }.getOrDefault("")
        text.toByteArray(Charsets.UTF_8)
    }

    private fun internalFile(): File = File(appContext.filesDir, FILE_NAME)

    companion object {
        const val FILE_NAME = "export_history.jsonl"
        const val MIRROR_FILE_NAME = "MultiAI_export_history.jsonl"
    }
}
