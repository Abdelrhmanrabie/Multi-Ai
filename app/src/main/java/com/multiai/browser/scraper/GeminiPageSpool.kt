package com.multiai.browser.scraper

import android.content.Context
import java.io.File

/**
 * r386: the pages of a Gemini conversation, written to disk as each one arrives.
 *
 * Why this exists: a seven-month conversation is not one request. It is pages, and a page-by-page read that keeps
 * everything in memory until the last page loses all of it to a process death, an out-of-memory kill or a crash in
 * the middle. The whole point of paging was that a stop costs the tail rather than everything, so the bytes have to
 * reach the disk before the next page is asked for.
 *
 * One line per page, holding that page's own payload exactly as the page script produced it - a JSON array of the
 * `wrb.fr` frame bodies, which is the same string [PageDataLayer.readGeminiPages] already parses. Nothing is
 * re-serialised, so a recovered page parses through the same reader a live one does.
 *
 * `JSON.stringify` escapes newlines, so a payload is one line by construction; a file that has more lines than pages
 * therefore means something wrote into it that was not a page, and [readPages] keeps every non-blank line rather than
 * trying to be clever about it.
 *
 * **Not done here:** nothing assembles a leftover spool yet. A run that ends - at the provider's end signal, at a
 * budget, on a cancel, on a failure - builds its transcript and deletes its spool, so the spool only survives a
 * process death, and today that file is evidence rather than a capture the app will list. Named rather than hidden.
 */
object GeminiPageSpool {

    /** The spool for one run, under the same directory the scroll capture's spools live in. */
    fun file(context: Context, timestampMs: Long): File =
        File(File(context.filesDir, "transcripts"), "gemini-pages-" + timestampMs + ".jsonl")

    /** Appends one page. A write that fails must not end a capture, so the caller may ignore the result. */
    fun append(file: File, payload: String) {
        file.parentFile?.mkdirs()
        file.appendText(payload + "\n", Charsets.UTF_8)
    }

    /** Every page the spool holds, oldest request first. */
    fun readPages(file: File): List<String> =
        runCatching {
            file.takeIf { it.exists() }?.readLines(Charsets.UTF_8)?.filter { it.isNotBlank() }.orEmpty()
        }.getOrDefault(emptyList())

    /** How many pages the spool holds, for a recovery path that does not need the text. */
    fun pageCount(file: File): Int = readPages(file).size

    fun delete(file: File) {
        runCatching { file.delete() }
    }
}
