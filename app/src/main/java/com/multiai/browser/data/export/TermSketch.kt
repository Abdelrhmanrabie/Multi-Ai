package com.multiai.browser.data.export

/**
 * r379: what one capture might contain, so a search can skip the captures that cannot contain the query's words.
 * r382: and it answers for any part of a word, because the search matches any part of a word.
 *
 * A Bloom filter over the three-character pieces of every word in one saved conversation. It answers one question, and
 * it answers it in one direction only: "could this capture contain this word?". A **no** is certain, and a **yes** may
 * be wrong. A wrong yes is harmless: the search still reads the capture and still matches the text itself, so the
 * answer is exactly the answer the scan gives. The filter only decides which captures are worth reading.
 *
 * **Why pieces of words and not whole words.** The search matches the query as a substring of the body
 * ([com.multiai.browser.data.local.TranscriptSearch.matches] and [TranscriptLibrary.search]), so typing `sketch` finds
 * a conversation that says `sketches`, and typing `ketch` finds it too. A sketch built from whole words rejects both:
 * it is asked about a word the file does not hold and answers no, which is the one answer it must never get wrong. r379
 * shipped exactly that, and it hid conversations from a partial-word search. Built from the three-character pieces of
 * every word, a query that appears anywhere inside a word has all of its pieces in the sketch, so a rejection is sound
 * again. A query of one or two characters has no pieces, so it passes every sketch: that costs a read, never a result.
 *
 * **Why this and not an inverted index.** r379's measurement: a term-to-turns index costs 24 to 34 per cent of the
 * conversation text and still cannot answer a quoted phrase without positions. This costs one kilobyte per capture.
 *
 * **The numbers.** Measured on this box over 40 KB of prose: about 1,900 distinct three-character pieces, so [BITS] bits
 * sits at about 40 per cent full. Of 600 English words that the text does not hold, 13 per cent still pass (they share
 * pieces with words the text does hold, which is the price of answering for substrings), so a query of absent words
 * reads about one capture in seven instead of all of them. r379's whole-word sketch passed 1.4 per cent of absent words
 * (its own measurement), and rejected `sketch` in a file that says `sketches`.
 */
class TermSketch private constructor(private val bits: Int, private val data: ByteArray) {

    /**
     * True when this capture might contain [word], or any longer word that contains it.
     *
     * False means no word in the capture holds [word] as a substring, so the capture cannot match a query for it.
     * True means nothing: the pieces are there, and only reading the file decides.
     */
    fun mayContain(word: String): Boolean {
        val pieces = piecesOf(word)
        // A word of one or two characters has no pieces, so there is nothing to reject it on. It passes, and the
        // capture is read: a read costs time, a wrong no costs the answer.
        if (pieces.isEmpty()) return true
        for (piece in pieces) if (!present(piece)) return false
        return true
    }

    /** True when this capture might contain every one of [words]. An empty list says nothing, so it passes. */
    fun mayContainAll(words: List<String>): Boolean = words.all { mayContain(it) }

    /**
     * Two sketches are equal when they hold the same bits.
     *
     * A sketch is a value: the one a parse builds and the one the index decodes describe the same capture and must
     * compare equal, which is what an older test of the index record already asserts over the whole capture. Without
     * this, a class holding a ByteArray compares by identity and that assertion fails for a reason that has nothing to
     * do with the fields it is about.
     */
    override fun equals(other: Any?): Boolean =
        other is TermSketch && other.bits == bits && other.data.contentEquals(data)

    override fun hashCode(): Int = 31 * bits + data.contentHashCode()

    /** The sketch as lowercase hex, which is what the index carries. */
    fun encode(): String {
        val out = StringBuilder(data.size * 2)
        for (byte in data) {
            val value = byte.toInt() and 0xFF
            out.append(HEX[value ushr 4]).append(HEX[value and 0xF])
        }
        return out.toString()
    }

    /** How many bytes this sketch takes on disk once encoded. */
    val byteSize: Int get() = data.size

    override fun toString(): String = "TermSketch(" + bits + " bits, " + data.size + " bytes)"

    /** Whether every one of [key]'s [HASHES] positions is set. */
    private fun present(key: String): Boolean {
        val first = hash(key, SEED_ONE)
        val second = hash(key, SEED_TWO)
        for (probe in 0 until HASHES) {
            val position = Math.floorMod(first + probe * second, bits)
            if ((data[position ushr 3].toInt() and (1 shl (position and 7))) == 0) return false
        }
        return true
    }

    private fun add(key: String) {
        val first = hash(key, SEED_ONE)
        val second = hash(key, SEED_TWO)
        for (probe in 0 until HASHES) {
            val position = Math.floorMod(first + probe * second, bits)
            data[position ushr 3] = (data[position ushr 3].toInt() or (1 shl (position and 7))).toByte()
        }
    }

    companion object {
        /** 8,192 bits, one kilobyte: a 40 KB capture's pieces fit at about 40 per cent full. */
        const val BITS = 8192

        /** Three probes: the usual choice for this size, and enough for the pass rate the tests pin. */
        const val HASHES = 3

        /** The shortest piece the sketch holds. A query shorter than this has nothing to test, so it passes. */
        const val PIECE = 3

        private const val SEED_ONE = -0x7ee3623b
        private const val SEED_TWO = 0x1F2BE47C
        private const val PRIME = 0x01000193
        private const val HEX = "0123456789abcdef"

        /**
         * The words of a text, lowercased, split on anything that is not a letter or a digit.
         *
         * One implementation for both sides: the file is sketched with it and the query is reduced with it, so a
         * query can never ask for a word the build would have spelled differently. Letters and digits cover Arabic
         * and every other script this app has been used in, which a `[a-z0-9]` class would not.
         */
        fun wordsOf(text: String): List<String> =
            WORD.findAll(text).map { it.value.lowercase() }.toList()

        /**
         * The three-character pieces of one word, lowercased.
         *
         * One implementation for both sides, for the same reason [wordsOf] has one. A word of one or two characters
         * has no pieces, and a query made of them therefore passes every sketch.
         */
        fun piecesOf(word: String): List<String> {
            val lower = word.lowercase()
            if (lower.length < PIECE) return emptyList()
            val pieces = ArrayList<String>(lower.length - PIECE + 1)
            for (start in 0..lower.length - PIECE) pieces.add(lower.substring(start, start + PIECE))
            return pieces
        }

        /**
         * The sketch of one capture's text. Every piece of every word it holds is added, so a query that appears
         * anywhere inside a word of the capture can never be rejected.
         */
        fun of(text: String, bits: Int = BITS): TermSketch {
            val data = ByteArray((bits + 7) / 8)
            val sketch = TermSketch(bits, data)
            for (match in WORD.findAll(text)) {
                for (piece in piecesOf(match.value)) sketch.add(piece)
            }
            return sketch
        }

        /** Reads back what [encode] wrote, or null when the text is not a sketch of this shape. */
        fun decode(hex: String): TermSketch? {
            if (hex.length != (BITS + 7) / 8 * 2) return null
            val data = ByteArray(hex.length / 2)
            for (index in data.indices) {
                val high = HEX.indexOf(hex[index * 2])
                val low = HEX.indexOf(hex[index * 2 + 1])
                if (high < 0 || low < 0) return null
                data[index] = ((high shl 4) or low).toByte()
            }
            return TermSketch(BITS, data)
        }

        private val WORD = Regex("[\\p{L}\\p{N}]+")

        private fun hash(word: String, seed: Int): Int {
            var h = seed
            for (byte in word.toByteArray(Charsets.UTF_8)) {
                h = h xor (byte.toInt() and 0xFF)
                h *= PRIME
            }
            return h
        }
    }
}
