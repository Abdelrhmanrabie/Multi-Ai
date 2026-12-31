package com.multiai.browser

import com.multiai.browser.scraper.PageDataLayer
import com.multiai.browser.scraper.ProviderBlockClassifier
import com.multiai.browser.scraper.TranscriptIntegrity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r318: every reader that has a block taxonomy reports what it understood.
 *
 * The classifiers are ported per provider and cited in `ProviderBlockClassifier`'s KDoc. These tests are
 * end to end on purpose: each one goes through `PageDataLayer.parseStatus`, so what is asserted is the line
 * that reaches the saved file, not an internal counter.
 */
class ProviderIntegrityTest {

    private val timestamp = 1764004484000L

    private fun status(payload: String) = JSONObject().apply {
        put("done", true)
        put("ok", true)
        put("provider", "")
        put("source", "")
        put("error", "")
        put("status", 200)
        put("payloadLength", payload.length)
        put("payload", payload)
    }.toString()

    private fun transcript(providerId: String, label: String, url: String, payload: String) =
        PageDataLayer.parseStatus(status(payload), providerId, label, url, label, timestamp)

    // ── the classifiers, one question each ───────────────────────────────────────────────────────

    @Test
    fun chatGptContentTypesAreContentNoiseOrNamed() {
        assertEquals(ProviderBlockClassifier.Verdict.Content, ProviderBlockClassifier.chatGpt("text"))
        assertEquals(ProviderBlockClassifier.Verdict.Content, ProviderBlockClassifier.chatGpt("multimodal_text"))
        assertEquals(ProviderBlockClassifier.Verdict.Noise, ProviderBlockClassifier.chatGpt("thoughts"))
        assertEquals(ProviderBlockClassifier.Verdict.Noise, ProviderBlockClassifier.chatGpt("execution_output"))
        val unknown = ProviderBlockClassifier.chatGpt("hologram", """{"content_type":"hologram"}""")
        assertTrue(unknown is ProviderBlockClassifier.Verdict.Unknown)
        assertEquals("content_type:hologram", (unknown as ProviderBlockClassifier.Verdict.Unknown).hint)
    }

    @Test
    fun kimiFileAndImageBlocksAreNamedBecauseThisReaderDoesNotRenderThem() {
        assertEquals(ProviderBlockClassifier.Verdict.Content, ProviderBlockClassifier.kimi(JSONObject("""{"text":{"content":"hi"}}""")))
        assertEquals(ProviderBlockClassifier.Verdict.Noise, ProviderBlockClassifier.kimi(JSONObject("""{"think":{"content":"hm"}}""")))
        val file = ProviderBlockClassifier.kimi(JSONObject("""{"file":{"name":"a.pdf"}}"""))
        assertEquals("block:file", (file as ProviderBlockClassifier.Verdict.Unknown).hint)
        val image = ProviderBlockClassifier.kimi(JSONObject("""{"image":{"url":"x"}}"""))
        assertEquals("block:image", (image as ProviderBlockClassifier.Verdict.Unknown).hint)
    }

    @Test
    fun grokControlRecordsAreNoiseAndAnUnknownSenderIsNamed() {
        assertEquals(
            ProviderBlockClassifier.Verdict.Noise,
            ProviderBlockClassifier.grok(JSONObject("""{"isControl":true}"""))
        )
        assertEquals(
            ProviderBlockClassifier.Verdict.Content,
            ProviderBlockClassifier.grok(JSONObject("""{"sender":"grok","message":"hi"}"""))
        )
        val odd = ProviderBlockClassifier.grok(JSONObject("""{"sender":"moderator","message":"x"}"""))
        assertEquals("sender:moderator", (odd as ProviderBlockClassifier.Verdict.Unknown).hint)
    }

    // ── what reaches the file ────────────────────────────────────────────────────────────────────

    @Test
    fun aCleanChatGptCaptureSaysHowManyBlocksItClassified() {
        val payload = """{"title":"T","current_node":"b","mapping":{
            "root":{"id":"root","message":null,"parent":null,"children":["a"]},
            "a":{"id":"a","parent":"root","children":["b"],"message":{"id":"a","author":{"role":"user"},
                 "recipient":"all","content":{"content_type":"text","parts":["hi"]}}},
            "b":{"id":"b","parent":"a","children":[],"message":{"id":"b","author":{"role":"assistant"},
                 "recipient":"all","content":{"content_type":"text","parts":["hello"]}}}}}"""
        val transcript = transcript("chatgpt", "ChatGPT", "https://chatgpt.com/c/abcdefab-1234-5678-9abc-def012345678", payload)
        assertNotNull(transcript)
        assertTrue(transcript!!.markdownContent.contains("- **Integrity**: 2 of 2 blocks classified"))
        assertFalse(transcript.markdownContent.contains("could not be parsed"))
    }

    @Test
    fun aChatGptContentTypeNobodyHasSeenIsNamedInTheFile() {
        val payload = """{"title":"T","current_node":"b","mapping":{
            "root":{"id":"root","message":null,"parent":null,"children":["a"]},
            "a":{"id":"a","parent":"root","children":["b"],"message":{"id":"a","author":{"role":"user"},
                 "recipient":"all","content":{"content_type":"text","parts":["hi"]}}},
            "b":{"id":"b","parent":"a","children":[],"message":{"id":"b","author":{"role":"assistant"},
                 "recipient":"all","content":{"content_type":"hologram","parts":["hello"]}}}}}"""
        val transcript = transcript("chatgpt", "ChatGPT", "https://chatgpt.com/c/abcdefab-1234-5678-9abc-def012345678", payload)
        assertNotNull(transcript)
        val markdown = transcript!!.markdownContent
        assertTrue(markdown.contains("(not complete)"))
        assertTrue(markdown.contains("`content_type:hologram`"))
    }

    @Test
    fun aDeepSeekCaptureWithThinkingAndSearchFragmentsIsStillComplete() {
        // THINK, SEARCH and FILE are known carriers this reader understands and does not write as prose.
        val payload = """{"code":0,"data":{"biz_data":{"chat_session":{"title":"DS"},"chat_messages":[
            {"role":"USER","message_id":1,"fragments":[{"type":"REQUEST","content":"how do I get paid?"}]},
            {"role":"ASSISTANT","message_id":2,"fragments":[
              {"type":"THINK","content":"internal"},
              {"type":"SEARCH","results":[{"url":"https://x.test","title":"X"}]},
              {"type":"RESPONSE","content":"By bank transfer."}]}]}}}"""
        val transcript = transcript("deepseek", "DeepSeek", "https://chat.deepseek.com/a/chat/s/abc", payload)
        assertNotNull(transcript)
        assertTrue(transcript!!.markdownContent.contains("- **Integrity**: 4 of 4 blocks classified"))
        assertFalse(transcript.markdownContent.contains("could not be parsed"))
    }

    @Test
    fun aKimiCaptureWithAnAttachmentSaysItDidNotRenderIt() {
        val payload = """{"chat_id":"chat-1","messages":[
            {"id":"a","parentId":"chat-1","childrenMessageIds":["b"],"role":"user",
             "blocks":[{"text":{"content":"read this"}}]},
            {"id":"b","parentId":"a","childrenMessageIds":[],"role":"assistant",
             "blocks":[{"text":{"content":"done"}},{"file":{"name":"report.pdf"}}]}]}"""
        val transcript = transcript("kimi", "Kimi", "https://www.kimi.com/chat/chat-1", payload)
        assertNotNull(transcript)
        val markdown = transcript!!.markdownContent
        assertTrue(markdown.contains("(not complete)"))
        assertTrue(markdown.contains("`block:file`"))
        assertTrue(markdown.contains("could not be parsed"))
    }

    @Test
    fun aGrokCaptureWithAControlRecordIsComplete() {
        val payload = """{"title":"G","responses":[
            {"sender":"human","query":"hi"},
            {"sender":"grok","message":"hello"},
            {"sender":"grok","message":"x","isControl":true}]}"""
        val transcript = transcript("grok", "Grok", "https://grok.com/c/abcd1234-5678-90ab", payload)
        assertNotNull(transcript)
        assertTrue(transcript!!.markdownContent.contains("- **Integrity**: 3 of 3 blocks classified"))
    }

    @Test
    fun theTwoPayloadsWithNoTaxonomySaySoInsteadOfInventingBlocks() {
        val gemini = transcript(
            "gemini", "Gemini", "https://gemini.google.com/app/c_abc123",
            """[[[["c_1","r_1"],["c_1","r_1","rc_x"],[["hello",null,null,null,[[]]],2],[[["rc_x",["hi there"]]]]]]]"""
        )
        assertNotNull(gemini)
        assertTrue(gemini!!.markdownContent.contains("this payload has no block taxonomy"))
        assertFalse(gemini.markdownContent.contains("blocks classified"))

        val perplexity = transcript(
            "perplexity", "Perplexity", "https://www.perplexity.ai/search/x",
            """{"title":"P","chat_messages":[{"sender":"user","text":"hi"},{"sender":"assistant","text":"hello"}]}"""
        )
        assertNotNull(perplexity)
        assertTrue(perplexity!!.markdownContent.contains("this payload has no block taxonomy"))
        assertTrue(perplexity.markdownContent.contains("2 message(s) read"))
    }

    @Test
    fun aCounterCountsEveryBlockItIsGivenAndNamesTheOnesItCannot() {
        val counter = TranscriptIntegrity.BlockCounter()
        counter.record(ProviderBlockClassifier.Verdict.Content, "m1")
        counter.record(ProviderBlockClassifier.Verdict.Noise, "m2")
        counter.record(
            ProviderBlockClassifier.Verdict.Unknown("type:odd", "{}"),
            "m3"
        )
        val report = counter.report()
        assertEquals(3, report.totalBlocks)
        assertEquals(2, report.classifiedBlocks)
        assertFalse(report.complete)
        assertEquals("m3", report.unknown.single().messageUuid)
    }
}
