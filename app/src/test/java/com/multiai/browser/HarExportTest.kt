package com.multiai.browser

import com.multiai.browser.scraper.HarExport
import com.multiai.browser.scraper.HarRecorder
import com.multiai.browser.scraper.HarSample
import com.multiai.browser.scraper.UrlRedaction
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A HAR is only worth exporting if it opens in another tool and does not leak the credential that was
 * on the request. Both are asserted here; neither is visible by reading the JSON once.
 */
class HarExportTest {

    private fun sample(
        status: Int = 200,
        requestHeaders: List<Pair<String, String>> = listOf("Content-Type" to "application/json"),
        responseHeaders: List<Pair<String, String>> = listOf("Content-Type" to "application/json")
    ) = HarSample(
        startedAtEpochMs = 1_800_000_000_000L,
        method = "POST",
        url = "https://api.example.com/v1/chat/completions",
        requestHeaders = requestHeaders,
        status = status,
        statusText = "OK",
        responseHeaders = responseHeaders,
        mimeType = "application/json",
        responseBytes = 1234,
        waitMs = 480
    )

    @Test
    fun theDocumentIsHar12WithOneEntryPerCall() {
        val log = JSONObject(HarExport.from(listOf(sample(), sample(status = 500)))).getJSONObject("log")
        assertEquals("1.2", log.getString("version"))
        assertEquals("MultiAI Browser", log.getJSONObject("creator").getString("name"))
        val entries = log.getJSONArray("entries")
        assertEquals(2, entries.length())
        val first = entries.getJSONObject(0)
        assertEquals("POST", first.getJSONObject("request").getString("method"))
        assertEquals(480L, first.getLong("time"))
        assertEquals(200, first.getJSONObject("response").getInt("status"))
        assertEquals(500, entries.getJSONObject(1).getJSONObject("response").getInt("status"))
    }

    @Test
    fun credentialsAreRedactedBeforeAnythingIsWritten() {
        val doc = HarExport.from(
            listOf(
                sample(
                    requestHeaders = listOf(
                        "Authorization" to "Bearer sk-secret",
                        "cookie" to "session=abc",
                        "Content-Type" to "application/json"
                    ),
                    responseHeaders = listOf("Set-Cookie" to "sid=xyz", "Content-Type" to "application/json")
                )
            )
        )
        assertTrue("the bearer token must not survive", !doc.contains("sk-secret"))
        assertTrue("the cookie value must not survive", !doc.contains("session=abc"))
        assertTrue("the response cookie must not survive", !doc.contains("sid=xyz"))
        assertTrue(doc.contains(HarExport.REDACTED))
        // The innocuous header is still there: redaction is targeted, not a blanket wipe.
        assertTrue(doc.contains("application/json"))
    }

    @Test
    fun theRequestUrlLosesItsPathAndQueryLikeTheTextLogsUrlsDo() {
        // The .har and the .txt are written by the same save. The text log has always kept the host and
        // dropped the rest; the HAR kept everything, in the one file that exists to be handed to someone
        // else. A key in the query string would never be caught by header redaction.
        val doc = HarExport.from(
            listOf(
                sample().copy(url = "https://api.example.com/v1/chat/completions?key=AIzaSECRET&conversation=conv-42")
            )
        )
        assertTrue("a query-string key must not survive", !doc.contains("AIzaSECRET"))
        assertTrue("a conversation id must not survive", !doc.contains("conv-42"))
        assertEquals(
            "https://api.example.com/[path]",
            JSONObject(doc).getJSONObject("log").getJSONArray("entries").getJSONObject(0)
                .getJSONObject("request").getString("url")
        )
    }

    @Test
    fun aUrlWithNoPathIsJustItsHost() {
        val doc = HarExport.from(listOf(sample().copy(url = "https://api.example.com")))
        assertEquals(
            "https://api.example.com",
            JSONObject(doc).getJSONObject("log").getJSONArray("entries").getJSONObject(0)
                .getJSONObject("request").getString("url")
        )
    }

    @Test
    fun theLogTextAndTheHarShareOneRule() {
        // Two artifacts, one save, one rule. Asserting the shared object rather than each call site is
        // what stops them drifting apart again.
        val line = "GET https://api.example.com/v1/threads/abc123?key=AIzaSECRET finished"
        val redacted = com.multiai.browser.scraper.UrlRedaction.redactAll(line)
        assertTrue(!redacted.contains("abc123"))
        assertTrue(!redacted.contains("AIzaSECRET"))
        assertTrue(redacted.contains("https://api.example.com/[path]"))
        assertTrue(redacted.endsWith(" finished"))
    }

    @Test
    fun aFailedCallDoesNotCarryTheUrlItFailedOn() {
        // r137 closed the url field; the error string was the same leak one field over, because a
        // socket's message quotes the URL it could not reach.
        val failed = sample(status = 0).copy(
            error = "SocketTimeoutException: timeout reading https://api.example.com/v1/x?key=AIzaSECRET&conv=42"
        )
        val entry = JSONObject(HarExport.from(listOf(failed)))
            .getJSONObject("log").getJSONArray("entries").getJSONObject(0)
        val recorded = entry.getString("_error")
        assertTrue("the query-string key must not survive", !recorded.contains("AIzaSECRET"))
        assertTrue("the conversation id must not survive", !recorded.contains("conv=42"))
        assertTrue("the failure itself must still be readable", recorded.startsWith("SocketTimeoutException"))
        assertTrue(recorded.contains("https://api.example.com/[path]"))
    }

    @Test
    fun aCredentialHeaderNobodyListedIsStillRedacted() {
        // The list can only name the providers someone remembered. These are real headers from providers
        // this app talks to; none of them was in the list before this round.
        val doc = HarExport.from(
            listOf(
                sample(
                    requestHeaders = listOf(
                        "X-Auth-Token" to "secret-value-1",
                        "X-Amz-Security-Token" to "secret-value-2",
                        "X-Goog-Api-Key" to "secret-value-3",
                        "x-session-id" to "secret-value-4",
                        "Content-Type" to "application/json",
                        "Accept-Encoding" to "gzip"
                    )
                )
            )
        )
        (1..4).forEach { n ->
            assertTrue("secret-value-$n survived", !doc.contains("secret-value-$n"))
        }
        // Innocuous headers keep their values: over-redaction is the safer error, not a licence to wipe all.
        assertTrue(doc.contains("application/json"))
        assertTrue(doc.contains("gzip"))
    }

    @Test
    fun nothingInTheDocumentCarriesAQueryOrAPath() {
        // r137 and r138 each fixed one field, which means the rule was enforced by memory: a third
        // field added later can forget it. This walks the whole emitted document instead, so any
        // string anywhere that holds a URL has to be in the redacted shape.
        val doc = HarExport.from(
            listOf(
                sample(
                    requestHeaders = listOf("Authorization" to "Bearer sk-secret"),
                    responseHeaders = listOf("Set-Cookie" to "sid=xyz")
                ).copy(
                    url = "https://api.example.com/v1/chat/completions?key=AIzaSECRET&conversation=conv-42",
                    error = "SocketTimeoutException: timeout reading https://api.example.com/v1/x?key=AIzaSECRET"
                ),
                sample().copy(url = "https://api.example.com")
            )
        )
        val leaks = mutableListOf<String>()
        fun walk(value: Any?) {
            when (value) {
                is JSONObject -> value.keys().forEach { walk(value.get(it)) }
                is JSONArray -> (0 until value.length()).forEach { walk(value.get(it)) }
                is String -> {
                    // Every http substring has to be scheme + host, optionally + /[path].
                    Regex("https?://\\S*").findAll(value).forEach { match ->
                        if (!URL_SHAPE.matches(match.value)) leaks.add(match.value)
                    }
                }
            }
        }
        walk(JSONObject(doc))
        assertTrue("unredacted URLs survived: " + leaks, leaks.isEmpty())
        assertTrue("the redacted shape is still there", doc.contains("https://api.example.com/[path]"))
    }

    private companion object {
        val URL_SHAPE = Regex("^https?://[^/\\s]+(/\\[path\\])?$")
    }

    @Test
    fun aTruncatedRecordingSaysSoInTheDocument() {
        // The buffer keeps the newest 200 calls. Without a word in the file, a reader takes 200 entries as
        // the whole session — the same wrong answer as a total that is really a floor.
        val doc = JSONObject(
            HarExport.from(listOf(sample()), droppedCalls = 7)
        ).getJSONObject("log")
        assertEquals(7L, doc.getLong("_droppedCalls"))
        assertTrue(doc.getString("comment").contains("7 earlier call(s) were dropped"))

        // And a complete recording says nothing, so the line means something when it appears.
        val clean = JSONObject(HarExport.from(listOf(sample()))).getJSONObject("log")
        assertTrue(!clean.has("comment"))
        assertTrue(!clean.has("_droppedCalls"))
    }

    @Test
    fun theTruncationSentenceIsOneThingUsedByBothArtifacts() {
        // The .har and the .txt are written by the same save; r141 put the sentence in the first and left
        // the second silent. One function now, so a change to the wording reaches both.
        assertEquals(null, HarExport.truncationNote(0))
        assertEquals(null, HarExport.truncationNote(-1))
        val note = HarExport.truncationNote(7)!!
        assertTrue(note.startsWith("7 earlier call(s) were dropped"))
        assertTrue(note.contains("newest 200"))
        assertEquals(
            note,
            JSONObject(HarExport.from(listOf(sample()), droppedCalls = 7)).getJSONObject("log").getString("comment")
        )
    }

    @Test
    fun theRecorderKeepsTheNewestCallsAndCountsTheRest() {
        HarRecorder.clear()
        val total = HarRecorder.MAX_SAMPLES + 5
        repeat(total) { index -> HarRecorder.record(sample().copy(waitMs = index.toLong())) }
        assertEquals(5L, HarRecorder.droppedCount())
        val kept = HarRecorder.snapshot()
        assertEquals(HarRecorder.MAX_SAMPLES, kept.size)
        // The oldest five are the ones that went, so the buffer starts at waitMs 5.
        assertEquals(5L, kept.first().waitMs)
        assertEquals((total - 1).toLong(), kept.last().waitMs)
        assertTrue(HarRecorder.export().contains("\"_droppedCalls\":5"))
        HarRecorder.clear()
        assertEquals(0L, HarRecorder.droppedCount())
    }

    @Test
    fun theBodyIsNeverStored() {
        // A diagnostic can carry a transcript the user is mid-handoff on; the HAR records the shape of
        // the call, never its content.
        val doc = HarExport.from(listOf(sample()))
        assertTrue(!doc.contains("\"text\":\"{\""))
        assertEquals(
            "",
            JSONObject(doc).getJSONObject("log").getJSONArray("entries").getJSONObject(0)
                .getJSONObject("response").getJSONObject("content").getString("text")
        )
    }

    @Test
    fun aFailedCallIsRecordedWithItsErrorRatherThanDropped() {
        val failed = sample(status = 0).copy(error = "SocketTimeoutException: timeout")
        val entry = JSONObject(HarExport.from(listOf(failed)))
            .getJSONObject("log").getJSONArray("entries").getJSONObject(0)
        assertEquals("SocketTimeoutException: timeout", entry.getString("_error"))
    }

    @Test
    fun anEmptyRecorderStillProducesAValidDocument() {
        HarRecorder.clear()
        val log = JSONObject(HarRecorder.export()).getJSONObject("log")
        assertEquals("1.2", log.getString("version"))
        assertEquals(0, log.getJSONArray("entries").length())
    }

    @Test
    fun timestampsAreIsoUtcAsTheFormatRequires() {
        assertEquals("2026-12-16T20:00:00.000Z", HarExport.isoUtc(1_797_451_200_000L))
    }

    @Test
    fun theHarFileNameSitsNextToTheTextFile() {
        // The diagnostic writes two files with one action: the text log and the .har beside it. The
        // naming rule is what makes "beside it" true, so it is asserted rather than assumed.
        assertEquals("diagnostic_2026-12-16_20-00-00.har", harNameFor("diagnostic_2026-12-16_20-00-00.txt"))
        assertEquals("diagnostic.har", harNameFor("diagnostic"))
    }

    private fun harNameFor(textName: String): String = textName.substringBeforeLast('.') + ".har"

    @Test
    fun aCredentialInTheAuthorityIsDroppedToo() {
        // r149: the rule kept "everything before the first slash", which is not a host — it is the whole
        // authority. A key used as a username (some OpenAI-compatible gateways accept `https://sk-…@host`)
        // or plain basic-auth userinfo therefore travelled into both artifacts, in the one part of the URL
        // the rule was built to keep.
        val userinfo = UrlRedaction.redact("https://sk-live-abc123:secret@api.example.com/v1/chat?key=AIzaSECRET")
        assertTrue("the key is gone", !userinfo.contains("abc123"))
        assertTrue("and so is the password", !userinfo.contains("secret"))
        assertTrue("the host survives, because that is the diagnosis", userinfo.contains("api.example.com"))
        assertEquals("https://api.example.com/[path]", userinfo)

        // The same rule inside a line of log text.
        val line = "POST https://sk-live-abc123@api.example.com/v1/messages finished"
        val redacted = UrlRedaction.redactAll(line)
        assertTrue(!redacted.contains("abc123"))
        assertEquals("POST https://api.example.com/[path] finished", redacted)

        // A port is part of the host and is kept; userinfo with no password is still userinfo.
        assertEquals("http://localhost:8080/[path]", UrlRedaction.redact("http://user@localhost:8080/v1"))
        assertEquals("https://api.example.com", UrlRedaction.redact("https://api.example.com"))
    }

    // ── r311: the record shape, checked against the schema a validator uses ─────────────────────────

    private fun requireKeys(obj: JSONObject, keys: List<String>, where: String) {
        for (key in keys) {
            assertTrue("$where is missing the required field '$key'", obj.has(key))
        }
    }

    @Test
    fun everyRequiredFieldTheHarSchemaNamesIsPresent() {
        // The required lists below are copied from `har-schema` (MIT, commit c01b2e4), the schema package
        // `har-validator` validates with, so this test is the validator's own contract rather than a shape
        // invented here:
        //   har.json        required: ["log"]
        //   log.json        required: ["version", "creator", "entries"]
        //   creator.json    required: ["name", "version"]
        //   entry.json      required: ["startedDateTime", "time", "request", "response", "cache", "timings"]
        //   request.json    required: ["method", "url", "httpVersion", "cookies", "headers",
        //                              "queryString", "headersSize", "bodySize"]
        //   response.json   required: ["status", "statusText", "httpVersion", "cookies", "headers",
        //                              "content", "redirectURL", "headersSize", "bodySize"]
        //   content.json    required: ["size", "mimeType"]
        //   header.json     required: ["name", "value"]
        //   timings.json    required: ["send", "wait", "receive"]
        val document = JSONObject(HarExport.from(listOf(sample(status = 500))))
        requireKeys(document, listOf("log"), "the document")

        val log = document.getJSONObject("log")
        requireKeys(log, listOf("version", "creator", "entries"), "log")
        requireKeys(log.getJSONObject("creator"), listOf("name", "version"), "log.creator")
        assertEquals("1.2", log.getString("version"))

        val entry = log.getJSONArray("entries").getJSONObject(0)
        requireKeys(
            entry,
            listOf("startedDateTime", "time", "request", "response", "cache", "timings"),
            "entry"
        )
        val request = entry.getJSONObject("request")
        requireKeys(
            request,
            listOf(
                "method", "url", "httpVersion", "cookies", "headers", "queryString",
                "headersSize", "bodySize"
            ),
            "entry.request"
        )
        val response = entry.getJSONObject("response")
        requireKeys(
            response,
            listOf(
                "status", "statusText", "httpVersion", "cookies", "headers", "content",
                "redirectURL", "headersSize", "bodySize"
            ),
            "entry.response"
        )
        requireKeys(response.getJSONObject("content"), listOf("size", "mimeType"), "response.content")
        requireKeys(entry.getJSONObject("timings"), listOf("send", "wait", "receive"), "entry.timings")

        val header = request.getJSONArray("headers").getJSONObject(0)
        requireKeys(header, listOf("name", "value"), "a request header")
    }

    @Test
    fun aTimingPhaseWeDidNotMeasureIsMinusOneRatherThanZero() {
        // r311: the schema allows -1 for a phase (`har-schema/lib/timings.json`, every phase is
        // `number, min: -1`) and the validator's accepted fixture writes -1 for dns, connect and ssl.
        // A 0 is the other thing a reader can see: a measurement of zero milliseconds, which this app
        // never took for send or receive.
        val timings = JSONObject(HarExport.from(listOf(sample())))
            .getJSONObject("log").getJSONArray("entries").getJSONObject(0)
            .getJSONObject("timings")

        assertEquals("the wait is the one phase this app measures", 480, timings.getInt("wait"))
        for (phase in listOf("blocked", "dns", "connect", "send", "receive", "ssl")) {
            assertEquals("$phase was not measured, so it is the format's non-value", -1, timings.getInt(phase))
        }
    }

    @Test
    fun entriesAreOrderedByWhenEachCallStartedNotWhenItFinished() {
        // The recorder writes a sample when the call ends, so a slow call that started first arrives
        // second. A waterfall drawn in arrival order puts the long bar after the short one and the
        // document stops describing what happened.
        val early = sample().copy(startedAtEpochMs = 1_800_000_000_000L, waitMs = 5_000, status = 200)
        val late = sample().copy(startedAtEpochMs = 1_800_000_000_500L, waitMs = 100, status = 201)

        val entries = JSONObject(HarExport.from(listOf(late, early)))
            .getJSONObject("log").getJSONArray("entries")

        assertEquals(200, entries.getJSONObject(0).getJSONObject("response").getInt("status"))
        assertEquals(201, entries.getJSONObject(1).getJSONObject("response").getInt("status"))
        assertTrue(
            "the document starts at the earliest call",
            entries.getJSONObject(0).getString("startedDateTime") <
                entries.getJSONObject(1).getString("startedDateTime")
        )
    }
}
