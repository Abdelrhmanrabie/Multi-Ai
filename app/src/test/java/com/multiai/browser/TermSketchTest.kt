package com.multiai.browser

import com.multiai.browser.data.export.TermSketch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r379: the sketch that lets a search skip a capture it does not need to read.
 *
 * The one property that makes it safe to use at all is that it never rejects a word the file holds, or any part of
 * one (r382): a false negative would turn into a missing search result. The other property, that it rejects most absent words, is what buys the
 * skipped reads, and it is pinned as a bound rather than an exact number so a hash change does not fail the suite for
 * a reason that does not matter.
 *
 * Fixtures are a few hundred synthetic words, kilobytes, so this runs in one 2 GB daemon.
 */
class TermSketchTest {

    private fun textOf(words: List<String>) = words.joinToString(" ")

    private fun vocabulary(count: Int, prefix: String = "word") = (1..count).map { prefix + it }

    @Test
    fun aWordTheFileHoldsIsNeverRejected() {
        val words = vocabulary(900)
        val sketch = TermSketch.of(textOf(words))

        for (word in words) {
            assertTrue("a word the file holds must never be rejected: " + word, sketch.mayContain(word))
        }
    }

    @Test
    fun aWordTheFileDoesNotHoldIsAlmostAlwaysRejected() {
        val sketch = TermSketch.of(textOf(vocabulary(900)))
        val absent = (1..500).map { "absent" + it }

        val passed = absent.count { sketch.mayContain(it) }

        // r382: the sketch holds the three-character pieces of the words, so an absent word is rejected when any one
        // of its pieces is absent - which is what makes a partial-word query safe. The words here share almost no
        // pieces with the fixture, so all 500 are rejected; the bound leaves room for the filter's own behaviour and
        // still fails if the sketch stops filtering at all.
        assertTrue("an absent word passed " + passed + " times out of 500", passed <= 25)
    }

    @Test
    fun theSameTextAlwaysGivesTheSameSketch() {
        val text = textOf(vocabulary(300))
        assertEquals(TermSketch.of(text).encode(), TermSketch.of(text).encode())
        // 8,192 bits, hex: 2,048 characters, which is what the index carries per capture.
        assertEquals(2048, TermSketch.of(text).encode().length)
        assertEquals(1024, TermSketch.of(text).byteSize)
    }

    @Test
    fun aSketchSurvivesTheIndexRoundTrip() {
        val words = vocabulary(400)
        val sketch = TermSketch.of(textOf(words))
        // Non-null by construction: a sketch this class encoded must decode, and if it does not the test should
        // fail here with that sentence rather than on a later nullable call.
        val decoded = requireNotNull(TermSketch.decode(sketch.encode())) { "a sketch failed to decode" }
        for (word in words) assertTrue("a held word must survive the round trip: " + word, decoded.mayContain(word))
        // The decoded sketch answers exactly as the original does, word for word - including for words it does not
        // hold, whatever its hash happens to say about them.
        for (word in words + listOf("absentword", "zzz", "مرحبا")) {
            assertEquals(word, sketch.mayContain(word), decoded.mayContain(word))
        }
    }

    @Test
    fun aDamagedSketchIsRefusedRatherThanMisread() {
        assertNull(TermSketch.decode(""))
        assertNull(TermSketch.decode("abcd"))
        assertNull(TermSketch.decode("z".repeat(2048)))
    }

    @Test
    fun aCaptureMustHoldEveryWordOfTheQueryToPass() {
        // A sketch far larger than a capture needs, so "timeout" is certainly absent and this test pins the rule
        // rather than the hash's luck on one particular word.
        val sketch = TermSketch.of("the quota ran out on monday", bits = 65536)

        assertTrue(sketch.mayContainAll(listOf("quota")))
        assertFalse(sketch.mayContainAll(listOf("quota", "timeout")))
        // An empty query says nothing about the capture, so it passes: a sketch must never be the reason a search
        // returns nothing.
        assertTrue(sketch.mayContainAll(emptyList()))
    }

    @Test
    fun wordsAreSplitOnAnythingThatIsNotALetterOrDigit() {
        // One tokenizer for both sides: the file and the query are reduced the same way, so a query can never ask for
        // a word the build spelled differently.
        assertEquals(listOf("don", "t", "v2", "1", "مرحبا"), TermSketch.wordsOf("don't v2.1 مرحبا"))
        assertEquals(listOf("quota", "timeout"), TermSketch.wordsOf("Quota, TIMEOUT!"))
    }
}
