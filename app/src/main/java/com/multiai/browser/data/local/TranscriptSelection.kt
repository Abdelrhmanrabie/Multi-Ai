package com.multiai.browser.data.local

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * r343: choosing several saved chats at once.
 *
 * The selection is a set of row ids, never a set of positions in the visible list. That is what keeps it honest
 * when the search field from r342 narrows the list: a chat selected before a search stays selected after it, and a
 * select-all only ever touches the rows that are on screen at that moment. A selection that lived in the visible
 * list would silently drop rows the moment somebody typed.
 *
 * Shape followed: MoveChat's library (`src/popup/components/LibraryView.tsx:114` exports the whole library as one dated file; MIT) and
 * ai-chat-exporter (`ai-chat-exporter.user.js:2170`, select-all plus a batch export).
 */
object TranscriptSelection {

    /** A row's checkbox: selected becomes unselected and the other way round. */
    fun toggle(selected: Set<Long>, id: Long): Set<Long> =
        if (id in selected) selected - id else selected + id

    /**
     * "Select all" over what is visible right now: the visible ids are added and nothing else is removed, so a
     * selection made before a search survives it.
     */
    fun selectAll(selected: Set<Long>, visibleIds: Collection<Long>): Set<Long> =
        selected + visibleIds.toSet()

    /** True only when every visible row is selected, and false for an empty list - "all of nothing" is not a state. */
    fun allVisibleSelected(selected: Set<Long>, visibleIds: Collection<Long>): Boolean =
        visibleIds.isNotEmpty() && visibleIds.all { it in selected }

    /**
     * The selected rows, in the order the library gave them - not the order they were clicked, so an export reads
     * like the list the person is looking at.
     */
    fun selectedRows(rows: List<ChatTranscriptEntity>, selected: Set<Long>): List<ChatTranscriptEntity> =
        rows.filter { it.id in selected }

    /**
     * The files the selected rows point at: the transcript and the raw copy, each once, blanks skipped. Deleting a
     * row from the list must not leave the conversation on disk, which is what this round's delete does.
     */
    fun filesOf(rows: List<ChatTranscriptEntity>): List<String> {
        val out = LinkedHashSet<String>()
        for (row in rows) {
            if (row.transcriptFilePath.isNotBlank()) out.add(row.transcriptFilePath)
            if (row.rawTranscriptPath.isNotBlank()) out.add(row.rawTranscriptPath)
        }
        return out.toList()
    }

    /** The one confirmation the delete asks, by count, naming what it removes. */
    fun deleteMessage(count: Int): String {
        val noun = if (count == 1) "saved chat" else "saved chats"
        return "Delete $count $noun and the transcript files they point at? This cannot be undone."
    }

    /** One file for the whole selection, dated so two exports in a day do not overwrite each other. */
    fun exportFileName(count: Int, nowMs: Long): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))
        val noun = if (count == 1) "chat" else "chats"
        return "multiai-saved-$count-$noun-$stamp.md"
    }
}
