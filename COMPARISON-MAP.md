# Comparison map — one row per feature, against the strongest open-source project for it

The method he set on 2026-12-16: sequential rounds like OmniAndroid, but each feature is compared
against the strongest comparable open-source project, which is researched and downloaded; where our
code differs, adopt the better one.

**Baseline, measured:** `:app:compileDebugKotlin` BUILD SUCCESSFUL (Gradle 8.10.2 distribution already
on this machine — the tree ships no `gradlew` script, only `gradle/wrapper/*.properties`, so it runs as
`gradle -p <tree> :app:compileDebugKotlin`), JDK 17, platform 35. Test suite at r361: 1119 tests in 128
files, 0 failures.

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

## Correction made at r362: three of the four queued rows were already shipped

The round order below sent the next rounds to rows 2, 3 and 6. Reading the code at r362, all three are
done, and had been for several rounds. This map's own opening sentence is the reason this correction
matters: a plan built on a claim nobody re-read sends rounds to fix what is not broken. Each row below
now cites the code that answers it, so the next reader can check the claim instead of trusting it.

| Row | Verdict | The code that answers it |
| --- | --- | --- |
| 2 Brief — the achieved ratio | **Done** | `CompressionResult.achievedRatioPercent` (`scraper/CompressionService.kt:43`), `withinBudget` (`:47`), and `measurementLine()` (`:57`) which reads "brief N% of source (X / Y chars), within/OVER the Z-char budget". It reaches the person through `BrowserViewModel.kt:7201` (`briefMeasurement = compressionResult.measurementLine()`), so it is shown, not just computed. |
| 3 Injection — one bounded retry | **Done** | `HandoffInjector.shouldRetryInjection` (`scraper/HandoffInjector.kt:1009`), bounded by `MAX_INJECTION_ATTEMPTS = 2` (`:1025`), with `injectionFailureReason` (`:1020`) naming the measured length against the expected one and the attempt count. Three call sites loop on it: `BrowserViewModel.kt:3753`, `:5064`, `:6748`. |
| 6 Diagnostics — HAR as the export shape | **Done** | `HarExport.from` (`scraper/HarExport.kt:112`), HAR 1.2 (`:60`), sensitive headers redacted (`:66`, `:91`), and a truncation note when the buffer dropped calls (`:104`). `DiagnosticRecorder.kt:235` writes it into the diagnostics export, and `CompressionService.kt:123` feeds it every OkHttp call. |

## The map

| # | Feature | Our code | Strongest comparable OSS | What it does better | Verdict |
| --- | --- | --- | --- | --- | --- |
| 1a | Capture selectors | `scraper/CaptureSelectors.kt`, rows in `ScraperProfile.captureVersions` (`ScraperConfigRepository.kt:75`) | [`revivalstack/ai-chat-exporter`](https://github.com/revivalstack/ai-chat-exporter), [`rashidazarang/chatgpt-chat-exporter`](https://github.com/rashidazarang/chatgpt-chat-exporter/) | Both keep a **versioned selector table per provider release**, separate from the extraction logic. | **Done.** The capture path resolves the newest generation whose turn selector matches the page (`buildManualCaptureScript`, `:3104`-`:3114`), reports which one it used (`matchedVersion`), and a redesign is a row in the profile rather than an edit to the script. |
| 1b | Extraction selectors | `scraper/ExtractionSelectors.kt`, interpolated by `TranscriptExtractor.buildExtractionScript` | same two projects | same: a versioned table, not inline arrays. | **Done at r363.** Every provider marker the extraction script used to carry as a literal now lives in `ExtractionSelectors.SHIPPED` (one row; no provider's marker set differs yet, so no provider has its own row) and is interpolated into the script at build time. The profile keeps owning the turn, user, assistant and code-block selectors, which were never literals here. A miss now says which provider and which role, and names the selector that was tried. |
| 2 | Handoff brief | `scraper/CompressionService.kt` | [`microsoft/LLMLingua`](https://github.com/microsoft/LLMLingua) | Compresses to an explicit token budget and reports the achieved ratio. | **Done** — see the correction table above. |
| 3 | Injecting a brief | `scraper/HandoffInjector.kt` | [Playwright](https://playwright.dev) (`fill`/`type` with post-condition checks) | Retries when the post-condition fails. | **Done** — one bounded retry, three call sites. |
| 4 | Session isolation | `webview/SessionIsolationManager.kt`, `AccountProfiles.kt`, `SiteDataCleaner.kt` | [Firefox Multi-Account Containers](https://github.com/mozilla/multi-account-containers) | Isolation is enforced by the platform's `cookieStoreId`, so every request and storage write is partitioned by the browser. | **Keep ours, record the gap.** Android gives one `CookieManager` per app; the honest port is a documented boundary, not a claim of containerisation. |
| 5 | Dark mode | `webview/WebViewPool.applyDarkModeSettings` | [Dark Reader](https://github.com/darkreader/darkreader) | A dynamic theme engine: reads computed styles, rewrites colour variables, handles images and inline SVG, re-applies on DOM mutation. Platform darkening cannot do that. | **Keep the platform path as the default** (it is free and it respects a provider's own dark theme), and adopt Dark Reader's approach only if a specific provider stays unreadable — decided per provider, with a screenshot as evidence. No provider has been reported unreadable, so this stays open on evidence, not on work. |
| 6 | Diagnostics | `scraper/DiagnosticRecorder.kt`, `scraper/HarExport.kt` | [Chrome DevTools protocol / HAR capture](https://github.com/cyrus-and/chrome-remote-interface) | Writes a HAR that other tools open, with timings and bodies. | **Done** — see the correction table above. |
| 7 | Quota detection | `webview/QuotaDetectorBridge.kt`, `ScraperConfigRepository.QuotaTriggers` | No strong comparable found | — | **Keep.** A configurable trigger table is the right shape for "the provider said you are out", and it is honest about being heuristic. |

## Round order after the r362 correction

1. **Row 5 — only on evidence.** If a provider's page is reported unreadable in dark mode, that provider
   gets the Dark Reader approach, decided with a screenshot. Until then there is nothing to do.
2. Rows 4 and 7 stay as they are, with the gaps written down.

Nothing else in this map is open. Row 1b was the last one with real work in it and it shipped at r363.
