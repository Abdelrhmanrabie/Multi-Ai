package com.multiai.browser.scraper

import org.json.JSONObject

/**
 * A tool call the model asked for, with its arguments as the raw JSON string it produced.
 *
 * Reference: OmniAndroid `tools/ToolCall.kt:12` `data class ToolCall(id, name, argumentsJson)`.
 */
data class ToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String = "{}"
)

/**
 * Where a tool call stands.
 *
 * One value today, and it is the only one this build can reach: a call arrives, waits for a decision, and
 * either runs once or is refused. The subset is taken from OmniAndroid `ui/chat/ChatTurnState.kt:39`
 * `data class AwaitingApproval`, which also has `ExecutingTool` and `Finished`; those describe a turn that
 * keeps going, and this app does one round trip and stops, so they are not modelled here.
 */
enum class ToolCallState { AWAITING_APPROVAL }

/**
 * Whether a tool may run without asking.
 *
 * Reference: OmniAndroid `tools/ToolPermission.kt:19` `enum class ToolPermissionLevel { ALLOW, ASK, FORBID }`
 * — the same three levels, with the same meaning as `ui/chat/ChatTurnEngine.kt:156` reads them: FORBID
 * refuses with a named reason, ASK goes to the sheet, ALLOW runs.
 */
enum class ToolPermissionLevel { ALLOW, ASK, FORBID }

/**
 * Where the levels come from.
 *
 * Reference: OmniAndroid `tools/ToolPermission.kt:22` `interface ToolPermissionStore`. `remember` is not
 * part of this interface yet, because nothing writes a level in this round: the sheet reads the level and
 * the settings screen does not offer to change one. A method with no caller is a promise the UI cannot keep.
 */
interface ToolPermissionStore {
    suspend fun levelFor(toolName: String): ToolPermissionLevel
}

/**
 * The default policy: ask every time.
 *
 * Reference: OmniAndroid `tools/ToolPermission.kt:36` `InMemoryToolPermissionStore`, reduced to the part
 * that has a caller. A master level of [ToolPermissionLevel.FORBID] would turn every tool off without
 * touching a per-tool answer, which is the shape a settings switch will use later.
 */
class InMemoryToolPermissionStore(
    private val master: ToolPermissionLevel = ToolPermissionLevel.ASK,
    private val perTool: Map<String, ToolPermissionLevel> = emptyMap()
) : ToolPermissionStore {

    override suspend fun levelFor(toolName: String): ToolPermissionLevel {
        if (master == ToolPermissionLevel.FORBID) return ToolPermissionLevel.FORBID
        return perTool[toolName] ?: master
    }
}

/**
 * What a tool produced.
 *
 * [text] is what the model reads back; [summary] is the one line a person would see. Keeping them apart is
 * the point of the reference: OmniAndroid `tools/ToolResult.kt:13` `data class ToolResult` builds a single
 * string for both, which it can do because its card and its model read the same text — here the model gets
 * the JSON payload and the sheet gets a sentence about it.
 */
data class ToolResult(
    val callId: String,
    val name: String,
    val ok: Boolean,
    val text: String,
    val summary: String = "",
    val error: String? = null
) {
    companion object {
        /** Reference: OmniAndroid `tools/ToolResult.kt:21` `failure(call, message)`. */
        fun failure(call: ToolCall, message: String): ToolResult = ToolResult(
            callId = call.id,
            name = call.name,
            ok = false,
            text = message,
            summary = message,
            error = message
        )
    }
}

/**
 * One runnable tool.
 *
 * Reference: OmniAndroid `tools/ToolExecutor.kt:9` `interface ToolExecutor { val definition; suspend fun
 * execute(call): ToolResult }`. There is no streaming variant, for the same reason the reference has none:
 * a tool answers once.
 */
interface ToolExecutor {
    val definition: ToolDefinition

    suspend fun execute(call: ToolCall): ToolResult
}

/**
 * A tool call the model made, recorded with everything the sheet needs to describe it.
 *
 * [providerLabel] and [tabLabel] exist because the same provider can be open in two tabs: a sheet that says
 * only "Claude" does not tell the user which conversation asked for their page. They are filled by the
 * caller that shows the sheet; the compression service cannot know a tab.
 */
data class PendingToolApproval(
    val toolCallId: String,
    val toolName: String,
    val argumentsJson: String,
    val providerBaseUrl: String,
    val createdAtEpochMs: Long,
    val providerLabel: String = "",
    val tabLabel: String = "",
    val state: ToolCallState = ToolCallState.AWAITING_APPROVAL
)

/**
 * What the user decided.
 *
 * Reference: OmniAndroid `ui/chat/ChatTurnEngine.kt:162` — the ASK branch either runs the tool or returns
 * `failure(call, "The user declined to run …")`. Two values, because the reference's third outcome (FORBID)
 * is decided before the sheet opens, by [ToolCallPolicy].
 */
enum class ToolApprovalDecision { APPROVED, DENIED }

/**
 * Asks the user, and suspends the request until they answer.
 *
 * Reference: OmniAndroid `ui/chat/ChatTurnEngine.kt:151` `approve: suspend (ToolCall, String) -> Boolean`,
 * the suspension point its turn loop waits on. Here the gate is injected so the compression service can be
 * tested with an answer instead of a screen.
 */
fun interface ToolApprovalGate {
    suspend fun decide(pending: PendingToolApproval): ToolApprovalDecision
}

/**
 * The pending approvals, in arrival order, by call id.
 *
 * Why a decision is a value here: OmniRoute `src/lib/guardrails/agentGuard/enforcement.ts:29`
 * `decideAgentEnforcement` returns a decision (`flag`/`block`) or null and performs no action itself —
 * enforcement is somebody else's step. This queue is the same idea one step earlier: parsing a call
 * produces a record, and acting on it is not in this class.
 *
 * Reference for the state it holds: OmniAndroid `ui/chat/ChatTurnState.kt:39` `AwaitingApproval`.
 */
class ToolApprovalQueue {

    private val lock = Any()
    private val byId = LinkedHashMap<String, PendingToolApproval>()

    /** Records a call. False when this id is already pending, so a retried response cannot duplicate it. */
    fun record(approval: PendingToolApproval): Boolean = synchronized(lock) {
        if (byId.containsKey(approval.toolCallId)) {
            false
        } else {
            byId[approval.toolCallId] = approval
            true
        }
    }

    fun pending(): List<PendingToolApproval> = synchronized(lock) { byId.values.toList() }

    fun stateOf(toolCallId: String): ToolCallState? = synchronized(lock) { byId[toolCallId]?.state }

    /** Drops one record. Used when the request it belonged to is abandoned; it runs nothing either way. */
    fun forget(toolCallId: String): Boolean = synchronized(lock) { byId.remove(toolCallId) != null }

    fun clear() = synchronized(lock) { byId.clear() }
}

/**
 * How a call is described to a person, in one line.
 *
 * Reference: OmniAndroid `ui/chat/ChatTurnEngine.kt:252` `describeCall` — `name(key=value, …)`, which is
 * what the approval sheet shows above the raw arguments. Same rendering here, on `org.json`.
 */
object ToolCallSummary {

    fun describe(call: ToolCall): String {
        val args = runCatching { JSONObject(call.argumentsJson) }.getOrNull()
        if (args == null || args.length() == 0) return call.name + "()"
        val rendered = args.keys().asSequence().joinToString(", ") { key ->
            key + "=" + args.opt(key).toString().removeSurrounding("\"")
        }
        return call.name + "(" + rendered + ")"
    }

    /**
     * The one visible line a call produces when it cannot run.
     *
     * Always a single line: it is shown in a snackbar.
     */
    fun waitingLine(approval: PendingToolApproval, callCount: Int): String {
        val described = describe(
            ToolCall(id = approval.toolCallId, name = approval.toolName, argumentsJson = approval.argumentsJson)
        )
        val suffix = if (callCount > 1) " (1 of " + callCount + " calls)" else ""
        return "Tool call " + described + " is waiting for your approval" + suffix + "."
    }
}

/**
 * Thrown when a provider answers with a tool call and there is no way to ask the user about it.
 *
 * Not an `IOException` on purpose: the request retry loop in [CompressionService] retries `IOException`
 * twice, and re-asking a provider that already decided to call a tool spends quota to get the same answer.
 */
class ToolCallAwaitingApprovalException(message: String) : Exception(message)

/**
 * Thrown when the call was refused, either by the user or by policy.
 *
 * Carries the sentence the user should read, which is also the reason the model would have been given if
 * this build sent one back (it does not: a refused call ends the request rather than continuing the turn).
 */
class ToolCallDeniedException(message: String) : Exception(message)
