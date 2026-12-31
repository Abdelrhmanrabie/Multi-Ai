package com.multiai.browser

import com.multiai.browser.data.export.TermSketch
import com.multiai.browser.data.export.TranscriptLibrary
import com.multiai.browser.data.local.ChatTranscriptEntity
import com.multiai.browser.data.local.TranscriptSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r342: the search over the saved chat library.
 *
 * The library is [ChatTranscriptEntity] rows: a title (`pageTitle`), a ~500-character preview, and the full
 * transcript in a file the entity only names. The search is a pure function over a row plus whatever body text the
 * caller hands it, so these tests need no database and no file - the same rule the archive screen runs.
 */
class TranscriptSearchTest {

    private fun row(
        id: Long,
        title: String,
        preview: String = "",
        path: String = "/transcripts/$id.md"
    ) = ChatTranscriptEntity(
        id = id,
        providerId = "chatgpt",
        providerLabel = "ChatGPT",
        sourceUrl = "https://chatgpt.com/c/$id",
        pageTitle = title,
        messageCount = 4,
        codeBlockCount = 0,
        transcriptFilePath = path,
        previewText = preview,
        rawTranscriptPath = path,
        handoffBriefPath = null,
        handoffBriefContent = null,
        publicDownloadUri = null,
        publicHandoffUri = null,
        createdAtEpochMs = id
    )

    private val rows = listOf(
        row(1, "Kotlin coroutines explained", preview = "how do suspend functions work"),
        row(2, "Docker networking", preview = "bridge versus host mode"),
        row(3, "Trip planning", preview = "flights to Cairo")
    )

    // ── the three cases the round asks for ──────────────────────────────────────────────────────

    @Test
    fun aHitInTheTitleMatches() {
        val hit = TranscriptSearch.filter(rows, "coroutines") { null }
        assertEquals(1, hit.size)
        assertEquals(1L, hit[0].id)
    }

    @Test
    fun aHitOnlyInTheBodyMatches() {
        // The word is nowhere in the row's own text: it is in the transcript file the caller reads.
        val bodies = mapOf(2L to "# Docker networking\n\nA bridge network isolates containers from the host stack.")
        val hit = TranscriptSearch.filter(rows, "isolates") { entity -> bodies[entity.id] }
        assertEquals(1, hit.size)
        assertEquals(2L, hit[0].id)
    }

    @Test
    fun noHitGivesNothing() {
        assertTrue(TranscriptSearch.filter(rows, "kubernetes") { null }.isEmpty())
        assertTrue(TranscriptSearch.filter(rows, "kubernetes") { "" }.isEmpty())
    }

    // ── the rules around it ────────────────────────────────────────────────────────────────────

    @Test
    fun aBlankQueryIsTheWholeLibrary() {
        assertEquals(rows, TranscriptSearch.filter(rows, "") { null })
        assertEquals(rows, TranscriptSearch.filter(rows, "   ") { null })
        assertTrue(TranscriptSearch.matches(rows[0], "  ", null))
    }

    @Test
    fun theMatchIgnoresCase() {
        assertEquals(1, TranscriptSearch.filter(rows, "KOTLIN") { null }.size)
        assertEquals(1, TranscriptSearch.filter(rows, "kotlin") { null }.size)
        assertEquals(1, TranscriptSearch.filter(rows, "CoRoUtInEs") { null }.size)
    }

    @Test
    fun aTitleHitDoesNotReadTheTranscriptFile() {
        // The body reader is only asked for a row the title and preview did not already match, so a search that
        // hits titles costs no file reads at all.
        var reads = 0
        TranscriptSearch.filter(listOf(rows[0]), "coroutines") { reads += 1; null }
        assertEquals("a row that matches on its title is never asked for its file", 0, reads)
        // With the whole library, the two rows that did not match on their own text are the only ones read:
        // a body search is what the other rows cost, not what the hit costs.
        var libraryReads = 0
        TranscriptSearch.filter(rows, "coroutines") { libraryReads += 1; null }
        assertEquals(2, libraryReads)
    }

    @Test
    fun thePreviewIsSearchedToo() {
        // The preview is the only body text a row carries, so a match there must not need the file either.
        val hit = TranscriptSearch.filter(rows, "suspend functions") { null }
        assertEquals(1, hit.size)
        assertEquals(1L, hit[0].id)
    }

    // ── r380: the archive's search does not read a file it does not need ───────────────────────

    @Test
    fun aRowTheSketchRejectsIsNotReadAtAll() {
        var reads = 0
        // "isolates" is in no row's own title or preview, so every row is a candidate and row 2 is only a match if
        // its file is read. (The fixture's row 2 preview does contain "bridge", which is why the query is not that.)
        val hit = TranscriptSearch.filter(
            entities = rows,
            query = "isolates",
            textOf = { entry -> reads += 1; if (entry.id == 2L) "a bridge network isolates containers" else null },
            mayHold = { entry -> entry.id != 2L }
        )

        // Row 2 holds the word and would have matched - the test proves the sketch decides what is read, so the
        // caller may only ever pass a test that is sound.
        assertTrue(hit.isEmpty())
        assertEquals("only the two rows the sketch passed may be read", 2, reads)
    }

    @Test
    fun aRowTheSketchPassesIsReadAndMatched() {
        var reads = 0
        val hit = TranscriptSearch.filter(
            entities = rows,
            query = "isolates",
            textOf = { entry -> reads += 1; if (entry.id == 2L) "a bridge network isolates containers" else null },
            mayHold = { true }
        )

        assertEquals(1, hit.size)
        assertEquals(2L, hit[0].id)
        // Rows 1 and 3 were read too: they are candidates, and a candidate that does not hold the word simply fails.
        assertEquals(3, reads)
    }

    @Test
    fun aTitleHitIsNeverAskedAboutAndNeverRead() {
        var asked = 0
        var reads = 0
        // One row, whose own title holds the word: nothing about its file is needed to decide it.
        val hit = TranscriptSearch.filter(
            entities = listOf(rows[0]),
            query = "coroutines",
            textOf = { reads += 1; null },
            mayHold = { asked += 1; true }
        )

        assertEquals(1L, hit.single().id)
        assertEquals("a title hit is decided by the row itself", 0, reads)
        assertEquals("and it never reaches the sketch", 0, asked)
    }

    @Test
    fun theDefaultCandidateTestReadsWhatTheSearchAlwaysDid() {
        // No mayHold: the search must behave exactly as it did before the sketch existed.
        val bodies = mapOf(2L to "# Docker networking\n\nA bridge network isolates containers from the host stack.")
        val hit = TranscriptSearch.filter(rows, "bridge") { bodies[it.id] }

        assertEquals(1, hit.size)
        assertEquals(2L, hit[0].id)
    }

    @Test
    fun aRowTheIndexHasNotSeenIsRead() {
        val mayHold = TranscriptSearch.mayHold(emptyMap(), "docker")

        assertTrue("a missing sketch must cost a read, never a result", rows.all { mayHold(it) })
    }

    @Test
    fun theCandidateTestFollowsTheWordsTheFileHolds() {
        val sketches = mapOf(
            rows[0].transcriptFilePath to TermSketch.of("how do suspend functions work in kotlin"),
            rows[1].transcriptFilePath to TermSketch.of("bridge versus host mode in docker")
        )
        val mayHold = TranscriptSearch.mayHold(sketches, "docker")

        assertFalse("row 1 does not hold the word", mayHold(rows[0]))
        assertTrue("row 2 does", mayHold(rows[1]))
        // Two words need both, so a row holding only one is not a candidate.
        val both = TranscriptSearch.mayHold(sketches, "docker kotlin")
        assertFalse(both(rows[0]))
        assertFalse(both(rows[1]))
    }

    @Test
    fun aQueryWithNoWordsInItPassesEverything() {
        val mayHold = TranscriptSearch.mayHold(emptyMap(), "!!!")

        assertTrue(rows.all { mayHold(it) })
    }

    @Test
    fun theSketchesComeFromTheIndexedCaptures() {
        val dir = File(System.getProperty("java.io.tmpdir"), "multiai-archive-" + System.nanoTime())
        assertTrue(dir.mkdirs())
        val file = File(dir, "one.md")
        file.writeText("# A chat\n\n- **Provider**: Gemini\n\n### Turn 1\n\n**User**\n\nthe quota ran out\n", Charsets.UTF_8)

        val sketches = TranscriptSearch.sketchesOf(TranscriptLibrary.load(dir))

        assertEquals(setOf(file.absolutePath), sketches.keys)
        assertEquals(
            "the sketch of the file the index saw is what a row is tested with",
            TermSketch.BITS / 8,
            sketches.values.first().byteSize
        )
    }

    @Test
    fun anEmptySearchIsNotAnEmptyLibrary() {
        val nothingSaved = TranscriptSearch.emptyMessage(0, "")
        val nothingMatches = TranscriptSearch.emptyMessage(12, "kubernetes")
        val topicEmpty = TranscriptSearch.emptyMessage(12, "")
        assertTrue("a library with no rows says so", nothingSaved.contains("No saved briefs or transcripts yet"))
        assertTrue("a search that found nothing says that instead", nothingMatches.contains("No saved chat matches"))
        assertTrue("and names the query it searched", nothingMatches.contains("kubernetes"))
        assertTrue("and says how many are still there", nothingMatches.contains("12"))
        assertFalse(
            "a failed search must never read as a lost library",
            nothingMatches.contains("No saved briefs or transcripts yet")
        )
        assertTrue(topicEmpty.contains("match this topic"))
    }
}
