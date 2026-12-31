package com.multiai.browser.scraper

import org.json.JSONArray
import org.json.JSONObject

/**
 * Where a tool came from, so a later settings screen and approval sheet can group them.
 *
 * Reference: OmniAndroid `tools/ToolDefinition.kt:10` `enum class ToolSource { BUILTIN, MCP, SEARCH }`.
 * Only [BUILTIN] can occur in this build.
 */
enum class ToolSource { BUILTIN, MCP, SEARCH }

/**
 * One tool as the model sees it.
 *
 * [parametersJson] is a JSON Schema object, which is what an OpenAI-compatible endpoint expects under
 * `function.parameters`. Kept as a string rather than a parsed tree so a caller can carry a schema it
 * already has, and parsed only at the moment it goes on the wire.
 *
 * Reference: OmniAndroid `tools/ToolDefinition.kt:15` `data class ToolDefinition` with `:25`
 * `toWireJson()` — the same `{"type":"function","function":{…}}` entry, written with `org.json` because
 * that is the JSON library this app already ships.
 */
data class ToolDefinition(
    val name: String,
    val description: String,
    val parametersJson: String = "{}",
    val source: ToolSource = ToolSource.BUILTIN
) {
    /** The OpenAI `tools[]` entry. An unparseable schema becomes `{}` rather than throwing: a malformed
     *  description must not take the request down with it. */
    fun toWireJson(): JSONObject = JSONObject().apply {
        put("type", "function")
        put(
            "function",
            JSONObject().apply {
                put("name", name)
                put("description", description)
                put("parameters", runCatching { JSONObject(parametersJson) }.getOrDefault(JSONObject()))
            }
        )
    }
}

/**
 * The tools offered to the model for one request, and the executors for them.
 *
 * A name is offered only when it has an executor, and an executor is reachable only through
 * [executorFor] — which R04b added together with the approval gate. The pairing is deliberately
 * one-to-one: OmniAndroid `tools/ToolRegistry.kt:26` `with(executor)` rebuilds the registry for the same
 * reason, so a name cannot be offered without something behind it or hold two implementations.
 *
 * Everything else is the same shape as OmniAndroid `tools/ToolRegistry.kt`: `:20` `definitions()`, `:22`
 * `wireJson()`, `:24` `executorFor(name)`, `:29` `without(…)`.
 */
class ToolRegistry(
    definitions: List<ToolDefinition> = emptyList(),
    private val executors: Map<String, ToolExecutor> = emptyMap()
) {

    private val byName: Map<String, ToolDefinition> = definitions.associateBy { it.name }

    val all: List<ToolDefinition>
        get() = byName.values.toList()

    val isEmpty: Boolean
        get() = byName.isEmpty()

    fun definitions(): List<ToolDefinition> = byName.values.toList()

    fun wireJson(): JSONArray = JSONArray().apply {
        byName.values.forEach { put(it.toWireJson()) }
    }

    fun with(definition: ToolDefinition): ToolRegistry =
        ToolRegistry(byName.values.filter { it.name != definition.name } + definition, executors)

    /** Reference: OmniAndroid `tools/ToolRegistry.kt:26` `with(executor)`. */
    fun with(executor: ToolExecutor): ToolRegistry = ToolRegistry(
        byName.values.filter { it.name != executor.definition.name } + executor.definition,
        executors + (executor.definition.name to executor)
    )

    /** Reference: OmniAndroid `tools/ToolRegistry.kt:24` `executorFor(name)`. */
    fun executorFor(name: String): ToolExecutor? = executors[name]

    /**
     * Combines two registries into one.
     *
     * Added in R05: the built-in tool and the tools of a connected MCP server have to be one registry, or the
     * request would declare one set and the gate would look up the other. A name present in both keeps the
     * right-hand side's executor, which is the same precedence [with] uses.
     */
    fun plus(other: ToolRegistry): ToolRegistry =
        ToolRegistry(byName.values + other.byName.values, executors + other.executors)

    fun without(name: String): ToolRegistry =
        ToolRegistry(byName.values.filter { it.name != name }, executors - name)

    companion object {
        /** No tools. What the app registers while the settings switch is off. */
        val EMPTY = ToolRegistry()
    }
}

/**
 * The three places a tool call crosses the wire: declarations going out, calls coming back, and the result
 * going back once.
 *
 * Reference: OmniAndroid `tools/ToolRegistry.kt:22` `wireJson()` for the outbound array,
 * `tools/ToolCall.kt:118` `ToolCallAccumulator.complete()` for the rule that a call the model never
 * finished naming is dropped rather than guessed, and `ui/chat/ChatTurnEngine.kt:245`
 * `toolResultMessage(result)` for the result message.
 */
object ToolWire {

    /**
     * Adds the `tools` array to an OpenAI-compatible request body, and reports whether it added one.
     *
     * [enabled] is the settings switch, and it is checked first: with it off nothing is added whatever the
     * registry holds, so a user who never turned tool calling on sends exactly the body R04a sent. An empty
     * registry also adds nothing — an empty `tools: []` is a different statement to a provider than no
     * field at all.
     */
    fun appendToolDeclarations(payload: JSONObject, registry: ToolRegistry, enabled: Boolean): Boolean {
        if (!enabled) return false
        if (registry.isEmpty) return false
        payload.put("tools", registry.wireJson())
        return true
    }

    fun appendToolDeclarations(payload: JSONObject, registry: ToolRegistry): Boolean =
        appendToolDeclarations(payload, registry, enabled = true)

    /**
     * The calls in an OpenAI-compatible response, as the model asked for them.
     *
     * Only `choices[0].message.tool_calls[]` is read: that is the shape every OpenAI-compatible endpoint
     * answers with, and the app sends one message per request. The arguments stay the raw string the model
     * produced — a call whose arguments are not valid JSON still has to reach the approval line so the user
     * can see what was asked for.
     */
    fun parseOpenAiToolCalls(responseJson: JSONObject): List<ToolCall> {
        val message = responseJson.optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")
            ?: return emptyList()
        val array = message.optJSONArray("tool_calls") ?: return emptyList()
        val calls = ArrayList<ToolCall>(array.length())
        for (index in 0 until array.length()) {
            val entry = array.optJSONObject(index) ?: continue
            val function = entry.optJSONObject("function") ?: continue
            val name = function.optString("name").trim()
            if (name.isEmpty()) continue
            val id = entry.optString("id").trim().ifEmpty { "call_" + index }
            val arguments = function.optString("arguments").trim().ifEmpty { "{}" }
            calls.add(ToolCall(id = id, name = name, argumentsJson = arguments))
        }
        return calls
    }

    /**
     * The call and its result, as the two messages a provider expects after a tool has run.
     *
     * The assistant message echoes the call exactly as the model sent it (same id, same arguments string),
     * because a provider matches the tool result to that id. The tool message is the reference shape:
     * OmniAndroid `ui/chat/ChatTurnEngine.kt:245` `toolResultMessage(result)` — `role`, `tool_call_id`,
     * `name`, `content`. The assistant echo follows `proxy/FormatTranslator.kt:200`–`:207`, which merges a
     * `tool_calls` array into the assistant message rather than inventing a second shape.
     */
    fun appendToolResult(payload: JSONObject, call: ToolCall, result: ToolResult) {
        val messages = payload.optJSONArray("messages") ?: JSONArray().also { payload.put("messages", it) }
        messages.put(
            JSONObject().apply {
                put("role", "assistant")
                put("content", JSONObject.NULL)
                put(
                    "tool_calls",
                    JSONArray().apply {
                        put(
                            JSONObject().apply {
                                put("id", call.id)
                                put("type", "function")
                                put(
                                    "function",
                                    JSONObject().apply {
                                        put("name", call.name)
                                        put("arguments", call.argumentsJson)
                                    }
                                )
                            }
                        )
                    }
                )
            }
        )
        messages.put(
            JSONObject().apply {
                put("role", "tool")
                put("tool_call_id", call.id)
                put("name", call.name)
                put("content", result.text)
            }
        )
    }
}
