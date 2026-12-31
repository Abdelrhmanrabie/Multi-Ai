package com.multiai.browser.data.settings

/**
 * Ophel / ChatHub style prompt template utilities:
 * - Extracts `{{variable}}` placeholders in order of first appearance.
 * - Substitutes user-supplied values cleanly while leaving unfilled placeholders untouched if blank.
 * - Ships starter prompt templates users can use directly or customize.
 */
object PromptTemplates {

    private val PLACEHOLDER_REGEX = Regex("\\{\\{\\s*([A-Za-z0-9_.-]+)\\s*\\}\\}")

    fun extractVariables(template: String): List<String> {
        if (template.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        for (match in PLACEHOLDER_REGEX.findAll(template)) {
            val name = match.groupValues[1].trim()
            if (name.isNotEmpty()) seen.add(name)
        }
        return seen.toList()
    }

    fun substitute(template: String, values: Map<String, String>): String {
        if (template.isBlank() || values.isEmpty()) return template
        return PLACEHOLDER_REGEX.replace(template) { match ->
            val key = match.groupValues[1].trim()
            val replacement = values[key]
            if (replacement.isNullOrBlank()) match.value else replacement.trim()
        }
    }

    val STARTER_PROMPTS: List<SavedPrompt> = listOf(
        SavedPrompt(
            id = "starter_explain",
            title = "Explain Simply",
            text = "Explain {{topic}} clearly from first principles, with one concrete real-world example and common pitfalls to avoid.",
            category = "Learning"
        ),
        SavedPrompt(
            id = "starter_code_review",
            title = "Senior Code Review",
            text = "Review the following {{language}} code for bugs, race conditions, edge cases, and maintainability. Provide minimal, concrete fixes:\n\n{{code}}",
            category = "Coding"
        ),
        SavedPrompt(
            id = "starter_debug",
            title = "Debug Root Cause",
            text = "Analyze this error or unexpected behavior step by step, list the 3 most likely root causes ranked by probability, and propose a minimal fix:\n\n{{issue}}",
            category = "Coding"
        ),
        SavedPrompt(
            id = "starter_translate_ar",
            title = "Translate to Arabic",
            text = "Translate the following text into natural, accurate Arabic while preserving technical terms and formatting:\n\n{{text}}",
            category = "Translate"
        ),
        SavedPrompt(
            id = "starter_pros_cons",
            title = "Decision Matrix",
            text = "Compare {{option_a}} vs {{option_b}} for {{use_case}}. Give a concise comparison table, key tradeoffs, and a clear recommendation.",
            category = "Analysis"
        ),
        SavedPrompt(
            id = "starter_summarize",
            title = "Structured Summary",
            text = "Summarize the key points, decisions, action items, and open questions from the text below in bullet points:\n\n{{text}}",
            category = "Writing"
        )
    )
}
