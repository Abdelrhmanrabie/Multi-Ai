package com.multiai.browser

import com.multiai.browser.data.compare.CompareHistoryCodec
import com.multiai.browser.data.compare.CompareSession
import com.multiai.browser.data.compare.CompareSide
import com.multiai.browser.data.compare.CompareSideStatus
import com.multiai.browser.data.compare.SavedCompareRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompareHistoryCodecTest {

    @Test
    fun roundTripsCompareRecordsPreservingLatencyAndStatus() {
        val record = SavedCompareRecord(
            id = "cmp_1700000000000",
            createdAtMs = 1700000000000L,
            session = CompareSession(
                prompt = "Summarize CAP theorem",
                left = CompareSide(
                    providerId = "chatgpt",
                    providerLabel = "ChatGPT",
                    tabId = "chatgpt-1",
                    status = CompareSideStatus.ANSWERED,
                    answer = "Consistency, Availability, Partition tolerance.",
                    latencyMs = 1350L
                ),
                right = CompareSide(
                    providerId = "gemini",
                    providerLabel = "Gemini",
                    tabId = "gemini-1",
                    status = CompareSideStatus.FAILED,
                    failureReason = "Timed out",
                    latencyMs = 5000L
                )
            )
        )
        val encoded = CompareHistoryCodec.encode(listOf(record))
        val decoded = CompareHistoryCodec.decode(encoded)
        assertEquals(1, decoded.size)
        val restored = decoded.first()
        assertEquals(record.id, restored.id)
        assertEquals(record.createdAtMs, restored.createdAtMs)
        assertEquals("Summarize CAP theorem", restored.session.prompt)
        assertEquals(CompareSideStatus.ANSWERED, restored.session.left.status)
        assertEquals(1350L, restored.session.left.latencyMs)
        assertEquals(CompareSideStatus.FAILED, restored.session.right.status)
        assertEquals("Timed out", restored.session.right.failureReason)
    }

    @Test
    fun decodeHandlesMalformedOrEmptyInputGracefully() {
        assertTrue(CompareHistoryCodec.decode(null).isEmpty())
        assertTrue(CompareHistoryCodec.decode("").isEmpty())
        assertTrue(CompareHistoryCodec.decode("not-json").isEmpty())
    }
}
