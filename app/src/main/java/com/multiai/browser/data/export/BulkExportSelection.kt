package com.multiai.browser.data.export

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * r295: one line in the bulk-export selection list.
 *
 * The list is a view over the conversations the archive would take, not a second gathering of them: every
 * row is built from the same [BulkExportItem] the archive is built from, so the list cannot show a
 * conversation the export does not have, or miss one it does. [unreadableReason] is the whole point of
 * the row: a conversation whose stored file could not be read is listed with that fact, in its own line,
 * rather than being hidden or shown as an empty chat.
 */
data class BulkExportRow(
    val id: Long,
    val providerLabel: String,
    val title: String,
    val createdAtEpochMs: Long,
    val bytes: Int,
    val messageCount: Int,
    val completeness: Completeness,
    val unreadableReason: String? = null
) {
    val readable: Boolean get() = unreadableReason == null

    /** The word this row shows for its state: the file's own verdict, or the read failure that stands in for it. */
    val stateLabel: String get() = if (unreadableReason != null) "could not be read" else completeness.label

    val titleLine: String get() = title.trim().ifBlank { "(untitled conversation)" }

    /** Provider, date, size, state: one line, in that order, so two rows are comparable at a glance. */
    val detailLine: String
        get() = buildString {
            append(providerLabel.trim().ifBlank { "unknown provider" })
            append(" · ")
            append(day(createdAtEpochMs))
            append(" · ")
            append(BulkExportSelection.humanSize(bytes))
            append(" · ")
            append(messageCount)
            append(if (messageCount == 1) " message · " else " messages · ")
            append(stateLabel)
        }

    /** The reason, only when there is one. A readable row has nothing to explain. */
    val problemLine: String?
        get() = unreadableReason?.let { "could not be read: $it" }

    private fun day(ms: Long): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(ms))
}

/**
 * r295: the selection rules, kept pure so they can be tested without a screen.
 *
 * Every function here works on ids and rows, never on the database or the file system. The ViewModel
 * gathers the conversations once and hands them in; nothing in this file can gather a second list.
 */
object BulkExportSelection {

    /** One row per conversation, in the order the archive will write them (oldest first, then by id). */
    fun rows(items: List<BulkExportItem>): List<BulkExportRow> =
        items.sortedWith(compareBy({ it.createdAtEpochMs }, { it.id })).map { item ->
            BulkExportRow(
                id = item.id,
                providerLabel = item.providerLabel,
                title = item.title,
                createdAtEpochMs = item.createdAtEpochMs,
                bytes = item.markdown.toByteArray(Charsets.UTF_8).size,
                messageCount = item.messageCount,
                completeness = BulkExport.assess(
                    item.messageCount,
                    item.markdown,
                    item.streamedTurnCount,
                    item.readError
                ),
                unreadableReason = item.readError
            )
        }

    /** Everything checked: what the sheet starts with, so "export" without touching a box means all. */
    fun allSelected(rows: List<BulkExportRow>): Set<Long> = rows.map { it.id }.toSet()

    fun toggle(selected: Set<Long>, id: Long): Set<Long> =
        if (selected.contains(id)) selected - id else selected + id

    /** The select-all box: everything when anything is unchecked, nothing when everything is checked. */
    fun selectAllOrNone(rows: List<BulkExportRow>, selected: Set<Long>): Set<Long> =
        if (selected.containsAll(allSelected(rows))) emptySet() else allSelected(rows)

    fun allChecked(rows: List<BulkExportRow>, selected: Set<Long>): Boolean =
        rows.isNotEmpty() && selected.containsAll(rows.map { it.id })

    /** The archive input for this selection: a filter over the same list, never a second gather. */
    fun selectedItems(items: List<BulkExportItem>, selected: Set<Long>): List<BulkExportItem> =
        items.filter { selected.contains(it.id) }

    /** The line beside the export button. Says both numbers, so a partial selection is visible before the tap. */
    fun countLine(selectedCount: Int, totalCount: Int): String =
        "$selectedCount of $totalCount selected"

    /** Bytes in the unit a person reads, and no invented precision below a kilobyte. */
    fun humanSize(bytes: Int): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
        else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    }
}
