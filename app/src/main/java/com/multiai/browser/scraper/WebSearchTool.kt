package com.multiai.browser.scraper

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** One result line, as the model reads it. */
data class WebSearchHit(
    val title: String,
    val url: String,
    val snippet: String,
    /** True when the address could not be unwrapped and is the engine's own redirect link. */
    val urlWasWrapped: Boolean = false
)

/** What the engine answered, before anything is parsed. */
data class WebSearchFetch(val status: Int, val body: String)

/**
 * Where the tool gets its answer.
 *
 * The query arrives **already encoded** and ready to be appended to the engine's endpoint, so no
 * implementation can accidentally interpolate raw model text into a URL. A function rather than a client so a
 * test can answer without a network, which is the only way the failure paths get exercised at all.
 */
fun interface WebSearchTransport {
    suspend fun search(encodedQuery: String): WebSearchFetch
}

/**
 * The query, as it may go on the wire.
 *
 * Model-authored text: capped so a model cannot make the app build a 40KB URL, encoded so nothing in it can
 * become a second parameter or a fragment, and refused when there is nothing to search for. It never becomes a
 * file path and it is never concatenated unescaped.
 */
object WebSearchQuery {

    const val MAX_CHARS = 200

    /** The encoded query, or null when it must be refused. */
    fun encode(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val capped = if (trimmed.length > MAX_CHARS) trimmed.substring(0, MAX_CHARS) else trimmed
        return try {
            URLEncoder.encode(capped, "UTF-8")
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * Bing's server-rendered result page, read with string scanning.
 *
 * Two markers carry the whole parse: `<li class="b_algo"` opens a result and `class="b_lineclamp` (or the
 * `b_caption` around it) holds its one-line snippet. The result address is usually wrapped in
 * `https://www.bing.com/ck/a?...&u=a1<base64url>`, and the wrapper is the fragile half of this file: if its
 * shape changes the address is kept as-is and flagged, because a result with an ugly link can still be opened
 * and a dropped result cannot be recovered.
 *
 * Verified against a live page on 2026-12-22 (10 `b_algo` blocks, 10 `b_caption` snippets); see NOTES.md.
 */
object BingSearchParser {

    private const val BLOCK_MARKER = "<li class=\"b_algo\""
    private const val BLOCK_CAP = 40_000
    private const val SNIPPET_MARKER = "class=\"b_lineclamp"

    fun parse(html: String, maxResults: Int, maxSnippetChars: Int = 200): List<WebSearchHit> {
        val hits = ArrayList<WebSearchHit>()
        var from = 0
        while (hits.size < maxResults) {
            val start = html.indexOf(BLOCK_MARKER, from)
            if (start < 0) break
            val next = html.indexOf(BLOCK_MARKER, start + BLOCK_MARKER.length)
            val end = if (next < 0) minOf(html.length, start + BLOCK_CAP) else next
            if (end <= start) break
            val block = html.substring(start, end)
            from = end
            val hit = parseBlock(block, maxSnippetChars) ?: continue
            hits.add(hit)
        }
        return hits
    }

    /**
     * The real address behind a result link.
     *
     * Returns the address and whether it is still the engine's wrapper. Never throws and never returns an
     * empty string for a link that was there.
     */
    fun unwrapUrl(href: String): Pair<String, Boolean> {
        val link = href.trim()
        if (link.isEmpty()) return "" to false
        val looksWrapped = link.contains("/ck/") || link.contains("ck/a?")
        if (!looksWrapped) return link to false

        val marker = "u=a1"
        val at = link.indexOf(marker)
        if (at < 0) return link to true
        val start = at + marker.length
        val end = link.indexOf('&', start).let { if (it < 0) link.length else it }
        if (end <= start) return link to true

        val raw = link.substring(start, end).replace('-', '+').replace('_', '/')
        val padded = raw + "=".repeat((4 - raw.length % 4) % 4)
        val decoded = try {
            String(java.util.Base64.getDecoder().decode(padded), Charsets.UTF_8)
        } catch (e: Exception) {
            return link to true
        }
        if (!decoded.startsWith("http://") && !decoded.startsWith("https://")) return link to true
        return decoded to false
    }

    private fun parseBlock(block: String, maxSnippetChars: Int): WebSearchHit? {
        val heading = block.indexOf("<h2")
        if (heading < 0) return null
        val anchor = block.indexOf("<a ", heading)
        if (anchor < 0) return null
        val hrefAt = block.indexOf("href=\"", anchor)
        if (hrefAt < 0) return null
        val hrefEnd = block.indexOf('"', hrefAt + 6)
        if (hrefEnd < 0) return null
        val href = block.substring(hrefAt + 6, hrefEnd)
        val textAt = block.indexOf('>', hrefEnd)
        if (textAt < 0) return null
        val textEnd = block.indexOf("</a>", textAt)
        if (textEnd < 0) return null

        val title = clean(block.substring(textAt + 1, textEnd))
        if (title.isEmpty()) return null
        val (url, wrapped) = unwrapUrl(href)
        if (url.isEmpty()) return null
        return WebSearchHit(title = title, url = url, snippet = snippetOf(block, maxSnippetChars), urlWasWrapped = wrapped)
    }

    private fun snippetOf(block: String, maxSnippetChars: Int): String {
        val marker = block.indexOf(SNIPPET_MARKER)
        var body: String? = null
        if (marker >= 0) {
            val open = block.indexOf('>', marker)
            val close = block.indexOf("</p>", open)
            if (open >= 0 && close > open) body = block.substring(open + 1, close)
        }
        if (body == null) {
            val caption = block.indexOf("b_caption")
            if (caption >= 0) {
                val paragraph = block.indexOf("<p", caption)
                if (paragraph >= 0) {
                    val open = block.indexOf('>', paragraph)
                    val close = block.indexOf("</p>", open)
                    if (open >= 0 && close > open) body = block.substring(open + 1, close)
                }
            }
        }
        return clean(body.orEmpty()).take(maxSnippetChars)
    }

    /** Tags out, entities in, whitespace collapsed. The model reads this as a sentence, not as markup. */
    fun clean(raw: String): String {
        var text = raw.replace(TAG, " ")
        text = text
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
        text = NUMERIC_ENTITY.replace(text) { match ->
            runCatching { String(Character.toChars(match.groupValues[1].toInt())) }.getOrDefault(" ")
        }
        return text.replace(WHITESPACE, " ").trim()
    }

    private val TAG = Regex("<[^>]*>")
    private val WHITESPACE = Regex("\\s+")
    private val NUMERIC_ENTITY = Regex("&#(\\d{1,6});")
}

/**
 * The second in-page tool: a web search the page's model cannot do for itself.
 *
 * No key, no account, no signup: it fetches a server-rendered result page and reads it. Everything about it is
 * bounded on purpose - one argument, a capped query, at most five results, a hard character cap on the whole
 * payload - because a tool that returns 50KB of HTML eats the context window it was meant to help.
 *
 * Every failure is named and none of them looks like success: an empty result list is `no_results`, a bot
 * check is `captcha`, a refusal is `refused`, an empty body is `empty_body`, a thrown transport is `timeout` or
 * `unavailable`. The result text is a JSON object with an `error.code` the model can read and repeat.
 */
class WebSearchTool(
    private val transport: WebSearchTransport,
    private val maxResults: Int = 5,
    private val maxPayloadChars: Int = 4000
) : ToolExecutor {

    override val definition: ToolDefinition = ToolDefinition(
        name = NAME,
        description = "Search the web and get up to five results, each with a title, an address and one line " +
            "of what it says. Read-only: it cannot open a page, click, type, download or change anything.",
        parametersJson = """{"type":"object","properties":{"query":{"type":"string","description":"What to search for."}},"required":["query"],"additionalProperties":false}"""
    )

    override suspend fun execute(call: ToolCall): ToolResult {
        val raw = try {
            JSONObject(call.argumentsJson).opt("query")
        } catch (e: Exception) {
            null
        }
        if (raw !is String) {
            return failure(call, "bad_arguments", "The search needs one argument, \"query\", written as text.")
        }
        val query = raw.trim()
        val encoded = WebSearchQuery.encode(query)
            ?: return failure(call, "empty_query", "The search query was empty, so nothing was searched.")

        val fetch = try {
            transport.search(encoded)
        } catch (e: java.io.InterruptedIOException) {
            return failure(call, "timeout", "The search engine did not answer in time.")
        } catch (e: Exception) {
            return failure(call, "unavailable", "The search engine could not be reached.")
        }

        when (fetch.status) {
            429 -> return failure(call, "rate_limited", "The search engine is rate limiting this device.")
            403, 202 -> return failure(call, "refused", "The search engine refused the request.")
            in 200..299 -> Unit
            else -> return failure(call, "unavailable", "The search engine answered HTTP " + fetch.status + ".")
        }
        if (fetch.body.isBlank()) {
            return failure(call, "empty_body", "The search engine answered with nothing.")
        }
        if (looksLikeChallenge(fetch.body)) {
            return failure(call, "captcha", "The search engine answered with a bot check instead of results.")
        }

        val hits = BingSearchParser.parse(fetch.body, maxResults)
        if (hits.isEmpty()) {
            return failure(call, "no_results", "The search returned no results for that query.")
        }

        val payload = JSONObject().apply {
            put("query", query.take(WebSearchQuery.MAX_CHARS))
            put(
                "results",
                JSONArray().apply {
                    hits.forEach { hit ->
                        put(
                            JSONObject().apply {
                                put("title", hit.title)
                                put("url", hit.url)
                                put("snippet", hit.snippet)
                                if (hit.urlWasWrapped) put("wrapped_link", true)
                            }
                        )
                    }
                }
            )
        }.toString()

        val bounded = if (payload.length <= maxPayloadChars) payload else trimToCap(payload, hits, query, maxPayloadChars)
        return ToolResult(
            callId = call.id,
            name = call.name,
            ok = true,
            text = bounded,
            summary = "Searched the web for \"" + query + "\" and found " + hits.size + " results."
        )
    }

    /** Drops results from the end until the payload fits. The first result is the one worth keeping. */
    private fun trimToCap(payload: String, hits: List<WebSearchHit>, query: String, cap: Int): String {
        var count = hits.size - 1
        while (count > 0) {
            val candidate = JSONObject().apply {
                put("query", query.take(WebSearchQuery.MAX_CHARS))
                put(
                    "results",
                    JSONArray().apply {
                        hits.take(count).forEach { hit ->
                            put(
                                JSONObject().apply {
                                    put("title", hit.title)
                                    put("url", hit.url)
                                    put("snippet", hit.snippet)
                                    if (hit.urlWasWrapped) put("wrapped_link", true)
                                }
                            )
                        }
                    }
                )
            }.toString()
            if (candidate.length <= cap) return candidate
            count--
        }
        return payload.take(cap)
    }

    private fun failure(call: ToolCall, code: String, message: String): ToolResult = ToolResult(
        callId = call.id,
        name = call.name,
        ok = false,
        text = JSONObject().apply {
            put(
                "error",
                JSONObject().apply {
                    put("code", code)
                    put("message", message)
                }
            )
        }.toString(),
        summary = message,
        error = code
    )

    private fun looksLikeChallenge(body: String): Boolean {
        val lower = body.lowercase()
        return CHALLENGE_MARKERS.any { lower.contains(it) }
    }

    companion object {
        const val NAME = "web_search"

        /**
         * Phrases that only appear on a bot check, not in a result.
         *
         * Deliberately narrow: a results page can legitimately contain the word "captcha" in a snippet, and
         * turning a good page into a named failure would be the same mistake in the other direction.
         */
        private val CHALLENGE_MARKERS = listOf(
            "verifying your browser",
            "verify you are human",
            "unusual traffic from your",
            "are you a robot",
            "id=\"captcha\""
        )
    }
}

/**
 * The real engine: one unauthenticated GET, no key and no account.
 *
 * The endpoint is the server-rendered result page, not an API, which is why the parser is the fragile part and
 * why the failure codes exist. A `User-Agent` is sent because the page is not meant for a bare client, and the
 * query arrives already encoded from [WebSearchQuery].
 *
 * Verified on 2026-12-22: HTTP 200, 10 result blocks, from a datacenter IP. DuckDuckGo's html endpoint was
 * checked the same day and answered 202 with a bot check, so it is not used; see NOTES.md.
 */
class BingWebSearchTransport(
    private val client: OkHttpClient,
    private val endpoint: String = ENDPOINT
) : WebSearchTransport {

    override suspend fun search(encodedQuery: String): WebSearchFetch = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(endpoint + encodedQuery)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml")
            .header("Accept-Language", "en-US,en;q=0.9")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            WebSearchFetch(status = response.code, body = response.body?.string().orEmpty())
        }
    }

    companion object {
        const val ENDPOINT = "https://www.bing.com/search?q="

        /** A phone's own user agent, because the page is a browser page and not an API. */
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}
