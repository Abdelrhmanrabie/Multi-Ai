# Sections map — responsibility split, strongest OSS comparisons, adopted fixes

The app is split here by **responsibility**, not by file count. Each section names the files that own it,
the five strongest comparable open-source projects (star counts as of 2027-01-02), what those projects do
better, and what we have already adopted or still owe.

Star counts come from `github.com` / `img.shields.io`; no code is copied, only patterns and fixes are
re-implemented in this codebase's style. Rounds follow the `rNNN` sequence in `NOTES.md`.

---

## 1. Browser shell, tab pool and session isolation

**Owns:** tab lifecycle, WebView pooling, dual split view, per-slot session isolation, cache/RAM controls,
back/forward, deep links and shell navigation.

**Key files:** `MainActivity.kt`, `ui/BrowserScreen.kt`, `ui/BrowserViewModel.kt`,
`webview/WebViewPool.kt`, `webview/SessionIsolationManager.kt`, `webview/AccountProfiles.kt`,
`webview/SiteDataCleaner.kt`, `webview/DesktopViewport.kt`, `webview/UserAgentSanitizer.kt`.

**Top 5 comparable OSS**

| Project | Stars | What it does better |
| --- | --- | --- |
| [`brave/brave-browser`](https://github.com/brave/brave-browser) | 25k | Tab state restore, strict per-site storage clearing, shields-style per-site policy. |
| [`uazo/cromite`](https://github.com/uazo/cromite) | 8.7k | Privacy-focused tab lifecycle, deterministic tab discard policy, ad/tracker blocking at the engine boundary. |
| [`fork-maintainers/iceraven-browser`](https://github.com/fork-maintainers/iceraven-browser) | 6.7k | Add-on friendly tab management, session restore and lightweight mobile shell. |
| [`duckduckgo/Android`](https://github.com/duckduckgo/Android) | 5k | Clear-data-on-exit flows, tracker dashboard and fire-button semantics. |
| [`mozilla-mobile/firefox-android`](https://github.com/mozilla-mobile/firefox-android) | 1.8k | Collections, tab groups and per-container isolation UX. |

**Gaps / adopted ideas:** LRU eviction protects busy/tab-summarizing tabs (already enforced in `WebViewPool`);
`SessionIsolationManager` documents the Android single-`CookieManager` boundary instead of claiming true
containers. Next candidates: per-site clear-data action, explicit session-restore snapshot validation,
tab-group/collection view. **Adopted so far:** r412 broadcast fan-out respects busy-tab protection;
r411 workspace queue restore and keyguard relock fix.

---

## 2. Provider catalog and provider management

**Owns:** the 172-entry provider catalog, catalog schema/loader, filtering, provider drawer, custom
providers/API profiles, model discovery and provider cooldowns.

**Key files:** `data/catalog/ProviderCatalog.kt`, `ProviderCatalogLoader.kt`,
`ProviderCatalogRepository.kt`, `ProviderCatalogue.kt`, `ProviderDrawer.kt`, `ProviderFilter.kt`,
`ProviderManagement.kt`, `ProviderSessionRestore.kt`, `scraper/RemoteCatalogue.kt`,
`scraper/ModelDiscovery.kt`, `data/settings/ProviderPreferences.kt`, `ProviderCooldowns.kt`.

**Top 5 comparable OSS**

| Project | Stars | What it does better |
| --- | --- | --- |
| [`open-webui/open-webui`](https://github.com/open-webui/open-webui) | 163k | Model/provider registry with runtime health, per-user model access and connection testing. |
| [`lobehub/lobe-chat`](https://github.com/lobehub/lobe-chat) | 87k | Declarative provider schema with capability flags and model lists. |
| [`danny-avila/LibreChat`](https://github.com/danny-avila/LibreChat) | 49k | Multi-provider endpoint config, automatic model fetching and fallback handling. |
| [`ChatGPTNextWeb/NextChat`](https://github.com/ChatGPTNextWeb/NextChat) | 89k | Compact custom-endpoint setup and provider presets. |
| [`Bin-Huang/chatbox`](https://github.com/Bin-Huang/chatbox) | 43k | Local-first provider settings with clear model/provider pickers. |

**Gaps / adopted ideas:** our catalog is versioned and remote-updatable; provider cooldowns carry
`retryAfter`. Next candidates: explicit capability flags (vision/tools/max context) in catalog entries,
connection-test button with latency, and stale-cache warning when remote catalogue fails.

---

## 3. Privacy, security and URL cleaning

**Owns:** app lock (biometric/PIN), `FLAG_SECURE`, tracker blocking/timeouts, URL cleaning, tracker
counter, user-agent sanitisation and data-clearing flows.

**Key files:** `data/settings/UrlPrivacyCleaner.kt`, `webview/QuotaDetectorBridge.kt`,
`webview/UserAgentSanitizer.kt`, `webview/SiteDataCleaner.kt`, `webview/SessionIsolationManager.kt`,
`ui/BrowserViewModel.kt` (app lock + tracker counts), `MainActivity.kt`.

**Top 5 comparable OSS**

| Project | Stars | What it does better |
| --- | --- | --- |
| [`gorhill/uBlock`](https://github.com/gorhill/uBlock) | 71k | Host-scoped filter lists and per-site dynamic rules. |
| [`ClearURLs/Addon`](https://github.com/ClearURLs/Addon) | 5.2k | Large host-scoped tracking-parameter rule set (`rules.json`), preserving functional params. |
| [`bitwarden/android`](https://github.com/bitwarden/android) | 9.9k | Biometric unlock, auto-lock, secure screen and clipboard hygiene. |
| [`signalapp/Signal-Android`](https://github.com/signalapp/Signal-Android) | 30k | Screen lock, screenshot blocking and strict local-data boundaries. |
| [`Kunzisoft/KeePassDX`](https://github.com/Kunzisoft/KeePassDX) | 8k | Biometric/PIN fallback and secure keyboard handling. |

**Gaps / adopted ideas:** **r414** replaced the URI-parse cleaner with manual fragment/query parsing
(spaces and non-ASCII paths no longer skip cleaning), decoded keys only for matching, preserved original
encoding, and added ClearURLs-style host-scoped rules for Amazon, YouTube, X/Twitter, Facebook,
Instagram, TikTok and LinkedIn. **r411** fixed the keyguard relock loop. Next: per-site tracker rule
overrides and a clipboard-clear option for sensitive prompts.

---

## 4. Capture and extraction

**Owns:** streaming and manual capture, selector versioning/healing, transcript completeness/merging,
per-provider block classification, drag/scroll capture and capture route logging.

**Key files:** `scraper/CaptureSelectors.kt`, `ExtractionSelectors.kt`, `ManualCaptureAssembler.kt`,
`ManualCaptureTop.kt`, `TranscriptExtractor.kt`, `TranscriptStreamBridge.kt`, `TranscriptMerger.kt`,
`TranscriptCompleteness.kt`, `TranscriptIntegrity.kt`, `SelectorHealing.kt`, `SelectorVersioning.kt`,
`CaptureRoute*.kt`, `ClaudeBlockClassifier.kt`, `ProviderBlockClassifier.kt`, `GeminiPageSpool.kt`,
`GeminiTranscriptStream.kt`, `AutoScrollLoop.kt`.

**Top 5 comparable OSS**

| Project | Stars | What it does better |
| --- | --- | --- |
| [`microsoft/playwright`](https://github.com/microsoft/playwright) | 104k | Deterministic locator waits/post-condition checks and trace capture. |
| [`browser-use/browser-use`](https://github.com/browser-use/browser-use) | 125k | Robust DOM extraction fallbacks for changing pages. |
| [`revivalstack/ai-chat-exporter`](https://github.com/revivalstack/ai-chat-exporter) | — | Versioned per-provider selector tables separate from extraction logic. |
| [`rashidazarang/chatgpt-chat-exporter`](https://github.com/rashidazarang/chatgpt-chat-exporter) | — | Turn/code-block extraction tuned to ChatGPT DOM revisions. |
| [`chathub-dev/chathub`](https://github.com/chathub-dev/chathub) | 11k | Multi-provider DOM adapters with fallback selectors. |

**Gaps / adopted ideas:** selectors are versioned per profile (r363) with a fallback chain and heal
records; a miss reports provider/role/selector. Next: surface a "why did capture stop" trace line in
Capture Ledger and assert scroll-stability before finalizing manual capture.

---

## 5. Compression, token budget and summarization

**Owns:** brief generation, target-char/token budget, achieved-ratio reporting, chunking, auto-continue
and summarizer-tab selection.

**Key files:** `scraper/CompressionService.kt`, `scraper/HandoffInjector.kt`,
`scraper/DataLayerBudget.kt`, `scraper/HydrationBudget.kt`, `scraper/LlmErrors.kt`,
`data/settings/CompressionSettingsRepository.kt`, `SummarizerTabChoices.kt`.

**Top 5 comparable OSS**

| Project | Stars | What it does better |
| --- | --- | --- |
| [`microsoft/LLMLingua`](https://github.com/microsoft/LLMLingua) | 7.2k | Explicit token-budget compression with measured ratio. |
| [`BerriAI/litellm`](https://github.com/BerriAI/litellm) | 67k | Token counting across model tokenizers and budget routing. |
| [`openai/tiktoken`](https://github.com/openai/tiktoken) | 20k | Fast, model-accurate token counting. |
| [`dottxt-ai/outlines`](https://github.com/dottxt-ai/outlines) | 16k | Structured output constraints for summarization. |
| [`guidance-ai/guidance`](https://github.com/guidance-ai/guidance) | 22k | Bounded generation with retries/stop conditions. |

**Gaps / adopted ideas:** `CompressionResult` reports `achievedRatioPercent`, `withinBudget` and a
measurement line; `HandoffInjector` retries injection once with a post-condition. Next: model-aware token
estimate instead of char/3.5, and a hard fail/notice when summarizer output exceeds budget twice.

---

## 6. Prompt library, templates and personas

**Owns:** saved prompts, categories, pinning, `{{variable}}` templates, prompt packs, system personas
and prompt-queue composition.

**Key files:** `data/settings/PromptLibrary.kt`, `PromptTemplates.kt`, `SystemPersonas.kt`,
`PromptQueueStore.kt`, `SettingsBackup.kt`, `ui/components/PromptLibraryDialog.kt`,
`ui/components/PersonaPickerDialog.kt`.

**Top 5 comparable OSS**

| Project | Stars | What it does better |
| --- | --- | --- |
| [`f/awesome-chatgpt-prompts`](https://github.com/f/awesome-chatgpt-prompts) | 182k | Curated prompt corpus with role/task structure. |
| [`langgptai/awesome-claude-prompts`](https://github.com/langgptai/awesome-claude-prompts) | 5.7k | Prompt categories and reusable templates. |
| [`dair-ai/Prompt-Engineering-Guide`](https://github.com/dair-ai/Prompt-Engineering-Guide) | 81k | Technique-oriented prompt patterns and references. |
| [`chathub-dev/chathub`](https://github.com/chathub-dev/chathub) | 11k | Per-prompt organization and multi-provider use. |
| [`lobehub/lobe-chat`](https://github.com/lobehub/lobe-chat) | 87k | Prompt variable filling and persona prompts. |

**Gaps / adopted ideas:** categories, pinned prompts, `{{variable}}` filling and JSON prompt-pack
import/export exist. **r415** fixed settings backup v5 so `category` and `pinned` survive backup/restore
(older v4 files still restore with defaults). Next: prompt usage count / last-used ordering and duplicate
detection on import.

---

## 7. Compare and Arena

**Owns:** side-by-side and blind comparison, parallel send, answer waiting, metrics/diff, voting and
Elo leaderboard, judge/second-opinion and compare history.

**Key files:** `data/compare/CompareRules.kt`, `AnswerWait.kt`, `CompareMetrics.kt`, `SecondOpinion.kt`,
`ArenaStatsStore.kt`, `CompareHistoryStore.kt`, `SendOutcome.kt`,
`data/export/BroadcastRun.kt`, `ui/components/CompareDialog.kt`, `ArenaLeaderboardDialog.kt`.

**Top 5 comparable OSS**

| Project | Stars | What it does better |
| --- | --- | --- |
| [`lm-sys/FastChat`](https://github.com/lm-sys/FastChat) | 40k | Pairwise model comparison and Elo arena workflow. |
| [`enricoros/big-AGI`](https://github.com/enricoros/big-AGI) | 7.2k | Multi-model side-by-side with per-model controls. |
| [`huggingface/chat-ui`](https://github.com/huggingface/chat-ui) | 11k | Clean model switching and multi-model UX. |
| [`open-webui/open-webui`](https://github.com/open-webui/open-webui) | 163k | Multi-model comparison view and evaluation workflow. |
| [`chathub-dev/chathub`](https://github.com/chathub-dev/chathub) | 11k | Parallel same-prompt comparison across providers. |

**Gaps / adopted ideas:** blind mode hides identities until vote, Elo leaderboard persists, metrics include
word/code counts and unique terms, closed-tab wait returns early (r412), and **r413** gives Compare HTML/JSON
exports per-provider attribution and their own `multiai.compare.json` format. Next: tie/abstain vote,
per-model latency/failure stats in leaderboard, and export leaderboard snapshot.

---

## 8. Broadcast, queue and automation

**Owns:** broadcast one prompt to many tabs, per-target fan-out/deadline, retry failed tabs, copy-all,
persistent prompt queue, workspace backup of queue and automation timers.

**Key files:** `data/export/BroadcastRun.kt`, `data/settings/PromptQueueStore.kt`,
`ui/components/BroadcastResultsDialog.kt`, `PromptQueueDialog.kt`,
`ui/BrowserViewModel.kt` (broadcast/queue/automation sections), `data/compare/CompareRules.kt`.

**Top 5 comparable OSS**

| Project | Stars | What it does better |
| --- | --- | --- |
| [`enricoros/big-AGI`](https://github.com/enricoros/big-AGI) | 7.2k | Multi-model "beam" fan-out with per-model result views. |
| [`open-webui/open-webui`](https://github.com/open-webui/open-webui) | 163k | Batch/evaluation flows over multiple models. |
| [`lobehub/lobe-chat`](https://github.com/lobehub/lobe-chat) | 87k | Multi-model same-prompt comparison and scheduled tasks. |
| [`danny-avila/LibreChat`](https://github.com/danny-avila/LibreChat) | 49k | Parallel endpoint requests and retry semantics. |
| [`Bin-Huang/chatbox`](https://github.com/Bin-Huang/chatbox) | 43k | Simple multi-model prompt dispatch UX. |

**Gaps / adopted ideas:** **r412** made broadcast fan-out concurrent with per-target latency and a shared
deadline, added `TabClosed` verdict, rethrew cancellation so Pause is not a failed send, and enforced queue
`MAX_ITEMS` plus fresh target resolution. **r413** exports Broadcast HTML/JSON with per-provider state,
reason and latency. Next: per-target retry timeout cap and queue item edit/reorder persistence checks.

---

## 9. Reader, Markdown, math and TTS

**Owns:** rich Markdown rendering, code blocks, tables/quotes, math rendering, reader typography/themes,
filtering, outline, code extraction and read-aloud.

**Key files:** `data/export/MarkdownParser.kt`, `MathRender.kt`, `PreviewLine.kt`, `TermSketch.kt`,
`ui/components/MarkdownMessageView.kt`, reader/outline/TTS components and `BrowserViewModel.kt` TTS/reader
state.

**Top 5 comparable OSS**

| Project | Stars | What it does better |
| --- | --- | --- |
| [`noties/Markwon`](https://github.com/noties/Markwon) | 3.4k | Mature Android Markdown rendering with plugin architecture. |
| [`markdown-it/markdown-it`](https://github.com/markdown-it/markdown-it) | 22k | CommonMark-compliant parsing with extensible plugins. |
| [`KaTeX/KaTeX`](https://github.com/KaTeX/KaTeX) | 21k | Fast math layout and broad TeX coverage. |
| [`mathjax/MathJax`](https://github.com/mathjax/MathJax) | 11k | Comprehensive TeX/MathML rendering fallback. |
| [`k2-fsa/sherpa-onnx`](https://github.com/k2-fsa/sherpa-onnx) | 17k | On-device TTS/ASR integration patterns. |

**Gaps / adopted ideas:** pure-Kotlin `MarkdownParser` covers headings, code, quotes, tables, math, rules;
`MarkdownMessageView` renders them; reader has font/theme/filter/outline/TTS. **r417** adopted CommonMark
fence rules (matching marker, opening length, info-string check, `~` fences) and ATX heading rules
(1-6 hashes plus whitespace, closing hashes stripped). Next: inline math/code edge cases, copy-code
language label, and a reader progress/section anchor.

---

## 10. Export: Markdown, HTML, JSON, PDF, PNG and bulk

**Owns:** transcript export, structured Broadcast/Compare export, PDF block layout, PNG chat image,
bulk ZIP/selection, attachment sidecars, export history and share/download publishing.

**Key files:** `data/export/MultiFormatExporter.kt`, `TranscriptExporter.kt`, `ChatImageRenderer.kt`,
`ChatImageLayout.kt`, `BulkExport.kt`, `BulkExportSelection.kt`, `AttachmentRecord.kt`,
`AttachmentSidecar.kt`, `ExportHistory.kt`, `ExportHistoryStore.kt`, `ConversationSave.kt`,
`data/export/pdf/` (PDF block/layout), `ui/BrowserViewModel.kt` export paths.

**Top 5 comparable OSS**

| Project | Stars | What it does better |
| --- | --- | --- |
| [`apache/pdfbox`](https://github.com/apache/pdfbox) | 3.2k | Complete PDF document model and text/font handling. |
| [`itext/itext7`](https://github.com/itext/itext7) | 2.3k | Rich PDF layout/flowable composition. |
| [`mozilla/pdf.js`](https://github.com/mozilla/pdf.js) | 54k | High-fidelity PDF rendering/verification reference. |
| [`revivalstack/ai-chat-exporter`](https://github.com/revivalstack/ai-chat-exporter) | — | Provider-attributed conversation exports. |
| [`rashidazarang/chatgpt-chat-exporter`](https://github.com/rashidazarang/chatgpt-chat-exporter) | — | Code-block-aware transcript export formats. |

**Gaps / adopted ideas:** **r413** fixed Broadcast/Compare HTML/JSON losing provider attribution: the
structured `BroadcastRun` exporter writes one object/section per provider with state, reason and latency,
and Compare has its own format name. Next: export metadata schema version in transcript JSON, PDF
hyperlinks/table of contents, and streaming/bounded memory for very long exports.

---

## 11. Storage, backup, search and local data

**Owns:** Room database, transcripts, memory/topics, visited sites, search with Arabic normalisation,
settings backup/restore, workspace backup codec, export history, compare/arena stores and deletions.

**Key files:** `data/local/BrowserDatabase.kt`, `ChatTranscriptDao.kt`, `ChatTranscriptEntity.kt`,
`MemoryDao.kt`, `TopicDao.kt`, `TabVisitedSitesDao.kt`, `TranscriptSearch.kt`,
`TranscriptSelection.kt`, `SavedTranscriptDeletion*.kt`, `data/settings/SettingsBackup.kt`,
`SettingsRestore.kt`, `WorkspaceDataBackupCodec.kt`, `data/export/ExportHistoryStore.kt`,
`data/compare/CompareHistoryStore.kt`, `ArenaStatsStore.kt`, `data/settings/SessionStateRepository.kt`.

**Top 5 comparable OSS**

| Project | Stars | What it does better |
| --- | --- | --- |
| [`android/nowinandroid`](https://github.com/android/nowinandroid) | 22k | Offline-first repository layering, migrations and sync discipline. |
| [`floccusaddon/floccus`](https://github.com/floccusaddon/floccus) | 8.9k | Versioned, conflict-aware backup/sync format. |
| [`mem0ai/mem0`](https://github.com/mem0ai/mem0) | 71k | Durable memory model with retrieval and user/session scoping. |
| [`nextcloud/android`](https://github.com/nextcloud/android) | 5.8k | Robust file sync/upload with conflict and retry handling. |
| [`signalapp/Signal-Android`](https://github.com/signalapp/Signal-Android) | 30k | Local database hygiene, secure deletion and attachment storage. |

**Gaps / adopted ideas:** `SettingsBackupCodec` is strict and versioned (v5 now carries prompt category
and pinned state, r415); older files report `leftAlone`; restores are all-or-nothing via `SettingsRestore`.
Workspace backup covers bookmarks/prompts/compare/arena/queue/personas/UI. **r418** made the workspace
codec strict: `CURRENT_VERSION` must match, unknown fields and wrong/missing types are refused with a
named reason before any write, and future-version files can no longer decode as empty snapshots. Next:
explicit merge-vs-replace conflict policy on workspace restore.

---

## 12. Diagnostics, HAR and logging

**Owns:** diagnostic recorder, OkHttp call capture, HAR 1.2 export, URL/header redaction, capture route
ledger and exportable diagnostics.

**Key files:** `scraper/DiagnosticRecorder.kt`, `HarExport.kt`, `HarRecorder.kt`, `UrlRedaction.kt`,
`CaptureRouteLedger.kt`, `ConfigLoadWarning.kt`, `scraper/LlmErrors.kt`,
`ui/components/CaptureLedgerDialog.kt`.

**Top 5 comparable OSS**

| Project | Stars | What it does better |
| --- | --- | --- |
| [`mitmproxy/mitmproxy`](https://github.com/mitmproxy/mitmproxy) | 48k | Flow inspection with redaction and replay tooling. |
| [`ChromeDevTools/devtools-frontend`](https://github.com/ChromeDevTools/devtools-frontend) | 4.1k | Network/trace viewer UX and HAR tooling. |
| [`cyrus-and/chrome-remote-interface`](https://github.com/cyrus-and/chrome-remote-interface) | 4.6k | Chrome DevTools Protocol capture reference. |
| [`microsoft/playwright`](https://github.com/microsoft/playwright) | 104k | Trace artifacts bundling network, console and actions. |
| [`puppeteer/puppeteer`](https://github.com/puppeteer/puppeteer) | 96k | Request interception and HAR capture patterns. |

**Gaps / adopted ideas:** HAR 1.2 export records only the app's own OkHttp calls (honest boundary),
redacts `Authorization`/`Cookie` and query secrets, and notes truncation. Next: diagnostics bundle
(version, device, settings summary, HAR, capture ledger) as one ZIP with redaction verification.

---

## 13. MCP, tools and page context

**Owns:** MCP client/protocol/transport, tool registry, tool approval flow, in-page tools/context probes,
page data layer, web search and tool-call parsing.

**Key files:** `scraper/McpClient.kt`, `McpProtocol.kt`, `McpMarket.kt`, `ToolRegistry.kt`,
`ToolApprovals.kt`, `InPageTools.kt`, `InPageToolWatcher.kt`, `PageContextTool.kt`, `ContextProbe.kt`,
`PageDataLayer.kt`, `DataLayerRoutes.kt`, `WebSearchTool.kt`, `HydrationCheck.kt`.

**Top 5 comparable OSS**

| Project | Stars | What it does better |
| --- | --- | --- |
| [`modelcontextprotocol/servers`](https://github.com/modelcontextprotocol/servers) | 93k | Reference MCP server semantics and tool schemas. |
| [`modelcontextprotocol/kotlin-sdk`](https://github.com/modelcontextprotocol/kotlin-sdk) | 1.5k | Kotlin MCP transport/client implementation patterns. |
| [`modelcontextprotocol/typescript-sdk`](https://github.com/modelcontextprotocol/typescript-sdk) | 14k | Reference protocol lifecycle, sessions and cancellation. |
| [`microsoft/playwright-mcp`](https://github.com/microsoft/playwright-mcp) | 42k | Structured page accessibility snapshots as model tools. |
| [`browserbase/stagehand`](https://github.com/browserbase/stagehand) | 26k | Reliable page action/observation primitives for agents. |

**Gaps / adopted ideas:** Streamable-HTTP and SSE transports are supported; STDIO is explicitly declined
with a documented reason; tool approvals gate risky calls. **r416** added `structuredContent` fallback,
binary resource URI/size, named refusal when `tools/list` hits the page cap, and fail-pending waiters plus
safe reconnect/close guards on both transports. Next: request cancellation/timeout mapping in
`McpClient` and clearer transport-error reason strings.

---

## 14. Settings, i18n and theme

**Owns:** grouped settings UI, language (Arabic/English) and RTL, dynamic colors, display/reader prefs,
compression/provider/capture prefs, backup entry points and settings screen shell.

**Key files:** `data/settings/SettingsGroups.kt`, `SettingsGroupPreferences.kt`, `AppLanguage.kt`,
`DisplayPreferences.kt`, `CapturePreferences.kt`, `CompressionSettingsRepository.kt`,
`DarkSitePreferences.kt`, `SiteScripts.kt`, `ui/theme/`, `ui/SettingsScreen.kt` (if present),
`res/values/strings.xml`, `res/values-ar/strings.xml`.

**Top 5 comparable OSS**

| Project | Stars | What it does better |
| --- | --- | --- |
| [`android/nowinandroid`](https://github.com/android/nowinandroid) | 22k | Material 3 adaptive settings, theme tokens and accessibility. |
| [`signalapp/Signal-Android`](https://github.com/signalapp/Signal-Android) | 30k | Exhaustive settings search, RTL and privacy toggles with clear state. |
| [`nextcloud/android`](https://github.com/nextcloud/android) | 5.8k | Account/settings separation and preference persistence. |
| [`thunderbird/thunderbird-android`](https://github.com/thunderbird/thunderbird-android) | 14k | Multi-section settings architecture and migration-friendly prefs. |
| [`bitwarden/android`](https://github.com/bitwarden/android) | 9.9k | Secure settings defaults and clear toggle descriptions. |

**Gaps / adopted ideas:** flat Material 3 `SettingsCard` groups, bilingual strings and RTL, dynamic colors,
per-site dark/UA exceptions. Next: settings search/filter, JSON export of display preferences already in
workspace backup, and accessibility content descriptions for custom toggles.

---

## 15. Android integrations: share sheet, process text, shortcuts and notifications

**Owns:** Android share/process-text intents, Quick Send hand-off, launcher app shortcuts, background
notifications, foreground/service behavior and deep links.

**Key files:** `MainActivity.kt`, `AndroidManifest.xml`, `res/xml/shortcuts.xml`,
`ui/BrowserViewModel.kt` (intent handling/quick send), `ui/components/QuickSendBar.kt`,
`notify/` notification code, `data/share/ShareRules.kt`, `ShareStore.kt`.

**Top 5 comparable OSS**

| Project | Stars | What it does better |
| --- | --- | --- |
| [`signalapp/Signal-Android`](https://github.com/signalapp/Signal-Android) | 30k | Share-target handling with previews and safe intent validation. |
| [`nextcloud/android`](https://github.com/nextcloud/android) | 5.8k | Share/upload intents, background work and retry. |
| [`thunderbird/thunderbird-android`](https://github.com/thunderbird/thunderbird-android) | 14k | Share/notification actions and deep-link routing. |
| [`element-hq/element-android`](https://github.com/element-hq/element-android) | 3.7k | Deep link/permalink routing and notification tap handling. |
| [`android/nowinandroid`](https://github.com/android/nowinandroid) | 22k | App shortcuts and deep-link architecture. |

**Gaps / adopted ideas:** Process Text, Share Sheet, dynamic/static shortcuts and Quick Send exist.
**r419** fixed stale re-hand-off on Activity recreation: `onCreate` consumes the launch intent only on a
fresh launch, `onNewIntent` keeps handling new shares, and `IncomingIntentRules` owns trimmed
Process Text and subject+text Share extraction using `CharSequence`. Next: notification copy/retry actions
for long broadcast runs.

---

## Round adoption log in this map

| Round | Section | Change |
| --- | --- | --- |
| r411 | 1, 3, 7, 8 | Blind Arena identity leak, side-by-side scroll, keyguard relock loop, workspace queue restore. |
| r412 | 1, 7, 8 | Broadcast concurrent fan-out, per-target latency, closed-tab wait, cancellation rethrow, queue cap and fresh target resolution. |
| r413 | 7, 8, 10 | Structured Broadcast/Compare HTML+JSON export keeps per-provider attribution and state. |
| r414 | 3 | Robust URL tracker cleaning with manual parsing and host-scoped ClearURLs-style rules. |
| r415 | 6, 11 | Settings backup v5 carries prompt category and pinned state, with v4 compatibility. |
| r416 | 13 | MCP structured-content fallback, bounded `tools/list` refusal, transport close/reconnect fixes. |
| r417 | 9 | Markdown parser matches CommonMark fences and ATX heading rules. |
| r418 | 11 | Strict workspace backup version/type validation with named refusals and no partial restore. |
| r419 | 15 | Fresh-launch guard against stale share re-hand-off; pure incoming-intent text extraction. |

**CI status at the time of writing:** r412 (`fad1f39`, run `53251723321`), r413 (`f82cb6c`, run
`53252325809`), r414 (`58a0534`, run `53252771198`), r415 (`0491d2a`, run `53253230928`), r416
(`4ce6c16`, run `53253878107`), r417 (`76b0dfe`, run `53254366875`) and r418 (`6b9e0d3`, run
`53254972037`) passed on GitHub Actions; r419 was queued when this map was written.
