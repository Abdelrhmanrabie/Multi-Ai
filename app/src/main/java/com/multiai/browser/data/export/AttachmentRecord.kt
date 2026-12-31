package com.multiai.browser.data.export

/**
 * r300: one file the app itself handed to a page, and whether the page showed it.
 *
 * The fact is known in exactly one place - the attach rotation (r276) that tries the picker, a paste and a
 * drop and stops when the file's **name** appears on the page - so this record is built there and nowhere
 * else. It is never inferred from the transcript text afterwards: a conversation that talks about a file
 * did not attach one.
 *
 * [attached] is the page's answer, not the app's intent. A rotation that tried all three ways and never saw
 * the name produces a record with `attached = false`, because that is what happened - and the r276 rule
 * ("the file did not land") survives into the record instead of being rounded up to a success.
 */
data class AttachmentRecord(
    val fileName: String,
    val attached: Boolean,
    /** The method that landed it, or the last one tried when none did. Empty when nothing was dispatched. */
    val method: String,
    val providerLabel: String,
    val atMs: Long,
    /** The turn it belongs to, 1-based; 0 when the app could not tie it to one. */
    val turn: Int = 0
) {
    /** One line, in the words a reader needs: what, whether, and how. */
    val sentence: String
        get() {
            val how = method.ifBlank { "no method" }
            return if (attached) {
                "$fileName - attached, confirmed on the page (via $how)"
            } else {
                "$fileName - did not land; the page never showed its name (last tried: $how)"
            }
        }

    /** r302: one line of the sidecar. JSON, so a name holding a quote or a newline survives the round trip. */
    fun toJsonLine(): String = org.json.JSONObject().apply {
        put("file", fileName)
        put("attached", attached)
        put("method", method)
        put("provider", providerLabel)
        put("at", atMs)
        put("turn", turn)
    }.toString()

    companion object {
        /** Reads one sidecar line, or null when it is not a record. Never throws on bad input. */
        fun fromJsonLine(line: String): AttachmentRecord? {
            val obj = runCatching { org.json.JSONObject(line) }.getOrNull() ?: return null
            val fileName = obj.optString("file")
            if (fileName.isBlank() && !obj.has("file")) return null
            return AttachmentRecord(
                fileName = fileName,
                attached = obj.optBoolean("attached", false),
                method = obj.optString("method"),
                providerLabel = obj.optString("provider"),
                atMs = obj.optLong("at", 0L),
                turn = obj.optInt("turn", 0)
            )
        }

        /** The rotation saw the file's name on the page. */
        fun landed(
            fileName: String,
            method: String,
            providerLabel: String,
            atMs: Long,
            turn: Int = 0
        ): AttachmentRecord = AttachmentRecord(fileName, true, method, providerLabel, atMs, turn)

        /** The rotation finished without the name ever appearing. */
        fun didNotLand(
            fileName: String,
            lastMethodTried: String,
            providerLabel: String,
            atMs: Long,
            turn: Int = 0
        ): AttachmentRecord = AttachmentRecord(fileName, false, lastMethodTried, providerLabel, atMs, turn)
    }
}

/**
 * r300: what the app knows about one conversation's attachments, and whether it knows anything at all.
 *
 * [recorded] is the whole point of this type. A conversation captured before this round has no records, and
 * that is not the same fact as "it had no attachments": the app did not look. So the document says which of
 * the two it is rather than printing an empty list that reads as a denial.
 */
data class AttachmentLog(
    val records: List<AttachmentRecord> = emptyList(),
    val recorded: Boolean = false,
    /** r302: why there is no record, when there is none - missing sidecar, or one that could not be read. */
    val reason: String? = null
) {
    val landed: List<AttachmentRecord> get() = records.filter { it.attached }
    val failed: List<AttachmentRecord> get() = records.filter { !it.attached }

    fun forTurn(turn: Int): List<AttachmentRecord> = records.filter { it.turn == turn }

    /** The records the app could not tie to a turn. */
    val untied: List<AttachmentRecord> get() = records.filter { it.turn <= 0 }

    /** "1 file attached, 1 did not land", or the honest sentence when nothing was recorded. */
    fun summaryLine(): String = when {
        !recorded -> "no attachment record was kept for this conversation"
        records.isEmpty() -> "no file was attached in this conversation"
        else -> buildList {
            if (landed.isNotEmpty()) add("${landed.size} file(s) attached")
            if (failed.isNotEmpty()) add("${failed.size} did not land")
        }.joinToString(", ")
    }

    companion object {
        /** Nothing was looked at: an older conversation, or one captured before the log existed. */
        val NOT_RECORDED = AttachmentLog(emptyList(), recorded = false)

        fun of(records: List<AttachmentRecord>): AttachmentLog =
            AttachmentLog(records, recorded = true)
    }
}
