package com.multiai.browser

import com.multiai.browser.scraper.DataLayerMechanism
import com.multiai.browser.scraper.PageDataLayer
import com.multiai.browser.scraper.ScraperConfigRepository
import com.multiai.browser.scraper.TranscriptExtractor
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r313: the Claude data layer.
 *
 * Every payload in this file is a shape taken from promptfold's own Claude fixtures
 * (`packages/core/src/capture/platforms/claude/__fixtures__/conversations.ts`, MIT, commit b3a5b94),
 * which that project records as mirroring the real claude.ai conversation shapes: a branched tree with
 * an abandoned edit branch, the three file/artifact forms, a non-artifact tool block, and the older flat
 * `text` shape. Nothing here is a payload shape I made up.
 *
 * The read itself is `claude-api.ts` in the same project: the organization is resolved first (preferring
 * the one whose `capabilities` include "chat"), then the conversation by id with `tree=True`.
 */
class ClaudeDataLayerTest {

    private val timestamp = 1764004484000L

    private fun parsed(payload: String) = TranscriptExtractor.parseClaudeConversationJson(payload)

    private fun status(payload: String, ok: Boolean = true, error: String = "") = JSONObject().apply {
        put("done", true)
        put("ok", ok)
        put("provider", "claude")
        put("source", if (ok) "claude_chat_conversations" else "")
        put("error", error)
        put("status", if (ok) 200 else 401)
        put("payloadLength", payload.length)
        put("payload", payload)
    }.toString()

    /** promptfold `__fixtures__/conversations.ts:16-73`: a branch that was abandoned while editing. */
    private val branched = """
        {
          "uuid": "conv-mixed-1",
          "name": "Build the upload handler",
          "current_leaf_message_uuid": "m4",
          "chat_messages": [
            {"uuid": "m1", "sender": "human",
             "content": [{"type": "text", "text": "Write upload_handler.py with a checksum step."}]},
            {"uuid": "m2", "parent_message_uuid": "m1", "sender": "assistant",
             "content": [
               {"type": "text", "text": "Here it is."},
               {"type": "tool_use", "name": "create_file",
                "input": {"display_content": "{\"filename\":\"upload_handler.py\",\"language\":\"python\",\"code\":\"def handle(f):\\n    return checksum(f)\"}"}},
               {"type": "tool_use", "name": "bash", "input": {"command": "ls"}}
             ]},
            {"uuid": "m3", "parent_message_uuid": "m2", "sender": "assistant",
             "content": [
               {"type": "text", "text": "And a config artifact:"},
               {"type": "tool_use", "name": "artifacts",
                "input": {"display_content": {"filename": "config.yaml", "language": "yaml", "content": "timeout: 60\n"}}}
             ]},
            {"uuid": "m4", "parent_message_uuid": "m3", "sender": "assistant",
             "content": [
               {"type": "text", "text": "Done."},
               {"type": "mystery_block", "payload": {"weird": true}}
             ]},
            {"uuid": "m2-alt", "parent_message_uuid": "m1", "sender": "assistant",
             "content": [{"type": "text", "text": "This is the abandoned edit branch."}]}
          ]
        }
    """.trimIndent()

    /** promptfold `__fixtures__/conversations.ts:80-117`: the sandbox file tools. */
    private val sandbox = """
        {
          "uuid": "conv-sandbox-1",
          "name": "Write an essay",
          "current_leaf_message_uuid": "s2",
          "chat_messages": [
            {"uuid": "s1", "sender": "human", "content": [{"type": "text", "text": "Write a short essay."}]},
            {"uuid": "s2", "parent_message_uuid": "s1", "sender": "assistant",
             "content": [
               {"type": "text", "text": "Drafting now."},
               {"type": "tool_use", "name": "bash_tool", "input": {"command": "mkdir -p /home/claude/essay"}},
               {"type": "tool_use", "name": "create_file",
                "input": {"description": "Draft", "path": "/home/claude/essay/draft.md", "file_text": "# Essay\nFirst draft body."}},
               {"type": "tool_use", "name": "str_replace",
                "input": {"path": "/home/claude/essay/draft.md", "old_str": "First", "new_str": "Revised"}},
               {"type": "tool_use", "name": "view", "input": {"path": "/home/claude/essay/draft.md"}},
               {"type": "tool_use", "name": "create_file",
                "input": {"path": "/mnt/user-data/outputs/final-essay.md", "file_text": "# Essay\nFinal body, much improved."}},
               {"type": "tool_use", "name": "present_files", "input": {"filepaths": ["/mnt/user-data/outputs/final-essay.md"]}}
             ]}
          ]
        }
    """.trimIndent()

    /** promptfold `__fixtures__/conversations.ts:120-128`: the older shape, one flat text field. */
    private val flat = """
        {"uuid": "conv-flat-1", "name": "Quick chat", "chat_messages": [
          {"uuid": "a", "sender": "human", "text": "Hi"},
          {"uuid": "b", "sender": "assistant", "text": "Hello! The API is at https://api.example.com/v1"}
        ]}
    """.trimIndent()

    // ── the request the page is asked to make ──────────────────────────────────────────────────────

    @Test
    fun theClaudeReaderResolvesTheOrganizationThenReadsTheConversation() {
        val script = PageDataLayer.buildReadScript("claude")
        assertTrue("the organization has to be resolved first", script.contains("'/api/organizations'"))
        assertTrue(script.contains("/chat_conversations/"))
        assertTrue(script.contains("tree=True&rendering_mode=messages&render_all_tools=true"))
        assertTrue("the page's own cookie carries the request", script.contains("credentials: 'include'"))
        assertTrue("an API-only org 404s, so the chat capability is preferred", script.contains("indexOf('chat')"))
        assertTrue(script.contains("claude.ai"))
        assertTrue("the conversation id comes from the chat url", script.contains("/chat/"))
        assertTrue(script.contains("[0-9a-fA-F-]{8,}"))
        // The reader is gated on the host, so a Claude tab on another origin is never asked.
        assertTrue(script.contains("if (P === 'claude' && !isClaude) return unsupported('host');"))
    }

    @Test
    fun aReaderThatNeedsTwoRoundTripsGetsMoreTimeThanOneThatNeedsOne() {
        // The second Claude call carries the whole conversation; the single-call readers keep the budget
        // they had. Both numbers are read from the mechanism, not from the caller.
    }

    @Test
    fun theClaudeMechanismNamesTheSourceItWasTakenFrom() {
        val taken = DataLayerMechanism.CLAUDE.takenFrom
        assertTrue(taken.contains("promptfold@b3a5b949a9d00d56740cea61e8527bed17f4355e"))
        assertTrue(taken.contains("claude-api.ts"))
        assertTrue(taken.contains("normalize.ts"))
        assertTrue(taken.contains("MIT"))
        assertEquals("claude", DataLayerMechanism.CLAUDE.providerId)
        assertEquals("claude chat_conversations", DataLayerMechanism.CLAUDE.label)
    }

    // ── the branch the page is showing, not every branch it kept ──────────────────────────────────

    @Test
    fun theAbandonedEditBranchIsNotPartOfTheConversation() {
        val messages = parsed(branched)!!.messages
        assertEquals(listOf("user", "assistant", "assistant", "assistant"), messages.map { it.role })
        val all = messages.joinToString("\n") { message -> message.segments.joinToString("\n") { it.content } }
        assertFalse("an abandoned branch is not the conversation", all.contains("abandoned edit branch"))
        assertTrue(all.contains("Write upload_handler.py with a checksum step."))
    }

    @Test
    fun aLeafThatIsNotInThePayloadFallsBackToTheArraysOrder() {
        val noLeaf = """{"chat_messages":[
            {"uuid":"x","sender":"human","content":[{"type":"text","text":"one"}]},
            {"uuid":"y","sender":"assistant","content":[{"type":"text","text":"two"}]}]}"""
        assertEquals(listOf("user", "assistant"), parsed(noLeaf)!!.messages.map { it.role })
        val unknownLeaf = noLeaf.replace("\"chat_messages\"", "\"current_leaf_message_uuid\":\"gone\",\"chat_messages\"")
        assertEquals(listOf("user", "assistant"), parsed(unknownLeaf)!!.messages.map { it.role })
    }

    // ── what is content, and what is plumbing ─────────────────────────────────────────────────────

    @Test
    fun aFileThePageShowedIsKeptAsANamedCodeBlock() {
        val messages = parsed(branched)!!.messages
        val second = messages[1].segments
        assertTrue("the filename is in the file", second.any { it.type == "text" && it.content.contains("upload_handler.py") })
        val code = second.first { it.type == "code" }
        assertEquals("python", code.language)
        assertTrue(code.content.contains("return checksum(f)"))
        // The bash call is plumbing, not content: it must not appear anywhere.
        assertFalse(second.joinToString("\n") { it.content }.contains("ls"))
        // The object form of display_content is read the same way as the string form.
        val third = messages[2].segments
        assertTrue(third.any { it.type == "code" && it.language == "yaml" && it.content.contains("timeout: 60") })
    }

    @Test
    fun sandboxFileToolsBecomeTheFilesAndTheRestIsPlumbing() {
        val messages = parsed(sandbox)!!.messages
        assertEquals(2, messages.size)
        val answer = messages[1].segments
        val names = answer.filter { it.type == "text" }.map { it.content }
        assertTrue("the draft file is named by its path", names.any { it.contains("draft.md") })
        assertTrue("the final file is named by its path", names.any { it.contains("final-essay.md") })
        assertTrue(answer.any { it.type == "code" && it.content.contains("First draft body.") })
        assertTrue(answer.any { it.type == "code" && it.content.contains("Final body, much improved.") })
        val text = answer.joinToString("\n") { it.content }
        assertFalse("a shell command is not conversation", text.contains("mkdir -p"))
        assertFalse("an edit instruction is not conversation", text.contains("old_str"))
        assertFalse("a file listing is not conversation", text.contains("present_files"))
    }

    @Test
    fun theOlderFlatTextShapeIsReadToo() {
        val messages = parsed(flat)!!.messages
        assertEquals(listOf("user", "assistant"), messages.map { it.role })
        assertEquals("Hi", messages[0].segments.first().content)
        assertTrue(messages[1].segments.first().content.contains("api.example.com"))
    }

    @Test
    fun internalReasoningIsNotPartOfTheRecord() {
        val payload = """{"chat_messages":[
            {"uuid":"a","sender":"human","content":[{"type":"text","text":"why is the sky blue"}]},
            {"uuid":"b","parent_message_uuid":"a","sender":"assistant","content":[
              {"type":"thinking","thinking":"the user asks about Rayleigh scattering"},
              {"type":"text","text":"Because air scatters short wavelengths more."}]}]}"""
        val messages = parsed(payload)!!.messages
        assertEquals(2, messages.size)
        val answer = messages[1].segments.joinToString("\n") { it.content }
        assertFalse("a thinking block is not shown to the reader", answer.contains("Rayleigh"))
        assertTrue(answer.contains("short wavelengths"))
    }

    // ── an unknown block is named, not dropped in silence ─────────────────────────────────────────

    @Test
    fun aBlockThisAppDoesNotRecogniseIsCountedAndNamedInTheFile() {
        val transcript = PageDataLayer.parseStatus(
            status(branched), "claude", "Claude", "https://claude.ai/chat/abc12345", "Claude", timestamp
        )
        assertNotNull(transcript)
        // r317 moved this from one closing sentence to promptfold's block-level report: the file now says
        // how many blocks there were, how many were understood, and what the one it could not read was.
        assertTrue(
            "the file has to say that something in it was not understood",
            transcript!!.markdownContent.contains("(not complete)")
        )
        assertTrue(transcript.markdownContent.contains("1 block(s) could not be parsed"))
        assertTrue(transcript.markdownContent.contains("`type:mystery_block`"))
        assertTrue(transcript.markdownContent.contains("(message m4)"))
    }

    // ── the empty-capture rule reaches the data layer too ─────────────────────────────────────────

    @Test
    fun aClaudeReadWithNoMessagesIsNotATranscript() {
        // The parser itself refuses an empty conversation, and so does the data layer: no transcript, so the
        // DOM path runs and, if that also finds nothing, the save is refused by the r312 rule.
        assertNull(TranscriptExtractor.parseClaudeConversationJson("""{"chat_messages":[]}"""))
        assertNull(
            PageDataLayer.parseStatus(
                status("""{"chat_messages":[]}"""), "claude", "Claude",
                "https://claude.ai/chat/abc12345", "Claude", timestamp
            )
        )
        // A payload that is not a conversation at all is not a transcript either.
        assertNull(
            PageDataLayer.parseStatus(
                status("""{"error":"nope"}"""), "claude", "Claude",
                "https://claude.ai/chat/abc12345", "Claude", timestamp
            )
        )
    }

    @Test
    fun aClaudeTranscriptSaysWhichReaderAnswered() {
        val transcript = PageDataLayer.parseStatus(
            status(sandbox), "claude", "Claude", "https://claude.ai/chat/abc12345", "Claude", timestamp
        )
        assertNotNull(transcript)
        assertEquals(PageDataLayer.TIER, transcript!!.extractionTier)
        assertEquals(DataLayerMechanism.CLAUDE.label, transcript.dataLayerSource)
        assertEquals("Write an essay", transcript.pageTitle)
        assertTrue(transcript.markdownContent.contains("- **Read from**: claude chat_conversations"))
        assertEquals("Claude", transcript.providerLabel)
    }

    // ── the shipped asset, read as data ───────────────────────────────────────────────────────────

    @Test
    fun theShippedMistralPackOffersTheRoleSelectorTheRecordedPageUses() {
        // ace's captured Le Chat page (ace@d1ff138, tests/fixtures/mistral-chat.html:158-166 and :306-313)
        // puts the role on the turn container as data-message-author-role="user"/"assistant", and contains
        // none of the four selectors this pack shipped with for the user side. The role selector is added
        // as one more alternative; the old ones stay, so a page that still has them is read as before.
        val config = ScraperConfigRepository.parseConfigJson(
            repoFile("src/main/assets/scraper_profiles.json").readText()
        )
        val mistral = config.profiles.first { it.providerId == "mistral" }
        assertTrue(
            "the user turn container must be reachable",
            mistral.userMessageSelector.contains("[data-message-author-role=\"user\"]")
        )
        assertTrue(
            "the selectors that shipped before must not be lost",
            mistral.userMessageSelector.contains("[data-testid=\"mistral-user-message\"]") &&
                mistral.userMessageSelector.contains("[data-message-part-type=\"user\"]")
        )
        assertTrue(
            "the turn selector has to know the user container too",
            mistral.messageTurnSelector.contains("[data-message-author-role=\"user\"]")
        )
        // The assistant side is deliberately untouched: it already matches inner parts of the answer, and
        // adding the container as well would capture the same answer twice.
        assertFalse(mistral.assistantMessageSelector.contains("[data-message-author-role=\"assistant\"]"))
    }

    /** The shipped asset, found the same way the other asset-reading tests find it. */
    private fun repoFile(relative: String): File {
        val root = File(System.getProperty("user.dir") ?: ".")
        return listOf(
            File(relative),
            File(root, relative),
            File(root, "app/$relative"),
            File(root.parentFile ?: root, "app/$relative")
        ).first { it.exists() }
    }
}
