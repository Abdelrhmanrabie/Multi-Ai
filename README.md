# Multi-AI Browser

An Android browser (`com.multiai.browser`) that keeps multiple AI web providers open in isolated tabs, extracts conversations, compresses them into a handoff brief, and injects or compares prompts across models.

## Core capabilities

- **Multi-provider browser (`172` catalog entries):** Open ChatGPT, Claude, Gemini, DeepSeek, Duck.ai, Perplexity, Qwen, Grok, and more in an LRU-managed `WebViewPool` with per-slot isolation (`AccountProfiles` / `SessionIsolationManager`).
- **Capture -> Compress -> Hand off -> Inject:** Streamed & manual scroll capture (`GeminiTranscriptStream`, `ManualCaptureAssembler`), budget-controlled compression (`CompressionService`), and verified prompt/attachment injection (`HandoffInjector`, `ComposerSubmit`).
- **Parallel Compare, Metrics, History & 3rd-AI Judge:** Send one prompt simultaneously to two models (`CompareDialog`), inspect latency, word/code-block metrics & vocabulary overlap (`CompareMetrics`), revisit past comparisons (`CompareHistoryStore`), copy or read aloud (`TextToSpeech`), jump straight to either tab, export Markdown, or send both answers to a 3rd model to judge and synthesize.
- **Quick Send Bar & Sequential Prompt Queue:** Type once in a floating Quick Send bar (`QuickSendBar`) to dispatch to the active tab, Compare, or Broadcast to all open tabs; or queue multiple sequential prompts on the active tab (`PromptQueueDialog`) that automatically wait for each reply before sending the next.
- **Broadcast & Second Opinion:** Ask every open AI tab the same question and inspect all replies in-app with formatted code blocks (`BroadcastResultsDialog`, `MarkdownMessageView`), or send the last Q&A exchange to another tab for a second opinion (`SecondOpinion`).
- **Prompt Templates (`{{variable}}`):** Quick prompt library accessible from the overflow menu, Quick Send bar, and Compare dialog (`PromptLibraryDialog`, `PromptTemplates`).
- **In-App Transcript Reader, Live Page Outline & Multi-Format Export:** Browse saved conversations with code-block copy (`MarkdownMessageView`), clickable outline jump pills, live WebView question outline jump (`LiveOutlineDialog`), copy, read-aloud, full-text search, PDF, multi-page image, **HTML**, and **JSON** export (`MultiFormatExporter`).
- **Bilingual UI (English / العربية + RTL) & Smart Notifications:** Switch interface language & RTL layout in Settings (`AppLanguage`), manage kept-light hosts individually, and tap finished-reply notifications (`ReplyNotifier`) to jump straight to that tab.
- **Browser Utilities:** Find in page, scroll to top/bottom, copy last reply, per-site light mode override, desktop viewport mode, HAR 1.2 diagnostics, and a Capture Route Log viewer (`CaptureLedgerDialog`).

## Build & Test

Requirements: JDK 17, Gradle 8.10.2, and Android SDK Platform 35.

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
./gradlew assembleRelease
```

Release signing uses `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` environment variables or `app/keystore/signing.properties`. Without them `assembleRelease` produces an unsigned APK.
