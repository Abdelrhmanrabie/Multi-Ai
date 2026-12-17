package com.multiai.browser.scraper

import java.io.File

/**
 * Turns the spool the manual capture writes into the final transcript.
 *
 * The capture path appends one block per turn as the user scrolls, in the order the turns were
 * seen. Scrolling up finds the newest turn first, so that order is reverse-chronological and the
 * turn numbers cannot be known until the end. This reads the blocks back, sorts them by their
 * document position, and writes the same format the endpoint path produces.
 *
 * A spool that is never assembled is still readable: each block carries its role line and its full
 * text, which is the point of writing as the user scrolls.
 */
object ManualCaptureAssembler {

    /** Prefix of the line that separates one captured turn from the next. */
    const val TURN_MARKER_PREFIX = "<!--multi-ai-turn pos="

    data class Capture(val position: Int, val body: String)

    data class Result(
        val markdown: String,
        val turnCount: Int
    )

    private val MARKER_LINE = Regex("""^<!--multi-ai-turn pos=(-?\d+) seq=\d+-->\s*$""")

    fun readCaptures(spoolFile: File): List<Capture> {
        if (!spoolFile.exists()) return emptyList()
        val text = runCatching { spoolFile.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
        if (text.isBlank()) return emptyList()

        val captures = mutableListOf<Capture>()
        var position = 0
        val body = StringBuilder()

        fun flush() {
            if (body.isNotEmpty()) {
                val block = body.toString().trimEnd()
                if (block.isNotBlank()) captures.add(Capture(position, block))
            }
            body.setLength(0)
        }

        for (line in text.lineSequence()) {
            val match = MARKER_LINE.matchEntire(line.trim())
            if (match != null) {
                flush()
                position = match.groupValues[1].toIntOrNull() ?: 0
            } else {
                body.append(line).append('\n')
            }
        }
        flush()
        return captures
    }

    /**
     * Reads [spoolFile] and returns the finished transcript, ready to be written to disk.
     *
     * Assembly is done in memory on purpose: the whole string is needed once to write a file whose
     * bytes match the endpoint path exactly, and a million-word conversation is a few megabytes.
     */
    fun assemble(spoolFile: File, header: String): Result {
        val captures = readCaptures(spoolFile)
        if (captures.isEmpty()) return Result("", 0)

        // A page that never reported a usable position leaves every capture at 0. Scrolling up
        // finds the newest turn first, so in that case the capture order is the reverse of the
        // reading order.
        val ordered = if (captures.all { it.position == 0 }) captures.reversed()
        else captures.sortedBy { it.position }

        val body = ordered.mapIndexed { index, capture ->
            "### Turn ${index + 1}\n\n" + capture.body
        }.joinToString("\n\n---\n\n")

        return Result((header + body).trimEnd() + "\n", ordered.size)
    }
}
