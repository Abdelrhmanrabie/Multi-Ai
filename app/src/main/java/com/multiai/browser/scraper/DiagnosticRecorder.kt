package com.multiai.browser.scraper

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

/**
 * Diagnostic logger for transcript extraction debugging.
 * Off by default. When enabled, logs all extraction operations with timestamps
 * to Downloads folder via MediaStore.
 * 
 * Uses lock-free structures (ConcurrentLinkedQueue + AtomicInteger) to prevent
 * reentrant mutex deadlock when log() is called from within stopRecording().
 */
object DiagnosticRecorder {
    
    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()
    
    private val logBuffer = ConcurrentLinkedQueue<String>()
    private val logBufferSize = AtomicInteger(0)
    private const val MAX_LOG_ENTRIES = 2000

    /**
     * Entries that fell off the front of the buffer. The cap has always been silent (r153): the text log
     * simply began mid-session, so a reader could not tell a short session from a truncated one — the same
     * defect r141 fixed for the `.har`, in the other artifact.
     */
    private val droppedEntries = AtomicInteger(0)
    private var sessionStartTime: Long = 0
    private var currentSessionFile: String? = null
    
    private val timestampFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private val fileTimestampFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
    
    suspend fun startRecording() {
        if (_isRecording.value) return
        _isRecording.value = true
        sessionStartTime = System.currentTimeMillis()
        logBuffer.clear()
        logBufferSize.set(0)
        droppedEntries.set(0)
        // r150: the HTTP buffer is cleared with the text buffer, because the two are written as one
        // artifact. `HarRecorder` is a process-lifetime singleton and nothing called `clear()`, so a
        // recording that started at 14:00 wrote a `.har` holding every call since the app launched — and
        // the `.txt` beside it said "Saved next to this file as X.har" as if the two described one session.
        // The drop count was cumulative for the same reason, so the truncation note described the process
        // rather than the recording.
        HarRecorder.clear()
        currentSessionFile = "diagnostic_${fileTimestampFormat.format(Date(sessionStartTime))}.txt"
        log("SESSION_START", "Diagnostic recording started")
    }
    
    suspend fun stopRecording(): String? {
        if (!_isRecording.value) return null
        log("SESSION_END", "Diagnostic recording stopped")
        _isRecording.value = false
        return currentSessionFile
    }
    
    suspend fun log(tag: String, message: String, throwable: Throwable? = null) {
        if (!_isRecording.value) return
        appendEntry(tag, message, throwable)
    }

    /**
     * Cheap check for call sites that would otherwise allocate a coroutine and a dispatch to log
     * nothing. Recording is off by default, so this is the common path.
     */
    fun isEnabled(): Boolean = _isRecording.value

    /**
     * Records a line without suspending. The uncaught-exception handler cannot wait for a coroutine
     * to be scheduled, so it uses this and then [flushSyncToInternalFile].
     */
    fun logSync(tag: String, message: String, throwable: Throwable? = null) {
        if (!_isRecording.value) return
        appendEntry(tag, message, throwable)
    }

    /**
     * Writes the buffer to app-private storage right now. Safe to call from a crash handler; a
     * failed flush must never mask the original crash, hence the swallowed result.
     */
    fun flushSyncToInternalFile(context: Context) {
        if (!_isRecording.value) return
        runCatching {
            val dir = File(context.filesDir, "diagnostics").apply { mkdirs() }
            val name = currentSessionFile ?: "diagnostic_crash.txt"
            File(dir, name).writeText(logBuffer.joinToString(""), Charsets.UTF_8)
        }
    }

    /**
     * Keeps the host, drops the path and query. Provider URLs carry conversation ids, and this log
     * is designed to be shared out of the app, so the path is the part that must not travel.
     *
     * The rule lives in [UrlRedaction] because the `.har` this class writes beside the log needs the
     * same one: r137 found it writing the full URL, query string included, while the text log beside
     * it stripped both. One rule, two artifacts.
     */
    private fun redactUrls(text: String): String = UrlRedaction.redactAll(text)

    private fun appendEntry(tag: String, message: String, throwable: Throwable?) {
        // Enforce cap: drop oldest entries when buffer exceeds MAX_LOG_ENTRIES
        while (logBufferSize.get() >= MAX_LOG_ENTRIES) {
            logBuffer.poll()
            logBufferSize.decrementAndGet()
            droppedEntries.incrementAndGet()
        }

        // SimpleDateFormat is not thread safe and the crash handler runs on another thread.
        val timestamp = synchronized(timestampFormat) { timestampFormat.format(Date()) }
        val elapsed = System.currentTimeMillis() - sessionStartTime
        val threadName = Thread.currentThread().name

        val safeMessage = redactUrls(message)

        val logEntry = buildString {
            append("[$timestamp] [+${elapsed}ms] [$threadName] [$tag]\n")
            append("  $safeMessage\n")

            if (throwable != null) {
                append("  Exception: ${throwable.javaClass.simpleName}: ${throwable.message}\n")
                val stackTrace = throwable.stackTraceToString()
                    .lines()
                    .take(10)
                    .joinToString("\n") { "    $it" }
                append("$stackTrace\n")
            }
            append("\n")
        }

        logBuffer.add(logEntry)
        logBufferSize.incrementAndGet()
    }
    
    suspend fun logFunctionEntry(functionName: String, params: Map<String, Any?> = emptyMap()) {
        if (!_isRecording.value) return
        
        val paramsStr = params.entries.joinToString(", ") { (k, v) -> 
            "$k=${v?.toString()?.take(100) ?: "null"}" 
        }
        log("FUNCTION_ENTRY", "$functionName($paramsStr)")
    }
    
    suspend fun logFunctionExit(functionName: String, result: Any? = null) {
        if (!_isRecording.value) return
        
        val resultStr = when (result) {
            null -> "null"
            is String -> result.take(100)
            else -> result.toString().take(100)
        }
        log("FUNCTION_EXIT", "$functionName -> $resultStr")
    }
    
    suspend fun logJsEval(tabId: String, scriptPreview: String, result: String?) {
        if (!_isRecording.value) return
        
        val preview = scriptPreview.take(200).replace("\n", " ")
        val resultPreview = result?.take(200) ?: "null"
        log("JS_EVAL", "tabId=$tabId, script=$preview..., result=$resultPreview")
    }
    
    suspend fun logProviderState(providerId: String, url: String, cookieCount: Int) {
        if (!_isRecording.value) return
        log("PROVIDER_STATE", "providerId=$providerId, url=$url, cookies=$cookieCount")
    }
    
    suspend fun logDomState(selectorCounts: Map<String, Int>) {
        if (!_isRecording.value) return
        
        val countsStr = selectorCounts.entries.joinToString(", ") { (selector, count) ->
            "$selector:$count"
        }
        log("DOM_STATE", "Selector counts: $countsStr")
    }
    
    suspend fun logScrollStep(step: Int, scrollTop: Int, turnCount: Int) {
        if (!_isRecording.value) return
        log("SCROLL_STEP", "step=$step, scrollTop=$scrollTop, turns=$turnCount")
    }
    
    suspend fun logChunk(sessionId: String, chunkIndex: Int, chunkSize: Int) {
        if (!_isRecording.value) return
        log("CHUNK_RECEIVED", "sessionId=$sessionId, chunk=$chunkIndex, size=$chunkSize bytes")
    }
    
    suspend fun logJsonParse(source: String, success: Boolean, messageCount: Int = 0) {
        if (!_isRecording.value) return
        log("JSON_PARSE", "source=$source, success=$success, messages=$messageCount")
    }
    
    suspend fun updateTurnCount(turnCount: Int) {
        if (!_isRecording.value) return
        log("TURN_COUNT_UPDATE", "turns=$turnCount")
    }
    
    suspend fun getCurrentLog(): String {
        return logBuffer.joinToString("")
    }
    
    suspend fun saveToDownloads(context: Context): SaveResult {
        return withContext(Dispatchers.IO) {
            try {
                val fileName = currentSessionFile ?: "diagnostic_${fileTimestampFormat.format(Date())}.txt"
                val harFileName = fileName.substringBeforeLast('.') + ".har"

                // The HAR is exported and written BEFORE the text log is composed, so the .txt can say what
                // actually happened to it. It used to be written afterwards while the .txt already claimed
                // "Saved next to this file as X.har" — a claim that survived a failed write. Exporting once
                // also matters: the two calls this replaces could describe two different snapshots.
                //
                // r148: that argument applies to the *read* too. This took three reads of a live buffer —
                // `export()` (which snapshots internally), `snapshot()` for the emptiness test, and
                // `droppedCount()` for the note — so the body, the test and the note could each describe a
                // different moment. One snapshot now feeds all three.
                val (samples, dropped) = HarRecorder.snapshotWithDropped()
                val har = if (samples.isEmpty()) null else HarExport.from(samples, droppedCalls = dropped)
                val harStatus = when {
                    har == null -> HarStatus.NO_CALLS
                    runCatching {
                        writeDownload(context, harFileName, "application/json", har) == null
                    }.getOrDefault(false) -> HarStatus.WRITTEN
                    else -> HarStatus.WRITE_FAILED
                }

                val content = buildString {
                    append(entryCapNote(droppedEntries.get()))
                    append(logBuffer.joinToString(""))
                    // r384: the capture ledger is written whether or not recording is on, so it is appended here
                    // too - this file is what the person sends, and "the instant read did not answer" is the
                    // question the last two reports were about.
                    append("\n\n========== CAPTURE ROUTES ==========\n\n")
                    append(
                        CaptureRouteLedger.read(context).ifBlank {
                            "No capture attempt recorded yet. Every capture press writes one line here, " +
                                "whether or not recording is on.\n"
                        }
                    )
                    append("\n\n========== APP PROCESS LOGCAT ==========\n\n")

                    // Append logcat from app's own process (no permissions required)
                    // Bounded on purpose. This used to read and append the entire buffer, which
                    // for a long session is megabytes of process output the user never asked for.
                    try {
                        val process = Runtime.getRuntime().exec(
                            arrayOf(
                                "logcat", "-d", "-v", "time", "-t", "5000",
                                "--pid=${android.os.Process.myPid()}"
                            )
                        )
                        val logcatText = process.inputStream.bufferedReader().use { it.readText() }
                        append(redactUrls(logcatText))
                        process.waitFor()
                    } catch (e: Exception) {
                        append("Failed to capture logcat: ${e.message}\n")
                    }

                    // The app's own HTTP calls, in the one shape another tool can open. Written as a
                    // second file rather than appended here: a HAR inside a .txt is a HAR nobody can
                    // open, and the point of adopting the format was to stop handing people a file
                    // they have to read out loud.
                    append(
                        httpCallsSection(
                            status = harStatus,
                            harFileName = harFileName,
                            truncationNote = HarExport.truncationNote(dropped)
                        )
                    )
                }

                if (content.isBlank()) {
                    return@withContext SaveResult.Error("No logs recorded yet")
                }

                // writeDownload returns null on success and the failure otherwise; the name says so.
                val textFailure = writeDownload(context, fileName, "text/plain", content)
                if (textFailure != null) return@withContext textFailure
                SaveResult.Success(fileName)
            } catch (e: Exception) {
                SaveResult.Error(e.message ?: "Unknown error")
            }
        }
    }

    /**
     * The line that says this log was capped, or empty when it was not.
     *
     * Extracted so it can be tested without a Context, like [httpCallsSection]: a note nobody can assert on is
     * a note that disappears in the next refactor, and this one exists because the absence of a note is
     * indistinguishable from a complete log.
     */
    internal fun entryCapNote(dropped: Int): String =
        if (dropped <= 0) {
            ""
        } else {
            "========== TRUNCATED LOG ==========\n\n" +
                dropped + " earlier entries were dropped: this log keeps the newest " + MAX_LOG_ENTRIES +
                ". Anything before the first timestamp below happened and is not in this file.\n\n"
        }

    /** What happened to the `.har` beside this log. */
    internal enum class HarStatus { WRITTEN, NO_CALLS, WRITE_FAILED }

    /**
     * The "HTTP CALLS" section of the text log.
     *
     * Extracted so the conditional is testable without a Context: the log must never claim a sibling file
     * that does not exist, and r145 exists because it did.
     *
     * r148: the section is no longer omitted when there is no `.har`. An empty section said nothing, so a
     * reader of the `.txt` could not tell "this session made no calls" from "the file could not be written"
     * — the same silent absence r141 fixed for the truncation note, one case over. The section now says
     * which of the two happened.
     */
    internal fun httpCallsSection(
        status: HarStatus,
        harFileName: String,
        truncationNote: String?
    ): String = buildString {
        append("\n\n========== HTTP CALLS ==========\n\n")
        when (status) {
            HarStatus.WRITTEN -> {
                append("Saved next to this file as ")
                append(harFileName)
                append(" (opens in Chrome DevTools; credentials redacted, bodies not stored).\n")
                // The .har says this too (r141); a reader of the .txt alone had no way to know the recording
                // was truncated.
                truncationNote?.let { append("  " + it + "\n") }
            }
            HarStatus.NO_CALLS -> {
                append("No HTTP calls were recorded in this session, so no .har was written.\n")
                truncationNote?.let { append("  " + it + "\n") }
            }
            HarStatus.WRITE_FAILED -> {
                append("The .har could not be written to Downloads, so there is no machine-readable copy of ")
                append("this session's calls. The log above is the only record.\n")
                truncationNote?.let { append("  " + it + "\n") }
            }
        }
    }

    /** Writes [content] into Downloads. Returns a SaveResult on failure, null when it was written. */
    private fun writeDownload(
        context: Context,
        fileName: String,
        mimeType: String,
        content: String
    ): SaveResult? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val contentValues = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
                ?: return SaveResult.Error("Failed to create file in Downloads")
            context.contentResolver.openOutputStream(uri)?.use { outputStream ->
                OutputStreamWriter(outputStream, Charsets.UTF_8).use { writer -> writer.write(content) }
            } ?: return SaveResult.Error("Failed to open $fileName for writing")
            return null
        }
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        downloadsDir.mkdirs()
        val file = File(downloadsDir, fileName)
        FileOutputStream(file).use { fileStream ->
            OutputStreamWriter(fileStream, Charsets.UTF_8).use { writer -> writer.write(content) }
        }
        return null
    }

    suspend fun clearLog() {
        logBuffer.clear()
        logBufferSize.set(0)
        log("LOG_CLEARED", "Log buffer cleared")
    }
    
    sealed class SaveResult {
        data class Success(val fileName: String) : SaveResult()
        data class Error(val message: String) : SaveResult()
    }
}

