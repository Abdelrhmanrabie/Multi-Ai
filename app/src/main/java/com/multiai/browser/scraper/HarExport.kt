package com.multiai.browser.scraper

import org.json.JSONArray
import org.json.JSONObject

/**
 * A HAR 1.2 document built from the app's own HTTP calls — row 6 of the comparison map, adopted in the
 * only shape this app can honestly produce.
 *
 * What it is *not*: a capture of what the WebView does. The page's requests belong to the page, and
 * inventing entries for them would produce a file that opens in DevTools and describes traffic nobody
 * observed. What the app really does have is its own OkHttp calls (the compression and summarization
 * requests), and those are exactly HAR-entry-shaped: method, url, status, headers, timings.
 *
 * The reason HAR is worth having at all: a `.har` file opens in Chrome DevTools and in every other
 * tool that speaks the format, so a diagnostic can be handed to someone else instead of read aloud.
 *
 * **Redaction is the load-bearing rule.** A HAR carries request and response headers, and these
 * requests carry `Authorization` and `Cookie`. A diagnostic file that leaks them is worse than no
 * diagnostic, so [SENSITIVE_HEADERS] are replaced before anything is written and the test asserts it.
 * The request URL is redacted too, by [UrlRedaction] — headers were only half of what could leak.
 *
 * **What is deliberately absent, and why (r311).** The record shape below was checked against the HAR
 * schema `har-schema` (ISC, commit c01b2e4; its `LICENSE` reads "Permission to use, copy, modify, and/or
 * distribute this software for any purpose with or without fee is hereby granted, provided that the above
 * copyright notice and this permission notice appear in all copies.") — the schema `har-validator` validates
 * with — and against that
 * validator's own accepted fixture. Where HAR has a field and this app has no fact to put in it, the field
 * is left out rather than filled with a plausible value:
 *
 * - `request.postData`: the request body of a summarization call is the conversation being handed off.
 * - `request.queryString`: the URL is redacted before it is written, so the query parameters are not ours
 *   to publish; an empty array is the format's way of saying the URL carries none.
 * - `log.pages` / `entry.pageref`: the samples are OkHttp calls, and nothing in this app ties a call to a
 *   page load, so there is no page to name.
 * - `entry.serverIPAddress`, `entry.connection`: not recorded anywhere in the app.
 * - `response.content.compression`: the transfer encoding is not measured.
 * - `request.cookies` / `response.cookies`: the header carries them and the header is redacted; parsing
 *   them back out of a header we just hid would undo the redaction.
 *
 * The one place the format has no way to say "not measured" is a timing phase, so it gets -1, which the
 * schema allows (`min: -1`) and which the validator's own fixture uses for the phases that do not apply.
 */
data class HarSample(
    val startedAtEpochMs: Long,
    val method: String,
    val url: String,
    val requestHeaders: List<Pair<String, String>>,
    val status: Int,
    val statusText: String,
    val responseHeaders: List<Pair<String, String>>,
    val mimeType: String,
    val responseBytes: Long,
    val waitMs: Long,
    val error: String? = null
)

object HarExport {

    const val HAR_VERSION = "1.2"

    /**
     * Header names whose values are replaced with [REDACTED]. Compared case-insensitively, because a
     * client that sends `authorization` and one that sends `Authorization` are the same leak.
     */
    val SENSITIVE_HEADERS = setOf(
        "authorization",
        "cookie",
        "set-cookie",
        "proxy-authorization",
        "x-api-key",
        "api-key"
    )

    /**
     * Name fragments that make a header sensitive even though nobody listed it. r139 named the gap this
     * closes: [SENSITIVE_HEADERS] is a fixed list, and a provider that authenticates with a header
     * nobody thought of — `X-Auth-Token`, `X-Amz-Security-Token`, `X-Goog-Api-Key` — went out in clear.
     * A list can only ever be complete about the providers someone remembered.
     *
     * Matching on fragments over-redacts rather than under-redacts, which is the correct direction for a
     * file whose job is being handed to someone else: a hidden innocuous value costs a diagnostic detail,
     * a shown credential costs an account.
     */
    private val SENSITIVE_NAME_FRAGMENTS = listOf(
        "auth", "cookie", "api-key", "api_key", "apikey", "token", "secret",
        "session", "signature", "credential", "password", "passwd", "bearer"
    )

    /** Whether a header's value must be replaced. Exact names first, then the fragments. */
    fun isSensitiveHeader(name: String): Boolean {
        val normalized = name.trim().lowercase()
        if (normalized in SENSITIVE_HEADERS) return true
        return SENSITIVE_NAME_FRAGMENTS.any { normalized.contains(it) }
    }

    const val REDACTED = "[redacted]"

    /**
     * The sentence that says a recording is not the whole session, or null when it is. One function
     * because two artifacts carry it: the HAR's `log.comment` and the text log beside it (r141 wrote the
     * first and left the second silent).
     */
    fun truncationNote(droppedCalls: Long): String? =
        if (droppedCalls <= 0) {
            null
        } else {
            droppedCalls.toString() + " earlier call(s) were dropped from this recording: " +
                "the buffer keeps the newest " + HarRecorder.MAX_SAMPLES + "."
        }

    fun from(
        samples: List<HarSample>,
        creatorName: String = "MultiAI Browser",
        creatorVersion: String = "1.0",
        /**
         * Calls that were recorded and then fell off the bounded buffer. Reported in the document rather
         * than dropped on the floor: a HAR that shows the newest 200 calls and says nothing is telling
         * its reader they are looking at the whole session.
         */
        droppedCalls: Long = 0
    ): String {
        val entries = JSONArray()
        // r311: entries are ordered by when each call started, not by when the recorder finished
        // writing it. A viewer draws the document as a waterfall, so a slow call that started first and
        // ended last belongs above the quick one that finished while it was waiting. The sort is stable,
        // so calls that started in the same millisecond keep the order they were recorded in.
        for (sample in samples.sortedBy { it.startedAtEpochMs }) {
            entries.put(entryJson(sample))
        }
        return JSONObject().apply {
            put("log", JSONObject().apply {
                put("version", HAR_VERSION)
                put("creator", JSONObject().apply {
                    put("name", creatorName)
                    put("version", creatorVersion)
                })
                put("entries", entries)
                val note = truncationNote(droppedCalls)
                if (note != null) {
                    // HAR 1.2 has an optional `comment` on the log; tools that ignore it lose nothing.
                    put("comment", note)
                    put("_droppedCalls", droppedCalls)
                }
            })
        }.toString()
    }

    private fun entryJson(sample: HarSample): JSONObject = JSONObject().apply {
        put("startedDateTime", isoUtc(sample.startedAtEpochMs))
        put("time", sample.waitMs.coerceAtLeast(0))
        put("request", JSONObject().apply {
            put("method", sample.method)
            // Host only: the path and query are stripped by the same rule the text log uses, because
            // a HAR is written to be handed to someone else and provider URLs carry conversation ids
            // and, on some endpoints, the key itself as a query parameter.
            put("url", UrlRedaction.redact(sample.url))
            put("httpVersion", "HTTP/1.1")
            put("headers", headersJson(sample.requestHeaders))
            put("queryString", JSONArray())
            // HAR requires cookies and the body size; neither is captured, and saying so with empty
            // arrays and -1 is the format's own way of writing "unknown".
            put("cookies", JSONArray())
            put("headersSize", -1)
            put("bodySize", -1)
        })
        put("response", JSONObject().apply {
            put("status", sample.status)
            put("statusText", sample.statusText)
            put("httpVersion", "HTTP/1.1")
            put("headers", headersJson(sample.responseHeaders))
            put("cookies", JSONArray())
            put("content", JSONObject().apply {
                put("size", sample.responseBytes.coerceAtLeast(-1))
                put("mimeType", sample.mimeType)
                // The body is never stored: it can be a transcript the user is in the middle of
                // handing off, and a diagnostic file is the last place it should end up.
                put("text", "")
            })
            put("redirectURL", "")
            put("headersSize", -1)
            put("bodySize", sample.responseBytes.coerceAtLeast(-1))
        })
        put("cache", JSONObject())
        put("timings", JSONObject().apply {
            // r311: every phase this app does not measure is -1, the format's own non-value
            // (`har-schema/lib/timings.json`: each of these is a number with `min: -1`, and the validator's
            // accepted fixture writes -1 for dns, connect and ssl). `send` and `receive` used to be 0,
            // which is not "unknown" — it is a measurement of zero time that was never taken.
            put("blocked", -1)
            put("dns", -1)
            put("connect", -1)
            put("send", -1)
            put("wait", sample.waitMs.coerceAtLeast(0))
            put("receive", -1)
            put("ssl", -1)
        })
        if (sample.error != null) {
            // The error text is a provider's or a socket's message, and those quote the URL they
            // failed on — query string included. Same rule as the url field above.
            put("_error", sample.error?.let { UrlRedaction.redactAll(it) })
        }
    }

    private fun headersJson(headers: List<Pair<String, String>>): JSONArray = JSONArray().apply {
        for ((name, value) in headers) {
            put(JSONObject().apply {
                put("name", name)
                put("value", if (isSensitiveHeader(name)) REDACTED else value)
            })
        }
    }

    /** HAR wants ISO-8601 with a `Z`, which is UTC by definition. */
    fun isoUtc(epochMs: Long): String {
        val format = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
        format.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return format.format(java.util.Date(epochMs))
    }
}
