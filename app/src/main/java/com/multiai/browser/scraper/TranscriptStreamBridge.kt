package com.multiai.browser.scraper

import android.webkit.JavascriptInterface
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStreamWriter
import java.util.concurrent.ConcurrentHashMap

/**
 * Receives turns from the manual-capture script and appends each one to the transcript file the
 * moment it is captured.
 *
 * This is the difference between losing a long conversation and keeping it. The old path held every
 * captured turn in the page until the end and only then streamed the finished markdown to disk, so
 * a WebView eviction mid-extraction took everything with it. Here the file grows as the user
 * scrolls; an eviction costs at most the turn that was in flight.
 *
 * Each block is written as a marker line followed by the rendered turn (role line and body, no
 * heading yet). [ManualCaptureAssembler] turns the spool into the finished file.
 *
 * The bridge methods are called from the WebView's JavaScript thread, so every write is
 * synchronised on the writer.
 */
class TranscriptStreamBridge {

    private class Session(
        val file: File,
        val writer: BufferedWriter
    ) {
        var turns: Int = 0
        /**
         * r312: turns the page handed over that could not be read. A turn whose text came back empty after
         * the speaker label was stripped is not a turn this app can write, but the page counted it, and the
         * difference between "the page found 12" and "the file holds 9" has to be visible somewhere other
         * than a field nobody reads.
         */
        var rejectedTurns: Int = 0
        var codeBlocks: Int = 0
        /**
         * r390: how many of each kind of part the turns hold, counted as they arrive. The spool keeps the rendered
         * body only, so the header cannot be computed from it afterwards; the count is taken here, where the parsed
         * message still exists, and travels out on [Summary].
         */
        val partCounts = LinkedHashMap<String, Int>()
        var bytesWritten: Long = 0
        var preview: String = ""
        var error: String? = null
        var closed: Boolean = false
    }

    data class Summary(
        val file: File,
        val turns: Int,
        /** r312: turns the page delivered that this app could not read into a block. */
        val rejectedTurns: Int,
        val codeBlocks: Int,
        /** r390: the header's Parts line for what this session wrote, or null when the turns carry no parts. */
        val partsNote: String?,
        val bytesWritten: Long,
        val previewText: String,
        val error: String?
    )

    private val sessions = ConcurrentHashMap<String, Session>()

    /** Opens the destination file and truncates it. Call before injecting the capture script. */
    fun startSession(sessionId: String, destPath: String) {
        val file = File(destPath)
        file.parentFile?.mkdirs()
        val writer = BufferedWriter(
            OutputStreamWriter(file.outputStream(), Charsets.UTF_8),
            65_536
        )
        sessions[sessionId] = Session(file, writer)
    }

    @JavascriptInterface
    fun onTurn(sessionId: String, sequence: Int, position: Int, turnJson: String) {
        val session = sessions[sessionId] ?: return
        val message = TranscriptExtractor.parseStreamedTurn(turnJson)
        if (message == null) {
            session.error = "turn_parse_failed"
            session.rejectedTurns += 1
            return
        }
        val body = TranscriptExtractor.formatTurnBody(message)
        val block = buildString {
            append(ManualCaptureAssembler.TURN_MARKER_PREFIX)
            append(position)
            append(" seq=")
            append(sequence)
            appendLine("-->")
            append(body)
        }
        synchronized(session.writer) {
            if (session.closed) return
            session.writer.write(block)
            session.turns += 1
            session.codeBlocks += message.segments.count { it.type == "code" }
            for (segment in message.segments) {
                session.partCounts[segment.type] = (session.partCounts[segment.type] ?: 0) + 1
            }
            if (session.preview.length < 500) {
                val room = 500 - session.preview.length
                session.preview += body.take(room)
            }
            session.bytesWritten += block.toByteArray(Charsets.UTF_8).size
        }
    }

    fun turnCount(sessionId: String): Int = sessions[sessionId]?.turns ?: 0

    /** Flushes and closes the file. The file stays on disk for assembly. */
    fun closeSession(sessionId: String): Summary? {
        val session = sessions.remove(sessionId) ?: return null
        synchronized(session.writer) {
            if (!session.closed) {
                session.closed = true
                runCatching {
                    session.writer.flush()
                    session.writer.close()
                }.onFailure { session.error = it.message ?: "flush_failed" }
            }
        }
        return Summary(
            file = session.file,
            turns = session.turns,
            rejectedTurns = session.rejectedTurns,
            codeBlocks = session.codeBlocks,
            partsNote = TranscriptExtractor.partsNoteForCounts(session.partCounts),
            bytesWritten = session.bytesWritten,
            previewText = session.preview,
            error = session.error
        )
    }

    /** Closes and deletes the file: used when the capture is abandoned. */
    fun abortSession(sessionId: String) {
        val session = sessions.remove(sessionId) ?: return
        synchronized(session.writer) {
            session.closed = true
            runCatching { session.writer.close() }
        }
        runCatching { session.file.delete() }
    }
}
