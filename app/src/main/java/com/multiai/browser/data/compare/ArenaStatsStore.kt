package com.multiai.browser.data.compare

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.pow
import kotlin.math.roundToInt

enum class ArenaOutcome { LEFT_WIN, RIGHT_WIN, TIE }

data class SavedArenaVote(
    val id: String,
    val createdAtMs: Long,
    val leftProviderId: String,
    val leftLabel: String,
    val rightProviderId: String,
    val rightLabel: String,
    val outcome: ArenaOutcome,
    val promptSnippet: String = ""
)

data class ProviderArenaStanding(
    val providerId: String,
    val label: String,
    val wins: Int,
    val ties: Int,
    val losses: Int,
    val rating: Int
) {
    val matches: Int get() = wins + ties + losses
    val winRatePercent: Int
        get() = if (matches == 0) 0 else (((wins + ties * 0.5) * 100.0) / matches).roundToInt()
}

/**
 * Chatbot Arena / LMSYS-style blind/side-by-side voting leaderboard with Elo rating (K=32, base 1200).
 */
object ArenaStatsCodec {

    const val INITIAL_RATING = 1200.0
    const val K_FACTOR = 32.0
    const val MAX_VOTES = 200

    fun encode(votes: List<SavedArenaVote>): String {
        val array = JSONArray()
        votes.take(MAX_VOTES).forEach { vote ->
            array.put(
                JSONObject().apply {
                    put("id", vote.id)
                    put("createdAtMs", vote.createdAtMs)
                    put("leftProviderId", vote.leftProviderId)
                    put("leftLabel", vote.leftLabel)
                    put("rightProviderId", vote.rightProviderId)
                    put("rightLabel", vote.rightLabel)
                    put("outcome", vote.outcome.name)
                    put("promptSnippet", vote.promptSnippet)
                }
            )
        }
        return array.toString()
    }

    fun decode(raw: String?): List<SavedArenaVote> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val out = ArrayList<SavedArenaVote>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            val leftId = obj.optString("leftProviderId").trim()
            val rightId = obj.optString("rightProviderId").trim()
            val outcome = runCatching {
                ArenaOutcome.valueOf(obj.optString("outcome"))
            }.getOrNull() ?: continue
            if (id.isEmpty() || leftId.isEmpty() || rightId.isEmpty()) continue
            out.add(
                SavedArenaVote(
                    id = id,
                    createdAtMs = obj.optLong("createdAtMs", 0L),
                    leftProviderId = leftId,
                    leftLabel = obj.optString("leftLabel", leftId),
                    rightProviderId = rightId,
                    rightLabel = obj.optString("rightLabel", rightId),
                    outcome = outcome,
                    promptSnippet = obj.optString("promptSnippet")
                )
            )
        }
        return out
    }

    private data class MutableRow(
        val providerId: String,
        var label: String,
        var wins: Int = 0,
        var ties: Int = 0,
        var losses: Int = 0,
        var rating: Double = INITIAL_RATING
    )

    fun computeStandings(votes: List<SavedArenaVote>): List<ProviderArenaStanding> {
        if (votes.isEmpty()) return emptyList()
        val map = LinkedHashMap<String, MutableRow>()
        // Chronological order ensures stable Elo progression.
        for (vote in votes.sortedBy { it.createdAtMs }) {
            val left = map.getOrPut(vote.leftProviderId) {
                MutableRow(vote.leftProviderId, vote.leftLabel.ifBlank { vote.leftProviderId })
            }
            val right = map.getOrPut(vote.rightProviderId) {
                MutableRow(vote.rightProviderId, vote.rightLabel.ifBlank { vote.rightProviderId })
            }
            if (vote.leftLabel.isNotBlank()) left.label = vote.leftLabel
            if (vote.rightLabel.isNotBlank()) right.label = vote.rightLabel

            val expectedLeft = 1.0 / (1.0 + 10.0.pow((right.rating - left.rating) / 400.0))
            val expectedRight = 1.0 - expectedLeft
            val (scoreLeft, scoreRight) = when (vote.outcome) {
                ArenaOutcome.LEFT_WIN -> {
                    left.wins++
                    right.losses++
                    1.0 to 0.0
                }
                ArenaOutcome.RIGHT_WIN -> {
                    right.wins++
                    left.losses++
                    0.0 to 1.0
                }
                ArenaOutcome.TIE -> {
                    left.ties++
                    right.ties++
                    0.5 to 0.5
                }
            }
            left.rating += K_FACTOR * (scoreLeft - expectedLeft)
            right.rating += K_FACTOR * (scoreRight - expectedRight)
        }
        return map.values
            .map {
                ProviderArenaStanding(
                    providerId = it.providerId,
                    label = it.label,
                    wins = it.wins,
                    ties = it.ties,
                    losses = it.losses,
                    rating = it.rating.roundToInt()
                )
            }
            .sortedWith(
                compareByDescending<ProviderArenaStanding> { it.rating }
                    .thenByDescending { it.wins }
                    .thenBy { it.label.lowercase() }
            )
    }
}

class ArenaStatsStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun loadVotes(): List<SavedArenaVote> =
        ArenaStatsCodec.decode(prefs.getString(KEY_VOTES, "[]"))

    fun recordVote(
        session: CompareSession,
        outcome: ArenaOutcome,
        nowMs: Long = System.currentTimeMillis()
    ): List<SavedArenaVote> {
        val vote = SavedArenaVote(
            id = "vote_$nowMs",
            createdAtMs = nowMs,
            leftProviderId = session.left.providerId,
            leftLabel = session.left.providerLabel,
            rightProviderId = session.right.providerId,
            rightLabel = session.right.providerLabel,
            outcome = outcome,
            promptSnippet = session.prompt.trim().take(80)
        )
        val updated = (listOf(vote) + loadVotes()).take(ArenaStatsCodec.MAX_VOTES)
        prefs.edit().putString(KEY_VOTES, ArenaStatsCodec.encode(updated)).apply()
        return updated
    }

    fun clear() {
        prefs.edit().remove(KEY_VOTES).apply()
    }

    fun replaceAll(votes: List<SavedArenaVote>): List<SavedArenaVote> {
        val limited = votes.take(ArenaStatsCodec.MAX_VOTES)
        prefs.edit().putString(KEY_VOTES, ArenaStatsCodec.encode(limited)).apply()
        return limited
    }

    companion object {
        const val FILE_NAME = "arena_stats"
        const val KEY_VOTES = "votes"
    }
}
