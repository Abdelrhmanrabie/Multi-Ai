package com.multiai.browser

import org.json.JSONArray

/**
 * r362: the Gemini payload, built once for every test that needs one.
 *
 * The shape is positional, which is why r360 refused to invent a fixture for it. This is not a new invention: it
 * is the same shape `PageDataLayerTest` has been parsing successfully since the Gemini reader landed - `turn[2][0][0]`
 * for the prompt, `turn[3][0][0]` for the first draft, `draft[1][0]` for its text - moved here so a second test
 * file can build a payload without writing a second, possibly wrong, copy of it. If the real shape turns out to
 * differ, it differs in one place.
 *
 * A **page** is what one `wrb.fr` frame's payload holds: a JSON array whose first element is the turn list, and
 * the turn list is newest-first - the reader walks it backwards (`PageDataLayer.parseGeminiPayload`). A **frames**
 * payload is what the reader script now sends after collecting every frame: a JSON array of page strings
 * (`JSON.stringify(collected)`).
 */
object GeminiPayloadFixture {

    /** One turn, exactly as the Gemini reader expects to find it: `[[turn]]`'s inner element. */
    fun turn(userText: String, assistantText: String): String {
        val candidate = """["rc_x",["$assistantText"]]"""
        return """[["c_1","r_1"],["c_1","r_1","rc_x"],[["$userText",null,null,null,[[]]],2],[[$candidate]]]"""
    }

    /** One frame's payload: a turn list in newest-first order, wrapped the way the payload wraps it. */
    fun page(vararg turns: String): String = "[[" + turns.joinToString(",") + "]]"

    /** What the reader hands over once it has collected every matching frame: page strings, newest page first. */
    fun frames(vararg pages: String): String = JSONArray().apply {
        for (page in pages) put(page)
    }.toString()
}
