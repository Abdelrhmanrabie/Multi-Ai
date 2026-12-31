package com.multiai.browser.scraper

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * r384: what every capture press decided, written whether or not diagnostic recording is on.
 *
 * Why this exists: "Instant provider endpoint" is not one call, it is a route - the page's own data layer, then the
 * provider's session API, and only then the scroll capture. When the endpoint half does not answer, the capture
 * continues as a scroll capture by design (r315, [CaptureRoute]). What the person saw was the route changing with no
 * word about why, and the only record of the reason was a `DiagnosticRecorder` line - and that recorder drops every
 * line it is given unless the person has started it, which is off by default. Two rounds of "the endpoint method
 * stopped working, especially on Gemini" were answered by guessing because of that.
 *
 * The rule this object enforces: **a capture press leaves one line, always, naming the mode it ran in, what the
 * endpoint attempt answered, and which route produced the file.** It is the artefact a person can send, and it is
 * also appended to the diagnostic file that Settings already writes to Downloads, so sending it needs no new screen.
 *
 * [line] is pure so the shape of that line is a thing a test asserts rather than a thing a reader has to trust.
 */
object CaptureRouteLedger {

    /** Written under the app's own `files/diagnostics` directory, beside the crash flush of the same recorder. */
    const val FILE_NAME = "capture-routes.log"

    /** How many presses are kept. A press is a person's action, so this is days of use, not one session. */
    const val MAX_LINES = 200

    /** The endpoint half answered and its transcript is the one that was saved. */
    const val DECISION_ENDPOINT = "endpoint"

    /** The endpoint half did not answer and the capture continued as a scroll capture. */
    const val DECISION_FELL_BACK = "fell_back_to_scroll"

    /** The mode was "Manual scrolling", so no endpoint read was attempted at all. */
    const val DECISION_SCROLL_ONLY = "manual_scroll"

    /** r385: the attempt has started and has not reached a decision yet. */
    const val DECISION_PENDING = "pending"

    /** r385: written the moment an endpoint attempt starts, before the read. */
    const val PHASE_START = "start"

    /** r385: written when the attempt ends, whichever way it ended. */
    const val PHASE_END = "end"

    /**
     * One capture press.
     *
     * [endpointStatus] is the vocabulary of [PageDataLayer.describeStatus] and [PageDataLayer.describeSkip] - the
     * status the page reported, or `skipped:<reason>` when this build declined to start the read, or
     * `not_attempted` when the mode never asked.
     */
    data class Attempt(
        val providerId: String,
        val mode: String,
        val endpointStatus: String,
        val endpointMessages: Int,
        val decision: String,
        /**
         * r385: [PHASE_START] or [PHASE_END].
         *
         * A start line with no end line under it is the record of an attempt that never reached a decision - the case
         * his diagnostic file showed and the ledger could not describe, because it only ever wrote decisions. If the
         * process dies mid-read, that is what the file will hold, and it says so.
         */
        val phase: String = PHASE_END,
        /** r385: how long the attempt ran, in milliseconds. Zero on a start line. */
        val waitedMs: Long = 0L,
        /** r385: what the attempt was waiting on when it ended: `page_status`, `page_answer`, `data_layer_start`. */
        val waitingOn: String = ""
    )

    /**
     * One line, in a shape a person can read out and a program can split on a single space.
     *
     * No newline can enter it: every field is a status word, an id or a count, and the mode strings carry their
     * spaces inside parentheses. A line that wrapped would break the one-per-press rule the file is for.
     */
    fun line(attempt: Attempt, stampText: String): String =
        stampText + " provider=" + attempt.providerId.trim().ifBlank { "unknown" } +
            " mode=" + attempt.mode +
            " phase=" + attempt.phase +
            " endpoint=" + attempt.endpointStatus.trim().ifBlank { "not_attempted" } +
            " messages=" + attempt.endpointMessages +
            " waited_ms=" + attempt.waitedMs +
            " waiting_on=" + attempt.waitingOn.trim().ifBlank { "-" } +
            " decision=" + attempt.decision

    /** The timestamp a line starts with, in the same shape the diagnostic log uses. */
    fun stampFor(nowMs: Long): String = synchronized(STAMP) { STAMP.format(Date(nowMs)) }

    /**
     * Appends one press and keeps the newest [MAX_LINES].
     *
     * A failure to write is swallowed on purpose: this is evidence about a capture, and a full disk must not turn a
     * capture that would otherwise work into one that fails.
     */
    fun record(context: Context, attempt: Attempt) {
        runCatching {
            val file = file(context)
            file.parentFile?.mkdirs()
            val kept = existingLines(file).takeLast(MAX_LINES - 1)
            val body = (kept + line(attempt, stampFor(System.currentTimeMillis()))).joinToString("\n") + "\n"
            file.writeText(body, Charsets.UTF_8)
        }
    }

    /** Everything the ledger holds, or empty when nothing has been recorded. */
    fun read(context: Context): String =
        runCatching {
            file(context).takeIf { it.exists() }?.readText(Charsets.UTF_8).orEmpty()
        }.getOrDefault("")

    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }

    private fun file(context: Context): File =
        File(File(context.filesDir, "diagnostics"), FILE_NAME)

    private fun existingLines(file: File): List<String> =
        runCatching {
            file.takeIf { it.exists() }?.readLines(Charsets.UTF_8).orEmpty()
        }.getOrDefault(emptyList())

    private val STAMP = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
}
