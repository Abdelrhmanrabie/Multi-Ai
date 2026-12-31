package com.multiai.browser.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One thing the user asked the app to remember, with where it came from.
 *
 * The provenance columns are the point of the table, not decoration: a memory the user cannot trace is a
 * memory he cannot trust, so every row says which provider it came from, which tab, which turn of the
 * conversation, which page, and when. A row typed by hand carries [turnIndex] 0, which means exactly that —
 * it was not taken from a turn.
 */
@Entity(tableName = "memories")
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val content: String,
    val providerId: String,
    val providerLabel: String,
    val tabId: String,
    /** 0 when the memory was typed by hand rather than taken from a turn. */
    val turnIndex: Int,
    val sourceUrl: String,
    val createdAtEpochMs: Long
)
