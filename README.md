# Multi-AI Browser

An Android browser (`com.multiai.browser`) that keeps multiple AI web providers open in isolated tabs, extracts conversations, compresses them into a handoff brief, and injects or compares prompts across models.

## Core capabilities

- **Multi-provider browser (`172` catalog entries):** Open ChatGPT, Claude, Gemini, DeepSeek, Duck.ai, Perplexity, Qwen, Grok, and more in an LRU-managed `WebViewPool` with per-slot isolation (`AccountProfiles` / `SessionIsolationManager`).
- **Capture -> Compress -> Hand off -> Inject:** Streamed & manual scroll capture (`GeminiTranscriptStream`, `ManualCaptureAssembler`), budget-controlled compression (`CompressionService`), and verified prompt/attachment injection (`HandoffInjector`, `ComposerSubmit`).
- **Parallel Compare, Arena Voting, Leaderboard & 3rd-AI Judge:** Send one prompt simultaneously (and follow-up in-thread) to two models (`CompareDialog`), inspect latency, word/code-block metrics & vocabulary overlap (`CompareMetrics`), vote head-to-head for an Elo leaderboard (`ArenaStatsStore`, `ArenaLeaderboardDialog`), revisit past comparisons (`CompareHistoryStore`), export Markdown/HTML, or ask a 3rd model to judge.
- **Targeted Quick Send, Personas & Prompt Queue:** Use a floating Quick Send bar (`QuickSendBar`) with selectable target tabs and one-tap **System Personas** (`SystemPersonas`) to dispatch to active tab, Compare, or selected tabs; or run a sequential prompt queue (`PromptQueueDialog`).
- **Broadcast & Second Opinion:** Ask selected/open AI tabs the same question, view rich formatted replies, Copy All, or export directly to **HTML / JSON / Markdown** (`BroadcastResultsDialog`).
- **Prompt Library Manager (`{{variable}}`):** Create, edit, pin, delete, filter by category, and fill dynamic variables (`PromptLibraryDialog`, `PromptTemplates`).
- **Rich Markdown Reader & Multi-Format Export:** Renders headings, bold/italic/inline code, blockquotes, math blocks, bordered scrollable tables, and fenced code blocks with 1-tap copy (`MarkdownParser`, `MarkdownMessageView`), alongside Live Page Outline (`LiveOutlineDialog`), Copy All, TTS read-aloud, search, PDF, PNG, HTML, and JSON export (`MultiFormatExporter`).
- **RAM & Session Control + Bilingual RTL:** Inspect per-tab RAM vs parked status and free background WebView memory on demand (`ActiveServicesDialog`), switch Arabic / English UI & RTL (`AppLanguage`), manage light-mode site exceptions individually, and jump straight to finished tabs from notifications (`ReplyNotifier`).
- **Browser Utilities:** Find in page, scroll to top/bottom, copy last reply, per-site light mode override, desktop viewport mode, HAR 1.2 diagnostics, and a Capture Route Log viewer (`CaptureLedgerDialog`).

## Build & Test

Requirements: JDK 17, Gradle 8.10.2, and Android SDK Platform 35.

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
./gradlew assembleRelease
```

Release signing uses `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` environment variables or `app/keystore/signing.properties`. Without them `assembleRelease` produces an unsigned APK.
