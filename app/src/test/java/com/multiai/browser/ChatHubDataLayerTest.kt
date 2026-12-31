package com.multiai.browser

import com.multiai.browser.scraper.DataLayerMechanism
import com.multiai.browser.scraper.PageDataLayer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r337: ChatHub (app.chathub.gg), read from the page's own storage.
 *
 * There is no endpoint to read: the app keeps the conversation in the browser. The route table in
 * `assets/manifest-c8e651e2.js` names `multi-chat-history` at `c/:historyId` and no api route returns a
 * conversation; `assets/chat-history-GGKryRjp.js` keeps `{id,title,bots:[{botId,conversationId}]}` in the
 * `chat-history` store of a `chathub-db-<scope>` database; `assets/conversation-Cjzoj4LK.js` keeps each bot's
 * messages under the idb-keyval key `conversation:<botId>:<cid>:messages`. Everything asserted here is one of
 * those facts or a consequence of them.
 *
 * The saved page he sent could not supply a selector: it is the app's empty state, rendered client-side, with
 * no conversation in it. So the profile's selectors are the generic pack's shapes, marked unverified, and the
 * data layer is the reader that answers.
 */
class ChatHubDataLayerTest {

    private fun messages(json: String) = PageDataLayer.parseChatHubConversation(json)

    private fun repoFile(relative: String): File {
        val root = File(System.getProperty("user.dir") ?: ".")
        val candidates = listOf(
            File(relative),
            File(root, relative),
            File(root, "app/$relative"),
            File(root.parentFile ?: root, "app/$relative")
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError(
                "could not find $relative from ${root.absolutePath}; tried " +
                    candidates.joinToString { it.absolutePath }
            )
    }

    // ── the reader ──────────────────────────────────────────────────────────────────────────────

    @Test
    fun theReaderIsTheLocalStorageWalkAndKnowsItsHost() {
        assertEquals(DataLayerMechanism.CHATHUB, PageDataLayer.mechanismFor("chathub"))
        assertEquals("chathub", DataLayerMechanism.CHATHUB.providerId)
        assertEquals("chathub local conversation", DataLayerMechanism.CHATHUB.label)
        val script = PageDataLayer.buildReadScript("chathub")
        assertTrue(script.contains("if (P === 'chathub' && !isChatHub) return unsupported('host');"))
        assertTrue("the conversation id is the one in /c/", script.contains("c\\/([A-Za-z0-9_-]{6,})"))
        assertTrue("the history store the app writes", script.contains("'chat-history'"))
        assertTrue("the idb-keyval database and store", script.contains("'keyval-store'"))
        assertTrue("the message key shape", script.contains("':messages'"))
        assertTrue("an empty page is a reason, not a guess", script.contains("no_history_record"))
        assertTrue("a page with no store is a reason too", script.contains("no_messages"))
        assertTrue(
            "opening a database that does not exist must not create one",
            script.contains("req.onupgradeneeded")
        )
    }

    @Test
    fun theMechanismNamesTheBundlesItsFactsComeFrom() {
        val taken = DataLayerMechanism.CHATHUB.takenFrom
        assertTrue(taken.contains("manifest-c8e651e2.js"))
        assertTrue(taken.contains("chat-history-GGKryRjp.js"))
        assertTrue(taken.contains("conversation-Cjzoj4LK.js"))
        assertTrue("the route the conversation lives at", taken.contains("c/:historyId"))
        assertTrue("closed source, so facts only", taken.contains("no code taken"))
        // Several stores are walked, so more than one call's time.
    }

    // ── the payload ────────────────────────────────────────────────────────────────────────────

    private val payload = """
        {"history_id":"c1","title":"A chat","conversations":[
          {"botId":"chatgpt","messages":[
            {"schemaVersion":2,"payload":{"id":"m1","role":"user","metadata":{},
              "parts":[{"type":"text","text":"hello"}]}},
            {"schemaVersion":2,"payload":{"id":"m2","role":"assistant","metadata":{"botId":"chatgpt"},
              "parts":[{"type":"text","text":"hi there"},{"type":"dynamic-tool","toolName":"search"}]}}
          ]},
          {"botId":"claude","messages":[
            {"id":"m3","author":"user","text":"second question"},
            {"id":"m4","author":"claude","text":"second answer"}
          ]}
        ]}
    """.trimIndent()

    @Test
    fun bothStoredShapesAreReadAndAToolPartIsNotText() {
        val read = messages(payload)
        assertEquals(4, read.size)
        assertEquals(listOf("user", "assistant", "user", "assistant"), read.map { it.role })
        assertEquals("hello", read[0].segments.first().content)
        assertEquals("hi there", read[1].segments.first().content)
        assertEquals("second question", read[2].segments.first().content)
        assertEquals("second answer", read[3].segments.first().content)
    }

    @Test
    fun theOlderShapeTakesItsRoleFromTheAuthor() {
        // The stored legacy message names the user `user` and the model by its bot id; the source maps
        // anything that is not the user to the assistant side.
        val read = messages(
            """{"conversations":[{"botId":"gemini","messages":[
                 {"id":"a","author":"user","text":"q"},
                 {"id":"b","author":"gemini","text":"a"}
               ]}]}"""
        )
        assertEquals(listOf("user", "assistant"), read.map { it.role })
    }

    @Test
    fun aNonStringTextIsNotText() {
        // r337: `optString` would hand back an array's own text as the model's words. The source keeps only
        // a string; so does the reader.
        val read = messages(
            """{"conversations":[{"botId":"chatgpt","messages":[
                 {"schemaVersion":2,"payload":{"id":"x","role":"assistant","parts":[{"type":"text","text":["a","b"]}]}},
                 {"schemaVersion":2,"payload":{"id":"y","role":"assistant","parts":[{"type":"text","text":"real"}]}},
                 {"id":"z","author":"chatgpt","text":{"text":"not a string"}}
               ]}]}"""
        )
        assertEquals(1, read.size)
        assertEquals("real", read[0].segments.first().content)
    }

    @Test
    fun aConversationWithNoReadableTurnGivesNothing() {
        assertTrue(messages("not json").isEmpty())
        assertTrue(messages("{}").isEmpty())
        assertTrue(messages("""{"conversations":[]}""").isEmpty())
        assertTrue(
            messages("""{"conversations":[{"botId":"chatgpt","messages":[{"schemaVersion":2,"payload":{"id":"t","role":"assistant","parts":[{"type":"dynamic-tool","toolName":"x"}]}}]}]}""").isEmpty()
        )
    }

    @Test
    fun theTitleIsTheOneOnTheHistoryRecord() {
        assertEquals("A chat", PageDataLayer.titleFromPayload("chathub", payload))
        assertNull(PageDataLayer.titleFromPayload("chathub", """{"title":"   ","conversations":[]}"""))
        assertNull(PageDataLayer.titleFromPayload("chathub", """{"title":{"text":"x"},"conversations":[]}"""))
    }

    // ── the profile and the catalogue entry ────────────────────────────────────────────────────

    @Test
    fun theProfileAllowsTheAppHostAndSaysItsSelectorsAreUnverified() {
        val profiles = JSONObject(repoFile("src/main/assets/scraper_profiles.json").readText())
            .getJSONArray("profiles")
        var chathub: JSONObject? = null
        for (i in 0 until profiles.length()) {
            val item = profiles.optJSONObject(i) ?: continue
            if (item.optString("providerId") == "chathub") chathub = item
        }
        assertNotNull("the profile the host gate needs", chathub)
        assertEquals("app.chathub.gg", chathub!!.getJSONArray("hostPatterns").optString(0))
        assertFalse("no conversation DOM was available to verify against", chathub.optBoolean("selectorsVerified", true))
        val source = chathub.optString("selectorSource")
        assertTrue("the profile says where the host came from", source.contains("manifest-c8e651e2.js"))
        assertTrue("and that the selectors are unchecked", source.contains("not checked against a live page"))
        assertTrue(chathub.optString("messageTurnSelector").isNotBlank())
        assertTrue(chathub.optString("assistantMessageSelector").isNotBlank())
    }

    @Test
    fun theCatalogueEntryClaimsTheProfile() {
        // The profile coverage rule in both directions: a profile nothing claims is dead selectors.
        val catalog = JSONObject(repoFile("src/main/assets/provider_catalog.json").readText())
            .getJSONArray("entries")
        var entry: JSONObject? = null
        for (i in 0 until catalog.length()) {
            val item = catalog.optJSONObject(i) ?: continue
            if (item.optString("id") == "chathub") entry = item
        }
        assertNotNull("a drawer entry for the provider", entry)
        assertEquals("chathub", entry!!.optString("profileId"))
        assertEquals("https://app.chathub.gg", entry.optString("url"))
        assertEquals("ours only", entry.optString("group"))
    }
    // ── r341: the single chat ────────────────────────────────────────────────────────────────────

    @Test
    fun aSingleChatReadsItsConversationIdFromTheQuery() {
        // The app's own links are /chat/<botId>?cid=<cid> (single-chat-main-B0LkXDF_.js offset 1792 reads it
        // with the search params' get('cid'); use-chat-D75_uEpU.js offset 135470 writes the link). Before r341
        // the reader looked only at the path, so a single chat always fell back to the DOM.
        val script = PageDataLayer.buildReadScript("chathub")
        assertTrue(script.contains("new URLSearchParams(window.location.search"))
        assertTrue(script.contains("chParams.get('cid')"))
        assertTrue("the id from the query is the one used", script.contains("chId = chSingleCid;"))
        assertTrue("a single chat has no history record, so its key is found by the id", script.contains("chScanByCid(chSingleCid)"))
        assertTrue(script.contains("':messages'"))
        assertTrue("the multi-chat path is still there", script.contains("c\\/([A-Za-z0-9_-]{6,})"))
    }

    @Test
    fun aSingleChatWithNoConversationIdStillRefuses() {
        // A /chat page with no cid is a conversation that has not started; nothing is stored, and guessing one
        // would show the user someone else's conversation.
        val script = PageDataLayer.buildReadScript("chathub")
        // Scoped to the chathub branch: every other provider refuses with the same sentence earlier in the
        // script, so a global indexOf compares the wrong two positions. The r341 patch shipped this test with the
        // global read and the full suite failed on it - the code was right, the assertion was not.
        val branchStart = script.indexOf("if (P === 'chathub')")
        assertTrue("the chathub branch is in the script", branchStart >= 0)
        val branch = script.substring(branchStart)
        val query = branch.indexOf("chParams.get('cid')")
        val refuse = branch.indexOf("reason: 'no_conversation_id'")
        assertTrue("the query read comes before the refusal", query in 0 until refuse)
        assertTrue("and the refusal is still the answer when there is no id", refuse > 0)
    }
}
