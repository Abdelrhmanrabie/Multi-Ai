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
        val turnCount: Int,
        /**
         * Whether the turns are in document order because the page told us where they were. False means the
         * export is in capture order, which is the best available answer and not the same thing — the file
         * says so in its own header (r151).
         */
        val orderedByPosition: Boolean = true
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
     *
     * r312: the header is built from the count the body actually holds. It used to be passed in, which
     * forced the caller to pass the spool's count - and that is how a file could say it held twelve turns
     * over a body that held none.
     */
    fun assemble(spoolFile: File, headerFor: (turnCount: Int) -> String): Result {
        val captures = readCaptures(spoolFile)
        if (captures.isEmpty()) return Result("", 0)
        return assembleCaptures(captures, headerFor(captures.size))
    }

    /** The same assembly with a header that does not depend on the count. Kept for the tests that pin the body. */
    fun assemble(spoolFile: File, header: String): Result {
        val captures = readCaptures(spoolFile)
        if (captures.isEmpty()) return Result("", 0)
        return assembleCaptures(captures, header)
    }

    private fun assembleCaptures(captures: List<Capture>, header: String): Result {
        // A page that never reported a usable position leaves every capture at 0. Scrolling up finds the
        // newest turn first, so in that case the capture order is the reverse of the reading order.
        //
        // r151: that fallback was only taken when *every* position was missing. A page that reported a
        // position for some turns and not others sorted the unknowns to 0, which put them at the top of the
        // document in capture order — silently out of order, in the one artifact whose job is fidelity, and
        // with a header that said nothing. Mixed is now treated like missing: one rule for the whole export,
        // and the file says which rule it used.
        val positionsKnown = captures.count { it.position != 0 }
        val orderedByPosition = positionsKnown == captures.size
        val ordered = if (orderedByPosition) captures.sortedBy { it.position } else captures.reversed()

        val body = ordered.mapIndexed { index, capture ->
            "### Turn ${index + 1}\n\n" + capture.body
        }.joinToString("\n\n---\n\n")

        val note = if (orderedByPosition) {
            ""
        } else {
            "> **Note:** " + (captures.size - positionsKnown) + " of " + captures.size +
                " turn(s) had no page position, so this export is in capture order rather than document " +
                "order. Treat the sequence with care.\n\n"
        }
        return Result((header + note + body).trimEnd() + "\n", ordered.size, orderedByPosition)
    }
}
