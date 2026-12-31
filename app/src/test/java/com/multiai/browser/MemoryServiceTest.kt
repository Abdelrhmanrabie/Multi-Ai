package com.multiai.browser

import com.multiai.browser.data.MemoryContext
import com.multiai.browser.data.MemoryService
import com.multiai.browser.data.MemoryStore
import com.multiai.browser.data.local.MemoryEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R08: the memory rules, without a database.
 *
 * The store is a list here, which is the point of [MemoryStore] being an interface: what a memory is, which
 * ones a turn recalls, and what the block says are all rules, and none of them need Room to be wrong.
 *
 * Every test would have failed before this round: none of these types existed.
 */
class MemoryServiceTest {

    private class FakeStore : MemoryStore {
        val rows = ArrayList<MemoryEntity>()
        private var nextId = 1L

        override suspend fun insert(memory: MemoryEntity): Long {
            val id = nextId++
            rows.add(memory.copy(id = id))
            return id
        }

        override suspend fun all(): List<MemoryEntity> = rows.sortedByDescending { it.createdAtEpochMs }

        override suspend fun count(): Int = rows.size

        override suspend fun deleteById(id: Long) {
            rows.removeAll { it.id == id }
        }

        override suspend fun deleteAll() {
            rows.clear()
        }
    }

    private fun service(store: FakeStore, now: () -> Long = { 1_700_000_000_000L }) =
        MemoryService(store = store, now = now)

    @Test
    fun aTypedMemoryKeepsItsProvenanceAndSaysItWasTypedByHand() = runBlocking {
        val store = FakeStore()
        val service = service(store)

        val id = service.remember(
            content = "  Prefers Kotlin coroutines over threads  ",
            providerId = "claude",
            providerLabel = "Claude #2",
            tabId = "claude-2",
            turnIndex = 0,
            sourceUrl = "https://claude.ai/chat/abc"
        )

        assertEquals(1L, id)
        val row = store.rows.single()
        assertEquals("Prefers Kotlin coroutines over threads", row.content)
        assertEquals("claude", row.providerId)
        assertEquals("Claude #2", row.providerLabel)
        assertEquals("claude-2", row.tabId)
        assertEquals(0, row.turnIndex)
        assertEquals("https://claude.ai/chat/abc", row.sourceUrl)
        assertEquals(1_700_000_000_000L, row.createdAtEpochMs)
        assertTrue(MemoryContext.provenanceOf(row).contains("typed by hand"))
        assertTrue(MemoryContext.provenanceOf(row).contains("Claude #2"))
    }

    @Test
    fun anEmptyNoteIsNotStored() = runBlocking {
        val store = FakeStore()

        val id = service(store).remember("   ", "claude", "Claude", "claude-1", 0, "")

        assertEquals(0L, id)
        assertEquals(0, store.rows.size)
    }

    @Test
    fun recallIsCappedAtFiveAndDropsWhatDoesNotMatch() = runBlocking {
        val store = FakeStore()
        val service = service(store)
        repeat(7) { index ->
            service.remember(
                content = "kotlin coroutines note number $index",
                providerId = "claude",
                providerLabel = "Claude",
                tabId = "claude-1",
                turnIndex = index + 1,
                sourceUrl = ""
            )
        }
        service.remember("the shopping list", "chatgpt", "ChatGPT", "chatgpt-1", 1, "")

        val recalled = service.recall("kotlin coroutines")

        assertEquals(MemoryContext.MAX_MEMORIES, recalled.size)
        assertTrue(recalled.all { it.content.contains("kotlin") })
    }

    @Test
    fun aQueryWithNoUsefulWordsRecallsNothingRatherThanEverything() = runBlocking {
        val store = FakeStore()
        val service = service(store)
        service.remember("kotlin coroutines", "claude", "Claude", "claude-1", 1, "")

        assertTrue(service.recall("the and of").isEmpty())
        assertTrue(service.recall("").isEmpty())
    }

    @Test
    fun theBlockSaysWhereEachMemoryCameFromAndThatItCanBeStale() = runBlocking {
        val store = FakeStore()
        val service = service(store)
        service.remember("Prefers coroutines", "claude", "Claude #2", "claude-2", 3, "")

        val block = service.contextFor("coroutines")

        assertTrue(block.contains("## Memory"))
        assertTrue(block.contains("can be out of date"))
        assertTrue(block.contains("Claude #2"))
        assertTrue(block.contains("turn 3"))
        assertTrue(block.contains("Prefers coroutines"))
    }

    @Test
    fun theBlockStaysUnderItsOwnCap() = runBlocking {
        val store = FakeStore()
        val service = service(store)
        repeat(MemoryContext.MAX_MEMORIES) { index ->
            service.remember(
                content = ("kotlin " + index + " ").repeat(400),
                providerId = "claude",
                providerLabel = "Claude",
                tabId = "claude-1",
                turnIndex = index,
                sourceUrl = ""
            )
        }

        val block = service.contextFor("kotlin")

        assertTrue("block was " + block.length + " chars", block.length <= MemoryContext.MAX_CHARS)
    }

    @Test
    fun deletingOneMemoryLeavesTheOthersAndDeletingAllClearsTheTable() = runBlocking {
        val store = FakeStore()
        val service = service(store)
        val first = service.remember("first", "claude", "Claude", "claude-1", 1, "")
        service.remember("second", "claude", "Claude", "claude-1", 2, "")

        service.forget(first)
        assertEquals(1, service.count())
        assertEquals("second", service.all().single().content)

        service.forgetAll()
        assertEquals(0, service.count())
    }
}
