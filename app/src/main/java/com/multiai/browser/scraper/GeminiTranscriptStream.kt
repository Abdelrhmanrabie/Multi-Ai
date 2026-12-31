package com.multiai.browser.scraper

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets

/**
 * r389: a long Gemini capture written to disk while it is read, instead of assembled in memory at the end.
 *
 * The r388 round put the budget in transcript characters and set it at 32,000,000. He asked for 100,000,000, and the
 * honest answer to that is not a bigger number: it is a different shape of writing. Until this round every page's
 * parsed turns were kept in a list, and at the end the whole conversation was joined into one Markdown string and
 * handed to the exporter. A hundred million characters held that way is two hundred megabytes of UTF-16 before the
 * join, twice that during it, and Android kills a background process long before then.
 *
 * So the turns are written as they are accepted. What stays in memory is one page - the page being parsed - plus the
 * one turn whose position is still undecided. The peak no longer depends on how long the conversation is; it depends
 * on how big one page is, which is what [PageDataLayer.MAX_PAYLOAD_CHARS] already guards.
 *
 * Three details are worth knowing before changing anything here.
 *
 * **The page order is not the file order.** The provider hands back the newest page first, and the file has to read
 * oldest first. Pages are therefore written in the order they arrive, each turn recording the page it belongs to,
 * and the final file is assembled at close by walking the pages backwards. That walk is a byte copy in [COPY_CHARS]
 * chunks, so it costs a buffer and no more.
 *
 * **The file exists from the first page.** It opens with [inProgressHeader], which says in words that the capture is
 * still running and that a file still carrying that header did not finish. A run that dies partway therefore leaves
 * something readable and honest rather than nothing, and the final header - written at close, when the page count,
 * the message count and the reason for stopping are all known - replaces it.
 *
 * **Turn numbers are assigned at close.** "### Turn 3" has to mean the third turn of the file, and the third turn of
 * the file is not known until the pages are in their final order. So the streamed blocks carry their body only and
 * the heading is written during the closing walk.
 *
 * The merge rules are [PageDataLayer.mergePages]'s, applied as pages arrive: a turn already accepted is dropped, and
 * a turn cut at a page boundary is kept once, in its longer form. That second rule is why the pages have to be
 * compared at the right end - a page arrives newest first, so the turn that meets the previous page is this page's
 * LAST turn against the previous page's FIRST, not the other way round. The difference from [mergePages] is the
 * dedupe memory: it keeps every accepted turn's full key, and this keeps a 64-bit hash of it, which is the whole
 * point of the round. Two different turns colliding on a 64-bit hash is a one-in-10^12 event at the
 * length of a conversation this app can hold, and the consequence would be one dropped turn, not a wrong file.
 */
class GeminiTranscriptStream private constructor(
    private val target: File,
    private val out: RandomAccessFile,
    private val bodyStart: Long
) {

    /** Where each written block's body starts in [target], in bytes. */
    private val blockStarts = ArrayList<Long>()

    /** How many bytes each block's body is. */
    private val blockLengths = ArrayList<Int>()

    /** The page each block belongs to, by index of the page in the order the pages were read. */
    private val blockPages = ArrayList<Int>()

    /**
     * r390: how many of each kind of part the accepted turns hold.
     *
     * Counted as turns are accepted because this class does not keep them - that is the whole point of it. A map of
     * a handful of small ints does not touch the memory promise, and it lets the file's header say what it holds on
     * this route too, instead of leaving the streamed capture as the one file that never mentions its parts.
     */
    private val partCounts = LinkedHashMap<String, Int>()

    /** Hashes of every turn already accepted, so a repeat of one is not written twice. */
    private val seen = HashSet<Long>()

    /**
     * r389a: the block index that is each page's head - its first written block - or -1 when the page wrote none.
     *
     * The head is where a page meets the page read before it, and it is the only block a boundary decision can ever
     * take back out of the file.
     */
    private val headBlocks = ArrayList<Int>()

    /** r389a: pages whose head block lost the boundary to the longer half on the older page. */
    private val headDropped = ArrayList<Boolean>()

    /**
     * r389a: the first turn of the page read most recently - the turn that sits at the boundary with the page
     * arriving next.
     *
     * Pages arrive newest first, so the boundary pair is the NEWER page's first turn and the OLDER page's last one.
     * Comparing the incoming page's first turn with the previous page's last turn - which is what r389 did - compares
     * two turns that are not adjacent in the conversation, and a turn cut at the boundary is then written twice.
     */
    private var previousHead: ExtractedMessage? = null

    /**
     * The turn whose place in the file is still undecided: the next accepted turn decides whether it is written, or
     * replaced by a longer version of itself that the next page begins with.
     */
    private var pending: ExtractedMessage? = null
    private var pendingPage = -1

    private var currentPage = -1
    private var finished = false

    /** Turns the file will hold: every block written, less the head blocks the boundary took back out. */
    val turns: Int
        get() = blockStarts.size - headDropped.count { it }

    /** Code blocks seen, for the database row's own count. */
    var codeBlocks: Int = 0
        private set

    /** The first [PREVIEW_CHARS] characters of the transcript, for the conversation row's preview. */
    var preview: String = ""
        private set

    /** The file the run is being written to. */
    val path: String get() = target.absolutePath

    /** Pages accepted so far. */
    val pages: Int get() = currentPage + 1

    /**
     * Takes one page, in the order it was read - newest page first.
     *
     * The merge is [PageDataLayer.mergePages] applied to a stream: a duplicate is skipped, and a turn cut at a page
     * boundary is kept once, in its longer form. The pair is decided before this page's first turn is written, at
     * the end where the two pages actually meet - this page's last turn against the previous page's first one.
     */
    fun acceptPage(messages: List<ExtractedMessage>) {
        currentPage++
        val pageIndex = currentPage
        headBlocks.add(-1)
        headDropped.add(false)

        // r389a: the boundary is decided before anything in this page is written, and on the pair that is actually
        // adjacent: the head of the page just read (newer, and already written) and the last turn of this one (older,
        // and not yet written). One of the two is a truncated half of a single turn, and the longer one is the turn.
        var skipTail = false
        val newerHead = previousHead
        val olderTail = messages.lastOrNull()
        if (newerHead != null && olderTail != null && PageDataLayer.continuesEachOther(newerHead, olderTail)) {
            if (PageDataLayer.turnText(olderTail).length > PageDataLayer.turnText(newerHead).length) {
                // This page carries the whole turn and the newer page's head is the truncated half, so that head
                // block comes out of the file. It is the first block of its page, which the closing walk can skip
                // without moving anything else.
                if (pageIndex > 0) {
                    headDropped[pageIndex - 1] = true
                    // It was counted when it was accepted and it is not in the file, so it comes back out of the
                    // count. Without this the header would describe a turn the reader cannot find.
                    countParts(newerHead, -1)
                }
            } else {
                // This page's last turn is the truncated half: it is never written, and because it is the page's
                // last message nothing already written has to move.
                skipTail = true
            }
        }

        var firstAccepted = -1
        for (index in messages.indices) {
            if (skipTail && index == messages.lastIndex) continue
            val message = messages[index]
            val key = turnHash(message)
            if (!seen.add(key)) continue
            if (firstAccepted < 0) firstAccepted = index
            countParts(message, +1)
            pending?.let { writeBlock(it, pendingPage) }
            pending = message
            pendingPage = pageIndex
        }
        // The next boundary compares against this page's head, or against nothing when the page contributed no turn.
        previousHead = if (firstAccepted >= 0) messages[firstAccepted] else null
    }

    /**
     * The header's Parts line for this file, or null when the turns carry no parts.
     *
     * The caller passes it to [close] inside the header it builds; the counts are final once [finish] has run.
     */
    fun partsNote(): String? = TranscriptExtractor.partsNoteForCounts(partCounts)

    private fun countParts(message: ExtractedMessage, sign: Int) {
        for (segment in message.segments) {
            val next = (partCounts[segment.type] ?: 0) + sign
            if (next <= 0) partCounts.remove(segment.type) else partCounts[segment.type] = next
        }
    }

    /** Writes the last undecided turn and reports how many turns the file holds. */
    fun finish(): Int {
        if (!finished) {
            pending?.let { writeBlock(it, pendingPage) }
            pending = null
            finished = true
        }
        return turns
    }

    /**
     * Writes the final header and puts the file in its real order, or leaves everything as it was.
     *
     * The body is copied from this file into a temporary one behind the header, pages walked backwards, headings
     * written as the copy goes - then the temporary file is renamed over the target, so a reader never sees half a
     * header over half a body. Returns false when the file could not be finished, in which case the caller keeps the
     * in-progress file as the evidence it is and does not present it as a transcript.
     */
    fun close(header: String): Boolean {
        if (!finished) finish()
        if (turns == 0) return false
        val temp = File(target.parentFile, target.name + TEMP_SUFFIX)
        return try {
            runCatching { out.fd.sync() }
            FileOutputStream(temp).use { sink ->
                sink.write(header.toByteArray(StandardCharsets.UTF_8))
                var number = 0
                for (page in currentPage downTo 0) {
                    for (index in blockStarts.indices) {
                        if (blockPages[index] != page) continue
                        // r389a: the head block of a page whose text the older page carries in full.
                        if (page >= 0 && page < headDropped.size && headDropped[page] &&
                            headBlocks[page] == index
                        ) {
                            continue
                        }
                        number++
                        if (number > 1) sink.write(SEPARATOR.toByteArray(StandardCharsets.UTF_8))
                        sink.write(("### Turn " + number + "\n\n").toByteArray(StandardCharsets.UTF_8))
                        copyBlock(sink, blockStarts[index], blockLengths[index])
                        // The whole-file formatter trims the transcript's trailing blank lines to one newline.
                        sink.write((if (number == turns) "\n" else "\n\n").toByteArray(StandardCharsets.UTF_8))
                    }
                }
            }
            runCatching { out.close() }
            if (temp.renameTo(target)) {
                true
            } else {
                target.delete()
                temp.renameTo(target)
            }
        } catch (error: Throwable) {
            runCatching { out.close() }
            runCatching { temp.delete() }
            false
        }
    }

    /**
     * Stops writing. [delete] is for a run that wrote nothing: an empty in-progress file is not evidence of anything
     * and would only be found later as a mystery.
     */
    fun abort(delete: Boolean) {
        runCatching { out.fd.sync() }
        runCatching { out.close() }
        if (delete) runCatching { target.delete() }
    }

    private fun writeBlock(message: ExtractedMessage, page: Int) {
        val body = TranscriptExtractor.formatTurnBody(message).trimEnd()
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        blockStarts.add(out.filePointer)
        blockLengths.add(bytes.size)
        blockPages.add(page)
        if (page >= 0 && page < headBlocks.size && headBlocks[page] < 0) {
            headBlocks[page] = blockStarts.size - 1
        }
        out.write(bytes)
        codeBlocks += message.segments.count { it.type == "code" }
        if (preview.length < PREVIEW_CHARS) {
            preview += body.take(PREVIEW_CHARS - preview.length)
        }
    }

    private fun copyBlock(sink: FileOutputStream, start: Long, length: Int) {
        out.seek(start)
        val buffer = ByteArray(minOf(COPY_CHARS, maxOf(1, length)))
        var remaining = length
        while (remaining > 0) {
            val read = out.read(buffer, 0, minOf(buffer.size, remaining))
            if (read <= 0) break
            sink.write(buffer, 0, read)
            remaining -= read
        }
    }

    /**
     * A 64-bit FNV-1a hash of the turn's identity: its role and every segment's type and text.
     *
     * The same identity [PageDataLayer.turnKey] builds as a string, without keeping the string. Kept as a hash so
     * remembering every accepted turn costs eight bytes instead of its own text.
     */
    private fun turnHash(message: ExtractedMessage): Long {
        var hash = FNV_OFFSET
        fun mix(text: String) {
            for (index in 0 until text.length) {
                hash = hash xor text[index].code.toLong()
                hash *= FNV_PRIME
            }
            hash = hash xor SEPARATOR_SEED
            hash *= FNV_PRIME
        }
        mix(message.role)
        message.segments.forEach { segment ->
            mix(segment.type)
            mix(segment.content)
        }
        return hash
    }

    companion object {

        /** What the whole-file formatter puts between two turn blocks. */
        const val SEPARATOR = "---\n\n"

        /** How much is copied per read at close. One buffer, whatever the transcript's size. */
        const val COPY_CHARS = 64 * 1024

        const val TEMP_SUFFIX = ".tmp"

        /** How much of the first turns is kept for the conversation row's preview. */
        const val PREVIEW_CHARS = 500

        private const val FNV_OFFSET = -3750763034362895579L
        private const val FNV_PRIME = 1099511628211L
        private const val SEPARATOR_SEED = 0x1FL

        /**
         * Opens the file the run is written to, or returns null when it cannot be created.
         *
         * Null is not a failure of the capture: the caller falls back to the r388 shape, which builds the transcript
         * in memory at the end. A phone with a full disk should lose the memory saving, not the capture.
         */
        fun open(directory: File, fileName: String, providerLabel: String): GeminiTranscriptStream? {
            runCatching { if (!directory.isDirectory) directory.mkdirs() }
            if (!directory.isDirectory) return null
            val target = File(directory, fileName)
            return try {
                val handle = RandomAccessFile(target, "rw")
                handle.setLength(0L)
                handle.write(inProgressHeader(providerLabel).toByteArray(StandardCharsets.UTF_8))
                GeminiTranscriptStream(target, handle, handle.filePointer)
            } catch (error: Throwable) {
                runCatching { target.delete() }
                null
            }
        }

        /**
         * The header a run carries until it finishes.
         *
         * His condition, at 254683420: a file that is not the whole conversation has to say so. This one is not even
         * a conversation yet - it is the page-by-page read in progress - so it says that, says what order the turns
         * are in, and says that a file still carrying this text is one the app never finished.
         */
        fun inProgressHeader(providerLabel: String): String = buildString {
            appendLine("# Capture in progress - " + providerLabel)
            appendLine()
            appendLine("This file is being written while the conversation is read. The turns below are in the order")
            appendLine("the app read them, newest page first, and they carry no turn numbers yet.")
            appendLine()
            appendLine("If this text is still at the top of the file, the capture did not finish: the app stopped")
            appendLine("before it could write the final header. What follows is everything that had been read at that")
            appendLine("moment, and the older end of the conversation is missing.")
            appendLine()
            appendLine("---")
            appendLine()
        }
    }
}
