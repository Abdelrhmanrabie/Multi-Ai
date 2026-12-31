package com.multiai.browser

import com.multiai.browser.data.settings.SystemPersona
import com.multiai.browser.data.settings.SystemPersonas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemPersonasTest {

    @Test
    fun applyPrefixIsNoOpForDefaultPersonaOrBlankPrompt() {
        val defaultPersona = SystemPersonas.resolve(SystemPersonas.NONE_ID, "")
        assertEquals("Explain B-trees", SystemPersonas.applyPrefix(defaultPersona, "Explain B-trees"))
        val concise = SystemPersonas.resolve("concise", "")
        assertEquals("   ", SystemPersonas.applyPrefix(concise, "   "))
    }

    @Test
    fun applyPrefixPrependsSystemInstructionCleanly() {
        val persona = SystemPersona("custom", "Custom", "Respond only in valid JSON.")
        val result = SystemPersonas.applyPrefix(persona, "List 3 HTTP codes")
        assertTrue(result.startsWith("[System instruction: Respond only in valid JSON.]"))
        assertTrue(result.endsWith("\n\nList 3 HTTP codes"))
    }
}
