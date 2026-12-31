# Multi-AI Browser

An Android browser (`com.multiai.browser`) that keeps multiple AI web providers open in isolated tabs, extracts conversations, compresses them into a handoff brief, and injects or compares prompts across models.

## Core capabilities

- **Multi-provider browser (`172` catalog entries):** Open ChatGPT, Claude, Gemini, DeepSeek, Duck.ai, Perplexity, Qwen, Grok, and more in an LRU-managed `WebViewPool` with per-slot isolation (`AccountProfiles` / `SessionIsolationManager`).
- **Capture -> Compress -> Hand off -> Inject:** Streamed & manual scroll capture (`GeminiTranscriptStream`, `ManualCaptureAssembler`), budget-controlled compression (`CompressionService`), and verified prompt/attachment injection (`HandoffInjector`, `ComposerSubmit`).
- **Parallel Compare & 3rd-AI Judge:** Send one prompt simultaneously to two models (`CompareDialog`), inspect latency and length, copy or read aloud (`TextToSpeech`), jump straight to either tab, export Markdown, or send both answers to a 3rd model to judge and synthesize.
- **Broadcast & Second Opinion:** Ask every open AI tab the same question and inspect all replies in-app (`BroadcastResultsDialog`), or send the last Q&A exchange to another tab for a second opinion (`SecondOpinion`).
- **Prompt Templates (`{{variable}}`):** Quick prompt library accessible from the overflow menu and Compare dialog (`PromptLibraryDialog`, `PromptTemplates`).
- **In-App Transcript Reader & Outline:** Browse saved conversations turn-by-turn with clickable question outline jump pills, copy, read-aloud, full-text search (`TranscriptSearchDialog`), PDF, and multi-page image export (`TranscriptImageRenderer`).
- **Browser Utilities:** Find in page, scroll to top/bottom, copy last reply, per-site light mode override, desktop viewport mode, HAR 1.2 diagnostics, and a Capture Route Log viewer (`CaptureLedgerDialog`).

## Build & Test

Requirements: JDK 17, Gradle 8.10.2, and Android SDK Platform 35.

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
./gradlew assembleRelease
```

Release signing uses `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` environment variables or `app/keystore/signing.properties`. Without them `assembleRelease` produces an unsigned APK.
