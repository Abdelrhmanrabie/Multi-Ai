package com.multiai.browser.scraper

import org.json.JSONObject

/**
 * What the browser can tell a tool about a page: the address and the title, and optionally one sentence saying
 * which page it is.
 *
 * [note] exists for the handoff watch: during a transfer the page the model can see is the target, but the
 * chat the user is moving away from is the source, and a result that just said "url, title" would let the
 * model believe it is looking at the page in front of him. Empty means no note, and no note is the payload
 * this tool has produced since r244.
 */
data class PageContext(
    val url: String,
    val title: String,
    val note: String = "",
    /** The provider's name, when the caller knows it: "ChatGPT", not a host name. */
    val providerLabel: String = "",
    /**
     * Whether the full address may leave the app. Off by default, and off is the origin only.
     *
     * See [PageAddress] for why this is not the default: a chat's address is a conversation identifier, and a
     * result typed into another provider's page hands that identifier to that provider.
     */
    val includeFullUrl: Boolean = false
)

/**
 * What part of an address may leave the app.
 *
 * The full address of a chat is a private conversation identifier - ChatGPT's `/c/<uuid>`, Claude's
 * `/chat/<uuid>` - and the app types tool results into a *different* provider's chat. Sending the whole
 * address there would hand one provider an identifier for a conversation the user only ever had with another,
 * which is not part of what he agreed to when he chose to hand off the transcript. The origin says which site
 * the chat is on and nothing about which chat it is, which is all the model needs to know.
 *
 * Parsed with `java.net.URI` rather than `android.net.Uri` so this stays testable without Android, and it never
 * throws: an address it cannot read becomes an empty origin, which is visible in the result instead of guessed.
 */
object PageAddress {

    fun originOf(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return ""
        return try {
            val uri = java.net.URI(trimmed)
            val scheme = uri.scheme?.lowercase().orEmpty()
            val host = uri.host.orEmpty()
            if (scheme.isEmpty() || host.isEmpty()) return ""
            if (uri.port == -1) scheme + "://" + host else scheme + "://" + host + ":" + uri.port
        } catch (e: Exception) {
            ""
        }
    }
}

/**
 * Where [PageContextTool] gets its answer.
 *
 * A function rather than a WebView reference, so the tool has no Android dependency and a test can answer
 * with a page or with null. The app passes the active tab; nothing here can reach a page that is not active.
 */
fun interface PageContextSource {
    fun activePage(): PageContext?
}

/**
 * The one tool this build ships, and the only one it will ship until a later round argues for another.
 *
 * Read-only by construction, not by policy: it has one source ([PageContextSource]) that returns two
 * strings and, at most, one sentence saying which page they are, and no reference to a WebView, a
 * navigation call, a form, a click or a download. A tool that
 * cannot express an action cannot perform one, which is a stronger guarantee than a flag saying it must not.
 *
 * Reference: OmniAndroid `tools/ToolExecutor.kt:9` for the interface it implements and
 * `tools/ToolDefinition.kt:15`/`:25` for the definition it declares and how that definition goes on the wire.
 */
class PageContextTool(
    private val source: PageContextSource,
    description: String = DEFAULT_DESCRIPTION
) : ToolExecutor {

    override val definition: ToolDefinition = ToolDefinition(
        name = NAME,
        description = description,
        parametersJson = """{"type":"object","properties":{},"additionalProperties":false}"""
    )

    override suspend fun execute(call: ToolCall): ToolResult {
        val page = source.activePage()
            ?: return ToolResult.failure(call, "There is no active tab, so there was no page to read.")
        val payload = JSONObject().apply {
            // The origin, never the whole address, unless the caller asked for it: see PageAddress.
            put("origin", PageAddress.originOf(page.url))
            if (page.includeFullUrl) put("url", page.url)
            put("title", page.title)
            if (page.providerLabel.isNotBlank()) put("provider", page.providerLabel)
            // Only when the caller said which page this is.
            if (page.note.isNotBlank()) put("note", page.note)
        }.toString()
        return ToolResult(
            callId = call.id,
            name = call.name,
            ok = true,
            text = payload,
            summary = "Read the active tab's address and title."
        )
    }

    companion object {
        const val NAME = "page_context"

        /** The description the tool carries when it reads the page in front of the user. */
        const val DEFAULT_DESCRIPTION =
            "Read the address and title of the page the user has open in the active tab. " +
                "Read-only: it cannot click, type, navigate or download anything."

        /**
         * The description it carries when it reads the chat a handoff is coming FROM.
         *
         * Said in the description and not only in the result, because the model reads the description before
         * it decides whether to call the tool at all, and "the page you are on" during a handoff is the
         * conversation the user is leaving behind.
         */
        const val SOURCE_CHAT_DESCRIPTION =
            "Read the address and title of the chat this page is receiving a transfer from. " +
                "Read-only: it cannot click, type, navigate or download anything."

        /** The sentence that rides with a source-chat result, so nobody mistakes it for the page on screen. */
        const val SOURCE_CHAT_NOTE = "This is the chat the transfer came from, not the page you are on."
    }
}

/** What policy says should happen to a call, before any user is asked. */
enum class ToolPolicyDecision { ALLOW, ASK_USER, REFUSE }

/** A decision with the sentence to show, which is empty for [ToolPolicyDecision.ALLOW] and [ToolPolicyDecision.ASK_USER]. */
data class ToolPolicyVerdict(
    val decision: ToolPolicyDecision,
    val reason: String = ""
)

/**
 * The three branches of OmniAndroid's tool gate, as one testable function.
 *
 * Reference: OmniAndroid `ui/chat/ChatTurnEngine.kt:156` `when (permissions.levelFor(call.name))` — `:157`
 * FORBID returns `failure(call, "… is turned off in settings, so it did not run.")`, `:162` ASK opens the
 * approval sheet, `:172` ALLOW runs, and `:174` refuses a name the registry does not hold with
 * `"There is no tool called \"…\"."`. Same order of checks: an unknown name is refused whatever the level
 * says, because a level for a tool that does not exist is not permission to invent one.
 */
object ToolCallPolicy {

    fun verdictFor(
        level: ToolPermissionLevel,
        toolName: String,
        registry: ToolRegistry
    ): ToolPolicyVerdict {
        if (registry.executorFor(toolName) == null) {
            return ToolPolicyVerdict(
                decision = ToolPolicyDecision.REFUSE,
                reason = "There is no tool called \"" + toolName + "\"."
            )
        }
        return when (level) {
            ToolPermissionLevel.FORBID -> ToolPolicyVerdict(
                decision = ToolPolicyDecision.REFUSE,
                reason = toolName + " is turned off in settings, so it did not run."
            )
            ToolPermissionLevel.ALLOW -> ToolPolicyVerdict(ToolPolicyDecision.ALLOW)
            ToolPermissionLevel.ASK -> ToolPolicyVerdict(ToolPolicyDecision.ASK_USER)
        }
    }
}
