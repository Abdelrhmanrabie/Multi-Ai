package com.multiai.browser.data.settings

import android.content.Context

/**
 * Open WebUI / LibreChat style lightweight system personas (one-tap role prefix for Quick Send & Compare).
 */
data class SystemPersona(
    val id: String,
    val name: String,
    val instruction: String
)

object SystemPersonas {

    const val NONE_ID = "none"
    const val CUSTOM_ID = "custom"

    val BUILTIN: List<SystemPersona> = listOf(
        SystemPersona(
            id = NONE_ID,
            name = "Default (none)",
            instruction = ""
        ),
        SystemPersona(
            id = "concise",
            name = "Concise Expert",
            instruction = "Answer directly and concisely in bullet points without fluff or filler."
        ),
        SystemPersona(
            id = "engineer",
            name = "Senior Engineer",
            instruction = "Respond as a principal software engineer. Prioritize correctness, edge cases, complexity, and runnable code."
        ),
        SystemPersona(
            id = "arabic_bilingual",
            name = "Arabic Clear",
            instruction = "اشرح الإجابة باللغة العربية الواضحة والمنظمة، مع الإبقاء على المصطلحات التقنية والأكواد بالإنجليزية."
        ),
        SystemPersona(
            id = "critic",
            name = "Devils Advocate",
            instruction = "Critically evaluate assumptions, point out hidden risks, tradeoffs, and failure modes before concluding."
        ),
        SystemPersona(
            id = "teacher",
            name = "Step-by-Step Tutor",
            instruction = "Teach step by step from first principles using a simple analogy and one concrete example."
        )
    )

    fun resolve(selectedId: String, customInstruction: String): SystemPersona {
        if (selectedId == CUSTOM_ID && customInstruction.isNotBlank()) {
            return SystemPersona(
                id = CUSTOM_ID,
                name = "Custom Persona",
                instruction = customInstruction.trim()
            )
        }
        return BUILTIN.firstOrNull { it.id == selectedId } ?: BUILTIN.first()
    }

    fun applyPrefix(persona: SystemPersona?, prompt: String): String {
        val cleanPrompt = prompt.trim()
        val instr = persona?.instruction?.trim().orEmpty()
        if (cleanPrompt.isEmpty() || instr.isEmpty()) return prompt
        return "[System instruction: $instr]\n\n$cleanPrompt"
    }
}

class SystemPersonaStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun selectedId(): String =
        prefs.getString(KEY_SELECTED_ID, SystemPersonas.NONE_ID) ?: SystemPersonas.NONE_ID

    fun customInstruction(): String =
        prefs.getString(KEY_CUSTOM_TEXT, "") ?: ""

    fun setSelectedId(id: String) {
        prefs.edit().putString(KEY_SELECTED_ID, id).apply()
    }

    fun setCustomInstruction(text: String) {
        prefs.edit().putString(KEY_CUSTOM_TEXT, text.trim()).apply()
    }

    companion object {
        const val FILE_NAME = "system_personas"
        const val KEY_SELECTED_ID = "selected_persona_id"
        const val KEY_CUSTOM_TEXT = "custom_persona_instruction"
    }
}
