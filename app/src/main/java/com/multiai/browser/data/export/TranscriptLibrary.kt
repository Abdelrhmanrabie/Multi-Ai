package com.multiai.browser.data.export

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.time.OffsetDateTime

/**
 * r367: the saved captures, made findable. r369: through an index on disk. r370: and the index holds locators, not
 * text.
 *
 * The app writes one transcript per capture (a `# Title`, a metadata block, then `### Turn N` blocks with a
 * `**User**` / `**Assistant**` line, as [com.multiai.browser.scraper.TranscriptExtractor.formatTranscriptHeader] and
 * `formatTurnBlock` write them). This object parses those files into turns and searches them.
 *
 * **What it is grounded in.** The turn model is the shape both exporter projects use and the shape our writer emits:
 * `Pionxzh/chatgpt-exporter` (MIT, `84952cf52baef55e8d8d003650331edcfe1fcab2`) branches on the role at
 * `src/exporter/markdown.ts:165`; `revivalstack/ai-chat-exporter` (MIT, `24cde81ce7a8fe63ea97165bbf6d7d20b925ffce`)
 * normalises the same way at `ai-chat-exporter.user.js:677-680`. Neither has a search feature; the search is ours.
 *
 * The r370 shape - an index that stores *where* a turn is and reads the text only when it is needed - is the design
 * `universal-ctags/ctags` (`30e86c5b4393067df66924d54f87fbac001ecd93`, GPL-2.0) has used for decades: a tags file
 * holds the file name and a locator ("A decimal line number", `man/tags.5.rst.in:163`; the editor then positions the
 * cursor at it, `:176`), never the tagged text. No code was copied - the reference is the shape.
 *
 * **What the index holds.** Per capture: the path, its [Key] (size and modified time), the header fields, the declared
 * message count, the file's own lost-pages note (r376) and the term sketch (r379). Per turn: the turn number, the
 * role, the line the `### Turn N` heading sits on, and the **byte range of the turn's body in the file**. No turn text,
 * at any point, which is what keeps the index small: a turn costs about forty bytes of numbers instead of its body.
 *
 * **How a search finds a match without the text in memory.** Each capture file is read once, sequentially, one line at
 * a time, and each line is matched only against the turn whose byte range it falls in. Memory is one line plus a
 * handful of flags per query, whatever the size of the conversation. A match keeps only the matching line as its
 * snippet, and opening a match reads exactly that turn's byte range back with [turnText].
 *
 * **What it costs.** The worst case is a query that matches nothing, and since r379 it is not every capture: one
 * whose sketch rejects the query is not read, which is about six in seven of them for a word the library does not
 * hold (r382's simulation), so 300 captures of 40 KB cost about 1.6 MB per query instead of 12 MB. A query that
 * matches everywhere stops at the result limit. The index is about 700 KB for those 300 captures against the 12 MB
 * the r369 index held, and about 120 KB for one 2M-word conversation. The dialog debounces typing and says so.
 */
object TranscriptLibrary {

    /** How many of the newest captures are indexed. Beyond this the oldest are not searched, and the screen says so. */
    const val MAX_CAPTURES = 500

    /** How many matches one search returns before it says it stopped. */
    const val DEFAULT_RESULT_LIMIT = 50

    /** How much text either side of a match the result line shows. */
    const val SNIPPET_RADIUS = 60

    /** The index file, written beside the captures. The leading dot keeps it out of a `.md` listing. */
    const val INDEX_FILE_NAME = ".multiai-index.tsv"

    /**
     * The index's own version. r370 changed the record shape, so an r369 index is rebuilt rather than misread. r376
     * added the capture's own lost-pages note to the record, so a v2 index is rebuilt for the same reason: an index
     * that cannot say whether a file is partial must not be read as saying it is complete. r379 added the capture's
     * term sketch, which is what lets a search skip a file it does not need to read. r382 changed what the sketch means
     * - it holds the three-character pieces of the words now, not the words - so a v4 sketch is rebuilt rather than
     * read as a sketch of pieces, which would reject a word the file holds.
     */
    const val INDEX_VERSION = 5

    /** A turn larger than this is not read back into a single string; the search still matches inside it. */
    const val MAX_TURN_BYTES = 16L * 1024L * 1024L

    private const val INDEX_HEADER = "MULTIAI-INDEX"
    private const val RECORD_CAPTURE = "C"
    private const val RECORD_TURN = "T"
    private const val RECORD_END = "E"
    private const val TURN_HEADING = "### Turn "
    /** r376: the marker every header note line carries, the one the r361 boundary notes and r375's use. */
    private const val NOTE_MARKER = "> **Note:** "
    /** r378: the first metadata field the header writer emits, which is where the header's note block ends. */
    private const val PROVIDER_FIELD = "- **Provider**: "
    private const val ROLE_USER_LINE = "**User**"
    private const val ROLE_ASSISTANT_LINE = "**Assistant**"
    private const val SEPARATOR = "---"
    private const val NEWLINE = '\n'.code.toByte()

    /**
     * One turn, as a place in a file.
     *
     * [byteStart] and [byteEnd] are byte offsets into the file's UTF-8 bytes: [byteStart] is the first byte of the
     * turn's body, [byteEnd] is one past its last byte. Bytes rather than characters because the reader seeks with
     * [RandomAccessFile]; a character offset would need the whole file decoded to be useful.
     */
    data class Turn(
        val index: Int,
        val role: String,
        val headingLine: Int,
        val byteStart: Long,
        val byteEnd: Long
    )

    /** One saved capture, as the file itself describes it. */
    data class Capture(
        val path: String,
        val title: String,
        val provider: String,
        val sourceUrl: String,
        val extractedAtEpochMs: Long?,
        val declaredMessageCount: Int,
        val turns: List<Turn>,
        /** The file's size and modified time when this capture was read, or null when the file could not be stat'ed. */
        val key: Key? = null,
        /**
         * r376: the lost-pages sentence this file's own header carries, or null when it carries none.
         *
         * Null means the file says nothing about lost pages. It does not mean the capture is complete: a file
         * written before r375 has no note and one written after it only has a note when a page was lost, and nothing
         * in a file distinguishes those two. Every reader of this field therefore adds a warning and never claims
         * completeness.
         */
        val partialNote: String? = null,
        /**
         * r379: the words this capture holds, as a sketch the search can test before reading the file. r382: the
         * sketch answers for any part of a word, so a partial-word query is not rejected by it. Null when the
         * file could not be sketched (or the index was written before this round), and a null sketch only ever costs
         * the search a read, never an answer.
         */
        val sketch: TermSketch? = null
    )

    /** One turn that matched, with the line to open at and the sentence to show beside it. */
    data class Match(
        val capture: Capture,
        val turn: Turn,
        val snippet: String,
        val matchStartInSnippet: Int
    ) {
        /** The 1-based line of the turn's `### Turn N` heading: this is where a reader opens the file. */
        val lineInFile: Int get() = turn.headingLine
    }

    /** What one search found, and enough about the search to say honestly when it found nothing. */
    data class Result(
        val query: String,
        val providerFilter: String?,
        val capturesSearched: Int,
        val turnsSearched: Int,
        val matches: List<Match>,
        val truncated: Boolean,
        val cappedAt: Int?,
        /** Files that could not be read this search. The sentence says so instead of counting them as searched. */
        val unreadable: Int = 0,
        /** Captures whose file changed since it was indexed, and so were re-read for this search. */
        val reRead: Int = 0,
        /**
         * r372: captures whose header claims more turns than the file holds - a write that was interrupted, a disk
         * that filled, a payload that arrived in pieces. They are still searchable; the sentence says they are short.
         */
        val incomplete: Int = 0,
        /**
         * r376: captures whose own file says pages of it could not be read. Counted with the same predicate the
         * result row uses, so the sentence and the rows cannot disagree.
         */
        val partial: Int = 0,
        /**
         * r379: captures whose own sketch proved they cannot contain the query's words, so they were not read. The
         * result is what it would have been without the sketch - a capture that holds any part of a query word always
         * passes (r382) - so this is a count of work avoided, not of anything left out.
         */
        val skipped: Int = 0
    ) {

        val isEmpty: Boolean get() = matches.isEmpty()

        /**
         * The one sentence the screen shows above the results.
         *
         * An empty search says what was searched - how many captures, how many turns, which provider filter, and
         * whether the capture cap or an unreadable file limited it - because "no results" alone leaves the person
         * wondering whether the app searched anything at all.
         */
        fun sentence(): String {
            if (query.isBlank()) {
                return "Type a word, or a phrase in quotes, to search the saved captures."
            }
            val searched = plural(capturesSearched, "saved capture", "saved captures") + " (" +
                plural(turnsSearched, "turn", "turns") + ")"
            val filter = providerFilter?.takeIf { it.isNotBlank() }?.let { " from " + it }.orEmpty()
            val capped = cappedAt?.let {
                " Only the newest " + it + " captures are indexed, so older ones were not searched."
            }.orEmpty()
            val unreadableClause = when {
                unreadable <= 0 -> ""
                unreadable == 1 -> " 1 file could not be read, so it was not searched."
                else -> " " + unreadable + " files could not be read, so they were not searched."
            }
            val incompleteClause = when {
                incomplete <= 0 -> ""
                incomplete == 1 -> " 1 saved capture is incomplete: its header claims more turns than the file holds."
                else -> " " + incomplete + " saved captures are incomplete: their headers claim more turns than " +
                    "the files hold."
            }
            val partialClause = when {
                partial <= 0 -> ""
                partial == 1 -> " 1 saved capture is missing pages: its file says some pages could not be read."
                else -> " " + partial + " saved captures are missing pages: their files say some pages could not " +
                    "be read."
            }
            return if (isEmpty) {
                "Nothing in the " + searched + filter + " matched \"" + query.trim() + "\"." + capped +
                    unreadableClause + incompleteClause + partialClause
            } else {
                val found = plural(matches.size, "match", "matches") + " in " +
                    plural(matches.map { it.capture.path }.distinct().size, "capture", "captures") +
                    " (" + plural(turnsSearched, "turn", "turns") + " searched)" +
                    if (truncated) ", showing the first " + matches.size else ""
                found + "." + capped + unreadableClause + incompleteClause + partialClause
            }
        }
    }

    /**
     * What one open produced, and what it cost.
     *
     * [reindexed] and [reused] are the cost in the only unit that matters for the claim "a capture whose file is
     * unchanged is not re-parsed": how many files this open read, and how many it took from the index.
     */
    data class Index(
        val captures: List<Capture>,
        val cappedAt: Int?,
        val rebuilt: Boolean = false,
        val reindexed: Int = 0,
        val reused: Int = 0,
        val unreadable: Int = 0
    )

    /**
     * The key a capture file is cached under: its size and its modified time.
     *
     * Why that is enough: this app never edits a capture in place - every capture writes a new timestamped file - so a
     * changed capture is a new path, and size plus mtime only has to catch an edit made by something else (a file
     * manager, a sync tool). Both change on any ordinary rewrite; a rewrite that preserves both would have to write
     * the same number of bytes and then restore the timestamp, which is the one case this key does not catch and the
     * report names. The alternative - hashing every file - reads every file on every open, which is the cost the
     * index exists to remove.
     */
    data class Key(val size: Long, val modifiedMs: Long) {
        companion object {
            fun of(file: File) = Key(size = file.length(), modifiedMs = file.lastModified())
        }
    }

    /**
     * The captures in [directory], newest first, read through the index.
     *
     * A capture whose file is unchanged since the index was written is taken from the index; one that changed or is
     * new is parsed and the index is rewritten once for the whole open. A null or missing directory is an empty index
     * rather than an error: a person who has never captured anything should read "nothing matched", not a failure.
     */
    fun load(
        directory: File?,
        maxCaptures: Int = MAX_CAPTURES,
        indexFile: File? = null
    ): Index {
        if (directory == null || !directory.isDirectory) return Index(emptyList(), null)
        val files = directory.listFiles { file -> file.isFile && file.name.endsWith(".md", ignoreCase = true) }
            ?: return Index(emptyList(), null)
        val newestFirst = files.sortedByDescending { it.lastModified() }
        val capped = newestFirst.size > maxCaptures
        val chosen = newestFirst.take(maxCaptures)
        val target = indexFile ?: File(directory, INDEX_FILE_NAME)

        // A missing, corrupt, truncated or foreign-version index reads as null, and null means rebuild. The index is
        // never trusted into an answer it cannot support.
        val cached = readIndex(target)
        val known = cached?.associateBy { it.capture.path } ?: emptyMap()

        var reindexed = 0
        var reused = 0
        var unreadable = 0
        val captures = mutableListOf<Capture>()
        for (file in chosen) {
            val key = Key.of(file)
            val hit = known[file.absolutePath]
            if (hit != null && hit.key == key) {
                captures.add(hit.capture)
                reused++
                continue
            }
            val parsed = runCatching { parse(file.absolutePath, file.readText()) }.getOrNull()
            if (parsed == null) {
                unreadable++
                continue
            }
            captures.add(parsed)
            reindexed++
        }
        captures.sortWith(compareByDescending<Capture> { it.extractedAtEpochMs ?: Long.MIN_VALUE }.thenBy { it.path })

        val stale = cached == null || cached.size != captures.size
        if (cached == null || stale || reindexed > 0) {
            writeIndex(target, captures)
        }
        return Index(
            captures = captures,
            cappedAt = if (capped) maxCaptures else null,
            rebuilt = cached == null,
            reindexed = reindexed,
            reused = reused,
            unreadable = unreadable
        )
    }

    /**
     * r372: whether a saved capture's header promises more turns than its file holds.
     *
     * The header is written before the turns, so a write that is interrupted - a kill, a full disk, a payload that
     * arrived in pieces - leaves a file whose first lines claim the whole conversation and whose body stops part way.
     * Nothing else notices that: the file is valid Markdown, it parses, and it is searchable. This is the check that
     * stops such a file from reading as a complete capture. A header with no count at all claims nothing, so it is not
     * called incomplete on that basis.
     */
    fun isIncomplete(capture: Capture): Boolean =
        capture.declaredMessageCount > capture.turns.size

    /** r376: whether this capture's own file says pages of it could not be read. */
    fun isPartial(capture: Capture): Boolean = capture.partialNote != null

    /**
     * r376: the one sentence that says why a capture is short, from the file, or null when the file says nothing.
     *
     * The row and the search sentence both come through here (the row shows this text, the search counts
     * [isPartial]), so the two cannot disagree about which captures are short. The file's own note wins because it
     * names the numbers; a header that claims more turns than the file holds is the r372 case and keeps its own
     * sentence.
     */
    fun shortfall(capture: Capture): String? = when {
        capture.partialNote != null -> capture.partialNote
        isIncomplete(capture) -> "incomplete: the header claims " + capture.declaredMessageCount +
            " turns and the file holds " + capture.turns.size
        else -> null
    }

    /**
     * r378: one `> **Note:** ` line from a capture's header.
     *
     * [aboveFields] is true when the line sits above the `- **Provider**:` field, which is where the writer puts the
     * one note it writes about the capture itself (`formatTranscriptHeader`); the chronological-order line, the
     * hydration summary and the integrity line are written below it, in the body's opening.
     */
    data class HeaderNote(val text: String, val aboveFields: Boolean)

    /**
     * r378: the note lines in a capture's header, in the order the file wrote them.
     *
     * Only the header is read - every line before the first `### Turn ` heading - so a turn that quotes one of these
     * sentences is never mistaken for the file's account of itself. The chronological-order line is returned too: it is
     * a header note, and deciding which notes mean something belongs to the reader that knows the sentences.
     */
    fun headerNotes(text: String): List<HeaderNote> {
        val notes = mutableListOf<HeaderNote>()
        var aboveFields = true
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith(TURN_HEADING)) break
            if (trimmed.startsWith(PROVIDER_FIELD)) aboveFields = false
            if (trimmed.startsWith(NOTE_MARKER)) notes.add(HeaderNote(trimmed.removePrefix(NOTE_MARKER), aboveFields))
        }
        return notes
    }

    /**
     * r376: the lost-pages note in one header line, or null.
     *
     * **What is accepted.** A line that starts with the header-note marker and whose text is the whole sentence
     * `N of M pages of this <provider> conversation could not be read, so turns may be missing from this file.`, with
     * `1 <= N <= M`. That sentence is the one r375 writes ([com.multiai.browser.scraper.PageDataLayer.lostPagesNote]),
     * so this reads the writer's own shape rather than an idea of it.
     *
     * **Why it cannot misfire on an ordinary transcript.** [parse] only looks for it in the header, which is every
     * line before the first `### Turn ` heading: the block the writer owns. A conversation's own text, including a
     * person pasting this very sentence into a chat, is after that heading and is never examined. The marker alone is
     * not enough either, because the app writes other `> **Note:**` lines (the chronological-order line, the r361
     * boundary notes), so the rest of the line has to be the sentence, numbers and all. A `> **Note:**` line with a
     * different sentence, or the same sentence with impossible numbers, is not a partial capture.
     */
    fun lostPagesNoteIn(line: String): String? {
        val trimmed = line.trim()
        if (!trimmed.startsWith(NOTE_MARKER)) return null
        val text = trimmed.removePrefix(NOTE_MARKER)
        val match = LOST_PAGES_NOTE.matchEntire(text) ?: return null
        val lost = match.groupValues[1].toIntOrNull() ?: return null
        val requested = match.groupValues[2].toIntOrNull() ?: return null
        if (requested < 1 || lost < 1 || lost > requested) return null
        return text
    }

    private val LOST_PAGES_NOTE = Regex(
        "^(\\d+) of (\\d+) pages of this .+ conversation could not be read, " +
            "so turns may be missing from this file\\.$"
    )

    /** One cached capture and the key it was stored under. */
    private data class Cached(val key: Key, val capture: Capture)

    /**
     * Read the index, or null when it cannot be trusted.
     *
     * Null for: no file, an unreadable file, a header that is not this build's, a record that does not parse, and a
     * file whose end marker is missing or whose count disagrees with the records before it - which is what a write
     * interrupted half way leaves behind. Every one of those rebuilds instead of answering from a partial index.
     */
    private fun readIndex(file: File): List<Cached>? {
        if (!file.isFile) return null
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        val lines = text.split('\n').filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        if (lines[0] != INDEX_HEADER + "\t" + INDEX_VERSION) return null
        val out = mutableListOf<Cached>()
        var current: Pair<Key, MutableList<Turn>>? = null
        var meta: Capture? = null
        var records = 0
        var endCount: Int? = null

        fun flush() {
            val open = current ?: return
            val base = meta ?: return
            out.add(Cached(open.first, base.copy(turns = open.second.toList())))
        }

        for (line in lines.drop(1)) {
            val fields = line.split('\t')
            when (fields.firstOrNull()) {
                RECORD_CAPTURE -> {
                    if (fields.size != 11) return null
                    flush()
                    records++
                    val size = fields[2].toLongOrNull() ?: return null
                    val modified = fields[3].toLongOrNull() ?: return null
                    val extracted = fields[4].toLongOrNull()
                    val declared = fields[7].toIntOrNull() ?: return null
                    meta = Capture(
                        path = unescape(fields[1]),
                        title = unescape(fields[6]),
                        provider = unescape(fields[5]),
                        sourceUrl = unescape(fields[8]),
                        extractedAtEpochMs = extracted,
                        declaredMessageCount = declared,
                        turns = emptyList(),
                        key = Key(size, modified),
                        partialNote = unescape(fields[9]).takeIf { it.isNotBlank() },
                        sketch = TermSketch.decode(fields[10])
                    )
                    current = Key(size, modified) to mutableListOf()
                }
                RECORD_TURN -> {
                    if (fields.size != 6) return null
                    val open = current ?: return null
                    val index = fields[1].toIntOrNull() ?: return null
                    val role = unescape(fields[2])
                    val heading = fields[3].toIntOrNull() ?: return null
                    val start = fields[4].toLongOrNull() ?: return null
                    val end = fields[5].toLongOrNull() ?: return null
                    open.second.add(
                        Turn(index = index, role = role, headingLine = heading, byteStart = start, byteEnd = end)
                    )
                }
                RECORD_END -> {
                    endCount = fields.getOrNull(1)?.toIntOrNull() ?: return null
                }
                else -> return null
            }
        }
        flush()
        if (endCount != records) return null
        return out
    }

    /**
     * Write the index beside the captures, through a temporary file and a rename.
     *
     * A crash or a kill half way leaves the temporary file, not a half-written index: the rename is what makes the
     * index appear, and [readIndex] refuses anything without its end marker anyway. Nothing here can fail the search:
     * an index that cannot be written costs the next open its speed, not its answer.
     */
    private fun writeIndex(file: File, captures: List<Capture>) {
        val text = buildString {
            appendLine(INDEX_HEADER + "\t" + INDEX_VERSION)
            for (capture in captures) {
                val key = capture.key ?: Key.of(File(capture.path))
                appendLine(
                    listOf(
                        RECORD_CAPTURE,
                        escape(capture.path),
                        key.size.toString(),
                        key.modifiedMs.toString(),
                        capture.extractedAtEpochMs?.toString().orEmpty(),
                        escape(capture.provider),
                        escape(capture.title),
                        capture.declaredMessageCount.toString(),
                        escape(capture.sourceUrl),
                        escape(capture.partialNote.orEmpty()),
                        capture.sketch?.encode().orEmpty()
                    ).joinToString("\t")
                )
                for (turn in capture.turns) {
                    appendLine(
                        listOf(
                            RECORD_TURN,
                            turn.index.toString(),
                            escape(turn.role),
                            turn.headingLine.toString(),
                            turn.byteStart.toString(),
                            turn.byteEnd.toString()
                        ).joinToString("\t")
                    )
                }
            }
            appendLine(RECORD_END + "\t" + captures.size)
        }
        val temp = File(file.parentFile ?: return, file.name + ".tmp")
        runCatching {
            temp.writeText(text, Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                file.delete()
                temp.renameTo(file)
            }
        }.onFailure { runCatching { temp.delete() } }
    }

    /** One field, on one line: the separator, the newline and the escape character itself are all escaped. */
    private fun escape(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\t", "\\t")
        .replace("\n", "\\n")
        .replace("\r", "\\r")

    private fun unescape(value: String): String {
        val out = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val character = value[index]
            if (character == '\\' && index + 1 < value.length) {
                when (value[index + 1]) {
                    't' -> out.append('\t')
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    '\\' -> out.append('\\')
                    else -> out.append(value[index + 1])
                }
                index += 2
            } else {
                out.append(character)
                index++
            }
        }
        return out.toString()
    }

    /**
     * Parse one capture file into its header and its turn locators.
     *
     * Null when the text holds no turn and no title at all - a file this reader does not recognise - so a stray `.md`
     * in the folder is skipped rather than listed as an empty conversation. The byte offsets are accumulated as the
     * lines are walked, so this is one pass over the text.
     */
    fun parse(path: String, text: String, withSketch: Boolean = true): Capture? {
        val lines = text.split('\n')
        // lineBytes[i] is the byte offset at which line i starts, and lineBytes[i + 1] - 1 is where its content ends.
        val lineBytes = LongArray(lines.size + 1)
        for (index in lines.indices) {
            lineBytes[index + 1] = lineBytes[index] + lines[index].toByteArray(Charsets.UTF_8).size + 1L
        }

        var title: String? = null
        var provider = ""
        var sourceUrl = ""
        var extractedAt: Long? = null
        var declared = 0
        var partialNote: String? = null
        val turns = mutableListOf<Turn>()

        var headingIdx: Int? = null
        var headingNumber = 0
        var role: String? = null
        val body = mutableListOf<Int>()

        fun closeTurn() {
            val head = headingIdx ?: return
            var from = 0
            var to = body.size - 1
            while (from <= to && lines[body[from]].isBlank()) from++
            while (to >= from && (lines[body[to]].isBlank() || lines[body[to]].trim() == SEPARATOR)) to--
            val start = if (from <= to) lineBytes[body[from]] else lineBytes[minOf(head + 1, lines.size)]
            val end = if (from <= to) lineBytes[body[to] + 1] - 1L else start
            turns.add(
                Turn(
                    index = headingNumber - 1,
                    role = role ?: "unknown",
                    headingLine = head + 1,
                    byteStart = start,
                    byteEnd = maxOf(start, end)
                )
            )
            body.clear()
            role = null
        }

        lines.forEachIndexed { lineIndex, rawLine ->
            val trimmed = rawLine.trimEnd().trim()
            if (trimmed.startsWith(TURN_HEADING)) {
                closeTurn()
                headingIdx = lineIndex
                headingNumber = trimmed.removePrefix(TURN_HEADING).trim().toIntOrNull() ?: (turns.size + 1)
                return@forEachIndexed
            }
            if (headingIdx == null) {
                when {
                    title == null && trimmed.startsWith("# ") -> title = trimmed.removePrefix("# ").trim()
                    trimmed.startsWith("- **Provider**: ") ->
                        provider = trimmed.removePrefix("- **Provider**: ").trim()
                    trimmed.startsWith("- **Source URL**: ") ->
                        sourceUrl = trimmed.removePrefix("- **Source URL**: ").trim()
                    trimmed.startsWith("- **Extracted**: ") ->
                        extractedAt = parseIso(trimmed.removePrefix("- **Extracted**: ").trim())
                    trimmed.startsWith("- **Messages**: ") ->
                        declared = leadingInt(trimmed.removePrefix("- **Messages**: ").trim())
                    // r376: the file's own account of what it lost. Only in the header, so a turn that quotes this
                    // sentence is never read as the capture's note.
                    partialNote == null && trimmed.startsWith(NOTE_MARKER) ->
                        partialNote = lostPagesNoteIn(trimmed)
                }
                return@forEachIndexed
            }
            // Inside a turn: the first role line decides the role, everything else is body.
            if (role == null && (trimmed == ROLE_USER_LINE || trimmed == ROLE_ASSISTANT_LINE)) {
                role = if (trimmed == ROLE_USER_LINE) "user" else "assistant"
                return@forEachIndexed
            }
            body.add(lineIndex)
        }
        closeTurn()

        if (title == null && turns.isEmpty()) return null
        return Capture(
            path = path,
            title = title ?: File(path).nameWithoutExtension,
            provider = provider,
            sourceUrl = sourceUrl,
            extractedAtEpochMs = extractedAt,
            declaredMessageCount = declared,
            turns = turns,
            key = runCatching { Key.of(File(path)) }.getOrNull(),
            partialNote = partialNote,
            sketch = if (withSketch) runCatching { TermSketch.of(text) }.getOrNull() else null
        )
    }

    /**
     * The text of one turn, read from the file at its byte range.
     *
     * This is the half of the design that keeps the index small: the text is where it always was, and one turn costs
     * one seek and one read. Null when the file has gone or the range no longer reads - which the caller shows as a
     * capture that could not be read, never as an empty turn.
     */
    fun turnText(capture: Capture, turn: Turn): String? {
        val length = turn.byteEnd - turn.byteStart
        if (length <= 0L) return ""
        if (length > MAX_TURN_BYTES) return null
        return runCatching {
            RandomAccessFile(capture.path, "r").use { file ->
                file.seek(turn.byteStart)
                val bytes = ByteArray(length.toInt())
                file.readFully(bytes)
                String(bytes, Charsets.UTF_8)
            }
        }.getOrNull()
    }

    /**
     * Split a query into the things every matching turn must contain.
     *
     * `"a phrase"` is one term and the quotes are not part of it; bare words are separate terms. All of them must be
     * in the same turn: "error" in one turn and "timeout" in another is not a match, because a result that opens at a
     * turn has to show both.
     */
    fun terms(query: String): List<String> {
        val out = mutableListOf<String>()
        val current = StringBuilder()
        var quoted = false
        for (character in query) {
            when {
                character == '"' -> {
                    if (quoted) {
                        val phrase = current.toString().trim()
                        if (phrase.isNotEmpty()) out.add(phrase)
                        current.setLength(0)
                        quoted = false
                    } else {
                        val word = current.toString().trim()
                        if (word.isNotEmpty()) out.add(word)
                        current.setLength(0)
                        quoted = true
                    }
                }
                character.isWhitespace() && !quoted -> {
                    val word = current.toString().trim()
                    if (word.isNotEmpty()) out.add(word)
                    current.setLength(0)
                }
                else -> current.append(character)
            }
        }
        val tail = current.toString().trim()
        if (tail.isNotEmpty()) out.add(tail)
        return out.distinct()
    }

    /**
     * Search [index] for [query].
     *
     * Matching is case-insensitive and streaming: each capture is read once, line by line, and a line is matched only
     * against the turn whose byte range it falls in. Nothing of a capture is held beyond one line, so the cost of a
     * search is time on disk, not memory. A capture whose file changed since it was indexed is re-read here rather
     * than trusted, and a capture whose file has gone is counted as unreadable so the sentence can say so.
     */
    fun search(
        index: Index,
        query: String,
        provider: String? = null,
        limit: Int = DEFAULT_RESULT_LIMIT
    ): Result {
        val wanted = terms(query)
        val filter = provider?.trim()?.takeIf { it.isNotEmpty() && !it.equals("all", ignoreCase = true) }
        val captures = index.captures.filter { capture ->
            filter == null || capture.provider.contains(filter, ignoreCase = true)
        }
        val turnsSearched = captures.sumOf { it.turns.size }
        val incomplete = captures.count { isIncomplete(it) }
        val partial = captures.count { isPartial(it) }
        // r379: the words a capture must hold to match. A quoted phrase contributes its own words, which is a weaker
        // condition than the phrase - so the sketch can only ever say "maybe" where the phrase does not occur, and the
        // streaming scan below still decides every match.
        val queryWords = wanted.flatMap { TermSketch.wordsOf(it) }.distinct()
        if (wanted.isEmpty()) {
            return Result(
                query = query,
                providerFilter = filter,
                capturesSearched = captures.size,
                turnsSearched = turnsSearched,
                matches = emptyList(),
                truncated = false,
                cappedAt = index.cappedAt,
                unreadable = index.unreadable,
                incomplete = incomplete,
                partial = partial,
                skipped = 0
            )
        }
        val matches = mutableListOf<Match>()
        var unreadable = index.unreadable
        var reRead = 0
        var truncated = false
        var skipped = 0
        for (capture in captures) {
            val file = File(capture.path)
            if (!file.isFile) {
                unreadable++
                continue
            }
            val key = Key.of(file)
            val changed = capture.key != null && capture.key != key
            // r379: a capture whose index entry is current and whose sketch rejects the query's words cannot match, so
            // it is not read at all. r382: the sketch answers for the pieces of a word, so a query that appears inside
            // a longer word is not rejected here. A changed capture is never skipped on the strength of the sketch in
            // the index: that sketch describes text the file no longer holds.
            if (!changed && queryWords.isNotEmpty() && capture.sketch != null &&
                !capture.sketch.mayContainAll(queryWords)
            ) {
                skipped++
                continue
            }
            val target = if (changed) {
                val fresh = runCatching { parse(capture.path, file.readText()) }.getOrNull()
                if (fresh == null) {
                    unreadable++
                    continue
                }
                reRead++
                fresh
            } else {
                capture
            }
            val scanned = scan(target, wanted, limit - matches.size)
            if (scanned.unreadable) {
                unreadable++
                continue
            }
            matches.addAll(scanned.matches)
            if (scanned.truncated) {
                truncated = true
                break
            }
        }
        return Result(
            query = query,
            providerFilter = filter,
            capturesSearched = captures.size,
            turnsSearched = turnsSearched,
            matches = matches,
            truncated = truncated,
            cappedAt = index.cappedAt,
            unreadable = unreadable,
            reRead = reRead,
            incomplete = incomplete,
            partial = partial,
            skipped = skipped
        )
    }

    /** What reading one capture produced. */
    private data class Scan(
        val matches: List<Match>,
        val truncated: Boolean,
        val unreadable: Boolean = false
    )

    /**
     * Read one capture line by line and match each line against the turn it falls in.
     *
     * The file is read in 8 KB blocks and split into lines by hand, because the byte offset of each line is what ties
     * it to a turn; a character-based reader would have to decode the whole file to know where a turn starts.
     */
    private fun scan(capture: Capture, wanted: List<String>, remaining: Int): Scan {
        val found = mutableListOf<Match>()
        var truncated = false
        val termsFound = BooleanArray(wanted.size)
        var snippetLine: String? = null
        var snippetAt = 0
        var turnIndex = 0
        var current: Turn? = null
        var consumed = 0L
        var lineStart = 0L
        val lineBuffer = ByteArrayOutputStream(512)

        fun closeTurn() {
            val turn = current ?: return
            if (termsFound.all { it }) {
                if (found.size >= remaining) {
                    truncated = true
                } else {
                    val line = snippetLine.orEmpty()
                    val (snippet, at) = snippetFor(line, snippetAt.coerceAtLeast(0), wanted.first())
                    found.add(Match(capture = capture, turn = turn, snippet = snippet, matchStartInSnippet = at))
                }
            }
            termsFound.fill(false)
            snippetLine = null
            snippetAt = 0
            current = null
        }

        fun handleLine(bytes: ByteArray, start: Long) {
            while (turnIndex < capture.turns.size && start >= capture.turns[turnIndex].byteEnd) {
                closeTurn()
                turnIndex++
            }
            val turn = capture.turns.getOrNull(turnIndex)
            current = if (turn != null && start >= turn.byteStart && start < turn.byteEnd) turn else null
            if (current == null) return
            val line = String(bytes, Charsets.UTF_8).trimEnd('\r')
            for (position in wanted.indices) {
                if (termsFound[position]) continue
                val at = line.indexOf(wanted[position], ignoreCase = true)
                if (at >= 0) {
                    termsFound[position] = true
                    if (position == 0 && snippetLine == null) {
                        snippetLine = line
                        snippetAt = at
                    }
                }
            }
        }

        val opened = runCatching {
            File(capture.path).inputStream().buffered().use { stream ->
                val block = ByteArray(8 * 1024)
                var stop = false
                while (!stop) {
                    val read = stream.read(block)
                    if (read < 0) break
                    var position = 0
                    while (position < read && !stop) {
                        val byte = block[position]
                        position++
                        if (byte == NEWLINE) {
                            handleLine(lineBuffer.toByteArray(), lineStart)
                            lineBuffer.reset()
                            consumed += 1L
                            lineStart = consumed
                            if (truncated) stop = true
                        } else {
                            lineBuffer.write(byte.toInt())
                            consumed += 1L
                        }
                    }
                }
                if (lineBuffer.size() > 0) handleLine(lineBuffer.toByteArray(), lineStart)
            }
            true
        }.getOrDefault(false)
        if (!opened) return Scan(emptyList(), truncated = false, unreadable = true)
        closeTurn()
        return Scan(found.toList(), truncated)
    }

    /**
     * The line shown beside a result: a window around [at], with whitespace collapsed so a line of source reads as one
     * line, and the offset of [term] inside the collapsed window so the caller can mark it.
     */
    fun snippetFor(text: String, at: Int, term: String, radius: Int = SNIPPET_RADIUS): Pair<String, Int> {
        if (text.isEmpty()) return "" to 0
        val start = (at - radius).coerceAtLeast(0)
        val end = (at + term.length + radius).coerceAtMost(text.length)
        val window = text.substring(start, end)
        val collapsed = window.replace(Regex("\\s+"), " ").trim()
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < text.length) "…" else ""
        val snippet = prefix + collapsed + suffix
        val offset = snippet.indexOf(term, ignoreCase = true).coerceAtLeast(0)
        return snippet to offset
    }

    private fun parseIso(value: String): Long? =
        runCatching { OffsetDateTime.parse(value).toInstant().toEpochMilli() }.getOrNull()

    private fun leadingInt(value: String): Int {
        val digits = value.takeWhile { it.isDigit() }
        return digits.toIntOrNull() ?: 0
    }

    private fun plural(count: Int, one: String, many: String): String =
        count.toString() + " " + (if (count == 1) one else many)
}
