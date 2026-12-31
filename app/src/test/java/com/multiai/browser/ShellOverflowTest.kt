package com.multiai.browser

import com.multiai.browser.model.ShellAction
import com.multiai.browser.model.ShellGroup
import com.multiai.browser.model.ShellMenuContext
import com.multiai.browser.model.ShellOverflow
import com.multiai.browser.model.ShellTopicChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r272: the shell's overflow menu.
 *
 * The round's rule is that nothing the old chrome could do may be lost when the address bar, the topic row and
 * the tab strip are deleted, and the menu is the proof. Two things make that checkable without a screen:
 *
 *  * the menu is data, so "every action has a line" and "every line names an action" are assertions;
 *  * each line names the function it calls, and that function has to exist in the view model (or, for the four
 *    dialogs the screen owns, in the screen). This test reads those sources and looks for the declaration, the
 *    same way the profile coverage test reads ids out of `AiTab.kt`: it is a JVM test and there is no way to call
 *    an Android view model from one.
 *
 * If a line is ever added for something nobody implemented, the last test fails. If something the old bars could
 * do is ever dropped, the second test fails.
 */
class ShellOverflowTest {

    private val viewModelFile = repoFile("src/main/java/com/multiai/browser/ui/BrowserViewModel.kt")
    private val screenFile = repoFile("src/main/java/com/multiai/browser/ui/BrowserScreen.kt")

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

    /**
     * The function each line calls. The screen's `when` is exhaustive over the enum, so this map is the wiring;
     * a line whose action is missing here fails [everyActionIsWiredToSomething].
     */
    private val actionFunctions: Map<ShellAction, String> = mapOf(
        ShellAction.RELOAD to "reloadOrStopActiveTab",
        ShellAction.HARD_RELOAD to "reloadBypassCacheActiveTab",
        ShellAction.BACK to "goBackInActiveTab",
        ShellAction.FORWARD to "goForwardInActiveTab",
        ShellAction.SCROLL_TO_TOP to "scrollActiveTabToTop",
        ShellAction.SCROLL_TO_BOTTOM to "scrollActiveTabToBottom",
        ShellAction.FIND_IN_PAGE to "openFindInPage",
        ShellAction.LIVE_OUTLINE to "openLiveOutlineDialog",
        ShellAction.HOME to "resetActiveTabToProviderHome",
        ShellAction.DESKTOP_VIEW to "toggleDesktopModeActiveTab",
        ShellAction.KEEP_LIGHT to "toggleActiveSiteKeptLight",
        ShellAction.SPLIT_VIEW to "toggleSplitView",
        ShellAction.QUICK_SEND to "toggleQuickSendBar",
        ShellAction.PROMPT_LIBRARY to "PromptLibraryDialog",
        ShellAction.PROMPT_QUEUE to "openPromptQueueDialog",
        ShellAction.COPY_LAST_REPLY to "copyLastReplyActiveTab",
        ShellAction.SUMMARIZE to "summarizeChatOnlyActiveTab",
        ShellAction.SAVE_MARKDOWN to "downloadActiveTabAsMarkdown",
        ShellAction.BULK_EXPORT to "exportAllTranscripts",
        ShellAction.CHAT_IMAGE to "saveActiveChatAsImage",
        ShellAction.BROADCAST to "broadcastLastQuestion",
        ShellAction.CONTEXT_PROBE to "probeActiveTabContext",
        ShellAction.EXPORT_HISTORY to "writeExportHistory",
        ShellAction.TRANSCRIPT_SEARCH to "TranscriptSearchDialog",
        ShellAction.HAND_OFF to "extractAndTransferActiveTab",
        ShellAction.SECOND_OPINION to "openSecondOpinionDialog",
        ShellAction.COMPARE to "openCompareDialog",
        ShellAction.SHARE_LINK to "openShareDialog",
        ShellAction.AUTO_SCROLL_CAPTURE to "startAutoScrollCapture",
        ShellAction.SAVE_MANUAL_CAPTURE to "saveManualCapture",
        ShellAction.TOPIC to "selectTopic",
        ShellAction.NEW_TOPIC to "openNewTopicDialog",
        ShellAction.DELETE_TOPIC to "deleteTopic",
        ShellAction.ADD_ACCOUNT to "openAddAccountDialog",
        ShellAction.PROVIDER_STATUS to "ProviderStatusDialog",
        ShellAction.ARENA_LEADERBOARD to "openArenaLeaderboard",
        ShellAction.SESSION_STATS to "openSessionDashboard",
        ShellAction.SAVED_BRIEFS to "openSavedBriefsArchive",
        ShellAction.BOOKMARK_CHAT to "bookmarkActiveChat",
        ShellAction.BOOKMARKS to "openBookmarksDialog",
        ShellAction.MEMORY to "MemoryDialog",
        ShellAction.COPY_CHAT_URL to "copyActiveChatUrl",
        ShellAction.OPEN_EXTERNAL to "openActiveChatInExternalBrowser",
        ShellAction.SETTINGS to "toggleSettings",
        ShellAction.CLEAR_SITE_DATA to "clearActiveTabSiteData",
        ShellAction.SIGN_OUT_GOOGLE to "requestSignOutOfGoogle",
        ShellAction.CLOSE_SLOT to "closeActiveAccountSlot",
        ShellAction.ACTIVE_SERVICES to "ActiveServicesDialog",
        ShellAction.CAPTURE_LOG to "CaptureLedgerDialog",
        ShellAction.COOLDOWN to "markActiveTabCooldownFiveHours",
        ShellAction.ABOUT to "AboutDialog"
    )

    /** The four surfaces the screen owns rather than the view model. */
    private val screenOwned = setOf(
        ShellAction.PROVIDER_STATUS,
        ShellAction.CAPTURE_LOG,
        ShellAction.PROMPT_LIBRARY,
        ShellAction.MEMORY,
        ShellAction.ACTIVE_SERVICES,
        ShellAction.ABOUT,
        // r367: the search surface reads the files the app wrote, so the screen owns it like the other four.
        ShellAction.TRANSCRIPT_SEARCH
    )

    /** Everything the old address bar, its overflow and the topic row could do, by the action that now holds it. */
    private val inherited: List<ShellAction> = listOf(
        // the address bar's icon row
        ShellAction.RELOAD, ShellAction.BACK, ShellAction.FORWARD, ShellAction.DESKTOP_VIEW,
        ShellAction.KEEP_LIGHT, ShellAction.HOME, ShellAction.SETTINGS,
        // its overflow
        ShellAction.HAND_OFF, ShellAction.SECOND_OPINION, ShellAction.SUMMARIZE,
        ShellAction.AUTO_SCROLL_CAPTURE, ShellAction.SAVED_BRIEFS, ShellAction.SAVE_MARKDOWN,
        ShellAction.COPY_CHAT_URL, ShellAction.OPEN_EXTERNAL, ShellAction.CLEAR_SITE_DATA,
        ShellAction.SIGN_OUT_GOOGLE, ShellAction.COOLDOWN, ShellAction.CLOSE_SLOT,
        // the topic row
        ShellAction.TOPIC, ShellAction.NEW_TOPIC, ShellAction.DELETE_TOPIC,
        // r390: the account bar's "+ Add Account Tab". It is the control that was lost when the shell was rewritten
        // around the app bar, and it is in this list so losing it again fails a test rather than a conversation.
        ShellAction.ADD_ACCOUNT
    )

    private val everything = ShellMenuContext(
        topics = listOf(ShellTopicChoice("topic-a", "First topic"), ShellTopicChoice("topic-b", "Second topic")),
        activeTopicId = "topic-a",
        isBusy = false,
        isManualCaptureActive = true,
        manualCaptureTurns = 7,
        manualCaptureLabel = "Save captured chat",
        cooldownLabel = "18m",
        canCloseSlot = true,
        slotLabel = "Claude #2",
        // r355: the menu draws every line only when sharing is on; with it off the share line must be absent,
        // which is asserted by its own test below.
        shareEnabled = true
    )

    @Test
    fun theShareLineIsAbsentWhenSharingIsOffRatherThanDrawnAndRefused() {
        val off = everything.copy(shareEnabled = false)
        val drawn = ShellOverflow.entries(off).map { it.action }
        assertFalse("the share line must not be drawn with sharing off", ShellAction.SHARE_LINK in drawn)
        assertTrue(
            "and it is drawn when the person turns sharing on",
            ShellAction.SHARE_LINK in ShellOverflow.entries(everything).map { it.action }
        )
    }

    /**
     * r390: the regression he found. Adding an account tab had no line anywhere after the shell rewrite, and the
     * only route left was an alert that had to be on screen already. This pins the three properties that make it
     * reachable: the line exists, it is never disabled, and it is drawn whatever the page is doing.
     */
    @Test
    fun theAddAccountLineIsAlwaysDrawnAndAlwaysEnabled() {
        val states = listOf(
            "quiet" to ShellMenuContext(),
            "busy" to everything.copy(isBusy = true),
            "capturing" to everything.copy(isManualCaptureActive = true),
            "sharing off" to everything.copy(shareEnabled = false),
            "one topic" to everything.copy(topics = listOf(ShellTopicChoice("topic-a", "Only topic")))
        )
        for ((name, context) in states) {
            val line = ShellOverflow.entries(context).firstOrNull { it.action == ShellAction.ADD_ACCOUNT }
            assertNotNull("the add-account line is missing in the $name state", line)
            assertTrue("the add-account line is disabled in the $name state", line!!.enabled)
            assertTrue("the add-account line has no label in the $name state", line.label.isNotBlank())
        }
    }

    @Test
    fun everyActionHasExactlyOneLine() {
        val drawn = ShellOverflow.entries(everything).map { it.action }
        // The topic lines are the one repetition the menu allows: one line per pool, each carrying its own id.
        val repeated = drawn.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        assertEquals("only the topic lines may repeat", setOf(ShellAction.TOPIC), repeated)
        assertEquals(
            "the menu and the enum are the same set",
            ShellAction.values().toSet(),
            drawn.toSet()
        )
    }

    @Test
    fun nothingTheOldChromeCouldDoWasLost() {
        val drawn = ShellOverflow.entries(everything).map { it.action }.toSet()
        for (action in inherited) {
            assertTrue("$action was in the old chrome and is not in the menu", action in drawn)
        }
    }

    @Test
    fun everyLineIsReadable() {
        for (entry in ShellOverflow.entries(everything)) {
            assertTrue("${entry.action} has no label", entry.label.isNotBlank())
            assertTrue("${entry.action} has no icon key", entry.iconKey.isNotBlank())
        }
    }

    @Test
    fun everyActionIsWiredToSomething() {
        val viewModelSource = viewModelFile.readText()
        val screenSource = screenFile.readText()
        for (action in ShellAction.values()) {
            val target = actionFunctions[action]
            assertNotNull("$action has no function recorded in this test", target)
            val source = if (action in screenOwned) screenSource else viewModelSource
            val found = Regex("(fun|\\nfun) ${Regex.escape(target!!)}\\(").containsMatchIn(source) ||
                Regex("${Regex.escape(target)}\\(\\s*\\n?\\s*(rows|memories|onDismiss)").containsMatchIn(source)
            assertTrue("$action points at $target, which is not in the source", found)
        }
    }

    @Test
    fun theConditionalLinesFollowTheState() {
        val quiet = ShellOverflow.entries(ShellMenuContext())
        assertFalse(
            "a save-capture line with nothing captured",
            quiet.any { it.action == ShellAction.SAVE_MANUAL_CAPTURE }
        )
        assertFalse(
            "a close-slot line with one slot open",
            quiet.any { it.action == ShellAction.CLOSE_SLOT }
        )

        val busy = ShellOverflow.entries(ShellMenuContext(isBusy = true))
        assertEquals(
            "a reload line that does not offer to stop a loading page",
            "Stop loading",
            busy.first { it.action == ShellAction.RELOAD }.label
        )
        assertFalse(
            "extraction offered while the page is still loading",
            busy.first { it.action == ShellAction.SUMMARIZE }.enabled
        )
    }

    @Test
    fun theCooldownLineSaysWhatItWillDo() {
        val clearable = ShellOverflow.entries(ShellMenuContext(cooldownLabel = "18m"))
        assertTrue(
            clearable.first { it.action == ShellAction.COOLDOWN }.label.contains("Clear cooldown")
        )
        val restable = ShellOverflow.entries(ShellMenuContext(cooldownLabel = null))
        assertTrue(
            restable.first { it.action == ShellAction.COOLDOWN }.label.contains("Mark account cooldown")
        )
    }

    @Test
    fun theTopicLinesCarryTheirIdAndMarkTheCurrentOne() {
        val topics = ShellOverflow.entries(everything).filter { it.action == ShellAction.TOPIC }
        assertEquals("one line per topic", 2, topics.size)
        assertEquals(listOf("topic-a", "topic-b"), topics.map { it.payload })
        assertEquals("exactly one topic is marked current", 1, topics.count { it.checked })
        assertTrue("the marked one is the active one", topics.first { it.checked }.payload == "topic-a")
    }

    @Test
    fun theGroupsAreDrawnInOneOrder() {
        val groups = ShellOverflow.entries(everything).map { it.group }
        assertEquals("the first line is not the first group", ShellGroup.PAGE, groups.first())
        assertEquals("the last line is not the last group", ShellGroup.THEIRS, groups.last())
        val order = ShellOverflow.groupOrder
        val indexes = groups.map { order.indexOf(it) }
        assertEquals(
            "a group appears after one that should come later",
            indexes.sorted(),
            indexes
        )
        assertEquals(
            "a group the order does not list",
            emptySet<ShellGroup>(),
            groups.filter { it !in order }.toSet()
        )
    }

    // ── r395: the menu is a sheet with labelled sections ────────────────────────────────────────────

    /**
     * The sheet draws sections; this is the rule that builds them. The failure it guards is the one this round
     * must not ship: a row that the flat list carried and the grouped list dropped.
     */
    @Test
    fun theSectionsHoldEveryEntryExactlyOnce() {
        val entries = ShellOverflow.entries(everything)
        val sections = ShellOverflow.sections(entries)
        val flattened = sections.flatMap { it.rows }
        assertEquals("no entry may be lost or duplicated by the grouping", entries.size, flattened.size)
        assertEquals(
            "and every action is still there, in the order the menu had",
            entries.map { it.action },
            flattened.map { it.action }
        )
    }

    @Test
    fun theSectionsFollowTheGroupOrderAndAreNeverEmpty() {
        val entries = ShellOverflow.entries(everything)
        val sections = ShellOverflow.sections(entries)
        assertEquals(
            "the sheet draws the groups in the order the enum defines",
            sections.map { it.group },
            ShellOverflow.groupOrder.filter { group -> entries.any { it.group == group } }
        )
        assertTrue("an empty section would be a header over nothing", sections.none { it.rows.isEmpty() })
    }

    @Test
    fun everySectionHasALabelOfItsOwn() {
        val titles = ShellGroup.entries.map { it.title }
        assertEquals("a label per group", ShellGroup.entries.size, titles.size)
        assertEquals("no two groups share a label", titles.size, titles.toSet().size)
        assertTrue("a label is a word, not a placeholder", titles.all { it.isNotBlank() })
    }
}
