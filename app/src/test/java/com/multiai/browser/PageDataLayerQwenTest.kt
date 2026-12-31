package com.multiai.browser

import com.multiai.browser.scraper.DataLayerMechanism
import com.multiai.browser.scraper.PageDataLayer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r330: Qwen Studio's history reader, pinned against ophel's adapter.
 *
 * ophel (`qwen-studio.ts`, GPL-3.0, cc7decd3) reads `GET /api/v2/chats/<id>?direction=up&limit=100[&cursor=]`
 * with the page's own bearer token, merges the pages, and walks the active branch from `currentId` to a
 * `parentId: null` root (`qwen-studio-history-outline.ts:75-95`). These tests pin the three things that make our
 * reader behave the same way: the branch rule, the assistant text rule, and the request the page script makes.
 */
class PageDataLayerQwenTest {

    private fun messages(json: String) = PageDataLayer.parseQwenChatHistory(json)

    /** root user -> assistant -> leaf user, plus a sibling branch and a tool node that must not appear. */
    private val branchPayload = """
        {"currentId":"m3","messages":{
          "m1":{"id":"m1","role":"user","content":"hello","parentId":null},
          "m2":{"id":"m2","role":"assistant","content":"hi there","parentId":"m1"},
          "m3":{"id":"m3","role":"user","content":"second question","parentId":"m2"},
          "s1":{"id":"s1","role":"assistant","content":"abandoned branch","parentId":"m1"},
          "t1":{"id":"t1","role":"tool","content":"tool output","parentId":"m2"}
        }}
    """.trimIndent()

    @Test
    fun theActiveBranchIsWalkedFromCurrentIdToItsRoot() {
        val read = messages(branchPayload)
        assertEquals("the sibling branch and the tool node are not on the chain", 3, read.size)
        assertEquals(listOf("user", "assistant", "user"), read.map { it.role })
        assertEquals("hello", read[0].segments.first().content)
        assertEquals("hi there", read[1].segments.first().content)
        assertEquals("second question", read[2].segments.first().content)
    }

    @Test
    fun theAssistantAnswerSkipsThinkingImageAndToolPhases() {
        val json = """
            {"currentId":"m2","messages":{
              "m1":{"id":"m1","role":"user","content":"draw it","parentId":null},
              "m2":{"id":"m2","role":"assistant","parentId":"m1","content":"","content_list":[
                {"phase":"thinking_summary","content":"let me think"},
                {"phase":"image_gen","content":"https://example.invalid/a.png"},
                {"phase":"code_interpreter","content":"print(1)"},
                {"phase":"answer","content":"here is the answer"}
              ]}
            }}
        """.trimIndent()
        val read = messages(json)
        assertEquals(2, read.size)
        val answer = read[1].segments.joinToString("\n") { it.content }
        assertEquals("here is the answer", answer)
        assertFalse("the thinking phase must not reach the file", answer.contains("let me think"))
        assertFalse(answer.contains("example.invalid"))
        assertFalse(answer.contains("print(1)"))
    }

    @Test
    fun theAssistantContentIsAppendedWhenNoPhaseCarriesIt() {
        val json = """
            {"currentId":"m2","messages":{
              "m1":{"id":"m1","role":"user","content":"q","parentId":null},
              "m2":{"id":"m2","role":"assistant","parentId":"m1","content":"plain answer","content_list":[
                {"phase":"answer","content":"phase answer"}
              ]}
            }}
        """.trimIndent()
        val answer = messages(json)[1].segments.joinToString("\n") { it.content }
        assertEquals("phase answer\n\nplain answer", answer)
    }

    @Test
    fun aUserTurnKeepsItsAttachmentNames() {
        val json = """
            {"currentId":"m1","messages":{
              "m1":{"id":"m1","role":"user","content":"see attached","parentId":null,
                "files":[{"name":"spec.md","type":"text/markdown"},{"name":"chart.png","type":"image/png"}]}
            }}
        """.trimIndent()
        val text = messages(json).first().segments.joinToString("\n") { it.content }
        assertTrue(text.contains("see attached"))
        assertTrue(text.contains("- Attachment: spec.md"))
        assertTrue(text.contains("- Attachment: chart.png"))
    }

    @Test
    fun anIncompleteBranchGivesNothingRatherThanATruncatedChain() {
        // A missing parent: the page that would have held it was not fetched.
        assertTrue(
            messages("""{"currentId":"m2","messages":{"m2":{"id":"m2","role":"assistant","content":"x","parentId":"gone"}}}""")
                .isEmpty()
        )
        // A cycle.
        assertTrue(
            messages(
                """{"currentId":"a","messages":{"a":{"id":"a","role":"user","content":"x","parentId":"b"},
                   "b":{"id":"b","role":"assistant","content":"y","parentId":"a"}}}"""
            ).isEmpty()
        )
        // No currentId, and a message without a parentId field at all.
        assertTrue(messages("""{"messages":{"a":{"id":"a","role":"user","content":"x","parentId":null}}}""").isEmpty())
        assertTrue(
            messages("""{"currentId":"a","messages":{"a":{"id":"a","role":"user","content":"x"}}}""").isEmpty()
        )
        // Not JSON, and the wrong shape.
        assertTrue(messages("not json").isEmpty())
        assertTrue(messages("""{"currentId":"a","messages":[]}""").isEmpty())
    }

    @Test
    fun theMechanismIsWiredToTheProfilesProviderId() {
        val mechanism = DataLayerMechanism.forProvider("qwen")
        assertNotNull("the profile's provider id must find a mechanism", mechanism)
        assertEquals("qwen", mechanism!!.providerId)
        assertEquals("qwen chat v2 history", mechanism.label)
        assertTrue(
            "the evidence must be on the entry",
            mechanism.takenFrom.contains("ophel@cc7decd3") &&
                mechanism.takenFrom.contains("src/adapters/qwen-studio.ts:1667-1685") &&
                mechanism.takenFrom.contains("qwen-studio-history-outline.ts:75-95") &&
                mechanism.takenFrom.contains("src/constants/defaults.ts:302")
        )
        assertTrue(PageDataLayer.supports("qwen"))
        assertFalse("the catalog label is not a provider id", PageDataLayer.supports("qwen-studio"))
    }

    @Test
    fun theScriptAsksTheHistoryRouteWithThePagesOwnBearerAndPagesByCursor() {
        val script = PageDataLayer.buildReadScript("qwen")
        assertTrue(script.contains("P === 'qwen'"))
        assertTrue(script.contains("/api/v2/chats/"))
        assertTrue(script.contains("'?direction=up&limit=100'"))
        assertTrue(script.contains("'&cursor=' + encodeURIComponent(qwCursor)"))
        assertTrue(script.contains("qwen_access_token_state"))
        assertTrue(script.contains("localStorage.getItem('token')"))
        assertTrue(script.contains("/^Bearer\\s+/i.test(qwToken)"))
        assertTrue("the id is the /c/<hex> segment of the page URL", script.contains("([a-fA-F0-9-]+)"))
        assertTrue("chat.qwen.ai only", script.contains("host === 'chat.qwen.ai'"))
    }

    @Test
    fun theProfileCarriesTheHostOphelDeclares() {
        val root = JSONObject(File("src/main/assets/scraper_profiles.json").readText())
        val profiles = root.getJSONArray("profiles")
        val row = (0 until profiles.length())
            .map { profiles.getJSONObject(it) }
            .first { it.optString("providerId") == "qwen" }
        val hosts = row.getJSONArray("hostPatterns")
        assertEquals(1, hosts.length())
        assertEquals("ophel defaults.ts:302 declares https://chat.qwen.ai/*", "chat.qwen.ai", hosts.optString(0))
    }
    @Test
    fun theReaderSendsThePerRequestIdTheSourceSends() {
        // r339: ophel sends a fresh id with every page request (qwen-studio.ts:1682, `'X-Request-Id':
        // crypto.randomUUID()`); this reader sent none, so its request was not the one the source makes.
        val script = PageDataLayer.buildReadScript("qwen")
        assertTrue("the header is sent", script.contains("'X-Request-Id'"))
        assertTrue("and its value is fresh per request", script.contains("X-Request-Id': qwRequestId()"))
        assertTrue(script.contains("window.crypto.randomUUID"))
        assertTrue("with a fallback when randomUUID is missing", script.contains("hex.slice(0, 8)"))
    }
}
