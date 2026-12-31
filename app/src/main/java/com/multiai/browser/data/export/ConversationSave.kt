package com.multiai.browser.data.export

/**
 * r309: the one place a conversation row and its attachment record are written, in that order.
 *
 * Every save in the app goes through [insertThenRecord]. It calls the site's own insert, and only when that
 * insert returned an id that can name a row does it hand a [SavedConversationRow] to the site's record write.
 * The record callback therefore cannot run before the row exists, and cannot run at all when the insert
 * stored nothing - not because a caller remembered the order, but because the value it needs does not exist
 * until the insert has returned.
 *
 * [insert] is not wrapped. An insert that throws throws here exactly as it did before, so every site keeps
 * its own failure handling: the merge path still deletes a merged file whose row was never written, and the
 * two compression paths still report their own errors. This function adds a dependency between two steps and
 * changes nothing else about them.
 *
 * Inline, for one reason that matters at the call sites: a site's insert is a suspending database call made
 * inside its own coroutine context, and an inlined lambda may suspend where the caller already does, so no
 * site has to be restructured to pass it. It also means the row id travels back out to the caller that needs
 * it - the handoff event records it - so a block's value stays the id rather than the record write beside it.
 */
object ConversationSave {

    /**
     * Inserts the conversation, then writes its record beside it. Returns the id the insert returned.
     *
     * [transcriptFilePath] is the file the row points at, which is where the record goes: the two cannot
     * disagree, because both come from the same argument the site used to build its entity.
     */
    inline fun insertThenRecord(
        transcriptFilePath: String,
        insert: () -> Long,
        record: (SavedConversationRow) -> Unit
    ): Long {
        val rowId = insert()
        val row = SavedConversationRow.afterInsert(rowId, transcriptFilePath)
        if (row != null) record(row)
        return rowId
    }
}
