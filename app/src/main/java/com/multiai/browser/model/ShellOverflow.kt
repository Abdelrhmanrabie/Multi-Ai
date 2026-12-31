package com.multiai.browser.model

/**
 * r272: the shell's overflow menu, carrying our functions.
 *
 * Their app bar has one `MoreVert` with four items (Reload, Settings, Clear site data, About,
 * `ui/components/AppBar.kt:181-275`, GPL-3.0, commit `521dd10a`). He asked for our functions in that menu rather than deleted, so
 * the same menu carries them, grouped by what they act on. This file is the list, as data, so the bar cannot drift
 * from it and a test can assert that every action the old bars exposed is still reachable.
 *
 * The old chrome drew these in three places: the address bar's icon row (back, forward, desktop, keep light,
 * reload, home, settings), its overflow (hand off, second opinion, quick summary, auto-scroll capture, saved briefs,
 * markdown, copy url, external browser, clear site data, sign out, cooldown, close slot, save capture), and the
 * topic row under it (select, new, delete). Deleting those bars moves every one of them here; nothing is dropped.
 *
 * The order is by use, not by how the code is built: what a browser menu is for first, then the four things this
 * app exists to do, then the pools, then the one status list, then the library, then theirs.
 */
enum class ShellAction {
    RELOAD,
    HARD_RELOAD,
    BACK,
    FORWARD,
    SCROLL_TO_TOP,
    SCROLL_TO_BOTTOM,
    FIND_IN_PAGE,
    LIVE_OUTLINE,
    HOME,
    DESKTOP_VIEW,
    KEEP_LIGHT,
    SPLIT_VIEW,
    QUICK_SEND,
    SUMMARIZE,
    COPY_LAST_REPLY,
    PROMPT_LIBRARY,
    PROMPT_QUEUE,
    SAVE_MARKDOWN,
    BULK_EXPORT,
    CHAT_IMAGE,
    BROADCAST,
    CONTEXT_PROBE,
    EXPORT_HISTORY,
    /** r367: search the captures already saved on this phone, by what they said. */
    TRANSCRIPT_SEARCH,
    HAND_OFF,
    SECOND_OPINION,
    COMPARE,
    SHARE_LINK,
    AUTO_SCROLL_CAPTURE,
    SAVE_MANUAL_CAPTURE,
    TOPIC,
    NEW_TOPIC,
    DELETE_TOPIC,
    /**
     * r390: another account tab.
     */
    ADD_ACCOUNT,
    ACTIVE_SERVICES,
    PROVIDER_STATUS,
    ARENA_LEADERBOARD,
    SESSION_STATS,
    CAPTURE_LOG,
    COOLDOWN,
    BOOKMARK_CHAT,
    BOOKMARKS,
    SAVED_BRIEFS,
    MEMORY,
    COPY_CHAT_URL,
    OPEN_EXTERNAL,
    SETTINGS,
    CLEAR_SITE_DATA,
    SIGN_OUT_GOOGLE,
    CLOSE_SLOT,
    ABOUT
}

/**
 * What a group of menu entries acts on, and the label the menu prints above it.
 *
 * r395: the label is here rather than in the sheet because the order of this enum is the order the menu draws,
 * and a section header that lived beside the drawing code could drift from the grouping the data carries. A
 * header is a small label, not a row: it names what the entries under it act on, and it is not tappable.
 *
 * The old menu drew a hairline above every group and no label at all, which over thirty rows read as one
 * undifferentiated list - his words, with a screenshot of the last entry under the system edge.
 */
enum class ShellGroup(val title: String) {
    /** The page in front of you: navigation and what the app does to this tab's view of it. */
    PAGE("Page"),

    /** The four things this app exists to do with a conversation. */
    CHAT("Chat"),

    /** The topic workspaces: which one is current, and making or removing one. */
    TOPICS("Topics"),

    /** Where things stand: services, provider health, cooldowns. */
    STATE("Status"),

    /** What has been saved: captures, briefs, memory. */
    LIBRARY("Library"),

    /** The app itself: settings, site data, signing out, closing the tab, About. */
    THEIRS("App")
}

/** One labelled group of the menu, in the order the sheet draws it. */
data class MenuSection(val group: ShellGroup, val rows: List<ShellMenuEntry>)

/**
 * One line of the menu. [label] is what is printed; [group] decides the divider above it.
 *
 * [payload] carries the id an entry acts on (a topic id), [checked] marks the current one, [destructive] tints the
 * line, and [enabled] is false for an action the current page state cannot serve yet (nothing on a loading page
 * can be extracted, so those entries grey out instead of disappearing).
 */
data class ShellMenuEntry(
    val action: ShellAction,
    val label: String,
    val group: ShellGroup,
    val iconKey: String,
    val payload: String? = null,
    val checked: Boolean = false,
    val destructive: Boolean = false,
    val enabled: Boolean = true
)

/** One topic as the menu draws it, taken from `TopicWorkspaceUiState` by the screen. */
data class ShellTopicChoice(val topicId: String, val title: String)

/** Everything the menu's labels and its two conditional entries depend on, read from the screen's state. */
data class ShellMenuContext(
    val topics: List<ShellTopicChoice> = emptyList(),
    val activeTopicId: String? = null,
    val isBusy: Boolean = false,
    val isManualCaptureActive: Boolean = false,
    val manualCaptureTurns: Int = 0,
    val manualCaptureLabel: String = "Save captured chat",
    val cooldownLabel: String? = null,
    val canCloseSlot: Boolean = false,
    val slotLabel: String = "",
    /**
     * r355: whether sharing a conversation as a public link is turned on. Off by default, and while it is off the
     * menu entry is not drawn at all - not drawn greyed out, not drawn and then refused: absent.
     */
    val shareEnabled: Boolean = false,
    val appLanguage: com.multiai.browser.data.settings.AppLanguage =
        com.multiai.browser.data.settings.AppLanguage.ENGLISH
)

object ShellOverflow {

    /**
     * r395: the entries as the sheet draws them - labelled sections, in [groupOrder], nothing dropped.
     *
     * The menu used to be one flat list with a hairline above each group; the sheet names the groups, so the
     * grouping is now a value rather than a drawing rule. It lives here, beside the list it groups, for one
     * reason: a section that loses an entry is the failure this round must not ship, and a pure function can be
     * asserted to keep every one of them.
     */
    fun sections(entries: List<ShellMenuEntry>): List<MenuSection> = groupOrder.mapNotNull { group ->
        val rows = entries.filter { it.group == group }
        if (rows.isEmpty()) null else MenuSection(group, rows)
    }

    /** The group order the menu draws. */
    val groupOrder: List<ShellGroup> = listOf(
        ShellGroup.PAGE,
        ShellGroup.CHAT,
        ShellGroup.TOPICS,
        ShellGroup.STATE,
        ShellGroup.LIBRARY,
        ShellGroup.THEIRS
    )

    /**
     * The menu, in the order it is drawn. Every entry calls a function that already exists in the view model or
     * the screen: nothing here is a new capability, which is the point of the round.
     */
    fun entries(context: ShellMenuContext = ShellMenuContext()): List<ShellMenuEntry> {
        fun tr(en: String, ar: String): String =
            if (context.appLanguage == com.multiai.browser.data.settings.AppLanguage.ARABIC) ar else en
        val out = mutableListOf<ShellMenuEntry>()

        // ── the page ─────────────────────────────────────────────────────────
        out += ShellMenuEntry(
            ShellAction.RELOAD,
            if (context.isBusy) tr("Stop loading", "إيقاف التحميل") else tr("Reload", "إعادة تحميل"),
            ShellGroup.PAGE,
            "reload"
        )
        out += ShellMenuEntry(
            ShellAction.HARD_RELOAD,
            tr("Hard reload (bypass cache)", "تحديث قسري (بدون كاش)"),
            ShellGroup.PAGE,
            "hardReload",
            enabled = !context.isBusy
        )
        out += ShellMenuEntry(ShellAction.BACK, tr("Back", "رجوع"), ShellGroup.PAGE, "back")
        out += ShellMenuEntry(ShellAction.FORWARD, tr("Forward", "تقدّم"), ShellGroup.PAGE, "forward")
        out += ShellMenuEntry(ShellAction.SCROLL_TO_TOP, tr("Scroll to top", "أعلى الصفحة"), ShellGroup.PAGE, "up")
        out += ShellMenuEntry(ShellAction.SCROLL_TO_BOTTOM, tr("Scroll to bottom", "أسفل الصفحة"), ShellGroup.PAGE, "down")
        out += ShellMenuEntry(ShellAction.FIND_IN_PAGE, tr("Find in page", "بحث في الصفحة"), ShellGroup.PAGE, "find")
        out += ShellMenuEntry(ShellAction.LIVE_OUTLINE, tr("Chat outline", "فهرس المحادثة"), ShellGroup.PAGE, "outline")
        out += ShellMenuEntry(ShellAction.HOME, tr("Back to provider home", "رئيسية المزود"), ShellGroup.PAGE, "home")
        out += ShellMenuEntry(ShellAction.DESKTOP_VIEW, tr("Desktop site", "وضع سطح المكتب"), ShellGroup.PAGE, "desktop")
        out += ShellMenuEntry(ShellAction.KEEP_LIGHT, tr("Keep this site light", "إبقاء الموقع فاتحاً"), ShellGroup.PAGE, "light")
        out += ShellMenuEntry(ShellAction.SPLIT_VIEW, tr("Split screen", "تقسيم الشاشة"), ShellGroup.PAGE, "split")

        // ── what this app is for ─────────────────────────────────────────────
        out += ShellMenuEntry(
            ShellAction.QUICK_SEND,
            tr("Quick send bar", "شريط الإرسال السريع"),
            ShellGroup.CHAT,
            "quickSend"
        )
        out += ShellMenuEntry(
            ShellAction.PROMPT_LIBRARY,
            tr("Prompt templates", "مكتبة القوالب"),
            ShellGroup.CHAT,
            "prompts"
        )
        out += ShellMenuEntry(
            ShellAction.PROMPT_QUEUE,
            tr("Prompt queue", "طابور الأوامر"),
            ShellGroup.CHAT,
            "queue"
        )
        out += ShellMenuEntry(
            ShellAction.COPY_LAST_REPLY,
            tr("Copy last reply", "نسخ آخر رد"),
            ShellGroup.CHAT,
            "copyReply",
            enabled = !context.isBusy
        )
        out += ShellMenuEntry(
            ShellAction.SUMMARIZE,
            tr("Summarize this chat", "تلخيص المحادثة"),
            ShellGroup.CHAT,
            "summarize",
            enabled = !context.isBusy
        )
        out += ShellMenuEntry(
            ShellAction.SAVE_MARKDOWN,
            tr("Save this chat as Markdown", "حفظ كـ Markdown"),
            ShellGroup.CHAT,
            "save",
            enabled = !context.isBusy
        )
        out += ShellMenuEntry(
            ShellAction.BULK_EXPORT,
            tr("Export every saved chat (.zip)", "تصدير كل المحادثات (.zip)"),
            ShellGroup.CHAT,
            "exportAll",
            enabled = !context.isBusy
        )
        out += ShellMenuEntry(
            ShellAction.CHAT_IMAGE,
            tr("Save this chat as an image", "حفظ كصورة"),
            ShellGroup.CHAT,
            "chatImage",
            enabled = !context.isBusy
        )
        out += ShellMenuEntry(
            ShellAction.BROADCAST,
            tr("Ask every open AI the same question", "اسأل جميع النماذج المفتوحة"),
            ShellGroup.CHAT,
            "broadcast",
            enabled = !context.isBusy
        )
        out += ShellMenuEntry(
            ShellAction.CONTEXT_PROBE,
            tr("What will this page accept?", "قدرات هذه الصفحة"),
            ShellGroup.CHAT,
            "contextProbe",
            enabled = !context.isBusy
        )
        out += ShellMenuEntry(
            ShellAction.HAND_OFF,
            tr("Hand off to another AI", "نقل السياق لنموذج آخر"),
            ShellGroup.CHAT,
            "swap",
            enabled = !context.isBusy
        )
        out += ShellMenuEntry(
            ShellAction.SECOND_OPINION,
            tr("Second opinion", "رأي نموذج ثانٍ"),
            ShellGroup.CHAT,
            "second",
            enabled = !context.isBusy
        )
        out += ShellMenuEntry(
            ShellAction.COMPARE,
            tr("Compare two tabs", "مقارنة نموذجين"),
            ShellGroup.CHAT,
            "compare",
            enabled = !context.isBusy
        )

        // r355: only when the person has turned sharing on. The action does not exist otherwise.
        if (context.shareEnabled) {
            out += ShellMenuEntry(
                ShellAction.SHARE_LINK,
                tr("Share as a public link", "مشاركة كرابط عام"),
                ShellGroup.CHAT,
                "share",
                enabled = !context.isBusy
            )
        }
        out += ShellMenuEntry(
            ShellAction.AUTO_SCROLL_CAPTURE,
            tr("Collect the whole chat", "سحب المحادثة كاملة"),
            ShellGroup.CHAT,
            "collect",
            enabled = !context.isBusy
        )
        if (context.isManualCaptureActive) {
            out += ShellMenuEntry(
                ShellAction.SAVE_MANUAL_CAPTURE,
                "${context.manualCaptureLabel} (${context.manualCaptureTurns} turns)",
                ShellGroup.CHAT,
                "capture"
            )
        }

        // ── the pools ────────────────────────────────────────────────────────
        context.topics.forEach { topic ->
            out += ShellMenuEntry(
                ShellAction.TOPIC,
                topic.title,
                ShellGroup.TOPICS,
                "topic",
                payload = topic.topicId,
                checked = topic.topicId == context.activeTopicId
            )
        }
        out += ShellMenuEntry(ShellAction.NEW_TOPIC, tr("New topic", "موضوع جديد"), ShellGroup.TOPICS, "add")
        // r390: always present and always enabled. It is the one entry a person needs when a provider has logged
        // them out or a second account is the whole point, and neither depends on the page, the capture or a
        // cooldown alert being on screen.
        out += ShellMenuEntry(
            ShellAction.ADD_ACCOUNT,
            tr("Add account tab", "إضافة تاب حساب"),
            ShellGroup.TOPICS,
            "account"
        )
        out += ShellMenuEntry(
            ShellAction.DELETE_TOPIC,
            tr("Delete this topic", "حذف هذا الموضوع"),
            ShellGroup.TOPICS,
            "delete",
            destructive = true,
            enabled = context.topics.size > 1
        )

        // ── the one status list ──────────────────────────────────────────────
        out += ShellMenuEntry(ShellAction.ACTIVE_SERVICES, tr("Active services", "التابات النشطة"), ShellGroup.STATE, "apps")
        out += ShellMenuEntry(ShellAction.PROVIDER_STATUS, tr("Provider status", "حالة المزودين"), ShellGroup.STATE, "status")
        out += ShellMenuEntry(ShellAction.ARENA_LEADERBOARD, tr("Arena leaderboard", "ترتيب النماذج (Arena)"), ShellGroup.STATE, "leaderboard")
        out += ShellMenuEntry(ShellAction.SESSION_STATS, tr("Workspace overview", "لوحة الجلسة والإحصائيات"), ShellGroup.STATE, "stats")
        out += ShellMenuEntry(ShellAction.CAPTURE_LOG, tr("Capture route log", "سجل الالتقاط"), ShellGroup.STATE, "captureLog")
        out += ShellMenuEntry(
            ShellAction.COOLDOWN,
            context.cooldownLabel?.let {
                tr("Clear cooldown ($it)", "إنهاء التبريد ($it)")
            } ?: tr("Mark account cooldown (5h)", "تفعيل تبريد الحساب (5 ساعات)"),
            ShellGroup.STATE,
            "cooldown"
        )

        // ── the library ──────────────────────────────────────────────────────
        out += ShellMenuEntry(
            ShellAction.BOOKMARK_CHAT,
            tr("Bookmark current chat", "حفظ رابط المحادثة"),
            ShellGroup.LIBRARY,
            "bookmarkAdd"
        )
        out += ShellMenuEntry(
            ShellAction.BOOKMARKS,
            tr("Pinned chat links", "الروابط المحفوظة"),
            ShellGroup.LIBRARY,
            "bookmarks"
        )
        out += ShellMenuEntry(
            ShellAction.EXPORT_HISTORY,
            tr("What has left this app?", "سجل التصدير والمشاركة"),
            ShellGroup.LIBRARY,
            "exportHistory"
        )
        out += ShellMenuEntry(ShellAction.TRANSCRIPT_SEARCH, tr("Search saved chats", "بحث في المحادثات المحفوظة"), ShellGroup.LIBRARY, "search")
        out += ShellMenuEntry(ShellAction.SAVED_BRIEFS, tr("Saved briefs & history", "الملخصات وسجل المحادثات"), ShellGroup.LIBRARY, "history")
        out += ShellMenuEntry(ShellAction.MEMORY, tr("Memory", "الذاكرة"), ShellGroup.LIBRARY, "memory")
        out += ShellMenuEntry(ShellAction.COPY_CHAT_URL, tr("Copy chat URL", "نسخ رابط المحادثة"), ShellGroup.LIBRARY, "copy")
        out += ShellMenuEntry(ShellAction.OPEN_EXTERNAL, tr("Open in external browser", "فتح في متصفح خارجي"), ShellGroup.LIBRARY, "external")

        // ── theirs ───────────────────────────────────────────────────────────
        out += ShellMenuEntry(ShellAction.SETTINGS, tr("Settings", "الإعدادات"), ShellGroup.THEIRS, "settings")
        out += ShellMenuEntry(
            ShellAction.CLEAR_SITE_DATA,
            tr("Clear site data for this tab", "مسح بيانات الموقع للتاب"),
            ShellGroup.THEIRS,
            "clear",
            enabled = !context.isBusy
        )
        out += ShellMenuEntry(
            ShellAction.SIGN_OUT_GOOGLE,
            tr("Sign out of Google (all tabs)", "تسجيل الخروج من جوجل (كل التابات)"),
            ShellGroup.THEIRS,
            "signout",
            enabled = !context.isBusy
        )
        if (context.canCloseSlot) {
            out += ShellMenuEntry(
                ShellAction.CLOSE_SLOT,
                tr("Close account slot (${context.slotLabel})", "إغلاق تاب الحساب (${context.slotLabel})"),
                ShellGroup.THEIRS,
                "close",
                destructive = true,
                enabled = !context.isBusy
            )
        }
        out += ShellMenuEntry(ShellAction.ABOUT, tr("About", "حول التطبيق"), ShellGroup.THEIRS, "about")

        return out
    }

    fun entriesIn(entries: List<ShellMenuEntry>, group: ShellGroup): List<ShellMenuEntry> =
        entries.filter { it.group == group }

    /** Every action the menu can draw, for the test that proves none was left behind. */
    val allActions: List<ShellAction> = ShellAction.values().toList()
}
