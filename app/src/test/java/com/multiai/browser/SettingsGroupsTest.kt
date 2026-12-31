package com.multiai.browser

import com.multiai.browser.data.settings.SettingsCatalog
import com.multiai.browser.data.settings.SettingsGroupCodec
import com.multiai.browser.data.settings.SettingsGroupId
import com.multiai.browser.data.settings.SettingsGroupPreferences
import com.multiai.browser.data.settings.SettingsGroupState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r265: the settings screen as a list of headings.
 *
 * The risk this round carries is not a wrong pixel, it is a setting that exists today and is drawn nowhere
 * once the screen is grouped. A hand-written list of controls would rot the first time someone adds a
 * switch, so the inventory here is read out of `SettingsScreen.kt` itself: from the first heading to the
 * end of the screen, every control call has to sit inside exactly one group's block, and every label a
 * group claims has to be printed inside that same block.
 *
 * What the scan covers: `Switch`, `Checkbox`, `Slider`, `RadioButton`, `TextField`, `OutlinedTextField`,
 * `Button`, `OutlinedButton`, `TextButton`, `IconButton`, `DropdownMenuItem`. A control of a kind that is
 * not on that list would not be counted; the list is the honest limit of this test, and the only way to
 * satisfy it for a new kind is to add it here.
 */
class SettingsGroupsTest {

    private val screenFile = repoFile("src/main/java/com/multiai/browser/ui/SettingsScreen.kt")

    private fun repoFile(relative: String): File {
        val root = File(System.getProperty("user.dir") ?: ".")
        val candidates = listOf(
            File(relative),
            File(root, relative),
            File(root, "app/$relative"),
            File(root.parentFile ?: root, "app/$relative")
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError(
                "could not find $relative from ${root.absolutePath}; tried " +
                    candidates.joinToString { it.absolutePath }
            )
    }

    /** The screen's source, with the one Kotlin unicode escape decoded so labels compare as the user sees them. */
    private fun screenSource(): String =
        screenFile.readText().replace("\\u2192", "\u2192")

    private fun screenLines(): List<String> = screenSource().lines()

    /** The settings body: from `fun SettingsScreen(` to the first top-level declaration after it. */
    private fun bodyLines(): List<String> {
        val lines = screenLines()
        val start = lines.indexOfFirst { it.startsWith("fun SettingsScreen(") }
        assertTrue("SettingsScreen( should be declared at top level", start >= 0)
        val end = (start + 1 until lines.size).firstOrNull { index ->
            val line = lines[index]
            line.startsWith("fun ") || line.startsWith("private fun ") || line.startsWith("@Composable")
        } ?: lines.size
        return lines.subList(start, end)
    }

    /** Line indices of each group's header inside [bodyLines], in source order. */
    private fun headerIndices(body: List<String>): List<Int> =
        body.indices.filter { body[it].contains("SettingsCatalog.group(SettingsGroupId.") }

    private fun groupIdAt(body: List<String>, lineIndex: Int): SettingsGroupId {
        val line = body[lineIndex]
        val id = SettingsGroupId.entries.firstOrNull { line.contains("SettingsGroupId.${it.name}") }
            ?: throw AssertionError("no group id on line: $line")
        return id
    }

    private val controlPattern = Regex(
        "\\b(Switch|Checkbox|Slider|RadioButton|OutlinedTextField|TextField|Button|OutlinedButton|TextButton|IconButton|DropdownMenuItem)\\("
    )

    @Test
    fun theGroupsAreTheEightHeadingsAndTheirIdsAreUnique() {
        assertEquals(8, SettingsCatalog.groups.size)
        assertEquals(
            "group ids",
            SettingsCatalog.groups.size,
            SettingsCatalog.groups.map { it.id }.toSet().size
        )
        assertEquals(
            "the model and the enum have to agree, or a group exists in one and not the other",
            SettingsGroupId.entries.toSet(),
            SettingsCatalog.groups.map { it.id }.toSet()
        )
        for (group in SettingsCatalog.groups) {
            assertTrue("${group.id} has no title", group.title.isNotBlank())
            assertTrue("${group.id} claims no controls", group.items.isNotEmpty())
        }
    }

    @Test
    fun everyItemIsClaimedByExactlyOneGroup() {
        val all = SettingsCatalog.groups.flatMap { it.items }
        assertEquals("a label claimed twice: $all", all.size, all.toSet().size)
        for (item in all) {
            assertTrue("blank item label in ${SettingsCatalog.groups.map { it.id }}", item.isNotBlank())
        }
    }

    @Test
    fun theScreenDrawsOneHeaderPerGroupInTheModelOrder() {
        val body = bodyLines()
        val drawn = headerIndices(body).map { groupIdAt(body, it) }
        assertEquals(
            "the screen's headings, in source order, must be the model's groups in model order",
            SettingsCatalog.groups.map { it.id },
            drawn
        )
    }

    @Test
    fun everyControlInTheScreenIsInsideExactlyOneGroup() {
        val body = bodyLines()
        val headers = headerIndices(body)
        assertTrue("no group header found in SettingsScreen.kt", headers.isNotEmpty())

        val ranges = headers.mapIndexed { index, start ->
            val end = headers.getOrNull(index + 1) ?: body.size
            start until end
        }

        // From the first heading down. Above it is the top bar, whose back arrow is not a setting, and the
        // Scaffold's bottom bar, whose two buttons are the footer asserted separately below.
        val controls = body.indices
            .filter { it >= headers.first() }
            .filter { controlPattern.containsMatchIn(body[it]) }
        assertTrue("the screen should still have controls in it", controls.size > 20)

        val orphans = controls.filter { line -> ranges.none { line in it } }
        assertTrue(
            "these controls are drawn outside every group, so a collapsed screen would hide them " +
                "with no heading to open: " + orphans.map { "${it + 1}: ${body[it].trim()}" },
            orphans.isEmpty()
        )

        // And each group really draws something: a heading over an empty block is a lie.
        for ((index, start) in headers.withIndex()) {
            val end = headers.getOrNull(index + 1) ?: body.size
            val inner = controls.count { it in start until end }
            assertTrue(
                "${groupIdAt(body, start)} draws no control between its header and the next one",
                inner > 0
            )
        }
    }

    @Test
    fun eachGroupPrintsTheLabelsItClaimsInsideItsOwnBlock() {
        val body = bodyLines()
        val headers = headerIndices(body)
        for ((index, start) in headers.withIndex()) {
            val end = headers.getOrNull(index + 1) ?: body.size
            val block = body.subList(start, end).joinToString("\n")
            val group = SettingsCatalog.group(groupIdAt(body, start))
            for (item in group.items) {
                assertTrue(
                    "${group.id} claims \"$item\" but its block does not print it",
                    block.contains("\"$item\"")
                )
            }
        }
    }

    @Test
    fun theFooterIsGoneAndResetLivesInDiagnostics() {
        // r274: their screen has no Save, so ours has no footer. Every simple value commits itself, and the one
        // destructive action moved into the group where repair actions belong, still asking first.
        val source = screenSource()
        assertFalse(
            "the pinned footer must not come back: their screen has no Save",
            source.contains("SettingsSaveFooter")
        )
        val body = bodyLines()
        assertFalse(
            "nothing may be pinned to the bottom of this screen",
            body.any { it.contains("bottomBar = {") }
        )

        val headers = headerIndices(body)
        val diagnosticsIndex = headers.first { groupIdAt(body, it) == SettingsGroupId.DIAGNOSTICS }
        val diagnosticsEnd = body.size
        val diagnosticsBlock = body.subList(diagnosticsIndex, diagnosticsEnd).joinToString("\n")
        assertTrue(
            "Reset Defaults belongs inside Diagnostics and repair",
            diagnosticsBlock.contains("Reset all settings to defaults")
        )
        assertTrue(
            "the reset row must still ask before it wipes anything",
            diagnosticsBlock.contains("showResetConfirm = true")
        )
    }

    @Test
    fun simpleValuesCommitThemselvesAndTheEditorsDoNot() {
        val source = screenSource()
        val autoSave = source.indexOf("LaunchedEffect(\n        chunkSizeText,")
        assertTrue("the auto-save effect should exist", autoSave > 0)
        val effectBlock = source.substring(autoSave, source.indexOf("\n    }", autoSave))
        assertTrue("the effect must commit", effectBlock.contains("commitSimple()"))
        assertTrue(
            "a burst of keystrokes must be one write, not one per key",
            effectBlock.contains("delay(")
        )
        assertTrue(
            "a numeric field mid-edit must not be committed over with the default",
            effectBlock.contains("toIntOrNull() == null")
        )

        // The multi-field editors keep an explicit save: the profiles row is that save.
        val profilesCommit = source.indexOf("val commitProfiles: () -> Unit = {")
        assertTrue("the profiles keep their own commit", profilesCommit > 0)
        val profilesBlock = source.substring(profilesCommit, source.indexOf("\n    }", profilesCommit))
        assertTrue(profilesBlock.contains("apiProfiles = apiProfiles"))
        assertTrue(
            "a half-typed profile must never be written by the auto-save",
            !effectBlock.contains("apiProfiles")
        )
    }

    @Test
    fun theSaveWritesEveryFieldItWroteBeforeTheGrouping() {
        // "No behaviour change" is not a promise the compiler keeps: this pins the exact list of fields the
        // save copies, so a field dropped while the block was moved is a failing test and not a silent
        // default on his phone.
        val source = screenSource()
        val start = source.indexOf("val commitSimple: () -> Unit = {")
        assertTrue("the simple commit should be one lambda", start > 0)
        val end = source.indexOf("\n    }", start)
        val block = source.substring(start, end)
        val fields = listOf(
            "extractionMode = extractionMode",
            "chunkSizeChars = parsedChunk",
            "targetBudgetChars = parsedBudget",
            "autoContinueSameProvider = autoContinueSameProvider",
            "freeOnlyMode = freeOnlyMode",
            "toolCallingEnabled = toolCallingEnabled",
            "inPageToolsEnabled = inPageToolsEnabled",
            "inPageToolFullUrlEnabled = inPageToolFullUrlEnabled",
            "mcpServerUrl = mcpUrl",
            "mcpTransport = mcpTransportName",
            "summarizerTabId = summarizerTabId",
            "verbatimTailTurns = parsedTailTurns"
        )
        for (field in fields) {
            assertTrue("the save no longer writes $field", block.contains(field))
        }
        assertTrue(block.contains("currentSettings.copy("))
        assertTrue(block.contains("onSaveSettings("))
        assertFalse(
            "auto-save must not close the screen the way the footer's Save did",
            block.contains("onNavigateBack()")
        )
    }

    @Test
    fun theOpenStateIsStoredAsIdsAndAnUnknownIdIsForgotten() {
        assertEquals(
            listOf("handoff", "tools"),
            SettingsGroupCodec.decode("handoff, tools ,, handoff")
        )
        assertEquals("handoff,tools", SettingsGroupCodec.encode(listOf("handoff", "tools", "handoff")))
        assertEquals("", SettingsGroupCodec.encode(emptyList()))
        assertEquals(emptyList<String>(), SettingsGroupCodec.decode(null))

        // Ids, not enum names: renaming a constant must not close a group someone left open.
        for (group in SettingsGroupId.entries) {
            assertEquals(group, SettingsGroupId.fromStorageId(group.storageId))
            assertFalse(
                "${group.name} must not be its own storage key, or a rename would forget the state",
                group.storageId == group.name
            )
        }
        // A group this build no longer has is dropped rather than resurrected.
        assertNull(SettingsGroupId.fromStorageId("a-group-we-removed"))
        assertEquals(
            setOf("handoff"),
            SettingsGroupCodec.decode("a-group-we-removed,handoff")
                .mapNotNull { SettingsGroupId.fromStorageId(it)?.storageId }
                .toSet()
        )
        assertEquals("settings_groups", SettingsGroupPreferences.FILE_NAME)
    }

    @Test
    fun aCollapsedHeadingSaysSomethingHonest() {
        val empty = SettingsGroupState()
        // The screen always fills the extraction mode from the settings it was opened with, so the
        // "every heading says something" rule is checked against a state shaped like the real one.
        val populated = SettingsGroupState(extractionMode = "DOM (hydrated)")
        for (group in SettingsCatalog.groups) {
            assertTrue(
                "${group.id} shows no line at all",
                SettingsCatalog.stateLine(group.id, populated).isNotBlank()
            )
        }

        // The handoff line has to tell the truth about the profiles, including the empty case, because that
        // is the state where a summary cannot run at all.
        assertEquals(
            "no API profile yet · 12000 chars",
            SettingsCatalog.stateLine(
                SettingsGroupId.HANDOFF,
                empty.copy(profileTotal = 0, chunkChars = 12000)
            )
        )
        assertEquals(
            "all 2 profiles off · 12000 chars",
            SettingsCatalog.stateLine(
                SettingsGroupId.HANDOFF,
                empty.copy(profileTotal = 2, chunkChars = 12000)
            )
        )
        assertEquals(
            "1 of 3 profiles on · 9000 chars",
            SettingsCatalog.stateLine(
                SettingsGroupId.HANDOFF,
                empty.copy(profileTotal = 3, enabledProfileNames = listOf("DeepSeek #1"), chunkChars = 9000)
            )
        )

        assertTrue(
            SettingsCatalog.stateLine(SettingsGroupId.SPENDING, empty.copy(freeOnly = true))
                .startsWith("free-only on")
        )
        assertTrue(
            SettingsCatalog.stateLine(SettingsGroupId.SPENDING, empty.copy(freeOnly = false))
                .startsWith("free-only off")
        )
        assertTrue(
            SettingsCatalog.stateLine(SettingsGroupId.TOOLS, empty.copy(toolSwitchesOn = 2, mcpToolCount = 0))
                .endsWith("MCP: not connected")
        )
        assertTrue(
            SettingsCatalog.stateLine(SettingsGroupId.TOOLS, empty.copy(toolSwitchesOn = 3, mcpToolCount = 7))
                .endsWith("MCP: 7 tools")
        )
        assertEquals("nothing stored", SettingsCatalog.stateLine(SettingsGroupId.MEMORY, empty))
        assertEquals("3 notes", SettingsCatalog.stateLine(SettingsGroupId.MEMORY, empty.copy(memoryCount = 3)))
        assertEquals("recording off", SettingsCatalog.stateLine(SettingsGroupId.DIAGNOSTICS, empty))
        assertEquals(
            "recording on",
            SettingsCatalog.stateLine(SettingsGroupId.DIAGNOSTICS, empty.copy(recording = true))
        )
    }

    @Test
    fun resetAsksBeforeItWipesAnything() {
        // r267: the footer is pinned, so Reset is one tap from Save in every state. It has to ask first, and
        // the only call to onResetDefaults() in this screen is the dialog's confirm button.
        val source = screenSource()
        val dialog = source.indexOf("if (showResetConfirm) {")
        assertTrue("the screen should ask before resetting", dialog > 0)
        assertEquals(
            "onResetDefaults() must be called from exactly one place",
            1,
            Regex("onResetDefaults\\(\\)").findAll(source).count()
        )
        assertTrue(
            "the reset call has to be inside the dialog, not the footer",
            source.indexOf("onResetDefaults()") > dialog
        )
        // r274: the footer is gone (the screen saves itself), so the row that resets lives in Diagnostics and
        // repair. What must not change is the shape: a control opens the dialog, and only the dialog resets.
        assertTrue(
            "a row has to open the dialog instead of resetting",
            source.substring(0, dialog).contains("showResetConfirm = true")
        )
        assertTrue(source.contains("Reset every setting?"))
        assertTrue(source.contains("Reset everything"))
    }
}
