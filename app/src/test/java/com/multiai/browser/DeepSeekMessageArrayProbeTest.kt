package com.multiai.browser

import com.multiai.browser.scraper.TranscriptExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * r338: where the DeepSeek parser looks for the message array.
 *
 * The source probes three locations before giving up - `data.biz_data.chat_messages`, `biz_data.messages` and
 * `data.messages` (promptfold b3a5b949 `deepseek-api.ts:48-55`) - because, in its own words, the response field
 * locations are reverse-engineered and slightly uncertain. The parser here read only the first, so a payload of
 * either other shape produced nothing and the capture fell back to the DOM.
 */
class DeepSeekMessageArrayProbeTest {

    private fun parse(json: String) = TranscriptExtractor.parseDeepSeekHistoryJson(json, fallbackTitle = "DeepSeek")

    @Test
    fun theKnownShapeIsStillRead() {
        val json = """
            {"code":0,"data":{"biz_data":{"chat_session":{"title":"A chat"},"chat_messages":[
              {"role":"user","content":"hello"},
              {"role":"assistant","content":"hi there"}
            ]}}}
        """.trimIndent()
        val transcript = parse(json)
        assertNotNull(transcript)
        assertEquals(2, transcript!!.messages.size)
        assertEquals(listOf("user", "assistant"), transcript.messages.map { it.role })
    }

    @Test
    fun theBizDataMessagesShapeIsReadToo() {
        // deepseek-api.ts:52 - `biz_data.messages` is the source's second probe.
        val json = """
            {"code":0,"data":{"biz_data":{"messages":[
              {"role":"user","content":"hello"},
              {"role":"assistant","content":"hi there"}
            ]}}}
        """.trimIndent()
        val transcript = parse(json)
        assertNotNull("the source reads this shape, so this parser must too", transcript)
        assertEquals(2, transcript!!.messages.size)
        assertEquals(listOf("user", "assistant"), transcript.messages.map { it.role })
    }

    @Test
    fun theDataMessagesShapeIsReadToo() {
        // deepseek-api.ts:52 - `data.messages` is the third probe.
        val json = """{"data":{"messages":[{"role":"user","content":"hello"}]}}"""
        val transcript = parse(json)
        assertNotNull("the source reads this shape, so this parser must too", transcript)
        assertEquals(1, transcript!!.messages.size)
        assertEquals("user", transcript.messages[0].role)
    }

    @Test
    fun aPayloadWithNoMessageArrayAnywhereIsStillRefused() {
        assertEquals(null, parse("""{"code":0,"data":{"biz_data":{"chat_session":{"title":"x"}}}}"""))
        assertEquals(null, parse("not json"))
    }
}
