# Comparison map — one row per feature, against the strongest open-source project for it

The method he set on 2026-12-16: sequential rounds like OmniAndroid, but each feature is compared
against the strongest comparable open-source project, which is researched and downloaded; where our
code differs, adopt the better one.

**Baseline, measured:** `:app:compileDebugKotlin` BUILD SUCCESSFUL (Gradle 8.10.2 distribution already
on this machine — the tree ships no `gradlew` script, only `gradle/wrapper/*.properties`, so it runs as
`gradle -p <tree> :app:compileDebugKotlin`), JDK 17, platform 35.

## Corrections to the first version of this map

The first version of this file, written an hour before this one, had three claims about our own code
that were wrong. They were written from file names and from what a feature "usually" does, not from
reading the file. Correcting them is the whole content of this revision, because a comparison map is
the plan, and a plan built on an unread claim sends the next rounds to fix things that are not broken.

| Row | What the first version said | What the code actually does |
| --- | --- | --- |
| 2 Brief | "Ours asks a provider to summarize and takes what comes back." | `CompressionService` already works to a budget: `settings.targetBudgetChars`, with `maxOutputTokens` derived from it (`targetBudgetChars / 3.5`, clamped 768–8192) and halved again on one path. The budget exists; what it does not report is the **achieved** ratio. |
| 3 Injection | "Ours reports `injected: true` on a matched selector." | `HandoffInjector` already reads the editor back: it calls `didApplyPrompt(target, prompt)` and returns `verified`, `measuredLength` and a reason when the text is not there. The post-condition check Playwright would give us is already there. |
| 5 Dark mode | "Ours is a stylesheet, so inline-styled pages stay bright." | There is no stylesheet. `applyDarkModeSettings` uses the platform: `isForceDarkAllowed`, `ALGORITHMIC_DARKENING`, `FORCE_DARK` and `FORCE_DARK_STRATEGY` preferring the web theme. That is a different tradeoff, not a missing feature. |

## The map

| # | Feature | Our code | Strongest comparable OSS | What it does better | Verdict |
| --- | --- | --- | --- | --- | --- |
| 1 | Transcript extraction | `scraper/TranscriptExtractor.kt` (5,105 lines), `ManualCaptureAssembler.kt` | [`revivalstack/ai-chat-exporter`](https://github.com/revivalstack/ai-chat-exporter), [`rashidazarang/chatgpt-chat-exporter`](https://github.com/rashidazarang/chatgpt-chat-exporter/) | Both keep a **versioned selector table per provider release**, separate from the extraction logic. Ours has the selector arrays inline in the injected JS (two places in one 5,105-line file) and a `<main>` heuristic fallback — so the fallback exists, and what is missing is the table: a provider redesign means editing that file rather than adding a row. | **Adopt the table**, keep our fallback and the scroll spool. |
| 2 | Handoff brief | `scraper/CompressionService.kt` (1,776 lines) | [`microsoft/LLMLingua`](https://github.com/microsoft/LLMLingua) | Compresses to an explicit token budget and **reports the achieved ratio**, so the brief's size is a measured outcome. We have the budget and not the measurement. | **Adopt the ratio report** — one number in the result, no new dependency. |
| 3 | Injecting a brief | `scraper/HandoffInjector.kt` (960 lines) | [Playwright](https://playwright.dev) (`fill`/`type` with post-condition checks) | Playwright additionally retries when the post-condition fails; ours verifies once and reports the failure upward. | **Adopt one bounded retry** after a failed verification, then report. Nothing else to take. |
| 4 | Session isolation | `webview/SessionIsolationManager.kt`, `AccountProfiles.kt`, `SiteDataCleaner.kt` | [Firefox Multi-Account Containers](https://github.com/mozilla/multi-account-containers) | Isolation is enforced by the platform's `cookieStoreId`, so every request and storage write is partitioned by the browser. | **Keep ours, record the gap.** Android gives one `CookieManager` per app; the honest port is a documented boundary, not a claim of containerisation. |
| 5 | Dark mode | `webview/WebViewPool.applyDarkModeSettings` | [Dark Reader](https://github.com/darkreader/darkreader) | A dynamic theme engine: reads computed styles, rewrites colour variables, handles images and inline SVG, re-applies on DOM mutation. Platform darkening cannot do that. | **Keep the platform path as the default** (it is free and it respects a provider's own dark theme), and adopt Dark Reader's approach only if a specific provider stays unreadable — decided per provider, with a screenshot as evidence. |
| 6 | Diagnostics | `scraper/DiagnosticRecorder.kt` (287 lines) | [Chrome DevTools protocol / HAR capture](https://github.com/cyrus-and/chrome-remote-interface) | Writes a HAR that other tools open, with timings and bodies, instead of a private format. | **Adopt HAR as the export shape.** |
| 7 | Quota detection | `webview/QuotaDetectorBridge.kt`, `ScraperConfigRepository.QuotaTriggers` | No strong comparable found | — | **Keep.** A configurable trigger table is the right shape for "the provider said you are out", and it is honest about being heuristic. |

## Round order after the correction

1. Row 2 — report the achieved ratio (smallest real gap, and it makes the brief's size auditable).
2. Row 3 — one bounded retry after a failed verification.
3. Row 1 — the selector table (largest, and the one most worth doing carefully).
4. Row 6 — HAR export.
5. Row 5 — per-provider dark-mode decision, only where a provider is actually unreadable.

Row 4 stays as it is, with the gap written down.
