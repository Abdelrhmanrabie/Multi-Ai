package com.multiai.browser

import com.multiai.browser.scraper.ClaudeBlockClassifier
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r317: the Claude block classifier, ported from promptfold (MIT, b3a5b94),
 * `packages/core/src/capture/platforms/claude/artifact-parser.ts:236-279` with the artifact reader at
 * `:86-140`.
 *
 * Every block in this file is a shape from promptfold's Claude fixtures
 * (`__fixtures__/conversations.ts:16-128`): a text block, an image, the three file forms, a non-artifact
 * tool, a tool result, a thinking block, and a type nobody has seen. The point of the port is that the
 * answer is a value a test can assert, not a side effect inside a parser.
 */
class ClaudeBlockClassifierTest {

    private fun block(json: String) = JSONObject(json)

    @Test
    fun aTextBlockIsProse() {
        val kind = ClaudeBlockClassifier.classify(block("""{"type":"text","text":"Here it is."}"""))
        assertEquals(ClaudeBlockClassifier.Kind.Text("Here it is."), kind)
    }

    @Test
    fun anImageIsNoiseBecauseTheCallerGathersItMessageWide() {
        val kind = ClaudeBlockClassifier.classify(block("""{"type":"image","alt_text":"a chart"}"""))
        assertEquals(ClaudeBlockClassifier.Kind.Noise("image"), kind)
    }

    @Test
    fun aFileCarriedAsAJsonStringIsAnArtifact() {
        val kind = ClaudeBlockClassifier.classify(
            block(
                """{"type":"tool_use","name":"create_file","input":{"display_content":""" +
                    """"{\"filename\":\"upload_handler.py\",\"language\":\"python\",\"code\":\"def handle(f):\\n    return f\"}"}}"""
            )
        )
        assertTrue(kind is ClaudeBlockClassifier.Kind.Artifact)
        val artifact = kind as ClaudeBlockClassifier.Kind.Artifact
        assertEquals("upload_handler.py", artifact.filename)
        assertEquals("python", artifact.language)
        assertTrue(artifact.content.contains("def handle(f):"))
    }

    @Test
    fun aFileCarriedAsAnObjectIsAnArtifact() {
        val kind = ClaudeBlockClassifier.classify(
            block(
                """{"type":"tool_use","name":"artifacts","input":{"display_content":""" +
                    """{"filename":"config.yaml","language":"yaml","content":"timeout: 60"}}}"""
            )
        )
        assertEquals(
            ClaudeBlockClassifier.Kind.Artifact("config.yaml", "timeout: 60", "yaml"),
            kind
        )
    }

    @Test
    fun theSandboxFileFormIsAnArtifactNamedByItsPath() {
        val kind = ClaudeBlockClassifier.classify(
            block(
                """{"type":"tool_use","name":"create_file","input":""" +
                    """{"path":"/home/claude/essay/draft.md","file_text":"# Essay"}}"""
            )
        )
        assertEquals(ClaudeBlockClassifier.Kind.Artifact("draft.md", "# Essay", ""), kind)
    }

    @Test
    fun aToolWithNoFileIsAToolAndNotAnUnknown() {
        val kind = ClaudeBlockClassifier.classify(block("""{"type":"tool_use","name":"bash","input":{"command":"ls"}}"""))
        assertEquals(ClaudeBlockClassifier.Kind.Tool("bash"), kind)
    }

    @Test
    fun toolResultsSearchResultsAndThinkingAreNoise() {
        for (type in listOf("tool_result", "web_search_tool_result", "knowledge", "thinking", "redacted_thinking")) {
            val kind = ClaudeBlockClassifier.classify(block("""{"type":"$type"}"""))
            assertEquals("$type must be noise", ClaudeBlockClassifier.Kind.Noise(type), kind)
        }
    }

    @Test
    fun aTypeNobodyHasSeenIsNamedWithItsTypeAndAPreview() {
        val kind = ClaudeBlockClassifier.classify(block("""{"type":"mystery_block","payload":{"weird":true}}"""))
        assertTrue(kind is ClaudeBlockClassifier.Kind.Unknown)
        val unknown = kind as ClaudeBlockClassifier.Kind.Unknown
        assertEquals("type:mystery_block", unknown.hint)
        assertTrue("the preview shows what the block was", unknown.preview.contains("weird"))
    }

    @Test
    fun aBlockWithNoTypeIsStillNamed() {
        val kind = ClaudeBlockClassifier.classify(block("""{"payload":1}"""))
        assertEquals("no-type", (kind as ClaudeBlockClassifier.Kind.Unknown).hint)
    }
}
