package com.multiai.browser.scraper

/**
 * r226: joins two saved captures of the same conversation into one file without duplicates.
 *
 * A capture that is saved from the middle of a scroll holds part of a conversation, so the same conversation
 * ends up in two files with an overlap in the middle. Neither file is a superset of the other: one may hold the
 * older turns, the other the newer ones.
 *
 * The order comes from both files at once, not from one of them. A turn that both files hold is a fixed point,
 * and every turn only one file holds is placed relative to those fixed points. That is a longest-common-
 * subsequence merge over the turn bodies, which is the only ordering that respects both captures instead of
 * trusting one and appending the other at the end.
 */
object TranscriptMerger {

    data class Result(
        val markdown: String,
        val turnCount: Int,
        /** Turns the second file contributed that the first did not have. */
        val addedFromSecond: Int
    )

    private const val TURN_SEPARATOR = "\n\n---\n\n"
    private val TURN_HEADING = Regex("""^### Turn \d+\s*$""")

    /** Splits an assembled transcript back into turn bodies, dropping the numbering. */
    fun splitTurns(markdown: String): List<String> {
        if (markdown.isBlank()) return emptyList()
        return markdown.split(TURN_SEPARATOR)
            .map { block ->
                block.lines()
                    .dropWhile { it.isBlank() || TURN_HEADING.matches(it.trim()) }
                    .joinToString("\n")
                    .trim()
            }
            .filter { it.isNotEmpty() }
    }

    private fun keyOf(body: String): String =
        body.filterNot { it.isWhitespace() }.lowercase()

    fun merge(first: String, second: String, header: String): Result {
        val a = splitTurns(first)
        val b = splitTurns(second)
        if (a.isEmpty() && b.isEmpty()) return Result("", 0, 0)
        if (a.isEmpty()) return Result(assemble(header, b), b.size, b.size)
        if (b.isEmpty()) return Result(assemble(header, a), a.size, 0)

        val merged = mergeOrdered(a, b)
        val added = merged.count { it.second } 
        return Result(assemble(header, merged.map { it.first }), merged.size, added)
    }

    /**
     * LCS merge. Returns each body with a flag saying whether it came only from the second file.
     */
    private fun mergeOrdered(a: List<String>, b: List<String>): List<Pair<String, Boolean>> {
        val ka = a.map(::keyOf)
        val kb = b.map(::keyOf)

        // Classic LCS table over the two turn sequences.
        val n = ka.size
        val m = kb.size
        val table = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                table[i][j] = if (ka[i] == kb[j]) table[i + 1][j + 1] + 1
                else maxOf(table[i + 1][j], table[i][j + 1])
            }
        }

        val out = ArrayList<Pair<String, Boolean>>(n + m)
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                ka[i] == kb[j] -> {
                    out += a[i] to false
                    i++
                    j++
                }
                table[i + 1][j] >= table[i][j + 1] -> {
                    out += a[i] to false
                    i++
                }
                else -> {
                    out += b[j] to true
                    j++
                }
            }
        }
        while (i < n) { out += a[i] to false; i++ }
        while (j < m) { out += b[j] to true; j++ }
        return out
    }

    private fun assemble(header: String, turns: List<String>): String {
        val body = turns.mapIndexed { index, turn ->
            "### Turn ${index + 1}\n\n" + turn
        }.joinToString(TURN_SEPARATOR)
        return (header.trimEnd() + "\n\n" + body).trimEnd() + "\n"
    }
}
