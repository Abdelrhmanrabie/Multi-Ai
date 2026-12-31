# Multi-AI Browser

An Android browser (`com.multiai.browser`) that keeps multiple AI web providers open in isolated tabs, extracts conversations, compresses them into a handoff brief, and injects or compares prompts across models.

## Core capabilities

- **Multi-provider browser (`172` catalog entries):** Open ChatGPT, Claude, Gemini, DeepSeek, Duck.ai, Perplexity, Qwen, Grok, and more in an LRU-managed `WebViewPool` with per-slot isolation (`AccountProfiles` / `SessionIsolationManager`).
- **Capture -> Compress -> Hand off -> Inject:** Streamed & manual scroll capture (`GeminiTranscriptStream`, `ManualCaptureAssembler`), budget-controlled compression (`CompressionService`), and verified prompt/attachment injection (`HandoffInjector`, `ComposerSubmit`).
- **Split-Screen Live Dual WebView (`Split View`):** Run and interact with two AI websites side-by-side (or stacked on narrow phones) with instant Swap & Close (`PersistentWebViewHost`, `WebViewPool`).
- **Voice Dictation (`Speech-to-Text`) & Custom Persona Editor:** Dictate prompts directly into `QuickSendBar` or `CompareDialog` (`VoiceInputButton`), and switch or customize `SystemPersonas` in `PersonaPickerDialog`.
- **Parallel Compare, Arena Voting, Leaderboard & 3rd-AI Judge:** Send one prompt simultaneously (and follow-up in-thread) to two models (`CompareDialog`), inspect latency, word/code-block metrics & vocabulary overlap (`CompareMetrics`), vote head-to-head for an Elo leaderboard (`ArenaStatsStore`, `ArenaLeaderboardDialog`), revisit past comparisons (`CompareHistoryStore`), export Markdown/HTML, or ask a 3rd model to judge.
- **Targeted Quick Send & Reorderable Prompt Queue:** Use a floating Quick Send bar (`QuickSendBar`) with selectable target tabs to dispatch to active tab, Compare, or selected tabs; or build/reorder sequential prompt queues from saved templates (`PromptQueueDialog`).
- **Broadcast Metrics & Retry:** Ask selected/open AI tabs the same question, inspect per-provider latency, word count, Fastest winner, retry failed tabs, Copy All, or export directly to **HTML / JSON / Markdown** (`BroadcastResultsDialog`).
- **Prompt Library Manager (`{{variable}}`) & JSON Pack Sync:** Create, edit, pin, delete, filter by category, fill dynamic variables, and export/import full JSON prompt packs (`PromptLibraryDialog`, `PromptPackCodec`).
- **Pinned Chat URL Bookmarks:** Bookmark any active AI conversation thread URL and reopen it cleanly (`ConversationBookmarkStore`, `BookmarksDialog`).
- **Cozy Reader Typography, Rich Markdown & Multi-Format Export:** Adjust reader font scale (`A-`/`A+`), toggle `Auto / Sepia / High Contrast` card themes, filter `All / Questions / Code`, render tables/quotes/math/code (`MarkdownParser`, `MarkdownMessageView`), jump via Live Page Outline (`LiveOutlineDialog`), TTS read-aloud, search, PDF, PNG, HTML, and JSON export (`MultiFormatExporter`).
- **RAM Control, Material You & Full Bilingual RTL (`العربية` / English):** Inspect per-tab RAM vs parked status and free background WebView memory on demand (`ActiveServicesDialog`), toggle Dynamic Colors, switch Arabic / English UI & RTL (`AppLanguage`, `values-ar/strings.xml`), manage light-mode site exceptions individually, and jump straight to finished tabs from notifications (`ReplyNotifier`).
- **Browser Utilities:** Find in page, scroll to top/bottom, copy last reply, per-site light mode override, desktop viewport mode, HAR 1.2 diagnostics, and a Capture Route Log viewer (`CaptureLedgerDialog`).

## Build & Test

Requirements: JDK 17, Gradle 8.10.2, and Android SDK Platform 35.

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
./gradlew assembleRelease
```

Release signing uses `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` environment variables or `app/keystore/signing.properties`. Without them `assembleRelease` produces an unsigned APK.
