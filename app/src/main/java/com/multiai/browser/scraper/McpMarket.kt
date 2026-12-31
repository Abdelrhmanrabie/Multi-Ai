package com.multiai.browser.scraper

import org.json.JSONArray
import org.json.JSONObject

/**
 * One entry in an MCP marketplace list.
 *
 * The fields are the ones the reference reads: OmniAndroid `mcp/McpMarket.kt:21` `McpMarketEntry` — an
 * entry is either `remote` (an endpoint and a connection type) or `local` (a package to install). What is
 * deliberately absent is the reference's `marketConfig`: this build has no local installer, so carrying a
 * field that can only ever be refused would be a promise the screen cannot keep.
 */
data class McpMarketEntry(
    val id: String,
    val name: String,
    val description: String = "",
    val author: String = "Unknown",
    val version: String = "",
    val repoUrl: String = "",
    /** `remote` or `local`, the same two words the reference's market uses. */
    val type: String = TYPE_LOCAL,
    /** The endpoint of a remote entry. */
    val endpoint: String? = null,
    /** `httpStream` or `sse`, for a remote entry. */
    val connectionType: String = CONNECTION_STREAMABLE_HTTP
) {
    val isRemote: Boolean
        get() = type.equals(TYPE_REMOTE, ignoreCase = true)

    /** The transport this entry would be installed with. Anything unknown is the current one, as in the reference. */
    val transport: McpTransportKind
        get() = if (connectionType.equals(CONNECTION_SSE, ignoreCase = true)) {
            McpTransportKind.SSE
        } else {
            McpTransportKind.STREAMABLE_HTTP
        }

    companion object {
        const val TYPE_LOCAL = "local"
        const val TYPE_REMOTE = "remote"
        const val CONNECTION_STREAMABLE_HTTP = "httpStream"
        const val CONNECTION_SSE = "sse"
    }
}

/**
 * The marketplace document: `{"servers": [...]}` or a bare array.
 *
 * A list is data from outside the app, so nothing here is trusted: an entry with no id or no name is
 * skipped, a field of the wrong type falls back to its default rather than failing the whole document, and
 * a document that is not a list at all is an error the screen can show.
 *
 * Reference: OmniAndroid `mcp/McpMarket.kt:59` `McpMarketCatalog.parse`, same rules and the same three
 * error sentences. The catalog itself is not bundled anywhere: the reference's screen loads it from a URL
 * the user supplies (`ui/MainViewModel.kt:3839` `refreshMcpMarket(url)`), and so does this one.
 */
object McpMarketCatalog {

    fun parse(raw: String): List<McpMarketEntry> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("The marketplace list is empty.")
        }
        val array: JSONArray = when {
            trimmed.startsWith("[") -> runCatching { JSONArray(trimmed) }
                .getOrElse { throw IllegalArgumentException("The marketplace list is not valid JSON.") }
            trimmed.startsWith("{") -> {
                val root = runCatching { JSONObject(trimmed) }
                    .getOrElse { throw IllegalArgumentException("The marketplace list is not valid JSON.") }
                root.optJSONArray("servers")
                    ?: throw IllegalArgumentException("The marketplace list has no \"servers\" array.")
            }
            else -> throw IllegalArgumentException("The marketplace list must be an array of servers.")
        }

        val entries = ArrayList<McpMarketEntry>(array.length())
        for (index in 0 until array.length()) {
            val entry = array.optJSONObject(index) ?: continue
            val id = entry.optString("id").trim()
            val name = entry.optString("name").trim()
            if (id.isEmpty() || name.isEmpty()) continue
            entries.add(
                McpMarketEntry(
                    id = id,
                    name = name,
                    description = entry.optString("description").trim(),
                    author = entry.optString("author").trim().ifEmpty { "Unknown" },
                    version = entry.optString("version").trim(),
                    repoUrl = entry.optString("repoUrl").trim(),
                    type = entry.optString("type").trim().lowercase().ifEmpty { McpMarketEntry.TYPE_LOCAL },
                    endpoint = entry.optString("endpoint").trim().takeIf { it.isNotEmpty() },
                    connectionType = when (entry.optString("connectionType").trim().lowercase()) {
                        "sse" -> McpMarketEntry.CONNECTION_SSE
                        else -> McpMarketEntry.CONNECTION_STREAMABLE_HTTP
                    }
                )
            )
        }
        return entries
    }
}

/** What installing one entry would do. Reference: OmniAndroid `mcp/McpMarket.kt:113` `McpInstallPlan`. */
sealed interface McpInstallPlan {
    data class Installable(val config: McpServerConfig) : McpInstallPlan

    /** [reason] is shown on the entry, so an entry that cannot work here says why before it is tapped. */
    data class Refused(val reason: String) : McpInstallPlan
}

/**
 * Turns a marketplace entry into a server this app can actually run.
 *
 * Two cases here, where the reference has three: a remote entry becomes an HTTP server, which works here as
 * well as on a desktop, and a local entry is refused with the sentence that says why. The reference's third
 * case — a local entry carrying a `marketConfig`, read by `mcp/McpConfigImport.kt` and then handed to
 * `StdioCommandPolicy` — is not ported: this build has no local installer and no stdio transport, so the
 * honest answer to a local entry is the refusal, not a configuration that cannot run.
 *
 * Reference: OmniAndroid `mcp/McpMarket.kt:126` `McpMarketInstall.plan`, including its two refusal
 * sentences for a remote entry with no endpoint and one whose endpoint is not http(s).
 */
object McpMarketInstall {

    const val STDIO_NOTE =
        "stdio servers are not supported in this build yet: an Android child process needs the executable " +
            "shipped as a native library, which is a decision nobody has made."

    fun plan(entry: McpMarketEntry): McpInstallPlan {
        if (!entry.isRemote) {
            return McpInstallPlan.Refused(
                "This entry is a local package, and this build does not install local packages. " + STDIO_NOTE
            )
        }
        val endpoint = entry.endpoint?.trim().orEmpty()
        if (endpoint.isEmpty()) {
            return McpInstallPlan.Refused("This entry is marked remote but has no endpoint.")
        }
        if (!endpoint.startsWith("http://") && !endpoint.startsWith("https://")) {
            return McpInstallPlan.Refused("The endpoint must be an http or https URL.")
        }
        return McpInstallPlan.Installable(
            McpServerConfig(name = entry.name, url = endpoint, transport = entry.transport)
        )
    }

    /**
     * Whether this entry is the server already configured.
     *
     * The reference asks its server list by id (`McpMarket.kt:197` `isInstalled(existing, entryId)`). This
     * app configures one server, not a list, so the honest question is whether the configured URL is this
     * entry's endpoint — compared with a trailing slash ignored, because a URL with and without one is the
     * same server.
     */
    fun isInstalled(configuredUrl: String, entry: McpMarketEntry): Boolean {
        val configured = configuredUrl.trim().trimEnd('/')
        val endpoint = entry.endpoint?.trim()?.trimEnd('/').orEmpty()
        return configured.isNotEmpty() && endpoint.isNotEmpty() && configured.equals(endpoint, ignoreCase = true)
    }
}

/**
 * The one line the market shows per entry: where it came from and what it will be allowed to do.
 *
 * The fields are the reference's entry fields; the sentence is the rule this round was given — a person has
 * to be able to see the source and the permission before tapping anything. The "one line" form follows
 * `ui/chat/ChatTurnEngine.kt:252` `describeCall`, the reference's own one-line description pattern.
 */
object McpMarketLine {

    fun describe(entry: McpMarketEntry, catalogUrl: String): String {
        val source = sourceHost(catalogUrl)
        val head = entry.name + " · " + if (entry.isRemote) "remote " + (entry.endpoint ?: "no endpoint") else "local package"
        val from = if (source.isBlank()) "" else " · from " + source
        val permission = if (entry.isRemote) {
            " · its tools are declared only when tool calling is on, and every call waits for your approval"
        } else {
            " · not supported in this build yet"
        }
        return head + from + permission
    }

    /** The host of the catalog address, so the line says where the list came from and not only the entry. */
    fun sourceHost(catalogUrl: String): String {
        val trimmed = catalogUrl.trim()
        if (trimmed.isEmpty()) return ""
        return runCatching { java.net.URI(trimmed).host.orEmpty() }.getOrDefault("")
    }
}
