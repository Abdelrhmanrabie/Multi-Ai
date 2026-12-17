package com.multiai.browser.scraper

import java.util.concurrent.ConcurrentHashMap
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Headers
import okhttp3.Response

/**
 * Records the app's own OkHttp calls as [HarSample]s, so a diagnostic can be exported as a HAR.
 *
 * Attach with `OkHttpClient.Builder().eventListener(HarRecorder.listener)`. The buffer is bounded
 * ([MAX_SAMPLES]) because a diagnostic is a snapshot, not a log that grows until the app dies; the
 * oldest call is dropped first, which is the same rule the text log uses.
 *
 * Nothing here is on the hot path beyond a map write per call: the listener only records what OkHttp
 * already reports.
 */
object HarRecorder {

    /** Enough to cover a handoff (one summarize call, maybe a retry) and the session around it. */
    const val MAX_SAMPLES = 200

    private val pending = ConcurrentHashMap<String, Pending>()
    private val samples = ArrayDeque<HarSample>()
    private val lock = Any()

    /**
     * How many calls fell off the front of the buffer. A HAR that silently shows 200 entries as if they
     * were the session is the same wrong answer as a total that is really a floor: the reader believes
     * they are looking at everything. The count travels into the document instead.
     */
    private var dropped = 0L

    private data class Pending(
        val startedAtEpochMs: Long,
        val method: String,
        val url: String,
        val requestHeaders: List<Pair<String, String>>
    )

    val listener: EventListener = object : EventListener() {
        override fun callStart(call: Call) {
            val request = call.request()
            pending[callKey(call)] = Pending(
                startedAtEpochMs = System.currentTimeMillis(),
                method = request.method,
                url = request.url.toString(),
                requestHeaders = request.headers.toPairs()
            )
        }

        override fun callEnd(call: Call) {
            // A call that ended without a response is still worth a row: "it never answered" is the
            // most useful thing a diagnostic can say about a failed handoff.
            val start = pending.remove(callKey(call)) ?: return
            record(
                HarSample(
                    startedAtEpochMs = start.startedAtEpochMs,
                    method = start.method,
                    url = start.url,
                    requestHeaders = start.requestHeaders,
                    status = 0,
                    statusText = "",
                    responseHeaders = emptyList(),
                    mimeType = "",
                    responseBytes = -1,
                    waitMs = System.currentTimeMillis() - start.startedAtEpochMs,
                    error = "call ended without a recorded response"
                )
            )
        }

        override fun callFailed(call: Call, ioe: java.io.IOException) {
            val start = pending.remove(callKey(call)) ?: return
            record(
                HarSample(
                    startedAtEpochMs = start.startedAtEpochMs,
                    method = start.method,
                    url = start.url,
                    requestHeaders = start.requestHeaders,
                    status = 0,
                    statusText = "",
                    responseHeaders = emptyList(),
                    mimeType = "",
                    responseBytes = -1,
                    waitMs = System.currentTimeMillis() - start.startedAtEpochMs,
                    error = ioe.javaClass.simpleName + ": " + ioe.message.orEmpty()
                )
            )
        }

        override fun responseHeadersEnd(call: Call, response: Response) {
            val start = pending[callKey(call)] ?: return
            record(
                HarSample(
                    startedAtEpochMs = start.startedAtEpochMs,
                    method = start.method,
                    url = start.url,
                    requestHeaders = start.requestHeaders,
                    status = response.code,
                    statusText = response.message,
                    responseHeaders = response.headers.toPairs(),
                    mimeType = response.header("Content-Type").orEmpty(),
                    responseBytes = response.body?.contentLength() ?: -1,
                    waitMs = System.currentTimeMillis() - start.startedAtEpochMs
                )
            )
            // The headers are the sample; callEnd must not record the same call a second time.
            pending.remove(callKey(call))
        }
    }

    private fun callKey(call: Call): String = call.request().url.toString() + "#" + call.hashCode()

    private fun Headers.toPairs(): List<Pair<String, String>> =
        (0 until size).map { index -> name(index) to value(index) }

    /** Internal so a test can drive the buffer directly; the listener above is the only production caller. */
    internal fun record(sample: HarSample) {
        synchronized(lock) {
            while (samples.size >= MAX_SAMPLES) {
                samples.removeFirst()
                dropped++
            }
            samples.addLast(sample)
        }
    }

    fun snapshot(): List<HarSample> = synchronized(lock) { samples.toList() }

    /**
     * The samples and the drop count as of one moment.
     *
     * The save path needs both — the samples to build the `.har`, the drop count for the truncation note —
     * and reading them separately lets the body and the note describe two different states. r145 argued
     * that the export must happen once for the same reason; this is that argument applied to the read.
     */
    fun snapshotWithDropped(): Pair<List<HarSample>, Long> =
        synchronized(lock) { samples.toList() to dropped }

    /** Calls that have aged out of the buffer since the last [clear]. */
    fun droppedCount(): Long = synchronized(lock) { dropped }

    fun export(): String = HarExport.from(snapshot(), droppedCalls = droppedCount())

    fun clear() {
        synchronized(lock) {
            samples.clear()
            dropped = 0L
        }
        pending.clear()
    }
}
