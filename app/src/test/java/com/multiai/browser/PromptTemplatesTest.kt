package com.multiai.browser

import com.multiai.browser.data.settings.PromptTemplates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptTemplatesTest {

    @Test
    fun extractsVariablesInFirstAppearanceOrderWithoutDuplicates() {
        val vars = PromptTemplates.extractVariables(
            "Translate {{text}} from {{lang}} to {{lang}} keeping {{tone}}."
        )
        assertEquals(listOf("text", "lang", "tone"), vars)
    }

    @Test
    fun substitutesProvidedVariablesAndLeavesMissingOnesIntact() {
        val out = PromptTemplates.substitute(
            "Review {{language}} code:\n{{code}}",
            mapOf("language" to "Kotlin", "code" to "  ")
        )
        assertEquals("Review Kotlin code:\n{{code}}", out)
    }

    @Test
    fun starterPromptsAreNonEmptyAndValid() {
        assertTrue(PromptTemplates.STARTER_PROMPTS.size >= 4)
        for (prompt in PromptTemplates.STARTER_PROMPTS) {
            assertTrue(prompt.id.isNotBlank())
            assertTrue(prompt.title.isNotBlank())
            assertTrue(prompt.text.isNotBlank())
        }
    }
}
