package com.multiai.browser.data

import com.multiai.browser.data.local.MemoryEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The storage the service needs, so the rules can be tested without Room.
 *
 * Implemented by the app over [com.multiai.browser.data.local.MemoryDao]; a test implements it with a list.
 */
interface MemoryStore {
    suspend fun insert(memory: MemoryEntity): Long
    suspend fun all(): List<MemoryEntity>
    suspend fun count(): Int
    suspend fun deleteById(id: Long)
    suspend fun deleteAll()
}

/**
 * How a memory is matched against a turn.
 *
 * Reference: OmniAndroid `data/memory/MemoryScoring.kt:44` `tokens` and `:57` `keywordScore`. The vector
 * half of that file (`MemoryEmbeddingWire`, cosine re-ranking) is deliberately out of scope: this cut is
 * keywords only, and the round that adds embeddings can change [MemoryService.recall] without touching the
 * table or the screen.
 */
object MemoryScoring {

    /** Words too common to identify anything, so a memory is not matched on "the" and "and". */
    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "that", "this", "from", "you", "your", "are", "was", "were",
        "have", "has", "had", "not", "but", "what", "when", "where", "which", "how", "why", "can",
        "could", "would", "should", "will", "shall", "may", "might", "into", "onto", "than", "then",
        "them", "they", "its", "it's", "his", "her", "our", "out", "all", "any", "one", "two"
    )

    /** The first four distinct meaningful words of the query, lowercased. Same rule as the reference. */
    fun tokens(query: String): List<String> = query.lowercase()
        .split(Regex("[^\\p{L}\\p{N}]+"))
        .filter { it.length >= 2 && it !in STOP_WORDS }
        .distinct()
        .take(4)

    /**
     * How well one memory answers the query.
     *
     * A word in the provider label scores a little more than the same word in the body, because a memory
     * that came from the provider in front of you is more likely to be the one meant, and the score is
     * multiplied by the fraction of the query that matched so a memory holding all the words beats one
     * holding half of them.
     */
    fun keywordScore(query: String, content: String, providerLabel: String): Double {
        val words = tokens(query)
        if (words.isEmpty()) return 0.0
        val body = content.lowercase()
        val label = providerLabel.lowercase()
        var matched = 0
        var points = 0.0
        for (word in words) {
            var hit = false
            if (label.contains(word)) {
                points += 1.0 + LABEL_BONUS
                hit = true
            }
            if (body.contains(word)) {
                points += 1.0
                hit = true
            }
            if (hit) matched++
        }
        if (matched == 0) return 0.0
        return points * (matched.toDouble() / words.size)
    }

    const val LABEL_BONUS = 0.25
}

/**
 * The block that goes into a request's system prompt, and the rules that keep it small.
 *
 * Reference: OmniAndroid `data/memory/MemoryContext.kt` — `:19` `MAX_MEMORIES = 5`, `:22`
 * `MAX_CHARS = 3_200`, and `:32` `build(items)`, including the sentence that tells the model a memory can be
 * out of date. The cap is the important part: a memory is written by a person and can be any length, so
 * without a ceiling one pasted document would take the whole window.
 */
object MemoryContext {

    /** How many memories are injected at most. */
    const val MAX_MEMORIES = 5

    /** The ceiling for the whole block, in characters. About 800 tokens. */
    const val MAX_CHARS = 3_200

    /** One memory as the block needs it: what it says, where it came from, and when. */
    data class Item(val content: String, val provenance: String)

    /**
     * The block, or an empty string when there is nothing to inject.
     *
     * Two things it says out loud, because both are true and a model that does not know them will trust a
     * stale memory over the person in front of it: where each memory came from, and that a memory can be
     * out of date.
     */
    fun build(items: List<Item>): String {
        if (items.isEmpty()) return ""
        val builder = StringBuilder()
        builder.append("## Memory\n")
        builder.append(
            "Notes the person asked this app to remember. They can be out of date: if one contradicts " +
                "what they say now, follow them and say so.\n"
        )
        for (item in items.take(MAX_MEMORIES)) {
            val body = item.content.trim().replace("\n", " ")
            val provenance = item.provenance.trim()
            val remaining = MAX_CHARS - builder.length
            if (remaining <= provenance.length + 8) break
            builder.append("- (").append(provenance).append(") ")
            val room = (MAX_CHARS - builder.length - 2).coerceAtLeast(0)
            if (body.length <= room) {
                builder.append(body)
            } else {
                // The ellipsis is part of the budget: taking `room` characters and then adding three more
                // would put the block over its own cap by exactly three characters.
                val cut = (room - 3).coerceAtLeast(0)
                builder.append(body.take(cut)).append("...")
            }
            builder.append('\n')
        }
        return if (builder.length <= 16) "" else builder.toString().trimEnd()
    }

    /** The one line the memory screen shows for a row: where it came from and when. */
    fun provenanceOf(memory: MemoryEntity): String {
        val when_ = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(memory.createdAtEpochMs))
        val turn = if (memory.turnIndex <= 0) "typed by hand" else "turn " + memory.turnIndex
        val where = if (memory.tabId.isBlank()) memory.providerLabel else memory.providerLabel + " · " + memory.tabId
        return where + " · " + turn + " · " + when_
    }
}

/**
 * Long-term memory: saving, finding, and the block a turn carries.
 *
 * Reference: OmniAndroid `data/memory/MemoryService.kt` — `:39` `remember`, `:76` `search`, `:114`
 * `contextFor`. Scope of this cut, as agreed: explicit remember, keyword recall capped at
 * [MemoryContext.MAX_MEMORIES], and nothing written unless the person asked. No automatic capture, no
 * background pass over pages he opens, no embeddings.
 *
 * Every entry point takes something a person did: a typed memory, a deleted memory, or a request he
 * already triggered.
 */
class MemoryService(
    private val store: MemoryStore,
    private val now: () -> Long = { System.currentTimeMillis() }
) {

    /**
     * Saves one memory. Returns its id, or 0 when there was nothing to save.
     *
     * The content is capped rather than rejected: a person pasting a long note still gets it remembered, cut
     * at [MAX_CONTENT_CHARS], because refusing would lose the whole note over its length.
     */
    suspend fun remember(
        content: String,
        providerId: String,
        providerLabel: String,
        tabId: String,
        turnIndex: Int,
        sourceUrl: String
    ): Long {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return 0
        return store.insert(
            MemoryEntity(
                content = trimmed.take(MAX_CONTENT_CHARS),
                providerId = providerId.trim(),
                providerLabel = providerLabel.trim().ifBlank { providerId.trim() },
                tabId = tabId.trim(),
                turnIndex = turnIndex.coerceAtLeast(0),
                sourceUrl = sourceUrl.trim(),
                createdAtEpochMs = now()
            )
        )
    }

    suspend fun all(): List<MemoryEntity> = store.all()

    suspend fun count(): Int = store.count()

    suspend fun forget(id: Long) = store.deleteById(id)

    suspend fun forgetAll() = store.deleteAll()

    /**
     * The memories that answer [query], best first.
     *
     * The rule, stated so it can be argued with: the first four meaningful words of the query; every memory
     * scored by [MemoryScoring.keywordScore]; anything scoring zero dropped; best first, newest breaking a
     * tie; at most [limit]. No query words means no recall at all rather than everything.
     */
    suspend fun recall(query: String, limit: Int = MemoryContext.MAX_MEMORIES): List<MemoryEntity> {
        val words = MemoryScoring.tokens(query)
        if (words.isEmpty()) return emptyList()
        val scored = store.all().mapNotNull { memory ->
            val score = MemoryScoring.keywordScore(query, memory.content, memory.providerLabel)
            if (score <= 0.0) null else memory to score
        }
        return scored
            .sortedWith(compareByDescending<Pair<MemoryEntity, Double>> { it.second }
                .thenByDescending { it.first.createdAtEpochMs })
            .take(limit.coerceAtLeast(0))
            .map { it.first }
    }

    /** The block a request carries, or an empty string when nothing is worth injecting. */
    suspend fun contextFor(query: String): String {
        if (query.isBlank()) return ""
        val found = recall(query, MemoryContext.MAX_MEMORIES)
        return MemoryContext.build(
            found.map { memory -> MemoryContext.Item(memory.content, MemoryContext.provenanceOf(memory)) }
        )
    }

    companion object {
        /** A single memory is capped at 2,000 characters: it is a note, not a document. */
        const val MAX_CONTENT_CHARS = 2_000
    }
}
