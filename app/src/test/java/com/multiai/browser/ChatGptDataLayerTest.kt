package com.multiai.browser

import com.multiai.browser.scraper.DataLayerMechanism
import com.multiai.browser.scraper.PageDataLayer
import com.multiai.browser.scraper.TranscriptExtractor
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r314: the ChatGPT data layer.
 *
 * The payloads here are built the way promptfold builds its own ChatGPT fixtures
 * (`packages/core/src/capture/platforms/chatgpt/chatgpt-api.test.ts:11-41`, MIT, commit b3a5b94): a
 * `mapping` of nodes with a `root` whose message is null, each node carrying `parent`, `children` and a
 * `message` with `author.role`, `recipient` and `content.content_type`/`parts`, and `current_node` pointing
 * at the last one. That project has no `__fixtures__` directory for ChatGPT; this builder is its fixture.
 *
 * The two-node canvas shape in `aCanvasDocumentIsReplayedOutOfTheProse` is the wire shape this app's own
 * canvas replay already reads (`TranscriptExtractor.kt`, the canmore replay: a call node with
 * `recipient: "canmore.create_textdoc"` and a `tool` reply carrying `metadata.canvas.textdoc_id`).
 * promptfold's own fixture compresses those two nodes into one, which its normalizer reads but which is not
 * what the endpoint returns.
 */
class ChatGptDataLayerTest {

    private val timestamp = 1764004484000L

    private data class Node(
        val id: String,
        val role: String = "assistant",
        val text: String = "",
        val recipient: String = "all",
        val hidden: Boolean = false
    )

    /** promptfold's `tree()` builder, one node per entry, parent = the previous one. */
    private fun tree(nodes: List<Node>): String {
        val mapping = JSONObject()
        mapping.put(
            "root",
            JSONObject().apply {
                put("id", "root")
                put("message", JSONObject.NULL)
                put("parent", JSONObject.NULL)
                put("children", JSONArray())
            }
        )
        var prev = "root"
        for (node in nodes) {
            mapping.getJSONObject(prev).getJSONArray("children").put(node.id)
            val message = JSONObject().apply {
                put("id", node.id)
                put("author", JSONObject().put("role", node.role))
                put("recipient", node.recipient)
                put("content", JSONObject().put("content_type", "text").put("parts", JSONArray().put(node.text)))
                if (node.hidden) {
                    put(
                        "metadata",
                        JSONObject().put("is_visually_hidden_from_conversation", true)
                    )
                }
            }
            mapping.put(
                node.id,
                JSONObject().apply {
                    put("id", node.id)
                    put("parent", prev)
                    put("children", JSONArray())
                    put("message", message)
                }
            )
            prev = node.id
        }
        return JSONObject().apply {
            put("title", "Test chat")
            put("conversation_id", "conv-1")
            put("current_node", prev)
            put("mapping", mapping)
        }.toString()
    }

    private fun status(payload: String) = JSONObject().apply {
        put("done", true)
        put("ok", true)
        put("provider", "chatgpt")
        put("source", "chatgpt_backend_api_conversation")
        put("error", "")
        put("status", 200)
        put("payloadLength", payload.length)
        put("payload", payload)
    }.toString()

    private fun parsed(payload: String) = TranscriptExtractor.parseChatGptConversationJson(payload)

    // ── the request the page is asked to make ──────────────────────────────────────────────────────

    @Test
    fun theReaderTakesATokenFromTheSessionThenReadsTheConversation() {
        val script = PageDataLayer.buildReadScript("chatgpt")
        assertTrue("the token comes from the page's own session endpoint", script.contains("'/api/auth/session'"))
        assertTrue(script.contains("/backend-api/conversation/"))
        assertTrue("the conversation read is the one the page makes", script.contains("'Authorization': 'Bearer ' + token"))
        assertTrue(script.contains("credentials: 'include'"))
        assertTrue(script.contains("chatgpt.com"))
        assertTrue(script.contains("chat.openai.com"))
        assertTrue("the id is a uuid from /c/, as promptfold reads it", script.contains("[0-9a-fA-F-]{36}"))
        assertTrue(script.contains("if (P === 'chatgpt' && !isChatGpt) return unsupported('host');"))
        // A share link has no /c/ id, so the data layer stands aside and the DOM keeps handling shares.
        assertTrue(script.contains("no_conversation_id"))
    }

    @Test
    fun theChatGptMechanismNamesTheSourceItWasTakenFromAndItsBudget() {
        val taken = DataLayerMechanism.CHATGPT.takenFrom
        assertTrue(taken.contains("promptfold@b3a5b949a9d00d56740cea61e8527bed17f4355e"))
        assertTrue(taken.contains("chatgpt-api.ts"))
        assertTrue(taken.contains("MIT"))
        assertEquals("chatgpt", DataLayerMechanism.CHATGPT.providerId)
        assertEquals("chatgpt backend-api conversation", DataLayerMechanism.CHATGPT.label)
        // Two round trips, so the same budget the other two-request reader gets.
    }

    // ── what the payload becomes ──────────────────────────────────────────────────────────────────

    @Test
    fun theWholeBranchIsRecoveredIncludingTheFirstTopic() {
        // promptfold's own regression case: a DOM reader that had virtualised the first turns away saw
        // only the later ones, and this is the payload where that shows.
        val payload = tree(
            listOf(
                Node("u1", role = "user", text = "how do I get salary to an Australian account?"),
                Node("a1", text = "Provide BSB, Swift, account number. Consider tax."),
                Node("u2", role = "user", text = "write the internship confirmation email"),
                Node("a2", text = "Subject: Confirmation of Signed Internship Contract")
            )
        )
        val messages = parsed(payload)!!.messages
        assertEquals(4, messages.size)
        assertEquals(listOf("user", "assistant", "user", "assistant"), messages.map { it.role })
        assertTrue(
            "the first topic must not be dropped",
            messages[0].segments.joinToString("\n") { it.content }.contains("Australian account")
        )
    }

    @Test
    fun hiddenNodesAndTheSystemRoleAreNotTheConversation() {
        val payload = tree(
            listOf(
                Node("s1", role = "system", text = "you are helpful", hidden = true),
                Node("u1", role = "user", text = "real question")
            )
        )
        val messages = parsed(payload)!!.messages
        assertEquals(1, messages.size)
        assertEquals("real question", messages[0].segments.first().content)
    }

    @Test
    fun aToolNodeAddressedElsewhereIsNotProse() {
        // The same rule promptfold applies: only user and assistant prose addressed to `all` is the
        // conversation; a node addressed to a tool is plumbing.
        val payload = tree(
            listOf(
                Node("u1", role = "user", text = "run the numbers"),
                Node("a1", role = "assistant", text = "{\"python\":\"print(1)\"}", recipient = "python"),
                Node("a2", text = "The answer is 1.")
            )
        )
        val messages = parsed(payload)!!.messages
        assertEquals(2, messages.size)
        val all = messages.joinToString("\n") { message -> message.segments.joinToString("\n") { it.content } }
        assertFalse("a tool call is not a turn the reader saw", all.contains("print(1)"))
        assertTrue(all.contains("The answer is 1."))
    }

    @Test
    fun aCanvasDocumentIsReplayedOutOfTheProse() {
        val payload = JSONObject().apply {
            put("title", "Canvas chat")
            put("conversation_id", "conv-canvas")
            put("current_node", "t2")
            put(
                "mapping",
                JSONObject().apply {
                    put("root", JSONObject().apply {
                        put("id", "root"); put("message", JSONObject.NULL); put("parent", JSONObject.NULL)
                        put("children", JSONArray().put("u1"))
                    })
                    put("u1", JSONObject().apply {
                        put("id", "u1"); put("parent", "root"); put("children", JSONArray().put("c1"))
                        put("message", JSONObject().apply {
                            put("id", "u1"); put("author", JSONObject().put("role", "user"))
                            put("recipient", "all")
                            put("content", JSONObject().put("content_type", "text").put("parts", JSONArray().put("make a canvas")))
                        })
                    })
                    put("c1", JSONObject().apply {
                        put("id", "c1"); put("parent", "u1"); put("children", JSONArray().put("t1"))
                        put("message", JSONObject().apply {
                            put("id", "c1"); put("author", JSONObject().put("role", "assistant"))
                            put("recipient", "canmore.create_textdoc")
                            put("content", JSONObject().put("content_type", "text").put(
                                "parts",
                                JSONArray().put("{\"name\":\"essay\",\"type\":\"document\",\"content\":\"Hello DRAFT world\"}")
                            ))
                        })
                    })
                    put("t1", JSONObject().apply {
                        put("id", "t1"); put("parent", "c1"); put("children", JSONArray().put("t2"))
                        put("message", JSONObject().apply {
                            put("id", "t1")
                            put("author", JSONObject().put("role", "tool").put("name", "canmore.create_textdoc"))
                            put("recipient", "all")
                            put("content", JSONObject().put("content_type", "text").put("parts", JSONArray().put("{}")))
                            put("metadata", JSONObject().put("canvas", JSONObject().apply {
                                put("textdoc_id", "td1"); put("textdoc_type", "document"); put("title", "essay")
                            }))
                        })
                    })
                    put("t2", JSONObject().apply {
                        put("id", "t2"); put("parent", "t1"); put("children", JSONArray())
                        put("message", JSONObject().apply {
                            put("id", "t2")
                            put("author", JSONObject().put("role", "assistant"))
                            put("recipient", "all")
                            put("content", JSONObject().put("content_type", "text").put("parts", JSONArray().put("Done, see the canvas.")))
                        })
                    })
                }
            )
        }.toString()

        val transcript = parsed(payload)
        assertNotNull(transcript)
        val text = transcript!!.markdownContent
        assertTrue("the canvas content is in the file", text.contains("Hello DRAFT world"))
        assertTrue("it says where it came from", text.contains("Canvas Created: essay"))
        assertFalse("the raw tool JSON is not in the conversation", text.contains("textdoc_id"))
        // The user's turn and the closing turn survive around it.
        assertTrue(text.contains("make a canvas"))
        assertTrue(text.contains("Done, see the canvas."))
    }

    // ── the data layer's contract: no payload, no transcript ─────────────────────────────────────

    @Test
    fun aConversationWithNoMessagesIsNotATranscript() {
        val empty = JSONObject().apply {
            put("title", "Empty")
            put("current_node", "root")
            put("mapping", JSONObject().apply {
                put("root", JSONObject().apply {
                    put("id", "root"); put("message", JSONObject.NULL); put("parent", JSONObject.NULL)
                    put("children", JSONArray())
                })
            })
        }.toString()
        assertNull(parsed(empty))
        assertNull(
            PageDataLayer.parseStatus(status(empty), "chatgpt", "ChatGPT", "https://chatgpt.com/c/x", "ChatGPT", timestamp)
        )
        // A payload that is not a conversation at all is not a transcript either.
        assertNull(
            PageDataLayer.parseStatus(status("""{"detail":"not found"}"""), "chatgpt", "ChatGPT", "https://chatgpt.com/c/x", "ChatGPT", timestamp)
        )
    }

    @Test
    fun aChatGptTranscriptSaysWhichReaderAnswered() {
        val payload = tree(listOf(Node("u1", role = "user", text = "hi"), Node("a1", text = "hello")))
        val transcript = PageDataLayer.parseStatus(
            status(payload), "chatgpt", "ChatGPT", "https://chatgpt.com/c/abcdefab-1234-5678-9abc-def012345678",
            "ChatGPT", timestamp
        )
        assertNotNull(transcript)
        assertEquals(PageDataLayer.TIER, transcript!!.extractionTier)
        assertEquals(DataLayerMechanism.CHATGPT.label, transcript.dataLayerSource)
        assertEquals("Test chat", transcript.pageTitle)
        assertTrue(transcript.markdownContent.contains("- **Read from**: chatgpt backend-api conversation"))
        assertTrue(transcript.markdownContent.contains("- **Extraction**: page_data"))
    }
}
