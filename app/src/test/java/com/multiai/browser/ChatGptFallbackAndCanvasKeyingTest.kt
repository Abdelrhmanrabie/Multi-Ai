package com.multiai.browser

import com.multiai.browser.scraper.TranscriptExtractor
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r340: the two ChatGPT differences r339 reported and left alone.
 *
 * 1. With no `current_node` the source exports every message-bearing node ordered by `create_time`
 *    (promptfold b3a5b949 `chatgpt-api.ts:126-131`); this parser picked the first childless node and exported one
 *    chain, so a payload without `current_node` lost the branches the tree still holds.
 * 2. The canvas replay keyed on a `tool`-role reply whose parent call names the tool. The source keys on one
 *    assistant node whose `recipient` starts `canmore.` (`:157-159`, `:185-218`), so a payload of that shape
 *    produced no canvas document here. Both keyings are accepted now; the old one is unchanged.
 */
class ChatGptFallbackAndCanvasKeyingTest {

    private fun parsed(payload: String) = TranscriptExtractor.parseChatGptConversationJson(payload)

    private fun messageNode(
        id: String,
        parent: String?,
        role: String,
        text: String,
        created: Double,
        recipient: String = "all",
        canvas: JSONObject? = null
    ): JSONObject = JSONObject().apply {
        put("id", id)
        put("parent", parent ?: JSONObject.NULL)
        put("children", JSONArray())
        put(
            "message",
            JSONObject().apply {
                put("id", id)
                put("author", JSONObject().put("role", role))
                put("recipient", recipient)
                put("content", JSONObject().put("content_type", "text").put("parts", JSONArray().put(text)))
                put("create_time", created)
                if (canvas != null) put("metadata", JSONObject().put("canvas", canvas))
            }
        )
    }

    private fun conversation(nodes: List<JSONObject>, current: String?): String {
        val mapping = JSONObject().apply {
            put(
                "root",
                JSONObject().apply {
                    put("id", "root")
                    put("message", JSONObject.NULL)
                    put("parent", JSONObject.NULL)
                    put("children", JSONArray())
                }
            )
        }
        for (node in nodes) {
            val parent = node.opt("parent") as? String ?: "root"
            mapping.getJSONObject(parent).getJSONArray("children").put(node.getString("id"))
            mapping.put(node.getString("id"), node)
        }
        return JSONObject().apply {
            put("title", "Test chat")
            put("conversation_id", "conv-1")
            if (current != null) put("current_node", current)
            put("mapping", mapping)
        }.toString()
    }

    @Test
    fun withoutCurrentNodeEveryBranchIsExportedInTimeOrder() {
        // Two branches off u1: a1 -> u2 and the abandoned a1b. No current_node, so the tree is all we have.
        val payload = conversation(
            listOf(
                messageNode("u1", null, "user", "first question", 1.0),
                messageNode("a1", "u1", "assistant", "first answer", 2.0),
                messageNode("u2", "a1", "user", "follow up", 3.0),
                messageNode("a1b", "u1", "assistant", "the other branch's answer", 4.0)
            ),
            current = null
        )
        val transcript = parsed(payload)
        assertNotNull(transcript)
        val messages = transcript!!.messages
        assertEquals("every message node is exported, not one chain", 4, messages.size)
        assertEquals(
            listOf("first question", "first answer", "follow up", "the other branch's answer"),
            messages.map { it.segments.first().content }
        )
    }

    @Test
    fun withCurrentNodeTheActiveBranchStillWins() {
        // The branch walk is unchanged: the abandoned branch stays out when current_node says which one is live.
        val payload = conversation(
            listOf(
                messageNode("u1", null, "user", "first question", 1.0),
                messageNode("a1", "u1", "assistant", "first answer", 2.0),
                messageNode("u2", "a1", "user", "follow up", 3.0),
                messageNode("a1b", "u1", "assistant", "the other branch's answer", 4.0)
            ),
            current = "u2"
        )
        val messages = parsed(payload)!!.messages
        assertEquals(3, messages.size)
        val all = messages.joinToString("\n") { message -> message.segments.joinToString("\n") { it.content } }
        assertFalse("the abandoned branch is not the conversation", all.contains("the other branch's answer"))
    }

    @Test
    fun aCanmoreRecipientNodeIsTheCanvasCallTheSourceReads() {
        // The source's shape: one assistant node whose recipient is the canmore tool, carrying its own payload
        // and its own metadata.canvas. Before r340 this node was dropped as non-prose and produced no document.
        val call = messageNode(
            id = "c1",
            parent = "u1",
            role = "assistant",
            text = """{"name":"chart.md","content":"# Chart\nline one of the document","type":"document"}""",
            created = 2.0,
            recipient = "canmore.create_textdoc",
            canvas = JSONObject().put("textdoc_id", "doc-1").put("textdoc_type", "document")
        )
        val payload = conversation(
            listOf(
                messageNode("u1", null, "user", "draw me a chart", 1.0),
                call
            ),
            current = "c1"
        )
        val messages = parsed(payload)!!.messages
        val all = messages.joinToString("\n") { message -> message.segments.joinToString("\n") { it.content } }
        assertTrue("the document body is part of the transcript", all.contains("line one of the document"))
        assertTrue("the canvas block is labelled", all.contains("Canvas"))
    }
}
