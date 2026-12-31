package com.multiai.browser.data.settings

/**
 * r265: the settings screen as a list of groups, each heading opening the settings that belong to it.
 *
 * The groups are data, not layout. The screen draws one header per group from [SettingsCatalog] and then
 * the block that group owns; a test walks the screen's source and fails when a control sits outside every
 * group, or when a group claims a label that is not inside its own block. That is the guard the round
 * needed: the risk here is not a wrong pixel, it is a setting that exists today and is drawn nowhere.
 *
 * [storageId] is what goes in preferences. The enum name is not: renaming a Kotlin constant must not
 * silently close the group a user left open, and a stored id that no longer exists is dropped rather than
 * resurrected (see [SettingsGroupPreferences]).
 */
enum class SettingsGroupId(val storageId: String) {
    HANDOFF("handoff"),
    CAPTURE("capture"),
    SENDING("sending"),
    SPENDING("spending"),
    TOOLS("tools"),
    MEMORY("memory"),
    APPEARANCE("appearance"),
    DIAGNOSTICS("diagnostics");

    companion object {
        /** Null for an id this build does not know, which is how a removed group is forgotten. */
        fun fromStorageId(raw: String): SettingsGroupId? =
            entries.firstOrNull { it.storageId == raw.trim() }
    }
}

/**
 * One heading and the visible labels of the controls inside it.
 *
 * [items] are the labels the screen actually prints, not descriptions of them: the test asserts each one
 * appears inside the group's own block, so a group cannot claim a control that lives somewhere else, and
 * a control whose label is claimed by no group fails the inventory test.
 */
data class SettingsGroup(
    val id: SettingsGroupId,
    val title: String,
    val items: List<String>
)

/**
 * The values a collapsed heading may show. Only things the screen already holds: no file reads, no
 * queries, no formatting that needs a coroutine. A group whose state would cost more than this shows no
 * line at all rather than a stale or invented one.
 */
data class SettingsGroupState(
    val enabledProfileNames: List<String> = emptyList(),
    val profileTotal: Int = 0,
    val chunkChars: Int = CompressionSettings.DEFAULT_CHUNK_SIZE_CHARS,
    val autoContinue: Boolean = false,
    val failoverProviders: Int = 0,
    val freeOnly: Boolean = false,
    val toolSwitchesOn: Int = 0,
    val mcpToolCount: Int = 0,
    val memoryCount: Int = 0,
    val extractionMode: String = "",
    val darkMode: Boolean = false,
    val googleSpoof: Boolean = true,
    val recording: Boolean = false
)

/**
 * The eight groups, in the order the screen draws them.
 *
 * The order is the order of the old scroll, with three changes argued in the round's report: the API
 * profiles moved under the handoff heading that actually owns them, the tool switches and the MCP surface
 * were pulled out of "Spending" into "Tools" (they decide what a model may do, not what a request costs),
 * and sign-in joined appearance because both decide how a page is rendered or presented.
 */
object SettingsCatalog {

    val groups: List<SettingsGroup> = listOf(
        SettingsGroup(
            id = SettingsGroupId.HANDOFF,
            title = "Handoff brief",
            items = listOf("Summarizer tab", "API Profiles · priority order", "Compression budget")
        ),
        SettingsGroup(
            id = SettingsGroupId.CAPTURE,
            title = "Transcript capture",
            items = listOf("Extraction mode")
        ),
        SettingsGroup(
            id = SettingsGroupId.SENDING,
            title = "Sending and failover",
            items = listOf("Auto-Continue to Same-Provider Account (#1 \u2192 #2)", "Provider status")
        ),
        SettingsGroup(
            id = SettingsGroupId.SPENDING,
            title = "Spending",
            items = listOf("Free-only mode")
        ),
        SettingsGroup(
            id = SettingsGroupId.TOOLS,
            title = "Tools",
            items = listOf(
                "Let the summarizer read the active tab's address",
                "Let a web page ask for the page it is in",
                "Send the chat's full address, not just its site",
                "Remote MCP server",
                "Marketplace"
            )
        ),
        SettingsGroup(
            id = SettingsGroupId.MEMORY,
            title = "Memory",
            items = listOf("Memory")
        ),
        SettingsGroup(
            id = SettingsGroupId.APPEARANCE,
            title = "Appearance and sign-in",
            items = listOf(
                "Dark Mode for Websites",
                // r350: a stylesheet and a script per host, added here because both decide how a page is
                // presented - and the script one is the only control in this app that runs code in the page.
                "Site styles and scripts",
                "Prompt library",
                "Google Sign-In Workaround"
            )
        ),
        SettingsGroup(
            id = SettingsGroupId.DIAGNOSTICS,
            title = "Diagnostics and repair",
            items = listOf(
                "Diagnostic recording",
                "User agent exceptions",
                "Scraper selectors",
                "Provider catalogue"
            )
        )
    )

    fun group(id: SettingsGroupId): SettingsGroup =
        groups.first { it.id == id }

    /**
     * One short line under a heading, so a collapsed group is not blind. Empty means "this group has
     * nothing honest to say in a line", and the header then draws no line.
     */
    fun stateLine(id: SettingsGroupId, state: SettingsGroupState): String = when (id) {
        SettingsGroupId.HANDOFF -> {
            val profiles = when {
                state.profileTotal == 0 -> "no API profile yet"
                state.enabledProfileNames.isEmpty() -> "all ${state.profileTotal} profiles off"
                else -> "${state.enabledProfileNames.size} of ${state.profileTotal} profiles on"
            }
            "$profiles · ${state.chunkChars} chars"
        }
        SettingsGroupId.CAPTURE -> state.extractionMode
        SettingsGroupId.SENDING ->
            "auto-continue ${onOff(state.autoContinue)} · ${state.failoverProviders} in the chain"
        SettingsGroupId.SPENDING ->
            if (state.freeOnly) "free-only on: a paid provider is refused" else "free-only off: paid providers allowed"
        SettingsGroupId.TOOLS -> {
            val mcp = if (state.mcpToolCount > 0) "MCP: ${state.mcpToolCount} tools" else "MCP: not connected"
            "${state.toolSwitchesOn} of 3 on · $mcp"
        }
        SettingsGroupId.MEMORY ->
            if (state.memoryCount == 0) "nothing stored" else "${state.memoryCount} notes"
        SettingsGroupId.APPEARANCE ->
            "dark mode ${onOff(state.darkMode)} · sign-in workaround ${onOff(state.googleSpoof)}"
        SettingsGroupId.DIAGNOSTICS -> "recording ${onOff(state.recording)}"
    }

    private fun onOff(value: Boolean): String = if (value) "on" else "off"
}
