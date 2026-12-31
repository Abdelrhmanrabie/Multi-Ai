# Multi-AI Browser

An Android browser (`com.multiai.browser`) that keeps multiple AI web providers open in isolated tabs, extracts conversations, compresses them into a handoff brief, and injects or compares prompts across models.

## Core capabilities

- **Multi-provider browser (`172` catalog entries):** Open ChatGPT, Claude, Gemini, DeepSeek, Duck.ai, Perplexity, Qwen, Grok, and more in an LRU-managed `WebViewPool` with per-slot isolation (`AccountProfiles` / `SessionIsolationManager`).
- **Capture -> Compress -> Hand off -> Inject:** Streamed & manual scroll capture (`GeminiTranscriptStream`, `ManualCaptureAssembler`), budget-controlled compression (`CompressionService`), and verified prompt/attachment injection (`HandoffInjector`, `ComposerSubmit`).
- **Android System Integrations (`Process Text`, `Share Sheet`, `App Shortcuts`):** Highlight text anywhere on Android and tap **Ask Multi-AI**, share URLs/text directly into `QuickSendBar`, or long-press the launcher icon for direct shortcuts to Quick Send, Compare, Prompt Queue, and Bookmarks (`MainActivity`, `shortcuts.xml`).
- **Privacy & Security Suite (`Biometric / PIN Lock`, `FLAG_SECURE`, `URL Privacy Cleaner`, `Tracker Counter`):** Optional fingerprint/PIN lock screen on resume, `FLAG_SECURE` Recents/screenshot blocking, automatic UTM/fbclid/gclid stripping (`UrlPrivacyCleaner`), and blocked tracker counts (`SessionDashboardDialog`).
- **One-Tap AppBar Actions & Unified Material 3 Settings UI:** Direct Quick Send & Compare icons right in the top bar (`AiHubStyleAppBar`), unified flat Material 3 `SettingsCard` layout across all Settings groups, and full **Workspace JSON Backup/Restore** (`WorkspaceDataBackupCodec`) for Bookmarks, Prompts, Compare History, Arena Votes, Queue, Personas, and UI preferences.
- **Blind Arena Mode & Side-by-Side Broadcast Cards:** Toggle `Blind Arena` in `CompareDialog` to hide model identities (`Model A` vs `Model B`) until you vote, and switch `BroadcastResultsDialog` between vertical list and horizontal side-by-side cards.
- **Split-Screen Live Dual WebView (`Split View`) & Direct Tab Split:** Run and interact with two AI websites side-by-side (or stacked on narrow phones) with instant Swap & Close (`PersistentWebViewHost`, `WebViewPool`), or open any tab into split view straight from `ActiveServicesDialog`.
- **Voice Dictation (`Speech-to-Text`) & Custom Persona Editor:** Dictate prompts directly into `QuickSendBar` or `CompareDialog` (`VoiceInputButton`), and switch or customize `SystemPersonas` in `PersonaPickerDialog`.
- **Parallel Compare, Unique-Term Diff, Arena Voting & Leaderboard:** Send one prompt simultaneously (and follow-up in-thread) to two models (`CompareDialog`), inspect latency, word/code-block metrics, vocabulary overlap & per-model distinct keywords (`CompareMetrics`), vote head-to-head for an Elo leaderboard with score bars & report copy (`ArenaStatsStore`, `ArenaLeaderboardDialog`), revisit past comparisons (`CompareHistoryStore`), export Markdown/HTML/JSON, or ask a 3rd model to judge.
- **Targeted Quick Send & Persistent Reorderable Prompt Queue:** Use a floating Quick Send bar (`QuickSendBar`) with selectable target tabs or continue directly from a Broadcast reply (`To Quick Send`); build/reorder persistent prompt queues (`PromptQueueStore`, `PromptQueueDialog`).
- **Broadcast Metrics & Retry:** Ask selected/open AI tabs the same question, inspect per-provider latency, word count, Fastest winner, continue in Quick Send, retry failed tabs, Copy All, or export directly to **HTML / JSON / Markdown** (`BroadcastResultsDialog`).
- **Prompt Library Manager (`{{variable}}`) & JSON Pack Sync:** Create, edit, pin, delete, filter by category, fill dynamic variables, and export/import full JSON prompt packs (`PromptLibraryDialog`, `PromptPackCodec`).
- **Pinned Chat URL Bookmarks & Arabic Search Normalization:** Bookmark any active AI conversation thread URL (`ConversationBookmarkStore`, `BookmarksDialog`), and search Arabic saved briefs regardless of Hamza, Teh Marbuta, or Tashkeel (`ArabicTextNormalizer`).
- **Cozy Reader Typography, Code Extractor, Rich Markdown & Multi-Format Export:** Adjust reader font scale (`A-`/`A+`), toggle `Auto / Sepia / High Contrast` card themes, filter `All / Questions / Code`, copy all code snippets in one tap, render tables/quotes/math/code (`MarkdownParser`, `MarkdownMessageView`), jump via Live Page Outline (`LiveOutlineDialog`), TTS read-aloud, search, PDF, PNG, HTML, and JSON export (`MultiFormatExporter`).
- **Workspace Overview, RAM Control, Hard Reload & Full Bilingual RTL (`العربية` / English):** View offline workspace stats & quick shortcuts (`SessionDashboardDialog`), hard reload bypassing cache (`WebViewPool.reloadBypassCache`), free background WebView RAM, toggle Dynamic Colors, and use a localized Arabic/English overflow menu & RTL layout (`AppLanguage`, `ShellOverflow`, `values-ar/strings.xml`).
- **Browser Utilities:** Find in page, scroll to top/bottom, copy last reply, per-site light mode override, desktop viewport mode, HAR 1.2 diagnostics, and a Capture Route Log viewer (`CaptureLedgerDialog`).

## Build & Test

Requirements: JDK 17, Gradle 8.10.2, and Android SDK Platform 35.

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
./gradlew assembleRelease
```

Release signing uses `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` environment variables or `app/keystore/signing.properties`. Without them `assembleRelease` produces an unsigned APK.
