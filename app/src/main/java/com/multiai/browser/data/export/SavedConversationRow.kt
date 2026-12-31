package com.multiai.browser.data.export

/**
 * r309: proof that a conversation row exists, and the only thing an attachment record may be written for.
 *
 * The order this type encodes - insert the row, then write its record - used to be a comment and a careful
 * reading of five call sites. Reverse one of them and nothing failed, because a record could be written for
 * any path at all. Now a record cannot be written without one of these, and the only way to make one is
 * [afterInsert], which is handed the id the insert returned. A save site therefore has no expression that
 * writes a record before its row exists: the id it would need is the value the insert has not returned yet,
 * so a reversal is a compile error rather than a quiet orphan.
 *
 * It is not proof that the id names a row in the database - nothing in Kotlin can prove that - but it is the
 * difference between a rule someone remembers and a value that has to exist first. An id that cannot name a
 * row (zero or negative, which is what an insert that stored nothing gives back) and a blank path both
 * produce null, so the writer is not called at all and the capture survives without a record, which is the
 * rule this sidecar has followed since r302: the record is lost, the capture is not.
 */
class SavedConversationRow private constructor(
    /** The row id the insert returned. */
    val id: Long,
    /** The transcript file this conversation was saved as, and where its record sits. */
    val transcriptFilePath: String
) {
    companion object {
        /**
         * The one way to obtain a row: the id an insert returned, and the file that row points at.
         *
         * Null means "no row to write a record for". The caller writes nothing and says nothing; a save that
         * could not store its row has a bigger problem than a missing record.
         */
        fun afterInsert(rowId: Long, transcriptFilePath: String): SavedConversationRow? {
            if (rowId <= 0L) return null
            if (transcriptFilePath.isBlank()) return null
            return SavedConversationRow(rowId, transcriptFilePath)
        }
    }
}
