package com.multiai.browser.data.export

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ExportResult(
    val fileName: String,
    val internalFilePath: String,
    val publicDownloadUri: String?,
    /**
     * r390: which public folder the copy went to, in the words a person reads, or null when there is no public copy.
     *
     * It exists because the two public paths are not the same folder: a transcript is published to
     * `Documents/MultiAI` (r229) and a binary download to `Downloads`, so a message that says "to Downloads" for
     * both was wrong for every transcript it described. A caller may now name the destination it actually got.
     */
    val publicLocation: String? = null
)

/**
 * Exports extracted Markdown transcripts (`chat_transcript_[timestamp].md`) and compressed
 * handoff briefs (`handoff_brief_[timestamp].txt`) to both app internal storage and the
 * public Downloads folder using [MediaStore] on Android 10+ (API 29+).
 */
class TranscriptExporter(private val appContext: Context) {

    fun buildTimestampString(timestampMs: Long = System.currentTimeMillis()): String {
        val formatter = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
        return formatter.format(Date(timestampMs))
    }

    fun buildTimestampFileName(timestampMs: Long = System.currentTimeMillis()): String {
        return "chat_transcript_${buildTimestampString(timestampMs)}.md"
    }

    fun buildChatMarkdownFileName(
        providerName: String,
        timestampMs: Long = System.currentTimeMillis()
    ): String {
        val safeProvider = providerName
            .replace(Regex("[^A-Za-z0-9]+"), "_")
            .trim('_')
            .ifBlank { "AI" }
        return "Chat_${safeProvider}_${buildTimestampString(timestampMs)}.md"
    }

    /**
     * r346: the same name as the Markdown export, with the other extension, so a person who exports the same
     * conversation twice finds the two files beside each other.
     */
    fun buildChatPdfFileName(
        providerName: String,
        timestampMs: Long = System.currentTimeMillis()
    ): String {
        val safeProvider = providerName
            .replace(Regex("[^A-Za-z0-9]+"), "_")
            .trim('_')
            .ifBlank { "AI" }
        return "Chat_${safeProvider}_${buildTimestampString(timestampMs)}.pdf"
    }

    /**
     * r347: one name per image, numbered with its part and the total, so a person who exports a long
     * conversation gets `..._1of3.png` and knows two more are coming.
     */
    fun buildChatImageFileNames(
        providerName: String,
        timestampMs: Long,
        count: Int
    ): List<String> {
        val safeProvider = providerName
            .replace(Regex("[^A-Za-z0-9]+"), "_")
            .trim('_')
            .ifBlank { "AI" }
        val stamp = buildTimestampString(timestampMs)
        val total = if (count < 1) 1 else count
        return (1..total).map { part -> "Chat_${safeProvider}_${stamp}_${part}of${total}.png" }
    }

    fun buildHandoffFileName(timestampMs: Long = System.currentTimeMillis()): String {
        return "handoff_brief_${buildTimestampString(timestampMs)}.txt"
    }

    /**
     * Writes the transcript to app-private storage, and to the public Downloads folder only when
     * [publishToDownloads] is true. Extraction happens on its own; leaving a copy of every
     * conversation in shared storage is not a side effect it should have.
     */
    fun exportMarkdown(
        markdownContent: String,
        timestampMs: Long = System.currentTimeMillis(),
        publishToDownloads: Boolean = false,
        /**
         * r287: every export writes itself into the history unless the writer is the history itself. The
         * default keeps every existing call site unchanged and still recorded.
         */
        recordHistory: Boolean = true
    ): ExportResult {
        val fileName = buildTimestampFileName(timestampMs)
        return exportFile(
            subDir = "transcripts",
            fileName = fileName,
            mimeType = "text/markdown",
            content = markdownContent,
            publishToDownloads = publishToDownloads
        )
    }

    fun exportHandoffBrief(
        handoffBriefContent: String,
        modeLabel: String? = null,
        timestampMs: Long = System.currentTimeMillis(),
        publishToDownloads: Boolean = false
    ): ExportResult {
        val fileName = buildHandoffFileName(timestampMs)
        return exportFile(
            subDir = "handoffs",
            fileName = fileName,
            mimeType = "text/plain",
            content = withProvenance(handoffBriefContent, modeLabel, timestampMs),
            publishToDownloads = publishToDownloads
        )
    }

    /**
     * The brief plus one line saying what produced it and when (r165).
     *
     * A handoff file outlives the snackbar that announced it: tomorrow the question "which provider wrote this"
     * has no answer anywhere, because the file carried only the five sections. The line goes at the end, after a
     * rule, so the brief itself still starts with the section the format requires and pasting the top of the file
     * into a model is unchanged.
     */

    fun writeTemporaryTranscriptFile(
        fileName: String = "handoff_source_transcript.md",
        content: String
    ): File {
        val safeName = fileName
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifBlank { "handoff_source_transcript.md" }
        val internalDir = File(appContext.filesDir, "transcripts").apply { mkdirs() }
        val tempFile = File(internalDir, safeName)
        // r372: the handoff source transcript is written the same way, for the same reason.
        if (!AtomicFileWrite.write(tempFile, content)) {
            tempFile.writeText(content, Charsets.UTF_8)
        }
        return tempFile
    }

    fun exportBinaryDownload(
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        publishToDownloads: Boolean = true,
        recordHistory: Boolean = true
    ): ExportResult {
        val internalDir = File(appContext.filesDir, "downloads").apply { mkdirs() }
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "download.bin" }
        val internalFile = File(internalDir, safeName)
        internalFile.writeBytes(bytes)

        val publicUri = if (publishToDownloads) {
            writeBytesToPublicDownloads(safeName, mimeType.ifBlank { "application/octet-stream" }, bytes)
        } else {
            null
        }

        val result = ExportResult(
            fileName = safeName,
            internalFilePath = internalFile.absolutePath,
            publicDownloadUri = publicUri,
            publicLocation = if (publicUri != null) DOWNLOADS_LOCATION else null
        )
        if (recordHistory) recordExport(result, bytes.size)
        return result
    }

    /**
     * r287: one line in the export history. Written after the write returned, which is all this can know:
     * "saved" here means the write happened, never that the file is still there.
     */
    private fun recordExport(result: ExportResult, bytes: Int) {
        runCatching {
            ExportHistoryStore(appContext).record(
                ExportRecord(
                    atMs = System.currentTimeMillis(),
                    kind = ExportHistoryLog.kindOf(result.fileName),
                    fileName = result.fileName,
                    bytes = bytes,
                    // r390: [ExportDestination.DOWNLOADS] means "a public folder" here, not the Downloads folder: a
                    // transcript is published to Documents/MultiAI (r229). The name is kept because it is the value
                    // stored in the history's own JSON, and the note now says where the file actually went.
                    destination = if (result.publicLocation != null) {
                        ExportDestination.DOWNLOADS
                    } else {
                        ExportDestination.INTERNAL
                    },
                    state = ExportState.WRITTEN,
                    note = if (result.publicLocation != null) {
                        "written to " + result.publicLocation + "; the app keeps a copy in its own storage"
                    } else {
                        "written inside the app only"
                    }
                )
            )
        }
    }

    private fun exportFile(
        subDir: String,
        fileName: String,
        mimeType: String,
        content: String,
        publishToDownloads: Boolean = false,
        recordHistory: Boolean = true
    ): ExportResult {
        val internalDir = File(appContext.filesDir, subDir).apply { mkdirs() }
        val internalFile = File(internalDir, fileName)
        // r372: a transcript is written header-first, so a write that is cut off leaves a file that claims more turns
        // than it holds. Write beside the target and rename, so the target is either the old file or the whole new one.
        if (!AtomicFileWrite.write(internalFile, content)) {
            // The temporary copy could not be written at all (no space to even hold a second copy). Fall back to the
            // direct write rather than failing an export that used to succeed.
            internalFile.writeText(content, Charsets.UTF_8)
        }

        val publicUri = if (publishToDownloads) {
            writeTextToPublicDocuments(fileName, mimeType, content.toByteArray(Charsets.UTF_8))
        } else {
            null
        }

        val result = ExportResult(
            fileName = fileName,
            internalFilePath = internalFile.absolutePath,
            publicDownloadUri = publicUri,
            publicLocation = if (publicUri != null) DOCUMENTS_LOCATION else null
        )
        if (recordHistory) recordExport(result, content.toByteArray(Charsets.UTF_8).size)
        return result
    }

    /**
     * r229: transcripts land in Documents/MultiAI, not Downloads.
     *
     * Downloads is a junk drawer on a phone; Documents is where a person looks for a file they made. On API 29+
     * this is a MediaStore insert with a RELATIVE_PATH, so no permission is asked for and nothing is exposed
     * beyond this app's own folder. Below 29 the platform has no scoped storage, so the folder is written
     * directly and the caller must hold WRITE_EXTERNAL_STORAGE.
     */
    private fun writeTextToPublicDocuments(
        fileName: String,
        mimeType: String,
        bytes: ByteArray
    ): String? {
        val relativeDir = Environment.DIRECTORY_DOCUMENTS + "/" + DOCUMENTS_FOLDER
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values) ?: return null
            try {
                val stream = resolver.openOutputStream(uri)
                    ?: error("Unable to open MediaStore output stream")
                stream.use { out -> out.write(bytes) }
                val published = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, published, null, null)
                return uri.toString()
            } catch (_: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                return null
            }
        }
        return runCatching {
            @Suppress("DEPRECATION")
            val documentsDir = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOCUMENTS
            ).apply { mkdirs() }
            val appDir = File(documentsDir, DOCUMENTS_FOLDER).apply { mkdirs() }
            val outFile = File(appDir, fileName)
            outFile.writeBytes(bytes)
            outFile.toURI().toString()
        }.getOrNull()
    }

    private fun writeBytesToPublicDownloads(
        fileName: String,
        mimeType: String,
        bytes: ByteArray
    ): String? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }

            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return null

            try {
                val stream = resolver.openOutputStream(uri)
                    ?: error("Unable to open MediaStore output stream")
                stream.use { out ->
                    out.write(bytes)
                }
                val published = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(uri, published, null, null)
                uri.toString()
            } catch (_: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                null
            }
        } else {
            runCatching {
                @Suppress("DEPRECATION")
                val downloadsDir = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS
                ).apply { mkdirs() }
                val outFile = File(downloadsDir, fileName)
                outFile.writeBytes(bytes)
                outFile.toURI().toString()
            }.getOrNull()
        }
    }

    companion object {
        /** r229: the folder transcripts are published into, under Documents. */
        const val DOCUMENTS_FOLDER = "MultiAI"

        /** r390: the two public destinations, named the way a person finds them. */
        const val DOCUMENTS_LOCATION = "Documents/" + DOCUMENTS_FOLDER
        const val DOWNLOADS_LOCATION = "Downloads"

        /** The timestamp format both the file name and the provenance line use. */
        fun timestampString(timestampMs: Long = System.currentTimeMillis()): String =
            SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(timestampMs))

        /**
         * The brief plus one line saying what produced it and when (r165).
         *
         * A handoff file outlives the snackbar that announced it: tomorrow the question "which provider wrote
         * this" has no answer anywhere, because the file carried only the five sections. The line goes at the end,
         * after a rule, so the brief itself still starts with the section the format requires and pasting the top
         * of the file into a model is unchanged.
         */
        fun withProvenance(
            handoffBriefContent: String,
            modeLabel: String?,
            timestampMs: Long = System.currentTimeMillis()
        ): String {
            val label = modeLabel?.trim().orEmpty().ifBlank { "unknown mode" }
            val footer = "---\nGenerated by Multi-AI Browser · " + label + " · " + timestampString(timestampMs)
            val body = handoffBriefContent.trimEnd()
            return body + "\n\n" + footer + "\n"
        }
    }
}
