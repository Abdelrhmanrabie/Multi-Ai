package com.multiai.browser.data.compare

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class SavedCompareRecord(
    val id: String,
    val createdAtMs: Long,
    val session: CompareSession
)

/**
 * Persists recent [CompareSession] runs in SharedPreferences so users can revisit or re-export past comparisons.
 */
object CompareHistoryCodec {

    const val MAX_ENTRIES = 30

    fun encode(records: List<SavedCompareRecord>): String {
        val array = JSONArray()
        records.take(MAX_ENTRIES).forEach { record ->
            array.put(
                JSONObject().apply {
                    put("id", record.id)
                    put("createdAtMs", record.createdAtMs)
                    put("prompt", record.session.prompt)
                    put("left", encodeSide(record.session.left))
                    put("right", encodeSide(record.session.right))
                }
            )
        }
        return array.toString()
    }

    fun decode(raw: String?): List<SavedCompareRecord> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val out = ArrayList<SavedCompareRecord>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            val prompt = obj.optString("prompt")
            val left = obj.optJSONObject("left")?.let(::decodeSide) ?: continue
            val right = obj.optJSONObject("right")?.let(::decodeSide) ?: continue
            if (id.isEmpty() || prompt.isBlank()) continue
            out.add(
                SavedCompareRecord(
                    id = id,
                    createdAtMs = obj.optLong("createdAtMs", 0L),
                    session = CompareSession(prompt = prompt, left = left, right = right)
                )
            )
        }
        return out
    }

    private fun encodeSide(side: CompareSide): JSONObject = JSONObject().apply {
        put("providerId", side.providerId)
        put("providerLabel", side.providerLabel)
        put("tabId", side.tabId)
        put("modelLabel", side.modelLabel)
        put("status", side.status.name)
        put("answer", side.answer)
        put("failureReason", side.failureReason)
        put("latencyMs", side.latencyMs)
    }

    private fun decodeSide(obj: JSONObject): CompareSide {
        val status = runCatching {
            CompareSideStatus.valueOf(obj.optString("status", CompareSideStatus.WAITING.name))
        }.getOrDefault(CompareSideStatus.WAITING)
        return CompareSide(
            providerId = obj.optString("providerId"),
            providerLabel = obj.optString("providerLabel"),
            tabId = obj.optString("tabId"),
            modelLabel = obj.optString("modelLabel", CompareSide.MODEL_NOT_REPORTED),
            status = status,
            answer = obj.optString("answer"),
            failureReason = obj.optString("failureReason"),
            latencyMs = obj.optLong("latencyMs", 0L)
        )
    }
}

class CompareHistoryStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun load(): List<SavedCompareRecord> =
        CompareHistoryCodec.decode(prefs.getString(KEY_HISTORY, "[]"))

    fun append(session: CompareSession, nowMs: Long = System.currentTimeMillis()): List<SavedCompareRecord> {
        val entry = SavedCompareRecord(
            id = "cmp_$nowMs",
            createdAtMs = nowMs,
            session = session
        )
        val updated = (listOf(entry) + load()).take(CompareHistoryCodec.MAX_ENTRIES)
        prefs.edit().putString(KEY_HISTORY, CompareHistoryCodec.encode(updated)).apply()
        return updated
    }

    fun clear() {
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    fun replaceAll(records: List<SavedCompareRecord>): List<SavedCompareRecord> {
        val limited = records.take(CompareHistoryCodec.MAX_ENTRIES)
        prefs.edit().putString(KEY_HISTORY, CompareHistoryCodec.encode(limited)).apply()
        return limited
    }

    companion object {
        const val FILE_NAME = "compare_history"
        const val KEY_HISTORY = "records"
    }
}
