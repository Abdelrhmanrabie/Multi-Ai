package com.multiai.browser.data.local

import com.multiai.browser.data.export.TermSketch
import com.multiai.browser.data.export.TranscriptLibrary

/**
 * r342: searching the saved chat library.
 *
 * The library itself already existed - [ChatTranscriptDao.observeAll] lists every saved transcript newest-first -
 * and it had no way to find one. MoveChat's library is the shape this follows
 * (`src/popup/components/LibraryView.tsx:45` the `searchQuery` state, `:122` the filter over the title, `:268` the field itself; MIT):
 * one query, matched case-insensitively against what the row is about.
 *
 * What is searched here is the row's own title and the transcript body. The body is not on the entity: the entity
 * keeps a ~500-character preview and the full text in a file (`transcriptFilePath`), so the caller supplies the text
 * through [textOf] and this object never touches the filesystem. That keeps the rule pure and testable, and it keeps
 * a file read out of the composition.
 */
object TranscriptSearch {

    /** The row matches when the query is blank, or when it appears in the title or the body. */
    fun matches(entity: ChatTranscriptEntity, query: String, fullText: String?): Boolean {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return true
        if (entity.pageTitle.lowercase().contains(needle)) return true
        if (entity.previewText.lowercase().contains(needle)) return true
        val body = fullText ?: return false
        return body.lowercase().contains(needle)
    }

    /**
     * The rows that match, in the order they were given.
     *
     * [textOf] is only asked for a row whose title and preview did not already match, so a query that hits titles
     * does not read a single transcript file.
     *
     * r380: [mayHold] is asked first, and only for a row whose own text did not match. A false answer means the row's
     * file cannot contain the query, so it is not read at all; the default reads every candidate, which is what this
     * search did before the library index carried a sketch.
     */
    fun filter(
        entities: List<ChatTranscriptEntity>,
        query: String,
        /**
         * Asked before the file is read, and only for a row whose own text did not match. Kept before [textOf] so
         * that `textOf` stays the last parameter: every existing call site passes it as a trailing lambda, and a
         * new defaulted parameter in front of it would silently re-bind that lambda to the wrong function.
         */
        mayHold: (ChatTranscriptEntity) -> Boolean = { true },
        textOf: (ChatTranscriptEntity) -> String?
    ): List<ChatTranscriptEntity> {
        val needle = query.trim()
        if (needle.isEmpty()) return entities
        val lower = needle.lowercase()
        return entities.filter { entity ->
            val inRow = entity.pageTitle.lowercase().contains(lower) || entity.previewText.lowercase().contains(lower)
            inRow || (mayHold(entity) && (textOf(entity) ?: "").lowercase().contains(lower))
        }
    }

    /**
     * r380: the candidate test for the archive's search, from the sketches the library index already carries.
     *
     * A row whose file the index has not seen passes, and a query with no words in it passes everything: a missing or
     * empty sketch must cost a read, never a result. The predicate is only ever asked after the row's own title and
     * preview have failed to match, so a title hit never depends on it.
     *
     * r382: the sketch answers for the three-character pieces of a word, not for whole words, because the body match
     * below is a substring match. A false answer therefore means the file cannot hold the query at all, which is what
     * this test has claimed since r380 and could not say while the sketch held whole words.
     */
    fun mayHold(sketches: Map<String, TermSketch>, query: String): (ChatTranscriptEntity) -> Boolean {
        val words = TermSketch.wordsOf(query)
        if (words.isEmpty()) return { true }
        return { entity ->
            val sketch = sketches[entity.transcriptFilePath]
            sketch == null || sketch.mayContainAll(words)
        }
    }

    /** r380: the sketches one loaded library index carries, keyed by the path a row names. */
    fun sketchesOf(index: TranscriptLibrary.Index): Map<String, TermSketch> =
        index.captures.mapNotNull { capture -> capture.sketch?.let { capture.path to it } }.toMap()

    /**
     * What the list says when it is empty. Two different empty lists: a library with nothing in it, and a search
     * that found nothing. Saying the first when the second is true is how a person concludes their chats are gone.
     */
    fun emptyMessage(savedCount: Int, query: String): String {
        val needle = query.trim()
        return when {
            savedCount == 0 ->
                "No saved briefs or transcripts yet. Extract or summarize any conversation to save it offline."
            needle.isEmpty() ->
                "No saved briefs or transcripts match this topic yet."
            else ->
                "No saved chat matches \"$needle\". Clear the search to see all $savedCount saved."
        }
    }
}
