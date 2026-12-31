package com.multiai.browser.scraper

import org.json.JSONObject

/**
 * r317: which Claude content block is what, as a total function.
 *
 * Ported from promptfold (MIT, commit b3a5b949a9d00d56740cea61e8527bed17f4355e),
 * `packages/core/src/capture/platforms/claude/artifact-parser.ts:236-279` (`classifyBlock`), with the
 * artifact reader at `:86-140` (`readDisplayContentArtifact`) and the preview rule at `:41-44`. Their
 * classification is better than the inline `when` it replaces here for three reasons: every block returns
 * exactly one answer, including the ones we have never seen; the answer is a type a test can assert instead
 * of a side effect inside a parser; and the unknown case carries the block's `type` and a preview, which is
 * what lets the file name what it could not read instead of only counting it.
 *
 * Kotlin, not TypeScript: the classification is theirs, the code is ours.
 */
object ClaudeBlockClassifier {

    /** Every block has exactly one of these, and only [Text] and [Artifact] carry content. */
    sealed interface Kind {
        /** Prose the user read. */
        data class Text(val text: String) : Kind

        /** A file the page showed, as a named code block. */
        data class Artifact(
            val filename: String,
            val content: String,
            val language: String
        ) : Kind

        /** A tool call the reconstruction would replay (create_file, str_replace, view, present_files). */
        data class Tool(val name: String) : Kind

        /** A known non-content block: images, tool results, search results, internal reasoning. */
        data class Noise(val hint: String) : Kind

        /** A block this app has never seen. Named, never dropped in silence. */
        data class Unknown(val hint: String, val preview: String) : Kind
    }

    fun classify(block: JSONObject): Kind {
        return when (val type = block.optString("type")) {
            "text" -> Kind.Text(block.optString("text"))
            // Images are gathered message-wide by the caller, not turned into text here.
            "image" -> Kind.Noise("image")
            "tool_use" -> {
                val file = fileFromToolUse(block)
                if (file != null) file else Kind.Tool(block.optString("name"))
            }
            "tool_result", "web_search_tool_result", "knowledge" -> Kind.Noise(type)
            // Internal reasoning, not part of the record the user read.
            "thinking", "redacted_thinking" -> Kind.Noise(type)
            else -> Kind.Unknown(
                hint = if (type.isBlank()) "no-type" else "type:" + type,
                preview = TranscriptIntegrity.preview(block.toString())
            )
        }
    }

    /**
     * The file a `tool_use` block carries, or null when it carries none.
     *
     * Three shapes, all of them in promptfold's fixtures: `display_content` as a JSON string (the
     * `create_file` json_block form), `display_content` as an object (the `artifacts` code_block form), and
     * the sandbox form where the file is `file_text` plus `path`.
     */
    private fun fileFromToolUse(block: JSONObject): Kind.Artifact? {
        val input = block.optJSONObject("input") ?: return null
        val parsed: JSONObject? = when (val display = input.opt("display_content")) {
            is JSONObject -> display
            is String -> runCatching { JSONObject(display) }.getOrNull()
            else -> null
        }
        if (parsed != null) {
            val filename = parsed.optString("filename").trim()
            val code = when (val raw = parsed.opt("code") ?: parsed.opt("content")) {
                is String -> raw
                null -> ""
                else -> raw.toString()
            }
            if (filename.isNotBlank() && code.isNotBlank()) {
                return Kind.Artifact(
                    filename = filename,
                    content = code,
                    language = parsed.optString("language").trim()
                )
            }
        }
        val path = input.optString("path").trim()
        val fileText = input.optString("file_text")
        if (path.isNotBlank() && fileText.isNotBlank()) {
            return Kind.Artifact(
                filename = path.substringAfterLast('/').ifBlank { path },
                content = fileText,
                language = ""
            )
        }
        return null
    }
}
