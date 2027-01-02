## Working rule — one canonical source per project (his instruction, 2026-12-22 04:32)

State: each project has exactly one working tree on this box, and it is the only one a round is applied to,
built from, and zipped from. Extra copies are deleted, not kept "just in case".

Why: the same capture-Save bug appeared twice because an earlier fix lived in an agent's copy while the zip he
received was built from a different copy. Nothing was reverted; the fix had simply never reached the tree that
ships. Copies are how a fix silently fails to exist.

Did: deleted the five duplicate Multi-AI trees (/tmp/b4, /tmp/b5, /tmp/b6, /tmp/build, /tmp/applycheck).
Canonical: /tmp/b3/Multi-Ai_Browser-main. For OmniAndroid the canonical tree is /tmp/b1/MyOmniAndroid.

Decided: before any zip is sent, the tree it was built from is checked for the round's own symbol (the function
or class the round adds). A zip whose round symbol is absent is a failed delivery, not a build problem.

Not done: nothing outstanding for this rule; it holds for every later round in both projects.

## r254 — the second in-page tool: a web search with no key — 2026-12-22

**State:** the in-page protocol (r249-r252) shipped exactly one tool, `page_context`. He asked for web search by
name ("وبعدها بحث ويب"). It is the tool that gives a page's model something it cannot do for itself, and the
constraint he set is absolute: no API key, no account, no signup, so the user has nothing to buy and nothing to
give.

**Why:** every search API worth using wants a key, and the app has none to give. A server-rendered result page
is the only kind of search that answers an unauthenticated GET, which is why the parser and its fragility are
part of the feature rather than an afterthought.

**Did (2 source files, 2 test files, +NOTES):**
- `scraper/WebSearchTool.kt` (new): `WebSearchTool` (`web_search`), `WebSearchQuery.encode` (cap 200 chars,
  `URLEncoder`), `BingSearchParser` (result blocks, snippet, wrapper unwrap), `BingWebSearchTransport`, and one
  named failure per way a search can fail: `bad_arguments`, `empty_query`, `rate_limited`, `refused`,
  `unavailable`, `empty_body`, `captcha`, `no_results`.
- `scraper/InPageTools.kt`: `renderPreamble` and `composeOutgoing` take a list of tools (the single-tool
  overloads delegate), and `InPageToolRun` takes the set of names a run may call.
- `scraper/InPageToolWatcher.kt`: takes the list of tools and resolves a call by name.
- `BrowserViewModel`: the tool list is built where the handoff is typed - `listOf(pageContext, webSearch)` - so
  the preamble advertises exactly what the run can execute.
- Tests: `WebSearchToolTest` (11).

**Decided:** the result is bounded on purpose - at most 5 results, a 200-character snippet, a hard character cap
on the whole payload, because a tool that returns 50KB eats the context it was meant to help. The query is
encoded before it leaves and is never interpolated raw; it never becomes a file path. The engine is Bing's
server-rendered page, and the address wrapper (`bing.com/ck/a?...&u=a1<base64url>`) is unwrapped with a
fallback: an unknown wrapper shape keeps the wrapped link and flags it, because a result with an ugly link is
recoverable and a dropped result is not. The exchange ceiling from r250 is unchanged, so a handoff can make at
most three searches.

**Not done:** no engine switch - if Bing's page changes, the fix is in `BingSearchParser` and nothing else. No
DDG support (see below). No caching, so two identical queries in one run cost two fetches.

### Why DuckDuckGo is not the engine (a fact, with its evidence, 2026-12-22)

He named `html.duckduckgo.com/html/?q=` as the obvious candidate and told me to check what it actually returns
rather than write a parser from memory. What it returned, from this box on 2026-12-22:

- `html.duckduckgo.com/html/?q=` -> **HTTP 202** and a bot-check page: 15,121 bytes, 67 occurrences of `anomaly`,
  13 of `challenge`, **zero** `result__a` and **zero** `result__snippet`. Tried GET and POST, and two user agents
  (Android Chrome, desktop Chrome with `Accept`/`Accept-Language`). Same 202 every time.
- `lite.duckduckgo.com/lite/` -> identical 202.
- `api.duckduckgo.com/?format=json` (Instant Answer) -> 202 with valid JSON, but empty `Abstract`, `Results` and
  `RelatedTopics` for a real query. Not web search.
- Mojeek -> 403. SearXNG (searx.be, `format=json`) -> 200 with a "Verifying your browser" captcha page, not
  JSON. Yahoo -> TLS reset. Marginalia -> 200 with real results, but a small curated index.
- **Bing** `www.bing.com/search?q=` -> 200, 118,837 bytes, 10 `<li class="b_algo">` blocks and 10 `b_caption`
  snippets, no key, no account. That is what shipped.

**Unverified:** a 202 + bot check from a datacenter IP does not prove DuckDuckGo is unusable for a phone on a
mobile network, and nobody has tested it from one. A later round that wants DDG starts here: fetch the real page
from a phone or a browser session, and if it renders results, add a second `WebSearchTransport` and a parser
test - the interface exists for exactly that. Do not write the parser from memory of DDG's old markup.

## r258 — the answer can come from the provider's own copy button — 2026-12-22

**State:** an answer was only ever read out of the DOM. When the bubble reader came back blank on a finished reply, `pollSummarizerReply` threw "finished answering but no new text could be read" and the run ended with nothing.

**Why:** the provider already knows how to format its own answer - tables, LaTeX, canvases, component blocks - and it puts that formatting on the clipboard when its copy control is pressed. Reading the DOM flattens all of it. This is the second of the four confirmed-missing capabilities.

**Did (3 files, +475/-2):** `scraper/AnswerClipboardCapture.kt` (new), one call site in `pollSummarizerReply`'s blank branch, `AnswerClipboardCaptureTest` (14 tests).

**Decided:** the app never reads the clipboard. The injected script wraps `navigator.clipboard.writeText` inside the page, clicks the provider's own copy control, keeps what the page tried to write, and lets the write go through to the original - so the provider's own "Copied" behaviour and the user's clipboard end up exactly as if he had pressed the button. There is no `readText` in either script and a test asserts it. The hook is restored and the capture cleared by the read script whether or not the click produced anything.
- It wins for formatting-heavy answers, for answers inside a node the reader does not match, and for a page whose message selector has drifted while the copy button still exists. It loses for streaming answers (it runs once, after the reply is judged complete), for icon-only controls with no label, title or test id, and for providers that copy through `document.execCommand`, whose payload a page cannot observe. Those come back Empty and the app says so.
- The DOM read still runs first on every poll and is untouched; the copy path is tried only when it comes back blank. This improves the answer path, it does not replace it.
- Named failures: `ControlNotFound(candidates)`, `Empty`, `NotAnswerLike(preview, why)` - the echo of our own prompt, or text too short to be an answer - and `PermissionRefused`. `NotAnswerLike` is never used as an answer.
- lcbox's MutationObserver that auto-clicks copy buttons as they appear was deliberately not taken: that clicks on the page's timing, this clicks once inside one operation.

**Not done:** providers that copy through `execCommand` return Empty - that is the mechanism telling the truth, not a bug to paper over. Finding the control is structural (a button, role=button or link whose accessible name, title or test id mentions copy or clipboard, visible, not disabled, the last such control on the page), so a provider with an unlabelled icon button will not be found.

**Verification:** one real defect was found by the build and fixed here - `classify` had only the length floor and the echo check, and "Copied to clipboard" is 19 characters, so a toast would have been accepted as an answer; `TOAST_LABELS` now rejects the label phrases a page writes when the copy did not produce the answer. `:app:compileDebugKotlin` BUILD SUCCESSFUL 1m25s, full suite 381 tests in 44 classes, 0 failures, 0 errors, `:app:assembleDebug` BUILD SUCCESSFUL. Device rows, not claims: a real provider's control being found, which providers use `execCommand`, and that the hook does not outlive the operation. Source: lcbox MIT 0d0dec1 `llm_js_provider.dart:89/:99`.

## r257 — the app can run a script before the page's own — 2026-12-22

**State:** every injection waited for the page. `androidx.webkit` was already a dependency but `WebViewCompat.addDocumentStartJavaScript` was never called, so the app's only way to reach a page was to poll the DOM and hope the moment was right.

**Why:** a reliable composer path and every future feature injection need the DOM at a known moment, not after a polling loop. This is the mechanism, not a feature - nothing is built on it yet, deliberately.

**Did (4 files, +360/-0, pure insertion):** `webview/DocumentStartInjection.kt` (new), the pool's `createConfiguredWebView` installs per instance and `teardownWebView` removes via a per-tab handler map, the switch read through the existing listener, `DocumentStartInjectionTest` (9 tests).

**Decided:** gated on the existing in-page tools switch, default false - a second switch controlling a mechanism with no visible feature is a dead switch. Installed per WebView at creation, not at app start: the API binds to an instance and the pool destroys and recreates tabs, so anything installed at startup would silently stop applying to the third tab. Removed when the switch goes off and when a tab is closed or evicted, so a recycled WebView cannot keep a handler pointing at a dead tab.
- Origins are the tab's own preset hosts as `https://host`, not `*`: a wildcard would run our script in every third-party frame on the page.
- The script is inert on purpose - it leaves `window.__multiaiDocumentStart = {readyState, at}` and nothing else - and `probeScript()` reads it back as `{present, readyState, ageMs}`. The device check that proves it fires is `readyState === "loading"`: anything later means the mechanism runs late and buys nothing, which is the failure worth catching on the first phone.
- Three outcomes, one diagnostic line each (installed with origins / skipped=no-origins / unsupported or install-refused), plus one user-visible sentence per process when the switch is on and the WebView is too old: "In-page tools: this device's System WebView is too old for document-start scripts, so the app will keep waiting for the page the way it does today." AtomicBoolean, so one sentence, not one per tab.

**Not done:** nothing consumes the script yet. Three device rows, not claims: the API is supported on his WebView, the handler survives navigation/tab switch/process death, and removal on switch-off works on a real tab.

**Verification:** minSdk 28 (`app/build.gradle.kts:15`) and androidx.webkit 1.14.0 (`gradle/libs.versions.toml:13`); `addDocumentStartJavaScript` arrived in webkit 1.4.0 and `ScriptHandler.remove()` in 1.9.0, so both are available at compile time - the runtime half is the phone's System WebView and is unverified. `:app:compileDebugKotlin` BUILD SUCCESSFUL 1m30s, full suite 367 tests in 43 classes, 0 failures, 0 errors, `:app:assembleDebug` BUILD SUCCESSFUL. Source: web-to-app (Unlicense) a96ea4f `DocumentStartScripts.kt:39` for the call shape; its `setOf("*")` origin rule was explicitly not taken.

## r256 — the app never types over what he has already written — 2026-12-22

**State:** every injection wrote into the composer and assumed it was empty. A handoff, a summariser prompt or an in-page tool result landing in a box that already held his paragraph replaced it, and nothing told him.

**Why:** this is the cheapest trust win in the whole capability plan. An app that eats a half-written message is an app you stop typing into.

**Did (4 files, +414/-15):** `scraper/ComposerDraftGuard.kt` (new, `object ComposerDraftGuard`), `HandoffInjector` (the guard inside `buildInjectPromptScript`, which all five writing paths call), `BrowserViewModel` (the three loops now read the result), `ComposerDraftGuardTest` (12 tests).

**Decided:** before anything touches the editor the injected script reads the composer. Empty -> type. Text this app wrote and the user has not edited -> ours to replace. Anything else -> stop, return `blockedByDraft` with a short quote of his text, type nothing. Ownership is two attributes written at the same moment as the text: `data-multiai-owner="multiai"` and `data-multiai-written-len=<normalised length>`; the length is what catches "our brief, then he edited it" without comparing a long string.
- The two writers did not merely disagree: `injectSummarizerPrompt` discarded the injector's result entirely (an unparsed `evaluateJavascriptAsync`) and relied on a separate verify script, so it could not have known a guard fired and its retry would have typed over his paragraph on attempt two. `shouldRetryInjection` now takes the flag and refuses a block, because a retry re-reads the same paragraph.
- The stop sentence names what happened and quotes the start of his text: "There is already text in the message box that this app did not type, so nothing was typed over it. It starts "...". Clear it or send it, then start the handoff again."
- Two limits stated in the class doc rather than hidden: an edit that leaves the length exactly the same still matches the stamp and would be replaced; and if a page re-renders and drops our attributes, our own text looks like his and the guard blocks - fail-safe, costing a stopped injection rather than text.

**Not done:** on the in-page tool result path he may see two snackbars, this sentence and the watcher's generic "could not be typed" line, because the watcher's lambda returns Boolean and cannot carry a reason. Threading the reason through `InPageToolWatcher` is a later round.

**Verification:** `:app:compileDebugKotlin` BUILD SUCCESSFUL 1m39s, `:app:compileDebugUnitTestKotlin` BUILD SUCCESSFUL 54s, full suite 358 tests in 42 classes, 0 failures, 0 errors, `:app:assembleDebug` BUILD SUCCESSFUL. Source: chatpassport MIT 2268a62 `lib/adapters/composer.ts:65-90` for the rule; the mechanism differs (stamp and length, not a transaction with trusted-event listeners) because our injection is a one-shot `evaluateJavascript`. What only a device can confirm: type a few words, start a handoff, and check that the words are still there and the sentence appears.

## r254 — each provider gets its own strip list, and z.ai is not <pre> — 2026-12-22

**State:** r253 gave nine providers real selectors, but their `stripSelectors` and `codeBlockSelector` were copied from the chatgpt profile. So a Grok transcript had ChatGPT's chrome removed from it and Grok's left in: not a crash, quietly wrong output, which is worse.

**Why:** the strip list decides what is DELETED from a transcript. A copy of another provider's list is either useless or destructive, and both are silent.

**Did:** `assets/scraper_profiles.json` version 10 -> 11, the nine profiles' `stripSelectors` and `codeBlockSelector` (+299/-73, no Kotlin), and `ProviderStripAndCodeBlockTest` (7 tests).

**Decided:** 8 of 9 now carry their own list; zai carries the 6 shared base entries only and is declared an exception with its reason - no chrome list for chat.z.ai exists in any keeper (ophel's zai config has input/response/stop only, ace's zai parser has no noise selectors). Every entry traces to a keeper file:line; 11 ledger rows this round.
- The real find: z.ai does not render code in `<pre>`. ace's zai parser rebuilds code from CodeMirror 6 (`.cm-editor`, language from `[class*="language-"]`, text from `.cm-line`). Our shared `pre code, pre` would have found nothing on any z.ai answer containing code, silently. zai's selector is now `.cm-editor, [class*='language-'] .cm-editor, pre code, pre`.
- Narrow on purpose, with the cost accepted: no `[data-testid*="source"]`/`citation` wildcards (they also match inline citation markers inside the answer), no `think`/`thought`/`reasoning` wildcards (those nouns can name the user's own content), no `action` wildcard (matches toolbars), and perplexity's `[data-testid*="media"]` left out because media can be the answer.
- agent-bubbles' ancestor-exclusion lists were NOT copied: they contain `pre`, `code`, `form` and `button`, which in a strip list would delete the code blocks and the message form. Only the entries naming chrome were taken; the rest are listed in the round report with the reason.

**Not done:** zai's chrome (no source exists yet). The seven providers still on `generic` from r253 are unchanged.

**Verification:** one failure after the patch was a stale assertion from r253 - `ProviderProfileCoverageTest` pinned schema version 10, and this round made it 11; updated here. Final: 346 tests in 41 classes, 0 failures, `:app:assembleDebug` BUILD SUCCESSFUL. What only a device can confirm: a Grok transcript comes out without its action bar and with its text intact, and a z.ai answer containing code comes out with the code.

## r255 — a second in-page tool: web search, without a key — 2026-12-22

**State:** the in-page loop had exactly one tool, `page_context`, which returns two strings. A page's model could ask what page it is on and nothing else.

**Why:** he asked for search by name after page context. It is the tool that gives a web page's model something it cannot do for itself, and it needs no key, no account and no signup, because he has none to give.

**Did:** `scraper/WebSearchTool.kt` (new): `WebSearchTransport` (a one-method interface), `WebSearchQuery` (encoding and caps), `BingSearchParser` (blocks, snippets, entity and tag cleanup, `unwrapUrl`), `WebSearchTool`, `BingWebSearchTransport`. Plus `InPageTools` taking a tool LIST so the preamble advertises exactly what the run can execute, `InPageToolWatcher` taking `List<ToolExecutor>`, and the ViewModel building `listOf(pageContextTool, webSearchTool)` where the handoff is typed. `WebSearchToolTest` (11 tests).

**Decided:** the engine is Bing, chosen by fetching each candidate today, not from memory. DuckDuckGo's html endpoint answered HTTP 202 with a bot-check page (GET and POST, two user agents, 15,121 bytes, zero `result__a`); the Instant Answer API answers but is not web search; Mojeek 403; a public SearXNG served a captcha; Yahoo reset the TLS connection; Marginalia answers but its index is small and curated. Bing returned 200 with ten server-rendered `b_algo` blocks and no key. **This is unverified for a phone on a mobile network** - the test ran from a datacenter IP, and a later round that wants DuckDuckGo must start by fetching a real page from a phone, not from memory. The transport is an interface so DuckDuckGo is a second implementation plus a parser test.
- The query is model-authored text: JSON string only, capped at 200 characters, `URLEncoder`-encoded before the transport sees it, and the transport documents its parameter as already-encoded so a second implementation cannot interpolate raw text.
- At most 5 results, 200-character snippets, and a hard cap on the whole payload that drops results from the end until it fits, so the first result always survives.
- Bing wraps result links in `/ck/a?...&u=a1<base64url>`. `unwrapUrl` returns the address plus a `stillWrapped` flag and never throws: a wrapper shape we do not recognise keeps the wrapped link and is flagged, because a result with an ugly link is recoverable and a missing result is not.
- Failures are named and none is an empty success: `bad_arguments`, `empty_query`, `rate_limited`, `refused`, `unavailable`, `timeout`, `empty_body`, `captcha`, `no_results` - the last being a real answer, distinct from all the others.
- No separate switch: search is advertised whenever the in-page tools switch is on, because it needs no key and no account. **Consequence he should know: turning on in-page tools turns on search, so the app will send queries to Bing when a page's model asks for one.** At most three per handoff, because the r250 ceiling is unchanged.

**Not done:** no DuckDuckGo transport (see above); the parser depends on two Bing markers, and if they are renamed the tool answers `no_results` rather than crashing - the fix is one file.

**Verification:** `:app:compileDebugKotlin` BUILD SUCCESSFUL 1m34s, `:app:compileDebugUnitTestKotlin` BUILD SUCCESSFUL 55s, full suite 346 tests in 41 classes, 0 failures, 0 errors, `:app:assembleDebug` BUILD SUCCESSFUL. One earlier test changed as stated: `InPageToolWatcherTest`'s six constructions moved from `tool =` to `tools = listOf(tool)`. What only a device can confirm: that a real Bing response parses on a phone network, which is the one thing a datacenter IP cannot prove.

## r253 — nine providers stop sharing one generic scraper — 2026-12-22

**State:** `model/AiTab.kt` offered 21 provider presets and `assets/scraper_profiles.json` carried 6 profiles (5 named plus `generic`), so 16 providers were scraped with the fallback profile. That is the single biggest coverage gap in the tree: the app showed a tab for each of them and understood the markup of five.

**Why:** a generic profile is a guess about somebody else's page. Nine of those sixteen have real evidence available in the projects the r242 survey found, and using it is the difference between "the app has a Grok tab" and "the app can read a Grok chat".

**Did (2 files, +455/-1, no Kotlin):**
- `assets/scraper_profiles.json`: version 9 -> 10, nine profiles added - grok, perplexity, copilot, mistral, qwen, kimi, zai, poe, meta-ai - each with host patterns, turn/user/assistant/code-block selectors, strip selectors and input selectors.
- `ProviderProfileCoverageTest` (new, 6 tests).

**Decided:** every selector comes from a file:line in a keeper, named per provider in the round report - agent-bubbles (MIT) for most of the user/assistant/prose selectors, ophel (GPL-3.0) for grok/kimi/zai, ace (AGPL-3.0) for composer candidates, Multi-Web-Chat (GPL-3.0) for copilot's `#userInput`. Nineteen ledger rows across those four repos, with commit ids, so a future decision to publish is a list of rows to replace.
- The four single-String selector fields hold a comma-joined candidate list. This is a UNION, not an ordered fallback: `querySelectorAll("a, b")` returns everything matching either, in document order. That is the semantics we want for the message fields (every known way a turn can appear) and it is what the existing code already does. A later round must not assume the first candidate wins - for a single-element field like `fileInputSelector`, document order decides, not list order.
- `SelectorVersion` was not used: it models generations of markup, and these are alternatives that are all valid at once. Claiming release dates for them would be a fiction.
- ace's copilot selectors were excluded on purpose: both its parser and its composer entry target m365.cloud.microsoft, not copilot.microsoft.com. Taking them would have been the host mismatch that fails silently on his phone. Same for revivalstack's www.copilot.com.
- `codeBlockSelector` and `stripSelectors` for the nine new profiles are our shared convention copied from the chatgpt profile, not per-provider claims. The sources' per-provider noise lists are written for a clone-and-walk extractor; translating them is backlog item 3.

**Not done:** seven providers keep `generic` and are listed by name in the test, with the reason "no selector evidence in any cloned keeper": you, pi, huggingchat, cerebras, openrouter-chat, phind, v0. They are reported rows, not silently absorbed. Per-provider strip lists and the code-block conventions for the nine remain backlog item 3.

**Verification:** `:app:compileDebugUnitTestKotlin` BUILD SUCCESSFUL 49s, full suite 328 tests in 39 classes, 0 failures, 0 errors, `:app:assembleDebug` BUILD SUCCESSFUL. One test defect was found and fixed here: the coverage test required every profile to name host patterns, but `generic` is the catch-all and legitimately has none. What only a device can confirm: that a first candidate in a comma list is stale on a real provider and the rest still match, which is the whole point of the list.

## r249-r252 — the in-page tool loop, and typed errors on the way — 2026-12-22

**State:** every feature added since r242 rode the API path, which is not what this app is for. His correction at
18:03: the point of MultiAI is direct use of the models the companies put on their web pages, which are stronger than
their API models; the API path exists to serve summarisation and nothing more. A tool call on a provider's web page
cannot be native, so it has to be emulated in the conversation.

**Why:** without this, "tools" in this app only ever meant "tools when you are paying for an API". With it, a chat on
a provider's own page can ask the app to look something up and carry on.

**Did (r249 error mapping; r250 the protocol and the switch; r251 the watcher; r252 the disclosure guard):**
- `scraper/LlmErrors.kt` (new, r249): `LlmFailureKind`, `LlmFailure`, `LlmErrorMap` (status -> kind, the reference's
  codes and sentences, and the two headline strings this app has shown since r161 kept byte for byte).
- `scraper/InPageTools.kt` (new, r250): `InPageTools.composeOutgoing`, `parseAnswer`, `renderPreamble`,
  `renderToolResult`, `MAX_EXCHANGES = 3`, `InPageStopReason`, `InPageToolRun`.
- `scraper/InPageToolWatcher.kt` (new, r251): the detached watch - a baseline of the target tab's answers taken before
  the text is typed, a settle window so a still-streaming answer is never read, and named abandon reasons.
- `scraper/PageContextTool.kt` (r252): `PageAddress.originOf`, so the result carries the source chat's ORIGIN and its
  provider label, never its full address.
- Settings: `inPageToolsEnabled` (default off) and `inPageToolFullUrlEnabled` (default off, with the warning line).
- `BrowserViewModel`: `startInPageToolWatch` / `cancelInPageToolWatch`, wired at the live handoff only.
- `gradle.properties`: `kotlin.compiler.execution.strategy=in-process` - see Verification.
- Tests: `LlmErrorsTest` 6, `InPageToolsTest` 12, `InPageToolWatcherTest` 9.

**Decided:** off by default, and off is byte-identical to the message the app typed before the switch existed. The only
tool is `page_context`: read-only, no arguments, and it reads the chat the handoff came FROM, not the page on screen,
because during a handoff the active tab is the source. The watch is bounded at 3 exchanges, waits for a stable answer,
never presses Send, and stops with a named reason. The result carries the source's origin and provider, never its
address: a chat's address is a conversation identifier, and typing it into another provider's chat would hand that
provider an identifier for a conversation it has nothing to do with. A full-URL form exists behind a setting and
should stay off. Do not "improve" this back into a full URL.

**Not done:** no web-search tool yet (it is the second tool he asked for); the watcher cannot see an account switch
behind the same URL - a provider that swaps accounts without changing the address looks identical to nothing
happening, and closing that needs a per-tab identity captured at handoff, which is a scraping round of its own.

**Verification:** four clean test failures were found and fixed before this shipped, and all four were test defects,
not production ones: three watcher tests set their baseline to the same list their fake page returned, so no new
answer ever appeared and each run ended TIMEOUT; the fourth still asserted the pre-r252 `url` in the tool result. The
fix made the assertions stronger (origin present AND the chat path absent), not weaker. The build itself was blocked
for an hour by the Kotlin compile daemon dying on this 2 GB box; compiling in-process removes the second JVM and it
has not recurred. Final: `:app:compileDebugKotlin` BUILD SUCCESSFUL, full suite 322 tests in 38 classes, 0 failures,
0 errors, `:app:assembleDebug` BUILD SUCCESSFUL. What only a device can confirm: that the switch appears in Settings,
that a live handoff with it on puts the preamble in the composer in front of his own message, and that a provider that
answers with a tool block actually gets one result typed back.

## r248 — memory the user can read, and delete — 2026-12-22

**State:** R08 of the r242 table was MISSING: `grep -rin 'memory' app/src` filtered of `lowMemory/onTrimMemory/
inMemory/remember` left nothing. Every request started from zero, so a fact he had already stated was re-typed every
time, and nothing carried between a summary and the handoff that followed it.

**Why:** it is the last of the three MISSING rows, and the one where getting it wrong is worst: a memory the user
cannot see is a memory he cannot trust.

**Did (11 files, +1,122 lines, 19 hunks):**
- `data/local/MemoryEntity.kt` (new): `memories` table - content plus provenance (`providerId`, `providerLabel`,
  `tabId`, `turnIndex`, `sourceUrl`, `createdAtEpochMs`). `turnIndex` 0 means typed by hand, documented in the entity
  and rendered as "typed by hand" rather than invented as a turn.
- `data/local/MemoryDao.kt` (new), `data/MemoryService.kt` (new): `MemoryService` (`:154`), `MemoryScoring` (`:29`),
  `MemoryContext` (`:88`), `MemoryStore` (`:13`).
- `data/local/BrowserDatabase.kt`: version 8 -> 9, `MEMORY_TABLE_DDL` in one constant (`:131`), `MIGRATION_8_9`
  (`:142`) registered in `getInstance`.
- `scraper/CompressionService.kt`: `memoryContextProvider`, called in `invokeLlm` (`:830`) so the block is appended to
  the system prompt for both provider formats.
- `ui/BrowserViewModel.kt`: `rememberMemory` (`:1316`), `forgetMemory` (`:1340`), `forgetAllMemories` (`:1348`).
  `ui/SettingsScreen.kt`: the Memory section - every stored row with its provenance, Delete per row, Delete all.
- `MemoryServiceTest` (7 tests), `MemorySchemaTest` (3 tests).

**Decided:** local only - the table is in the app's own database and the only way a memory leaves the device is the
block appended to a request the user already started. No extraction anywhere: the only writer is the Remember button.
Recall rule, stated so it can be argued with: the first four distinct meaningful words of the prompt (lowercased,
split on non-letters/digits, length >= 2, stop-words removed); each memory scores by keyword overlap with its content
plus a 0.25 bonus per query word found in its provider label, multiplied by the fraction of query words matched;
zero scores dropped; best first with newest breaking a tie; at most 5; the injected block capped at 3,200 characters
and a single memory at 2,000. No embeddings, no vectors, no summarisation of history - `MemoryScoring` and
`MemoryEmbeddingWire` are named in KDoc as the richer versions, and `MemoryService.recall` is the one function an
embeddings round would have to change.

**Not done:** there is no executed migration test. Room's `MigrationTestHelper` lives in
`androidx.room:room-testing`, wants an instrumentation context, and this build resolves dependencies offline against a
fixed cache, so adding it would fail to resolve rather than run. What ships instead is a consistency test: the
migration is 8 -> 9, and the DDL names every column the entity declares, read from the entity's own fields.
`exportSchema` stays false because there is no schema file to export into and inventing one would be half a story.
Memories ride the external-API path only: the web-tab summarizer has no system prompt, so it carries none.

**Verification:** I checked the DDL against the entity by hand before building - `id` INTEGER PRIMARY KEY AUTOINCREMENT
NOT NULL, `content`/`providerId`/`providerLabel`/`tabId`/`sourceUrl` TEXT NOT NULL, `turnIndex`/`createdAtEpochMs`
INTEGER NOT NULL, which is what Kotlin's String/Int/Long produce. Two test defects of the round's own were fixed here:
`Migration.from`/`.to` do not exist in this Room version (they are `startVersion`/`endVersion`), and the column walk
over `declaredFields` picked up the compiler's synthetic stability field and demanded a `$stable` column. After both
fixes: `:app:compileDebugKotlin` BUILD SUCCESSFUL 1m15s, `:app:compileDebugUnitTestKotlin` BUILD SUCCESSFUL, full
suite 295 tests in 35 classes, 0 failures, 0 errors, `:app:assembleDebug` BUILD SUCCESSFUL. What only a device can
confirm: that the 8 -> 9 migration opens his existing database without throwing, and that the Memory section reads
and deletes correctly on his screen.

## r247 — a marketplace that has no catalog of its own — 2026-12-22

**State:** r245/r246 could connect to an MCP server whose URL the user already knew. R05b in the r242 table was
install/marketplace: nothing in the app could show a list of servers, and there was no way to add one except typing
its address.

**Why:** the point of a marketplace is discovery, and the honest way to do discovery on a phone is to point at a list
somebody else maintains - not to bundle a list we wrote and let it go stale in the APK.

**Did (6 files, +573 lines, 10 hunks):**
- `scraper/McpMarket.kt` (new): `McpMarketEntry` (`:14`), `McpMarketCatalog.parse` (`:58`), `McpInstallPlan` (`:105`),
  `McpMarketInstall.plan` (`:124`) and `McpMarketLine.describe` (`:170`).
- `ui/SettingsScreen.kt`: the marketplace block - a "Marketplace list URL" field, a Load list button and the entries.
  `ui/BrowserViewModel.kt`: `loadMcpMarket` (`:1204`), `installMcpMarketEntry` (`:1262`).
  `ui/BrowserScreen.kt` and `model/AiTab.kt`: the parameters and the three state fields.
- `McpMarketTest` (new, 8 tests).

**Decided:** the catalog comes from a URL the user supplies, exactly as the reference does (OmniAndroid
`ui/MainViewModel.kt:3839` `refreshMcpMarket`), with the same three guards and the same sentences - no URL, not
http(s), empty list. Nothing is bundled: `app/src/main/assets` still holds only `scraper_profiles.json` and
`user_agent_exceptions.txt`, and `McpMarket.kt` contains no entry data, only the parser and the plan. Install writes
`mcpServerUrl` and `mcpTransport` through the r237 copy-merge and nothing else - no connect, no approval, no tool
declared, so an installed-but-unconnected entry cannot appear in any request. Each line names the entry, its endpoint,
the catalog host, and the rule that its tools are declared only when tool calling is on and every call waits for
approval. A local (stdio) entry stays visible, marked "not supported in this build yet", with a disabled button
instead of being hidden.

**Not done:** the reference's third install case - a local entry carrying a `marketConfig` read by
`mcp/McpConfigImport.kt` and handed to `StdioCommandPolicy.kt` - is not ported, because this build has no local
installer and no stdio transport; the entry is refused with the sentence that says why rather than given a
configuration that cannot run. The GET itself is not covered by a test, same as the transports.

**Verification:** `:app:compileDebugKotlin` BUILD SUCCESSFUL 59s, `:app:compileDebugUnitTestKotlin` BUILD SUCCESSFUL
35s, full suite 285 tests in 33 classes, 0 failures, 0 errors, `:app:assembleDebug` BUILD SUCCESSFUL. What only a
device and a real list can confirm: that a real marketplace document loads and that an install leaves Connect as the
next step rather than connecting on its own.

## r246 — the standing stream, so a 202 answer is not a dead end — 2026-12-22

**State:** r245 shipped the HTTP transports with one honest hole: a streamable-http server may answer a POST with
202 and no body, and the real answer then arrives on a standing GET stream. r245 did not open that stream; it returned
"The server accepted the request with no answer on this response. A standing stream is not opened in this build yet."
An honest sentence, but the call could never complete against a server that works that way.

**Why:** the sentence was the right thing to ship at r245 and the wrong thing to leave in. A transport that fails on
one of the three answers the spec allows is a transport that will fail against a real server.

**Did (3 files, +265 lines, 8 hunks):**
- `scraper/McpProtocol.kt`: `McpPostAnswer` (`:294`, INLINE_JSON / STREAM_BODY / STANDING_STREAM / UNREADABLE),
  `McpPostBody.classify` (`:316`) and `McpStreamLoop.pump` (`:334`).
- `scraper/McpClient.kt`: `StreamableHttpTransport` rewritten around those three branches, so the 202 branch calls
  `ensureStream()` (`:108`) and then waits on the same waiter as any other request. The standing stream opens lazily
  on the first 202, carries `Accept: text/event-stream` and the session id once known, and runs on a client with an
  infinite read timeout while the POST client keeps its finite one - a silent POST still fails on time. A stream that
  ends or dies calls `pending.failAll` with "The server closed its standing stream." so every waiter gets the reason
  instead of each one timing out separately; cancellation is rethrown, not converted. `close()` cancels the stream
  job, clears the waiters and cancels the transport's scope, so Disconnect disconnects.
- `McpClientTest`: two new tests (10 in the class).

**Decided:** the frame loop is a line supplier (`McpStreamLoop.pump(nextLine, onFrame)`, ported from OmniAndroid
`mcp/McpTransport.kt:168` `readStreamUntilAnswer`) rather than a socket reader, because that is what makes the loop
testable without a server - and the POST-body stream and the standing stream now share it instead of each having a
copy.

**Not done:** the four lines that wire 202 -> ensureStream -> await are not covered by a socket test; what is covered
is the decision that produces them and the loop that delivers them. Install/marketplace (R05b) is next.

**Verification:** `:app:compileDebugKotlin` BUILD SUCCESSFUL 37s, `:app:compileDebugUnitTestKotlin` BUILD SUCCESSFUL
32s, full suite 277 tests in 32 classes, 0 failures, 0 errors, `:app:assembleDebug` BUILD SUCCESSFUL. What only a
device and a real server can confirm: that a 202 answer resolves through the standing stream against a live endpoint.

## r245 — an MCP server can be connected over HTTP, and its tools go through the same gate — 2026-12-22

**State:** R05 of the r242 table was MISSING: `grep -ril 'mcp' app/src` returned 0 files. r244 had one built-in
read-only tool and an approval gate, and no way to reach any external tool server.

**Why:** MCP is how the tool surface grows without shipping a new tool in every release, and the gate from r244 is
only meaningful if a server's tools cannot bypass it.

**Did (10 files, +1,215 lines, 22 hunks):**
- `scraper/McpProtocol.kt` (new): `McpTransportKind` (`:21`, carrying `supported`), `SseFrameParser` (`:212`),
  `McpPendingCalls` (`:256`, id -> `CompletableDeferred`, register/dispatch/forget/failAll) and the JSON-RPC shapes.
- `scraper/McpClient.kt` (new): `StreamableHttpTransport` (`:32`), `LegacySseTransport` (`:99`), `McpClient` (`:199`)
  with `connect` (initialize + notifications/initialized), `listTools` (cursor paging, capped), `callTool`, `close`,
  and `McpToolExecutor` (`:290`) / `McpTools` (`:326`).
- `scraper/ToolRegistry.kt`: `plus`, so the built-in registry and a server's registry combine.
- `scraper/CompressionService.kt`: takes a provider instead of a fixed registry, so a server connected after
  construction is still declared and still gated.
- `data/settings/CompressionSettingsRepository.kt`: `mcpServerUrl` (`:162`, default empty) and `mcpTransport`
  (`:164`, default streamable-http), saved at `:684-685`.
- `ui/BrowserViewModel.kt`: `connectMcpServer` (`:1147`), `disconnectMcpServer` (`:1195`).
  `ui/SettingsScreen.kt`: the MCP section with the URL, the two transports and Connect. `ui/BrowserScreen.kt`:
  the four extra parameters. `model/AiTab.kt`: `mcpStatusMessage`, `mcpToolNames`.
- `McpClientTest` (new, 8 tests).

**Decided:** the r244 switch and the r244 gate are untouched - an MCP tool reaches `ASK_USER` exactly like the
built-in one, and an unknown name still reaches `REFUSE`; a test asserts both. Nothing connects until the user presses
Connect, and with `toolCallingEnabled` off nothing is declared at all. stdio is refused with its reason
(`McpTransportKind.STDIO.supported = false`) and the sentence is printed beside the buttons in Settings, per the
standing order to state an unsupported thing plainly instead of hiding it. A 202-with-no-body answer returns
"The server accepted the request with no answer on this response. A standing stream is not opened in this build yet."
rather than waiting for an answer that cannot arrive there.

**Not done:** the standing GET stream (OmniAndroid `mcp/McpTransport.kt:186` `ensureStream()`) - that is R05c;
install/marketplace (R05b, `McpMarket.kt`); no live handshake against a real server in any test.

**Verification:** first compile failed on one line - `return null` inside `withContext(Dispatchers.IO) { ... }`, which
is not an inline lambda, so the non-local return is prohibited; changed to `return@use null` (the `use` block is
inline), which is the same intent. After that: `:app:compileDebugKotlin` BUILD SUCCESSFUL 1m33s,
`:app:compileDebugUnitTestKotlin` BUILD SUCCESSFUL 39s, full suite 275 tests in 32 classes, 0 failures, 0 errors.
What only a device and a real server can confirm: the handshake, the tool listing and one approved call against a
live MCP endpoint, over both transports.

## r244 — a tool call is visible, and cannot run without a yes — 2026-12-22

**State:** r243 built the tool layer and nothing could reach it: `ToolCallState` had one value, no executor
existed, there was no way to ask the user, and there was no switch to turn any of it on. A provider that answered
with a tool call got one sentence and the turn ended.

**Why:** an approval gate is what makes tool calling shippable at all, and it is the difference between "the app can
do things for you" and "the app does things to you". R04 was the root of two other gaps in the r242 table.

**Did (10 files, +1,125 lines, 30 hunks):**
- `scraper/PageContextTool.kt` (new): `PageContextTool`, the only executor in the tree, and `ToolCallPolicy.verdictFor`.
  The tool's one input is `PageContextSource`, a function returning `PageContext(url, title)` - two strings. It holds
  no WebView, so it cannot navigate, click, fill or download; its schema is `{"type":"object","properties":{},
  "additionalProperties":false}`, so it takes no arguments. Every other name is refused with
  `There is no tool called "x".`
- `scraper/ToolRegistry.kt`: `executorFor` (`:86`), `with(executor)`, `appendToolResult` (`:162`), and the gate
  inside `appendToolDeclarations(payload, registry, enabled)` (`:116`), which returns false before touching the
  payload when the switch is off.
- `scraper/CompressionService.kt`: `postOpenAiCompatible` extracted (`:904`) so the follow-up shares the first
  request's error mapping rather than a second copy of it, and `resolveToolCall` (`:956`) which appends the
  assistant echo plus the tool message and posts exactly once.
- `data/settings/CompressionSettingsRepository.kt`: `toolCallingEnabled` (`:155`), default false, own key,
  written at `:674`, read at `:724`, carried through the copy-merge at `:744` so Save cannot reset it.
- `ui/SettingsScreen.kt`: the one switch. `ui/BrowserScreen.kt`: the sheet (`:628`) naming provider, tab, the
  `describeCall` line, the raw arguments and one sentence on what the tool can do, with Allow once / Deny;
  dismissing it denies. `model/AiTab.kt`: `pendingToolApproval` in the UI state (`:368`).
- `ToolApprovalFlowTest` (new, 8 tests). `ToolCallingTest` updated: its r243 assertion pinned the sentence
  "cannot run tools yet", which this round removes because the call can now be approved and run; it now pins that a
  single call carries no count suffix and that the line stays one line.

**Decided:** the switch is off by default and with it off the request body is byte-identical to r243 - a user who
never turns it on sees zero change, which is also what protects every gateway that rejects an unknown `tools` field.
One read-only tool with no arguments, so the first shipped capability cannot express an action. One round trip: after
approval the result goes back to the provider once and the turn ends; a second call is recorded as pending, not
chained. A denial sends nothing to the provider and ends the request with a named reason. The permission store is
read-only this round (`levelFor` only) - nothing writes a level until there is a sheet that edits one.

**Not done:** no navigation, click, form or download tool; no permission-editing UI; Gemini `parts[].functionCall` is
still unparsed; no streaming accumulator (waits on R03). MCP is next, HTTP transports first - stdio needs a bundled
native binary, which is a size and supply-chain decision he has not made.

**Verification:** `:app:compileDebugKotlin` BUILD SUCCESSFUL 1m9s, `:app:compileDebugUnitTestKotlin` BUILD
SUCCESSFUL 38s, full suite 267 tests in 31 classes, 0 failures, 0 errors, `:app:assembleDebug` BUILD SUCCESSFUL.
What only a device can confirm: that the switch appears where it belongs in Settings, that the sheet reads well and
that dismissing it denies, and that a summarize run with the switch on still produces a summary when the provider
never calls a tool.

## r243 — the tool layer exists, and cannot act — 2026-12-22

**State:** the app had no tool/function calling at all. `grep -rn 'tool_calls|toolCalls|"tools"|function_call'
app/src --include=*.kt` returned nothing, and the request body builder (`CompressionService.kt:712-722`) had no
`tools` array. This is row R04 of the r242 comparison table: MISSING, and the prerequisite for R05 (MCP).

**Why:** R04 is the root of two other gaps, and an approval gate is the only thing that makes the class shippable.
It is cut in two rounds so each half is buildable and testable: this one is the data layer only.

**Did (5 files, +553 lines, 10 hunks):**
- `scraper/ToolRegistry.kt` (new): `ToolSource`, `ToolDefinition` (+`toWireJson`), `ToolRegistry`
  (`definitions`, `wireJson`, `with`, `without`, `isEmpty`, `EMPTY`) and `ToolWire` (`appendToolDeclarations`,
  `parseOpenAiToolCalls`).
- `scraper/ToolApprovals.kt` (new): `ToolCall`, `ToolCallState` with exactly one value `AWAITING_APPROVAL`,
  `PendingToolApproval`, `ToolApprovalQueue`, `ToolCallSummary` (`describe`, `waitingLine`),
  `ToolCallAwaitingApprovalException`.
- `scraper/CompressionService.kt`: two defaulted constructor params (`tools`, `onToolCallPending`) so every existing
  call site still compiles, `payload` renamed to `payloadObject` so the tools array can be appended (`:865`), and the
  tool-call branch in the response parser (`:906`, `:917`).
- `ui/BrowserViewModel.kt`: the empty registry and the approval queue as fields, plus the two new arguments.
- `ToolCallingTest` (new, 7 tests).

**Decided:** inert by construction, and proved structurally rather than promised. The app registers `ToolRegistry.EMPTY`,
so `appendToolDeclarations` adds no `tools` field at all (not an empty array), so no provider is invited to call
anything. `ToolCallState` has one value and nothing transitions out of it. `ToolCallAwaitingApprovalException`
deliberately does not extend `IOException`, so the retry loop cannot re-ask a provider that already decided to call a
tool. A call that did arrive can only be recorded and can only raise that exception, which the existing summarization
failure surface shows once - the same sentence is not emitted from two places. Gemini's `parts[].functionCall` is not
parsed: with an empty registry it is unreachable, and an untested second parser is exactly what the standing rule
forbids.

**Not done:** no executor, no approval sheet, no approve/deny, no tool-result message back to the provider, no
permission-level store (`ToolPermission.kt` is ported with the sheet that reads it, in r244), no streaming
accumulator (waits on R03 streaming).

**Verification:** `:app:compileDebugKotlin` BUILD SUCCESSFUL in 50s, `:app:compileDebugUnitTestKotlin` BUILD
SUCCESSFUL, and the three affected classes green: `ToolCallingTest` 7, `ModelDiscoveryTest` 6, `CaptureIntentRulesTest`
10 - all 0 failures, 0 errors. Nothing about this round is visible on a device, by design; the next round is the
sheet that makes it visible.

## r242 — the model list comes from the provider, not from a constant — 2026-12-22

**State:** `SupportedModelsResult` was declared in `CompressionService` and never produced. The settings screen's
"Fetch Supported Models" button called `BrowserViewModel.fetchSupportedModels`, whose body echoed the configured
model string back, and its own comment said so. Every model id in the app was therefore a constant compiled into a
preset: a model a provider shipped after the build could not appear anywhere, and a model it retired could not
disappear.

**Why:** A picker that shows a constant is worse than no picker, because it looks like an answer. This is the first
row of the r242 comparison table (R01, PARTIAL) and the smallest gap that a person notices on the day it is closed.

**Did (4 files, +456 / -8):**
- `scraper/ModelDiscovery.kt` (new, 190 lines): `object ModelDiscovery` with `parseOpenAiModelList`,
  `parseGeminiModelList`, `resolve` and `dedupe`, plus `data class ModelResolution(models, usedModel,
  fromProvider, message)`. Pure `org.json` parsing, no Android and no OkHttp, so it is testable on the JVM.
  Accepts `{"data":[…]}`, `{"models":[…]}`, a bare array and Gemini's `models/<id>` form; drops blank ids,
  collapses case-insensitive repeats, drops Gemini entries whose `supportedGenerationMethods` lacks
  `generateContent` but keeps entries that omit the field.
- `scraper/CompressionService.kt`: `listModels(settings)` (`:287`) and `listModels(profile)` (`:314`) - OpenAI-
  compatible does `GET <base>/models` with the bearer header after stripping `/chat/completions`, Gemini REST does
  `GET <base>/v1beta/models` with `x-goog-api-key`. A non-2xx returns `Error("Model list refused (HTTP n): …")`,
  never an empty `Success`.
- `ui/BrowserViewModel.kt`: `fetchSupportedModels` rewritten to call `ModelDiscovery.resolve` (`:1030`); the stub
  body is gone.
- `ModelDiscoveryTest` (new, 122 lines, 6 tests).

**Decided:** discovery reports, it never rewrites a saved setting. A configured id that is not in the list is kept
exactly as typed and the line says so; silently switching it would be the same class of bug as the r237 Settings
Save. A provider that cannot list (web-tab mode, missing key, 404, empty body) keeps the configured model - or the
preset's - and reports one flattened line, e.g. `Model list unavailable (Model list refused (HTTP 404): not found);
keeping "kilo/auto"`. The hardcoded preset strings stay as fallbacks and placeholders, which is what that failure
path requires.

**Not done:** nothing calls discovery on its own yet - OmniRoute's `autoModelSyncTrigger` has no counterpart here, so
the list refreshes when the button is pressed. The catalog types discovery would eventually fill
(`ProviderDefinition`, `ProviderModelSpec`) are untouched.

**Verification:** the tree was confirmed green before the patch (compileDebugKotlin, compileDebugUnitTestKotlin and
CaptureIntentRulesTest all passed on the unpatched tree at 17:17), so a failure could not be blamed on it. After the
patch: `:app:compileDebugKotlin` BUILD SUCCESSFUL in 49s, `:app:compileDebugUnitTestKotlin` BUILD SUCCESSFUL,
`ModelDiscoveryTest` 6 tests, 0 failures, 0 errors (test-results XML `tests="6" failures="0" errors="0"`). What only a
device can confirm: that the picker's list actually refreshes from a live provider after the button press, and that
the one-line message fits the settings row without wrapping into a paragraph.

## r240-r241 — a Save press finishes what it started, and Settings becomes readable — 2026-12-22

**State:** Both Save bindings in the capture sheet called `downloadActiveTabAsMarkdown`, so a summarize press
finished as a raw `.md` in Documents with no summary anywhere. Separately, Settings had grown into one column of
sections whose titles described the code ("Compression · WebView · Scraper", "Transcript Capture") rather than the
work a person came to do.

**Why:** A file in Documents is indistinguishable from "it worked", which is how the summarize bug stayed invisible
for rounds. And a setting nobody can find is a setting that does not exist.

**Did:**
- `data/settings/CaptureIntentRules.kt` (new): `enum class CaptureIntent { SUMMARIZE, HANDOFF, DOWNLOAD }`,
  `data class CaptureSaveRoute`, and `object CaptureIntentRules` with `intentFor`, `saveRoute`,
  `publishesRawTranscript`, `menuLabel`, `hintVerb`, `instructionVerb`. Pure, so the dispatch is tested without a
  ViewModel, a WebView or a screen. Modelled on the platform's own `ActivityResultRegistry.register(key, contract,
  callback)` / `ActivityResultContract`: the request records its key when it starts, and the registry dispatches on
  that key instead of guessing from the button that finished it.
- `BrowserViewModel`: `saveManualCapture()` reads the session's intent and dispatches through `saveRoute`; the two
  capture entries record `CaptureIntent.DOWNLOAD` and `CaptureIntent.SUMMARIZE`; `publishesRawTranscript` gates the
  raw write, so the summarizer turn publishes nothing.
- `BrowserScreen`: both Save bindings now call `viewModel::saveManualCapture` (`:279`, `:417`) instead of
  downloading directly; the top-bar capture item and the hint pill take their wording from `menuLabel` /
  `hintVerb` / `instructionVerb`.
- `model/AiTab.kt`, `ui/components/BrowserBars.kt`: the small wiring those labels need.
- `SettingsScreen`: sections regrouped under work-shaped titles - "Summary" (summarizer tab, API profiles in
  priority order, sizes, cooldowns) with one plain line of description per section - replacing "Transcript
  Capture" and "Compression · WebView · Scraper". 1183 -> 1272 lines.
- `CaptureIntentRulesTest` (new).

**Decided:** Only an explicit Download press may write a raw file to Documents; every other press continues the work
it started. A transfer press still publishes the raw transcript, because the raw file is half of what the other
provider is handed.

**Not done:** neither round got a NOTES entry when it shipped. This one was written from the tree diff at 17:14 on
the day of shipment, which is why it quotes no test counts.

**Verification:** the r241 tree was compiled and shipped as `multiai-r241.zip` with `multiai-r241.apk` at 04:48.
What only a device can confirm: that a summarize Save now yields a summary and no file in Documents, and that the
two renamed Settings sections read correctly on his screen.

## r239 — the summarizer tab picker
State: r238 made summarization actually run, but the tab it runs in was the constant "deepseek-1", so a user without that tab got a clear error and no way to fix it.
Why: an error a person cannot act on is a dead end, and this one blocked the feature the whole compression path exists for.
Did: data/settings/SummarizerTabChoices.kt (pure rules: build, storedTabIsClosed, buttonLabel, closedTabHint), a picker above the API Summarization section in SettingsScreen (a button showing the chosen tab's label, a two-line dropdown of open tabs, one hint line), the value written through r237's copy-merge so Save cannot reset the other fields, and BrowserScreen passing the open tabs in. New test class SummarizerTabChoicesTest, 8 tests.
Decided: a stored tab that is closed is appended as its own row marked "(not open)" rather than dropped or silently replaced - reopening it restores the choice with nothing to redo, and summarization still stops with r238's error naming it. Picking a tab does not change summarizationMode: a picker that silently switched modes would be the same class of bug as the old Save.
Not done: nothing outstanding here; the picker and the delegate agree on the id by construction.
Verification: assembleDebug BUILD SUCCESSFUL; SummarizerTabChoicesTest 8 and CompressionServiceTest 16 passed. What only a device can confirm: that the dropdown anchors and scrolls inside the settings column on his phone, that the two-line rows are legible, and that the id the picker stores is the exact string runSummarizerTurn looks up in the tab map.

## r238 — the summarizer is wired, so summarization can run for the first time — 2026-12-20

**State:** `BrowserViewModel` implements `CompressionService.WebTabSummarizerDelegate` and the compress call passes it,
so the web-tab summarizer has an implementation instead of throwing. The quick-summary dialog can now hand its brief to
another provider.

**Why:** r237 fixed the reporting around the failure; this fixes the failure. `compressTranscript` was called with no
delegate, `compressViaWebTab` threw "Web-Tab AI summarizer is not available in this context", and the reader half of
the feature (assistant-bubble reader, streaming check, echo guard) was written and called by nothing outside tests. The
summarizer had never run in a shipped build.

**Did (two files, 415 added lines):**
- `BrowserViewModel` implements the delegate. `summarizeViaWebTab` and `summarizeViaWebTabWithTranscriptFile` funnel
  into one `runSummarizerTurn`: resolve the tab from `settings.summarizerTabId` (and name the open tab ids when it is
  not open), make it the active tab for the duration and restore the previous one in `finally` - a paused WebView does
  not lay out, so a background composer can never pass the ready check - then ready-check, inject, verify with one
  retry, click, and poll the streaming check plus the assistant-bubble reader until completion, with the sent prompt as
  the echo guard. Every exit is an `IllegalStateException` naming the tab and the step; nothing returns null and the
  source transcript is never passed off as a summary.
- `summarizeViaWebTabWithTranscriptFile`: attaches the markdown through the existing native chooser when asked, falls
  back to the inline prompt when the page refuses the file, and says which happened.
- `QuickSummaryDialog`: a "Transfer to another provider" action and `BrowserViewModel.transferFromQuickSummary()` that
  opens the target picker from `latestHandoffReady`, so the summarize-only path is no longer a dead end.
- When the summarizer tab is the tab being summarized, the thread is kept instead of navigated to a fresh chat.

**Decided:** reuse the existing scripts as the single source of DOM truth; change only the join. The summarizer tab
becomes visible while it works, because WebViewPool has no "resume without showing" path and inventing one would fight
the host's own visibility sync.

**Not done:** there is still no way in Settings to choose the summarizer tab - the value is the constant
`deepseek-1`, so a user without that tab gets a specific error naming the open tabs but cannot fix it from the UI. That
needs a dropdown over the open tab ids passed into SettingsScreen, and it must write through the r237 copy-merge block.

**Verification:** `:app:compileDebugKotlin` and `:app:assembleDebug` BUILD SUCCESSFUL; `:app:testDebugUnitTest --tests
com.multiai.browser.CompressionServiceTest` green. Not verified on a device, and the honest limits: the bubble reader
has only ever run against fixtures, not a live provider DOM; whether each provider's send button is found, whether 900ms
after `loadUrl` is enough before the first ready check, and whether 240s covers the longest transcript are all unknown
until he tries it.

## r237 — a failed summary no longer looks like a saved chat, and Save stops wiping the summarizer — 2026-12-20

**State:** the transcript reaches Documents only after a summary exists; the Settings screen no longer resets the
fields it does not show; and a target that refuses the raw .md attachment still receives the brief.

**Why:** he reported at 22:18 that summarization and cross-provider handoff "saved the chat on my phone instead of
moving it". The transfer half is real code and was never the problem. Three defects made the whole feature look like
a file save:

1. `runExtractAndCompress` published the raw transcript to `Documents/MultiAI` **before** calling the summarizer, so
   any summarization failure left a file in Documents and nothing else - a literal description of what he saw.
2. `SettingsScreen`'s Save rebuilt `CompressionSettings(...)` from the seven form fields, so every Save reset
   `summarizationMode` to its default and wiped the top-level `baseUrl`, `apiKey`, `modelName`, `providerFormat` and
   `summarizerTabId`. The summarizer's own configuration could not survive a visit to Settings.
3. `transferHandoffToTarget` threw when the target would not take the raw .md, which aborted the whole transfer
   before the brief was injected. The attachment is the optional half of the handoff.

**Did:**
- `SettingsScreen`: `onSaveSettings(currentSettings.copy(...))` instead of a fresh object, with the reason in place.
- `BrowserViewModel.runExtractAndCompress`: internal export stays where it was, the Documents publish moves after
  `compressTranscript` succeeds (`publishedRawExport`), reusing the same timestamp so there is one file, not two.
- `BrowserViewModel.transferHandoffToTarget`: a failed attachment now says so and rebuilds the prompt with
  `attachRawMd = false`, then continues to injection instead of throwing.

**Decided:** fix the reporting and the settings wipe now; do not pretend the summarizer works. It still does not run
in a shipped build - `summarizationMode` defaults to `WEB_TAB_SUMMARIZER` and `compressTranscript` is called without a
`WebTabSummarizerDelegate`, so `compressViaWebTab` throws "Web-Tab AI summarizer is not available in this context".
Wiring that delegate is the next round and the real fix; everything it needs (ready-check, inject, click, streaming
check, assistant-bubble reader, echo guard) already exists in `CompressionService` and is used by nothing outside
tests.

**Not done:** the delegate wiring, the "transfer to another provider" action on the quick-summary dialog, and the
Roo-Code-shaped changes (summary as a first-class message with lineage, condense at a token threshold) which are
design work, not a patch.

**Verification:** `:app:assembleDebug` BUILD SUCCESSFUL; `:app:testDebugUnitTest --tests
com.multiai.browser.CompressionServiceTest` green. Not device-tested - and the honest limit of that verification is
that those 16 tests pass a fake delegate and a fake page, which is exactly why they stayed green while the product
path never executed.

## r236 — the debug APK is now small enough to actually deliver — 2026-12-20

**State:** `:app:assembleDebug` produces a 20 MB APK instead of 63 MB, so it goes through the Telegram bot (50 MB
limit) as a direct file instead of a link that expires in an hour.

**Why:** the APK was 63 MB of which 65 MB was dex in eleven classes*.dex files, stored uncompressed by AGP's default
packaging. It could not be delivered on Telegram at all; the 02:28 tmpfiles link lived about an hour and he never
confirmed receiving it. An app that cannot reach the phone cannot be tested, so this outranks any feature round.

**Did:** `packaging { dex { useLegacyPackaging = true } }` in `app/build.gradle.kts`. Dex is deflated inside the APK
again. No code change, no dependency change, no behaviour change beyond install time.

**Decided:** not minification. Enabling R8 on debug would change what he is testing (different code from the release
path) and this box OOMs on R8 anyway; compressing the dex keeps the exact same bytecode he would otherwise get.

**Not done:** release builds are unchanged and still go through his CI.

**Verification:** `:app:assembleDebug` BUILD SUCCESSFUL, APK 63 MB -> 20 MB, dex entries confirmed deflated in the
archive listing. Not installed on a device here.

## r235 — the shipped tree can build again: the Gradle wrapper is back — 2026-12-20

**State:** the project carries `gradlew`, `gradlew.bat` and `gradle/wrapper/gradle-wrapper.jar` again, pinned to
Gradle 8.10.2, and `./gradlew :app:assembleDebug` runs from the tree as shipped.

**Why:** the zips this project has been delivered in since r229 contain `gradle/wrapper/gradle-wrapper.properties`
and nothing else from the wrapper: no `gradlew` script, no `gradlew.bat`, no `gradle-wrapper.jar`. I checked the
archive that went out as r234 - 217 files, one of them from `gradle/wrapper/`. So the source he has cannot be built
with the command the project documents, and a CI job that expects `./gradlew` has nothing to run. Every round in this
project has been built here by borrowing another tree's wrapper, which is exactly why the gap went unnoticed: the
builds succeeded, the archive was still incomplete.

**Did:**

- Added `gradlew` and `gradlew.bat`.
- Added `gradle/wrapper/gradle-wrapper.jar`.
- `gradle/wrapper/gradle-wrapper.properties` now names `gradle-8.10.2-bin.zip` instead of 8.9, so the wrapper, the
  jar and the Gradle version this project is built with here are the same three things.

**Decided:** the wrapper is committed rather than left to the environment. It is the only file set that makes
"clone and build" true, and it is what the CI expects.

**Not done:** no application code changed in this round, and the capture path is untouched, as it has been since r224
while his device report is outstanding.

**Verification:** `./gradlew :app:assembleDebug` ran from the project root with the new wrapper and finished
`BUILD SUCCESSFUL`. The compile itself was up to date from the previous build, so what this round proves is that the
wrapper resolves and drives the build, not that the sources compile from cold.

## r234 — the tab strip follows the open tab, and "+" stays reachable — 2026-12-19

**State:** the bottom provider strip scrolls itself to the tab that is actually open, and the add-account button
sits outside the strip so it is always on screen.

**Why:** both are holes r232 opened when it turned the bar into a `LazyRow` at his request ("فعل السكرول لهم").
A strip that only moves under the finger leaves the open tab off-screen: with six accounts the bar shows three
tabs, the live one is somewhere to the right, and nothing on screen says which account he is looking at. And the
"+" was the last item *inside* the strip, so once the tabs overflowed it scrolled off the right edge — adding a
seventh account meant discovering that the bar scrolls at all.

**Did:**

- `BottomAiNavigationBar` — a remembered `LazyListState`, and a `LaunchedEffect` keyed on the active tab and the
  tab count that scrolls to the open tab only when it is not already fully visible. Selecting a tab, adding one,
  or coming back to a tab that sits past the right edge now brings it into view; when it is already visible
  nothing moves, so the bar does not drift under a finger that is using it.
- The `FilledTonalIconButton` for "add account" is a sibling of the `LazyRow` inside a `Row` now, not an item in
  it. The strip takes `weight(1f)`; the button keeps its own width and never scrolls away. The navigation-bar
  inset moved from the strip to the row, so the pinned button gets the same bottom padding the tabs had.

**Decided:** scroll only when the active tab is not fully visible, rather than scrolling on every change of
selection. A bar that re-centres itself on every tap moves under the thumb, and with three or four tabs everything
already fits, so the honest rule is "bring it into view only if it is out of view".

**Not done:** the strip does not auto-scroll while a cooldown badge appears on an off-screen tab. Nothing asks for
that and a bar that moves on its own is worse than one that waits.

**Verified:** `:app:assembleDebug` succeeded. Not run on a device.

## r233 — the multi-provider comparison is gone — 2026-12-18

**State:** the fan-out feature is removed: its menu entry, its prompt dialog, its comparison dialog, its view-model
state and functions, the `FanOutAnswer` model, the `ACTION_SEND` share target that fed it, and the "ask about the
selected text" entry that opened the same box.

**Why:** his message at 23:23: "شيل مقارنة الردود بين اكثر من مزود من التطبيق، مش عمليه". Two rounds of hardening went
into making it work and he still does not use it, which is the answer that matters.

**Did:** removed across `BrowserBars`, `BrowserScreen`, `BrowserViewModel`, `AiTab` and the manifest. Two functions the
second-opinion feature depends on were kept deliberately: `sendPromptToTab` and `readTranscriptForCompare`. Both were
originally written for fan-out and both are what r217 uses to fill a composer and read an answer back.

**Decided:** "ask about the selected text" goes with it rather than being re-pointed. It existed only to put the
selection into the fan-out box, and the honest replacement is to send it to the tab you are looking at, which is a
different feature and not one he asked for. If he wants it back, that is the version to build.

**Not done:** nothing else about second opinion changed.

**Verified:** `:app:assembleDebug` succeeded after the removals. Not run on a device.

## r232 — the bottom tab strip scrolls, the dark-mode flicker, and one Settings switch gone — 2026-12-18

**State:** provider tabs keep their own width and scroll in the bottom bar; the forced dark mode is applied once per
page instead of on every event; the auto-scroll switch is gone from Settings.

**Why:** his message at 23:23, three items:
"لما بفتح اكثر من مزود بيتزاحموا في شريط المزودين اللي تحت، فعل السكرول لهم"
"الدارك مود فيه مشكله مع صفحة زي كوين بتفضل ترعش بتفتح وتغمق وتفتح وتغمق"
"وبما انك كده كده حاطط خيار السكرول التلقائي في اللسته الجانبيه فملوش لازمه وضع زر تفعيل في الاعدادات شيله"

**Did:**

- `BottomAiNavigationBar` — a `LazyRow` of hand-built tab items instead of `NavigationBar` + `NavigationBarItem`.
  The bar distributed width across its children, so a fifth or sixth account was squeezed and overlapped the ones
  beside it; a LazyRow measures each item at its own width and scrolls when they do not fit.
- `buildDarkModeInjectionScript` — a `__multiaiDarkApplied` marker, so the second and hundredth call on the same page
  do nothing. The script is re-sent on every resume and page event, and a site whose own script rewrites the theme
  (Quora) fought it class by class: dark, light, dark. That loop is the flicker. Turning dark mode off clears the
  marker.
- `SettingsScreen` — the "Auto-Scroll While Capturing" card is removed; the switch in the side menu is the one that
  stays, as he said.

**Decided:** the setting itself stays in `CapturePreferences` and keeps working from the side menu. Only the second
control is gone, so nothing about how a capture behaves changed.

**Not done:** the fan-out comparison removal he asked for in the same message is next; it touches the view model
state, the dialog, the menu entry and the share-target path, and I did not want it in the same build as three
unrelated fixes.

**Verified:** `:app:assembleDebug` succeeded. Not run on a device.

## r231 — the merge offer was matching the provider, not the conversation — 2026-12-18

**State:** the r230 offer only appears when the earlier capture is the same conversation, identified by URL with the
query and fragment stripped, or by page title when neither side recorded a URL. The r226 picker labels each candidate
with its conversation title, and a merged file names both sources in its header.

**Why:** raised against r230 as a correctness risk, and it was one. r230 matched on `providerId` alone. On an app built
for several tabs and accounts on one provider, the "earlier capture" could be an entirely different chat — two ChatGPT
conversations share a provider and nothing else. Joining them would produce a single file that reads as one
conversation, in the artifact whose whole job is fidelity, and it could be handed off later as that conversation.

**Did:**

- `BrowserScreen` — the automatic offer now requires the same conversation key: `sourceUrl` with query and fragment
  removed, or the page title when no URL was recorded.
- The r226 picker shows each candidate's page title, date and turn count, because a date and a turn count cannot tell
  two chats apart and the wrong pick is invisible until the merged file is read.
- `mergeSavedTranscripts` writes both source titles into the merged header, so an explicit cross-chat merge (which the
  picker still allows on purpose) is recorded rather than silent.

**Decided:** the explicit picker stays per-provider. There the user is choosing by hand with the title in front of him,
and narrowing the list would hide captures he may deliberately want side by side. Only the automatic offer needs a
guard, because it makes the choice for him.

**Not done:** no device test. The same-conversation key depends on `sourceUrl` being recorded per capture, which it is
(`sourceUrl = session.sourceUrl` in both capture paths).

**Verified:** `:app:assembleDebug` succeeded.

## r230 — after a save, the choice he asked for — 2026-12-18

**State:** when a capture is saved and an earlier capture of the same provider exists, a dialog asks whether to join
them. "Join them" runs the r226 merge; "Keep separate" leaves both files as they are.

**Why:** his message at 15:18: "هو هيخير انه يكمل علي ملف قديم ان كان موجود او يعمل ملف جديد". The capture itself is
untouched either way, so the choice belongs after the save, where the file is already safe on disk.

**Did:** `BrowserScreen` watches `savedTranscripts`; when the newest id changes and an earlier transcript from the same
provider exists, it offers the merge. The dialog names the earlier capture's date and turn count so the choice is
informed rather than blind.

**Decided:** after the save, not before the capture. Asking first would sit between him and the thing he wanted, and a
wrong answer there costs a capture; asking after costs nothing, because both files already exist.

**Not done:** "join" produces a third file and leaves the two sources, exactly as r226 does. A destructive
replace-in-place is the one operation here that cannot be undone, and nothing he asked for needs it.

**Verified:** `:app:assembleDebug` succeeded. Not run on a device.

## r229 — saved chats go to Documents/MultiAI — 2026-12-18

**State:** a saved transcript is published into `Documents/MultiAI` on the phone, and below API 29 the app asks for
the storage permission it needs to write there.

**Why:** his message at 15:19: "خلي البرنامج يطلب صلاحيات التخزين ويعمل لنفسه فولدر في documents وينزل الشاتات هناك".
Before this, a manual capture was written to internal storage only (`publishToDownloads = false` on the capture path),
so a saved chat existed nowhere he could open from a file manager.

**Did:**

- `TranscriptExporter.writeTextToPublicDocuments` — API 29+ inserts through `MediaStore.Files` with
  `RELATIVE_PATH = Documents/MultiAI` and no permission at all; below 29 it writes the folder directly.
- `exportFile` now publishes there instead of Downloads, so transcripts and handoff briefs both land in the same
  folder.
- The manual-capture path publishes (`publishToDownloads = true`); it was the one path that did not.
- `BrowserScreen` asks for `WRITE_EXTERNAL_STORAGE` once on API 28 and below only. The manifest already declared it
  with `maxSdkVersion="28"`.

**Decided:** Documents, not Downloads. Downloads is where a phone dumps what the browser fetched; Documents is where a
person looks for a file they made, and these are his.

**Not done:** the folder is not offered as a SAF picker, so the location is fixed. On API 28 with the permission
denied the write fails and the transcript still exists in internal storage, which is what the export button uses.

**Verified:** `:app:assembleDebug` succeeded. Not run on a device.

## r228 — full review: the last two seconds of a capture were still being lost — 2026-12-18

**State:** one defect found and fixed. The rest of the tree passed the review checks below unchanged.

**Why:** his order at 15:31: review the whole codebase, compare it with other projects, fix what is certainly wrong,
then send the full source.

**The defect.** r224 made the page buffer any turn it could not hand to the write bridge, and the polling loop drains
that buffer every two seconds. `finishManualCapture` never drained it. Whatever the page buffered between the last
poll and the moment he pressed Save was closed out of the session and lost, which is exactly the failure r224 exists
to prevent, in a two-second window at the end of every capture. One drain now runs before the stop script.

**What the review checked:**

- `:app:assembleDebug` clean, no compiler warnings.
- `:app:testDebugUnitTest` — 228 tests, 0 failures.
- No `TODO`, `FIXME`, `XXX` or `HACK` anywhere in `app/src/main`.
- Every feature shipped from r214 to r227 has a reachable entry point: fan-out dialog, second opinion, share target
  (manifest `ACTION_SEND` filter plus the handler in `MainActivity`), selected-text ask, auto-scroll with its
  Settings switch, capture pill and its menu entry, merge button and picker, model of the capture paths above.
- The capture path was diffed against my own r150, r170, r190 and r191 archives earlier today; it is identical apart
  from the rounds I shipped since.

**Decided:** fix only what could be shown to be wrong. The review found no dead switch, no unreferenced feature and
no duplicate registration, and inventing changes on a tree this size is how working behaviour gets broken.

**Not done:** nothing here was run on a device. Android Lint cannot run on this box.

**Verified:** assembleDebug ok, 228/0/0.

## r227 — the write bridge is wired again before every capture — 2026-12-18

**State:** `startManualCapture` removes and re-adds `TranscriptStreamBridge` on the tab's current WebView before
installing the capture script.

**Why:** r223's diagnostic reported the bridge missing from the page, and r224 made the capture survive that. Both
left the cause in place: the interface is bound to one WebView instance, and a tab that was reloaded or moved onto a
new instance loses it. Every turn then took the buffered path, which costs an extra JS round trip every two seconds
and can only write what the page held at the last poll.

**Did:** `removeJavascriptInterface` then `addJavascriptInterface` on the current instance, unconditionally, before the
renderer install. Removing first makes the add a fresh registration rather than a second one.

**Decided:** no reload. Re-adding is enough on a live instance; forcing a page reload would throw away the
conversation position, which is the one thing a capture depends on.

**Not done:** the "continue in an existing file or start a new one" choice he asked for, and the Documents folder with
storage access, are still open.

**Verified:** `:app:assembleDebug` succeeded. Not run on a device.

## r226 — two captures of one conversation become one file — 2026-12-18

**State:** the saved-briefs archive can join two captures of the same provider into one transcript, with the turns
that appear in both kept once and the order taken from both files together.

**Why:** his message at 15:18, after r225 made a mid-scroll save possible: a conversation saved twice leaves two
partial files, and neither is a superset of the other. He asked for the merge and rejected appending the second file
to the first.

**Did:**

- `TranscriptMerger` — splits an assembled transcript back into turn bodies, keys each on its whitespace-stripped
  text, and merges the two sequences with a longest-common-subsequence pass. A turn both files hold is a fixed point
  and turns only one file holds are placed relative to those points, so an older capture's turns land above the
  newer capture's rather than after them. Turns are renumbered and the header says the file is a merge.
- `BrowserViewModel.mergeSavedTranscripts` — reads both files, merges, writes a new file, inserts a new transcript
  row. The two source files are left alone: a merge that reads badly can be ignored instead of reconstructed.
- `SavedBriefsArchiveDialog` — a "Merge with another capture of this provider" button on a row, shown only when such
  a capture exists, opening a picker of the same provider's other captures, newest first.

**Decided:** a new file rather than an overwrite. The merge is the one step here that can silently reorder a
conversation, so the original two stay readable next to the result.

**Not done:** the "continue in an existing file" option he asked for afterwards is not in this round, and neither is
re-attaching the write bridge before a capture starts. Both are next.

**Verified:** `:app:assembleDebug` succeeded. Not run on a device.

## r225 — save the capture from the middle of the scroll — 2026-12-18

**State:** the capture pill saves on a tap at any point, not only at the top. Its subtitle reads "N turns · tap to
save" while scrolling, and the overflow menu carries "Save Captured Chat (N turns)" for the same action.

**Why:** his message at 14:43: "ضيف امكانية حفظ الشات في منتصف السكرول … يعني مش لازم اطلع لل top". The old behaviour
was deliberate — the pill's own comment said saving early is a decision rather than an accident — and it is wrong for
a long conversation, where reaching the very top can mean hundreds of scroll steps for turns that are already on disk.

**Did:**

- `ManualCaptureHint` — the tap is enabled whenever there is something to save (`turnCount > 0` or the top was
  reached or the capture stalled), and the subtitle says so.
- `BrowserBars` — a menu entry while a capture is running, because the pill is a small target on the edge of the
  screen and the menu is where every other action lives.
- `BrowserScreen` — passes the capture state and the same save action to the bar.

**Decided:** with nothing captured the tap stays disabled. A save that reports "saved nothing" is worse than a tap
that does not respond, because the user cannot tell the two apart.

**Not done:** not run on a device. The mid-scroll save ends the capture, as the at-the-top save always did; continuing
after a save would be a second capture session, and nothing here asks for that.

**Verified:** `:app:assembleDebug` succeeded.

## r224 — a capture no longer loses turns when the Java bridge is gone — 2026-12-18

**State:** the capture script keeps every rendered turn it cannot hand to `TranscriptStreamBridge`, and the polling
loop writes those buffered turns from Kotlin. A capture survives a page reload or a replaced WebView.

**Why:** his screenshot at 14:38, the message r223 added: "The page counted 44 turns but none reached the file, and the
write bridge was missing from the page." That is the whole failure in one line. The page rendered 44 turns, the
interface that writes them was not there, and the script's `try { TranscriptStreamBridge.onTurn(...) } catch` swallowed
the ReferenceError — the count had already been incremented, so the pill said 44 and the file stayed empty. The
interface is bound to one WebView instance, so a reload or a replaced instance removes it mid-capture.

**Did:**

- `TranscriptExtractor` — `state.pending` buffers a turn whose delivery failed (up to 500, with a dropped counter),
  the bridge call is guarded by an existence check, and `buildManualCaptureDrainScript()` returns and clears the buffer.
- `BrowserViewModel.startManualCapturePolling` — drains on every poll through `drainBufferedTurns`, which writes each
  turn with `transcriptStreamBridge.onTurn(...)`, the same call the bridge would have made.

**Decided:** the bridge stays the fast path when it exists. Buffering every turn would double the payload across the
JS boundary for the common case to protect the rare one.

**Not done:** not run on a device. If the bridge is present, nothing changes; the new path only runs when it is not.

**Verified:** `:app:assembleDebug` succeeded.

## r223 — a failed capture says which side failed — 2026-12-18

**State:** when a manual capture saves nothing, the message now carries two facts: how many turns the page itself
counted, and whether the write bridge was still present in the page. Three different failures used to produce one
sentence.

**Why:** his report at 14:10 and 14:20: capture returns 0 turns on every provider he tried, and "حتي لو لقي turns
بيكتب انه ملقاش حاجه" — the pill counts turns and the save still reports nothing. I diffed the capture path against
my own zips r150, r170, r190 and r191: `startManualCapture`, `finishManualCapture`, the polling loop, the stream
bridge and the whole extractor are byte-identical to now, so this is not a regression I introduced in a later round.
The save path reads a file the page writes through a JavaScript interface; a reload or a replaced WebView takes that
interface away and the page keeps counting into nothing, which is the shape his sentence describes.

**Did:** `finishManualCapture` asks the page whether `TranscriptStreamBridge` is reachable and reads the page's own
`captured` count from the stop script, then composes the failure sentence from both. Nothing else changed.

**Decided:** report before repairing. Re-attaching the interface is the obvious next step, but attaching it after the
fact does not bring back the turns the page already counted and dropped, so the first job is to learn which side is
empty. A fix aimed at the wrong side would look like progress and change nothing.

**Not done:** no repair yet. Nothing here was run on a device; the numbers are what the next attempt will show.

**Verified:** `:app:assembleDebug` succeeded.

## r222 — a site with no profile is no longer scraped with ChatGPT's selectors — 2026-12-18

**State:** `assets/scraper_profiles.json` carries a sixth profile, `generic`, and `getProfile` falls back to it
instead of to `config.profiles.first()`.

**Why:** his report at 13:45 with a Meta AI screenshot: "Manual capture saved nothing: no turns were captured", and
"غالبا ما عادش بيحفظ الشات لاي مزود اساسا". The measurement on that screen worked (1.2k / 25k chars), so the page was
readable and the turns were the part that failed. Auditing the profiles explains it: 21 presets, **five** profiles —
chatgpt, claude, gemini, deepseek, duckai. `getProfile` ended with `?: config.profiles.first()`, which is ChatGPT, so
every one of the other sixteen sites (Grok, Perplexity, Copilot, Le Chat, Qwen, Kimi, Z.ai, Poe, You, Pi, HuggingChat,
Cerebras, OpenRouter Chat, Meta AI, Phind, v0) was scraped with `article[data-testid^='conversation-turn-']` and found
nothing. The same fallback also handed those sites ChatGPT's composer selectors on the injection path.

**Did:**

- `scraper_profiles.json` — a `generic` profile with empty `hostPatterns` (so it can never host-match) and the broadest
  container patterns real chat UIs agree on: `[data-message-author-role]`, `[data-role='user'|'assistant']`,
  `[data-testid*='message']`, `article`, `[class*='message']`, `[class*='turn']`, plus matching user/assistant and
  composer selectors.
- `getProfile` — the fallback is the generic profile; `profiles.first()` survives only for a config with no generic
  entry at all.

**Decided:** no per-site profiles written blind. Sixteen sets of selectors invented without opening the pages would be
exactly the plausible-but-wrong change he told me not to make. The generic profile is a real improvement over ChatGPT's
selectors on every one of those sites, and a provider that still fails needs its own profile measured from its page.

**Not done:** nothing here was checked against a live page — no network, no device. Whether `article` or
`[class*='message']` over-matches on a given site is unknown; the extractor's duplicate handling is what absorbs it.

**Verified:** `:app:testDebugUnitTest` (228 tests, 0 failed) and `:app:assembleDebug` succeeded; the JSON parses with
six profiles.

## r221 — any tab can be closed, and a topic can be deleted — 2026-12-18

**State:** "Close Account Slot" in the overflow menu now appears for every tab except the last one, so a web account he
added can be removed. The selected topic chip carries an X that deletes that topic, and the X disappears when only one
topic is left.

**Why:** his message at 13:40, two questions: how to delete the providers added at the bottom, and how to delete a
topic he made. Both answers were "you cannot". The close action existed but was hidden for every tab whose id ends in
"-1" — the first slot of each preset, which is every web account he adds — and topic deletion did not exist at all,
although `TopicDao.deleteById` was already there.

**Did:**

- `BrowserScreen` — `canCloseActiveSlot` is now `orderedTabs.size > 1`; the `-1` exclusion is gone.
- `BrowserViewModel.deleteTopic` — refuses when one topic is left, otherwise drops it from the state, moves the active
  topic when the deleted one was active, and deletes the row on IO.
- `BrowserBars` — `onDeleteTopic` on the topic row, rendered as a trailing X on the selected chip only.

**Decided:** no confirmation dialog. A topic holds a slot and a chat URL, not a conversation — the chats live in the
provider tabs — so the loss is a bookmark, and a dialog for a bookmark is friction he did not ask for.

**Decided:** the X sits on the selected chip rather than on every chip. One affordance, on the thing he is looking at,
instead of a row of tiny targets that get tapped by accident while scrolling horizontally.

**Not done:** not verified on a device. The build is the evidence.

**Verified:** `:app:assembleDebug` succeeded.

## r220 — full review: two real defects found and fixed — 2026-12-18

**State:** a pass over the whole app looking for defects that are certain rather than suspected. Two were, both in code
added tonight, and both are fixed. Nothing else was changed.

**Why:** his message 167201712: "اعمل مراجعه شامله للبرنامج … وما تغيرش حاجه الا لما تكون متاكد من وجود خطا فيها".

**Did — defect 1 (r219, `SELECTED_TEXT_SCRIPT`):** the script returned `JSON.stringify(selection)`, and
`evaluateJavascript` JSON-encodes its result again, so one unwrap in Kotlin left the quotation marks inside the string.
Every "ask about selected text" question would have carried the selection wrapped in quotes. The script now returns the
raw string and the single unwrap yields the text.

**Did — defect 2 (`sendPromptToTab`, used by r214 fan-out and r217 second opinion):** it believed the injector's own
answer and clicked send once without reading the box back. The transfer path in this same file documents why that is
wrong — a rich editor applies the value a tick later, so the injector's early read can be too early — and it therefore
verifies, retries once, then clicks send up to four times until the script reports `submitted`/`clicked`. A fan-out
could have reported "sent to N tabs" for text that never landed. `sendPromptToTab` now runs that same sequence.

**Checked and found clean:** a clean `:app:compileDebugKotlin` (3 warnings: one smart-cast condition that Kotlin
requires, one deprecated icon, one daemon notice); `:app:testDebugUnitTest` 228 tests, 0 failed, 0 skipped;
`:app:assembleDebug`; no duplicate preset ids or home URLs across the 21 accounts and every URL https; no Kotlin `!!`
anywhere in main sources; `removeAccountSlot` refuses to close the last tab, so `activeTab` cannot fall back onto an
empty map.

**Not done:** Android Lint cannot run on this box — the Gradle daemon is killed during `:app:lintDebug` (2 GB, same wall
as R8). No device, so nothing visual was verified. The review is a reading plus build-and-test pass, not a runtime one.

**Verified:** `:app:compileDebugKotlin`, `:app:testDebugUnitTest` (228/0), `:app:assembleDebug`.

## r219 — ask about the text selected in the page — 2026-12-18

**State:** the overflow menu has "Ask About Selected Text". It reads whatever is selected in the active page, and
opens the fan-out box with that text already in the question, so the user picks which tabs answer and nothing is sent
by itself.

**Why:** his message 167128786 picked the third of the candidates I offered at 01:01 — selecting a paragraph and
asking about it was the one thing the browser still made him do by hand.

**Did:**

- `BrowserViewModel.askAboutSelection` — reads `window.getSelection()` from the active tab and opens the fan-out box
  with a review instruction plus the selected text.
- `BrowserViewModel.decodeSelectedText` — `evaluateJavascript` returns a JSON string literal, so the quotes are undone
  in one place instead of being compared against a hand-stripped string.
- `BrowserBars` / `BrowserScreen` — the menu entry and its wiring.

**Decided:** it opens the fan-out box instead of sending. Same reason as the share target: the selection says what to
ask about, not which model should answer.

**Not done:** verified by compiling only; nothing was selected here. A page that puts its text in a shadow root or an
iframe the app cannot read returns an empty selection and says so.

**Verified:** `:app:assembleDebug` succeeded.

## r218 — the app scrolls the conversation while it captures — 2026-12-18

**State:** the overflow menu has "Auto-Scroll Capture (Collect This Chat)", and Settings has a switch that turns the
whole thing off. Pressing it starts the manual-capture session, walks the page to the top on a timer, then finishes
through the ordinary extraction path — so the transcript file, the compression and the handoff are the ones the
second press of a manual capture already produces.

**Why:** his message 167128786 picked the first of the candidates I offered at 01:01, and it answers his own objection
to export-all-tabs at 167107479: "مش كل التابات هتدعم سحب الشات فيه منهم بيحتاج سكرول". The app already captured one
turn at a time as the page moved; what it lacked was the hand doing the moving.

**Did:**

- `BrowserViewModel.startAutoScrollCapture` — starts the capture if there is none for this tab, drives it, then calls
  `runExtractAndCompress`, which is the same entry point the Save press uses.
- `BrowserViewModel.driveAutoScroll` — one upward step per call on `window.__multiAiManualCapture.scroller`, the
  element the capture script already resolved, so the app scrolls exactly what the observer is watching. Stops on two
  consecutive "at top" reports (one can be read mid-layout), on 240 steps, or when the page stops answering.
- `data/settings/CapturePreferences.kt` — the setting, in its own preferences file, default on.
- `BrowserUiState.autoScrollCaptureEnabled`, `BrowserViewModel.setAutoScrollCaptureEnabled`, the guard in
  `startAutoScrollCapture`, and the switch in `SettingsScreen`.

**Decided:** the setting is a preference, not a per-run choice. It is a way of treating the page, like dark mode, and
it does nothing unless a capture is asked for.

**Decided:** the step ceiling exists so a page that never reports the top still ends and saves what it collected. A
capture that runs forever is worse than a short one.

**Not done:** verified by compiling only. The 380 ms step and the 240-step ceiling are judgement, not measurement; a
very long conversation could need more steps, and a slow page could lose turns between steps.

**Verified:** `:app:assembleDebug` succeeded.

## r217 — a second tab reviews this tab's answer — 2026-12-18

**State:** the overflow menu has "Second Opinion (Critique This Tab)". It reads the answer in the tab that was open,
then sends that answer to another tab the user picks, with one instruction: name what is wrong, what is unsupported
or invented, what is missing, and what you would answer differently. The critic replies in its own tab; nothing comes
back here and nothing replaces the original answer.

**Why:** his message 167107479: "كمل الاول" — the first of the three candidates I offered at 00:52, and the one that
tells him which of twenty-one models is actually wrong rather than which is more agreeable.

**Did:**

- `BrowserUiState` — the dialog, the source tab, the picked critic tab, and a sending flag.
- `BrowserViewModel.openSecondOpinionDialog` / `selectSecondOpinionTarget` / `submitSecondOpinion` — the source is the
  active tab at the moment the menu item is pressed, and it is shown in the dialog rather than selectable.
- `BrowserViewModel.buildCritiquePrompt` — the instruction, with the answer capped at 12,000 characters.
- `BrowserBars` — the menu entry. `BrowserScreen` — the picker dialog.

**Decided:** the source answer is read with the same two tiers the comparison uses, and a source that cannot be read
says so and sends nothing. Sending an empty review request would make the critic invent an answer to review, which is
worse than no feature.

**Decided:** the critic's reply stays in the critic's tab. Copying it back would mean choosing where it lands, and the
comparison view already shows any two answers side by side.

**Not done:** verified by compiling only. No tab was read and no composer filled here.

**Verified:** `:app:assembleDebug` succeeded.

## r216 — text shared from another app lands in the fan-out box — 2026-12-18

**State:** MultiAI now appears in Android's share sheet for plain text. A share opens the app with the fan-out box
already filled with that text and every tab selected; nothing is sent until the user picks tabs and presses send.

**Why:** his message 166940847 ordered the third of the three gaps. The app accepted only `MAIN`/`LAUNCHER`, so text
copied in a browser, an email or a chat had to be pasted by hand.

**Did:**

- `AndroidManifest.xml` — a second intent filter on `MainActivity` for `ACTION_SEND` with `text/plain`, and
  `launchMode="singleTop"` so a share into a running app reaches `onNewIntent` instead of stacking a second task.
- `MainActivity.handleSharedTextIntent` — reads `EXTRA_TEXT` on create and on new intent.
- `BrowserViewModel.onSharedTextReceived` — opens the fan-out box with the shared text as the question.

**Decided:** a share never sends by itself. Sharing is a statement about *what*, not about *which model*, and the
whole point of the fan-out is that the targets are chosen. It also means a mis-share costs nothing.

**Not done:** verified by compiling only; no share sheet was opened here.

**Verified:** `:app:assembleDebug` succeeded.

## r215 — a notice when a background tab finishes answering — 2026-12-18

**State:** when a tab the user is not looking at stops growing, a notification says which tab answered. Tapping it
opens the app.

**Why:** his message 166940847 ordered the second of the three gaps. With a fan-out running five or ten tabs, the
answer arrives in tabs nobody is watching, and before this the app had no notification code at all.

**Did:**

- `notify/ReplyNotifier.kt` — one channel, one notification per tab replaced in place, `canPost()` for the Android 13
  runtime permission, tap opens `MainActivity`.
- `AndroidManifest.xml` — `POST_NOTIFICATIONS`.
- `MainActivity` — asks for the permission once, on first launch.
- `BrowserViewModel` — the trigger: `onChatLengthUpdated` already receives each tab's measured chat length from the
  page bridge. Growth in a tab that is not active arms a per-tab check; four seconds of no further growth posts the
  notice. A new growth cancels and re-arms, so a streaming answer posts once, at the end.

**Decided:** "finished" is measured, not guessed. There is no per-provider "generation done" selector to trust across
twenty-one sites, and the chat length the bridge already reports is the one signal every one of them produces.

**Decided:** one notification per tab rather than per reply. Five tabs answering must not become five entries.

**Not done:** the four-second quiet window is a judgement, not a measurement; a very slow model that pauses longer
than that mid-answer would post early, and the next growth would post again.

**Verified:** `:app:compileDebugKotlin` succeeded.

## r214 — one question to many tabs, answers side by side — 2026-12-18

**State:** the overflow menu has "Ask Several Tabs at Once (Fan-out)" and "Compare Tab Answers". A fan-out takes
one question and a set of tabs; every selected tab is moved to its own fresh-chat URL, its composer is filled with
that same text and its own send button is clicked. Comparison then reads each of those tabs back and shows one block
per tab, labelled with the tab it came from.

**Why:** his message 166940847, after I named the three gaps in this category: "ابدأ فيهم كلهم بالترتيب". This is the
first of the three, and it is the defining feature of the category: the app already had a *chain*, which moves one
conversation from provider to provider, but nothing that asks several models the same thing at the same time.

**Did:**

- `BrowserUiState` — fan-out state: the dialog flag, the question, the target set, the tabs that actually took the
  send, and the comparison results. It lives in the UI state rather than in the dialog so a rotation mid-send does not
  lose the targets.
- `FanOutAnswer` — one tab's answer: label, preset, the extracted markdown, or the reason there is none.
- `BrowserViewModel.sendPromptToTab` — the per-tab send: wait for a usable composer on the ready-check script, inject
  with the existing injector, then click that site's own submit button. It returns false instead of throwing, because
  one uncooperative site must not abort the rest of the fan-out, and the closeout names the tabs that missed.
- `BrowserViewModel.compareFanOutAnswers` — two tiers, the same two this app already uses: the provider's session API
  first, then the page's own DOM through the generic extractor. A tab that answers with neither is reported by name;
  an empty block would read as "the model said nothing", which is a different and wrong claim.
- `BrowserBars` — the two menu entries. `BrowserScreen` — the question dialog (question field, tab chips, a count, a
  select-all) and the comparison dialog.

**Decided:** every target starts a *fresh* conversation. Continuing each tab's existing chat would make the answers
depend on what that tab was already discussing, which defeats the comparison.

**Decided:** the fan-out is sequential, one tab at a time, not parallel. Each step loads a page and waits for a
composer; firing twenty-one WebView loads at once on a 2 GB phone would get the later ones evicted before they were
ever read.

**Not done:** verified only by compiling. This box has no Android runtime and no network, so no composer has actually
been filled here. The first real check is his, on a phone.

**Verified:** `:app:compileDebugKotlin` succeeded.

## r191 — twenty-one web accounts, not five — 2026-12-17

**State:** `AiPreset` carries 21 web AI accounts instead of 5. Every one of them is a normal tab: same scraping,
same handoff, same dark mode, same cooldown, same everything — because no feature in this app is written per
provider. A first run opens three of them; the other eighteen are behind the "+" button.

**Why:** his report, in his words: "عاوز اضيف اكبر عدد من حسابات الويب … عشان ما نبقاش مقتصرين علي ٥ مزودين فقط".
Five accounts is five free quotas, and the whole point of this app for someone who will not pay is having many.

**Did:**

- `AiPreset` — added Grok, Perplexity, Copilot, Le Chat, Qwen Chat, Kimi, Z.ai (GLM), Poe, You.com, Pi, HuggingChat,
  Cerebras Chat, OpenRouter Chat, Meta AI, Phind and v0, each with its home URL, its fresh-chat URL and an accent
  colour.
- `AiPreset.DEFAULT_TABS` — ChatGPT, Claude, Gemini. Before this, `BrowserUiState` built a tab for *every* preset at
  construction, so twenty-one presets would have opened twenty-one tabs on first launch. The widening must read as a
  choice, not as a mess.
- `BrowserBars` — the icon `when` gained an `else -> SmartToy` branch, so the next site added does not need a glyph
  to compile.

**Decided:** all the new accounts ship with `isStrictQuota = false`. That flag raises the quota alert, and a wrong
`true` would cry wolf on a site whose limits I have not measured; `false` only means the user hears about a refusal
when it happens.

**Not done:** the URLs are unverified. This box has no network, so nothing here could open `grok.com` or `poe.com`;
each is the site's public chat entry point as I know it, and the first one he opens is the first real check. A preset
whose URL turns out wrong is a one-line fix per site.

**Verified:** `ProviderPresetsTest` 11/0, `:app:assembleDebug` succeeded (21 presets, 63 MB debug APK).

## r190 — the dark filter measures the page again when it changes — 2026-12-17

**State:** the injected script installs one debounced `MutationObserver` per document and re-runs the measurement
when the page's DOM changes. The teardown disconnects it.

**Why:** the filter measured the page once, on page finish, and never looked again. Every single-page app and every
lazily loaded article paints its content after that point, so the measurement was taken on an empty body — the root's
default background, usually white — and whatever appeared afterwards was judged by a decision made before it existed.
That is the difference between "dark mode mostly works" and Dark Reader, whose whole design is to keep watching.

**Did:**

- `ForcedDarkPages.applyScript` — the measure-and-apply body moved into a local `apply()` function; it is called once
  immediately, and again from an observer on `documentElement` (`childList`, `subtree`).
- The observer is guarded by a window property (`OBSERVER_NAME`), so re-injecting on a history change or a restored
  tab does not stack observers; the re-measure is debounced at 250 ms because a rendering list fires mutations
  hundreds of times.
- `teardownScript` — disconnects the observer and clears the handle. A filter that is off must not leave something
  measuring the page.
- `ForcedDarkPagesGuardTest` — three cases: the observer exists and is debounced and single, the teardown disconnects
  it, and r176's image guard still runs before the luminance check after the restructure.

**Decided:** `childList`/`subtree` only, no attribute watching. Class and style changes are the ones that would matter,
but they are also the ones this script itself makes — watching them would have the observer react to its own work.
250 ms is long enough to coalesce a render and short enough that the page does not flash light for a noticeable time.

**Not done:** the observer's behaviour is JavaScript and cannot be executed here — the tests pin what the script
contains and the order of its guards, not what a browser does with it. No device was run.

**Verified:** `ForcedDarkPagesGuardTest` 6/0, `DarkModeDecisionTest` 3/0, `compileDebugKotlin` succeeded.

## r189 — free-only mode says how many providers it left out — 2026-12-17

**State:** with free-only mode on, the Provider status block says how many configured providers are left out of the
list ("Free-only mode is on, so 2 configured providers are left out of this list"). Nothing is said when the count is
zero.

**Why:** free-only mode removes providers from the chain, and the status list is built from the chain — so turning the
switch on makes rows disappear. A list that quietly gets shorter reads as "the app forgot my providers", and the one
place a user would look to understand it was the screen that had already dropped the explanation. r178 counted the
skips for the all-refused message; the screen never showed it.

**Did:**

- `SettingsScreen` — one line under the Provider status description, built from
  `CompressionSettings.freeOnlySkippedCount(currentSettings)`, singular and plural spelled separately so the sentence
  reads like English rather than a template.
- `FreeOnlyModeTest` — a case that asserts both halves at once: the chain keeps exactly the on-device provider, and
  the count the screen shows is exactly the number the chain left out.

**Decided:** the count, not the names. The rows that remain already say which providers survived; naming the missing
ones would mean listing providers the user cannot act on from this screen (the fix is the switch or the provider's
plan, both elsewhere).

**Not done:** the sentence is compile-verified only — no device here. It appears only while the switch is on, which is
the only time it is true.

**Verified:** `FreeOnlyModeTest` 10/0 including the new case, `compileDebugKotlin` succeeded.

## r188 — the chain walks the order the user sees, and says so — 2026-12-17

**State:** `failoverChain`'s doc comment no longer claims a "priority order". It says what the code does: the active
endpoint, then every enabled profile in the order they are listed. A test now pins that order.

**Why:** the comment described a priority field that `ApiProfile` does not have. A comment that promises an ordering
the code cannot produce is worse than no comment: the next round reads it, believes the chain is already ordered by
something, and adds a second ordering rule on top — which is how a chain ends up walking in an order nobody can
explain. I read it that way myself this round and had to check the data class to find out it was false.

**Did:**

- `failoverChain` — comment corrected, with the r188 note saying why it changed.
- `FailoverChainTest` — a case pinning the real order: active endpoint first, then the profiles in list order, with
  the base URLs asserted in sequence.

**Decided:** correct the comment rather than add a `priority` field. A field would need a UI to set it, a migration
for existing profiles, and a tie-break rule; list order already gives the user control (reorder the profiles) and
needs none of that. If reordering by drag becomes a request, the field comes then.

**Not done:** no UI to reorder profiles. The order is whatever the profiles list holds, which today is the order they
were added.

**Verified:** `FailoverChainTest` 8/0 including the new case, `compileDebugKotlin` succeeded.

## r187 — an excluded site stays light when the app comes back — 2026-12-17

**State:** `syncDarkModeSettings` decides per WebView, using the same rule the page-load paths use. A site the user
excluded from dark mode is no longer darkened on the next `onResume`.

**Why:** the per-URL decision (`darkModeEnabledFor`) existed and the load paths used it, but the sync — which runs
when the setting is toggled *and* on every `onResume` from `MainActivity` — applied the global flag to every WebView.
So the override lasted until the user left the app: come back, and the excluded page was darkened again, against an
explicit choice, with nothing on screen to explain it. r168 built the override and this was the path that quietly
undid it.

**Did:**

- `DarkModeDecision.forUrl(enabled, overrides, url)` — the rule on its own, so it can be held without a WebView.
- `WebViewPool.darkModeEnabledFor` — delegates to it; one rule, two callers.
- `syncDarkModeSettings` — computes the decision per instance from `webView.url` and injects the matching script,
  instead of building one script from the global flag for all of them.
- `DarkModeDecisionTest` (3 tests) — an excluded site stays light while another is darkened, turning dark mode off
  wins over everything, and no storage means nothing is excluded.

**Decided:** the decision moved into its own object rather than being made public on `WebViewPool`. The pool needs a
WebView to exist, and a rule that cannot be tested without Android is a rule that gets re-derived by the next caller.

**Not done:** the injection itself is still untestable here — it needs a WebView. What is tested is the decision the
injection is based on, which is where the bug was.

**Verified:** `DarkModeDecisionTest` 3/0, `DarkSiteOverridesTest` 6/0, `compileDebugKotlin` succeeded.

## r186 — a resting provider can be cleared by hand — 2026-12-17

**State:** the provider status list has a "Try again" button on every row that is resting. It forgets that one
provider's refusal and the row goes back to ready; every other provider's record is untouched.

**Why:** a 402 with no `Retry-After` is kept until something replaces it — the honest reading of "the quota is
finished", decided in r159 — but the user routinely knows more than the status does: a free tier that resets at a
fixed hour, a key that was topped up, a 429 that was about the last minute rather than this one. The only way to
clear a record was `clear()`, which forgets every provider, so fixing one stale row meant throwing away what the app
had learned about the others. On a free tier that is the whole point of the file.

**Did:**

- `ProviderCooldowns.clearFor(baseUrl)` — normalizes the URL like every other entry point, removes just that
  record, and returns whether anything changed so a no-op is not reported as a change.
- `SettingsScreen` — a `TextButton("Try again")` on a row that is not ready, which clears the record and bumps the
  clock the status text is computed from, so the row updates without leaving the screen.
- `ProviderCooldownsTest` — two cases: clearing A leaves B's 402 in place and both rows read correctly, and clearing
  something that was never resting is a false no-op rather than an error.

**Decided:** one row at a time, not a "clear all" button. A user who is looking at a list has already picked the
provider they believe in, and a clear-all would be a bigger action next to a smaller one with no label to tell them
apart.

**Not done:** the button is compile-verified only — no device here, so nobody has tapped it. It clears the refusal;
it does not send a test request to prove the provider is back, because a request costs quota, which is the thing the
user is trying to protect.

**Verified:** `ProviderCooldownsTest` 27/0 including both new cases, `compileDebugKotlin` succeeded.

## r185 — free-only mode counts the machine behind the emulator as on-device — 2026-12-17

**State:** `10.0.2.2` and the whole `127.0.0.0/8` range are on-device hosts. Free-only mode allows a request to them,
and the failover chain keeps one even with no key. Both questions are answered by one function now instead of two
copies of a host list.

**Why:** the on-device rule was written out twice — once inside `freeOnlyRefusal`, once inside `failoverChain` — and
a host added to one would have been silently missing from the other. The list was also incomplete in the way that
matters most for this app: `10.0.2.2` is how an emulator reaches a server on the developer's own machine, so an
Ollama or LM Studio listening there costs nothing, and free-only mode was refusing it as "not a free provider" —
blocking the exact setup the mode exists for. `127.0.0.1` was allowed but the rest of loopback was not.

**Did:**

- `CompressionSettings.isOnDeviceHost(host)` — localhost, `::1`, `10.0.2.2`, any `127.*`, `.local`, `.localhost`.
- `CompressionSettings.hostOf(baseUrl)` — the parse that both callers were doing by hand.
- `freeOnlyRefusal` and `failoverChain` both call them; neither keeps its own list.
- `FreeOnlyModeTest` — two cases: an emulator-host and a loopback address are allowed while a paid host is still
  refused, and the chain keeps a keyless on-device endpoint while still dropping a keyless remote one.

**Decided:** a LAN address (`192.168.*`) is deliberately *not* on-device. A machine on the same network may well be
free to reach, but the mode is a promise about money and this build cannot know what that machine is. The refusal
names the host, so the user can see what was stopped.

**Not done:** no UI change — the refusal message and the Settings toggle already exist. The chain test asserts on the
endpoint list, not on a real request.

**Verified:** `FreeOnlyModeTest` 9/0, `FailoverChainTest` 7/0, `compileDebugKotlin` succeeded.

## r184 — "answered last" says how long ago — 2026-12-17

**State:** the status list now reads `answered last · 4 min ago` instead of a bare `answered last`, and the time is
persisted beside the provider in the `.lastgood` sidecar.

**Why:** r183 said which provider answered last, and nothing about when. A success from three weeks ago and a
success from a minute ago rendered identically, and on a free tier those mean opposite things: the old one says the
quota has probably reset since and the provider is worth trying, the new one says nothing has changed. A label that
cannot tell those apart is a label a user learns to ignore.

**Did:**

- `recordSuccess(baseUrl, atEpochMs = System.currentTimeMillis())` — stores the time with the key; every existing
  caller keeps working through the default.
- The sidecar is now `key<TAB>timestamp`. A file written by r182 holds only the key and still reads correctly: the
  provider is known and the time is null, which renders as `answered last`.
- `lastGoodAtEpochMs()` plus a single `ensureLastGoodRead()`, so the key and the time always come from one read.
  Before this, `lastGoodKey()` re-read the file on every call while the key was null — a small file read on the
  status path, and a second read that could disagree with the first.
- `StatusRow.lastGoodAtEpochMs` and `lastGoodLabel(now)` — `just now` under a minute, `N min ago` under an hour,
  `N h ago` beyond. The label lives on the row so the screen does no arithmetic.
- `ProviderCooldownsTest` — three cases: the time is stored and labelled, an r182-format sidecar still names the
  provider with no time, and the label's three bands plus "not this provider → no label".

**Decided:** the time is a tab-separated second field in the same sidecar rather than a second file. One record
with two facts beats two files that can disagree about which provider they describe.

**Not done:** nothing expires the record. A provider that answered a week ago is still marked and still first in the
walk; that is deliberate (r182), but the label is now the thing that makes it visible. The Settings row is
compile-verified only — no device here.

**Verified:** `ProviderCooldownsTest` 25/0 including the three new cases, `compileDebugKotlin` succeeded.

## r183 — the status list says which provider answered last — 2026-12-17

**State:** the provider status list in Settings marks the provider that answered the last request. A ready provider
that is first in the walk because it worked reads `ready · answered last` instead of a bare `ready`.

**Why:** r182 made the last good provider first in the walk, and r163 had already numbered the list in walk order —
so the top row was the one that worked and nothing on the screen said why. To the person reading it the order looked
arbitrary, and an order nobody can explain is an order nobody trusts. The same screen exists to answer "which one
will be tried first"; the reason belongs beside the fact.

**Did:**

- `ProviderCooldowns.StatusRow` — new `lastGood` field, defaulting to false so existing callers are unaffected.
- `statusRows` — reads `lastGoodKey()` once and marks the matching row, so the order and the marker come from the
  same answer instead of two reads that could disagree.
- `SettingsScreen` — the state column says `ready · answered last` for that row; a resting row keeps its reason.
- `ProviderCooldownsTest` — two cases: the row that answered last is marked and moves first, and a provider that
  answered and was then refused keeps the marker while showing it is resting (the cooldown is the newer fact).

**Decided:** the marker is a suffix on the existing state text rather than a second column. The row already carries
position, label and state; a fourth element would squeeze the label on a phone for one word.

**Not done:** the Settings row rendering is verified by compile only — no device here, so nobody has looked at it.
The marker says who answered last, not how long ago; a timestamp would need a second write path on every request.

**Verified:** `ProviderCooldownsTest` 22/0 including both new cases, `compileDebugKotlin` succeeded.

## r182 — the provider that worked is tried first next time — 2026-12-17

**State:** the chain now starts with the provider that answered the last request, among the ones that are not
resting. The choice is persisted beside the cooldown file, so it survives the process being killed.

**Why:** `order` already demoted a provider that refused, but the walk still started at the top of the configuration
every time. A user whose second provider is the one that works paid for the first one's refusal on every request —
on a free tier that is a wasted round trip at best, and a quota spent learning something the app already knew at
worst. This is the same idea as the cooldown demotion, applied to the other half of what a request teaches.

**Did:**

- `ProviderCooldowns.recordSuccess` — also records the provider as the last good one, in a `.lastgood` sidecar file
  next to the cooldown list.
- `lastGoodKey()` — cached, read from the sidecar on first use; null when nothing has succeeded yet.
- `order` — promotes the last good provider to the front of the ready group. A resting provider is never promoted,
  however recently it worked: the cooldown is the newer fact.
- `ProviderCooldownsTest` — three cases: last good goes first, a resting last-good stays behind, and the choice
  survives a fresh instance reading the same file.

**Decided:** a sidecar file rather than a new line in the cooldown file. The cooldown file's parser treats every
line as a cooldown, so a sentinel entry would have to be special-cased in `read`, `write` and `snapshot` — three
places to get wrong for one string.

**Not done:** no device, so the reordering is verified at the store and not observed in a real request. The last good
provider is not shown anywhere in Settings; the list would read more truthfully if it said "last answered here".

**Verified:** `ProviderCooldownsTest` 11/0.

## r181 — an unfinished template is named as the reason, not "no provider" — 2026-12-17

**State:** when the failover chain comes out empty because a configured base URL still carries a `{placeholder}`,
the error now says that, and says what to fill in. The generic "no usable provider" message is kept for the cases
where it is actually true.

**Why:** r180 made `failoverChain` skip unfinished templates, which is right — but it left the user whose *only*
provider is an unfilled Cloudflare preset reading "No usable AI provider is configured. Add a provider in Settings".
They have a provider. What they need is one value pasted into it, and the message pointed them at adding a second
one instead.

**Did:**

- `CompressionSettings.hasUnfinishedPlaceholder(settings)` — true when the active base URL or any enabled profile
  still contains `{` or `}`.
- `CompressionService` — the empty-chain exception picks between the placeholder message and the existing one.
- `ProviderPresetsTest` — a case for both directions of the check.

**Decided:** keep both messages rather than fold them into one. "Add a provider" and "finish the one you have" are
different actions, and a message that says both would leave the user to work out which applies.

**Not done:** the message names Cloudflare as the example because it is the only template today; a second template
would want the provider's own label instead of a hard-coded name. No device, so this is verified at the message and
the predicate, not on screen.

**Verified:** `ProviderPresetsTest` 9/0.

## r180 — Cloudflare Workers AI, as a template that cannot be sent half-finished — 2026-12-17

**State:** Cloudflare Workers AI is in the picker, marked free tier. Its endpoint embeds the account id, so the
preset ships with `{account_id}` in the base URL and the user pastes their id over it. Until they do, the chain skips
it: `failoverChain` now refuses any base URL that still contains `{` or `}`.

**Why:** it is the last name on his free-tier list, and the only one this app could not simply add — Cloudflare's
OpenAI-compatible path is per-account. Two ways to get it wrong were available: leave it out (a missing provider), or
ship the placeholder as a live endpoint (a request to a host that cannot exist, which reads as a provider outage
rather than a setting the user has not finished). The template plus the guard is the third option.

**Did:**

- `CompressionSettings.PRESETS` — a `cloudflare-ai` preset: `https://api.cloudflare.com/client/v4/accounts/
  {account_id}/ai/v1`, `@cf/meta/llama-3.1-8b-instruct`, free tier, dashboard URL for the token.
- `failoverChain.offer` — an endpoint whose base URL still carries a placeholder is skipped, exactly like a keyless
  remote endpoint.
- `ProviderPresetsTest` — the free set updated, plus a test that the unfinished placeholder is not offered and the
  same settings with an account id filled in are.

**Decided:** skip rather than rewrite. The app cannot know the account id, and a preset that guessed one would be
worse than one that waits.

**Not done:** there is no dedicated account-id field; the user edits the base URL. A field would be nicer and is the
obvious follow-up. No key here, so nothing is verified against Cloudflare's API.

**Verified:** `ProviderPresetsTest` 8/0.

## r179 — four more free tiers, taken from the reference's own catalog — 2026-12-17

**State:** the provider picker offers Nebius AI Studio, Hugging Face Inference, Scaleway Generative APIs and
Hyperbolic, all marked free tier, all OpenAI-compatible, all placed in the free block ahead of the paid ones. That is
four more providers a user can start on without paying, which is the direction he set.

**Why:** his first instruction on this project was "free tier first, the largest practical number". The list had
Gemini, Groq, Cerebras, OpenRouter, Mistral, GitHub Models, SambaNova, GLM, Qwen, Together's free models and the two
local runtimes; these four were the obvious next names and were missing.

**Did:**

- `CompressionSettings.PRESETS` — four new `CompressionProviderPreset`s, each with the base URL taken from
  OmniRoute's provider registry (`open-sse/config/providers/registry/<provider>`) with the `/chat/completions`
  suffix this build appends removed, a model id from the same registry, and a console URL for the key.
- `ProviderPresetsTest` — the expected free-tier set updated. That test pins the exact set on purpose: adding a
  provider should be a deliberate edit with a test change, not something that slips in.

**Decided:** use the console root for `keyUrl` rather than a guessed deep link. A wrong deep link is a dead end that
looks authoritative; a console root is one click from the right page.

**Not done:** no key for any of them here, so the four are verified as data (URL shape, model id, free flag) and not
by a live call — the same standing limit as every keyed provider in this project. Cloudflare Workers AI, the other
name on his free list, is not added: its endpoint embeds an account id this app has no field for yet.

**Verified:** `ProviderPresetsTest` 7/0.

## r178 — "every provider refused" is a lie in free-only mode — 2026-12-17

**State:** when every provider fails, the message now also says how many providers free-only mode kept out of the
chain, and names the switch that would try them.

**Why:** `failoverChain` silently drops providers that free-only mode refuses, which is right for the request and
wrong for the sentence the user reads afterwards. "Every configured AI provider refused" is false when a paid
provider the user has a key for was never asked — and it is the one failure where the fix is a single toggle the
message did not mention.

**Did:**

- `CompressionSettings.freeOnlySkippedCount(settings)` — counts the active endpoint and the enabled profiles that
  `freeOnlyRefusal` rejects, and returns 0 when free-only mode is off.
- `ProviderExhaustion.message(..., freeOnlySkipped)` — one sentence, singular or plural, between the recovery line
  and the advice; nothing is said when the count is 0.
- `ProviderExhaustionTest` — three cases: two skipped read as plural, one reads as singular, and no claim is made
  when free-only mode is off.

**Decided:** count the candidates rather than compare chain lengths. The chain also dedupes and drops keyless
endpoints, so a length comparison would blame free-only mode for skips it did not cause.

**Not done:** the message names the mode but not which providers it skipped — a list would be longer than the
sentence it sits in, and Settings already shows the list. No device.

**Verified:** `ProviderExhaustionTest` 11/0.

## r177 — the cooldown countdown counts — 2026-12-17

**State:** the provider list in Settings recomputes its state text every 30 seconds while it is on screen. A
provider that was resting flips back to "ready" when its time is up, and "again in about 12 min" counts down
instead of freezing at the number it had when the screen opened.

**Why:** the state text is a countdown, and the screen captured `System.currentTimeMillis()` once, on first
composition, with a comment claiming a cooldown changes only when a request fails. That is true of the record and
false of the text: the remaining time changes every second, so the number the user read was a snapshot, and a
provider whose cooldown had already ended stayed red until the screen was closed and reopened. A status screen that
lies about "ready" is worse than no status screen, because the user decides which provider to use from it.

**Did:**

- `SettingsScreen` — `readAt` (remembered once) replaced by a `now` state that a `LaunchedEffect` refreshes every
  30 seconds; `statusRows(endpoints, now)` uses it, so ordering, the numbered position and the state text all
  follow the clock.

**Decided:** 30 seconds, not a per-second tick. The text is rounded to whole minutes, so a faster tick would repaint
without ever changing a character. The loop runs only while the section is composed, so leaving the screen stops it.

**Not done:** no device, so this is verified as a compile and by reading the composition, not by watching a
countdown on screen. The `order()` reshuffle that happens when a cooldown expires is likewise unobserved.

**Verified:** `:app:compileDebugKotlin` succeeded.

## r176 — a page built around a background image is left alone — 2026-12-17

**State:** the dark filter now checks the computed `background-image` of the page root and body before it darkens
anything. If either has one, the page keeps its own colours and the forced-dark class is removed. This is the first
change to the dark-mode rendering since the per-site "keep this site light" escape hatch in r169, and it is the
Dark-Reader-style page rendering he asked for, taken at the point where the filter does the most damage.

**Why:** inverting a hero photograph or a full-bleed banner is the single most common way this filter makes a page
look broken, and a page designed around one is usually meant to be seen as it is. The per-site switch already
exists, but it asks the user to notice the damage and fix it site by site; a page whose own background is an image
is detectable without asking.

**Did:**

- `ForcedDarkPages.applyScript` — reads `backgroundImage` from the probe element, falls back to the root, and
  removes the class instead of leaving a previously darkened page stuck dark when the image appears.
- `ForcedDarkPagesGuardTest` (3 tests) — the script measures the image, the guard removes rather than adds the
  class, and the stylesheet and teardown are untouched.

**Decided:** skip rather than try to darken around the image. The alternative — inverting everything except the
image element — needs per-element computed styles on every page finish, which is exactly the cost Dark Reader pays
with a full DOM walk; the phone does not need that yet, and doing nothing is never worse than the page's own design.

**Not done:** the decision runs in JavaScript inside the page, so the tests pin the generated script and not its
effect: with no device, "the hero image stays un-inverted" is a claim about a script, not an observation. Pages
with a background image on an inner element are still inverted.

**Verified:** `ForcedDarkPagesGuardTest` 3/0.

## r175 — the release key lives in the source tree, and one command builds both APKs — 2026-12-17

**State:** `app/keystore/` holds a release keystore and its passwords; `app/build.gradle.kts` reads them from
`keystore/signing.properties` (environment variables still win when set); `.github/workflows/build.yml` no longer
reads any `secrets.*` for signing and runs `gradle assembleDebug assembleRelease` in one step. The debug APK
builds and is signed. The release APK could NOT be produced on this machine: R8 runs out of heap (see Not done).

**Why:** he asked for a build that produces debug and release anywhere, with the keys in the source, because the
project is closed source. The old workflow skipped the release build whenever the keystore secret was empty, which
is every local machine and every fork.

**Did:**

- `app/keystore/release.jks` — a new RSA-2048 keystore, alias `multiai`, valid 30 years, generated for this.
- `app/keystore/signing.properties` — `storeFile`/`storePassword`/`keyAlias`/`keyPassword`, with a comment that
  spells out what committing them means.
- `app/build.gradle.kts` — the release signing config reads that file, parsed by hand: inside a `signingConfigs`
  block `java.util.Properties` resolves `java` to Gradle's java extension, which is a script-compilation error.
- `.github/workflows/build.yml` — the decode-keystore step and its four secret lookups are gone; one build step
  produces both APKs. `secrets.GITHUB_TOKEN` stays, because GitHub supplies it automatically.

**Decided:** generate a new key rather than wait for his. It is the only way "compile anywhere and get a release"
is true today, and it is reversible: dropping a different `release.jks` in place and updating the properties file
switches to it. The consequence is stated plainly in the properties file and in the message to him — an APK signed
with this key will not install over one signed with a different key.

**Not done:** `assembleRelease` is NOT verified on this box. R8 fails with `java.lang.OutOfMemoryError: Java heap
space` at 1000m, 1250m and 1500m Gradle heaps; the machine has 2 GB and R8 needs more than that for this app. On a
CI runner or any normal laptop it should complete — but that is an expectation, not a verification. Provider API
keys are not part of this: they are entered by the user at runtime, not compiled in.

**Verified:** `assembleDebug` succeeded (`app/build/outputs/apk/debug/app-debug.apk`, 65 MB). The workflow file and
the signing block compile. The release APK does not exist on this machine.

## r174 — one rule for "the same provider", in a place that is tested — 2026-12-17

**State:** the recovery line's provider match moved out of `CompressionService` into
`ProviderExhaustion.soonestRecovery(chain, cooldowns)`, with `normalizeBaseUrl` as the single rule for comparing a
configured URL to a stored cooldown key. Behaviour is unchanged and now pinned by three tests: a trailing slash and
a different case still match, the earliest recovery wins, a provider outside the chain is ignored, and a cooldown
with no known end is not a recovery.

**Why:** the matching was inline in a 900-line function with its own copy of the normalisation rule, while
`ProviderCooldowns` kept another copy. Two copies of "what counts as the same provider" fail silently in the worst
direction: the recovery line disappears and the user is told nobody said when, about a provider that did.

**Did:**

- `ProviderExhaustion.soonestRecovery` — pure, takes `label to baseUrl` and `baseUrl to untilMs`, returns the
  earliest pair or null.
- `ProviderExhaustion.normalizeBaseUrl` — trim, strip trailing slashes, lowercase. One rule, both sides.
- `CompressionService` — the inline `firstOrNull { … }` block is replaced by a call to it.
- `ProviderExhaustionTest` — three new cases (7 total in this class).

**Decided:** extract rather than "fix" in place. There was no bug to fix: the old inline code normalised the same
way, so the r172 note's warning that "a differently-spelled profile URL loses the recovery line" was wrong. What
was missing was proof, and logic buried in a huge function cannot be proven.

**Not done:** the match still picks the first chain entry with a matching base URL, so two profiles on the same
provider share one label — harmless, since the label is the provider's name. No device.

**Verified:** `ProviderExhaustionTest` 8/0.

## r173 — an outage is not a spent quota — 2026-12-17

**State:** when every provider refuses, the message now separates the two reasons. A provider that was unreachable
(5xx after its own retries) is named as unreachable and the advice is "one more try now"; only a spent allowance
produces "try later" and the recovery countdown. Two providers down read as plural.

**Why:** r172 taught the message to say when the first provider is free again, and it treated every refusal as a
spent allowance. But `CompressionService` already walks past a 5xx to the next provider, so a 5xx in the `tried`
list meant "this one was down a second ago" — and answering that with "try later" costs the user exactly the wait
it was supposed to save. A wrong instruction is worse than a vague one.

**Did:**

- `ProviderExhaustion.message` takes `downLabels` (default empty) and adds one sentence for it, singular or plural,
  keeping the recovery line when one exists.
- `CompressionService` keeps a `down` list beside `tried`; the 5xx branch of the `HttpRetryableException` catch
  appends to it, and 429 still goes to the cooldown store as before.
- `ProviderExhaustionTest` gained two cases: one outage is not sold as a quota reset, and two outages read as
  plural while the recovery line survives.

**Decided:** keep `tried` as the complete list and `down` as a subset, rather than splitting the list in two. The
message has to name every provider that refused, and only the advice depends on why.

**Correction to the r172 note:** it said "5xx outages throw instead of walking the chain and so have no recovery
line at all". That was wrong — the catch re-throws only for statuses under 500 that are not 429, so a 5xx already
walks to the next provider. The real gap was the message, which is what this round fixes.

**Not done:** a 408 still throws to the caller rather than failing over — that is a deliberate read (a timeout on
one provider is not proof the next one is better), and it is unchanged. Label matching in the recovery line is
still by base URL, so a differently-spelled profile URL loses it. Still no device to see the message on screen.

**Verified:** `ProviderExhaustionTest` 5/0 on this box.

## 172 (MultiAI round 48) — "try again later" now says when later is — 2026-12-17

**State:** when every provider in the chain refuses, the error names the first one that comes back and when —
"Groq Free API is free again in 12 minutes." When none of them said, it says that instead of inventing a time.
Suite: 193 tests, 0 failures.

**Why:** the message was "Every configured AI provider refused: Groq, Cerebras. Add another provider in Settings or
try again later." Accurate and useless in the case that actually happens: on a free tier a refusal is a spent
allowance with a known end, and the app had already recorded it — `ProviderCooldowns` holds the provider's own
`Retry-After` or the moment of refusal. "Try again later" asked the user to guess a time the app was holding.

**Did:**

- `scraper/ProviderExhaustion.kt` (new) — `message(tried, soonestLabel, soonestRecoveryEpochMs, now)` and
  `inWords(remainingMs)`.
- `CompressionService` — when the chain is exhausted, reads `providerCooldowns.snapshot(now)`, maps each live
  cooldown to the chain entry's label and its `untilEpochMs`, and takes the earliest.
- `ProviderExhaustionTest` (new, 3 tests).

**Decided:** never invent a duration. A provider that refused without a `Retry-After` has no end, and a countdown
the user waits for that turns out to be fiction is worse than "none of them said". Also: under a minute is "in
under a minute" rather than "in 0 minutes", and past two hours it rounds to hours, because a countdown nobody
watches is noise.

**Not done:**

- The label lookup matches the cooldown's base URL against the chain entries, so a provider that was cooled by a
  different profile spelling of the same URL shows no time rather than a wrong one — correct, but it means the
  soonest-recovery line is missing more often than it could be.
- 5xx failures are not in this path at all (they are thrown, not retried across the chain), so a total outage and
  a spent quota produce different messages. That is right, but only the quota one has the recovery line.

**Verified:** `:app:testDebugUnitTest` — 193 tests, 0 failures (190 before; 3 new).

## 171 (MultiAI round 47) — an excluded site still sat on a dark backdrop — 2026-12-17

**State:** the WebView's own background colour now follows the per-URL decision, so a site the user kept light is
white behind and around its content instead of dark. The dead `isActiveSiteKeptLight()` is gone. Suite: 190
tests, 0 failures.

**Why:** r168/r169 made the *filter* per site, but `applyDarkModeSettings` — which sets `webView.setBackgroundColor`
— still took the global flag. So an excluded site loaded as a light page on a dark canvas: the backdrop showed
while the page loaded and around any content shorter than the screen, which reads as a broken page rather than a
deliberate one. Two settings, one of them per site, is how a feature half-applies.

**Did:**

- `WebViewPool` — the three `applyDarkModeSettings(...)` call sites (host resume, tab configure, main-frame https
  navigation) now pass `darkModeEnabledFor(url)`; the injection sites already did.
- `BrowserViewModel` — removed `isActiveSiteKeptLight()`, which r170 left unused. A query nothing calls is an
  invitation to re-introduce the stale-read bug it caused.

**Decided:** keep the per-URL decision in one function (`darkModeEnabledFor`) that both the stylesheet injection
and the WebView settings ask. The rule "is this site excluded" now has exactly one answer per URL, which is the
same lesson as r177 in the other project: one place, or the copies drift.

**Not done:**

- Still unverified on a device: this is reasoned from where the background colour is set, not observed.
- `webView.url` is null at configure time for a brand-new tab, so a new tab takes the global setting until its
  first navigation — which is the moment the per-URL decision becomes knowable, so this is as correct as it can
  be, but it is worth knowing.

**Verified:** `:app:compileDebugKotlin` then `:app:testDebugUnitTest` — 190 tests, 0 failures.

## 170 (MultiAI round 46) — the new toggle said one thing and did another — 2026-12-17

**State:** the "keep this site light" button is driven by observable state, so its icon flips when it is pressed
and survives a recomposition. Suite: 190 tests, 0 failures.

**Why:** r169 read the exclusion with a plain function during composition (`isActiveSiteKeptLight()` reading
`_uiState.value`). Nothing about the exclusion was observable, so pressing the toggle wrote the preference,
re-injected every page and showed the snackbar — while the icon stayed on the old value until some unrelated
state change happened to recompose the bar. A control that lies about its own state is worse than no control:
the user presses it again, which toggles it back.

**Did:**

- `BrowserViewModel` — `_keptLightHosts: MutableStateFlow<Set<String>>` seeded from the store and updated from
  `setExcluded`'s return value, exposed as `keptLightHosts`; `activeSiteHost()` returns the current page's host.
- `BrowserScreen` — collects `keptLightHosts` and computes `isSiteKeptLight` from it, so the bar recomposes when
  the set changes.
- `toggleActiveSiteKeptLight()` — assigns the flow from the store's answer rather than re-reading it.

**Decided:** the store stays the source of truth and the flow is a mirror of it, updated from the value the write
returns. Reading the preference again after writing would be a second source that could disagree with the first.

**Not done:**

- `isActiveSiteKeptLight()` is still there and now unused by the UI; it is a reasonable query to keep, but it is
  the kind of thing that invites the same bug back. A later round should either use it or delete it.
- Still not verified on a device: this fix is reasoned from Compose's recomposition rules, not observed.

**Verified:** `:app:testDebugUnitTest` — 190 tests, 0 failures (no new tests: this is a state-plumbing fix, and the
rule it drives was covered in r168).

## 169 (MultiAI round 45) — "Keep this site light" is a button now, not just a rule — 2026-12-17

**State:** the browser bar has a sun/moon toggle next to the desktop toggle. It excludes the current site from
forced dark mode (or brings it back), says so in a snackbar, and re-injects immediately so the page changes
without a reload. The list persists in SharedPreferences. Suite: 190 tests, 0 failures.

**Why:** r168 built the rule and the wiring and left no way to set it, which is a feature nobody can use — I said
so in its notes. The whole point of an override is the moment a page looks wrong and the user wants that page
fixed, and that moment is in the browser, not in a settings screen.

**Did:**

- `data/settings/DarkSitePreferences.kt` (new) — `DarkSiteOverrides.Storage` over one SharedPreferences string
  set. A set rather than a table: it is read on every page finish and written once in a while.
- `BrowserViewModel` — `darkSiteOverrides` created and assigned to the pool, `isActiveSiteKeptLight()`, and
  `toggleActiveSiteKeptLight()` which flips the host and calls `syncDarkModeSettings()` so the change is visible
  without a reload. A page with no host gets a snackbar instead of a silent no-op.
- `BrowserBars` — optional `isSiteKeptLight` / `onToggleSiteKeptLight` parameters (defaults keep every other call
  site compiling) and the button, with a `DarkMode`/`LightMode` icon and a content description that says which
  way the press goes.
- `BrowserScreen` — passes both from the view model.

**Decided:** the toggle acts on the host, not the URL, and re-applies to every open tab rather than only the
active one. Excluding a site is a statement about the site; leaving the other tabs on it inverted would look
like the button half-worked.

**Not done:**

- **Not verified visually.** No device or emulator here: the button's placement, the icon choice and the snackbar
  wording are compile-verified only. The bar now has five icon buttons on a phone-width row, which is exactly
  the kind of thing that needs a look.
- The toggle only affects pages that load after it; `syncDarkModeSettings()` re-injects into every open WebView,
  so an SPA that keeps its DOM will still show the old decision until it re-renders.

**Verified:** `:app:testDebugUnitTest` — 190 tests, 0 failures (unchanged count: this round adds UI wiring, and
the rule it calls was covered in r168).

## 168 (MultiAI round 44) — a site the filter gets wrong can now be left alone, by host — 2026-12-17

**State:** `DarkSiteOverrides` holds the sites dark mode must not touch, matched by host, and the injection
points now ask it per URL before applying the filter. No UI sets it yet — the rule and the wiring are in, the
menu item is not. Suite: 190 tests, 0 failures.

**Why:** r166/r167 made pages dark, and the standing "Not done" was that a page the filter renders badly (a
canvas app, a site with its own dark map) could only be fixed by turning dark mode off for everything — which
punishes the pages that were fine. An override that only works per URL would be forgotten on the next link, so
the unit is the host.

**Did:**

- `webview/DarkSiteOverrides.kt` (new) — `Storage` interface, `hosts()`, `isExcluded(url)`, `setExcluded(url,
  excluded)`, `setHostExcluded(host, excluded)`, and the static `hostOf` / `normaliseHost`.
- `WebViewPool` — `darkSiteOverrides` field (null until wired, so behaviour is unchanged without it) and
  `darkModeEnabledFor(url)`; all three injection points now pass a per-URL decision instead of the global flag.
- `DarkSiteOverridesTest` (new, 6 tests).

**Decided:** normalise to lowercase, strip `www.`, strip the port. One site arrives spelled several ways and an
override that missed a spelling would look broken. `about:`, `data:` and `javascript:` URLs have no host and are
never excluded — and never write anything to storage.

**Not done:**

- **No UI.** There is no menu item yet, so nothing sets an override in the app today. `WebViewPool.darkSiteOverrides`
  has to be assigned by the app (with a SharedPreferences-backed `Storage`) and a "Keep this page light" item has
  to be added to the site menu in `BrowserBars` — that is the next round, and it needs a device to verify.
- The override is consulted at injection time only; an already-open page keeps its look until it reloads.

**Verified:** `:app:testDebugUnitTest` — 190 tests, 0 failures (184 before this round; 6 new).

## 167 (MultiAI round 43) — the dark-mode filter and the WebView's own darkening were fighting, and the page came out light — 2026-12-17

**State:** exactly one darkening mechanism is active: the injected CSS filter. WebView's `isForceDarkAllowed`,
`ALGORITHMIC_DARKENING` and the deprecated `FORCE_DARK` are off in both dark and light mode. Suite: 184 tests,
0 failures.

**Why:** r166 added the filter but left the WebView's own darkening switched on by the same flag. The two do not
compose: WebView darkens at paint time and leaves the *computed* styles saying white, so the filter measured a
white page, inverted a page that was already dark, and produced a light page with dark text — in dark mode, on
exactly the pages the feature was built for. The new feature could undo itself and the code looked correct.

**Did:**

- `webview/DarkModeStrategy.kt` (new) — `DarkModeMechanisms(webViewForceDark, cssFilter)` with `isConsistent`
  (never both), and `DarkModeStrategy.forEnabled(enabled)` which returns the WebView mechanism off, always.
- `WebViewPool.applyDarkModeSettings` — reads the strategy instead of `enabled` for all three WebView settings;
  the force-dark strategy is now `DARK_STRATEGY_WEB_THEME_DARKENING_ONLY` in both modes, which matches the
  filter's division of labour (a site with its own dark theme keeps it).
- `DarkModeStrategyTest` (new, 3 tests).

**Decided:** the filter is the mechanism, not the WebView setting. The filter can be reasoned about — it measures
the page, skips pages that are already dark, and can grow a per-site override — while the WebView's darkening is
invisible to the page and cannot be measured against.

**Not done:**

- Still no per-site "keep this one light" override; a page that the filter renders badly can only be fixed by
  turning dark mode off entirely.
- The `FORCE_DARK` path is kept for older WebViews that lack `ALGORITHMIC_DARKENING`, but it is now only ever set
  to OFF, so that branch is dead weight that could be deleted in a later round.

**Verified:** `:app:testDebugUnitTest` — 184 tests, 0 failures (181 before this round; 3 new).

## 166 (MultiAI round 42) — pages that ignore dark mode now get darkened, and their pictures do not turn into negatives — 2026-12-17

**State:** in dark mode, a page that stays light is inverted into a dark one: the root gets a filter, images,
video, canvas, svg and frames get the same filter again to cancel it, and a page that is *already* dark is left
exactly as it is. Suite: 181 tests, 0 failures.

**Why:** he asked for it in his own words — "لو عرفت تضيف dark reader وانت شغال في وضع الدارك مود عشان الصفحات
تتعرض بوضع الدارك يبقى تمام", after fixes and the current work. What the app had was a request, not a result:
it sets `color-scheme`, a `dark` class and `data-theme`, which any site that reads those honours and a site with
a hardcoded white background ignores. Those are most of the pages a person actually opens, and they were the
ones still white.

**Did:**

- `webview/ForcedDarkPages.kt` (new) — `CLASS`, `STYLE_ID`, `DARK_LUMINANCE_THRESHOLD`, `stylesheet()`,
  `applyScript()`, `teardownScript()`, `jsString()`.
- `WebViewPool.buildDarkModeInjectionScript` — appends the forced layer to the on branch and the teardown to the
  off branch. Every existing injection path (page finish, history change, tab restore) already calls this, so
  all three get it with no new call sites.
- `ForcedDarkPagesTest` (new, 7 tests).

**Decided:**

- **Measure, then act.** The page's computed background is read and its relative luminance compared with 0.4
  before anything is inverted. A site that already supports dark is dark, and inverting it would turn the one
  correct page into a white one — the failure mode that makes people switch a feature like this off.
- **`!important` on every rule.** Without it the page's own stylesheet wins and the feature silently does
  nothing, which is worse than not having it.
- **`background-color` as well as the filter.** A transparent root lets the WebView's white show through at the
  edges of a short page.
- **Nothing is written to the site's own preference keys**, same rule as the previous round: setting
  `theme`/`appearance` on a third-party site changed the user's real settings there.

**Not done:**

- No per-site switch: a page that comes out wrong (a canvas app, a site with a dark map) can only be fixed by
  turning dark mode off for everything. A per-host "leave this one light" override is the next step, and it
  needs a place to live in settings.
- The filter is applied once per page finish. A page that swaps its theme later without navigating (some SPAs)
  keeps whatever decision was made at load.
- Verified as text, not as pixels: there is no device or emulator here, so the stylesheet's behaviour on a real
  page is unproven beyond its own invariants (media re-inverted, `!important` present, idempotent, teardown
  complete).

**Verified:** `:app:testDebugUnitTest` — 181 tests, 0 failures (174 before this round; 7 new).

## 165 (MultiAI round 41) — the handoff brief recorded neither the provider nor the time — 2026-12-17

**State:** every saved handoff brief ends with one line — `Generated by Multi-AI Browser · external-api (Groq) ·
20261217_093940` — so a file opened tomorrow still says what produced it and when. Suite: 174 tests, 0 failures.

**Why:** r164 named the answering provider, but only in a snackbar and a log line that scroll past; its "Not done"
said the export still carried the mode and nothing durable. A handoff brief is the one artifact that outlives the
session — it is what gets pasted into another model days later — and the first question about a bad brief is which
provider wrote it. Until now the file had five sections and no answer.

**Did:**

- `TranscriptExporter.withProvenance(content, modeLabel, timestampMs)` — the brief plus a `---` rule and the line.
  A null or blank label reads "unknown mode" rather than printing "null"; the body is trimmed first so a brief that
  already ended in whitespace does not gain a blank line.
- It lives in the class's `companion object`, with `timestampString()`, and the instance method calls it. That is
  the r177 lesson applied before it bites: one function, one place, and reachable from a test without a `Context`.
- `exportHandoffBrief` gained a `modeLabel: String?` parameter; `BrowserViewModel` passes
  `compressionResult.compressionModeLabel`.
- `HandoffProvenanceTest` (new, 4 tests) — the label and timestamp appear, a blank label says "unknown mode", the
  brief's own text survives unchanged above the rule, and the line is the last thing in the file.

**Decided:** put the line at the end, after a rule, not at the top. The five-section format is what a receiving
model reads first, and the provenance is for the human holding the file; a header would push the first section down
and change what a paste looks like.

**Not done:** the timestamp is the moment of export, not of the compression that produced the content — those are
seconds apart in practice, but a brief re-exported later gets the later time. The plain transcript export (`.md`)
still carries no provenance line; only the handoff brief does.

**Verified:** `:app:testDebugUnitTest` — 174 tests, 0 failures (170 before this round; 4 new).

## 164 (MultiAI round 40) — the success message never said which provider answered — 2026-12-17

**State:** a finished summary reports the mode and the provider that produced it — "external-api (Groq)" in the
line the app already shows — so after a failover the user can see which free tier actually answered. Suite: 170
tests, 0 failures.

**Why:** r157 made a request walk a chain, r158-r163 made the cooldowns visible and ordered, and the one thing the
result never said was who answered. On a free tier that is the question: a summary may have come from the fourth
provider after three refusals, and the only trace was a progress line that had already scrolled past.

**Did:**

- `scraper/CompressionService.kt` — the failover loop remembers `answeredByLabel` for the endpoint that produced
  the brief, and `compressionModeLabel` becomes `externalApiLabel(answeredByLabel)`: "external-api (Groq)", the
  mode alone when nothing is known, and cut at 32 characters because a custom endpoint's label is a base URL.
- `ExternalApiLabelTest` (new, 3 tests) — the provider is named and trimmed; an unknown provider falls back to the
  mode alone; a long label is cut and says so.

**Decided:** put it in the existing label rather than a new field. The snackbar already prints
`"Saved 5-section summary (file) · <label> succeeded"`, so one string carries the answer with no change to the UI,
and the label is what the log and the export record too.

**Not done:** the label is not recorded anywhere durable — the export and the saved brief still carry the mode,
not the provider. If a user comes back tomorrow asking which provider a summary came from, the answer is gone.

**Verified:** `:app:testDebugUnitTest` — 170 tests, 0 failures (167 before this round; 3 new).

## 163 (MultiAI round 39) — the status list showed the providers but not the order — 2026-12-17

**State:** the "Provider status" list is numbered in the order a request will actually walk the providers, with
each one's state beside it. Suite: 167 tests, 0 failures.

**Why:** r160 made the walk respect the cooldown record, and r158-r162 made the record honest — but the screen
still listed providers in configuration order with no numbers. So the one question a user has when a summary
fails over ("which one is it trying now?") was answered in the progress line and nowhere else. A list that shows
state without order tells you which providers are resting and leaves you to work out the rest.

**Did:**

- `data/settings/ProviderCooldowns.kt` — `statusRows(chain, now)`: `order()` plus the state, numbered from 1, as
  `StatusRow(position, label, baseUrl, state)` with `ready` derived from the state.
- `ui/SettingsScreen.kt` — renders the numbered rows, the number in the muted colour and the state in the accent
  colour when ready.
- `ProviderCooldownsTest` — two more tests: a resting provider is numbered last and carries its sentence; a list
  with nothing resting is numbered as configured.

**Decided:** the number is the position, not a ranking the app made up. It comes from the same `order()` the
request walk uses, so the screen and the request cannot disagree — the rule that has paid for itself three times
now in this project.

**Not done:** the list is still read when the screen opens rather than observed, so a cooldown that begins while
it is open shows on the next open. Nothing on the screen says *when* a provider last answered, only whether it is
resting.

**Verified:** `:app:testDebugUnitTest` — 167 tests, 0 failures (165 before this round; 2 new).

## 162 (MultiAI round 38) — the status screen said "under a minute" for a provider that said two — 2026-12-17

**State:** a 429 keeps two numbers apart: the pause the retry loop waits (clamped to 10 s) and the schedule the
provider actually asked for (kept, bounded to a day), and the status list shows the second. Suite: 165 tests, 0
failures.

**Why:** r161 noticed this and left it: `parseRetryAfterMs` was written for the pause between retries inside one
request, where waiting longer than ten seconds is worse than failing, so it clamps. r158 then stored that same
clamped number as the cooldown, so a provider that said "Retry-After: 120" was shown as "again in under a
minute". One number, two jobs, and the one the user reads was the wrong one.

**Did:**

- `scraper/CompressionService.kt` — `HttpRetryableException.retryAfterScheduleMs`, parsed by a new
  `parseRetryAfterScheduleMs` (seconds to ms, bounded to 1 s .. 24 h) and carried alongside the existing pause.
  Both `onProviderRefused` call sites for a 429 — the failover walk and the connection test — now pass the
  schedule rather than the pause.
- `ConnectionTestQuotaTest` — the 429 case now asserts the record holds 120 000 ms, not the 10 000 ms clamp, with
  the reason written in place.
- `ProviderCooldownsTest` — `theProvidersOwnRetryAfterReachesTheSentence`: the sentence reads "rate limited ·
  again in about 2 min".

**Decided:** two numbers rather than one with a flag. The pause and the schedule answer different questions and
have different right answers, and a shared field would keep producing this bug every time someone changed one of
them. The pause stays clamped because a mid-request wait of two minutes is a hang from the user's point of view;
the schedule is bounded to a day because a nonsense header should not park a provider for a decade.

**Not done:** a 402/403 still carries no schedule at all — those providers rarely send one, and the record keeps
"out of quota" with no end, which is what the response said. If a provider starts sending Retry-After on 402 it
will be ignored; nothing reads that header on that branch today.

**Verified:** `:app:testDebugUnitTest` — 165 tests, 0 failures (164 before this round; 1 new, 1 corrected).

## 161 (MultiAI round 37) — the Test button was the one path whose result was thrown away — 2026-12-17

**State:** a connection test records what it learned, in both directions: a working test clears a provider's
refusal, and a 402/403/429 test records it — and the message now says "This provider is out of quota." instead of
only the upstream status. Suite: 164 tests, 0 failures.

**Why:** r158-r160 built a record of which providers are resting, r159 kept it honest, r160 read it — and the one
request a user drives by hand still went around all of it. So the status list could say "out of quota" while the
Test button had just succeeded, or "ready" straight after a 402. A user pressing Test is asking the app the same
question the status list answers, and the app was answering it twice with different memory.

**Did:**

- `scraper/CompressionService.kt` — `testConnection` calls `onProviderAnswered` on success and `onProviderRefused`
  on 402/403 and on a 429, with the provider's Retry-After carried through. The failure message gained a headline
  for the two cases a free-tier user meets most: "This provider is out of quota." and "This provider is rate
  limiting."
- `ConnectionTestQuotaTest` (new, 4 tests) — a 402 is recorded and explained; a working test clears an old
  refusal; a 429 is recorded with the retry-after the provider sent; a 401 is *not* recorded, because a bad key
  is not a spent allowance and the user can fix it in ten seconds.

**Decided:** 401 is deliberately not a cooldown. The record exists to answer "can I use this provider now", and a
provider refusing a wrong key is usable the moment the key is fixed; putting it in the resting list would hide
the real problem behind a status that looks like a wait.

**Not done:** `parseRetryAfterMs` clamps a Retry-After into 250 ms .. 10 s, because it was written for the pause
between retries inside one request. The status list now reads that clamped value, so a provider that said "120
seconds" is shown as "again in under a minute". The clamp is right for the retry loop and wrong for the record;
they need to stop sharing one number, and that is the next round's job. The test harness serves HTTP from a bare
`ServerSocket` because MockWebServer is not on this module's test classpath and cannot be added offline.

**Verified:** `:app:testDebugUnitTest` — 164 tests, 0 failures (160 before this round; 4 new).

## 160 (MultiAI round 36) — the app recorded which providers were resting and then ignored it — 2026-12-17

**State:** a provider with a live cooldown is tried after the ones that are ready, so the first request after a
refusal does not pay again for what the file already knows. Suite: 160 tests, 0 failures.

**Why:** r158 wrote the record, r159 kept it honest, and nothing read it. Every request still started with the
active endpoint even when that endpoint had answered "out of quota" seconds earlier — a wasted round trip on a
phone, and on a provider that reports 429 without parking an account, a wasted request too. Three rounds of
plumbing with the last connection missing is the same defect this project keeps producing, one layer up: the
data was right, the decision never asked for it.

**Did:**

- `data/settings/ProviderCooldowns.kt` — `order(chain, now)`: the providers with a live cooldown move to the end,
  in their existing order among themselves, and everything else keeps its order. A chain of one is returned
  untouched.
- `scraper/CompressionService.kt` — takes the store and orders the chain before walking it.
- `ui/BrowserViewModel.kt` — passes the same store the callbacks write to.
- `ProviderCooldownsTest` — four more tests: a resting provider is tried after the ready ones; resting providers
  are moved rather than dropped (all resting keeps the original order); an expired record moves nothing; a
  single-provider chain is untouched.

**Decided:** move, never drop. A record is evidence about the last attempt, not a promise about the next one, and
a chain that refused to try anything because of a line in a file would be worse than a wasted round trip. If
every provider is resting the order is exactly as configured, so the request still happens.

**Not done:** the order is computed when the request starts and not updated mid-walk, so a provider that starts
resting during the walk (the one that just refused) is still tried again if it appears twice in the chain — it
cannot, since the chain is deduped. The status list on the Settings screen still does not show *order*, only
state, so a user cannot see which provider will be tried first.

**Verified:** `:app:testDebugUnitTest` — 160 tests, 0 failures (156 before this round; 4 new).

## 159 (MultiAI round 35) — a provider that answered was still shown as out of quota — 2026-12-17

**State:** a provider that produces a summary clears its own record, so the status list says "ready" again the
moment it works. Suite: 156 tests, 0 failures.

**Why:** r158 decided — correctly — not to invent an expiry for a 402 that arrives without a Retry-After: the
provider said "finished", not "wait five minutes", so the record stays until something replaces it. Nothing ever
did. A provider that reported an exhausted quota once was shown as resting for ever, including after it had
answered the next request. That is the failure this project keeps finding in its own work: a flag whose condition
stopped matching its source, because only one of the two writers was ever written.

**Did:**

- `data/settings/ProviderCooldowns.kt` — `recordSuccess(baseUrl)`: removes that provider's record, trailing slash
  and all, and rewrites the file only when something was actually removed.
- `scraper/CompressionService.kt` — an `onProviderAnswered` callback, invoked with the endpoint that produced the
  brief, so the loop reports both halves of what it learns instead of only the refusals.
- `ui/BrowserViewModel.kt` — wired to `recordSuccess`.
- `ProviderCooldownsTest` — three more tests: an answer clears the record (and a trailing slash still matches); a
  success for a provider with no record changes nothing; the clear survives the process.

**Decided:** the record has two writers now, and the successful one wins on a plain removal rather than on a
"last success" field. A timestamp would have made the screen say "last answered 2 min ago, out of quota since" —
two facts that contradict each other, for a provider that is plainly working. The status list answers one
question: can I use this provider now.

**Not done:** `testConnection` still neither records a refusal nor clears one, so a provider verified from
Settings does not update the list; it is the one path that talks to a provider without going through the
failover loop. The list is still read when the screen opens rather than observed.

**Verified:** `:app:testDebugUnitTest` — 156 tests, 0 failures (153 before this round; 3 new).

## 158 (MultiAI round 34) — the app remembers which provider refused, and says so — 2026-12-17

**State:** every provider that refuses with an exhausted quota or a rate limit is recorded with the status, the
time and how long it said to wait, and Settings shows a "Provider status" list — "ready", or "out of quota ·
again in about 40 min". Suite: 153 tests, 0 failures.

**Why:** this is the last third of his direction, and the one r157 made possible. The failover walk learned
something every time it moved to the next provider — that this one is finished, and until when — and threw it
away. A user on a free tier had no way to see which of their providers was resting; they found out by watching a
summarization fail over, or by trying again and failing again.

**Did:**

- `data/settings/ProviderCooldowns.kt` (new) — one tab-separated line per provider in a small file next to the
  settings: base URL (trimmed, no trailing slash), status, time, retry-after. `snapshot()` drops what has expired
  and rewrites the file rather than growing a history nobody asked for; `describe()` turns a record into a
  sentence a person can read. A null file keeps it in memory, which is what the tests use.
- `scraper/CompressionService.kt` — an `onProviderRefused` callback, invoked on 402/403 (a finished quota) and on
  a 429 that survived its retries. A 5xx is a bad moment, not a spent allowance, and is not recorded.
- `ui/BrowserViewModel.kt` — the store lives beside the service, backed by `filesDir/provider-cooldowns.tsv`, so
  it survives the process being killed.
- `ui/SettingsScreen.kt` — "Provider status": every endpoint in the failover chain, with its state or "ready".
- `ProviderCooldownsTest` (new, 7 tests) — a refusal is remembered and described; a trailing slash is the same
  provider; a cooldown expires when the provider said it would; a 402 with no Retry-After does not expire on its
  own; the record survives the process (a second instance over the same file); recording again replaces the old
  line; a provider that has not refused describes as nothing.

**Decided:** no invented expiry. A 402 with no Retry-After means "finished", not "wait five minutes", so it is
kept until it is replaced — inventing a duration would put a number on the screen the provider never gave. A 429
keeps whatever Retry-After the provider sent, because that one is a real number from the source.

**Not done:** the list is read when the Settings screen opens, so a cooldown that starts while the screen is open
does not appear until it is reopened; there is no live flow behind it yet. The record is written by the
summarization path only — `testConnection` in Settings can also be refused, and its refusals are not recorded.
Nothing is recorded for the web-tab mode, which has no provider to be refused by.

**Verified:** `:app:testDebugUnitTest` — 153 tests, 0 failures (146 before this round; 7 new).

## 157 (MultiAI round 33) — a free provider that runs out of quota hands over to the next one — 2026-12-17

**State:** a summarization request now walks a chain — the endpoint in settings first, then every enabled
profile in priority order — and a provider that reports a finished quota or keeps answering 429 hands over to
the next one instead of ending the request. Suite: 146 tests, 0 failures.

**Why:** this is the half of his direction r156 did not cover. r154-r156 made the *choice* of provider honest
and r156 stopped a paid provider being used by accident, but every request still went to the single endpoint
saved in settings. So the person this work is for — on a free tier — lost the summarization the moment that
tier's quota ran out, with four other free providers already configured in the list and never tried. A free
tier with no failover is a free tier that works until it is used.

**Did:**

- `data/settings/CompressionSettingsRepository.kt` — `ProviderEndpoint` (label, baseUrl, apiKey, modelName,
  providerFormat) and `failoverChain(settings)`: active endpoint first, then enabled profiles in order, each
  endpoint once (same base URL and model = same place), nothing free-only mode refuses, and a keyed endpoint
  with no key skipped while a local one is kept.
- `scraper/CompressionService.kt` — `QuotaExhaustedException` for 402/403 (how the free tiers report an
  exhausted quota) and a `status` on `HttpRetryableException`; `invokeLlmWithRetry` no longer retries a finished
  quota three times on the same key; `compressViaExternalApi` walks the chain, tells the user which provider it
  is switching to, and if none answers, throws a message naming every one that refused. The context-overflow
  re-split now happens per endpoint rather than once for the whole chain.
- `FailoverChainTest` (new, 7 tests) — active first then profiles in order; a disabled profile is absent; the
  same endpoint is never offered twice; free-only leaves only what it would let a request use; a keyed endpoint
  with no key is skipped but a local one is kept; nothing usable gives an empty chain; the format travels with
  the endpoint so a Gemini-shaped profile is not called with the OpenAI shape.

**Decided:** fail over on 402/403 and on 429/5xx that survived their own retries, and on nothing else. A 401 is
a wrong key — the next provider is not the answer to that, and silently moving on would hide the mistake. This
is the r107 rule from the other project: a caller is told what happened, not handed a substitute.

**Not done:** the request path itself is compile-verified but not exercised by a test — `compressViaExternalApi`
is private and needs an OkHttp call per provider, so what is tested is the chain and the shape of the data. The
quota classification (402/403 → `QuotaExhaustedException`) is not unit-tested either; it is two lines at the two
HTTP error sites. There is still no quota/cooldown screen and no record of which provider answered last.

**Verified:** `:app:testDebugUnitTest` — 146 tests, 0 failures (139 before this round; 7 new).

## 156 (MultiAI round 32) — free-only mode: a request to a paid provider is refused before it is sent — 2026-12-17

**State:** a "Free-only mode" switch in Settings. When it is on, a summarization request whose base URL is not a
free provider, not on the device, and not a loopback address is refused with a message naming what it was about
to call. Suite: 139 tests, 0 failures.

**Why:** his direction is to make the app usable for people who do not pay, and r154/r155 made the *choice* of
provider honest — 24 presets, the free ones first, and a picker that can hide the paid ones. None of that stops
the thing that actually costs money: the summarizer sends to whatever `baseUrl` and `apiKey` are saved, whether
that is a free tier or a funded OpenAI key. A mode that only filters a menu would be a label, not a promise.

**Did:**

- `data/settings/CompressionSettingsRepository.kt` — `CompressionSettings.freeOnlyMode` (default off), saved and
  read under `free_only_mode`, and `freeOnlyRefusal(baseUrl, freeOnly)` as the single rule: allowed when the mode
  is off, when the host is on the device or the loopback (`localhost`, `127.0.0.1`, `::1`, `.local`), or when
  the URL matches a preset this build marks `freeTier`; refused otherwise, with the preset's label or the host
  in the message. A blank base URL is left to the more specific "Base URL is missing" error, which fires first.
- `scraper/CompressionService.kt` — the guard runs in `compressViaExternalApi` after the base-URL and key
  checks and before the request is built, so chunked and single-shot summarization are both covered by one call
  site.
- `ui/SettingsScreen.kt` — the switch, above the API section, with what it does written under it (local models
  always count as free).
- `FreeOnlyModeTest` (new, 7 tests) — mode off refuses nothing; a free provider is allowed; a paid one is refused
  and named; a trailing slash or surrounding spaces do not turn a free provider into a paid one; Ollama,
  localhost and a LAN address are allowed; an unknown endpoint is refused and the host is named; a blank base URL
  is left to the other error.

**Decided:** an unknown endpoint is refused rather than assumed free. A custom base URL is an unknown price, and
the mode exists to stop the unknown — but the device and the loopback are allowed without matching a preset,
because Ollama and LM Studio are the case this mode is most useful for and they cost nothing by construction.
The LAN address (`192.168.x.x`) is *not* allowed under free-only: it is somebody's machine and its price is not
this app's to assume. That asymmetry is deliberate and it is in the test.

**Not done:** the guard is compile-verified at its call site but not exercised by a test — `compressViaExternalApi`
is private and reaching it needs a WebView, so what is tested is the rule, not the throw. Free-only mode does not
yet pick a free provider for the user when it refuses (it names the problem and stops), and there is still no
automatic failover to a free provider when a free tier's quota runs out — that is the next round, and it is the
half of his direction this one does not cover.

**Verified:** `:app:testDebugUnitTest` — 139 tests, 0 failures (132 before this round; 7 new). The suite compiles
the main sources, which is what covers the new call site.

## 155 (MultiAI round 31) — the picker asks which providers are free instead of the user knowing — 2026-12-17

**State:** the "Add API Profile" menu is grouped into "Free to start" and "Paid", a "Free providers only" switch
narrows it to the free tier, and a profile whose key is still blank shows a button to the page that issues that
key. Suite: 132 tests, 0 failures.

**Why:** r154 put `freeTier` and `keyUrl` on every preset and nothing read them, so the only way to know a
provider was free was the `-free` in one id. The person this round is for is the one who will not pay: they open
the provider menu, see twenty-four names, and have no way to tell which of them they can start on tonight.

**Did:**

- `data/settings/CompressionSettingsRepository.kt` — `addProviderMenu(freeOnly)` returns the menu as data:
  a free heading, the free presets, a paid heading and the paid presets (dropped in free-only mode), and the
  keyless `web-tab` mode last in both cases, because it is the one option that needs no key at all and free-only
  mode must not be the thing that hides it. `PresetMenuEntry` is top level, not nested in `CompressionSettings`'s
  companion: a classifier nested in a companion object is not reachable through the outer class name, which is
  what the first build of this round failed on.
- `ui/SettingsScreen.kt` — a "Free providers only" switch above the Add button (screen state, not a saved
  setting: it decides what this menu shows, never which profiles run); the menu renders `addProviderMenu`, with
  headings as disabled rows; and each profile card with a blank key shows "Free tier · get a key" or "Get a key"
  opening `keyUrl` through `LocalUriHandler`.
- `ProviderPresetsTest` — two tests: the full menu offers every preset exactly once, free group first, paid
  second, web-tab last; and free-only mode hides the paid providers and the paid heading while keeping web-tab.

**Decided:** the free/paid split is computed in the settings object, not in the screen, so a second screen that
offers providers cannot disagree about which ones are free. That is the same rule that failed me in r147 and
r160: one fact, one function.

**Not done:** no free-only mode for the summarizer itself (this filters the picker, it does not stop a paid
profile already in the list from running), no quota or cooldown screen, no automatic failover on an exhausted
free quota, and none of the 24 endpoints has been called with a real key.

## 154 (MultiAI round 30) — the provider list became data, free tiers first — 2026-12-17

**State:** the app offers 24 AI providers instead of 6, the free ones are listed before the paid ones, and each
preset says whether it is free and where a user gets a key. Suite: 130 tests, 0 failures.

**Why:** his direction this round, in his words: make it easier for users who do not pay, and add as many
providers as possible. Six presets were hard-coded, and "is this free" was knowledge held in nobody's code —
kilo, gemini-free, groq, openrouter and nvidia were a list, and the only thing that said which of them a user
could start on without paying was the `-free` in one id. That is exactly the fact the next feature needs
(free-only mode, a quota screen), so it becomes a field on the preset rather than a rule written somewhere
else later. Same defect as r147 and r160 in a different costume: a fact stored in one place and inferred in
another.

**Did:**

- `data/settings/CompressionSettingsRepository.kt` — `CompressionProviderPreset` gained `freeTier: Boolean =
  false` and `keyUrl: String = ""`. `PRESETS` went from 6 to 24: free tier first (gemini-free, groq, cerebras,
  openrouter, mistral, github-models, sambanova, glm, qwen, together-free, ollama, lmstudio), then paid (kilo,
  openai, anthropic, deepseek, xai, nvidia, perplexity, moonshot, deepinfra, fireworks, cohere), then the keyless
  `web-tab` entry last, which is the default mode and must not be buried. `MAX_API_PROFILES` 10 -> 24, because a
  cap below the preset count silently stops the picker halfway down the list. `FREE_PRESETS` is the filtered
  view, so nothing else has to repeat the list.
- `ProviderPresetsTest` (new, 5 tests) — ids unique and every preset complete; the free set is exactly those
  twelve ids and no paid preset claims to be free; every keyed preset carries an `http` keyUrl; ollama and
  lmstudio are addressed on loopback (a typo there sends a private transcript to a stranger's host); every keyed
  preset speaks the OpenAI-compatible shape, since a preset that quietly claimed another format would look like
  a key problem to the user.
- `CompressionServiceTest` — the old test pinned `assertEquals(6, ...)` and the six ids in order. Its count and
  order assertions moved to `ProviderPresetsTest`; what stays is what that class is about, that the keyless mode
  is still offered and still last. Reason written in place.

**Decided:** the picker in `SettingsScreen` needs no change to show the new providers — it iterates `PRESETS` —
but nothing reads `freeTier` or `keyUrl` yet, so this round adds capability, not a visible feature. The next
round is the screen: a free section with the key link, and free-only mode as a filter over `FREE_PRESETS`.

**Not done:** no free-only toggle, no quota or cooldown screen, no per-provider rate-limit knowledge, and none of
the 24 endpoints has been exercised against a real key — the tests assert the shape of the data, not that the
provider answers.

## 153 (MultiAI round 29) — the text log kept 2000 entries and said nothing about the rest — 2026-12-17

**State:** a saved text log whose buffer was capped now opens with a TRUNCATED LOG note naming how many entries
were dropped. Suite: 125 tests, 0 failures.

**Why:** `MAX_LOG_ENTRIES = 2000` has been enforced since the recorder was written, by dropping the oldest entry
when the buffer is full. Nothing recorded that it happened, and nothing in the saved file said so — so a log
that begins mid-session looks exactly like a log of a session that began there. That is the defect r141 fixed
for the `.har` ("a HAR that shows the newest 200 calls and says nothing is telling its reader they are looking
at the whole session"), still present in the other artifact written by the same save. The `.txt` is the file the
user actually reads and forwards; a truncated one that does not say so is the worse of the two.

**Did:**

- `scraper/DiagnosticRecorder.kt` — `droppedEntries` counted where the buffer is trimmed, reset in
  `startRecording()` with the rest of the session state, and `entryCapNote(dropped)` prepended to the saved
  content. The note says what was dropped, what the cap is, and what that means: anything before the first
  timestamp below happened and is not in this file.
- `DiagnosticLogSectionTest` — no note at zero or below, and the note names the count and the cap.

**Decided:** a header rather than a footer. A reader who scrolls to the end has already read the log as if it
were complete; the one place the correction can change how everything after it is read is the top.

**Not done:** the note counts entries, not time — it cannot say *when* the dropped entries happened, and the
oldest surviving entry's timestamp is the only evidence of where the log begins. Nor does the buffer keep a
first-dropped timestamp, which would make the note say "before 14:02" instead of "before the first timestamp
below".

**Verified:** `:app:testDebugUnitTest --tests DiagnosticLogSectionTest --tests HarExportTest` — 22 tests, 0
failures (`BUILD SUCCESSFUL`, 22 s): `DiagnosticLogSectionTest` 5 (one new), `HarExportTest` 17.

## 152 (MultiAI round 28) — a capture left on another tab kept its turns in a buffer nobody flushed — 2026-12-17

**State:** starting a capture on a new tab closes the one still running on the old tab, so its turns reach the
disk. Suite: 124 tests, 0 failures.

**Why:** `TranscriptStreamBridge` opens a `BufferedWriter` with a 64 KB buffer per session, and assembly reads
the *file*. The view model only reuses a session on the same tab — on a different tab it starts a new one and
replaces `manualCaptureSession` outright, so the old session's writer was never closed: up to 64 KB of captured
turns stayed in memory, the spool on disk was short, and nothing could ever finish or flush it, because the
reference to it was gone. The user's own scrolling had produced turns that the export silently did not contain.

**Did:**

- `ui/BrowserViewModel.kt` — `startManualCapture` closes a session belonging to another tab before opening the
  new one: flush and close, not delete, so the spool stays on disk as evidence even though the caller has
  already moved away and cannot finish it.
- `ManualCaptureAssemblerTest` — two sessions open at once: closing the first puts its turn on disk, and the
  second's turn is not in that file. That is the property the bridge has to hold for the fix to mean anything.

**Decided:** flush rather than abort. Aborting deletes the file, which is the right answer for a capture the
user cancelled and the wrong one for a capture the app abandoned on their behalf — they did the scrolling, so
the partial file is theirs to keep.

**Not done:** the abandoned spool is never surfaced — it sits in app-private `transcripts/` with no row in the
database and no way to finish it from the UI, so "kept as evidence" means "kept, in practice, unseen". A row
with a `partial` flag would be the honest completion of this round, and it needs a schema change.

**Verified:** `:app:testDebugUnitTest --tests ManualCaptureAssemblerTest` — 8 tests, 0 failures (`BUILD
SUCCESSFUL`, 52 s).

## 151 (MultiAI round 27) — a partly-positioned capture was silently interleaved out of order — 2026-12-17

**State:** the assembler has one ordering rule for the whole export, and the file says when that rule was not
document order. Suite: 123 tests, 0 failures.

**Why:** the manual capture writes each turn as the user scrolls, with the turn's page position, and the
assembler sorts by that position. A page that reports no position at all was handled: every capture sits at 0
and the assembler reverses capture order instead, which is right because scrolling up finds the newest turn
first. A page that reported positions for *some* turns and not others was not handled — `sortedBy { position }`
put every unknown at 0, so those turns landed at the top of the export in capture order, interleaved with real
positions and renumbered as if they came first. The header said nothing. That is a silent fidelity failure in
the one artifact whose whole job is fidelity: the file reads perfectly and is in the wrong order.

**Did:**

- `scraper/ManualCaptureAssembler.kt` — mixed positions are now treated like missing ones: if any capture has no
  position, the whole export uses capture order (reversed) rather than half of each rule. `Result` gains
  `orderedByPosition`, and when it is false the markdown carries a note after the header: "N of M turn(s) had
  no page position, so this export is in capture order rather than document order."
- `ManualCaptureAssemblerTest` — one unknown among two known turns: the export is in capture order, the note
  names the count, and the three turns come out in the order the note promises. Fully positioned: document
  order and no note.

**Decided:** one rule for the whole document rather than a best-effort merge. Interpolating an unknown turn
between its neighbours would look tidier and would be a guess presented as an order; saying "capture order" and
naming how many turns are affected is something the reader can act on.

**Not done:** the note is prose, not a field — nothing downstream can read "this export's order is approximate"
without parsing the header. And a capture that reports a *wrong* position (a page whose scroll container moves
mid-capture) is still trusted completely; detecting that needs a monotonicity check the assembler does not do.

**Verified:** `:app:testDebugUnitTest --tests ManualCaptureAssemblerTest` — 7 tests, 0 failures (`BUILD
SUCCESSFUL`, 53 s).

## 150 (MultiAI round 26) — the .har carried every call since launch, and the .txt called it this session — 2026-12-17

**State:** a diagnostic recording now starts with an empty HTTP buffer. Suite: 121 tests, 0 failures.

**Why:** `HarRecorder` is a process-lifetime singleton, `clear()` existed, and **nothing called it**. So the
`.har` written for a recording that began at 14:00 held every call since the app launched, while the `.txt`
beside it said "Saved next to this file as X.har" — introducing, as one session's evidence, a file spanning
hours of unrelated traffic. The drop count had the same scope problem: it was cumulative for the process, so
the truncation note ("N earlier call(s) were dropped from this recording") counted drops from sessions that
were not this one. This is the r148 argument one layer out — that round made the three reads consistent with
each other, and all three were consistently describing the wrong session.

**Did:**

- `scraper/DiagnosticRecorder.kt` — `startRecording()` calls `HarRecorder.clear()` where it already clears the
  text buffer, so the two artifacts are cleared together, which is how they are written.
- `DiagnosticLogSectionTest` — a sample recorded before a recording is gone after `startRecording()`, and the
  drop count is back to zero.

**Decided:** clear at the start of a recording rather than at save. Clearing at save would leave a window in
which the buffer holds a previous session's calls while the new one is running, and the artifact is composed at
the end — so the wrong calls would still be in it if the save path ever changed. The session boundary is where
both artifacts begin, so it is where both buffers are reset.

**Not done:** the listener is attached to the shared OkHttp client for the app's whole lifetime, so calls are
recorded even while diagnostics are off — bounded at 200 samples, and now discarded at the next recording
start, but it does mean a diagnostic can only ever describe calls made after `startRecording()`, not before.
Anything that happened before the user pressed record is not recoverable, and the UI does not say so.

**Verified:** `:app:testDebugUnitTest --tests DiagnosticLogSectionTest --tests HarExportTest` — 21 tests, 0
failures (`BUILD SUCCESSFUL`, 46 s): `DiagnosticLogSectionTest` 4 (one new), `HarExportTest` 17.

## 149 (MultiAI round 25) — the redaction rule kept the one part of a URL that can hold a credential — 2026-12-17

**State:** `UrlRedaction` drops userinfo, so a key carried before the first `/` no longer reaches either the
`.har` or the text log. Suite: 120 tests, 0 failures.

**Why:** the rule is "keep the host, drop everything after it", and its own KDoc says that removes the whole
class of credentials-in-URL instead of enumerating parameter names. It does not: the part before the first `/`
is the *authority*, not a host, and the authority can carry `user:password@`. The shape that matters here is
`https://sk-…@api.example.com`, which several OpenAI-compatible gateways accept as an API key in the username
position — and this app lets the user type any base URL. So the exact class the file claims to have removed
survived in the one part it deliberately kept, in both artifacts, including the one written to be handed to
someone else.

**Did:**

- `scraper/UrlRedaction.kt` — the regex is now `(scheme://)(?:[^/@\s]*@)?(host[:port])(/path)?`, with the
  userinfo matched before the host group so `[^/\s]+` cannot swallow it. Both entry points compose their
  output through one private `safeUrl(match)`, so `redact` and `redactAll` cannot drift — the drift between
  two copies of this rule is what r137 and r149 are both about.
- `HarExportTest` — a key-as-username URL loses the key and the password and keeps the host; the same line
  inside log text loses it too; a port survives; userinfo with no password is still userinfo; a URL with no
  path is unchanged.

**Decided:** drop userinfo rather than replace it with a placeholder. A username is not part of a diagnosis,
and `[redacted]@host` still prints that there was a credential and roughly how long it was. The path
placeholder stays because it says something true and useful: a path existed and was removed.

**Not done:** a URL without a scheme (`api.example.com/v1?key=…`) is still returned unchanged, because the rule
is written for what a WebView request actually contains. That is a real hole for any caller that ever passes a
hand-typed string, and it is recorded rather than fixed: guessing a scheme is how a redactor starts mangling
text. Also unchanged: the text log does not redact credential-shaped strings that are not URLs (a key pasted
into an error message), which no rule here attempts.

**Verified:** `:app:testDebugUnitTest --tests HarExportTest --tests DiagnosticLogSectionTest` — 20 tests, 0
failures (`BUILD SUCCESSFUL`, 19 s): `HarExportTest` 17 (one new), `DiagnosticLogSectionTest` 3.

## 148 (MultiAI round 24) — the save path read a live buffer three times, and said nothing when it had no .har — 2026-12-17

**State:** one snapshot feeds the `.har` body, its emptiness test and its truncation note, and the text log
states which of the three things happened to the file beside it. Suite: 119 tests, 0 failures.

**Why:** two defects of the same shape in `saveToDownloads`, both left one layer below their own fix.

1. r145 argued that the export must happen once, because two exports are two snapshots of a live buffer. The
   code then took **three** reads of that buffer: `HarRecorder.export()` (which snapshots internally),
   `HarRecorder.snapshot()` for the emptiness test, and `HarRecorder.droppedCount()` for the truncation note.
   So the bytes written, the decision to write them, and the note describing the recording could each
   describe a different moment — the argument of r145 applied to the read and not carried out.
2. When there was no `.har`, `httpCallsSection` returned `""`. A reader of the `.txt` could not tell "this
   session recorded no calls" from "the file could not be written": the silent-absence defect r141 fixed for
   the truncation note, one case over. r145 made the section honest about *when* the file was written and
   left it silent about *why it was not*.

**Did:**

- `scraper/HarRecorder.kt` — `snapshotWithDropped()`: the samples and the drop count from one lock read.
  `export()`, `snapshot()` and `droppedCount()` stay, because other callers want them singly.
- `scraper/DiagnosticRecorder.kt` — `HarStatus { WRITTEN, NO_CALLS, WRITE_FAILED }`, decided from that one
  snapshot (`samples.isEmpty()` means no calls; the write's own result means failed or written), and
  `httpCallsSection(status, …)` which always emits the section header and then says which case it is. A
  truncation note is printed in all three, because a truncated recording is truncated either way.
- `DiagnosticLogSectionTest` — no-calls and write-failed each name their reason and never claim a sibling
  file; the truncation note survives the no-file case.

**Decided:** keep the section in the log rather than dropping it when there is no file. A section that is
absent for two different reasons is worse than a section that is present and says which — the file exists to
be handed to someone else, and they cannot ask a question of a file.

**Not done:** `saveToDownloads` itself is still untested end to end (it needs a `Context` and MediaStore), so
`HarStatus` is tested as the pure function it is and its wiring is compile-verified only. And the `.har` is
still written before the "no logs recorded yet" early return, so that path can leave a `.har` in Downloads
while the user is told nothing was saved; it is close to unreachable (the composed content is never blank
once logcat is appended) and is recorded here rather than fixed with a test that cannot run.

**Verified:** `:app:testDebugUnitTest --tests DiagnosticLogSectionTest --tests HarExportTest` — 19 tests, 0
failures (`BUILD SUCCESSFUL`, 49 s): `DiagnosticLogSectionTest` 3, `HarExportTest` 16.

## 147 (MultiAI round 23) — r146's own defect: the ratio reached one branch of three — 2026-12-17

**State:** the measurement is logged once for every successful handoff and shown on all three success
paths, including the injection one. Suite: 119 tests, 0 failures.

**Why:** r146 added `measurementLine()` and used it in the snackbar of the branch that opens the target
picker. The other two success paths — the automatic handoff to a pre-chosen target, and the quick-summary
dialog, which is the path that finishes without a picker — said "saved" and nothing else. So the round that
existed to stop a number being computed and shown to nobody fixed one of the three places it was shown, which
is the same defect one layer over, committed by the fix for it.

**Did:**

- `model/AiTab.kt` — `HandoffReadyEvent.briefMeasurement: String = ""`. The number rides with the event
  because the injection path only has the event in hand; recomputing it there would mean a second copy of the
  formatting rule, which is what r142 and r146 both argued against.
- `ui/BrowserViewModel.kt` — the measurement is computed and logged (`COMPRESSION_RESULT`) once, before the
  branch, so every success leaves the same trace; both "Saved …" snackbars append it; and
  `transferHandoffToTarget` appends it to the injected-success snackbar, where the brief actually lands.
- `scraper/CompressionService.measurementSuffix(line)` — one function for " · line", empty for an empty line.
  Three call sites, one rule.
- `CompressionRatioTest.theSuffixIsEmptyWhenThereIsNothingToSay` — blank and empty give no suffix, a real line
  is prefixed exactly once.

**Decided:** carry the value on the event rather than pass it into `transferHandoffToTarget` as a parameter.
The transfer is called from two places (the automatic path and the picker) and both then read the same event;
a parameter would have to be threaded through both and would be missing from any future caller by default,
which is precisely how this defect happens. A defaulted field on the event cannot be forgotten by a caller
that already has the event.

**Not done:** the value is not persisted, so a handoff restored from Room after a restart shows the brief
without its measurement — the same gap r146 named for `ChatTranscriptEntity`, still open. And the injection
snackbar's five variants now share one suffix, but none of them is unit-tested: they are inside a coroutine
that needs a WebView.

**Verified:** `:app:testDebugUnitTest --tests CompressionRatioTest` — 6 tests, 0 failures (`BUILD SUCCESSFUL`,
63 s). The main sources compile as part of that task.

## 146 (MultiAI round 22) — the measured ratio finally reaches the user — 2026-12-17

**State:** the brief's achieved ratio appears in the handoff snackbar and in the diagnostic log. Suite: 118
tests, 0 failures.

**Why:** row 2 of the comparison map adopted LLMLingua's idea — report what the brief achieved, not just what
it was allowed to spend — and `CompressionResult` has carried `achievedRatioPercent`, `withinBudget`,
`sourceChars`, `briefChars` and `targetBudgetChars` since. Nothing read any of them. The success snackbar said
the mode and the file names; the diagnostic said nothing. So the number the feature exists for was computed
on every handoff and shown to nobody — the same "recorded and reported nowhere" shape r135 named for the
selector version, and the same fix one layer up.

**Did:**

- `scraper/CompressionService.kt` — `CompressionResult.measurementLine()`: "brief 10% of source (2000 / 20000
  chars), within the 5000-char budget" / "OVER the …" / no budget clause when none was set, and empty when
  there is no source to measure against (rather than "0% of 0").
- `ui/BrowserViewModel.kt` — the handoff success snackbar appends that line, and it is logged as
  `COMPRESSION_RESULT` so a diagnostic carries the measurement too.
- `CompressionRatioTest` — within budget, over budget, no budget, and nothing to measure.

**Decided:** one function for the sentence rather than formatting at the snackbar and again in the log. The
same argument as r142: a fact written in two places drifts, and this one has already been unwritten once.

**Not done:** the hop's stored record (`ChatTranscriptEntity`) still has no ratio column, so a past handoff
cannot be compared with a later one — the number is shown at the moment it is produced and then forgotten.

**Verified:** `:app:testDebugUnitTest --tests CompressionRatioTest` — 5 tests, 0 failures (`BUILD SUCCESSFUL`,
57 s). Full suite — 118 tests, 0 failures (8 s).

## 145 (MultiAI round 21) — the text log claimed a .har before writing it — 2026-12-17

**State:** the .har is exported and written first, and the .txt names it only when that write succeeded. Suite:
117 tests, 0 failures.

**Why:** `saveToDownloads` composed the whole text log — including "Saved next to this file as X.har" — and
then wrote the text, and only afterwards attempted the HAR. So a failed HAR write left a log pointing at a
file that does not exist, in the one artifact whose job is being handed to someone else. It also called
`HarRecorder.export()` twice, which is two snapshots of a live buffer: the note and the file could describe
different sets of calls.

**Did:**

- `scraper/DiagnosticRecorder.kt` — the HAR is exported once and written before the text is composed;
  `harWritten` is the actual result. The "HTTP CALLS" section moved into
  `httpCallsSection(harWritten, harFileName, truncationNote)`, which returns empty when the write failed.
  The confusing `textWritten` local is now `textFailure`, and the helper's contract ("null when it was
  written") is stated at the call site.
- `DiagnosticLogSectionTest` (new) — no section when the HAR was not written (with and without a truncation
  note), the section names the file and says what it is, and the note appears only when there is one.

**Decided:** write the side file first and describe it afterwards, rather than describe it and hope. The text
log is the primary artifact, so it must not be the one carrying an unverified claim.

**Not done:** `saveToDownloads` itself still has no test — it needs a `Context`, which is the Robolectric
limit recorded since r134. What is verified is the section builder and that the file still compiles and the
suite passes.

**Verified:** `:app:testDebugUnitTest --tests DiagnosticLogSectionTest --tests HarExportTest` — 19 tests, 0
failures (`BUILD SUCCESSFUL`, 11 s). Full suite — 117 tests, 0 failures (7 s).

## 144 (MultiAI round 20) — the manual capture can say which generation it resolved — 2026-12-17

**State:** the manual-scroll start response reports the resolved selector generation, the capture session
keeps it, and the `manual_scroll` header writes it. Suite: 114 tests, 0 failures.

**Why:** r143 put the generation in the whole-page export header and named this path in its own "not done":
the renderer *did* resolve a generation (the block at `buildManualCaptureScript` mirrors the whole-page
resolution since r134) but never reported it back, so the header for a manual capture could not say which
selectors produced the file. The file a user gets from the manual path was the last one still unable to
answer the question the versioned table exists for.

**Did:**

- `scraper/TranscriptExtractor.kt` — the `started: true` response of `buildManualCaptureScript` carries
  `matchedVersion: (typeof cfg !== 'undefined' && cfg && cfg.matchedVersion) || null`, the same guard the
  extraction script uses, so a resume path where `cfg` is not in scope reports null instead of throwing.
- `ui/BrowserViewModel.kt` — `ManualCaptureSession` gains `matchedSelectorVersion`, read from the start
  response (`"null"` and blanks normalised to null), and passed to `formatTranscriptHeader`.
- `TranscriptExtractorTest` — the manual-capture script text carries the field, so a later edit that drops it
  fails a test rather than silently reverting to silence.

**Decided:** normalise `"null"` to null at the boundary. `optString` returns the string `"null"` for a JSON
null, and a header line reading `Selectors: null` is worse than no line at all.

**Not done:** the assertion is on the generated script's text, not on a capture that ran — driving
`buildManualCaptureScript` needs a WebView. What is verified is that the field is emitted, that the session
threads it, and that the header prints it when present (r143's test).

**Verified:** `:app:testDebugUnitTest --tests TranscriptExtractorTest --tests ManualCaptureAssemblerTest
--tests SelectorVersioningTest` — 40 tests, 0 failures (`BUILD SUCCESSFUL`, 1 m 2 s). Full suite — 114 tests,
0 failures (8 s).

## 143 (MultiAI round 19) — the exported markdown says which selector generation ran — 2026-12-16

**State:** the transcript header carries a `Selectors` line when the page reported a generation. Suite: 113
tests, 0 failures.

**Why:** r135 put `matchedSelectorVersion` on the transcript, r136 in the diagnostic log, and both rounds
noted the same remaining gap — the markdown export. That export is the artifact the user actually keeps and
hands to someone else, and it was the last place that could not answer "which selectors produced this",
which is the whole reason the versioned table exists. Three rounds after the fact was first recorded, the
file a reader opens still said nothing.

**Did:**

- `scraper/TranscriptExtractor.kt` — `formatTranscriptHeader` and `formatTranscriptMarkdown` take
  `selectorVersion: String? = null` and emit `- **Selectors**: <generation>` after the extraction line when
  it is present. The parse path passes `matchedSelectorVersion` through.
- `TranscriptExtractorTest` — the header carries the generation when given, and omits the line entirely when
  there is none, so a page with no versions does not print an empty field.

**Decided:** omit rather than write "profile default" in the export. The log says "profile default" because
a null there reads as a missing value in a diagnostic; the export is read by a person, and a line that only
ever says "default" is noise in every transcript from every provider without versions.

**Not done:** the manual-capture path (`BrowserViewModel`, the manual_scroll header) still does not pass a
version — the session object it builds from does not carry one. That is the same gap one path over, and it
needs `ManualCaptureAssembler` to thread the value from the capture session, which is a bigger change than
this round.

**Verified:** `:app:testDebugUnitTest --tests TranscriptExtractorTest --tests ManualCaptureAssemblerTest` — 27
tests, 0 failures (`BUILD SUCCESSFUL`, 59 s, compile included). Full suite — 113 tests, 0 failures (7 s).

## 142 (MultiAI round 18) — the text log now says the recording was truncated too — 2026-12-16

**State:** one function builds the truncation sentence and both artifacts use it. Suite: 112 tests, 0
failures.

**Why:** r141 put `droppedCalls` into the HAR and named the gap in its own notes: the text log beside it said
nothing, so a reader of the `.txt` alone still took 200 entries for the session. Two artifacts, one save,
one of them silent — the same shape as r137's URL and r138's error string, and the reason those two rounds
ended in a shared rule instead of two fixes.

**Did:**

- `scraper/HarExport.kt` — `truncationNote(droppedCalls): String?`, null when nothing was dropped. `from()`
  uses it for `log.comment`, so the wording has one home.
- `scraper/DiagnosticRecorder.kt` — after the "Saved next to this file as X.har" line, appends the note when
  there is one, from `HarRecorder.droppedCount()`.
- `HarExportTest` — the note is null at zero and at negative, carries the count and the buffer size when it
  exists, and is byte-identical to the HAR's `comment`.

**Decided:** build the sentence once and pass it around rather than repeat it in two string builders. r141's
gap existed because the same fact was written in one place and not the other; the fix is to make writing it
twice impossible.

**Not done:** `DiagnosticRecorder.saveToDownloads` needs a `Context`, so the line it now appends has no test
— the function it calls does. The `.txt` side is verified by compiling and by the shared function's test,
not by asserting the assembled file.

**Verified:** `:app:testDebugUnitTest --tests HarExportTest` — 16 tests, 0 failures (`BUILD SUCCESSFUL`,
22 s). Full suite — 112 tests, 0 failures (`BUILD SUCCESSFUL`, 7 s).

## 141 (MultiAI round 17) — a truncated recording now says it is truncated — 2026-12-16

**State:** the HAR carries `log.comment` and `_droppedCalls` when calls aged out of the buffer. Suite: 111
tests, 0 failures.

**Why:** `HarRecorder` keeps the newest `MAX_SAMPLES` (200) calls and drops the oldest silently. So a HAR
exported after a long session showed 200 entries and said nothing about the rest, and a reader — the
person the file exists for — takes that as the session. This is the same defect shape as the OmniAndroid
rounds of this evening (a total that was a floor presented as a total) in a different project: an answer
that is arithmetically right and factually misleading.

**Did:**

- `scraper/HarRecorder.kt` — a `dropped` counter incremented where the buffer evicts, `droppedCount()`,
  reset in `clear()`, and `export()` passing it to the exporter. `record()` is now `internal` so a test can
  drive the buffer directly; the listener is the only production caller.
- `scraper/HarExport.kt` — `from(..., droppedCalls: Long = 0)`; when non-zero the log gains a `comment`
  (HAR 1.2's own optional field, so tools that ignore it lose nothing) and a `_droppedCalls` extension.
- `HarExportTest` — a truncated document says how many were dropped; a complete one has neither field, so
  the line means something when it appears; and the recorder keeps the newest 200, reports 5 dropped,
  starts at the sixth call, and resets on `clear()`.

**Decided:** report the count in the document rather than raise the cap. A diagnostic is a snapshot by
design and the cap is what keeps it one; the defect was silence, not the limit.

**Not done:** the text log does not say the same thing — it lists the logcat tail and the HTTP-calls note,
and a reader of the `.txt` alone still has no way to know calls were dropped. Also, `comment` is only
understood by readers that render it; Chrome DevTools shows the entries and ignores it, so the count is
there for anyone who opens the file as JSON.

**Verified:** `:app:testDebugUnitTest --tests HarExportTest` — 15 tests, 0 failures (`BUILD SUCCESSFUL`,
47 s). Full suite — 111 tests, 0 failures (`BUILD SUCCESSFUL`, 7 s).

## 140 (MultiAI round 16) — a credential header nobody listed is redacted too — 2026-12-16

**State:** header redaction matches name fragments, not only the six exact names it used to. Suite: 109
tests, 0 failures.

**Why:** r139 closed the URL rule and named this as the remaining hole: `SENSITIVE_HEADERS` is a fixed
list, so a provider that authenticates with a header nobody thought of went out in clear. The list can
only ever be complete about the providers someone remembered, and this app lets the user point it at any
OpenAI-compatible endpoint. `X-Auth-Token`, `X-Amz-Security-Token`, `X-Goog-Api-Key` and `x-session-id`
are all real shapes and none of them was on it.

**Did:**

- `scraper/HarExport.kt` — `isSensitiveHeader(name)`: the exact list first, then a fragment list
  (`auth`, `cookie`, `api-key`, `api_key`, `apikey`, `token`, `secret`, `session`, `signature`,
  `credential`, `password`, `passwd`, `bearer`). `headersJson` calls it instead of the set membership
  test.
- `HarExportTest` — four unlisted credential headers are redacted and two innocuous ones (`Content-Type`,
  `Accept-Encoding`) keep their values, so the test pins both directions.

**Decided:** match fragments rather than extend the list, and accept over-redaction. A hidden innocuous
value costs a diagnostic detail; a shown credential costs an account. The direction of the error is the
whole decision, and it is written where the list is.

**Not done:** a credential in a header whose *name* gives no hint — `X-Custom: sk-…` — still passes, and
no rule short of inspecting values would catch it. Values are deliberately not pattern-matched, because a
false positive there would hide real diagnostic content with no way for the user to tell why.

**Verified:** `:app:testDebugUnitTest --tests HarExportTest` — 13 tests, 0 failures (`BUILD SUCCESSFUL`,
52 s). Full suite — 109 tests, 0 failures (`BUILD SUCCESSFUL`, 8 s).

## 139 (MultiAI round 15) — the redaction rule is now enforced by a test, not by memory — 2026-12-16

**State:** one test walks every string in the emitted HAR and requires every URL in it to be in the
redacted shape. Suite: 108 tests, 0 failures.

**Why:** r137 fixed the request `url`, r138 fixed `_error`, and both were the same rule applied one field
at a time by whoever remembered it. A third field added later would have to remember too — which is
exactly what r138 wrote down as its own gap. A rule that lives in two call sites and a comment is not
enforced; it is remembered.

**Did:**

- `HarExportTest` — `nothingInTheDocumentCarriesAQueryOrAPath`: walks the parsed document recursively
  (objects, arrays, strings) and asserts every `http…` substring matches
  `^https?://[^/\s]+(/\[path\])?$`. The fixture carries a query-string key, a conversation id and a
  failed-call message that quotes a URL, so all three fields are exercised at once.
- **The guard was proved to bite.** Reverting `put("url", UrlRedaction.redact(sample.url))` to
  `put("url", sample.url)` makes exactly this test fail (`BUILD FAILED`, `nothingInTheDocumentCarries…`);
  restoring it turns the suite green again. A guard nobody has seen fail is a guard nobody knows works.

**Decided:** assert the *shape* of a URL rather than a blacklist of parameter names, and walk the whole
document rather than a list of fields. The failure this defends against is a field nobody thought to name,
so naming fields in the test would reproduce the bug in the test.

**Not done:** the walk only inspects strings containing `http`, so a secret that is not part of a URL still
passes. Header redaction is still a fixed name list, and a provider that authenticates with a header
nobody listed (an `x-auth-token`, say) would survive both the list and this test.

**Verified:** `:app:testDebugUnitTest --tests HarExportTest` — 12 tests, 0 failures. Full suite — 108 tests,
0 failures (`BUILD SUCCESSFUL`, 13 s). Negative control as described above: 1 test failing when the rule is
broken, green when restored.

## 138 (MultiAI round 14) — the failed-call message carried the URL r137 had just redacted — 2026-12-16

**State:** `_error` in the HAR is written through the same redaction as the request `url`. Built, 11 tests
green in `HarExportTest`.

**Why:** r137 stopped the HAR writing the full request URL and named this in its own "not done": the error
string was the same leak one field over. `HarRecorder` fills `error` with
`ioe.javaClass.simpleName + ": " + ioe.message`, and a socket or TLS message quotes the URL it could not
reach, query string included. So the leak survived in the one field a reader actually goes looking at when
a call failed.

**Did:**

- `scraper/HarExport.kt` — `_error` is `sample.error?.let { UrlRedaction.redactAll(it) }`, with the reason
  written at the call site.
- `HarExportTest` — a failed call whose error quotes `?key=AIzaSECRET&conv=42` records the host and
  `[path]`, keeps the exception name and the message's shape, and carries neither the key nor the id.

**Decided:** redact the message rather than rewrite what the recorder stores. The recorder's job is to
record what happened; the exporter's job is to decide what may leave the app, and it is already the place
where headers and the URL are decided. Keeping one choke point is what made this fix three lines.

**Not done:** the two fields are now covered, but nothing enforces it structurally — a third field added
later can forget. A test that walks the emitted JSON for any `http` substring with a `?` would catch that
class; it is not written.

**Verified:** `:app:testDebugUnitTest --tests HarExportTest` — 11 tests, 0 failures, `BUILD SUCCESSFUL`
(48 s, compile included, cold after a sandbox restart).

## 137 (MultiAI round 13) — the .har kept the URL the text log refused to share — 2026-12-16

**State:** one redaction rule now covers both files a diagnostic save writes. The HAR's request `url`
keeps the scheme and host and nothing after them. Built, 106 tests green.

**Why:** `DiagnosticRecorder` has redacted URLs in the text log since it was written — host kept, path
and query dropped, with the reason in the code: provider URLs carry conversation ids and the log is meant
to be shared. The `.har` written beside it in the same save wrote `sample.url` whole. So the two artifacts
of one button disagreed, and the one that kept the secret is the one whose entire purpose is being handed
to someone else. The query string is the sharper half: credentials normally ride in a header here (the
Gemini key does, and r132's redaction catches it), but any OpenAI-compatible base URL a user configures
may take one as `?key=` or `?api-key=`, which a header rule can never see.

**Did:**

- `scraper/UrlRedaction.kt` (new) — `redact(url)` and `redactAll(text)` over one regex: group 1 is
  `scheme://host`, everything from the first `/` is replaced with `/[path]`.
- `scraper/HarExport.kt` — the request `url` is written through `UrlRedaction.redact`; the class doc now
  says headers were only half of what could leak.
- `scraper/DiagnosticRecorder.kt` — its private regex and replacement are gone; `redactUrls` delegates to
  `UrlRedaction.redactAll`, so the two call sites cannot drift again.
- `HarExportTest` — three tests: a URL with `?key=` and a conversation id loses both and keeps the host, a
  URL with no path stays its host, and the log-text path and the HAR path produce the same redaction.

**Decided:** drop everything after the host instead of enumerating sensitive parameter names. A list of
names is always one name short, and the path is not what a HAR is read for. The trade is real and stated:
the HAR no longer shows which endpoint was called, only the host — method, status, timings, header names
and sizes all survive, which is what the file is for.

**Not done:** `HarSample.error` is written verbatim, and an exception message can contain the URL that
failed — including its query. That is the same leak one field over and it is not fixed here. Also still
open from 135: the markdown header does not carry the selector generation.

**Verified:** `:app:testDebugUnitTest --tests HarExportTest` — 10 tests, 0 failures, `BUILD SUCCESSFUL`
(19 s). Full suite `:app:testDebugUnitTest` — 106 tests, 0 failures, `BUILD SUCCESSFUL` (34 s).

## 136 (MultiAI round 12) — the diagnostics file says which selector generation ran — 2026-12-16

**State:** both extraction paths now write the selector generation into the diagnostic log, so the file a
user attaches when a capture looks wrong answers "which selectors produced this". Built, 103 unit tests
green.

**Why:** round 11 put `matchedSelectorVersion` on the transcript, which reaches the saved markdown and
nothing else. The artifact people actually attach to a bug report is the diagnostic log, and it said
nothing about the generation — so the one question the versioned table exists to answer ("the new
selectors are wrong" or "the old selectors were still in force") still needed someone to read the source.

**Did:**

- `ui/BrowserViewModel.kt` — the Tier 1 success line appends `(selectors: …)`. The Tier 2 / manual capture
  path gains an `EXTRACTION_COMPLETE` line carrying the message count, the provider and the generation.
  It is placed before the empty-transcript check, so a zero-message capture also records which generation
  was in force — the case where the question matters most.

**Decided:** the log says `profile default` rather than `null` when the page reported no generation, because
a null in a log reads as a missing value instead of a deliberate state.

**Not done:** the markdown header still does not carry the generation (it is in the payload, not the header
line), as noted in 135. Also recorded, not fixed: after this sandbox restarted, the Kotlin incremental cache
reported `COOLDOWN_FIVE_HOURS_MS` unresolved in `BrowserViewModel.kt` although `AiTab.kt` declares it at
top level; deleting `app/build/kotlin/compileDebugKotlin/cacheable/caches-jvm` and recompiling cleared it
in 29 s. No code was wrong, but the error looks exactly like real breakage and cost a round.

**Verification:** `:app:compileDebugKotlin` BUILD SUCCESSFUL. `:app:testDebugUnitTest` 103 tests, 0
failures. No unit test covers the two log lines themselves; they are strings built at the call site and
the suite proves only that the class still compiles and behaves.

## 135 (MultiAI round 11) — the transcript says which selector generation produced it — 2026-12-16

**State:** the extraction result carries `matchedVersion` from the page, and the transcript records it as
`matchedSelectorVersion`. Built, 49 tests green across the four touched classes.

**Why:** round 10 closed the versioning mechanism and noted that `cfg.matchedVersion` was recorded and
reported nowhere. That makes a capture unreproducible in a specific way: the same profile reads a
redesigned page with a different generation, and nothing in the transcript says which one ran. The next
person to see an odd extraction has no way to tell "the new selectors are wrong" from "the old selectors
were still in force" — and that is exactly the question the versioned table exists to answer.

**Did:**

- `scraper/TranscriptExtractor.kt` — both return paths of the extraction script report
  `matchedVersion: cfg.matchedVersion || null` (the error path guards `cfg` because it may not exist when
  the script failed before defining it). `ExtractedTranscript` gains `matchedSelectorVersion`, parsed
  from the payload and null when absent or `"null"`.
- `SelectorVersioningTest` — two tests: a payload with a generation records it, and a payload with
  `null` records nothing rather than the string `"null"`.

**Decided:**

- **A field on the transcript, not a log line.** A log is read when something already went wrong; the
  transcript is what gets kept, exported and looked at later, so the fact belongs there.
- **Null, not an empty string or `"default"`.** A profile with no versions has not resolved to a
  generation, and inventing a label for that case would make the field useless for telling the two apart.
- **The error path reports it too.** A failed extraction is exactly when knowing which selectors were in
  force matters.

**Not done:**

- It is not in the markdown header. The header is what a reader of the transcript sees, and adding a line
  there changes a format other things parse; the field is on the model, so a caller can print it.
- Not written to the diagnostics log either. One place first; if the field proves useful, the recorder can
  pick it up from the transcript it already logs.
- No live page has exercised it: no provider ships a `versions` array yet, so the field is null in
  practice until one does.

**Verified:** `:app:compileDebugKotlin` — `BUILD SUCCESSFUL` (16 s). `:app:testDebugUnitTest` for
`SelectorVersioningTest`, `TranscriptExtractorTest`, `HandoffInjectorTest`, `HarExportTest` — 49 tests,
0 failures, `BUILD SUCCESSFUL` (11 s for the touched class, 5 s for the set).

## 134 (MultiAI round 10) — the manual-capture path resolves the same generations — 2026-12-16

**State:** both extraction scripts now carry the profile's selector generations and resolve them the
same way. Built, 51 tests green across the five touched classes.

**Why:** round 7 wired versioning into `buildExtractionScript` and left `buildManualCaptureScript`
reading only the flat selectors, and said so. That gap is worse than it looks: the manual-scroll path is
what renders a handoff turn by turn, and the whole-page scan is what produces the transcript it feeds.
Two paths that disagree about which selectors describe the page produce a render of one generation's
markup interpreted with another generation's selectors — a transcript that looks right and is not.

**Did:**

- `scraper/TranscriptExtractor.kt` — `buildManualCaptureScript` emits `versions` into its `cfg` the same
  way the extractor does, and carries the same resolver block at the top: newest generation whose turn
  selector matches wins, no match leaves the flat selectors alone, and `cfg.matchedVersion` records what
  was used.
- `SelectorVersioningTest` — one more test: the manual-capture script carries both generations
  newest-first and the resolver, so the two paths cannot drift without a test failing.

**Decided:**

- **The resolver is duplicated in the two scripts, not factored into a shared prelude.** Both scripts are
  strings built for `evaluateJavascript`; a shared Kotlin string constant would save eight lines and
  couple two call sites that are read independently. The test is what keeps them in step, and it is
  cheaper to understand than the indirection.
- **Same rule in both, not a different one for the renderer.** The renderer sees one turn at a time, but
  the question it asks ("which selectors describe this page") is the same question.

**Not done:**

- Still no page has been run against either path; the tests assert what the scripts carry, not what a
  live ChatGPT page resolves to. This is the boundary every extraction change in this repo has.
- No provider ships a `versions` array yet, so both paths are inert until one does — which is the right
  state for a mechanism whose matching half cannot be tested here.
- `cfg.matchedVersion` is recorded but nothing reports it to the user or the diagnostics. Surfacing it
  would be a small, useful next round.

**Verified:** `:app:testDebugUnitTest` for `SelectorVersioningTest`, `TranscriptExtractorTest`,
`HandoffInjectorTest`, `HarExportTest`, `CompressionRatioTest` — 51 tests, 0 failures,
`BUILD SUCCESSFUL` (30 s for the touched classes, 4 s for the set).

## 133 (MultiAI round 9) — the diagnostic now writes the HAR beside the log — 2026-12-16

**State:** saving a diagnostic writes two files with one action: the text log as before, and a `.har`
next to it containing the app's own HTTP calls. The text file says so. Built, 46 tests green across the
four touched classes.

**Why:** round 8 built the recorder and the export and left them unrequested, which is a feature nobody
can reach. The reason it was left for its own round is real: it changes a file the user already
downloads.

**Did:**

- `scraper/DiagnosticRecorder.kt` — `saveToDownloads` factored into `writeDownload(context, name,
  mimeType, content)` and called twice. The text log gains a short HTTP section that names the `.har`
  file and says what it is (opens in DevTools, credentials redacted, bodies not stored) — a second file
  appearing next to the first with no explanation is worse than not writing it. The HAR write is
  best-effort: a failure there must not turn a successful log save into an error, and the text file is
  the primary artifact.
- `HarExportTest` — one more test for the naming rule that makes "beside it" true
  (`diagnostic_<ts>.txt` → `diagnostic_<ts>.har`).

**Decided:**

- **Two files, not one.** Appending HAR JSON inside a `.txt` produces something no tool opens, which
  defeats the entire reason for adopting the format.
- **The log announces the HAR.** A file that appears without explanation is one the user will not know
  to open, and the message is also where "redacted, no bodies" belongs — before someone shares it.
- **Best-effort HAR.** The log is what the user asked for; the HAR is an addition. A disk or MediaStore
  failure on the second write must not report the first as failed.
- **Same name stem, different extension.** Two files from one action have to be recognisable as a pair
  when they land in Downloads, where nothing else tells them apart.

**Not done:**

- No UI change: the existing save button now produces both files. A separate "export HAR" button would
  need a Compose change and a visual check this environment cannot do.
- Nothing verifies the two-file write on a device — it needs MediaStore, so the naming rule is unit
  tested and the write path is verified by compile only. Said plainly rather than implied.
- The `.har` is not offered when no calls were recorded: an empty HAR is a file that says nothing.

**Verified:** `:app:compileDebugKotlin` after the rewrite — `BUILD SUCCESSFUL` (16 s).
`:app:testDebugUnitTest` for `HarExportTest`, `TranscriptExtractorTest`, `SelectorVersioningTest`,
`HandoffInjectorTest` — 46 tests, 0 failures, `BUILD SUCCESSFUL` (10 s).

## 132 (MultiAI round 8) — HAR export, in the only shape this app can honestly produce — 2026-12-16

**State:** the app's own HTTP calls are recorded and exported as a HAR 1.2 document, with credentials
redacted and bodies never stored. Built, 49 tests green across the five touched classes.

**Why:** row 6 of the comparison map. The round started by checking the row rather than trusting it,
and the check changed the answer. "Adopt HAR as the export shape" implies capturing the traffic; the
WebView's requests belong to the page and are not observable from here, so entries for them would be a
file that opens in DevTools and describes traffic nobody saw. What the app *does* own is its OkHttp
client in `CompressionService` — the summarize calls — and those are genuinely HAR-entry-shaped.

**Did:**

- `scraper/HarExport.kt` — `HarSample` and `HarExport.from(samples)`, producing `{log:{version:"1.2",
  creator, entries:[…]}}` with request/response headers, status, timings and content size. Values the
  app does not capture are written the way the format writes "unknown" (`-1`, empty arrays) rather than
  guessed. `SENSITIVE_HEADERS` (authorization, cookie, set-cookie, proxy-authorization, x-api-key,
  api-key) are replaced with `[redacted]`, case-insensitively.
- `scraper/HarRecorder.kt` — an OkHttp `EventListener` that records one sample per call from
  `callStart`/`responseHeadersEnd`, plus `callFailed`/`callEnd` for a call that never answered. Bounded
  at 200 samples, oldest dropped first.
- `scraper/CompressionService.kt` — the client gets `.eventListener(HarRecorder.listener)`.
- `HarExportTest` — 6 tests: the document is HAR 1.2 with one entry per call, credentials do not survive
  export while innocuous headers do, the body is never stored, a failed call keeps its error, an empty
  recorder still produces a valid document, and timestamps are ISO-8601 UTC.

**Decided:**

- **Only the app's own calls, and the gap written down.** A HAR of page traffic would need DevTools
  protocol instrumentation inside the WebView; that is a different project, and inventing the entries
  would be worse than not having the file.
- **Redaction at export, not at record.** Recording the real header keeps the in-memory sample useful
  for the app's own diagnostics; the boundary where a file leaves the app is where the secret must go.
- **No response body.** It can be a transcript the user is mid-handoff on, and a diagnostic is the last
  place that should end up. The size is kept, the content is not.
- **A call with no response is an entry, not a gap.** "It never answered" is the most useful sentence a
  diagnostic can contain about a failed handoff.

**Not done:**

- Nothing yet appends `HarRecorder.export()` to the saved diagnostic file. The recorder and the export
  are complete and wired to the client; the save path still writes the text log only, so the HAR has to
  be requested. That is the next round, and it is deliberately separate because it changes a file the
  user already downloads.
- No paging of `pages` in the HAR: there are no page loads to describe, and an empty `pages` array with
  `pageref`s pointing nowhere would be worse than omitting it.
- The full suite was not run: the Kotlin daemon was killed once during this round (2 GB box, both
  projects building), and the run was narrowed to the five classes that touch the changed files.

**Verified:** `:app:testDebugUnitTest` for `HarExportTest` — 6 tests, 0 failures, `BUILD SUCCESSFUL`
(45 s). Then `TranscriptExtractorTest`, `SelectorVersioningTest`, `HandoffInjectorTest`,
`CompressionRatioTest`, `HarExportTest` together — 49 tests, 0 failures, `BUILD SUCCESSFUL` (6 s).
`:app:compileDebugKotlin` after the listener wiring — `BUILD SUCCESSFUL`.

## 131 (MultiAI round 7) — the versioned table is now read by the extractor — 2026-12-16

**State:** `buildExtractionScript` carries the profile's selector generations and resolves them inside
the page. A provider with versions now uses the newest generation whose turn selector actually matches;
a provider without versions behaves exactly as before. Built, 43 tests green in the touched classes.

**Why:** round 6 added the versioned table and the resolution rule but nothing consumed them, which is
a table nobody reads. This closes row 1 of the comparison map on the extraction side. The wiring was
cheap because both scripts already build one `cfg` object from the profile and read every selector off
it (`cfg.messageTurnSelector`, `cfg.assistantMessageSelector`, …) — so resolution only has to rewrite
`cfg` before the first read, and no selector call site changes.

**Did:**

- `scraper/TranscriptExtractor.kt` — `versionsJson(profile)` emits the generations as JSON, ordered by
  `SelectorVersioning.newestFirst` so the page does not have to understand release markers; the array
  is added to `cfg` only when the profile has versions. A resolver block at the top of the extraction
  script walks the array, asks the document whether that generation's turn selector finds anything, and
  on the first hit copies its four selectors onto `cfg` and records `cfg.matchedVersion`.
- `SelectorVersioningTest` — two more tests: the script carries the generations newest-first (asserted by
  the emitted label order, with the profile deliberately built in the wrong order) and a profile with no
  versions emits no `versions` key at all.

**Decided:**

- **The page decides, the date only orders.** The resolver's test is `document.querySelector(turn)`, not
  a date comparison: a provider that has not migrated yet still reads from the older row, which is the
  whole reason the table exists.
- **No match leaves the flat selectors in place.** A page that matches no generation gets exactly the
  behaviour it had before versions existed, rather than a guess from the oldest row.
- **Resolution lives in the script, not in Kotlin.** It needs a live DOM, and the script is the only
  place that has one at the moment the selectors are used.

**Not done:**

- No page has been run against this. The tests assert what the script carries and in which order, not
  that a real ChatGPT or Claude page resolves to the right generation — there is no browser in this
  environment. This is the same boundary every extraction change in this repo has, and it is why the
  mechanism is inert until a provider profile actually ships a `versions` array.
- `buildManualCaptureScript` still reads only the flat selectors. The manual-scroll path renders turn by
  turn and never had a versioning question; wiring it without a page to test against would be guessing.
- The full suite did not complete in this run: the Gradle daemon was killed mid-run (this box is 2 GB and
  the other project builds on it too). The four classes that touch the changed file were run instead.

**Verified:** `:app:testDebugUnitTest` for `TranscriptExtractorTest`, `SelectorVersioningTest`,
`HandoffInjectorTest`, `CompressionRatioTest` — 43 tests, 0 failures, `BUILD SUCCESSFUL` (30 s). The full
suite was attempted first and its daemon died; that run is not claimed.

## 130 (MultiAI round 6) — the selector table gets versions — 2026-12-16

**State:** a provider profile can now carry several generations of selectors, and the rule for
choosing one is written down and tested. 91 tests, 0 failures, `BUILD SUCCESSFUL`. No extraction
behaviour changed: every existing profile parses exactly as before.

**Why:** row 1 of the comparison map, and the round started by checking the map's own claim rather
than trusting it. The claim was "the selector arrays are inline in the injected JS, so a provider
redesign means editing a 5,105-line file". That is **half wrong**, and the half that is wrong matters:
`scraper_profiles.json` already holds one selector string per role per provider, it is parsed by
`ScraperConfigRepository.parseConfigJson`, and it is editable at runtime in Settings. The selector
table the OSS exporters have largely exists. What does not exist is **versioning**: one string per
role, no history, so a redesign breaks every page at once and the only recovery is a generic
heuristic or a hand edit.

**Did:**

- `scraper/SelectorVersioning.kt` — `SelectorVersion` (label, `releasedAt` as sortable text, the four
  selectors) and `SelectorVersioning`: `newestFirst()` orders by release marker then label, so the
  file's array order cannot change which generation wins; `choose(versions, matches)` returns the
  newest version the page actually satisfies, or null. `matches` is a parameter because it needs a
  live page — which is exactly what makes the rule testable.
- `scraper/ScraperConfigRepository.kt` — `ScraperProfile.versions` (default empty) and parsing of an
  optional `versions` array per profile. A version that cannot describe a page is dropped at parse
  time rather than failing later.
- `SelectorVersioningTest` — 7 tests: newest-first in either file order, newest match wins, an older
  generation still reads when the new one no longer matches, no match is null rather than a default,
  the `hasSelectors` rule, and both parser paths (with and without versions).

**Decided:**

- **No dates decide applicability; the page does.** A version is chosen because its selector matched,
  not because a release date says it should be in force. `releasedAt` exists only to order candidates.
- **`hasSelectors` requires the assistant selector.** My first version accepted a turn selector plus
  either role, and the test that failed proved the point: a version that finds the turns but not the
  answers extracts the user's own words back and looks like a successful capture. The rule was
  tightened to match the test, not the test to the rule.
- **Null on no match, never "the oldest version".** Falling back to some version would read the wrong
  elements and produce a plausible transcript of a conversation that was never captured.
- **Additive only.** The flat fields stay authoritative for profiles without versions, so no config
  migration and no behaviour change for the five shipped profiles.

**Not done:**

- Nothing consumes `versions` yet. `buildExtractionScript` still reads the profile's flat selectors, so
  this round adds the table and the resolution rule, not a new extraction path. Wiring resolution into
  the extraction flow needs a live page to supply `matches`, and that is its own round with its own
  evidence.
- No provider in `scraper_profiles.json` was given a `versions` array, because writing yesterday's
  selectors from memory would be inventing history. The mechanism is ready for the first real
  migration.
- The map's row 1 still describes inline selector arrays in the JS. The provider-specific *text*
  heuristics (`gemini said`, `أنت قلت`) are indeed inline in `buildExtractionScript`; the selectors are
  not. The row is corrected here rather than silently left.

**Verified:** `:app:testDebugUnitTest` — 91 tests, 0 failures, `BUILD SUCCESSFUL` (11 s for the touched
class, 7 s for the full suite).

## 129 (MultiAI round 5) — one bounded retry when the editor drops the brief — 2026-12-16

**State:** a handoff whose read-back fails is injected once more before it is called a failure, and the
failure line now says what was measured and after how many attempts. 84 tests, 0 failures,
`BUILD SUCCESSFUL`.

**Why:** row 3 of the comparison map, adopted from Playwright's expectation-retry model. Round 126
established that `HandoffInjector` already calls `didApplyPrompt()` and returns
`verified`/`measuredLength`/`reason`, and that the one thing missing was a bounded retry. The failure
this fixes is real for the editors this app targets: ProseMirror, Lexical and TipTap accept the
synthetic events and then drop the text when their own state settles. The old flow injected once, read
the box back after 450 ms, and reported "measured 0 of 4096 characters" — accurate, and useless to the
user, because a second injection usually lands.

**Did:**

- `scraper/HandoffInjector.kt` — `shouldRetryInjection(attempt, verified)` and
  `MAX_INJECTION_ATTEMPTS = 2` (first attempt plus one retry), `injectionFailureReason(measured,
  expected, attempts)`, and `PromptInjectionResult.attempts` so the result says which attempt the user
  is looking at.
- `ui/BrowserViewModel.kt` — the single inject-then-verify block is a bounded loop: inject, wait,
  read the box back, and retry once at a slightly longer delay (650 ms) when the text is not there.
  The failure reason is built from the last read-back, so it always carries a measured number.
- `HandoffInjectorTest` — three tests: the retry rule allows exactly one retry and never a second,
  the failure line names the measurement and the attempt count, and a parsed result defaults to
  `attempts = 1`.

**Decided:**

- **Bounded at two attempts, not configurable.** A page that refuses twice will refuse a third time,
  and every extra attempt is time the user spends watching a spinner. The constant is public so the
  test asserts the number rather than a literal.
- **The retry re-runs the whole inject script, not a narrower fix-up.** A second attempt through the
  same four-strategy path is what works in practice; a special-cased "retry" that only re-dispatches
  events would be a different code path with no evidence behind it.
- **The failure message keeps the measurement.** "Injection failed" is not actionable; "measured 120
  of 4096 characters after 2 attempts" tells the user the box took part of the text and the handoff
  needs re-doing.

**Not done:**

- No automated test of the loop itself: it lives in `BrowserViewModel` and needs a WebView to run.
  The decision it makes is unit-tested; the orchestration is not. This is the same boundary every
  WebView path in this app has.
- The auto-send path is unchanged: it still only fires when `injected` is true, which now means
  verified by a read-back on either attempt.
- Not adopted: a per-provider retry count. One provider may want two retries and another none, but
  that needs evidence from real pages, not a guess.

**Verified:** `:app:testDebugUnitTest` — 84 tests, 0 failures, `BUILD SUCCESSFUL` (10 s for the touched
class, 7 s for the full suite). `:app` main sources compile as part of that task, which is what proves
the `BrowserViewModel` change.

## 128 (MultiAI round 4) — the suite is green, and one of the three failures was real — 2026-12-16

**State:** `:app:testDebugUnitTest` — 81 tests, 0 failures, 0 errors, `BUILD SUCCESSFUL`. This is the
first fully green run in this repository. The three failures round 3 left are all resolved: one was a
real defect in the parser, two were assertions testing the wrong artifact.

**Why:** round 3 made the suite compile and run, and left three tests failing with the note that each
had more than one stale assertion. Two of those three turned out not to be stale at all, so the
distinction had to be established per assertion rather than assumed.

**Did:**

- **`TranscriptExtractor.mergeContinuationNodes` — real defect, fixed in code.** A replayed Canvas
  block is a `ProcessedChatGptNode` with `metadata = null`, and the assistant message that follows it
  satisfies every merge condition (both assistant, both `recipient = "all"`, both `content_type =
  text`, both non-empty), so it merges INTO the Canvas node. The merged node kept the Canvas node's
  null metadata, which meant `cleanChatGptContentReferences` received `metadata = null` and could not
  see the message's `content_references`. Symptom in the extracted markdown: citations survive as raw
  `[cite1]` markers and the `**Sources:**` footnote never appears. The fix carries the message's
  metadata onto the merged node when the surviving node has none, because the parts are one node now
  and the metadata that explains them has to travel with them. This was found by making the failing
  assertion print the whole markdown instead of `true`, which is why the assertion is now
  `assertTrue(parsed.markdownContent, ...)` permanently: the next failure explains itself.
- **`HandoffInjectorTest` — assertion was wrong.** It expected `new KeyboardEvent('keyup'`, but the
  script resolves all three constructors at runtime (`InputEvtCtor`, `EvtCtor`, `KeyEvtCtor`) so a
  page that shadows `KeyboardEvent` cannot break the dispatch. The code is the better form; the
  assertion now expects the alias, with the reason written next to it, matching its two neighbours.
- **`TranscriptExtractorTest` deepseek — assertion tested the wrong artifact.** It asserted the
  "Thought for 12 seconds" label filter inside `buildSessionApiFetchScript("deepseek")`. That filter
  is DOM work and lives in `buildExtractionScript`. The assertion now builds a DeepSeek
  `ScraperProfile` and asserts the filter against the extraction script, so the behaviour is still
  covered, by the script that actually implements it.
- `TranscriptExtractorTest` ChatGPT — assertion kept, only its message changed (see above).

**Decided:**

- **A failing assertion is a question, not a verdict.** Each of the three was resolved by reading the
  code it exercises and deciding which side was right; two assertions moved, one behaviour changed.
  Fixing assertions to match code without that read is how a test suite stops meaning anything.
- **Assertions that can fail with no context get a message.** `assertTrue(cond)` on a large string
  says nothing; `assertTrue(actual, cond)` prints the actual. Applied where a failure was opaque.

**Not done:**

- No `assembleDebug` in this round: the test task compiles `:app` main sources as its dependency, so
  the round is verified as compiling and as passing, not as an installable APK. The APK path is
  unchanged from round 3.
- The comparison map's next row (one bounded retry after a failed injection verification) is still
  the next round; this round was the test debt that map assumed was already closed.

**Verified:** `:app:testDebugUnitTest` — 81 tests, 0 failures, `BUILD SUCCESSFUL` (16 s for the two
touched classes, 6 s for the full suite after that). The parser defect was confirmed against
`cleanChatGptContentReferences` in isolation before and after the fix.

# Change notes

One entry per round, written before the round is handed over. Verification is stated, never implied.

## 125 (MultiAI round 1) — baseline build and comparison map — 2026-12-16
State:  BASELINE GREEN. `:app:compileDebugKotlin` BUILD SUCCESSFUL (Gradle 8.10.2 distribution already
        on this machine; the tree ships no `gradlew` script, only `gradle/wrapper/*.properties`, so the
        build is invoked as `gradle -p <tree> :app:compileDebugKotlin`). No test was run this round.
Why:    He changed the method (151222290): sequential rounds, each feature compared against the
        strongest comparable open-source project, adopting the better code. Nothing could be compared
        before the tree built, and the last verification on record was his own build of v48.
Did:    Built the tree to a real baseline. Wrote `COMPARISON-MAP.md`: seven features, each with the
        strongest comparable project and what it does better — extraction, the handoff brief,
        injection, session isolation, dark mode, diagnostics, quota detection.
Decided: Rows that should be adopted are marked, and two are marked "keep, record the gap": session
        isolation (Android gives one CookieManager per app, so a container-like claim would be false)
        and quota detection (no strong comparable; a configurable trigger table is honest).
Not done: No code changed. No test run. The map's rows are proposals with a stated order, not work
        already done — each adoption is its own round with its own build.

## 126 (MultiAI round 2) — the comparison map corrected — 2026-12-16
State:  DOCUMENTATION, and a correction. No code changed. The baseline from round 125 still stands:
        `:app:compileDebugKotlin` BUILD SUCCESSFUL.
Why:    Round 125's map described three of our own features from their file names rather than from
        their code, and all three descriptions were wrong: the brief already works to a token budget
        (`targetBudgetChars` with `maxOutputTokens` derived from it), the injector already reads the
        editor back and reports `verified`/`measuredLength` instead of trusting a matched selector, and
        dark mode is not a stylesheet at all but the platform's force-dark/algorithmic darkening.
Did:    Rewrote `COMPARISON-MAP.md` with a corrections table that states what the first version said
        and what the code does, then re-derived every verdict from the files. The round order changed
        as a result: the two smallest real gaps (report the brief's achieved ratio; one bounded retry
        after a failed injection verification) now come before the selector table.
Decided: To publish the correction rather than quietly editing the map. A plan that was built on
        unread claims is exactly the kind of plausible-but-wrong artefact this project keeps guarding
        against, and the useful part of finding one is that the next reader can see what changed.
Not done: No code changed, no test run. Rows 1, 2, 3 and 6 are still to be adopted; each is its own
        round with its own build.

## 127 (MultiAI round 3) — the test suite runs for the first time — 2026-12-16
State:  PARTIAL. `:app:testDebugUnitTest` now COMPILES and RUNS: **81 tests, 3 failing, 0 errors**.
        It did not compile at all before this round, so "the build works" had never meant "the tests
        pass". Main code: `:app:compileDebugKotlin` BUILD SUCCESSFUL.
Why:    The round's own task was row 2 of the comparison map (report the brief's achieved ratio). Adding
        a test for it exposed something larger: `:app:compileDebugUnitTestKotlin` failed with ten
        errors across two test files, none of them mine. `assembleDebug` does not compile tests, which
        is why his green build said nothing about them.
Did:    **Code**
        - `CompressionResult` gains `sourceChars`, `briefChars`, `targetBudgetChars` and two derived
          readings: `achievedRatioPercent` (brief against source) and `withinBudget`. Both construction
          sites now fill them from `combinedInput`, the validated brief and `settings.targetBudgetChars`
          — the budget existed, the measurement did not, so a brief 3× over target looked like one that
          hit it.
        - `CompressionService.normalizeConversationChainKey` now strips a leading `www.`. Without it
          `chatgpt.com` and `www.chatgpt.com` produced two different chain keys for one conversation,
          which splits a handoff chain in half. Found by the failing test at line 198, fixed in the code
          rather than the assertion.
        - `buildScrollUpHydrationScript`'s spinner selector gains `mat-spinner`. The hydration-and-
          extraction script already had it (Gemini is Angular Material); the scroll-up hydrator did not,
          so a Gemini page could be read while still rendering.
        - `WebViewPool.selectLowMemoryEvictionVictims` now takes `busySummarizingTabIds` and never
          evicts a tab that is mid-summarization; `shouldKeepWebViewActive` states the same rule. The
          pool tracked that set already and the comment claimed the behaviour, but the function ignored
          it — so memory pressure could destroy the WebView a brief was being read out of, and the user
          would see a compression fail with no cause.
        **Tests**
        - `CompressionRatioTest` (4 tests) covers the ratio, the budget boundary, the no-budget case and
          an empty source.
        - Two test files were repaired to compile: a call missing three named arguments, and a set of
          assertions against a `DEFAULT_WEBVIEW_HEADERS` constant that nothing in this tree defines
          (that header hardening was never implemented — the assertion is gone, not the feature).
        - Three stale assertions were corrected where the code is right and the assertion was written
          for a design that was not built: the injector resolves its constructors at runtime
          (`InputEvtCtor`, `EvtCtor`), the extractor's guard reads `if (!headingBody ||`, and `<think>`
          is stripped in Kotlin (`DEEPSEEK_THINK_TAG_REGEX`) rather than inside the fetch script.
Decided: To publish the failing count instead of stopping at "it compiles". Three assertions still
        fail and each is named below; a green claim over them would be the exact thing this project
        keeps guarding against.
Not done: **Three tests still fail**, all stale assertions rather than proven defects:
        `TranscriptExtractorTest:650` (`dsSearchSources` / `Thought\s+for` in the DeepSeek fetch
        script), `TranscriptExtractorTest:474` (`[Kotlin](<https://kotlinlang.org>)` — the emitter does
        write `[label](<url>)` at line 271, so something between the parse and this assertion changes
        the form and it needs a run that prints the actual markdown), and `HandoffInjectorTest:63`
        (the ProseMirror selector, which is passed into the script and may be escaped on the way).
        Each test has more than one stale assertion, so fixing one only moves the failure down — the
        next round should walk each of the three to its end rather than patch line by line.

## r259 — provider catalog (data + ordering, no UI)

Shipped as patch multiai-r259-provider-catalog. Base r258. 5 files, +733/-0, pure addition; AiPreset untouched (31 references across 6 files counted for 6b: AiTab, BrowserViewModel, BrowserScreen, BrowserBars, WebViewPool, SessionStateRepository).

- app/src/main/assets/provider_catalog.json — 24 entries, 4 declared groups (Assistants, Search and research, Code, Studio). The 21 existing presets keep identical id/label/url/strictQuota/accent, plus Lumo (lumo.proton.me), Dola (www.dola.com) and Google AI Studio (aistudio.google.com) whose URLs were read in a source, not guessed. lumo/dola/google-ai-studio carry no accent; the loader derives one.
- data/catalog/ProviderCatalog.kt — entry, catalog, shelves, ProviderDot (IDLE/LOADING/READY/ERROR/BUSY/COOLING_DOWN) and dotFor with precedence ERROR > BUSY > LOADING > COOLING_DOWN > READY > IDLE. Every input field already exists in our state; nothing invented.
- data/catalog/ProviderCatalogLoader.kt — parse + arrange, pure. Search filters all shelves and the body; favourites shelf in catalog order, never repeated in the body; recent shelf capped at 5 (RECENT_CAP), excluding favourites, a shelf and never a sort; body follows declared groupOrder, alphabetical inside a group; an undeclared group still appears, appended alphabetically; a non-empty manual serviceOrder becomes one flat list with unknown ids last.
- data/catalog/ProviderCatalogRepository.kt — asset read + cache, no Context in the rules.
- test ProviderCatalogTest.kt — 13 tests. The load-bearing one is everyProfileIdHasACatalogEntry: every providerId in scraper_profiles.json must have a catalog entry (15 profiles = 14 real + generic; 14 covered, 0 missing), generic must not appear as a provider row, and an entry claiming its own profile must key on its own id and point at a profile that exists. This is the pairing that would otherwise rot silently: a provider added to one list and not the other degrades to the generic profile and looks like a broken provider.

Verified in this box: patch -p1 --dry-run clean on the pristine r258 extraction, then testDebugUnitTest BUILD SUCCESSFUL in 2m10s, 394 tests, 0 failures, 0 skipped (r258 was 381, so +13).

Known gaps, stated rather than papered over:
- No Compose in this round. Nothing calls ProviderCatalogRepository or dotFor from the UI yet; the drawer that draws these shelves is round 6b.
- The dot cannot report a provider's health before a tab is opened, because our status lives on tabs. That dot is IDLE: true, but not a health check. A real per-provider signal needs a probe.
- About 14 more providers have selector evidence in the sources (chatglm, doubao, ima, yuanbao, qwen-studio, gemini-enterprise, notebooklm, google-search-ai, gemini-cloud-assist, joyland, chub, felo, genspark, liner, copilot-gh) but no verified start URL. Not guessed: a wrong URL opens the wrong page and reads as a broken provider. They need one pass reading each source's URL constant.

Ledger: aihub GPL-3.0 521dd10 models/AiService.kt:22-54 (catalog shape: bundled rather than remote, declared group order rather than sorted); ace AGPL d1ff138 targets.js:15 and :25 (the two URLs).

## r260 — the provider drawer (6b)

Patch multiai-r260-provider-drawer on top of r259. 7 files: ProviderDrawer.kt, ProviderPreferences.kt, ProviderDrawerSheet.kt, ProviderDrawerTest.kt new; BrowserScreen.kt, BrowserViewModel.kt, BrowserBars.kt changed. Verified here: patch dry-run clean on the r259 tree, then testDebugUnitTest BUILD SUCCESSFUL in 2m, 403 tests, 0 failures, 0 skipped (r259: 394), then assembleDebug BUILD SUCCESSFUL in 41s, APK 20,748,403 bytes. First-try compile; the agent could not compile in its own box and said so.

The open path, which is the thing that mattered: tab-bar button (BrowserBars.kt:745 bottom, :871 top) -> BrowserScreen.kt:329/:342 -> BrowserViewModel.kt:803 showAddAccountDialog -> BrowserScreen.kt:543 AddAccountSlotDialog -> BrowserViewModel.kt:811 addAccountSlot -> TabUiState, activeTabId, persist, ensureTabInitializedAsync -> webViewPool.getOrCreateAsync. The drawer reuses both ends of that path and adds no third one: a row for a provider that already has a tab calls selectTab (the tab strip's own function, BrowserViewModel.kt:638), a row without one calls addAccountSlot(preset, ""). Focus instead of add, because 21 providers adding a tab per tap would fill the strip with duplicates of the same account; a second account is still the "+" dialog, which is where the label is chosen.

Ordering is 6a's: ProviderDrawer.build() calls ProviderCatalogLoader.arrange() (BrowserViewModel.kt:990 rebuildProviderDrawer) and only decorates the result with a dot and a favourite flag. theDrawerDrawsTheLoadersOrdering pins the drawer's shelves and groups to arrange's output id for id, so a future sort in the composable fails a test instead of quietly re-ordering rows.

Favourites and recent: their own SharedPreferences file (provider_prefs), ids only, 10 recent stored / 5 shown - five stored would empty the shelf as soon as two are starred, since a favourite is never repeated in the body. Deliberately not the session DataStore: that file carries the tab snapshot and its backup, and a drawer write landing in it is a way to lose tabs. No manual-order key, because arrange takes one and nothing can set it until the reorder screen; a stored key nothing writes is a switch that does nothing.

The finding, stated rather than papered over: three of the 24 catalog entries cannot open - lumo, dola, google-ai-studio. Two mechanical causes: TabUiState.preset is an AiPreset (AiTab.kt:292), so no tab can exist for a provider with no enum constant, and SessionStateRepository.kt:127 drops any persisted presetId that is not in the enum, so even a hand-built tab would vanish on the next launch. The drawer therefore draws the 21 and names the other three in one footer line rather than drawing three disabled rows. Consequence he will see: the Studio group is empty today, so three group headers, not four. This is the whole reason 6c migrates AiPreset; it is not cosmetic.

AiPreset untouched, no change to AiTab.kt. AiPreset reference count went 32 lines -> 35 (two new call sites in the view model, one doc-comment mention); nothing added, removed or renamed.

Not done: no reorder screen (serviceOrder is a parameter with no writer), no per-provider health probe (the pre-tab dot is IDLE, which is true but is not a health check), no migration of the enum, and no pixels inspected by me - the APK is built and the wiring read, but the screen itself is unverified until it runs on his phone.

Ledger: aihub GPL-3.0 521dd10 ui/components/NavigationDrawerContent.kt:84, :370, :404-421, :661 (drawer composition: search, favourites shelf, recent shelf, grouped cards). Their reorder-by-serviceOrder is not taken.

## r261 — the provider catalog becomes the identity (6c)

Patch multiai-r261-provider-identity on top of r259+r260. 15 files. Verified here: dry-run clean, testDebugUnitTest BUILD SUCCESSFUL 2m11s, 414 tests, 0 failures, 0 skipped (r260: 403), assembleDebug 41s. `grep -rn AiPreset app/src/main` is now ONE line, and that line is a doc comment: the enum class itself is gone.

What was stored, checked rather than assumed: the session field is presetId and the value was already the enum's id, not name() - writer `presetId = tab.preset.id` (BrowserViewModel.kt:4634 at r260), reader `it.id == presetId` (SessionStateRepository.kt:127). So old session files contain "chatgpt", and the stored value needed no migration; what changed is which ids are accepted. All 21 enum constants were compared field by field against their catalog entries (id, label, homeUrl/url, freshChatUrl/freshUrl, strictQuota, accent): zero differences, so no provider's home page, label, colour or quota flag moves in this round.

The three new providers open and persist. SessionStateRepository no longer drops ids it does not recognise; the decision moved to ProviderSessionRestore, a pure function the tests run the real writer and the real parser through (aTabForANewProviderSurvivesASaveAndAReload). An id the catalog does not have is still dropped, with the rest of the session surviving.

Per-provider behaviour that lived on the enum and could have been lost: label, two URLs, accent, quota flag, glyph, and which three open first. All six are now catalog data or a named default, each checked against the enum's value. The glyph is the new iconKey field: claude/gemini/deepseek/duckai name their own, everything else takes "robot", which is what the else branch gave. Noted: nothing in the app ever read accentColor at any round, so that move changed nothing visible.

Fresh install still opens ChatGPT, Claude, Gemini as chatgpt-1/claude-1/gemini-1 with the same labels and home pages, built from the catalog through BrowserUiState.initial(catalog), asserted by aFreshInstallOpensTheSameThreeTabs.

Group counts, corrected against my own note: Assistants 12, Search and research 8, Code 3, Studio 1. Lumo and Dola land in Assistants, not Studio - Studio's only entry is Google AI Studio, so Studio is one row. The drawer's "listed in the catalog but not openable yet" footer and the presetIds allow-list behind it are deleted; everyCatalogEntryIsARow asserts rows == catalog instead.

Decision worth recording: the catalog is read synchronously in the view model's constructor, because the first state IS the catalog's first-run tabs. If the asset were missing from a build there is deliberately no fallback provider list: the app starts with no tabs and says so (aBuildWithNoCatalogStartsEmptyInsteadOfCrashing) rather than carrying a second hard-coded copy of three providers, which is the thing this round deletes.

ProviderProfileCoverageTest now reads ids from the catalog rather than from AiTab.kt, which widens it from 21 to 24 and moves the generic-with-reason list from 7 to 10.

Not done: no per-provider health probe, no reorder screen (serviceOrder still has no writer), and no pixels inspected by me - APK built, wiring read, screen unverified until it runs on his phone.

## r262 — the verified-URL pass: 24 -> 32 providers (6d)

Patch multiai-r262-provider-urls on top of r261. 5 files, +192/-24. Verified here: dry-run clean, testDebugUnitTest assembleDebug BUILD SUCCESSFUL 2m14s, 414 tests, 0 failures, 0 skipped (same test-method count as r261 - the new assertions live inside existing tests: ProviderProfileCoverageTest now pins 18 profiles and >= 32 catalog ids), APK 20,748,403 bytes with a different md5 from r261.

Eight providers added, each with a URL read from a source file and line in the report, not a domain inferred from a name: Felo https://chat.felo.ai (Multi-Web-Chat registry.rs:31-33), Genspark https://www.genspark.ai (:41-43), Liner https://liner.com (:51-53), GitHub Copilot https://github.com/copilot (:26-28), NotebookLM https://notebooklm.google.com (AyAIs constants.ts:59-62 + ace README:107), Joyland https://www.joyland.ai (ace README:107 + fixture joyland-chat.html:76), Chub AI https://chub.ai (ace README:107 + a real chat URL in chub-parser.test.mjs:20), Google Cloud Assist https://console.cloud.google.com (ace README:107). freshUrl equals url for all eight: no source publishes a separate new-chat path, and inventing one produces a 404 that reads as a broken provider.

Three get a real profile written from selectors read this round: notebooklm (ace ai/notebooklm.js:34-36 turn, :48-50 user, :53-55 assistant, :66-68/:95-98 strip), joyland (ai/joyland.js:42-59), gemini-cloud-assist (ai/gemini_cloud_assist.js:39-73). One deliberate divergence in NotebookLM: ace's user and assistant lists both contain .message-text-content and ace separates them by querying inside the role container, whereas our profile queries inside a turn where that class matches both - so only the role-specific containers are kept. Code block, input and quota selectors stay shared defaults for those three, the same as the nine existing profiles with no quota block.

Five take the generic profile with the reason stated per provider, and that difference is the honest cost: felo, genspark, liner and copilot-gh are named only by Multi-Web-Chat, whose fifteen adapters drive every provider with one selector set (the four adapter files are identical apart from the provider name inside their error strings - evidence about a generic adapter, not about the site). chub is read by ace but separates user from character by a profile link, not a container, so a turn/user/assistant profile would put the same text in both buckets.

Groups from what each product is, not from reading order: felo/genspark/liner -> Search and research (answer engines, not assistants); copilot-gh -> Code (not the same product as Microsoft Copilot); notebooklm -> Studio; two new groups, Roleplay (joyland, chub) and Cloud and console (gemini-cloud-assist). Drawer: Assistants 12, Search and research 11, Code 4, Studio 2, Roleplay 2, Cloud and console 1. Catalog version 1 -> 2, profiles version 11 -> 12, profiles 15 -> 18, genericWithReason 10 -> 15.

A correction the agent owed me and paid: in r259 it claimed selector evidence for about a dozen more including ChatGLM, Doubao, ima, Yuanbao, Qwen Studio and Gemini Enterprise. Searched every cloned repo for all six: nothing names them. That claim is withdrawn; the eight above are the ones with a file and line. Google Search AI Overviews is also out on purpose - ace parses AI Overview cards with obfuscated class names and no user turn, so there is no user/assistant pair to express.

One forced UI change: the Add Account dialog's chips are one per provider and at 32 they ran past the bottom of the AlertDialog; the chip area now scrolls in a 220 dp box so the label field and both buttons stay put. That is the only Compose change in the patch.

Judgement call carried rather than hidden: gemini-cloud-assist opens the Cloud console and only has anything to read once its panel is open. Kept because the profile is real and he asked for all providers, but disclosed to him as a row he may want dropped - it is one entry and one profile to remove.

Not done: no compiler for the agent, so the three real profiles are another project's selectors for sites nobody here can open; if NotebookLM or Joyland changed its DOM since that parser was written, the first capture comes back empty and the fix is a selector, not a mechanism. Still no per-provider health probe and no reorder screen.

Ledger: Multi-Web-Chat GPL-3.0 a4d482f registry.rs:26-53 (four URLs); ace AGPL-3.0 d1ff138 README.md:107 and three parsers (Joyland/Chub/Cloud URLs, three profiles' selectors); AyAIs MIT 6d5032d constants.ts:59-62 (NotebookLM URL).

## r263 — the drawer becomes the hub: our own capabilities beside the providers (6e)

Patch multiai-r263-drawer-capabilities on top of r262. 4 files, +359/-1. Verified here: dry-run clean, testDebugUnitTest assembleDebug BUILD SUCCESSFUL 2m31s, 421 tests, 0 failures, 0 skipped (r262: 414), APK 21,186,570 bytes, different md5 from r262.

His own instruction at 221461051 was two-sided: copy aihub's provider presentation AND do not forget to put our extra capabilities in the interface. The provider half shipped in r260-r262; this is the other half, and it was still missing.

Five rows, each calling a function that existed before this round (r262 line numbers): Summarize this chat -> summarizeChatOnlyActiveTab (:1833), Hand off to another AI -> extractAndTransferActiveTab (:1864), Second opinion -> openSecondOpinionDialog (:2434), Save this chat as Markdown -> downloadActiveTabAsMarkdown (:2079), Saved briefs & history -> openSavedBriefsArchive (:1868).

Placement: above the providers, because these are what the app is for and the provider list is 32 rows long - anything below it is reachable only after a long scroll, which is the same as not being in the drawer. One LazyColumn: the Actions section is the first items of the same list, not a fixed panel above a scrolling one, so the drawer scrolls as one surface and the provider shelves keep their search, favourites, recent and group headers untouched.

Per-tab rows name the tab they act on, in the subtitle ("Claude #1 - condenses the open conversation"), rebuilt whenever the label changes, so a row can never name a tab the user switched away from. Two states hide the section, decided in the pure list rather than the composable: no tab, and a search running. A tap closes the drawer first, then calls the function.

Rows deliberately not added, with the reason rather than a silent omission: memory (its only UI is inside SettingsScreen.kt:1206-1226 and no function opens Settings at that section, so a row would land at the top of Settings and lie about where it goes - the honest fix is a section argument on openSettings(), its own round); tools/approvals (pendingToolApproval renders its dialog automatically at BrowserScreen.kt:706, so a row would be dead almost always - a badge on the drawer icon is the right shape); search (the only search is this drawer's provider filter; the web-search tool is called by the model mid-answer, not startable by the user). Nothing already one tap away in the bar is duplicated: back, forward, desktop, keep-light, reload, home, settings, tab strip, plus, topic bar, cooldown.

Tests: DrawerCapabilityTest, 7. everyRowCallsAFunctionThatExists reads BrowserViewModel.kt as text and asserts each row's function is declared there and every enum action has a map entry; the drawer's when is exhaustive over the enum, so a missing branch is a compile error. That pair is the no-dead-row pin.

Unverified by me, disclosed to him: five rows plus divider plus search field is about 250 dp before the first provider row, so on a short screen the first group header may sit just below the fold. The fix if it reads as crowding is one-line subtitles or moving the section under the favourites shelf.

Ledger: aihub GPL-3.0 521dd10 ui/components/NavigationDrawerContent.kt:84, :370, :404-421, :661 (drawer composition). No new source this round - the rows call our own functions.

## r264 — structural discovery by exclusion, as a fallback only (6f)

Patch multiai-r264-exclusion-discovery on top of r263. 5 files, +678/-7. Verified here: dry-run clean, testDebugUnitTest assembleDebug BUILD SUCCESSFUL 2m31s, 428 tests, 0 failures, 0 skipped (r263: 421), APK 21,186,570 bytes with a different md5 from r263. Confirmed the shipped APK's assets/scraper_profiles.json carries schema 13 and twelve profiles with exclusion keys, so the data reached the artefact and not just the source tree.

Source: agent-bubbles 29c59c6 (MIT) src/adapters/browser/attach.mjs. Correction to my own round brief: the source has twelve provider lists, not six - the six I named plus Mistral (:287), Poe (:348), Kimi (:399), Copilot (:452-468) and Meta AI (:520-537). All twelve are among our eighteen profiles. Per-provider selectors run 9 to 32 each; with the 33-selector shared base that is 301 selectors, all in scraper_profiles.json as data.

The judgement call worth recording: their user-turn containers are deliberately NOT shipped. Their lists exist to trim an assistant body that has already been found, so they exclude the user's own turn ([data-message-author-role="user"] for ChatGPT, user-query for Gemini, .ds-message--user for DeepSeek, .user-message for Qwen, and so on for all twelve). Used as a discovery rejection those delete the user's messages and leave an assistant-only transcript - the plausible-but-wrong output this whole fallback risks. Also excluded on purpose: form (isChromeNode already rejects it), pre and code (a code-only turn would be deleted), [role='feed'] for Copilot and Meta AI (a message list is often a feed), and their own [data-ab-managed] attribute. A test keeps every one of those out and fails if any shipped selector contains a comma.

Six profiles have no list in that source and keep today's behaviour exactly: duckai, zai, notebooklm, joyland, gemini-cloud-assist, generic. The cfg key is only written when a profile has a list, so nothing is armed for them.

Gating: the filter is armed inside the existing items.length === 0 fallback block only, and the only two call sites are inside it. A test proves that by position over the generated script (isExcludedNode defined before the fallback, called nowhere before it). The fallback runs twice: pass 0 with the list, pass 1 exactly as it ran before, so a list that does not fit the page costs the label and never the capture.

Evidence rather than assertion: no device here, so the agent extracted the script buildExtractionScript generates and ran it in Node with jsdom against synthetic pages. On a conversation div containing an action bar and a thought panel, today's code returns 4 messages - the real answer demoted to a user turn, plus "Regenerate" and "Thinking about this for a moment" as assistant turns. With the ChatGPT list the same page returns 2, both correct, labelled exclusion-discovery. Where the positive selectors hit, output is unchanged and the label stays null. A list that rejects everything falls through to pass 1 and returns today's result with no label. It is a DOM harness, not his phone, and the selectors are the source's rather than re-derived from live pages: the mechanism is proved, the selector fit is inherited.

The label rides the existing field: matchedVersion becomes exclusion-discovery, printed in the artefact as "- **Selectors**: exclusion-discovery". Decision I confirmed to the agent: if a version's selector matched an element but the profile extracted nothing, discovery runs and replaces that version label, because the version no longer describes what produced the messages. The stricter reading would leave those pages with an empty capture instead, which is worse than an honest label.

Limit: buildManualCaptureScript has no structural fallback at all, so nothing changed there - giving it one needs the same two-pass shape or the two writers disagree again. That is its own round.

Ledger: agent-bubbles MIT 29c59c6 src/adapters/browser/attach.mjs:25-44 plus the eight further provider lists.

## r268 — aihub's accent port (step 1 of the shell rebuild)

Patch multiai-r268-accent on top of r266. 2 new files, no edits to existing ones. Verified here: testDebugUnitTest BUILD SUCCESSFUL, 440 tests, 0 failures (r266: 438). First attempt failed with java.lang.OutOfMemoryError: Metaspace at compileDebugUnitTestKotlin - the project outgrew the 320 MB metaspace; 560 MB with a 1000 MB heap builds it. That is a box limit, not a code defect, but it is the setting to use from now on.

AccentColors.hexFromName is aihub's generateAccentColorFromName (Helper.kt:48-70, GPL-3.0, 521dd10a) written out: hue from name.hashCode() mod 360, lightness 0.55 + ((hash/360) % 30)/100, saturation 0.7, their six hue bands, each channel clamped and rounded to #RRGGBB. It hashes the name rather than our id, which is why ChatGPT and ChatGPT Translate will look related. The catalog layer stays free of Compose because the value is a hex string.

The test pins eight names against hexes computed independently in another language before the port existed (ChatGPT #B1F1D6, Claude #5A71E2, Duck AI #ADF0B5, Suno #93BEEC, Pi #D7E25A, v0 #84E467, Felo #E56CA8, ElevenLabs #EB8ECE), so a drift in the port fails rather than the two implementations agreeing with each other.

Decisions I gave the agent for the rest of the shell rebuild, recorded because they override its proposals: all 171 providers enabled by default (it proposed enabling 27 and hiding 144 - wrong for this user, who counts providers and would read a hidden row as a missing one; the manage screen is for trimming, not revealing). Dot mapping approved: ours six onto their four, COOLING_DOWN as red with countdowns in the overflow's Provider status rather than a fifth colour. Overflow approved at fourteen items in four groups. Requirement added: with the drawer closed and no dialog up, system back must be browser back, because a browser whose only back is a menu item feels broken.

Not done: the row, the drawer and the shell itself - those are the next patch, split at the shell if it gets big.

## r269 + r270 — the drawer in their shape: model, then the row

Two patches on top of r266+r268. r269: ProviderPreferences gains enabledIds/serviceOrder (empty enabled = every entry, which is how "all 171 on" is expressed without writing 171 ids; empty order = catalog order so a provider added later appears without being appended to a stored list), ProviderDrawerModel becomes favourites + one flat body in their order, and the recent shelf and its store are deleted. r270: ProviderServiceCard, their row at their measurements - Card 16dp corners, surfaceContainerLow, 4dp elevation selected and 1dp otherwise, 1.5dp accent border when selected, a 6x40dp vertical gradient bar from the accent to the same accent at 50%, a 10dp dot, the name in bodyLarge semibold at 0.2sp, and a star in a 36dp circle that fills with the accent at 15% when favourited and tints #FFB300. No icon, no subtitle, no pricing or privacy text - their card prints the name and those four elements, and the four catalog fields belong to the filter dialog.

Dot mapping as approved: our six onto their four, BUSY drawn as their loading orange, COOLING_DOWN as their error red, countdowns in the overflow's Provider status. Each dot carries a content description, and the cooling-down one says where the countdown went, so a screen reader does not hear "failed" for something that returns on its own.

Accent comes from AccentColors.hexFromName on the entry's label, so it is their name-hash rather than a hex per provider. The sheet's old initial-disc, dot and id-hash accent are deleted with the old row.

Selection: the card takes isSelected and BrowserScreen passes the active tab's provider id, so the drawer now knows which provider is on screen - the shell round depends on that.

Built here: 438 tests, 0 failures, assembleDebug 2m26s, APK 20,994,528 bytes. Second stale-test catch of the session: r269 deleted the recent-list codec but left openingAProviderMovesItToTheFrontOnceAndTheListStaysCapped calling withMostRecent and RECENT_STORE_CAP, so compileDebugUnitTestKotlin failed on five unresolved references; I removed the test. The agent's own account of how it missed it is worth keeping: it grepped for "recent" case-sensitively and the symbols were RECENT_STORE_CAP and withMostRecent.

Still ours in the drawer, deliberately and for one more patch: the header ("Providers", close button, our search field) and the r263 Actions section above the list. The filter button needs the filter dialog and its state, so it lands with them rather than as a button that opens nothing.

## r272 — the shell: their bar, their drawer, no tab strip, our functions in the overflow

One patch on top of r271. 9 files. Built here: testDebugUnitTest assembleDebug BUILD SUCCESSFUL in 2m50s, 444 tests, 0 failures (r271: 443; DrawerCapabilityTest's 7 deleted with their subject, ShellOverflowTest's 8 added). First-try compile on the largest patch of the session.

The menu is 28 actions, not the 16 the agent planned. Its own review found twelve more that work today and would otherwise have lost their home when the address bar, its overflow and the topic row went: home, collect the whole chat, save the captured chat, copy chat URL, open in external browser, sign out of Google, mark/clear cooldown, close the account slot, the topic lines, active services. Cutting at sixteen would have deleted working functions, which is the one thing he said must not happen. Every action names the function it calls and the line it lives at in the report, and the wiring is an exhaustive `when` with no else, so an action without a function is a compile error rather than a dead row.

Tabs survive the strip. All open tabs come back in order at their last URL with the same one active: schedulePersistSession (BrowserViewModel.kt:4644) writes every open tab 1.5s after a change, init (:529-560) restores them through ProviderSessionRestore, the active tab's WebView is built immediately at :601 and the others stay uninitialized until selected. The apps icon carries a count badge; its dialog lists every open tab, marks the one on screen, and a tap calls selectTab (:647), which creates that tab's WebView at its saved URL. What does not come back is the live page of a tab that was not on screen - only its URL. That is the honest limit and it is in the report.

Deviations, each named in the report and, where he would notice, in the app itself: the active-services dialog says "The tab strip is gone. This list is where open tabs live now."; the layout-mode switch is gone because there is no second layout left to switch to; "Ask About Selected Text" is dropped because it was wired to nothing; the r263 drawer Actions rows are gone with their model and test and their five actions live in the menu; the filter still resets at restart.

Not done, deliberately: the old chrome composables remain in BrowserBars.kt unreferenced - deleting them is a separate patch once this shell has survived a device.

Ledger: aihub GPL-3.0 521dd10a for the app bar's measurements and the loading line; everything else is our own wiring.

## r273 — their manage screen

Patch multiai-r273-manage on top of r272. 6 files. Built here: BUILD SUCCESSFUL 1m16s, 453 tests, 0 failures (r272: 444).

Their screen: header with search, reorder toggle and filter; cards whose only resting control is the switch; tap to expand pricing / privacy / login required / best for / website; reorder as a mode with a bottom bar that moves the selected row. Reached from a "Manage AI services" row at the top of our settings list until the settings patch moves it into their Preferences section.

Rules live in ProviderManagement.kt so they can be tested, and they are the two that can hurt a phone: the last enabled service cannot be switched off (their rule at ManageAiServicesScreen.kt:310-314, kept as written, and the refusal is a sentence rather than a greyed switch); and a move inside a filtered list writes the full order, so a reorder can never drop the rows the filter hid. A disabled service keeps its row, its place and its data, muted and labelled "off" - only the drawer hides it. Empty means everything on both lists, so switching the last one back on stores an empty set rather than 171 ids.

Three things on the screen are ours and visible: a summary line ("171 services · 168 on · 3 off"), a "Turn all on" that appears the moment anything is off, and a "Reset to the catalog order" that appears when the order is not the catalog's. A switch-off is never a one-way door.

Two omissions, named: no "Request new AI" button (it files an issue in their repo; we have no endpoint) and no default-AI half of the disable rule because we have no default-AI setting yet - it returns with the settings rewrite if that brings "restore last AI".

One test assertion of the agent's was wrong and I fixed the test, not the code: switching off "c" from {a,c,d} in a four-entry catalogue gives {a,d}, and the test expected {a}. The production rule was right; the expectation was arithmetic done too fast.

Not done: the settings screen in their shape, which is the last of the five.

## r274 — their settings screen (last of the five)

Patch multiai-r274-settings on top of r273. 8 files. Built here: BUILD SUCCESSFUL 1m21s, 459 tests, 0 failures (r273: 453).

Saving is theirs now: the footer is gone, simple values commit 600 ms after the last change, skipping the first pass and skipping any pass where one of the three numeric fields does not parse - so a half-typed number is never written as the default. API profiles keep an explicit Save row above the list; scraper selectors and UA exceptions already had theirs. Reset Defaults moved into Diagnostics and repair as a red row that still asks, and on confirm resets and closes the screen because every field is seeded from the settings object.

Their two live-change risks checked rather than assumed: the summarizer tab choice is safe because choosing a closed tab already prints the red "not open" line and the summariser reports its own error at the next use; free-only is safer than before, because the old flow let you flip it and walk away unsaved. Turning free-only off is the direction that permits paid providers - a confirm there is one line if he wants it.

Three of the four new settings are real: page text size on the WebView's own textZoom (applied to open pages and new ones), pages kept in memory (the pool's cap was a constant of 2, now a field, and lowering it trims through the same eviction path a new tab uses so a page that leaves keeps its cookies and URL), and clear all cache (cookies, local storage, HTTP cache, page cache - tabs, briefs and memories untouched).

Not done, and it is the one thing asked for that is missing: backup and restore. A restore that covers only part of the stored state is the r237 bug class - it has to carry CompressionSettings in full including API keys, the provider lists, the display settings and the group state, with a version and a refusal on unknown fields. That gets its own patch. Also left out with reasons: proxy, ad-blocking, cloud updates and app-update check (nothing behind them); third-party cookies (the WebView setting exists but off breaks sign-in on several providers and that needs a device test first); global desktop mode (no such setting).

Where their grammar stops: the new rows and the Reset row use their card-and-row grammar; the forty controls that were already there keep their own layout inside their cards. Rewriting them blind in the same patch that changed how saving works would have been two risky changes at once. The per-row icon is the missing half and is its own patch.

Two of my fixes during the build: the two display settings were applied from the init block reading `webViewPool`, a property declared below it - Kotlin refuses that, so they moved into the pool's `.also { }` where they run before the first tab exists; and SettingsGroupsTest still asserted the deleted footer's exact wiring, so the assertion became "a row opens the dialog and only the dialog resets", which is the behaviour that matters and is still true.

## r275 — settings backup and restore

Patch multiai-r275-backup on top of r274. 8 files. Built here: BUILD SUCCESSFUL 3m05s, 467 tests, 0 failures (r274: 459).

Carries every stored field that changes what the app does: CompressionSettings in full including every API profile and its key, both provider lists plus favourites, the two display settings, which settings groups are open, the dark-mode exceptions, the UA exceptions. Deliberately not carried: the session (tabs/topics), the memories, the saved briefs - those are work, not settings, and a backup that replaced his briefs would be a backup that deleted things.

version=1, and the reader refuses with a sentence that names the field: a different version, an unknown key, a missing key, a bad number or boolean, an unknown enum, a duplicate key. Decoding finishes completely before any write, so a refusal is a no-op - restore is all or nothing. Restore asks first and the dialog names exactly what is overwritten. On success the screen closes, because every field on it is seeded from the settings object.

SettingsBackupTest, 8 tests, and the fixture is the real object rather than a hand-written list: every CompressionSettings field set to a non-default, encoded, decoded, compared. A field added later and not carried comes back as its default, the objects differ, and the test fails without anyone remembering to update it. That is the counter-measure to the second-list rot that has cost this project three rounds.

The exposure, in the app as well as the report: the app never picks a location, the system picker does, so the file inherits whatever that destination grants - in shared storage anything with access to the folder can read it. It contains API keys in clear text, and the row that makes the file says so ("save it somewhere you trust and not in a shared folder") and the toast after saving says it again.

Judgement kept: the reader is strict on missing keys as well as unknown ones. That is what makes a partial file refuse rather than half-apply, at the cost that a hand-edited backup with a dropped line is refused. Right trade for a file carrying keys.

My fix during the build: two call sites passed `application` to SettingsGroupPreferences, and `application` is private in AndroidViewModel - both now use getApplication<android.app.Application>().applicationContext.

## r276 — the attachment rotation

Patch multiai-r276-attach on top of r275. 5 files (2 new, 3 touched), 483 insertions, 14 deletions. Built here:
BUILD SUCCESSFUL, 473 tests, 0 failures (r275: 467; the new file adds 6).

**What was wrong, found before building it:** the paste-and-drop script (`buildAttachMarkdownFileScript`) had no
production caller at all - a grep over `app/src` returns its declaration and two tests, and no call site. The live
attach path is the native picker, which clicks the page's own file input so Android's `onShowFileChooser` hands the
page a real content URI. So there were never three live ways to rotate between; two of the three had never run.

**What it does now:** the picker stays first, and paste and drop become the fallbacks they were meant to be - each
tried only after the previous one has had its grace to show itself, and each tried at most once. `AttachmentRotation`
holds the rule in pure Kotlin (`CHOOSER`, `PASTE`, `DROP`, 2.5 s grace, 15 s total budget against MoveChat's 4 s and
20 s - shorter because the whole rotation runs behind a spinner in front of him). `AttachmentScripts` holds one
delivery method per call and the name check. The rotation is driven from Kotlin rather than fired as one JavaScript
burst, which is what makes the grace real and "never twice" enforceable.

**The name check decides, not the event.** Success means the file's name is on the page afterwards: the files on
every `input[type=file]` plus `aria-label`, `title`, `alt` and the leaf text of the chips beside the editor, over
the deep-DOM query so shadow roots and same-origin frames are included. The old behaviour reported success on
`pasteHandled` - a statement about the event, not about the file. A paste the page cancelled, a drop it ignored and
a picker that closed without an upload are indistinguishable from Android's side; the name is the only thing that
separates them from a file that landed.

**Never the same file twice:** a recorded method can never be dispatched again, and a verified state returns null
for ever - so a paste that quietly worked is never followed by a drop that puts a second copy of the brief in the
chat.

**Which way it landed is said, and recorded:** he sees it ("Attached by dropping the file onto Claude #2"), and
every attempt and result goes to the diagnostic log (`ATTACH · Claude #2: tried chooser` / `... the file's name is
on the page after paste`), which is the per-provider answer to whether the drop path was worth building.

**What is not proven:** whether any given provider accepts a synthetic drop, or a paste on a page that reads the
real clipboard instead of `event.clipboardData`. That is a phone question. The name check is what keeps it honest -
a page that ignores the drop produces "the file did not land", not a success.

Ledger: MoveChat, MIT, `aaa22af`, `src/content/injectors/chatgpt.ts:83-127` - the three delivery methods,
`uploadGraceMs`, and the `attachmentNames` reading.

## r277 — tiered selector healing

Patch multiai-r277-healing on top of r276. 5 files (2 new, 3 touched). Built here: tests 479, 0 failures, 0 errors
(r276: 473; the new file adds 6), then BUILD SUCCESSFUL for the APK in a separate invocation.

**What the tiers were, and what was missing:** two plus a fallback - the profile's selectors with their versions, then
the structural fallback over main. Missing was memory: when only the fallback could read a page, the next capture
walked the same three priorities again from the top. Now there are three named tiers: `HEALED` (a selector learned
for that provider, tried first), `PROFILE` (untouched, and the tier that runs the moment the healed one stops
matching), `STRUCTURAL` (unchanged). The page still decides, by the same rule versions already use: a healed
selector wins only when it matches at least two turns, and when it does not, nothing changes.

**What a heal is:** when the fallback reads a conversation, the page proposes a selector for the turns it found - the
first turn's anchor as tag plus a class that still matches at least two nodes, or its `data-message-author-role`
attribute. That proposal comes back inside the extraction result and is stored per provider only if it passes: no
bare tags, no comma lists, no `nth-child`, nothing over 160 characters, and it must carry a class or attribute hook.
A heal is only ever recorded from the structural tier, and only with two or more turns.

**The comparison, stated rather than smoothed:** scrapemend (MIT, `01ab377`) is the strongest thing in this area -
cache selectors per schema+host, run them for free, heal with an LLM call when they stop matching, validate, cache.
We take the shape and not the cost: no model call, because the page that just worked is the authority on what would
have found it. That makes the heal narrower (it can only propose something the fallback already proved reads the
page) and it cannot invent a field it never saw. For four fixed fields, where a wrong guess means a silently empty
transcript, that is the right trade.

**Where it shows:** `EXTRACTION_COMPLETE` now carries the tier (healed / profile / structural) next to the selector
version, and a heal writes `SELECTOR_HEAL · provider: stored selector after n turns` to the diagnostic log. The
learned selectors are keyed by provider id in SharedPreferences, not written into `scraper_profiles.json`, which
ships inside the APK.

**Not verified, and named rather than smoothed:** the proposal is JavaScript running in the page, so whether a given
provider's turns carry a class that is stable across renders is a phone question, and a JVM test can only prove the
rule, never that a real page matches. One gap is left open on purpose: healing is wired into `buildExtractionScript`
(the capture path), while the manual capture flow still reads with the profile's selectors only.

## r278 — the three data-layer reads

Patch multiai-r278-datalayer on top of r277. 5 files (2 new, 3 touched), 18 new tests. Built here: 497 tests, 0
failures, 0 errors (r277: 479), then BUILD SUCCESSFUL for the APK in a separate invocation.

Gemini, DeepSeek and Perplexity are now read from the page's own data layer before the DOM. Nothing was deleted:
profiles, versions, healed selectors and the structural fallback all stay where r277 left them. The data layer is one
more tier that runs first and stands aside when it does not answer.

**The three mechanisms, each ledgered with repo@commit and path:**
- Gemini: the `batchexecute` read-chat RPC `hNvQHb`, the `at` token from `WIZ_global_data.SNlM0e` (fallbacks
  `input[name="at"]`, then the page HTML), the `)]}'` framing, and the positional turn array - promptfold@b3a5b94,
  `packages/core/src/capture/platforms/gemini/gemini-api.ts` (MIT).
- DeepSeek: `GET /api/v0/chat/history_messages?chat_session_id=` with a Bearer from `localStorage.userToken` -
  promptfold@b3a5b94 `.../deepseek/deepseek-api.ts` (MIT); the token key corroborated in ace@d1ff138
  `packages/decant-core/ai/deepseek.js` (AGPL-3.0, fact only, no code taken).
- Perplexity: `GET /rest/thread/{slug}`, cookie session - promptfold@b3a5b94 `.../perplexity/perplexity-api.ts` (MIT).

DeepSeek is not re-implemented: the tier fetches the raw body and hands it to the parser the endpoint tier already
had, so there is one DeepSeek parser. That parser had no production caller before this round - only tests called it.

**Against promptfold, the strongest project here** (nine platforms, per-platform data layers, a cross-platform
conformance suite): we took the mechanism, the payload shapes and the conformance idea, and the conformance test
feeds one conversation to all three readers. The differences, stated rather than smoothed: promptfold marks every
transcript `complete:true` and only throws on zero messages, while our own `isTranscriptComplete` still runs, so a
short payload is refused instead of saved; promptfold parses in TypeScript in its own process, while here the page
only makes the request and the shape handling is Kotlin, so the positional Gemini walk is unit-tested without a
device; its canvas document at `candidate[30]` becomes a separate artifact and we have no artifacts, so it is
appended under a `**Canvas document:**` line; its DeepSeek normaliser reads `content` only, while the reused parser
reads fragments (THINK skipped, SEARCH citations resolved, FILE attachments listed), falls back to `content`, and
picks the current branch through `current_message_id`/`parent_id`; it reads the Gemini token from `input[name="at"]`
plus a fetched copy of the page, while we run in the page's main world and try `WIZ_global_data` first.

**The r277 gap is closed in the same patch:** `buildManualCaptureScript` now takes the healed selector and collects
it first in `collectNodes`, ahead of the profile's own selectors - the same order the whole-page scan resolves - with
two tests (present and ahead; absent and unchanged). For these three providers the manual path also tries the data
layer before asking him to scroll at all.

**Deviations, named in the app as well as the report:** the first press in Manual scrolling now tries the data layer
for these three providers, and while it tries, the status line reads "Reading the chat from <provider>'s own data",
with a worst case of one press waiting 3.8 s before the capture starts. The "Instant provider endpoint" description
and the "no instant read" error message no longer claim Gemini has no such read.

**Not verified, and why:** no compiler and no device here, so nothing was run. That covers that it compiles, that any
of the three reads works against the live pages (every shape comes from a source, not a response I saw; the Gemini
positional parse is the fragile one), whether `WIZ_global_data` is readable in this WebView's main world, whether
`evaluateJavascript` truncates a long payload (hence an explicit 8,000,000-character ceiling that falls back rather
than delivering a truncated transcript), Perplexity's `/rest/thread` shape, and DeepSeek's `userToken` JSON shape.
DeepSeek's `x-client-version` header that ophel documents as the difference between empty and full fragments was
deliberately not sent: pinning a client version that cannot be tested is the kind of guess that fails silently.

**Deliberately not done:** the legacy session-API tier for DeepSeek is untouched and still runs if the new tier
fails. Two paths to one endpoint is a smell, but deleting the old one is its own round.

**My one fix during the build:** `thePerplexityReaderUsesTheThreadEndpointByItsSlug` asserted `"/search/"`, but the
path pattern is a regex in the page and its slashes are escaped there (`\/search\/`), so the assertion was wrong
about the code rather than the code being wrong. The test now asserts the escaped pattern it actually ships.

## r279 — bulk export

Patch multiai-r279-bulkexport on top of r278. 8 files (2 new), 11 new tests plus the ShellOverflowTest map. Built
here: 508 tests, 0 failures, 0 errors (r278: 497), then BUILD SUCCESSFUL for the APK in a separate invocation.

Every saved conversation now leaves in one zip: `MultiAI_chats_<stamp>.zip` with `manifest.json` (schema and
`format_version` first, then one record per conversation: provider, title, source url, created, message count, bytes,
sha256, completeness and its reason), a `README.txt`, and `conversations/001-<slug>.md`. Each `.md` is byte-for-byte
what the app stored - a bulk export must not become a second rendering of the same chat - and a test unzips the
archive and compares the bytes.

**Completeness is decided per conversation, from the stored file:** complete, partial (the file's own scroll-ceiling
note, now the constant `TranscriptExtractor.HISTORY_BOUNDARY_WARNING`, read by the header and by the export so the
two cannot drift), or unknown (an empty file or no messages - never "complete with zero"). Counts land in the
manifest and in the snackbar.

**Against the strongest projects here** - chatgpt-exporter@84952cf `src/utils/conversationFiles.ts` (MIT: a zip of
sibling files, plus a per-conversation list of what it could not download) and ai-chat-exporter@24cde81 (MIT: YAML
front matter): we took the archive-with-sibling-files idea and the rule that a batch records what one conversation
could not deliver instead of failing the whole export. The differences, stated rather than smoothed: metadata sits in
the manifest and not in each file's front matter, so the Markdown stays the stored bytes and its checksum means
something; neither source has a notion of a conversation that is short, while every one here carries
complete/partial/unknown with a reason; neither records checksums; and this uses `java.util.zip`, so the tests unzip
the archive with the same standard library a later reader would.

**Two real defects caught by building, both fixed here:**
- `Icons.Rounded.FolderZip` does not exist in the icon set this build ships, so `AiHubStyleAppBar` did not compile.
  The action now uses `Icons.Rounded.Apps`, which is already imported and reads as "many".
- Six assertions in `BulkExportTest` handed the `BulkArchive` to `readEntry`/`entryNames`, which take `ByteArray`.
  The helpers are byte-level on purpose, so the tests now pass `archive.bytes`.

**Not verified:** the MediaStore write path is the existing `exportBinaryDownload` used by earlier rounds and is not
exercised here; the archive is built in memory, which is fine for hundreds of chats and would want a streaming writer
for thousands - not streamed, because a streaming writer that cannot be read back in a test here is the worse trade.

**Deliberately not done:** no selection UI (the entry exports every saved chat; choosing a subset needs a list screen
the app does not have), no attachments in the archive (the app does not store them per conversation), and the legacy
DeepSeek second path is left alone - folding it into the r278 tier would be an unrelated deletion riding along in an
export round. It is its own job: remove the `isDeepSeek` branch from `buildSessionApiFetchScript`, prove
`parseDeepSeekHistoryJson` has no other caller, and check every test that names the branch.

## r280 — the conversation document

Patch multiai-r280-document on top of r279. 3 files (1 new), 12 new tests. Built here: 520 tests, 0 failures, 0
errors (r279: 508), then BUILD SUCCESSFUL for the APK in a separate invocation.

A saved conversation now lands as a document: front matter that names itself and its version, the completeness
verdict and the reason in words, a summary, a contents list, then the turns.

**Completeness is not a second implementation.** `ConversationDocument.factsFrom` calls `BulkExport.assess` - the
function r279 added for the archive - so a single document and a bulk export cannot disagree about what "complete"
means, and the tests assert the document against that function's answer rather than against a literal. The body is
`TranscriptExtractor.formatTurnBlock` per turn, with a test pinning that equality, so the document cannot drift from
the transcript either.

**The document records which reader answered:** `read_by` names the page's own data and its mechanism when the r278
tier answered, or the DOM with the selector tier (healed / profile / structural) when it did not, plus the selectors
when they exist. That is the first question a wrong transcript raises, and it is now answerable from the file alone.

Written where a person would look: `downloadActiveTabAsMarkdown` writes the transcript as before and the document
beside it through the existing `exportBinaryDownload` path, logs `CONVERSATION_DOCUMENT` with the verdict and reason,
and both snackbar branches name both files, including when the document could not be written. No new menu entry, so
no new icon.

**Against ai-chat-exporter@24cde81** (MIT - single conversation, YAML front matter, TOC, Starlight-shaped metadata):
we took the shape, front matter then TOC then turns, with the title quoted because a title is data. Differences:
their metadata is title/date/platform/tags and has no notion of whether the export is whole, while here
`complete` and `complete_reason` are front-matter fields produced by the same function the archive uses, with a reason
a person can act on; `read_by` and the selector generation are recorded, which that format has no field for; the
turns are the extractor's own rendering rather than a second renderer inside the exporter; and `document_version` is
the third line so a later app can refuse a format it does not know.

**Not verified:** no compiler here (brace balance and types by hand); the front matter is parsed in the tests by a
small reader of their own, not by a YAML library; the MediaStore write is the same path as earlier rounds and is not
exercised here; and with no device, how it renders is the renderer's business - the contents list is plain lines and
not anchors, because anchors built from "Turn 1 - you" are fragile, which is a deliberate loss.

**Open judgement call, put to him rather than guessed:** the document is written on every chat save, so that action
now leaves two files in Downloads. Writing it only from a separate action is a one-line change.

## r281 — rich blocks

Patch multiai-r281-blocks on top of r280. 2 files (1 new test file), 12 new tests. Built here after my own fixes: 532
tests, 0 failures, 0 errors (r280: 520), then BUILD SUCCESSFUL for the APK.

A turn now keeps what each part of it was - table, list, quote, math, code, text. The property the round rests on: a
block is a classification of the same characters, never a re-rendering. Each block's content is the source text of
that block unchanged, and `formatTurnBody` already writes non-code content back as it arrived, so the transcript
cannot drift from the page. The worst case is a block labelled `text` that could have been `table`.

One classifier, `classifyTextBlocks`, used in three places so no path is left flat: `splitMarkdownIntoSegments` (the
Kotlin parsers - the r278 data-layer reads and the DeepSeek parser), `parseEvaluateJavascriptResult` (every DOM
capture, which used to take the page's text run verbatim), and the renderer, which needed no change. Rules: `$$...$$`
is math; consecutive pipe lines with a separator row are a table and without one stay text; `>` lines are a quote;
`- * + 1. 1)` items with indented continuations are a list.

Consumers checked before adding types: `CompressionService` fences code and passes everything else through as
content, and the block counters count code only - so a table still reaches the brief as its own text and the
code-block count is unchanged.

**Against promptfold@b3a5b94 `packages/core/src/distiller/deterministic.ts`** (MIT - verbatim entries with kind
table/code, and a conformance suite asserting per platform that a table and code reach the brief): we took the idea
that a block has a kind and that the kind is what makes it survive. Differences: promptfold classifies at
distillation, while here the type rides from the moment the text is parsed, so the document, the brief, the archive
and the exporter all see the same kinds instead of re-deriving them; promptfold re-emits verbatim blocks from a
parsed form, while here the block is the source text and rendering is identity; the type set is deliberately narrow
(no headings or emphasis - a half-built AST is worse than a coarse classification); and promotion is conservative,
because a false positive is written into the file he keeps.

**Three real defects I fixed during the build, and one design correction:**
- Both new regexes were written with single escapes (`"^\|?..."`, `"\d{1,3}"`), which Kotlin rejects outright -
  `Unsupported escape sequence`. Doubled them. A patch that never compiles is not a patch.
- A pipe line with no separator row became a text block of its own, splitting prose in half. It now joins the prose
  around it: `isPlainTextLine` decides what carries a block of its own, and a non-table pipe run consumes the plain
  lines that follow it.
- The first cut also ended a text block at a blank line, so two paragraphs became two segments. That is a shape
  change every consumer of a segment already relied on - `ExtractionDedupeTest` expects one segment carrying the
  whole turn, and it failed. Prose is now one block however many paragraphs it has, and the agent's own test that
  asserted the opposite was rewritten to assert the behaviour we ship, with the reason in it.

**Not verified:** the DOM path's HTML-to-Markdown conversion is the page script's and was not touched, so if a
provider emits a table as something other than pipe lines the block is classified text - right content, lost type -
and no page was run to see which; `\[ ... \]` and `\( ... \)` math is not handled, only `$$`, because a pattern that
cannot be tested against a real page is a guess; a math block inside a list item is classified as a list, which is
the Markdown reading but unseen on a real page.

**Deliberately not done:** no new fields on `ExtractedTranscript` (the types live on the segments every consumer
already reads, and a second count to keep in step is what drifts), the r280 document still reports `code_blocks`
only, and no Markdown AST or HTML/PDF rendering.

## r282 — the outline

Patch multiai-r282-outline on top of r281. 3 files (1 new), 12 new tests. Built here clean first time: 544 tests, 0
failures, 0 errors (r281: 532), then BUILD SUCCESSFUL for the APK.

A conversation now has a shape you can read before reading it: every user question in order, then each answer's
headings and blocks (code, table, list, quote, math), each entry stamped with its turn, and a closing line that says
exactly how much of the conversation the outline covers.

**Built from what is there, not guessed:** entries come only from the transcript's own turns and segments - one
QUESTION per user turn from its first non-blank line; one HEADING per markdown heading inside an answer (`#` to
`######` followed by a space, so `#notaheading` and `#5` stay prose); one entry per code (language and first line),
table (header cells and row count), list (item count and first item), quote and math block. A turn with none of these
produces no entry, and a test asserts that.

**Honest when partial:** the outline ends with a coverage sentence derived from the same `Completeness` the document
already carries, so the two cannot contradict each other - "covers all N turns that were captured, and the transcript
is complete", or "covers the N turns that were captured; the transcript is partial (<reason>), so the conversation's
beginning is not in it", or unknown, or "covers nothing" with no turns.

It lives in the r280 document: `outline_entries` in the front matter and an `## Outline` section above `## Contents`
(a count line, the entries as `* Turn N - kind - label`, then the coverage sentence). Outline lines start with `* ` on
purpose so the contents list (`- Turn `) stays distinguishable.

**Against ophel@cc7decd `src/adapters/deepseek-history-outline.ts`** (GPL-3.0 - queries in order with an index,
headings per answer with level and word count, resolved along the active branch): the shape of the approach is taken
and no code is copied, because GPL-3.0 in a private app is not something to do; the implementation is our own against
this app's `ExtractedMessage`/`TranscriptSegment`. Differences: it parses DeepSeek's history payload, so it works for
one provider and only when the API answers, while this reads the transcript and so works for every provider and every
path; it knows branches but not whether what it has is whole, while the coverage sentence is the point of this round;
it stores `wordCount` per heading and we did not, because a word count is wrong for Arabic and nothing here reads one;
it outlines headings only, while tables, code, lists, quotes and math are entries here because r281 gave the
transcript those types and a shape that hides a table is not a shape; and there is no branch resolution, because these
transcripts are linear and pretending otherwise would be a guess.

**The agent did what the last round's correction asked:** it grepped every reference to `ConversationDocument`,
`document_version`, `## Contents` and `outline_entries` before changing the shape, found that nothing in `app/src/main`
parses the document (it is written, not read back) and that `ConversationDocumentTest` filters contents lines by
`- Turn ` rather than asserting an exact key set. And `ConversationOutline.kt` contains no regex and not one backslash,
verified by grep - the escape failure of r281 cannot recur in it.

**Not verified:** no device, so how it reads is a renderer's business; if the page's HTML-to-Markdown converter emits
an answer's heading as bold text instead of a `#` line, the outline sees no heading there - the honest failure is no
entry rather than a guessed one, but the outline can be thinner than the screen looks; every heading and block becomes
an entry, so a 40-section answer gives 40 lines, and there is no cap because a cap is a decision about what to hide;
Arabic question labels are the user's own words truncated by character count, which can cut mid-word.

**Deliberately not done:** no outline in the r279 archive manifest or as its own file, no separate UI surface, no word
counts, no branch model.

## r283 — math, and the fence that never closed

Patch multiai-r283-math on top of r282. 3 files, 9 new tests. Built here after one test fix: 553 tests, 0 failures,
0 errors (r282: 544), then BUILD SUCCESSFUL for the APK.

**The finding first, because it shaped the round.** Before writing any pattern, the question was what the transcript
actually receives. The extraction script already normalises every math node in the turn walker's KaTeX branch -
display math to `\n\n$$\ntex\n$$\n\n`, inline math to `$tex$` - and it preserves the LaTeX source from the KaTeX
annotation before the `.sr-only` strip. So `\[ ... \]` and `\( ... \)` cannot arrive from a DOM capture: adding them
as math forms would be code no capture can reach. They were not written, and a test pins the decision with the reason
in it.

**What the round is instead:** math preserved and labelled in every export path, plus one real defect found while
checking. `takeMathBlock` treated an unclosed `$$` as a fence running to the end of the turn, so one stray `$$`
turned every following paragraph into math - content kept, every block after it mislabelled, and the outline reporting
the rest of the answer as math. The fence must now close; an opening `$$` with no closer stays a text line and the
lines after it are classified normally, the same conservative rule as a pipe run with no separator row.

Per path: the transcript writes math back unchanged and never fences it (test); the r280 document carries
`math_blocks: N` in its front matter (test); the r282 outline already gives a MATH entry and "1 math" in its summary
(test); the r279 archive copies the stored Markdown byte for byte, so math survives by construction. Inline `$x$`
stays inside the prose it belongs to and is not counted - splitting a sentence into its own block is the failure mode
corrected in r281.

**Against the strongest projects here:** chatgpt-exporter@84952cf (MIT) renders math by loading KaTeX auto-render into
the exported HTML with exactly two delimiters, `\[...\]` and `\(...\)`, because that is what its own capture writes;
ace@d1ff138 (AGPL, no code taken) renders `$$...$$` and `$...$`, the same two forms this app stores; ophel@cc7decd
(GPL, no code taken) extracts LaTeX source from the page's KaTeX DOM and explicitly refuses to reverse-engineer
visual-only KaTeX HTML rather than guess. We took ophel's principle - keep the source, never re-derive it from the
rendering - which this app already does by reading the annotation. Differences: the delimiters differ because the
captures differ, and the other two forms are deliberately absent here; neither source renders nothing - they ship a
renderer into the export, while this app preserves Markdown that survives being opened by anything; neither labels how
much math a conversation holds, and the document now does; and ophel's refusal case cannot arise for the three
data-layer providers, whose text arrives as Markdown with the math in it.

**Not verified:** whether a real Gemini or Perplexity answer arrives with `$$` at all - the data-layer parsers take
the model's own Markdown, so a model writing `\[ ... \]` reaches the classifier as text, and the pattern was not added
because no real payload confirmed it, which is exactly how dead code got written in earlier rounds; rendering is out
of reach without a device and without shipping KaTeX, so this round preserves and labels rather than renders; inline
math spanning a line break does not occur from the DOM path and would stay text from a data layer; `\begin{equation}`
environments are unhandled for the same reason as `\[`.

**My fix during the build:** `MathBlocksTest` held the literal `$x > 0$` inside a Kotlin string, where `$x` is a
template reference - the file did not compile. Escaped to `\$x > 0\$`; the test's intent, a literal inline-math run,
is unchanged.

**Deliberately not done:** no `\[`, `\(` or `\begin{}` patterns (reported, not written), no math count in the archive
manifest (the manifest is integrity over byte-identical files), and no renderer or HTML export.

## r284 — chat as image

Patch multiai-r284-image on top of r283. 8 files (2 new), 12 new tests. Built here after three fixes: 565 tests, 0
failures, 0 errors (r283: 553), then BUILD SUCCESSFUL for the APK.

**The split is the round.** `ChatImageLayout` computes every row's text, x, baseline and size, every page's width and
height, and where the breaks fall - pure Kotlin, no Android import, fully tested. `ChatImageRenderer` is the only
thing that touches a Canvas and decides nothing: it draws the rows it is handed, and its one judgement is scaling a
row down if the real typeface makes it wider than its line. Pixels are unverified - there is no device here - and the
class says so at the top.

**What the tests prove:** page width and height from the style; every row inside the margins and above the page
bottom; the completeness verdict and its reason on every page and in the footer; "Page i of N" on every page; greedy
wrapping to a character budget with long words broken rather than run off; a role row before each turn's text; code
drawn as code rows; identical geometry for identical input; the character budget following width and glyph advance;
and Arabic wrapped by character with the text unchanged.

**Two promises that are structural rather than cosmetic:** nothing is dropped silently - past the page limit the last
page states "shows X of Y turns", says the rest is in the document, and is marked `truncated=true` - and the verdict
is in the picture, so a forwarded image cannot look whole when the capture was partial.

**Honest limit, in the code comment:** the character budget comes from an assumed average glyph advance (15.6 px at
28 px body), not from measuring the string. A line of wide glyphs can run slightly past the content edge, and the
renderer shrinks such a row instead of clipping it.

**Wiring:** a new menu entry "Save this chat as an image" (Share icon), dispatch, icon map, and the ShellOverflowTest
map updated in the same patch. The ViewModel keeps the last completed transcript so the action does not run extraction
twice; with no transcript it says so and saves nothing. Pages are written as PNG through the existing
`exportBinaryDownload` path.

**Against the strongest projects here:** chatgpt-exporter@84952cf (MIT) exports a single HTML page with KaTeX and
highlight.js and leaves long conversations to the reader; ai-chat-exporter@24cde81 (MIT) exports Markdown/JSON with
YAML metadata. Neither renders to an image, so both stop at a document. What is different here: the image path computes
its geometry before drawing, so the layout is testable at all; it states the completeness verdict on every page; and it
stops at a page limit with a page that says what is missing instead of growing without bound or truncating quietly.

**Not verified:** the pixels (no device, no way to look); whether the real typeface at 28 px is close to the assumed
advance (if it is much wider, rows shrink more often than intended - the budget is the knob); how a ten-page set feels
to send (10 PNGs at 1080x4200 is a lot of bytes, hence the limit of 10, stated on the page); and whether PNG
compression of a 1080x4200 bitmap is fast enough on his phone - it runs off the main thread but cannot be timed here.

**Three defects I fixed during the build:**
- `ChatImageRenderer` declared its colours as `private const val` with `Color.WHITE` and `Color.rgb(...)` initialisers.
  Kotlin refuses those - a `const` needs a compile-time constant - so they are `private val`.
- `ShellAction.CHAT_IMAGE -> Icons.Rounded.Share` did not compile: `Share` was imported in `BrowserScreen` but not in
  `AiHubStyleAppBar`. Added the import rather than swapping the icon, since the icon is the right one.
- The truncation test assumed 200 short turns would overflow ten pages; they fit. How much fits depends on the assumed
  glyph advance, so the test now pins `maxPages = 2` instead of hoping the fixture overflows.

## r285 — broadcast

Patch multiai-r285-broadcast on top of r284. 7 files (1 new), 11 new tests. Built here clean first time: 576 tests,
0 failures, 0 errors (r284: 565), then BUILD SUCCESSFUL for the APK.

**The attribution rule is the round.** `Broadcast.run` files answers by tab id and by nothing else: a target with no
result is `NOT_SENT` with the reason; a result whose send failed is `FAILED` with that reason; a blank answer is
`EMPTY` ("sent, and no answer was read back"); and a result naming a tab nobody asked is counted as unattributed,
given to no provider, and stated in the document header so it cannot vanish either. Every asked provider keeps its
section in the order it was asked, and a retry cannot replace an answer that already arrived. The test that matters
most: two answers arriving in the reverse order of the tabs are still filed under the tab that produced them.

**Wiring:** a menu entry, "Ask every open AI the same question". The question is the last user turn of the active
tab's own transcript, so there is no new input surface and no way to send text he did not type. Each other open AI tab
is asked with the existing `sendPromptToTab` and read back with the existing `readTranscriptForCompare` - the round
adds no new send or read mechanism. The result is a Markdown document through the existing exporter, and the snackbar
gives the summary line.

**Against the ledger:** none of them broadcasts. ai-chat-exporter and chatgpt-exporter (MIT) export one conversation
from one site, promptfold (MIT) captures one platform per action, ophel (GPL, no code taken) is a single-site adapter
set. A fan-out needs a per-target state and an attribution key, and none of them has one. What this does that they do
not: never merges answers, keeps a silent provider's place with a reason, refuses to count an answer whose tab was not
asked. What they do that this does not: capture a provider that is not open in this app.

**Not verified:** the live send-and-read loop is the existing mechanisms run N times in sequence, so N slow providers
make a long operation, and there is no global deadline beyond the existing per-tab timeouts - a conversation needing a
scroll in one tab comes back `EMPTY` with that reason; whether "the last user turn of the active tab" is the question
he means is a judgement call that could not be tested, though the snackbar and the document both show the question
that was sent, so it is visible rather than silent; and the loop is sequential rather than parallel, which is slower
and easier to reason about, chosen deliberately.

**Deliberately not done:** no answer merging or comparison (that is the second-opinion flow, and a broadcast that also
judged would be two features), no retry of a failed provider (a retry is a second send, and a second send is a
decision), and no new send or read mechanism.

## r286 — the context probe

Patch multiai-r286-probe on top of r285. 7 files (1 new), 10 new tests. Built here clean first time: 586 tests, 0
failures, 0 errors (r285: 576), then BUILD SUCCESSFUL for the APK.

What it measures: the model the page is set to, read as text from a label next to the composer (MEASURED when found,
unknown otherwise); whether an attachment is possible, by asking the page for the profile's own file input (MEASURED
either way - a missing element is an answer); and how much context the page accepts, which is UNKNOWN for every
provider because no page in this app's profile set states a token budget.

**That third row is the round.** `ContextProbe.fit` with no known budget returns UNKNOWN and a sentence saying the app
does not know; the brief goes over whole, and whether the page keeps all of it cannot be promised.
`FitVerdict.isMeasured` is false for that verdict, so a caller cannot render it as a measurement by accident. When a
page does state a budget, the field is read rather than assumed, and the boundaries are four characters per token with
a quarter held back: FITS, TIGHT above 60%, TOO_LONG above budget. The probe script returns `contextTokens: null`
literally, and a test asserts it contains no arithmetic that could produce a token figure.

Wiring: a menu entry, "What will this page accept?", reporting the three facts and the verdict in one snackbar, plus
one diagnostic line with the same fields and "unknown" where unknown.

**Against the ledger:** the closest mechanism is this app's own `ModelDiscovery`, which lists models from an
OpenAI-compatible `/models` endpoint - that answers which models exist, never how much context a page takes. ophel
(GPL, no code taken) reads a provider's model list from its API for the same purpose, and ai-gate documents model
metadata for routing, not for page acceptance. Nothing in the ledger probes a chat page for its context budget,
because no provider publishes one on the page - which is exactly why the honest answer is unknown rather than a table
of guessed numbers. What this does that they do not: the type itself distinguishes measured from unknown
(`ContextConfidence`), and an unknown cannot reach the user as a number.

**Not verified:** whether the model-label selectors find anything on a real page - they are generic guesses at how a
composer labels its model, and if they match nothing the probe reports unknown, which is the honest failure; the
attachment answer's meaning, because a missing file input means "this page exposes none to this probe", not "this
provider cannot take files" - the r276 rotation has three delivery paths and only one is a file input, so the snackbar
says "shows no attachment input"; the four-characters-per-token ratio, which nothing depends on until a page declares
a budget; and that a brief is not cut today, because the probe reports and does not yet stand in front of the handoff -
wiring the verdict into that path would change what a handoff does on TOO_LONG, which does not belong inside a probe
round.

**Deliberately not done:** no context-size table (a number the app cannot check against the page it is about to use is
the failure this round avoids), no blocking of a handoff on a verdict, and no per-provider model-label selectors in
`scraper_profiles.json`, because a wrong selector would show a wrong model name with a MEASURED label, which is worse
than unknown.

## r287 — export history

Patch multiai-r287-history on top of r286. 9 files (2 new), 8 new tests. Built here after one fix: 594 tests, 0
failures, 0 errors (r286: 586), then BUILD SUCCESSFUL for the APK.

Every file that leaves the app is now recorded: what it was, when, where it went, and what state it was in.

**The record survives the app being cleared.** Two copies - `filesDir/export_history.jsonl` inside the app
(append-only, what the app reads back) and `MultiAI_export_history.jsonl` in public Downloads, written by the menu
action as a full rewrite rather than an append, because an append to a file the app cannot read back would fork the
history into two copies that disagree.

**It never claims a file still exists.** `ExportState` has exactly two values, WRITTEN and FAILED; WRITTEN means the
write returned and nothing more. There is no "exists" state, and a test asserts the summary never says "exists" or
"still there" and does say "N went through the system picker, so the app cannot see where they are" when that applies.

**The record is written by the exporter itself**, so every path that leaves the app is recorded without a call site to
forget. Kind is read from the file rather than from the caller (`.zip` archive, `.png` image, `broadcast_*.md`
document, other `.md` transcript, anything else other); destination is downloads when a public URI came back and
internal otherwise. The log is JSON Lines; a line that will not parse is skipped and counted, so one bad line cannot
hide the records after it, and an unknown kind, destination or state falls back to something honest instead of
throwing.

Where it appears: a library-group menu entry, "What has left this app?", which reads the history, reports the summary
in the snackbar and writes the public mirror.

**Against the ledger:** nothing keeps an export history. ai-chat-exporter and chatgpt-exporter (MIT) write a file and
forget it, ophel (GPL, no code taken) keeps per-site export configuration but no record of what was exported,
promptfold (MIT) captures and distils without a ledger. The closest thing is a browser's download list, and the
difference is the point: a download list keeps showing a file after it is deleted, while this record says what the app
wrote, refuses to assert existence, and names the picker as an unknowable destination rather than pretending the app
followed the file there.

**Not verified:** the two writes themselves - MediaStore is the existing path from earlier rounds and the filesDir
append is a plain append, and neither is exercised by a test, while the log format, parser, kind inference and summary
are; whether picker-path exports are recorded - they are not, because the system-picker branch writes through
`launcher.invoke` in the ViewModel rather than through the exporter, so those writes have no record yet, and that is
the honest boundary of this round; growth, since the file is append-only and never compacted (one small line per
export, but there is no rotation and no pretence that there is); and exports made before this round have no records,
which the summary says rather than inventing them.

**My fix during the build:** the record call was added inside `exportFile`, which had no `recordHistory` parameter, so
the file did not compile. Added the parameter with the same default the other two paths use.

**Deliberately not done:** no per-file open or share from the history (the app cannot see the destination, so it
cannot offer to open it), no rotation or compaction, and the picker-path record named above.

## r288 — the first provider pack

Patch multiai-r288-profiles on top of r287. 4 files (2 assets, 1 class, 1 test), 6 new tests. Built here after
updating two older tests: 600 tests, 0 failures, 0 errors (r287: 594), then BUILD SUCCESSFUL for the APK.

**The group:** general chat, free or freemium, no account needed, with a web UI in the catalogue - 67 entries match
that filter, and the pack is the first eight in catalogue order: Venice, Blackbox, Brave, Public AI, GPai, Dola,
Together AI, Arena. Profiles go 18 to 26, and catalogue entries pointing at a real profile go from 17 to 26 of 171
(the join, counted from the shipped files, is 26 - the agent's report said 25 and the file is the authority). The
other 146 have no pack yet; 59 of those match the same filter, and the rest are image/video/voice/music/presentation/
writing/research tools or chat tools that need an account. The 18 existing profiles are untouched.

**Honesty per instruction:** hosts come from the catalogue's own `freshUrl`, which is a fact in this repo; every
selector in the eight is this app's generic set copied verbatim, and each profile carries `selectorsVerified: false`
plus a `selectorSource` saying so in words. `ScraperProfile` gained `selectorsVerified` and `selectorSource` with a
`selectorConfidenceLabel()` that returns null when verified, and absent in the JSON means verified, so the eighteen
older profiles keep their meaning exactly.

**The gap that has to be said plainly:** the label is not drawn anywhere yet. The obvious place is
`ProviderManageScreen` beside the existing "Login required" line, but that screen builds from `ProviderEntry` (the
catalogue model) and does not carry the profile, so surfacing it means threading the profile through the catalogue
view model - a change with its own risk that does not belong bolted onto a data round. The capability exists and is
tested; it is not visible in the app.

**Against the ledger:** aihub (GPL, no code taken) carries a per-service list with URLs and icons, which is where a
catalogue like this comes from, but no per-provider transcript selectors; Multi-Web-Chat (GPL) and MoveChat (MIT)
each have per-site injection code for a handful of providers, and MoveChat's
`src/content/injectors/chatgpt.ts:83-127` is the pattern for a site pack. Nothing in the ledger has selector packs for
these eight, so there was no selector to copy - which is why they are marked unverified rather than presented as
tested. No GPL or AGPL code copied; nothing copied at all except URL hosts from this app's own catalogue.

**Not verified:** every selector in the pack (no page opened, so if a page uses none of the generic hooks the capture
returns zero turns and the app reports that); that these eight UIs are what the catalogue says; that the composer is
reachable with the generic input selectors on these pages; that pointing `profileId` at the new id changes what the app
does (`getProfile` resolves by provider id with a fallback to generic and the catalogue is now consistent, but the app
was not run); and the writes themselves beyond parsing both JSON files after writing them.

**My fix during the build:** `ProviderProfileCoverageTest` pinned the old counts - 18 profiles and 18 profiled entries -
so two tests failed. The behaviour changed on purpose, so the numbers now match the shipped files (26 and 26) and the
test names say what they check. The counts were taken from the JSON, not from the report.

**Deliberately not done:** the remaining 146 providers (59 matching the same filter) are the next pack, the UI line
above, and no model labels in profiles because `ContextProbe` reads the model from the page and a profile carrying a
model name would be the app asserting something about a page it has not opened.

## r289 — the confidence label, and the second pack

Patch multiai-r289-label on top of r288. 6 files (2 assets, 3 Kotlin, 1 test), no new test methods - the new assertions
live inside existing tests. Built here after two fixes: 600 tests, 0 failures, 0 errors, then BUILD SUCCESSFUL for the
APK.

**First, the label.** `ProviderManageModel` gained a `selectors` map and `selectorLabel(providerId)`, which answers
"Verified" for any provider it has no entry for - exactly the profile that predates the field. `rebuildProviderManage`
builds the map from the scraper profiles, and `ProviderManageScreen` prints `DetailLine("Selectors", ...)` next to
"Login required". A provider read with the generic set says so in words, with its source; a real profile says
"Verified". The capability is now visible, which was the whole point of the round.

**Second, the pack.** Twelve more providers in catalogue order: Euria, H2O GPTe, Consensus, PLLuM, MiroMind AI, SecAI,
TurboSeek, Paperguide AI, SciSpace AI, Genspark AI, Manus, Thaura. Profiles 26 to 38; catalogue entries pointing at a
real profile 26 to 38 of 171; 134 still generic, 47 of which match the same free/no-account chat filter and are the
next pack. Every new profile carries `selectorsVerified: false` and the same `selectorSource` sentence, hosts from the
catalogue's own `freshUrl`, and the generic selectors verbatim.

**Two defects I fixed during the build:**
- `DetailLine("Selectors", model.selectorLabel(entry.id))` sat inside `ManageServiceCard`, which does not receive the
  model. Rather than pass the whole model down, the card takes a `selectorLabel: String` and the call site supplies
  `model.selectorLabel(entry.id)`.
- `ProviderProfileCoverageTest` pinned the count as a literal again, so both tests broke on a legitimate data round.
  Fixed properly this time: the parse test now compares the parser's profile count against the raw JSON array length,
  which still catches the failure it was written for (a parser dropping profiles) without pinning a number; the
  coverage test asserts a floor of 38 plus the invariant that everything else is generic. The next pack will not break
  either.

**Against the ledger, unchanged and repeated because it explains why these profiles look as they do:** aihub (GPL, no
code taken) carries URLs and icons per service but no transcript selectors; Multi-Web-Chat (GPL) and MoveChat (MIT,
`src/content/injectors/chatgpt.ts:83-127`) have per-site code for a handful of providers and nothing for any of these
twelve. No code copied; the only copied data is URL hosts from this app's own catalogue.

**Not verified:** every selector in the new pack (no page opened; a page using none of the generic hooks captures zero
turns and the app says so); that the Selectors line renders as intended - no device, so the model's answer is tested
and the pixels are not; whether resolving a profile per catalogue entry in `rebuildProviderManage` is cheap enough - it
runs when the manage screen opens, for 171 entries, with `runCatching` around each, and if `getProfile` re-reads the
asset rather than using its cache that is 171 parses that could not be measured here.

**Deliberately not done:** the remaining 47 free/no-account chat providers, and no verified selectors for any of the
38 - verifying one needs a real page, which the app's own capture does on first use, and when it fails the r277
healed-selector path is what records a working one.

## r290 — the rest of the free slice

Patch multiai-r290-pack3 on top of r289. 3 files (2 assets, 1 test). Built here clean first time: 600 tests, 0
failures, 0 errors, then BUILD SUCCESSFUL for the APK.

All 47 remaining free, no-account chat providers now have a profile of their own, and the slice is closed: zero
catalogue entries that are chatbot, free/freemium and `loginRequired: false` still resolve to generic. Profiles 38 to
85; catalogue entries pointing at a real profile 38 to 85 of 171 (counted from the shipped files - the report said 84).
Still on generic: 86 entries, none in this slice - account-required chat tools, and the image/video/voice/music/
presentation/writing/research groups, where a transcript selector set is not what those pages need.

Same provenance discipline on all 47: hosts from the catalogue's own `freshUrl`, every selector the generic set
verbatim, `selectorsVerified: false`, and a `selectorSource` sentence saying exactly that. No model label, no invented
selector, no claim of testing.

**The count is no longer pinned by hand.** `ProfilePackTest` asserts the invariants that survived three packs - every
catalogue entry's `profileId` names a profile that exists, no free/no-account chatbot entry still resolves to generic,
and the asset holds at least 85 as a floor - and reads the exact number from the shipped JSON for its failure messages.
The last two rounds each cost a build cycle to a hand-typed count.

**Not verified:** every selector in these 47 (no page opened; a page using none of the generic hooks captures zero turns
and the app reports that, and the r277 healed-selector path records a working one on first use); that these 47 pages
are chat UIs at all - the catalogue says chatbot group and none was opened, and a few of the names (perchance, chub,
spicychat, janitor-ai, agnai-chat) are character or roleplay front-ends where the transcript may be shaped differently,
so the generic selectors may find turns or may not and the app will say which; that the 171 entries and 85 profiles
agree inside the app - the invariant is asserted against the two assets, and `getProfile` was not run; and the compile
itself beyond the test file and the two parsed assets.

**Deliberately not done:** the legacy DeepSeek branch (next round), the other 86 entries (a profile for an image
generator would be a different kind of profile), and no selector verification, which needs a real page.

## r291 — DeepSeek's second path is gone

Patch multiai-r291-deepseek on top of r290. 4 files, +22 -140. Built here after fixing three older tests: 600 tests, 0
failures, 0 errors, then BUILD SUCCESSFUL for the APK.

**One sentence for him:** DeepSeek's capture now goes through the page's own data layer - one reader in the app instead
of two copies of the same fetch - and the JSON parser is unchanged, so the transcript is the same one.

**What was removed.** In `buildSessionApiFetchScript`: the `isDeepSeek` host check, the `deepSeekMatch` id match, and
the whole 120-line branch (the `/api/v0/chat/history_messages` fetch, its headers, the `biz_code !== 0` check,
`dsSearchSources`, the `deepseek_history_messages` finish). The guard is now `if (!chatGptMatch && !claudeMatch)`.
`grep -rn deepSeekMatch app/src` returns nothing; `history_messages` survives only in `PageDataLayer` (the one reader)
and two comments.

**Proof nothing was orphaned.** `parseDeepSeekHistoryJson` still has its production caller at `PageDataLayer.kt:303`,
which runs when the mechanism is DEEPSEEK and returns the transcript with `tier = page_data` and
`dataLayerSource = "deepseek history_messages"`. The copy went; the original stayed.

**Six stale comments fixed**, each of which described the branch that no longer exists - a comment describing deleted
code is worse than no comment. `CompressionSettingsRepository`'s line about DeepSeek was left alone because it
describes the instant-provider endpoint, which is the data layer and still true.

**The DeepSeek path end to end now:** manual capture calls `readPageDataLayer` first; `buildReadScript("deepseek")`
installs the in-page reader with the page's own bearer; the status poll parses with `parseDeepSeekHistoryJson`
(unchanged: envelope, branch walk, REQUEST/RESPONSE/FILE fragments, THINK stripping, SEARCH citations); if the data
layer returns null (host mismatch, guest, non-200, oversized payload) the manual scroll capture runs, and the DOM
selectors for DeepSeek are still in `buildExtractionScript`. The session-API tier now answers `supported: false` for
DeepSeek, which is the intended shape.

**Against promptfold@b3a5b94** (MIT, `packages/core/src/capture/platforms/deepseek/deepseek-api.ts`): one reader, no
second path, which is the shape we now match. The difference kept on purpose: promptfold captures from its own
extension context, while this app reads in-page with the page's bearer and falls back to DOM scrolling, so a
signed-out DeepSeek session still yields a transcript.

**Three older tests I had to fix, and one assertion I rewrote for being wrong in kind:**
- `tier1FetchScriptAndTier2AstMarkdown...` asserted the script *contains* `/api/v0/chat/history_messages`; it now
  asserts the opposite, with the reason.
- `tier1FetchScriptSupportsGptGizmosShareWorkspacesAndDeepSeekBranches` asserted the branch's own markers
  (`current_message_id`, `ft !== 'SEARCH'`); both are now asserted absent, and the name says so.
- The agent's new assertion was `!fetchScript.lowercase().contains("deepseek")`. That is too strict and wrong in kind:
  the script may name the provider without reading it, so a blanket word test fails on a label and says nothing about
  whether a second fetch exists. It now checks the reader's own strings - `history_messages`, `dsSearchSources`,
  `cache_version=0`.

**Not verified:** the reader was not exercised against a live chat.deepseek.com page, and whether DeepSeek's endpoint
has moved since r278 was not re-checked (that string is untouched this round). The four files were balanced and read,
not compiled, until this build.

## r292 — the probe in front of the handoff

Patch multiai-r292-handoff-probe on top of r291. 5 files, +251, nothing removed, 6 new tests. Built here clean first
time: 606 tests, 0 failures, 0 errors (r291: 600), then BUILD SUCCESSFUL for the APK.

**One sentence for him:** before a brief goes to another tab, the app now says whether it can promise the brief fits -
and today the honest answer is that it cannot, so he taps once and it goes.

**It warns, never blocks.** `transferHandoffToTarget` is now a gate: it reads the brief's length, probes the target
page, then either shows the warning or starts the transfer. The warning is an AlertDialog after the target picker and
before the file-chooser prompt, with the probe's own sentence, "Hand over" and "Cancel". "Hand over" runs the old body
whole, carried in `PendingHandoffTransfer`. Nothing about the verdict can stop the transfer; it only decides whether he
taps first. Where the budget is unknown - every provider in the profile set, since no profile states a context size -
the sentence says so in words and shows no number.

**One verdict, one implementation.** `ContextProbe.handoffGate(...)` returns `HandoffGate(verdict, briefChars,
needsConfirmation, probeRan)`, and the verdict is `ContextProbe.fit`'s own return value carried through untouched; the
dialog prints `verdict.sentence`, so there is no second threshold, no second sentence and no second copy of the
four-chars-per-token arithmetic. A test runs four input pairs through both `fit` and `handoffGate` and asserts the
verdict and sentence are equal, so a future second calculation fails the suite.

**A probe failure is never a handoff failure.** The probe call is `runCatching{...}.getOrNull()`; on null the gate
returns `needsConfirmation = false, probeRan = false` and the transfer starts immediately - r291's flow unchanged. A
blank brief means no probe and no dialog. Pinned by a test.

**The fresh-chat case, which is the common one:** the receiving page has not loaded, so the app does not probe the page
in front of him and pretend it is the target. It calls the gate with `pageWillBeReplaced = true`, which uses
`ContextProbe.unknown` with the reason "the target opens a fresh chat", so nothing is claimed about the old page's model
or attachment input.

**Wired:** the single public entry, covering the target-picker tap and the automatic handoff after a compression.
**Not wired, deliberately:** `reinjectActiveHandoffBrief` (a retry into the same tab, where a dialog would stand between
him and the fix), and the second-opinion and broadcast paths (they send a question or an answer, not a brief).

**Three judgement calls, stated rather than hidden:** the auto-handoff after a compression now confirms too - that is
"not handed over silently" applied where the silence was most complete, but it is a behaviour change on an automated
path, and skipping the gate there is one line; there is no length threshold, so every handoff carrying a brief
confirms, because UNKNOWN is not FITS, and inventing a "long brief" count would be a number nothing supports; and the
measured length is the brief, not the final typed text (the transfer prompt adds a wrapper, and with in-page tools on a
preamble), which changes nothing today and should move to `promptText` when a page states a budget.

**Against aihub@521dd10** (GPL-3.0, the UI reference this app was rebuilt toward): its `AiService.kt:22-32` models a
service as name, url, category, pricing, privacy, loginRequired, bestFor, accentColor - no context budget, and no
handoff or brief concept anywhere in that tree. promptfold and ophel have no `contextWindow`/`maxContext` symbol
either. No keeper warns about a brief's fit before a handover, because none models a handover or a budget. What this app
does that they do not: it measures the page it is about to type into, says plainly when it cannot know the budget, and
still lets the transfer through. Cost is one tap; the benefit is that a brief that will be cut is never cut silently.

**Not verified:** the dialog has not been seen on a phone - its placement, its behaviour while the picker sheet is still
open, and its look at 360 dp; the probe itself has still never run against a live page for any provider (the script is
r286's, unchanged); and the "probe returned null, transfer starts" branch is proven by reading, not by a test, because
the ViewModel + WebView seam needs an instrumentation harness.

## r293 — the picker path, and a log that folds instead of forgetting

Patch multiai-r293-export-record on top of r292. 4 files, +315 -25, 5 new tests. Built here clean first time: 611
tests, 0 failures, 0 errors (r292: 606), then BUILD SUCCESSFUL for the APK.

**One sentence for him:** a transcript saved through Android's own Save dialog now shows up in the export history like
every other export, and that history stops growing forever - it keeps the newest 2000 records and says, on a line at the
top, how many older ones it folded and over what dates.

**The picker path is recorded.** Four sites wrote through `launchCreateMarkdownDocument` and recorded nothing; all four
now go through one private helper that builds the record at handover (file name, byte count from the same UTF-8 bytes,
provider label) and completes it where the picker answers, in `onMarkdownDocumentSaved`, which already received
saved / cancelled / error. saved becomes destination PICKER, state WRITTEN, with a note naming the picker as the
destination the app cannot see; failed becomes FAILED with a note saying nothing was saved; cancelled writes nothing,
because nothing left the app and recording a cancel as an export would be a lie in the other direction. The history
write is `runCatching` on Dispatchers.IO, so it can never break an export. One consequence named rather than hidden: the
transcript export already recorded its Downloads write through the exporter, so choosing a picker destination shows two
records - the Downloads copy and the picker copy - which is what actually happened.

**The log folds, it does not forget.** `ExportHistoryLog.MAX_RECORDS = 2000`. Why 2000: roughly 200 days at ten exports
a day, roughly 400 KB at 150-250 bytes a line - a file the app can read and rewrite in one pass on a phone. It counts
records rather than bytes because a byte cap would fold a thousand short records while keeping ten enormous ones. It
folds only past `MAX_RECORDS + COMPACT_SLACK` (2200), so a daily exporter rewrites about once a month instead of on every
export at the boundary, and lands back on exactly 2000. The oldest are folded, not dropped: the first line becomes a
`folded` object with the count, the oldest and newest dates it covered, and the cap, and a note saying their count and
range are kept while their lines are not. Parsing reads that line as `FoldedSummary`, counts it neither as a record nor
as unreadable, a second fold adds to the count and widens the range, and the summary says it out loud. The rewrite goes
to `export_history.jsonl.tmp` and is renamed over the log, so a death mid-rewrite leaves the old log intact; if the
rename fails it falls back to an in-place write, and if compaction fails entirely the append that triggered it still
stands - the log stays over the cap rather than losing a record. The public mirror reads the same file, so the two
copies cannot disagree.

**Against the ledger:** no keeper keeps a record of what it exported, so there is nothing to compare the recording
against - aihub (GPL-3.0) has no export log, promptfold (MIT) has none, and chatgpt-exporter's jsonl hits are its Tavern
export format, the file it writes rather than a log of writes. The nearest thing in kind is log rotation, and the
difference that matters is the choice at the cap: the usual pattern deletes the oldest lines, which is what makes a log
lie about its own history. This one folds them into a stated count and date range in the same file.

**Not verified:** the ViewModel wiring (helper, pending record, three-way branch) is proven by reading, not by a test,
because `BrowserViewModel` needs an Android harness; the store's compaction has no test either, since it touches Context
and filesDir - the fold itself (compact, parse, summarize) is tested and the temp-file rename on a real filesystem is
not; and a picker save was not exercised on a device, so "the callback fires with saved = true after a real write" is
existing behaviour assumed, not re-measured. 2000 and 200 are a judgement call, not a measurement of this app's usage,
and each fold line keeps the cap it was written with.

## r294 — broadcast gets a clock

Patch multiai-r294-broadcast-deadline on top of r293. 3 files, +227 -18, 4 new tests. Built here clean first time: 615
tests, 0 failures, 0 errors (r293: 611), then BUILD SUCCESSFUL for the APK.

**One sentence for him:** a broadcast now has ten minutes to finish, and when it runs out it still writes the document -
the providers it never reached say they were not asked, the ones still answering keep whatever had arrived, and nothing
that already came back is thrown away.

**At the deadline, three outcomes, all visible:** NOT_SENT for a provider the run broke out before asking, TIMED_OUT for
one that was asked and was still working, and the r285 states (ANSWERED / EMPTY / FAILED) unchanged. TIMED_OUT is a new
state because it is a different fact: NOT_SENT means never asked, EMPTY means it answered with nothing, TIMED_OUT means
the app ran out of time to hear it. An answer that arrived before the deadline is kept - the timeout branch carries the
partial answer through, so it is filed under its provider rather than dropped with the clock. The document states the
cap too, and `summaryLine()` keeps its r285 shape so nothing that read it breaks.

**The number, one place:** `Broadcast.DEADLINE_MS = 10 * 60 * 1000L`, with its reasoning in the KDoc and labelled as a
judgement call. Ten minutes for a loop that asks one provider at a time: a provider that answers usually takes under
two, and one that never answers already gives up at its own 90-second read timeout, so five or six providers fit before
the global cap matters. What it bounds is the sum - without it, five silent providers are seven and a half minutes of a
document that says nothing. The loop reads the constant once and derives both per-step budgets from it, so a provider
that burns the budget in its send leaves nothing for its read.

**Where the deadline cannot be enforced, stated rather than pretended:** cancellation needs a suspension point, so a step
that blocks its thread (synchronous IO, a latch awaiting a callback that never fires) is not interruptible and the
deadline slips past for that provider - the loop then stops at the next check, so the run still ends, but the document
can arrive late by however long that call took; the question's own read happens before the clock starts; the document
write happens after the loop, uncapped; and a provider that hits its own 90-second timeout is EMPTY rather than
TIMED_OUT, deliberately, because that timeout is a fact about the provider and labelling it as the broadcast's deadline
would be wrong.

**Against the ledger:** no keeper fans one question into several live provider tabs. The two nearest shapes differ in
kind - ophel's "broadcast" is an event bus telling listeners a page changed, and promptfold's parallel work is a worker
pool where every worker returns or the promise rejects. The property this round adds is not the timeout (every HTTP
client has one) but that the result accounts for the clock: a run that ran out of time still produces a document in
which every provider asked has a section and the ones never reached say they were not asked. A worker pool that times
out rejects and produces nothing; an event bus has no result at all.

**Not verified:** the four new tests prove the attribution and the document for a run that stopped at its limit, given
that it stopped; nothing tests the loop's clock arithmetic or its `withTimeoutOrNull` calls (the ViewModel needs an
Android harness), so "a send that overruns is cut and recorded as TIMED_OUT" is proven by reading, not by a test; and no
real broadcast was run, so the deadline has not been seen firing on a device, and the 90-second and "under two minutes"
figures are the code's own constants rather than measurements.

## r295 — bulk export asks which chats

Patch multiai-r295-bulk-selection on top of r294. 7 files (2 new), +521 -18, 11 new tests. Built here after one fix: 626
tests, 0 failures, 0 errors (r294: 615), then BUILD SUCCESSFUL for the APK.

**One sentence for him:** the bulk export now opens a list of his saved chats with a box next to each one, everything
checked to start with, the count of what is checked beside the button, and the archive says how many of how many it
holds.

**Selection is a filter over the same builder.** One gather, and it did not move: `exportAllTranscripts()` still reads
the rows and each stored file; the gathered list is held once in the ViewModel, the sheet's rows are built from it, and
the export is `BulkExportSelection.selectedItems(items, selected)` handed to the same `buildArchive`. `BulkExport`
learned no new way to gather - `availableCount` is the only addition to its signature - and `confirmBulkExport` does not
touch the database or the filesystem again, so the archive cannot contain a conversation the sheet never showed or miss
one it did. Candidates live in the ViewModel rather than UI state because a row is a few strings and a conversation is
its whole Markdown, and the ViewModel survives rotation.

**Nothing unchecked is exported, and the archive says so.** An empty selection refuses with a sentence instead of writing
an empty zip. The manifest gains `available_count` and `selection_is_partial`; `conversation_count` keeps its meaning
(what is in the archive); the README says "Conversations: 2 of 5 stored (a selection, not the whole library)" when
partial and "every conversation this app had stored" when not; and the snackbar and the `BULK_EXPORT` diagnostic say
"N of M" too. A partial archive cannot read as complete after it leaves the app.

**The list is honest.** A conversation whose stored file could not be read used to become `markdown = ""`, which
`assess` filed as "the stored transcript file is empty" - true of an empty file, false of an unreadable one.
`BulkExportItem` gains `readError: String?`; the gather records the exception message instead of swallowing it;
`assess(..., readError)` returns UNKNOWN with "the stored file could not be read: <reason>", so the manifest carries the
truth as well as the screen; the row keeps its place and shows the reason in the error colour. Never hidden, never shown
as an empty chat.

**Row model in pure Kotlin** - no Android, no Compose, no filesystem, no clock - with rows, allSelected, toggle,
selectAllOrNone, allChecked, selectedItems, countLine and humanSize all tested directly, the way `ChatImageLayout`'s
geometry was. The screen is a ModalBottomSheet: title, count line, Select all with its own checkbox, one row per
conversation, and a button reading "Export 3 of 7" beside Cancel.

**Against chatgpt-exporter@84952cf** (MIT), the only keeper with a real selection UI for a multi-conversation export:
`src/ui/ExportDialog.tsx` has the same shape - a select-all checkbox, a per-conversation checkbox labelled with the
title, a counter - so the list, the select-all and the counter are not invented here. What differs: its selection is over
conversations it is about to fetch from an API, so every row is equally exportable, while ours is over files already on
disk where a row can fail to read, so a row carries a completeness verdict and a read failure and both reach the
manifest; and its counts live on the screen, while ours are written into the archive, so a partial export says so to
someone who never saw the screen.

**Not verified:** the sheet has not been seen - its height with many rows, whether long Arabic titles read well at 360 dp
(the title is `maxLines = 2` with no explicit overflow, so a long title clips), whether the checkbox and the row's own tap
target fight each other (both call the same toggle, which is intended, but a double-toggle from one tap is the kind of
thing only a device shows), and the error colour's contrast on the dark theme. The row list is a scrolling Column rather
than a LazyColumn, so it composes every row at once - fine for the tens of conversations this app holds, not for
thousands. `humanSize` uses `String.format`, which follows the device locale, so an Arabic-locale phone may render the
decimal separator differently - cosmetic, untested.

**My fix during the build:** the ViewModel called `BulkExportSelectionState` without importing it from
`com.multiai.browser.model`, so the file did not compile.

## r296 — a captured table is a table

Patch multiai-r296-table-pipes on top of r295. 2 files (1 new test), +227 -2, 7 new tests. Built here after one test
fix: 633 tests, 0 failures, 0 errors (r295: 626), then BUILD SUCCESSFUL for the APK.

**One sentence for him:** a table captured from a page now arrives as a table instead of a run of cell text, because the
page script writes it as pipe lines - and everything that already came out right comes out exactly as before.

**Where the gap actually was, verified rather than assumed.** Reading the page script found two converters, not one.
The rich walker's `walkTable` already emitted the right shape - header row, `| --- |` separator, body rows, with pipes in
cells escaped - and this round does not touch it. The flattening path used by the Gemini shadow-DOM fallback read
`textContent`, every cell run together with no pipes, so `classifyTextBlocks` correctly called that text: it was text.
The fix is in the converter that flattens, which is where the shape is decided; the classifier's rule is untouched.

**Two functions added** next to `getShadowText`: `serializeTableToPipes` turns a real `<table>` into pipe lines, and
`flattenWithTables` replaces every table in a subtree with its pipe form - no table in the subtree means it is exactly
`getShadowText`, so nothing else about that fallback changes.

**The awkward cases are decisions, not chances:** header row only when the first row actually holds a `th`; no header
means an empty header row rather than promoting the first data row, because promoting it would claim those cells are
labels; a pipe inside a cell is escaped so the columns do not shift; a merged cell (colspan/rowspan) makes the whole
table text, because a pipe grid cannot place a span without inventing cells; a table inside a list item stays part of
the list block - content kept, type list - pinned by a test so it is a decision; a short row is padded; a newline inside
a cell collapses to a space.

**What must not change, pinned:** a mixed turn of paragraph, list, fenced kotlin code, blockquote, `$$` math and a line
with inline `$x$` goes through `splitMarkdownIntoSegments` - the production entry - and the test asserts the exact type
sequence and each block's exact content, including the code language and the untouched `$x`.

**What was actually run, not just written:** the serializer was extracted and executed under Node with a stub DOM, and
its output is quoted in the report verbatim for the header, no-header, pipe, merged (empty), short-row and newline cases.
**Not run:** `flattenWithTables` itself (it needs a real DOM), the Gemini fallback end to end (it needs a signed-in page
and the incremental state), and a table inside a shadow root, which is not converted by this change and still returns
the shadow text exactly as before.

**My fix during the build:** the new test expected a math block's content without its `$$` fences. The rule the app
already ships - and `RichBlocksTest` already pins - is that a block is the source text unchanged, so the test was wrong
and now expects the fences.

**Against promptfold@b3a5b949** (MIT): it keeps a table as a table rather than prose, and its conformance suite asserts
per platform that the same conversation's table and code reach the brief. What differs is the failure policy: promptfold
works from a rich walker on the page's own markup, while this app has two converters and the flattening one had no table
notion at all. The fix keeps that split - a small serializer on the flattening path rather than rewriting it into the
rich walker - because the rich walker needs state the flattening path does not have, and rewriting it would have risked
the blocks the pinned test protects.

## r297 — the outline has a cap, and says so

Patch multiai-r297-outline-cap on top of r296. 3 files, +202 -5, 6 new tests. Built here clean first time: 639 tests, 0
failures, 0 errors (r296: 633), then BUILD SUCCESSFUL for the APK.

**One sentence for him:** a long answer's outline now stops at forty entries instead of growing with the answer, and it
says on its own line that it shows forty of how many - with every question and heading kept first, because those are the
lines he navigates by.

**The cap:** `ConversationOutlineBuilder.ENTRY_LIMIT = 40`, reasoning in the KDoc and named as a judgement call. An entry
is one line of roughly 40-90 characters, so forty is about two screens of a phone list: long enough for a real answer's
skeleton, short enough that a reader scans it instead of reading it, and the point where an outline stops being a
navigation aid and becomes a second copy of the transcript. It counts entries, not characters, because an entry is what a
reader jumps to.

**What is kept:** questions and headings first in transcript order, then the blocks in transcript order, until the cap -
and the kept set is returned in transcript order, because an outline out of order is not an outline. When the questions
and headings alone exceed the cap, the first of them are kept and the outline says that is what happened.
`OutlineEntry.isNavigating` is the one place that decides which kinds are navigation kinds.

**It never reads as complete.** `ConversationOutline` gains `totalEntries` and `capMode` (NONE, NAVIGATING_FIRST,
NAVIGATING_ONLY), plus `isCapped` and `capLine`, with two different sentences because "first 40" would be wrong when the
kept entries were chosen by kind. The coverage sentence appends that the outline is capped and lists the shape rather
than every block - a capped outline that said only "covers all 12 turns" would be true about the turns and misleading
about the outline. The document's front matter gains `outline_entries_total` when capped, so a reader counting lines
cannot mistake a capped outline for a short conversation.

**What did not change:** for an outline under the cap, `select` returns the list untouched, `capMode` is NONE, `capLine`
is null, and the coverage sentence is byte-for-byte what r282 wrote. `coverageOf` keeps its two-argument form, so every
existing caller reads the same.

**Against ophel@cc7decd** (GPL-3.0, `src/adapters/deepseek-history-outline.ts`), where the outline's approach came from:
that file has no cap at all - no limit, no slice, no MAX constant - and the other five adapters in the directory follow
the same shape. The difference is not in the outline but in the decision: ophel's outline is a view that scrolls, where
length costs nothing but screen, while this app's outline is also written into the document and carried into the brief,
where every line competes with the transcript itself. And unlike a scrolling view it has to tell the reader what it left
out, which is why the numbers are on the page rather than implied by the scroll position.

**Not verified:** nothing tests rendering beyond string containment and a capped outline has not been seen on a phone, so
how a 40-entry outline plus its cap line reads at 360 dp is unverified. The 40 is a judgement, not a measurement - how
many entries a typical answer produces was not counted, so if real conversations sit under 40 the cap will rarely
appear, and if they sit far above it 40 may be too tight: one constant, one line to change, and old documents keep the
numbers they were written with. One flagged inconsistency left alone on purpose: `summaryLine()` on a capped outline
counts kept entries while the coverage sentence counts turns, which is correct but could read as a contradiction;
changing it would make the line describe something other than the outline it heads.

## r298 — pack 4: the chat tools that need an account

Patch multiai-r298-pack4 on top of r297. 3 files (2 assets, 1 test), +1858 -55, 2 new tests. Built here clean first time:
641 tests, 0 failures, 0 errors (r297: 639), then BUILD SUCCESSFUL for the APK.

**One sentence for him:** every chat tool in the catalogue now has its own profile, including the fifty-three that need an
account - so none of them is scraped with the "any other site" fallback any more.

**How many, and what is left.** 53 profiles added, 85 to 138; chatbot entries on generic went 53 to 0. The 33 still on
generic now split into two groups that mean different things: 20 with no transcript to capture (research assistant,
music, writing, presentation, image, voice, video) - where a profile would be a lie, and which should stop being called
"still generic" and start being called "no transcript to capture" - and 13 that could have a profile and have not had one
written (musely-ai, newly, google-labs, freebuff, pi, phind, v0, cerebras, felo, liner, copilot-gh, deepl-translator,
maestra-live-translate). A new test enforces the split against the shipped files: an entry may stay on generic only if its
group is one of those seven or it is one of those thirteen.

**Provenance, same as packs 1-3:** hosts from the catalogue's own `freshUrl` with `www.` stripped, every selector field
copied verbatim from the generic profile, `selectorsVerified: false` with a source line saying it was not checked against
a live page, and each entry's `profileId` naming its own id. The 53 are appended sorted by host specificity, so a broad
host in this pack cannot shadow a narrow one in the same pack.

**One overlap, stated:** `google-ai-studio`'s host is `aistudio.google.com`, and the existing gemini profile already
claims that host. Profiles match in file order and gemini comes first, so on AI Studio the app keeps using gemini's
verified selectors and the new entry is not reached. It was left in rather than dropped: narrowing a verified profile's
host list on the strength of a catalogue host nobody opened would be the wrong trade.

**Tests:** the 53 ids join `everyPack`, so the three r288 invariants now cover 138 profiles; the count floor moves to 138
with the comment saying the number comes from the shipped asset; and two new tests pin the split (33 = 20 + 13) and the
"no chat tool left on generic" assertion, printing the offenders if it ever fails.

**Against aihub@521dd10** (GPL-3.0), the catalogue's own source: its `AiService` carries name, url, category, pricing,
privacy, loginRequired, bestFor, accentColor - and nothing about how to read a page. It can say "this tool needs a login";
it has no per-provider selectors at all. What this app does that it does not: a selector set per provider, with the
unopened ones marked. The difference that matters here is the honest middle state - a profile that exists, reads better
than a blind guess about which element is a turn, and still admits it was not checked. A pack that claimed verification
would be worse than the generic profile, because it would look tested.

**Not verified:** not one of the 53 selectors was checked against a live page - that is the point of the marking, but
plainly: these profiles narrow the host match rather than improve the read, so a provider whose turns the generic set
does not match still captures nothing, the difference being that it is now attributed to its own profile. The host
strings are the catalogue's, not measured, so a `freshUrl` that redirects elsewhere will not match and the entry falls
back through `getProfile`'s id lookup. The split in point 1 is the catalogue's own group values - the tools were not
opened to check that reddit is really a chat tool or that every research assistant really has no conversation.

**One correction the agent sent afterwards:** it typed "wooozlit" in its message; the catalogue id is "woozlit". The
report and the shipped JSON have it right, and the file is the authority.

## r299 — pack 5, and the provider slice closes

Patch multiai-r299-pack5 on top of r298. 3 files (2 assets, 1 test), +400 -26. Built here clean first time: 641 tests, 0
failures, 0 errors (test count unchanged: one test was replaced, none added), then BUILD SUCCESSFUL for the APK.

**One sentence for him:** the last eleven chat tools without a profile now have one, and the only entries still on the
"any other site" fallback are the ones with no conversation to read at all - which now includes the two translators,
because a translation box is not a chat.

**What got a pack:** 11 profiles, 138 to 149 - musely-ai, newly, google-labs, freebuff, pi, phind, v0, cerebras, felo,
liner, copilot-gh. **What did not, and why:** deepl-translator is a source box and a result box with no turns and no
roles; maestra-live-translate is a live captioning workspace producing a caption stream, not a conversation with a user
turn and an assistant turn. A profile for either would only have narrowed the host match, so the cost of adding them is
near zero while the cost of the wrong label is that the next round reads "translator: covered" and stops looking. They
moved to the no-transcript group. One caveat not hidden: Maestra's live captions are readable text of a real session -
capturing a meeting transcript would be a different feature with a different model (speakers, timestamps, no assistant
role), not a chat profile, and the page was not opened to settle whether it keeps one.

**What is left, exactly:** 22 entries on generic, every one in a group with no transcript to capture - research
assistant 6, music 3, writing 3, presentation 3, image 3, translator 2, voice 1, video 1. The test says it rather than the
report: `everyEntryStillOnTheGenericProfileHasNoTranscriptToCapture` asserts the count, that every remaining generic
entry's group is in the no-transcript set, and that the two translators are among them rather than in a pack. The r298
"named remainder" list is gone because it is empty.

**Provenance:** hosts from the catalogue's own `freshUrl` with `www.` stripped, every selector field copied verbatim from
the generic profile, `selectorsVerified: false` with a source line, each entry's `profileId` naming its own id, appended
sorted by host specificity, and no host in this pack overlaps an existing profile's host (checked before writing).

**One host is broader than its tool:** copilot-gh's `freshUrl` is `github.com/copilot`, so its host pattern is
`github.com`, which matches every GitHub page. The practical effect is small (the selectors are the generic set, so a
GitHub page reads exactly as before) but the attribution changes - a GitHub page is now labelled copilot-gh rather than
generic. `hostPatterns` match hosts, not paths, so there is no narrower pattern to write without inventing one; flagged,
not worked around.

**Against aihub@521dd10** (GPL-3.0), unchanged from r298: its `AiService` has no per-provider selectors at all - every
tool is a link to open. The distinction this round adds is one aihub cannot express: a tool with no conversation to read
is a different thing from a tool nobody has written selectors for yet, and the data now says which is which instead of
leaving both on the fallback.

**Not verified:** not one of the 11 selectors was checked against a live page - these profiles narrow the host match, they
do not improve the read; the translator decision rests on the catalogue's `bestFor`, not on the pages; copilot-gh claims
all of github.com, unfixed because a path is not something `hostPatterns` can express; and the group values are the
catalogue's own, so whether liner is really a chat tool was not checked by opening it.

---

## r300 - attachments are recorded where the fact is known

**State:** r299. 641 tests.

**Why:** a conversation in which he attached a file read as if the file never existed. The transcript, the document
and the archive all stayed silent about it, and silence is not distinguishable from "no file" to whoever reads it later.

**Did:** `AttachmentRecord` (fileName, attached, method, providerLabel, atMs, turn) with one `sentence`; `AttachmentLog`
with a `recorded` flag so absence of a record is not a record of absence. `attachMarkdownWithRotation` now writes a
record at both of its real endings: `landed(...)` on the branch where the file's name appeared, `didNotLand(...)` after
all three ways were tried and the name never did. The document prints the record under its turn and in a `##
Attachments` section, plus `attachments_recorded` / `attachments_landed` / `attachments_not_landed` in the front
matter; the archive manifest carries `attachments_recorded` and an `attachments` array without touching the stored
Markdown. Eleven new tests, 652 total.

**Decided:** the record is written where the rotation decides, never inferred from the transcript afterwards - a
conversation that talks about a file did not attach one. `attached` is the page's answer, so the r276 rule that a page
which never shows the name produces "did not land" survives into the record instead of being rounded up. Every path
with no log - a conversation loaded from the database, one captured before this round, the whole bulk export -
defaults to `NOT_RECORDED`, never to "looked and found nothing".

**Not done / not verified:** the log is in memory only, so it does not survive a process death and the bulk export
always writes `attachments_recorded: false`; persisting it needs a column and a Room migration, a round of its own. The
image export builds its facts without the log, so an image shows no attachments. The early return when a file cannot be
read writes no record because nothing was dispatched. Nothing tests the rotation writing the record - that needs a
WebView and a page - so it rests on reading the one function that does it. No document with a real attachment has been
seen on a device, so where the "> Attachment:" line and the section land is unverified visually.

---

## r301 - math is rendered where it is read, and the TeX is kept

**State:** r300. 652 tests.

**Why:** the transcript keeps TeX and every surface printed it raw, so an answer with an integral reached the document and the
image as a wall of backslashes.

**Did:** `data/export/MathRender.kt`, pure Kotlin, no dependency: `render(tex)` -> `MathRenderResult(display, supported,
reason)` covering fractions, roots (index 2 and 3), powers and indices, sums/products/integrals with limits, Greek, operators,
sets and logic, delimiters, simple matrices and cases, spacing; `renderInlineInText` converts `$...$` only when the run carries
a TeX marker. The document and `ChatImageLayout` render through it; the subset label goes into the front matter as
`math_rendering:`; an unsupported construct keeps its TeX and gets a `> Math not converted (<reason>)` line. Eighteen new
tests, 670 total.

**Decided:** rendering is a display decision, not a replacement. My fix to the patch: it dropped the page's TeX from the
document once converted, which broke r279's promise that a kept document still carries what the page said and the older
MathBlocksTest with it - so a turn with converted math now prints the rendered form and then the original TeX under one line
saying why it is there. Second fix: the patch's own test expected `((x+1))/(2)` for `\frac{x+1}{2}`; the converter emits
`(x+1)/(2)` and that is the correct one, so the test was wrong, not the code.

**Not done / not verified:** the reader list and the stored Markdown are deliberately not rendered - the preview line still
shows TeX, and the saved file is byte for byte what was stored. The image path is wired but untested (no fixture), so "the
image shows rendered math" rests on reading two lines. Nothing has been seen on a device, so how the Unicode superscripts sit
at 360dp is unverified, and the subset is a judgement about what AI answers contain, not a census of real traffic.

---

## r302 - the attachment record survives the app

**State:** r301. 670 tests.

**Why:** r300's log lived in memory, so it died with the process and the bulk export always wrote attachments_recorded:false - a
reader could not tell "no files" from "we did not look", which is the distinction r300 existed to make.

**Did:** `data/export/AttachmentSidecar.kt`: `<transcript file>.attachments.jsonl`, one JSON object per line, written beside the
saved Markdown - read-modify-write into `.tmp` then renamed, so a process death leaves the previous sidecar intact. Written at
the transcript save, the document save, and on a new record when the conversation is already on disk. The bulk export reads it
back into each item and writes the real records into the manifest, with three not-recorded cases kept apart and a stated
reason for each: no sidecar, unreadable sidecar, sidecar with a bad line (good records kept, bad lines counted). Twelve new
tests, 682 total.

**Decided:** a sidecar rather than a column or a Markdown header, because the archive's conversation files must stay byte for
byte what was stored (r279) and a header would make a record indistinguishable from conversation content. My fix to the patch:
the "no record was kept" paragraph was wrapped across four blockquote lines, which broke the sentence an older test pins and
would break any reader quoting it, so it is one line now.

**Not done / not verified:** only the two save sites write a sidecar; the merge, published-raw and the two compression insert
paths do not, so a conversation saved only through those says "not recorded" - named, not hidden. The image export still
ignores the log. Nothing prunes sidecars, so a deleted transcript leaves its sidecar behind. The tests use a real temporary
directory, so read/write/rename is exercised - but not on Android's filesystem, where a cross-mount rename behaves differently
and the in-place fallback is untested. The ViewModel wiring is proven by reading, not by a test. No sidecar and no
bulk-export-read have been seen on a device.

---

## r303 - the saved-chats row says what the conversation says

**State:** r302. 682 tests.

**Why:** the archive row showed provider, hop, date, message count and three buttons, and nothing of the conversation. `previewText`
had been written to the database for months and no composable ever read it - so the only place a saved conversation could be
recognised showed no content at all.

**Did:** `data/export/PreviewLine.kt`: `of(text)` renders inline math and `$$...$$` blocks through the r301 converter and cuts
the result to 140 characters counted after rendering, at the last space, ending in "..." - the same marker
`ConversationOutlineBuilder.truncate` uses. `BrowserScreen.kt` shows it in `SavedBriefsArchiveDialog` at `maxLines = 2`. The
stored `previewText` is not written back. Ten new tests, 692 total.

**Decided:** one converter, no second copy - a test asserts the row's output equals the document's for the same input. The cut
counts after rendering, because conversion changes length in both directions. A construct outside the subset keeps its TeX in
the row with no reason line, since a row has no room for one and the document carries it (r301).

**Not done / not verified:** the row is untested and unseen - no device, so how a 140-character line at maxLines = 2 sits
between the date and three buttons at 360dp is unverified, and the dialog's fixed `heightIn(max = 360.dp)` means fewer
conversations fit before scrolling, so the budget may need lowering. `previewText` holds the first ~500 characters of the
capture, so many rows will begin with the transcript header rather than the first turn; it was not stripped, because what a
preview is belongs to whoever decides the row's content next.

---

## r304 - the preview row stops showing the header

**State:** r303. 692 tests.

**Why:** `previewText` is the head of a file that begins with the capture header, so most rows opened with `# title` and
`> source` instead of the first thing anyone said - and a row exists to let someone recognise a conversation.

**Did:** `PreviewLine.stripCaptureHeader` in two steps: is this a header at all (first line a `# ` heading and one of the next
twenty lines carries the header's own signature), and how far the cut goes (line by line while the line is header grammar - a
`# ` heading, a `> ` quote, a `- **...**` field, a blank, a `---` separator). A truncated header stops at its last header line
with the partial conversation line kept. `PreviewLine.HEADER_ONLY` is returned when the strip leaves nothing. Nine new tests,
701 total.

**Decided:** the strip is a display cut at the row and nothing writes back - a test builds a document from the same
conversation and asserts the `# title` line is still there. A conversation that merely begins with a heading has no signature
line, so it is left completely alone. The 140 budget was not moved; a test pins the constant so a later round cannot change it
by accident.

**My fix:** the patch returned `HEADER_ONLY` for any blank body, so an empty preview said "only the transcript header was
stored" - an older test caught it. `HEADER_ONLY` now requires that a header was actually stripped; a blank input stays blank.

**Not done / not verified:** the tests copy the header shape from `formatTranscriptHeader` instead of calling it, so a header
grammar change would need them updated with it and no test uses a real generated header. The row is unseen at 360dp, so how a
stripped preview reads, and whether `**User**` at the start is the right thing to show, are unverified.

---

## r305 - the image is tested, and it carries the attachments

**State:** r304. 701 tests.

**Why:** r301 wired math into `ChatImageLayout` and said it was proven by reading two lines, not by a test - the weakest link in
that patch. And the image export still built its facts without the attachment log, so a picture of a conversation never showed
the files it carried, while the document did.

**Did:** five tests over `ChatImageLayout.layout` reading the rows back: rendered math present and no `\frac` anywhere, an
unsupported construct kept as TeX with no "not converted" row, a landed file drawn under its turn, a failed file drawn as "did
not land" with a test that fails if it ever gets the success wording, and a conversation with no record drawing no attachment
row and making no claim. `saveActiveChatAsImage` now builds its facts with `attachments = attachmentLogFor(tabId)`, the same
wiring the document got in r300; the rows print `AttachmentRecord.sentence`, the same string the document prints. 706 tests.

**Decided:** the image draws the same sentence the document prints so the two surfaces cannot drift apart in wording. What the
image still cannot say, and does not pretend to: an unsupported construct's reason (no room under a formula - the TeX stays,
the reason lives in the document), records with no turn (turn 0, from the banner re-attach - they are in the document's
section and the manifest), and the "no record was kept" sentence (a test asserts the image does not make the stronger claim).

**Not done / not verified:** the tests check the rows the renderer is handed, not the pixels it draws - whether an Attachment
line fits the page width, wraps where it should, and how it sits next to a rendered formula at the default style are unverified
and need a device. The ViewModel wiring is proven by reading and by the compile, not by a test. The image draws attachment rows
above the turn's text; that ordering is a choice, not a measurement.

---

## r306 - every save path writes the sidecar

**State:** r305. 706 tests.

**Why:** r302 wired the sidecar at two save sites and the app has five, so a conversation saved by a merge or by a compression
said "not recorded" for attachments that did happen - the label was lying about what the app knew.

**Did:** enumerated the save sites from the code (`transcriptDao.insert|upsert|update` plus the one place a path is set without
an insert, which is not a save): the transcript save and the document save already wrote; the merge, and both paths of
`runExtractAndCompress`, now write. A merge needed more than a call - `AttachmentSidecar.merge(paths)` keeps every record from
both sources, drops turn numbers to 0 because the merge renumbers turns, keeps `recorded = true` when any source was read, and
keeps an unreadable source's reason instead of swallowing it. Four new JVM tests on the merge, 710 total.

**Decided:** a missing log never becomes an empty one on any path - `persistAttachmentSidecar` writes nothing when the tab has no
log (reads back as NOT_RECORDED), and writes the file with `recorded = true` and zero records when the app did look. Two
sentences, two flags, on every path including the merge.

**Not done / not verified:** the four call sites and `writeMergedAttachmentSidecar` live in BrowserViewModel, which needs an
Android harness, so they are proven by reading, not by a test. A merged conversation's attachment lines all land in the
document's ## Attachments section (turn 0), which is a judgement nobody has seen rendered. Both compression paths write the
sidecar before the insert, so a failed insert leaves a stray small file that nothing reads - a real ordering consequence, not
reordered.

---

## r307 - the header tests call the writer

**State:** r306. 710 tests. App code unchanged this round.

**Why:** r304's tests built their own header string from the shape of `formatTranscriptHeader`, which made them unable to fail: change
the grammar and the strip stops working while the tests keep passing on the copy.

**Did:** `PreviewLineTest` now calls `TranscriptExtractor.formatTranscriptHeader(...)` for the header it feeds the row, asserts the
writer's side of the contract (still a `# ` heading, still `- **Provider**:` or `> **Note:**`), asserts the strip's side on a real
generated header, and runs all three variants the writer can emit. `formatTranscriptHeader` is a pure function, so no harness was
needed and no output is copied. Two new tests, 712 total.

**Decided:** the header format was not touched; the patch is one test file.

**Verified by me, not by the agent:** I disabled the strip (`stripped = null`) and ran the class - seven tests went red, including
both new ones, then I restored the file and the full suite came back green at 712. The agent had said it could not show that red.

**Not done / not verified:** a header generated with `selectorVersion` set (the writer emits a `- **Selectors**:` line then) is
covered by inspection of the strip's `- **` grammar, not by a variant, because that parameter is not part of the live capture
path today. The APK is byte-identical to r306's (md5 7db71e86947171b4894ee0118817e882) because no app code changed.

---

## r308 - the attachment record gets a lifecycle

**State:** r307. 712 tests.

**Why:** nothing deleted a sidecar, and four of the five save sites wrote the record before the insert, so a failed save could
leave a record for a conversation that never existed.

**Did:** the delete site did not exist at all - `ChatTranscriptDao.deleteById` had no caller and the archive offered no delete,
so a saved conversation could not leave the app. `BrowserViewModel.deleteSavedConversation` now deletes the row, clears the tab's
saved path, drops the conversation from an open bulk-export selection, then deletes the sidecar - row first, record second,
which is the reverse of the save order. All five save sites now write the record after the insert. `AttachmentSidecar.delete`
takes `conversationRowDeleted` and refuses to touch the file when it is false. Six new tests, 718 total.

**Decided:** no sweep. Every reader takes its path from a row, nothing enumerates the folder, so an orphan cannot be surfaced and
a sweep could only risk deleting a record whose conversation exists - which cannot be rebuilt. The Markdown is not deleted with
the row: it is the document he may have exported, and removing a row from the app's index must not reach outside it.

**My fix:** the patch left the insert block's value as the sidecar write, so the caller got Unit where it expected the new row's
id - two compile errors at the call sites. The block now returns `rowId`.

**Not done / not verified:** the order (row then record) is code order proven by reading, not by a test - moving the write back
above the insert at any site leaves the suite green, which is the gap this round names. The delete button and its confirmation
have not been seen rendered. A process death between the two deletes leaves one orphan, and
`fallbackToDestructiveMigrationOnDowngrade` wipes every row without touching a sidecar, which makes every record an orphan at
once; nothing reads them, so neither is a wrong claim.

---

## r309 - a record needs a row, as a value

**State:** r308. 718 tests.

**Why:** "row first, record second" was a comment and a convention. Reverse the two lines and nothing in the tree went red.

**Did:** `SavedConversationRow` is a class with a private constructor; the only way to make one is `afterInsert(rowId, path)`, which
returns null for a non-positive id or a blank path. `ConversationSave.insertThenRecord` is the one place a row and its record are
written: it runs the site's insert, builds the row from the id the insert returned, then hands it to the site's record write, and
returns the id. Both writers (`AttachmentSidecar.append`, `write`) now take the row instead of a path and no path-taking overload
remains. All five save sites are one call each. Five new tests in ConversationSaveTest, 723 total.

**Decided:** the delete keeps taking a path and its guard, not a row - when a record is deleted the row is already gone, so a
row-exists token would be the wrong thing to demand.

**Not done / not verified:** nothing in Kotlin proves an id came from a database, so `afterInsert(1L, path)` above an insert still
compiles and the suite stays green - the type makes that deliberate rather than accidental, which is the honest limit. A site
passing the wrong path to the helper would be green too; all five were checked against their entities by reading. `inline` on
`insertThenRecord` is what lets each site keep its suspending insert in its own coroutine context - unverified until compiled.

---

## r310 - the capture selectors are a table

**State:** r309. 723 tests.

**Why:** COMPARISON-MAP row 1. The selectors the capture watches a page with were string literals inside the injected script,
so a provider redesign meant editing a 5,583-line Kotlin file.

**What was already there:** `SelectorVersion`/`SelectorVersioning` existed, `buildExtractionScript` and
`buildManualCaptureScript` already resolved "newest row that matches the page", and all 149 profiles shipped `versions: 0` - the
mechanism was built and never used. The live gap was the capture path: its turn and scroll-root selectors were literals even
though the function took a profile. Two other builders still hold literals and have no caller in `app/src/main`.

**Did:** `CaptureSelectors` is one generation of a provider's capture contract; `CaptureSelectors.SHIPPED` is the exact string
that was inline. The script now takes the table, emits it as `capture` plus the profile's `captureVersions`, and resolves on the
page the same way the extraction path does, falling back to the baseline when no row matches. Entries live in
`app/src/main/assets/scraper_profiles.json` (`captureDefaults`, file version 13 -> 14, and `captureVersions` per profile, empty
for all 149 today). A malformed row throws at load with a message naming the row and the field; the user's own file falls back
to the bundled one with the reason recorded in `lastLoadWarning`. Eight new tests, 731 total.

**Decided:** a version identifies one generation of a provider's page contract as observed live; it is not a date rule, the page
decides by whether the row's turn selector finds something. A page that matches no row gets the baseline, never the oldest row -
a transcript that reads plausibly and is wrong is the worst outcome this app can produce.

**My fix:** an older test pinned the asset's schema version at 13 and the patch bumped it to 14 without touching that test. The
bump is the deliberate change, so the pin follows it.

**Not done / not verified:** no page was opened, so no selector was tested against a live provider - the tests prove the strings
reach the script unchanged and that a row is validated, not that a selector still matches today. No provider row exists yet,
because writing one needs a live page; inventing one from memory is the failure the no-match rule exists to prevent. The two
hydration builders still hold literals (no caller), and `lastLoadWarning` has no surface in Settings yet.

---

## r311 - the HAR matches the schema validators enforce

**State:** r310. 731 tests.

**Why:** COMPARISON-MAP row 6. The HAR was already being written beside the text log; what it did not do was match the shape a
validator accepts, and two fields claimed measurements nobody took.

**Did:** the required sets from har-schema (MIT, c01b2e4: lib/har.json, log.json, entry.json, request.json, response.json,
content.json, timings.json) are now a test at every level, with the file and line each came from. `send`/`receive` were written
as 0, which in HAR reads "this phase took zero milliseconds" - every unmeasured phase is now -1, the format's own non-value
(`min: -1` in timings.json). Entries are sorted by start, stable, so a slow call that started first no longer appears after a
fast one. Three new tests, 734 total.

**Decided:** the keeper the map named for this row, chrome-remote-interface (MIT, a2e85b8), does not write HAR at all - it is a
CDP client; only lib/protocol.json:11279 gives the phase vocabulary. So the reference for the document is the schema and
har-validator's accepted fixture (809bb40, test/fixtures/har/valid.json), not the map's keeper. Fields with no fact behind them
(postData, queryString, pages/pageref, serverIPAddress, connection, content.compression, cookies) are left out, with the reason
in the class documentation.

**Not done / not verified:** the schema check ran on a Python mirror of the builder, not on the app's output, so it is not
evidence about the app - the test is. No HAR viewer was opened. An older .har says `send: 0` and a new one says `-1`; that is
the point, but how a viewer renders -1 was not measured.

---

## r312 - an empty capture is never saved as a success

**State:** r311. 734 tests.

**Why:** his report at 03:23 - on Claude and Mistral the app shows several turns found, then the saved markdown contains no
conversation. The count was not wrong; the file was. `formatTranscriptMarkdown`'s empty branch wrote a header plus "no chat
messages matched" and the save was reported as a success, and `isTranscriptComplete` certified it because the probe used the same
selector the capture had just failed with. The manual path never ran that check at all.

**Did:** the rule moved to `TranscriptCompleteness.judge`, which returns false for an empty capture before any probe runs;
`assessTranscript` returns a verdict instead of a Boolean and the two "default to complete" returns are gone; the refusal names
the cause that applies; `ManualCaptureAssembler.assemble` counts the body it sits on; a manual capture that assembles nothing no
longer overwrites the spool and logs `MANUAL_CAPTURE_EMPTY` with rejected turns. Ten new tests, 745 total.

**Decided:** a turn counter that stopped counting would hide the bug rather than fix it, so nothing about the count changed.

**My fixes:** two compile errors in the patch (a Set passed where judge takes a List, and a nullable `summary` used after a
compound `||` that Kotlin does not smart-cast) and a test whose multi-line spool was written with plain quotes instead of a raw
string.

**Not done / not verified:** the capture on Claude and Mistral is NOT repaired - the silent empty file is. No device and no live
page, so which selector fails on today's DOM is unknown, and both routes end at the same refusal. Every one of the 149 profiles
now refuses an empty capture; none of them is verified to match a live page.

---

## r313 - Claude reads its own data, and Mistral's user turn can match

**State:** r312. 745 tests.

**Why:** the r312 guard stopped the empty file but the capture still found nothing. Claude had a parser with no production caller
(`parseClaudeConversationJson`), and Mistral's four user selectors could never match the layout a real captured page shows.

**Did:** a CLAUDE mechanism in `PageDataLayer` (two calls, adopted from promptfold@b3a5b94, claude-api.ts:53-81, with the
capability preference and query string quoted in the ledger) and the Kotlin parser given its first caller, upgraded from
text-blocks-only to promptfold's classification rule (artifact-parser.ts:236-279, normalize.ts:140-172): tool_use files become
named code blocks, tool_result/image/thinking stay out, an unrecognised block is counted and named in the file rather than
dropped. Budgets come from the mechanism now (3.8 s, 9 s for Claude). Mistral gets `[data-message-author-role="user"]` added to
its user selectors - the attribute ace's captured page uses (ace@d1ff138, fixtures/mistral-chat.html:160; AGPL, facts only, no
code copied), while the four old selectors stay. The assistant side deliberately does not get the role selector, because its
container would capture the same answer twice. Thirteen new tests, 758 total.

**Decided:** the DOM path stays behind the data layer for both providers - a failed API read must not cost him the conversation.
Claude's in-page tier-1 reader is kept as a second attempt rather than deleted in the round that adds the first.

**Not done / not verified:** no device and no live claude.ai or mistral.ai, so whether the Claude request answers on his account
is unknown and the Mistral selector is unconfirmed against today's DOM. The diagnostics lines to look for are DATA_LAYER_START /
DATA_LAYER_OK / DATA_LAYER_EMPTY with the page's own reason; a HAR of a Claude page settles it if the payload shape has moved.

---

## r314 - ChatGPT reads its own conversation data

**State:** r313. 758 tests.

**Why:** ChatGPT is the provider with the most traffic and it was still read by DOM selectors only - the failure mode that produced
his Claude/Mistral bug.

**Did:** a CHATGPT mechanism in `PageDataLayer`: GET /api/auth/session for the token, then GET /backend-api/conversation/<id> with a
bearer header (adopted from promptfold@b3a5b94, chatgpt-api.ts:62-78 and :84-105, id rule :110-113, classification :241-270). The
id comes from `/c/<uuid>`, so a share link stands aside with `no_conversation_id` and the DOM keeps handling shares. The Kotlin
parser `parseChatGptConversationJson` - which also had no production caller - now has one, and the header names the reader ("Read
from: chatgpt backend-api conversation"). Eight new tests, 766 total.

**Decided:** the DOM path stays behind it; a failed token fetch must not cost the conversation. Two-request readers get 9 s, single
call readers 3.8 s, both on the mechanism.

**Mistral, the check he asked for:** ace's captured page (ace@d1ff138, fixtures/mistral-chat.html, 1972 lines) has no `<html>`,
no `<script>`, no `__NEXT_DATA__`, no `application/json` - it is a saved rendering, not a page with hydration data. So there is no
grounded path to a full Mistral read; it stays DOM-only with the r313 role selector. A HAR of a Mistral page from his device would
be the evidence that changes it.

**Not done / not verified:** no device, so the two ChatGPT requests are unproven on his account. The diagnostics line to look for
is DATA_LAYER_OK: chatgpt: N messages, or DATA_LAYER_SKIP/EMPTY with a reason. Grok has a reference (promptfold grok-api.ts:91)
and is the next provider; HuggingFace has a reader in promptfold but no profile in our asset; Kimi and Qwen have only unread
pointers, so no endpoint is claimed for them.

---

## r315 - the mode means what it says, and Grok reads its own data

**State:** r314. 766 tests.

**Why:** his 04:00 order. Both modes tried the data layer first, and ENDPOINT_ONLY refused instead of falling back when a provider
had no path - so the setting did not describe the behaviour.

**Did:** `CaptureRoute` is the decision as a pure function (ENDPOINT_ONLY = endpoint first, MANUAL_SCROLL = scroll only). ENDPOINT_ONLY
no longer throws when a provider has no path: it returns null, logs CAPTURE_FALLBACK and continues as a scroll capture. MANUAL_SCROLL
no longer touches the data layer at all - `readPageDataLayer` now has exactly two references in main, the definition and Tier 0
inside the endpoint path. The saved file carries a `- **Capture mode**:` header line naming the route (endpoint_only page data
layer / session api / fell back to scroll / manual_scroll), and a header built without a mode is byte-identical to before. The
setting's own descriptions were rewritten because they described the old behaviour. Grok joined the data-layer providers, adopted
from promptfold@b3a5b94 grok-api.ts:32-35, :37-70, :85-103. Sixteen new tests, 782 total.

**Decided:** chathub is not added, and the reason is evidence: chathub-dev/chathub at 852efba has 22 provider directories, every
one an API client, and `grep -rn "querySelector"` over its provider code returns nothing - there are no DOM selectors to take, and
app.chathub.gg is its web app rather than a provider page. A scraper profile cannot be grounded from that source, so the decision
is his: chathub as a host (the per-provider profiles already cover those providers) or a saved page/HAR of app.chathub.gg.

**Not done / not verified:** the decision and the header are tested, the ViewModel's use of the route is not (no Android harness).
Grok's endpoint is unproven on his account. The endpoint sweep reached eight repositories before its time box, so the rest of the
cloned set is not claimed empty. Kimi has a paginated conversation read in ophel (facts only) that needs its own round; Qwen has
no read evidence.

---

## r316 - Kimi reads its own message list; chathub has nothing to ground a profile on

**State:** r315. 782 tests.

**Why:** his 04:15 answer settled chathub as a web tab rather than an API provider, and the endpoint audit left Kimi as the one provider with
a real conversation read we had not adopted.

**Did:** a KIMI mechanism in `PageDataLayer` adopted as facts from ophel@cc7decd3 (GPL-3.0, no code copied): POST
/apiv2/kimi.gateway.chat.v1.ChatService/ListMessages with page_size 100 and a page token, the page's own bearer token, pagination
accumulated in the page and interpreted in Kotlin, and `parseKimiListMessages` walking the active branch from the newest leaf up
through parentId (kimi.ts:64-92, :1440-1520, :2276-2320; kimi-history-export.ts:503-615). Twenty-second budget because it makes up
to fifty requests; an 8 MB accumulated payload is refused so the DOM path takes over rather than a truncated read. Nine new tests,
791 total.

**My fixes:** two, both real. The branch walk seeded from `nodes.first()` alone, so a payload that was not newest-first silently
returned one message - it now seeds from the first node with no child present in the payload (the newest leaf). And one test's
fixture was written oldest-first while the wire is newest-first, which my first attempt at the seed exposed: the seed moved to the
abandoned branch. Both are fixed and the suite is green.

**Decided:** chathub gets no profile. The chathub-dev organisation has five repositories and no separate web app, so app.chathub.gg is
built from the extension repo - whose chat markup is Tailwind utility classes with no id, no data attribute and no test id
(ChatMessageCard.tsx:44, MessageBubble.tsx:12-16). A row built on `div.group.flex.gap-3` would capture the toolbar as
conversation, which is the failure that made his original bug silent. What would ground it: a saved page or HAR of app.chathub.gg
with a conversation open, or the one component from a private web codebase.

**Not done / not verified:** no device and no Kimi account, so the token location and the response shape are unproven on today's
site; the log names the failure (no_token, http_401, page_token_loop, too_many_pages, unreadable_page, empty_payload). chathub has
no row at all, so nothing to verify.

---

## r317 - promptfold's integrity report, ported as code

**State:** r316. 791 tests.

**Why:** his 04:18 order - adopt real code, not just shapes. promptfold is MIT and its block-level completeness report is richer than
the one sentence r312 wrote.

**Did:** `TranscriptIntegrity` (the `UnknownBlock`/`IntegrityReport` shape from types.ts:103-117, the counting rule from
claude/normalize.ts:140-172, the preview rule from artifact-parser.ts:41-44, the banner from drawer.ts:111-116 and
brief/template.ts:47-51) and `ClaudeBlockClassifier` (artifact-parser.ts:236-279 with :86-140), both ported to Kotlin with the
origin in each file's KDoc. The Claude parser now classifies every block through the classifier and writes an integrity line, a
banner and an appendix of unnamed blocks into the saved file. Sixteen new tests, 807 total.

**Decided:** `complete` is stricter than promptfold's - ours also requires every block to be accounted for, because a block that is
neither classified nor listed is the silent drop the report exists to prevent. The classifier is Claude's only; our markdown
segmentation still decides what a table or a fence is inside a text block, which is a different question about a different input.
Tool blocks are classified and counted but not replayed - promptfold's reconstruct.ts turns sandbox operations into deliverables
and we still do not.

**My fix:** the banner reported `unknown.size` instead of the number of unclassified blocks, so a capture with two unclassified
blocks and one nameable one said "1 block(s) could not be parsed" - the smaller of the two numbers, which is the drift the report
exists to catch. It now reports the larger and says how many could not be named.

**Licence decision from him at 04:33 and 04:36:** copy GPL/AGPL code directly; he is keeping the app private and will not
distribute it. Recorded here because it changes what later rounds may take. A NOTICE file with project, commit and line per adopted
block is owed, and if he ever distributes the app the obligations attach at that moment.

**Not done / not verified:** the other six readers do not report blocks yet - only Claude walks a content array with a taxonomy. No
device, so what the file looks like with a real unknown block is unverified.

---

## r318 - NOTICE, and every reader that has blocks reports them

**State:** r317. 807 tests.

**Why:** his 04:33/04:36 licence decision means adopted code must be traceable, and the integrity report existed only for Claude.

**Did:** `NOTICE` at the repo root, 117 lines, one entry per source with commit, licence, files and lines - promptfold (MIT), ophel
(GPL-3.0), ace (AGPL-3.0), chathub (GPL-3.0), har-schema (ISC), har-validator (MIT) - and a header stating that the GPL and AGPL
entries stand on his private-use decision and are what to revisit before any distribution. It also records that HarExport.kt's
comment calls har-schema MIT when its LICENSE is ISC. `ProviderBlockClassifier` gives ChatGPT, DeepSeek, Kimi and Grok a
block-level report; Gemini and Perplexity have no taxonomy, so they carry "this payload has no block taxonomy" and no invented
blocks. Kimi's file and image blocks are named as unknown because this reader does not render them. Ten new tests, 817 total.

**Decided:** a block the reader knows and deliberately does not write counts as understood; a block it drops without rendering is
named as unknown. That is the difference between a capture that lost something and one that read everything.

**Not done / not verified:** the tier-1 and DOM paths report no blocks - only a data-layer payload has a taxonomy. NOTICE covers
r311 and r313-r318; rounds r268-r310 took shapes from cri, aihub, MoveChat, chatgpt-exporter and others whose ledger entries are
not in this task, so they are absent rather than invented, and filling them means reading those reports.

## r319 - the ledger behind the code: one NOTICE, reconstructed, then corrected

No app code. NOTICE only. Patch multiai-r319-notice. Tests re-counted here from the result XML: 817, 0 failures,
0 errors, unchanged from r318. assembleDebug 37 tasks up-to-date, APK md5 b1fe96ee3beb473208e18269a08b718f,
byte-identical to r318, which is the point of a record round.

**Why it exists.** The NOTICE was written at r318 and covered only r311 and r313 to r318, because those were the
rounds the note was written for. Everything before r311 had its provenance in that round's own ledger entry and
nowhere else. A licence record that starts where someone happened to start writing is not a licence record.

**What it says now.** r268 to r310 are reconstructed from those rounds' own NOTES.md entries, not from the clones:
where a round recorded a commit it is here, where it recorded only a project and a file the entry says exactly
that, where it recorded no commit at all the entry says "commit not recorded". Nothing invented. Each project has
one entry listing every round that touched it, so two entries cannot drift apart, and the file opens with the
licence position: MIT code from the start, GPL-3.0 and AGPL-3.0 from r318 under the owner's 04:36 decision that
this app stays private, with the entries to revisit first if that changes.

**Three holes the agent's version left, all found by checking it against NOTES.md rather than against its own
report:**

1. aihub was listed as r268, r272, r274 and the later read-only rounds. r269 and r270 (the drawer's model, then
   their row at their measurements) and r273 (the manage screen) are the same five-round sequence, and r273 keeps
   their rule at ManageAiServicesScreen.kt:310-314 as written. All three added with what their ledgers record.
2. promptfold was listed as r278, r281, r285, r287, r294, r296, r313-r318. r291 compares against
   deepseek-api.ts and says the one-reader shape is what we now match. Added as a shape/comparison row.
3. Nothing said what an absent round means, so a reader could not tell an omission from a round that took
   nothing. The Notes now name the rounds with no entry and why.

The agent's own line count was wrong too: it reported 309 lines, which is the patch's length; the file was 264.
It is 279 after the three corrections.

**Not fixed, deliberately:** HarExport.kt:24 still says har-schema is MIT while the NOTICE says ISC. Changing a
source comment belongs in a round that touches that file, not in a record-only patch, and the NOTICE says so on
the line.
## r320 — the history sweep gets one selector set and one caller

**State:** 822 tests (r319: 817), 5 new, 0 removed. No build run here (no toolchain); the count and the script
assertions are read from the tree, and the suite is the build's to confirm.

**Why:** r310 left two hydration builders in `TranscriptExtractor` that held their own copies of the same six
selector strings and that nothing in `app/src/main` called. The sweep is the only producer of
`window.__multiAiHydratedTurnSnapshots`, which `buildExtractionScript` consumes to keep turns a virtualized
list has already recycled - so a dead sweep means those turns are silently missing from every programmatic DOM
read. The copies had also drifted: the dead one counted `user-query`, `model-response`, `[data-test-id=...]`,
`.query-container` and `.response-container` as turns, the tested one did not, so the same page could report
two different turn counts.

**Did:**

- `CaptureSelectors.kt`: new `object HydrationSelectors` with `TURN_SELECTOR`, `VIRTUAL_TURN_SELECTOR`,
  `SPINNER_SELECTOR`, `HISTORY_START_SELECTORS`, `SCROLL_ROOT_SELECTOR`, `GEMINI_SCROLLER_SELECTOR`. The values
  are the union of the two copies (the broader, previously dead set won). The KDoc says why it is not
  `CaptureSelectors.SHIPPED`: the sweep runs before a profile row is resolved, so its set must name every
  provider's turn markup at once.
- `buildScrollUpHydrationScript`: reads all six from `HydrationSelectors`; no selector literal left in the
  script. Gained the Gemini `<infinite-scroller>` branch and `infinite-scroller` in the scroll-root list, which
  only the dead copy had, so collapsing the duplicate loses no behaviour.
- `buildHydrationAndExtractionScript(maxDurationMs)`: now the entry - install the hook, clear the previous
  state, reset the snapshots, then run the sweep. Its 421-line copy of the sweep is gone, replaced by the call.
- `BrowserViewModel.readDomWithHydration(tabId, profile, budgetMs)`: new; called from
  `readTranscriptForCompare` in place of its bare `buildExtractionScript` injection. That is the caller that
  owns the sweep: a programmatic DOM read with nobody scrolling the tab. Bounded by
  `DOM_HYDRATION_BUDGET_MS = 20_000L` inside the compare's existing 90 s window, and the extraction runs
  whether the sweep finished, timed out, or reported nothing to scroll.
- `HydrationWiringTest`: five tests, each comparing a script against the constants themselves.

**Two faults found in the dead copy, both invisible because nothing called it:**

1. It emitted the literal text `$INTERSECTION_HOOK_SCRIPT` into the JavaScript instead of the hook. That is a
   valid identifier, so the script parsed and then threw a ReferenceError on the first line of its `try`; the
   `catch` swallowed it and it returned `{"started":false,"immediate":true}` - which a caller would read as
   "nothing to hydrate".
2. Its ceiling tested `elapsed >= safeMaxMs` before the `var safeMaxMs = 10000` below it, so it compared
   against `undefined` and never fired.

Proven under node with a stubbed page: the old script parses, returns `{"started":false}` with the hook not
installed; the new entry parses, returns `{"started":true,"immediate":false}`, installs the hook, and leaves
`{iteration:1, maxIterations:200, completionReason:"hydrating"}`.

**Decided:**

- **The DOM block-integrity half of this round stops.** Neither project classifies DOM blocks: promptfold's
  DOM fallback (`apps/extension/src/content/capture.ts:69` `extractDomMessages`) returns
  `{role, text: el.innerText}` and tags the capture `source: "screen"` (line 326), and `grep -rn
  "querySelector|document\.|innerHTML|DOMParser"` over `promptfold/packages/core/src/capture` returns 0 files;
  ophel converts DOM to Markdown per site and has no block-kind taxonomy (`grep -rn 'type BlockKind|BlockKind
  =|ElementKind|elementKind'` over `ophel/src` returns nothing). A taxonomy "ported" from either would have
  been invented here, so nothing was ported and no integrity line was added to the DOM or tier-1 paths.
- **The manual capture path is not hydrated.** `startManualCapture` is the user's own scroll; an automatic
  scroll-up sweep there would move the page under their hand. The sweep is wired to the programmatic read
  only.

**Not done / not verified:**

- No build here, so "the suite is green" is not claimed - only the 817 -> 822 count and the script assertions.
- The node harness is a stub: it proves the scripts parse, that the entry installs the hook and reports
  `started:true`, and that the old copy reported `started:false`. It does not prove a sweep completes on a real
  provider page; that needs a device.
- The wiring's effect on a real long conversation is unproven. The call is in the path; that a capture now
  comes back whole is not something I can show from here.
- The DOM and tier-1 capture paths still report no block counts (the r318 gap stands, now with the evidence
  that no source project supplies a DOM taxonomy).
- `HarExport.kt:24` still says MIT for har-schema, which is ISC - unchanged, still for a round that touches
  that file.

**Verification:**

- `grep -rn "@Test" --include=*.kt app/src/test | wc -l` -> 817 on the r318 base, 822 on the round tree, 822 on
  a fresh extraction of `multiai-r318-50db7374.zip` after `patch -p1`.
- Patch applies clean (`patch -p1 --dry-run` then real), and `md5sum` of all four changed files matches the
  round tree.
- The 22 strings the existing hydration tests assert are all still present in the generated sweep and entry
  scripts, checked one by one.
- The five new assertions were run against the r319 scripts too: four fail there, and
  `entryKeepsGeminiScrollerBranch` passes (it is a regression guard, listed as one).

**Verified here (not by the agent):** applied clean on the r319 tree. testDebugUnitTest BUILD SUCCESSFUL in 2m33s,
822 tests, 0 failures, 0 errors, counted by summing tests/failures/errors over
app/build/test-results/testDebugUnitTest/*.xml with fresh timestamps, and 5 @Test in HydrationWiringTest.kt.
assembleDebug 8be237459574cd5ca0328413de2661fe, different from r319's b1fe96ee, and `chat-history-container`
(a selector only the r320 table carries) found in classes2.dex of that APK, so the change is in the shipped app
and not only in the source. Rebuilt after restoring a mutated file: same md5, so the APK matches the tree.

**The limit I proved rather than assumed:** the five tests compare each generated script against the
HydrationSelectors constants themselves. That catches a script that hardcodes a selector instead of reading the
table - the drift r310 left - but it cannot catch a wrong value in the table, because mutating the constant
mutates both sides of the assertion. Proven: SPINNER_SELECTOR changed to "MUTATED, ..." and the whole class
still passed 5/5. So the table's values rest on the two copies it was unioned from, not on a test. The agent's
own "four of five fail on r319" is a compile-and-shape argument, not a value check, and it is listed here as
that and nothing more.

**Not verified:** a real sweep on ChatGPT, Claude or Gemini. The agent ran both scripts under node against a
stubbed page and I did not repeat it; nothing here shows a long conversation recovering turns on a phone. The
Gemini <infinite-scroller> branch has never run against a Gemini page. The manual capture path still cannot
recover history above the viewport if the user stops scrolling early, by design.
## r321 — a DOM read reports how much of it had rendered

**State:** 835 tests (r320: 822), 13 new, 0 removed. No build run here (no toolchain); the count, the script's
JSON and the judgement tests are what I can show from this box.

**Why:** r320 gave the DOM read a history sweep, and the sweep cannot make the page finish rendering. A read
can reach the top of a conversation and still leave turns as skeletons - the answer mounted, the code block
not yet an editor, the table not yet filled. The payload readers have reported block integrity since r317;
the DOM reader reported nothing, so a scroll-capture file could be missing content and say nothing.

**Did:**

- New `HydrationCheck` (`scraper/HydrationCheck.kt`), ported from ophel (GPL-3.0, commit cc7decd3):
  `isAssistantBodyNodeHydrated` (`src/adapters/chatgpt.ts:5284`), `isRichContentHydrated` (`:5270`),
  `hasVisibleLoadingIndicatorInside` (`:5256`), with the thresholds unchanged and their declaration lines
  quoted: 48 px (`chatgpt.ts:255`), 24 characters (`:257`), 180 px (`:256`), and the inline 24 px in
  `isRichContentHydrated`.
- `TranscriptExtractor.buildHydrationQualityScript(profile, healedSelector)`: measures each assistant turn -
  body height, text length, tallest rich-content node with a non-zero width, visible `[data-loading-indicator]`,
  presence of a rendered block - and returns `{turns:[{h,t,rich,busy,block}]}`. It makes no judgement.
- `HydrationCheck.judge` applies the thresholds in Kotlin, so a JVM test can pin each one; `parse` reads the
  script's JSON, including the WebView's JSON-wrapped form.
- `formatTranscriptHeader` / `formatTranscriptMarkdown` / `parseEvaluateJavascriptResult` take an optional
  hydration report and write it directly after the integrity lines, so one file says both what it could not
  classify and what may not have loaded.
- `BrowserViewModel.readDomWithHydration` now returns the read plus the report (measured right after the
  extraction, so it describes the page the extraction saw), and `readTranscriptForCompare` passes it through.

**Decided:**

- **A read that measured nothing says so**, not "0 of 0 turns looked loaded". A page that rendered no assistant
  turns is the opposite of a clean capture; the two must not print the same sentence.
- **Two of ophel's branches were not ported**, because they need the page's outline payload this app does not
  read on the DOM path: the `expectedPlainLength >= 120` / `expectedWeight >= 360` comparison in
  `isTurnElementLoadingOrUnhydrated` (`chatgpt.ts:253-254`) and the distance walk in
  `hasPendingHydrationAboveTarget` (`chatgpt.ts:5367`, 3 turns / 6000 px). Both answer "is something above me
  still loading", which the sweep answers for the whole page. The KDoc names them rather than dropping them
  silently.
- **The judgement lives in Kotlin, not in the injected script.** A threshold inside injected JavaScript cannot
  be tested; that is how r320's selector copies drifted.
- **Data-layer captures carry no hydration line** (report is null): they never touched the DOM.
- **Tests write the number, not the constant** - 47 vs 48 px, 23 vs 24 characters, 179 vs 180 px, 23 vs 24 px
  of rich content - per the r320 finding that asserting against a constant passes whatever the constant says.

**Not done / not verified:**

- No build here, so "green" is the build's word: 822 -> 835 is a count I can read, not a suite I ran.
- No real page: the measurement script was run under node against a two-turn stub
  (`{"h":420,"t":500,...}`, `{"h":12,"t":2,...}`) and parses clean; that a real ChatGPT/Claude page reports
  these numbers is unproven until it runs on a device.
- `isExcludedChatGPTNode` is not ported: ophel skips nodes its own extension injected, and this app injects no
  overlay into the conversation. A future overlay would be counted.
- The manual capture path is not measured: it streams turns through the bridge and builds no DOM read, so its
  files carry no hydration line.
- The rich-content selector is ophel's ChatGPT set; a provider that renders code in something else would need
  its own entry, and no profile carries one yet.

**Verification:**

- `grep -rn "@Test" --include=*.kt app/src/test | wc -l` -> 822 on the r320 tree, 835 on the round tree, 835 on
  a copy of the r320 tree after `patch -p1`.
- Patch applies clean (`--dry-run` then real), and `md5sum` of all four changed files matches the round tree.
- The measurement script parses under `node --check`, and its five keys match the five the parser reads, checked
  by name.
- Every threshold has a test on both sides of it, with the number written in the test.

**Verified here (not by the agent):** applied clean on the r320 tree. Full testDebugUnitTest BUILD SUCCESSFUL in
3m02s, 835 tests, 0 failures, 0 errors, summed from app/build/test-results/testDebugUnitTest/*.xml with fresh
timestamps; 13 @Test in HydrationCheckTest. assembleDebug acd496f0034d99033a383e18cea8d1da (r320 was 8be23745),
and the phrase "still looked unhydrated" found in classes10.dex, so the header line is in the shipped app.
Rebuilt after restoring a mutated file: same md5.

**The r320 lesson was applied and I proved it:** MIN_BODY_HEIGHT_PX changed 48 to 49 fails
aBodyUnder48PixelsIsUnhydrated, so the threshold is pinned by its number and not by the constant it came from.
That is the difference from r320 and the reason to trust this round's four thresholds.

**Not verified:** no real page. The agent's stub is two fake turns, so that a live ChatGPT or Claude page reports
these numbers is unproven until it runs on a device. The manual capture path builds no DOM read, so its files
carry no hydration line. The rich-content selector is ophel's ChatGPT set, so a provider that renders code
differently would need its own entry. Two of ophel's branches are named as not ported in the KDoc rather than
silently dropped: the expectedPlainLength/expectedWeight comparison and the distance walk in
hasPendingHydrationAboveTarget, both of which need the page's outline payload, which this app does not read.
## r322 — copilot-gh stops claiming all of github.com

**State:** 845 tests (r321: 835), 10 new, 0 removed. No build run here (no toolchain).

**Why:** `copilot-gh` shipped in r299 with `hostPatterns: ["github.com"]`, so every GitHub page - a repository,
an issue, a profile - resolved to a chat profile, and the app could try to read one as a conversation and save
an empty or wrong transcript. r299 recorded the cost itself: "`hostPatterns` match hosts, not paths, so there
is no narrower pattern to write without inventing one; flagged, not worked around" (NOTES.md:4817-4821).

**Evidence for the host:**

- Multi-Web-Chat (GPL-3.0, commit a4d482f), `src-tauri/src/registry.rs:26-28`: `id: "copilot-gh"`,
  `label: "Copilot (GH)"`, `start_url: "https://github.com/copilot"`.
- This app's catalogue, `app/src/main/assets/provider_catalog.json:2863-2873`: url and freshUrl both
  `https://github.com/copilot`, `profileId: "copilot-gh"`; NOTES.md:3607 records that URL coming from that
  registry line.
- The Microsoft product is a separate profile already: `copilot` on `copilot.microsoft.com`
  (`provider_catalog.json:234-248`). chathub and ai-gate name no Copilot host at all.

So the chat is a **path on github.com**, not a host of its own - which is why the matcher, not the row alone,
had to change.

**Did:**

- `ScraperConfigRepository.matchesHostPattern`: a pattern may now be `host/path`. No `/` keeps the old
  behaviour exactly (`host == pattern || host.endsWith(".pattern")`); with `/`, the host must match exactly
  (after `www.` stripping) and the path must be the URL's whole path or a prefix ending on a segment boundary.
  A trailing slash names the whole host. A path belongs to one host, so a subdomain does not inherit it.
- New `ScraperConfigRepository.extractPathFromUrl`: lowercased path, no query, no fragment; an unparseable URL
  gives an empty path, which matches no path pattern rather than every one.
- `app/src/main/assets/scraper_profiles.json`: `copilot-gh` `hostPatterns` is `["github.com/copilot"]`, and its
  `selectorSource` carries the round, both citations and what the narrowing means. `selectorsVerified` stays
  `false`: a host was narrowed, no selector was checked against a page.
- `HostPatternPathTest`: ten tests, including the one that fails on the r321 tree
  (`noProfileClaimsAGithubRepositoryPage`) and the one that fails if the row is narrowed without the matcher
  (`everyProfileStillMatchesItsOwnCatalogueUrl`).

**Decided:**

- **The path form is part of the pattern, not a second field.** A separate `pathPrefix` field would have to be
  carried through the JSON schema, the parser, the editor and every profile row; `host/path` is one string that
  reads as what it is, and a pattern with no slash is unchanged.
- **A path pattern's host must match exactly.** `gist.github.com/copilot` is not `github.com/copilot`; a
  subdomain is a different site, and a provider that moves its chat there gets its own row rather than
  inheriting a rule written for another host.
- **Only copilot-gh changed.** Checked across 149 profiles and 158 host patterns: copilot-gh was the only
  GitHub row and no pattern contained a `/` before this round, so nothing else moves.
- **No per-provider URL gate this round.** A `copilot-gh` tab that navigates to a repository page still
  resolves to its own profile through the provider-id fallback in `getProfile`; that is by design (the tab
  belongs to that provider) and the r312 empty-capture guard is what stops a bad save there. Gating capture on
  the URL per provider is a capture-path change and belongs in its own round.

**Not done / not verified:**

- No build here: 845 is a count I can read, not a suite I ran.
- No live page was opened. The evidence is Multi-Web-Chat's registry and this app's catalogue, not
  `github.com/copilot` itself; if GitHub moved the chat, both sources are stale together.
- The provider-id fallback above still lets a Copilot tab try a repository page; only the host rule was fixed.
- **A NOTICE gap this round exposed:** the Multi-Web-Chat entry says "comparison only, no code", but r299 took
  its eight `start_url` values as facts (NOTES.md:3607). NOTICE was not edited here - it is the record
  corrected in r319 - and the proposed line is in the round report for that owner to place.

**Verification:**

- `grep -rn "@Test" --include=*.kt app/src/test | wc -l` -> 835 on the r321 tree, 845 on the round tree, 845 on
  a copy of the r321 tree after `patch -p1`.
- Patch applies clean (`--dry-run` then real); `md5sum` of all three changed files matches the round tree.
- The matcher rule and the shipped data were modelled in Python before the test expectations were written:
  19/19 matcher cases agree, the four GitHub repository/issue/settings/root URLs have no claimant, the two
  Copilot chat URLs have exactly `copilot-gh`, and all 148 non-generic profiles still match their own catalogue
  `freshUrl`.
- `scraper_profiles.json` still parses as JSON after the edit (checked with a parser, not by eye).

**Verified here (not by the agent):** applied clean on the r321 tree. Full testDebugUnitTest BUILD SUCCESSFUL in
2m35s, 845 tests, 0 failures, 0 errors, summed from fresh result XML; 10 @Test in HostPatternPathTest.
assembleDebug 9b3c99953823f45efdf65e64588784c9 (r321 was acd496f0); extractPathFromUrl found in classes10.dex and
the packaged assets/scraper_profiles.json carries github.com/copilot in the hostPatterns row, so both halves are
in the shipped app.

**The NOTICE gap it flagged, fixed here, and its round number was wrong.** The Multi-Web-Chat entry said
"comparison only, no code" while facts had been taken from it. The agent placed that in r299 and cited
NOTES.md:3607; line 3607 is inside the r262 section, and r262 is the round that read the eight start URLs out of
src-tauri/src/registry.rs (:26-28 Copilot, :31-33 Felo, :41-43 Genspark, :51-53 Liner). r299 wrote the profile
from our own catalogue and flagged the broad host without reading the registry again. The entry now says facts in
r262 and r322, comparison only in r288 and r289, with both lines quoted. That is the second record correction the
agent has needed in three rounds, and both times the error was a round number rather than a fact.

**Not verified:** no live page. The evidence that Copilot's chat is github.com/copilot is the registry line and our
own catalogue, not the site itself, so if GitHub moves the chat both sources go stale together. I did not re-run
the pre-patch tree to watch noProfileClaimsAGithubRepositoryPage fail, so "it fails on r321" is the agent's word;
what I did verify is that the test passes now and asserts that all four of a repository, an issue, a settings page
and github.com itself resolve to no profile. A copilot-gh tab that navigates to a repository page still resolves
to its own profile through the provider-id fallback, by design; the r312 empty-capture guard is what stops a bad
save there, not this round. Gating capture on the URL per provider is a capture-path change and was not done.
## r323 — the manual capture's file says how much of the page had rendered

**State:** 849 tests (r322: 845), 4 new, 0 removed. No build run here (no toolchain).

**Why:** r321 gave the hydration report to the programmatic DOM read only, and the manual capture - scroll the
conversation, press save - is the path this app's user actually walks. Its files said nothing about whether the
turns had finished rendering, which is the one thing a scroll capture can get wrong silently.

**Did:**

- `BrowserViewModel.measureHydration(tabId, profile, expectedUrl)`: the measurement r321 wrote inline, now one
  function with two callers (the programmatic read and the manual capture). A failed measurement returns null
  and writes no line.
- `finishManualCapture`: measures once, after the stop script and before assembly, and passes the report into
  the header the assembler builds (`hydration =`, `hydrationMoment = "when the capture ended"`).
- `HydrationCheck.warningLines(report, moment = "when this page was read")`: the clause is the caller's,
  because the two paths measure at different moments and the sentence has to be true for the one that measured.
- `HydrationCheck.matchesPage(raw, expectedUrl)` + the script's `url` field: a measurement of a page the capture
  did not read is refused (host and path compared, query and fragment ignored, a payload with no URL refused),
  logs `HYDRATION_PAGE_MISMATCH`, and writes no line.
- `formatTranscriptHeader` / `formatTranscriptMarkdown`: carry `hydrationMoment` into the sentence.

**Decided:**

- **One measurement at the end, not per streamed turn.** The bridge hands turns over as the user scrolls, so a
  per-turn measurement at stream time would measure each turn at the moment it is least likely to look
  finished. The honest report is the page as it ended up, and the file says "when the capture ended" so the
  claim matches the moment. Per-turn truth would need the renderer to measure and say so in its payload; that
  is a different change and was not attempted.
- **The line goes in the header, not a footer.** `ManualCaptureAssembler.assemble(spoolFile, headerFor)` builds
  header + note + body in one pass and the caller writes the result once, so the header is produced after the
  stop and can carry the report. The older "write the header first and append" shape does not apply to this
  code path.
- **A moved tab gets no line rather than a wrong one.** A hydration report of another page is a confident
  statement about content the file never had; refusing is the honest outcome and needs no message to the user.
- **The measurement never fails the save.** Null report, no line; the file is still written.

**Not done / not verified:**

- No build here: 849 is a count I can read, not a suite I ran.
- No device run of a manual capture. The measurement is one synchronous pass over the turns and the stub proves
  the shape, not that a long real conversation reports sensible numbers.
- Known false-negative direction: a turn that rendered and was then unmounted by a virtualized list reads as
  unhydrated. Safe for a warning, and the reason the line is a note rather than a count of saved turns.
- A tab that moved mid-capture gets a file with no hydration line at all - deliberate, and not surfaced to the
  user.
- The streamed turns themselves are still not measured per turn (see Decided).

**Verification:**

- `grep -rn "@Test" --include=*.kt app/src/test | wc -l` -> 845 on the r322 tree, 849 on the round tree, 849 on
  a copy of the r322 tree after `patch -p1`.
- Patch applies clean (`--dry-run` then real); `md5sum` of all four changed files matches the round tree.
- The measurement script was regenerated from the Kotlin and run under node: it parses, and against the
  two-turn stub page it returns `{"url":"","turns":[{...},{...}]}` - the empty URL is the case `matchesPage`
  refuses, which is what `theMeasurementScriptSaysWhichPageItMeasured` and `aMeasurementOfAnotherPageIsRefused`
  pin.
- Four new tests: the two moments, the manual header carrying the manual phrase and not the programmatic one,
  the page comparison, and the script's `url` field.

**Verified here (not by the agent):** applied clean on the r322 tree. Full testDebugUnitTest BUILD SUCCESSFUL in
2m27s, 849 tests, 0 failures, 0 errors, from fresh result XML; 17 @Test in HydrationCheckTest (r321 had 13).
assembleDebug 531550f362462e568738857751921f24 (r322 was 9b3c9995), "when the capture ended" found in
classes7.dex, so the manual path's own wording is in the shipped app and not only in the source. Rebuilt after
restoring a mutated file: same md5.

**The value pin, checked the way r320 taught:** the moment clause changed from "when this page was read" to
"MUTATED" fails theMomentIsWhateverTheCallerSaysItIs. So the sentence's two forms are pinned by their text, not
by a shared constant.

**Not verified:** no device run of a manual capture. The measurement is one pass and the agent's node stub proves
the shape of the payload, not that a long real conversation reports sensible numbers. A turn that rendered and was
then unmounted by a virtualized list reads as unhydrated - the safe direction for a warning, and the reason the
line is a note. A tab that moved mid-capture gets a file with no hydration line at all, deliberately. The streamed
turns are still not measured per turn; that needs the renderer to measure and say so in its payload, a different
change.
## r324 — the hydration judgement is per provider, and a provider without evidence says so

**State:** 855 tests (r323: 849), 6 new, 0 removed. No build run here (no toolchain).

**Why:** r321 measured every page with ophel's ChatGPT rich-content selector
(`pre, table, img, canvas, .cm-editor, .katex`, ophel `src/adapters/chatgpt.ts:5272`). On a provider that renders
a code block as its own element - Gemini's `code-block`, Claude's `.artifact-block-cell`, Kimi's split markdown
table - a finished turn looks unhydrated, and a note that cries wolf is worse than no note.

**Evidence, per provider** (ophel GPL-3.0 cc7decd3; ace AGPL-3.0 d1ff138 read for the rest and adding nothing):

| provider | added to the base set | citation | own evidence |
|---|---|---|---|
| chatgpt | - (the base is ophel's own set) | ophel `src/adapters/chatgpt.ts:5272` | yes |
| claude | `.artifact-block-cell` | ophel `src/adapters/claude-config.ts:106` | yes |
| gemini | `code-block, xap-code-editor, code-editor, .code-editor, .monaco-editor` | ophel `src/adapters/gemini-config.ts:213-215` | yes |
| deepseek | `.ds-think-content` | ophel `src/adapters/deepseek-config.ts:74` | yes |
| kimi | `.thinking-container, .table.markdown-table` | ophel `src/adapters/kimi-config.ts:298`, `kimi.ts:915` | yes |
| grok | none - its only cited selector is an inline code span (`grok-config.ts:184`), not a block | - | **no** |
| perplexity | none - ophel has no adapter, ace names only the body (`ai/perplexity.js:362`) | - | **no** |

**Did:**

- New `ProviderRenderSets` (`scraper/ProviderRenderSets.kt`): one `RenderSet` per provider with the selector,
  its citation and `ownEvidence`. Every set is the base plus the provider's own cited selectors - additive, not
  replacing, because a narrower set can only lose detection.
- `TranscriptExtractor.buildHydrationQualityScript`: the rich-content selector comes from
  `ProviderRenderSets.forProvider(profile.providerId)`, so the script carries no selector of its own.
- `HydrationCheck.Report` gains `renderSet`, `parse(raw, renderSet)` attaches it, and `summaryLine` appends
  "(block set unverified for this provider)" when the set has no evidence of its own.
- `BrowserViewModel.measureHydration` names the set for the provider it measured.
- `ProviderRenderSetsTest`: six tests, the five selector strings written out in full.

**Decided:**

- **The base set stays under every provider's set.** Dropping ChatGPT's selectors from a Claude set would lose
  a `pre` that Claude also renders; the fix is to add, never to narrow.
- **No evidence means unverified, not a guess.** Grok and Perplexity keep the base set and their files say the
  set is unverified. Inventing a block selector for them would be the silent-wrong-answer this app keeps
  paying for.
- **A report with no set prints nothing about verification.** That is the judgement tested on its own, and it
  keeps the r321 tests honest.
- **The thresholds are untouched** - ophel's 48 px, 24 characters, 180 px, and the inline 24 px for rich content.

**Not done / not verified:**

- No build here: 855 is a count I can read, not a suite I ran.
- No live page for any of the five sets. Every selector is quoted from ophel's config at that commit; if a
  provider changed its DOM since, its set is stale exactly as its capture selectors would be.
- The other ~140 profiles share the unverified default, and their files now say so - a change in what a file
  claims, not in what it measures.
- A turn whose thinking panel rendered while its answer did not is now called loaded, because DeepSeek's
  `.ds-think-content` and Kimi's `.thinking-container` count as rendered blocks. That is the false-alarm-avoiding
  direction, and no selector this app has can tell a missing answer from a short one.

**Verification:**

- `grep -rn "@Test" --include=*.kt app/src/test | wc -l` -> 849 on the r323 tree, 855 on the round tree, 855 on
  a copy of the r323 tree after `patch -p1`.
- Patch applies clean (`--dry-run` then real); `md5sum` of all five changed files matches the round tree.
- Both scripts regenerated from the Kotlin and run under node against one stub Claude page whose only rendered
  thing is a 24 px `.artifact-block-cell`: the ChatGPT set reports `rich: 0` (judged unhydrated), the Claude set
  reports `rich: 24` (judged loaded). Same page, two sets.
- Six new tests: five exact selector strings, the unverified providers and the unknown-provider default, the
  script carrying each provider's set, the Claude artifact case, the marker in the line, and the no-set report.

**Verified here (not by the agent):** applied clean on the r323 tree. Full testDebugUnitTest BUILD SUCCESSFUL in
2m32s, 855 tests, 0 failures, 0 errors, from fresh result XML; 6 @Test in ProviderRenderSetsTest. assembleDebug
c6fa76a07e4fb5159f102ffcd64c2372 (r323 was 531550f3), "artifact-block-cell" found in classes10.dex, so the Claude
set is in the shipped app. Rebuilt after restoring a mutated file: same md5.

**The value pin, third round running:** ".artifact-block-cell" changed to ".mutated-block" fails three tests -
aClaudePageWithARenderedArtifactIsNotReportedUnhydrated, theScriptCarriesTheProvidersSet and
everyProviderWithEvidenceIsJudgedWithItsOwnSet. So the per-provider selectors are pinned by their text.

**Not verified:** no live page for any of the five sets. Every selector is quoted from ophel's config at cc7decd3,
so if a provider changed its DOM since, its set is stale exactly as its capture selectors would be. Grok and
Perplexity are on the base set with "block set unverified for this provider" on purpose, and the other ~140
profiles carry that same line. One trade named by the agent and worth keeping visible: a turn whose thinking panel
rendered while its answer did not is now called loaded, because DeepSeek's .ds-think-content and Kimi's
.thinking-container count as rendered blocks - the false-alarm-avoiding direction, and no selector here can tell a
missing answer from a short one.
## r325 — the selector-file warning gets a row in Settings

**State:** 860 tests (r324: 855), 5 new, 0 removed. No build run here (no toolchain).

**Why:** `ScraperConfigRepository.lastLoadWarning` has been set on every rejected load since r310 and was read
by nothing. `grep -rn lastLoadWarning app/src/main` returns exactly two lines - the declaration
(`ScraperConfigRepository.kt:402`) and the assignment (`:435`) - so the reason the app fell back to its built-in
selector table existed, went to the diagnostic log, and was shown nowhere a user looks. It was not already
visible, so this is the surface round rather than the fallback item.

**What it says and when it clears:** the warning is the parse failure of the editable `scraper_profiles.json`,
from `parseWithFallback` (`ScraperConfigRepository.kt:334-344`) - the parser's own `localizedMessage`, or "the
edited file could not be read" when there is none. It is reassigned on every `loadConfig`, so it clears itself
when the file parses.

**Did:**

- New `ConfigLoadWarning` (`scraper/ConfigLoadWarning.kt`): the wording only, a pure function, so it can be
  tested without Compose. `sentence(null)` and `sentence("  ")` give null - no row at all - and otherwise the
  parser's reason is carried verbatim after a sentence saying captures still work.
- `ScraperConfigRepository.saveEditableJson` and `resetToBundledDefaults` now clear `lastLoadWarning`. This is a
  defect fix in the same area: both replaced `cachedConfig` without clearing the warning, so a user who fixed the
  file and saved kept reading a reason about a file that no longer existed.
- `BrowserViewModel.scraperConfigWarning()`: force-reloads and returns `lastLoadWarning`, or the reload's own
  exception message when even the bundled table cannot be read.
- `BrowserScreen`: reads it once per Settings open, keyed on `uiState.isSettingsOpen` exactly like the JSON text
  beside it, and only when the screen is open.
- `SettingsScreen`: new `scraperConfigWarning: String? = null` parameter, and a `SettingsCard` + `SettingsRow`
  in the "Scraper selectors" section above the editor button - the r274 row grammar this screen was rebuilt
  with (aihub `SettingsScreen.kt:1459-1502`). The screen keeps a local copy seeded from that value, cleared by a
  save or reset that succeeded, so the row never describes a file the user has just replaced.

**Decided:**

- **A read, not a new state.** No persistence, no dismissal flag, no "seen" marker. The value is the
  repository's in-memory warning; the screen's local copy exists only so a successful save can clear it on the
  same click.
- **The row sits in the selector section, not in Diagnostics.** The user's question is "why did that page read
  nothing", and the fix is the editor two rows below.
- **The reason is verbatim.** Paraphrasing a parser message would drop the row name the person needs.
- **A save clears it, and so does a reset.** A warning about a replaced file is the same class of bug as no
  warning at all.

**Not done / not verified:**

- No build here: 860 is a count I can read, not a suite I ran. The Compose row has no JVM test - it is layout,
  and the build proves it compiles and lays out.
- No device look: the sentence is long and wraps in a `SettingsRow` description; whether it reads well at his
  text size is unverified.
- The force-reload on Settings open re-parses the whole table on the main thread (~200 KB, 149 profiles) - the
  same cost the screen already pays to read the JSON text in the same `remember` block.
- A broken file the user edits but does not save keeps the old reason until the save, which is correct: the row
  describes the file in use, not the editor's text.

**Verification:**

- `grep -rn "@Test" --include=*.kt app/src/test | wc -l` -> 855 on the r324 tree, 860 on the round tree, 860 on
  a copy of the r324 tree after `patch -p1`.
- Patch applies clean (`--dry-run` then real); `md5sum` of all six changed files matches the round tree.
- Five new tests: null/empty/whitespace give no row; a real parser message survives verbatim and the sentence
  says captures still work; the reason is trimmed; the title is the one the screen shows; and a broken editable
  file through `parseWithFallback` yields the reason the row renders.

**Verified here (not by the agent):** applied clean on the r324 tree. Full testDebugUnitTest BUILD SUCCESSFUL in
2m45s, 860 tests, 0 failures, 0 errors, from fresh result XML; 5 @Test in ConfigLoadWarningTest. assembleDebug
8d837b6bbf7c392ba4bc359c01ea5492 (r324 was c6fa76a0), "Selector file not used" found in classes10.dex and
classes7.dex. Rebuilt after restoring a mutated file: same md5.

**The value pin, fourth round running:** TITLE changed to "MUTATED TITLE" fails theTitleIsTheOneTheScreenShows.

**Not verified:** the Compose row itself. It has no JVM test, so that it compiles and lays out is this build's word
and not a test's; and nothing here shows how a long parser message wraps in a SettingsRow at his text size. The
force-reload on Settings open re-parses the whole table on the main thread, the same cost the screen already pays
to read the JSON text in the same remember block. A broken file he edits but does not save keeps the old reason
until the save, which is correct: the row describes the file in use, not the editor's text.

**Defect found on the way, worth recording:** saveEditableJson and resetToBundledDefaults replaced cachedConfig
without clearing lastLoadWarning, so a user who fixed the file and saved kept reading a reason about a file that no
longer existed. Both now clear it. A stale warning is the same class of bug as no warning.
## r326 — HuggingChat gets the data-layer reader it never had

**State:** 867 tests (r325: 860), 7 new, 0 removed. No build run here (no toolchain).

**Why:** the provider had a DOM profile (`huggingchat`, r298 pack) and no data-layer mechanism. On the r325 tree,
`grep -rin huggingchat app/src/main/java/com/multiai/browser/scraper/PageDataLayer.kt` printed nothing, and
`DataLayerMechanism.forProvider` (`PageDataLayer.kt:116-117` there) scans the entries by `providerId`, so
`PageDataLayer.mechanismFor("huggingchat")` returned null at `BrowserViewModel.kt:4332` and `readPageDataLayer`
returned null before any script ran. Tier 0 never ran for this provider; the DOM path was the only path.

**The reader:** promptfold `packages/core/src/capture/platforms/huggingface/hf-chat-api.ts` (MIT, commit
`b3a5b949a9d00d56740cea61e8527bed17f4355e`). It reads `GET /chat/api/conversation/{id}` with
`credentials: "include"` (`:7`, `:84-87`), falling back to `/api/v2/conversations/{id}`, which answers with
superjson `{"json":{messages}}` read without a library (`:10-11`, `:40`, `:78-81`). The id is the 24-char Mongo
ObjectId in `/chat/conversation/<id>` (`:24-28`); a 7-char id is a share link and is skipped (`:12`). System
turns are skipped (`:44`), blank content dropped (`:45-46`), `from` mapped to a role (`:30-32`), and the title
read from `body.title` (`:50`). A candidate route that answers with no messages does not settle the read, and
the last HTTP status is kept (`:82-93`).

**Where it is called from:** promptfold's extension content script,
`apps/extension/src/content/capture.ts:203-215` — adapter `id: "huggingface"`, `source: "data layer"`, host
`huggingface.co` or `*.huggingface.co`, id from `location.href`, call at `:214`. In this app, the chain is
`BrowserViewModel.kt:5198` (`extractTranscriptWithHydration`, Tier 0) -> `:5208` `readPageDataLayer` ->
`:4332` `mechanismFor` -> `:4335` `buildReadScript` -> `:4368` payload -> `PageDataLayer.kt:731` dispatch ->
`:1023` `parseHuggingChatConversation`.

**The host, quoted rather than guessed:** `apps/extension/manifest.json:42` registers the content script for
`https://huggingface.co/chat/*` and `:23` grants `https://huggingface.co/*`;
`apps/extension/src/content/capture.ts:213` computes `basePath = location.hostname === "huggingface.co" ? "/chat"
: ""` with the comment "chat-ui is under /chat on huggingface.co; self-hosted forks use no prefix". Our own
catalogue agrees (`provider_catalog.json:268-271`, `freshUrl: https://huggingface.co/chat/`). So the profile was
narrowed, not created: `hostPatterns` `["huggingface.co"]` -> `["huggingface.co/chat"]`
(`scraper_profiles.json:4634`), the r322 path form `copilot-gh` already uses. Non-chat hub pages now fall to
`generic` (r222), and `WebViewPool.isProviderOriginForTab` (`WebViewPool.kt:1313`) uses the same matcher.

**Did:**

- `DataLayerMechanism.HUGGINGCHAT` (`PageDataLayer.kt:108`): providerId `huggingchat`, label `huggingface
  chat-ui conversation`, `readTimeoutMs = 3_800L`, `takenFrom` naming promptfold, the commit and the line
  ranges (`hf-chat-api.ts:7-12,24-28,30-32,34-62,73-95`, `capture.ts:203-215`, `manifest.json:42,23`) under the
  r318 rule.
- In-page script: host guard `:184`/`:192`, supported list `:194`, branch `:441-488` — id from the path,
  `hfBase` computed as `capture.ts:213` computes it, the two routes in order, `credentials: 'include'`,
  `Accept: application/json`, `hfHasMessages` so a route that answers with no messages falls through
  (`:93`), `hfStatus` so a signed-out tab reports `http_401` instead of a vague failure (`:88-90`).
- `parseHuggingChatConversation` (`:1023`): superjson unwrap, system skipped, blank dropped, roles mapped.
- `titleFromPayload` (`:1071`): reads `title` for this provider, unwrapping superjson, null when blank so the
  page-title fallback still applies.
- `scraper_profiles.json`: host narrowed, `selectorSource` extended with the provenance. `selectorsVerified`
  stays `false`; the DOM selectors are untouched.
- Both `when (mechanism)` blocks are exhaustive over the eight entries — checked by a script that walks each
  block and lists its labels (8 and 8, no duplicate), after the first cut of the patch carried a duplicated
  `HUGGINGCHAT -> return null` branch, which would not have compiled.

**Decided:**

- **Wire the reader, do not write a new one.** The mechanism, the routes, the payload shapes and the host all
  come from a project that ships this reader; nothing here was inferred from the provider's name.
- **Narrow the host to `/chat`.** A host-only pattern claims model cards and the models list as chats. The
  narrower form exists since r322 and the value is quoted from two places in the source plus our catalogue.
- **No block taxonomy.** promptfold fills its integrity object with `totalBlocks = messages.length`,
  `classifiedBlocks = messages.length`, `complete: true` (`hf-chat-api.ts:55-60`) — a message count under a
  block's name. This reader reports no taxonomy, and the code says so.
- **Role vocabulary stays the app's.** promptfold maps `user` to `"human"`; every parser here uses
  `user`/`assistant`, so the mapping stops there.
- **A route that answers with nothing does not settle the read.** The source does this at `:93`; without it a
  200-with-empty on the old route would end the read while the v2 route held the conversation.

**Not done / not verified:**

- No build here: 867 is a count I can read, not a suite I ran. The Kotlin tests have never been compiled.
- No live HuggingFace page: the payload shapes come from the source's comment and its own fixture, not from a
  captured response.
- Share links (7-char ids) still go to the DOM path; whether the generic selectors read a share page well is
  unverified, and `selectorsVerified` remains false.
- Two older `DataLayerMechanism` entries carry stale promptfold line ranges (ChatGPT's `chatgpt-api.ts:122-150,
  241-270`; Grok's `grok-api.ts:32-35,37-70,85-103`, and that file has no 85-103). Left alone deliberately;
  flagged for a round of their own.

**Verification:**

- `grep -rn "@Test" --include=*.kt app/src/test | wc -l` -> 860 on the r325 tree, 867 on the round tree, 867 on
  a copy of the r325 tree after `patch -p1`.
- Patch applies clean (`--dry-run` then real); `md5sum` of all three changed files matches the round tree; the
  edited `scraper_profiles.json` still parses.
- Seven new tests, each asserting a literal value: both payload shapes read with the system and blank turns
  dropped (3 messages, roles spelled out); unreadable payloads give nothing; the mechanism answers under the
  profile's own provider id and `huggingface` is not one; the script asks both routes with `credentials:
  'include'`, the 24-char id regex, the `'/chat'` prefix rule and the no-messages fallthrough; the title is read
  from both shapes and blank gives null; the bundled profile's `hostPatterns` is exactly
  `["huggingface.co/chat"]`.
- The page script was generated from the Kotlin source and run in node against stubbed `location`/`fetch`/
  `document`: 200-with-messages reads once and ends ok; 200-empty on route 1 falls through to route 2 and ends
  with route 2's payload; both empty ends ok with the empty payload; 401 and 500 on both routes end
  `http_401`/`http_500` with the status kept; `/models`, `/chat/` and a non-hex id start nothing; a look-alike
  host and `chatgpt.com` are refused; `eu.huggingface.co` asks `/api/conversation/<id>` with no `/chat` prefix.

**Verified here (not by the agent):** applied clean on the r325 tree. Full testDebugUnitTest BUILD SUCCESSFUL in
3m25s, 867 tests, 0 failures, 0 errors, from fresh result XML; 7 @Test in PageDataLayerHuggingChatTest.
assembleDebug 0c9cf0d0b4f17c0af67365fbe0c53782 (r325 was 8d837b6b); HUGGINGCHAT and api/conversation found in
classes10.dex and huggingface.co/chat twice in the packaged scraper_profiles.json, so the reader and the narrowed
host are in the shipped app. Rebuilt after restoring a mutated file: same md5.

**A hole I found and did not paper over:** the route is not pinned. Changing hfBase + '/api/conversation/' to
'/api/MUTATED/' leaves all 7 tests green, because the fetch stub answers whatever URL it is given. So the tests
prove the parse and the host guard, not the endpoint the app actually calls. That is the r320 lesson in a new
place - a test that exercises behaviour without naming the value leaves the value free - and it is owed to the next
round on this file: assert the URL the script requests, by string, the way r324 pinned its selectors.

**Not verified:** no live HuggingFace page, so both payload shapes come from promptfold's source comment and its
fixture; a share link (7-char id) still goes to the DOM path. The two citations this paragraph originally called stale are NOT stale - r328
re-read both against the clone (chatgpt-api.ts is 318 lines, :122-143 and :241-301 exist and say what the KDoc
claims; grok-api.ts is 103 lines, so :85-103 exists) and the agent withdrew its own r326 claim. The defect was in
the r326 report, not in the KDoc.
## r327 — the readers' routes are values now, and a test can name the URL

**State:** 874 tests (r326: 867), 7 new, 0 removed. No build run here (no toolchain).

**Why:** r326's HuggingChat tests asserted that the script *contains* `/api/conversation/`, `/api/v2/conversations/`
and the prefix rule, which pins the fragments and leaves everything around them free. Mutating `hfBase` from
`'/chat'` to `'/chat2'` passed every test in that round and would 404 every request on a phone. The parent asked
for the URL itself to be a value, and for the other seven readers to be swept the same way.

**Checked before changing anything:** the mutation the parent described (`/api/conversation/` ->
`/api/MUTATED/`) should fail r326's `PageDataLayerHuggingChatTest.kt:80`, which is a `contains` on that exact
substring; I could not run JUnit to confirm, and said so in the report rather than accepting or dismissing the
claim. What is certainly free - and what this round closes - is the prefix's value, the route order and the
assembled URL.

**Did:**

- New `scraper/DataLayerRoutes.kt` (90 lines): the routes as constants plus a builder per reader, mirroring the
  script's concatenation one for one — `huggingChatRoutes(host, id)`, `grokResponses(id)`,
  `claudeConversation(orgId, conversationId)`, `geminiBatchexecute(reqid, lang)`.
- `PageDataLayer.kt`: the four readers interpolate those constants; the rendered script is byte-identical code to
  r326 (verified by rendering both trees and diffing with comments stripped — the only difference is that Claude's
  statement is no longer wrapped across two source lines).
- `TranscriptExtractor.kt:2308`: the tier-1 Claude read built the same URL a second time with a query nothing
  pinned; it now uses `DataLayerRoutes.CLAUDE_CONVERSATION_QUERY`, so one value test covers both readers.
- `DataLayerRoutesTest.kt` (132 lines, 7 tests): each spells out the URL for a concrete id and then asserts the
  script assembles it from the same value.

**The sweep, per mechanism** (all eight had their endpoint pinned somewhere; four had something free around it):

- **Gemini** — path and RPC id pinned at `PageDataLayerTest.kt:86-87`; `source-path=%2Fapp` and `&rt=c` were free.
  Fixed: both are constants, `geminiBatchexecute` is a value.
- **DeepSeek** — the whole path and query key pinned at `PageDataLayerTest.kt:100`. Nothing free. Left alone.
- **Perplexity** — `/rest/thread/` pinned at `PageDataLayerTest.kt:109`. Nothing free. Left alone.
- **Kimi** — the whole path pinned at `KimiDataLayerTest.kt:47`. Nothing free. Left alone.
- **Grok** — path and suffix pinned at `GrokDataLayerTest.kt:42-43`; the assembled URL was not a value. Fixed.
- **ChatGPT** — both paths pinned at `ChatGptDataLayerTest.kt:106-107`. Nothing free in the URL. Left alone.
- **Claude** — org path, segment and query pinned at `ClaudeDataLayerTest.kt:116-118`; the assembled URL and the
  tier-1 copy's query were free. Fixed.
- **HuggingChat** — both paths and the prefix rule pinned at `PageDataLayerHuggingChatTest.kt:80-81,84`; the
  assembled URL was free. Fixed.

**Decided:**

- **One home per value, in Kotlin.** The script cannot be executed by a JVM test, so the only way a JVM test can
  see the URL is for the URL to be a value the script interpolates. A constant plus a builder gives both: the value
  is asserted, and the script's assembly of it is asserted as text.
- **Only the free pieces were touched.** Four readers with nothing free were left exactly as they were; the report
  names the line that pins each one.
- **The random parts stay parameters.** Gemini's `_reqid` and `hl` are runtime values, so the builder takes them
  and the test fixes them; the fixed head and tail are constants.
- **Tier 1's Claude query uses the same constant.** It is a second copy of the same route in a different reader,
  and its query was pinned by nothing; naming the value there closes it without changing what is requested.

**Not done / not verified:**

- No build here: 874 is a count I can read, not a suite I ran. The three mutations (prefix `/chat` -> `/chat2`,
  Grok suffix dropped, Claude query dropped) are proven to fail the harness at the script level; failing the
  Kotlin tests is predicted from their assertions and is the build's to confirm.
- No live page for any reader: the URLs are asserted against the source's route strings, not a captured request.
- Gemini's request id is checked for shape only (six digits between the fixed head and tail).
- Tier-1's other routes (ChatGPT session, conversation, share) are pinned at `TranscriptExtractorTest.kt:302-303`
  and were not audited further; they carry no query.

**Verification:**

- `grep -rn "@Test" --include=*.kt app/src/test | wc -l` -> 867 on the r326 tree, 874 on the round tree, 874 on a
  copy of the r326 tree after `patch -p1`.
- Patch applies clean (`--dry-run` then real); `md5sum` of all four changed files matches the round tree. Two of
  the four are new files.
- Rendered-script diff between the two trees, comments stripped, for huggingchat / gemini / grok / claude:
  identical code apart from one line wrap in the Claude statement.
- Harness run of the generated scripts, exact string comparison of every requested URL:
  `/chat/api/conversation/<id>` on huggingface.co, `/api/conversation/<id>` on a fork host,
  `/rest/app-chat/conversations/<id>/responses?includeThreads=true`,
  `/api/organizations/org-uuid/chat_conversations/<id>?tree=True&rendering_mode=messages&render_all_tools=true`,
  `/_/BardChatUi/data/batchexecute?rpcids=hNvQHb&source-path=%2Fapp&_reqid=<6 digits>&rt=c`.
- Comparison: promptfold's own reader test (`hf-chat-api.test.ts:44-51`) has the same gap — its fake network
  branches on `url.includes("/api/conversation/")` and never asserts the URL it was handed.

**Verified here (not by the agent):** applied clean on the r326 tree. Full testDebugUnitTest BUILD SUCCESSFUL in
3m31s, 874 tests, 0 failures, 0 errors, from fresh result XML; 7 @Test in DataLayerRoutesTest. assembleDebug
2ab74db466915c42cef6f48e3c2f4deb (r326 was 0c9cf0d0). Rebuilt after restoring a mutated file: same md5.

**Why r326's mutation stayed green, which the agent doubted and I can now show:** the assertion at
PageDataLayerHuggingChatTest.kt:80 is script.contains("/api/conversation/"), and the injected script carries that
exact text in a comment two lines above the code that builds the request (PageDataLayer.kt:442-444, "// the older
/api/conversation/<id> and the newer /api/v2/conversations/<id>"). So mutating the code left the comment matching
the assertion. The pin was against a comment. That is a sharper failure than "no pin at all", because the test
looked like it held.

**The r327 pin, proven the same way:** HUGGINGCHAT_PREFIX "/chat" to "/chat2" now fails three tests -
theHuggingChatRoutesAreTheUrlsTheScriptAsks, theScriptAssemblesTheHuggingChatUrlsFromThoseValues and
theScriptAsksTheRoutesTheReaderAsks. The script interpolates the constant, so the mutated value reaches the script
and the old comment cannot cover for it.

**Not verified:** no live page for any reader; Gemini's _reqid is checked for shape only. The routes themselves did
not change in this round - the rendered script is identical to r326 apart from one statement no longer wrapped
across two source lines, which the agent checked by rendering both trees and diffing with comments stripped, and I
did not repeat.
## r328 — the DOM and session-API reads report their blocks, and say what they cannot count

**State:** 880 tests (r327: 874), 6 new, 0 removed. No build run here (no toolchain).

**Why:** the `- **Integrity**:` line existed only for the data-layer readers (r318). The DOM read and the
session-API read share `parseEvaluateJavascriptResult` (`TranscriptExtractor.kt:4665`) and wrote no such line, so a
file captured on either path said nothing about blocks at all.

**The DOM path: a refusal with a reason, and a number that is true.** The DOM path is handed text runs, not
blocks; every run goes through `classifyTextBlocks` (`:240`) and nothing falls through unclassified. So "blocks it
saw and did not classify" is always zero, and printing zero would read like completeness when the blocks the page
rendered as images, artifacts or tool output never reach the reader at all. Counting those would mean defining what
a DOM block is — the taxonomy r320 established no project has. The line therefore states what it can prove and what
it is not:

`- **Integrity**: 3 block(s) classified from 2 turn(s) (code 1, math 0, quote 0, table 0, list 0, text 2); this
path reads text runs, so anything the page rendered as an image, an artifact or tool output is not in this file and
is not counted.`

**The session-API path: a real count, in the payload's own names.** The payload declares its block types, so the
ones the reader declines to read are counted under those names, not ours:

- ChatGPT (`processChatGptConversation`, `:2119`): `content_type` skips (`thoughts`, `reasoning_recap`,
  `model_editable_context`, `user_editable_context`, `tether_browsing_code` — `:2173`), the `file_search` node
  (`:2175`), tool nodes without an image (`:2180`), and unreadable content parts (`:2217`). Visually hidden
  messages and thinking preambles are not counted: they are the page's plumbing, not declared content.
- Claude (`:2356`): every `content` block whose `type` is not `text`.
- The counts travel as `unread` in the payload the script returns (`:1987`), and the line is built by
  `TranscriptIntegrity.textPathLine` (`TranscriptIntegrity.kt:95`, fixed type order at `:120`). No `unread` keeps
  the DOM sentence, so one parser serves both paths.

**Did:**

- `TranscriptIntegrity.textPathLine` + `BLOCK_TYPE_ORDER` (`TranscriptIntegrity.kt:95`, `:120`).
- `finishSuccess` gained the `unread` parameter and the payload field (`TranscriptExtractor.kt:1971`, `:1987`);
  both callers pass their counter (`:2272`, `:2371`).
- ChatGPT and Claude tier-1 readers count what they skip (`:2156`, `:2341`, bumps at `:2173`, `:2175`, `:2180`,
  `:2217`, `:2356`).
- `parseEvaluateJavascriptResult` computes the counts from the finished message list and the payload's `unread`,
  and passes the note to the header writer (`:4752-4779`). All three call sites get it
  (`BrowserViewModel.kt:1654`, `:3286`, `:5269`).
- `TextPathIntegrityTest.kt` (117 lines, 6 tests), each asserting a whole line.

**Decided:**

- **The DOM gets a classified count and an explicit limitation, not a fabricated unclassified count.** A zero would
  be worse than no line, and a count of element types would be the taxonomy r320 forbade.
- **The skipped count uses the payload's own type strings.** No table of block types was written; the names come
  out of the provider's JSON at runtime, which is also why the tests can only pin the shape and the counting, not a
  fixed vocabulary.
- **Plumbing is not counted.** Visually hidden messages, thinking preambles and system turns are not content the
  payload declared, so they stay out of the number.
- **One shape.** Both lines start `- **Integrity**: `, and the data-layer `Report` path still takes precedence, so
  nothing about the data-layer files changed.

**Corrected from r326:** the two promptfold citations I reported as stale are **correct**, and my r326 report was
wrong about both. `chatgpt-api.ts` is 318 lines (`:122-143` is `linearBranch`, `:241-301` is
`normalizeChatGptConversation`), and `grok-api.ts` is 103 lines, so `:85-103` exists and is
`captureGrokConversation` with the route at `:91`. I should have checked the file lengths before writing that
paragraph. No code change was needed; if the r326 NOTES entry was merged, its "stale citations" paragraph needs
this correction.

**Not done / not verified:**

- No build here: 880 is a count I can read, not a suite I ran. The six Kotlin tests have never been compiled; their
  expected lines were cross-checked against a port of the concatenation, which is not a test run.
- No live page: the ChatGPT and Claude fixtures are shaped from the fields the reader already reads.
- The DOM line's numbers are the classifier's own; a table shows as `table 1` because `classifyTextBlocks`
  recognised it.
- Images, artifacts and tool output in a DOM capture are still absent from the file. The line says so; it does not
  recover them.

**Verification:**

- `grep -rn "@Test" --include=*.kt app/src/test | wc -l` -> 874 on the r327 tree, 880 on the round tree, 880 on a
  copy of the r327 tree after `patch -p1`.
- Patch applies clean (`--dry-run` then real); `md5sum` of all three changed files matches the round tree; one of
  the three is new.
- Rendered session-API script diffed between the two trees: only the intended hunks (parameter, payload field, two
  counters, four count calls).
- Harness run of the generated script: `PASS chatgpt unread {"thoughts":1,"execution_output":1}` and
  `PASS claude unread {"tool_use":1,"thinking":1}`, with the text turns counted as messages, not as skipped blocks.
- Two mutations fail the harness: removing the ChatGPT `bumpUnread(cType)` drops `thoughts` from the map; disabling
  the Claude non-text branch empties it.

**Verified here (not by the agent):** applied clean on the r327 tree. Full testDebugUnitTest BUILD SUCCESSFUL in
3m06s, 880 tests, 0 failures, 0 errors, from fresh result XML; 6 @Test in TextPathIntegrityTest. assembleDebug
8c7295144b0594d4d18f95f3b5066db7 (r327 was 2ab74db4), "this path reads text runs" in classes10.dex, so the DOM
sentence is in the shipped app. Rebuilt after restoring a mutated file: same md5.

**The value pin:** "this path reads text runs" changed to "this path reads MUTATED runs" fails three tests -
anEmptyUnreadMapKeepsTheTextOnlySentence, theLineListsKnownTypesInAFixedOrderAndUnknownTypesLast and
aDomReadStatesWhatItClassifiedAndWhatItCannotSee.

**The r326 citation claim, withdrawn by the agent and corrected above in place.** It re-read both files against the
clone: chatgpt-api.ts is 318 lines and grok-api.ts is 103, so both cited ranges exist and say what the KDoc says.
Its r326 report was wrong, not the KDoc. That is the third round in a row where a claim about our own record needed
checking against the file - the pattern is worth naming: the agent's prose about citations is less reliable than
its code, and every citation it writes should be read back against the file before it goes into NOTES.

**Not verified:** no live page; the ChatGPT and Claude fixtures are shaped from the fields the reader already
reads. The DOM line's numbers are the classifier's own, and a DOM capture still does not contain images, artifacts
or tool output - the line now says so in the file rather than leaving the gap silent.
## r329 — the capture gate: a page that is not the provider's refuses before the read

**State:** 888 tests (r328: 880), 8 new, 0 removed, 0 deletions in the patch. No build run here (no toolchain).

**Why:** r322 narrowed `copilot-gh` to `github.com/copilot` and recorded the other half in its own KDoc
(`ScraperConfigRepository.kt:316-330`): a copilot-gh tab that navigates to a repository still resolves to its own
profile through the provider-id fallback in `getProfile` (`:447`), so the read ran against a page the profile has no
selectors for, and r312's empty-capture guard - which fires after the read - was the only thing stopping a bad save.

**Did:**

- New `scraper/CaptureGate.kt` (81 lines): `refusal(profile, providerLabel, currentUrl)` (`:54`) returns a `Refusal`
  or null, using `ScraperConfigRepository.matchesHostPattern` - the same matcher profile resolution uses - so a page
  the profile claims is never refused. `Refusal` carries the profile id, the user-facing label, the profile's host
  rule and the page (`pageOf`, `:76`: host plus path, query and fragment dropped); `sentence()` (`:42`) is the user's
  words.
- `BrowserViewModel.obtainTranscript` - "the one place that decides how a transcript is produced" - gates at the top
  (`:4741`), before any script is injected or endpoint asked, logs `CAPTURE_REFUSED`, and returns a new
  `ExtractionOutcome.Refused` (`:4714`). Both capture entry points show it as a snackbar (`:2590`, `:5808`) after
  clearing `isExtracting` and the "Preparing the transcript..." message.
- `CaptureGateTest.kt` (106 lines, 8 tests).

**What the user sees** (a Copilot tab on a repository):

> This tab is on github.com/torvalds/linux, which is not a GitHub Copilot page (GitHub Copilot pages are
> github.com/copilot). Nothing was captured. Open a GitHub Copilot conversation and capture again.

Before this round the same situation ended in "The chat history did not finish loading within 3 minutes", which
describes a load problem that never happened.

**Decided:**

- **The gate does not replace profile resolution.** `getProfile`'s fallback stays; it is still needed when there is
  no URL (`BrowserViewModel.kt:6402`) or when a tab is on the provider's own site outside its patterns. The gate only
  speaks when a URL exists and contradicts the profile.
- **`generic` is exempt by name.** It has `hostPatterns: []` by design (r222) and is every unclaimed site's profile;
  refusing on it would refuse every capture on a site with no profile. A test pins the exemption.
- **No URL, no judgement.** Null, blank, `about:blank` and `chrome://` pages are left alone: a refusal there would be
  a guess.
- **One sentence, three facts**: the page, the rule, and the next step. A refusal with no next step is a dead end.
- **Nothing widened.** No new state, no new persistence; the outcome variant is the only new type, and it exists so
  both entry points say the same thing.

**Not done / not verified:**

- No build here: 888 is a count I can read, not a suite I ran. The eight tests have never been compiled.
- No device: the snackbar wiring (obtainTranscript -> Refused -> both callers) has no JVM test, so the build is its
  word, and how the sentence wraps at his text size is unverified.
- The trade: a provider whose conversations live on a host its profile does not list would now refuse instead of
  trying. The fix belongs in that profile's `hostPatterns`.
- Qwen was not touched: no case was found where the provider-id fallback is needed to make a legitimate capture
  work, so the second item did not apply this round.

**Verification:**

- `grep -rn "@Test" --include=*.kt app/src/test | wc -l` -> 880 on the r328 tree, 888 on the round tree, 888 on a
  copy of the r328 tree after `patch -p1`.
- Patch applies clean (`--dry-run` then real); `md5sum` of all three files matches the round tree. Two of the three
  are new files; the patch has no deleted lines at all.
- Mutation predictions, one value each in `CaptureGate.kt`: rewording "Nothing was captured." fails tests 1 and 7;
  removing the `generic` exemption fails test 5; `pageOf` returning the host alone fails test 3; dropping the
  `http(s)` guard fails test 6.
- The sentence was cross-checked against a port of its concatenation and matched character for character (a check of
  my punctuation, not a test run).
- Comparison: promptfold picks its reader the same way and does not have the bug -
  `apps/extension/src/content/capture.ts:309` (`ADAPTERS.find((a) => a.matches(hostname)) ?? genericDomAdapter`),
  with `matches(host)` declared at `:45` and the generic fallback at `:118`.

**Verified here (not by the agent):** applied clean on the r328 tree. Full testDebugUnitTest BUILD SUCCESSFUL in
3m30s, 888 tests, 0 failures, 0 errors, from fresh result XML; 8 @Test in CaptureGateTest. assembleDebug
8808f65a7a5e80195486c0f1577b833f (r328 was 8c729514), "Nothing was captured" in classes10.dex, so the refusal
sentence is in the shipped app. Rebuilt after restoring a mutated file: same md5.

**The value pin:** "Nothing was captured." changed to "Nothing was MUTATED." fails two tests -
aTabWithNoLabelUsesTheProfilesOwnName and aCopilotTabOnARepositoryIsRefusedWithThePageAndTheRule.

**What this round really buys, stated plainly:** before it, a Copilot tab on a repository ended in "the chat history
did not finish loading within 3 minutes", which described a load that never happened. The gate now names the page,
the rule and the fact that nothing was captured. The gate uses the same matcher profile resolution uses, so a page
the profile claims can never be refused, and `generic` is exempt by name because it owns every unclaimed site.

**Not verified:** no device, so the snackbar wiring is the build's word and the sentence's wrapping at his text size
is unverified. The one trade named by the agent: a provider that moves its conversations to a host its profile does
not list would now refuse instead of trying, and the fix belongs in that profile's hostPatterns.
## r330 — Qwen Studio gets a data-layer reader, from ophel's adapter

**State:** 896 tests (r329: 888), 8 new, 0 removed. No build run here (no toolchain).

**Why:** Qwen had a profile (`chat.qwen.ai`) and no data layer, so a capture read the page's DOM only.

**The survey** (every clone, `rg -il qwen`, lockfiles/node_modules/dist/build/vendor excluded; "nothing" = no
mention anywhere, and the absence is the finding):

- **ophel** (GPL-3.0, cc7decd3) — reads Qwen by API **and** DOM: `src/adapters/qwen-studio.ts:1667-1685` (route +
  headers), `:3762-3782` (token -> Bearer), `:1694-1708` (response shape, pagination), `:1615-1651` (merge, branch,
  roles), `:1750-1815` (assistant text); branch rule `src/adapters/qwen-studio-history-outline.ts:75-95`; host
  `src/constants/defaults.ts:302`; DOM `src/adapters/qwen-studio-config.ts:128-139`.
- **ace** (AGPL-3.0, d1ff138) — the same route, independently: `packages/decant-core/ai/qwen.js:4-12`
  (`getQwenChatId`), `:15-35` (`orderQwenHistory`, the same parentId walk); fixture
  `tests/fixtures/qwen-chat.html`.
- **agent-bubbles** — a fixture (`tests/fixtures/browser-qwen.html`), no reader. **Multi-Web-Chat** — drives the
  page only (`adapters/qwen-chat.js`, 49 lines of setPrompt/submit). **webagent** — a provider link
  (`electron/providers.ts:90`). **ai-gate** — a logo and a README line. **PyScrappy** — an Ollama model name
  (`cli.py:95`). **phoenix** — an OpenAI-compatible API mention (`llm-provider.ts:4`). **promptfold**, **engram**,
  **MoveChat** — a lockfile entry and README text. **18 projects** (aihub, cri, chathub, chat2api, chatpassport,
  chatgpt-exporter, ai-chat-exporter, claude-chat-exporter, har-schema, har-validator, lcbox, scrapemend,
  web-to-app, webmcp-extension, WebMCP, AyAIs, Android-WebMonkey, AI-MarkDone) — nothing.

**Did:**

- `DataLayerMechanism.QWEN` (`PageDataLayer.kt:129`): id `qwen`, label `qwen chat v2 history`,
  `readTimeoutMs = 6_000L`, `takenFrom` carrying the ophel/ace cites.
- In-page branch: id from `/c/<hex>`, token from `qwen_access_token_state` then `token`, `Bearer` unless already,
  `GET /api/v2/chats/<id>?direction=up&limit=100[&cursor=]`, pages backwards while `has_more_older` and the cursor
  advances (max 100 pages), merges `history.messages` into one map and keeps the first page's `currentId`.
- `parseQwenChatHistory` (`:1166`): the branch walk (missing parent / cycle / no `parentId` / no `currentId` ->
  nothing), user/assistant only, assistant text from `content_list` phases except thinking/image/tool phases then
  `content`, user text plus `- Attachment: <name>`.
- `PageDataLayerQwenTest.kt` (8 tests).

**Decided:**

- **Add the reader, do not invent one.** Route, headers, token keys, response shape, branch rule and text rules are
  all quoted; nothing was inferred from the provider's name or from a similar provider.
- **Refuse rather than truncate.** An unresolvable branch returns nothing and the DOM path runs, which is ophel's
  own rule (`qwen-studio-history-outline.ts:68-95`) and ace's (`qwen.js:15-35`).
- **Thinking blocks are not written**, matching ophel's default export; a phase name this reader does not know is
  appended as text rather than dropped, so the failure mode cannot lose text silently.
- **The DOM selector set was not replaced.** ophel's selectors are quoted in the report for a follow-up; the
  profile already carries the two message class names, and unverified selectors were not worth shipping this round.

**Not done / not verified:**

- No build here: 896 is a count I can read, not a suite I ran.
- No live Qwen page: the fixtures are shaped from ophel's interfaces (`qwen-studio.ts:158-196`), not a captured
  response. The token keys and the `source: web` header are ophel's, and a site change would show up as
  `no_token` / `http_401` / `unexpected_shape` in the diagnostic log rather than as a wrong file.
- ophel's DOM selectors and the thinking card are not in our profile.

**Verification:**

- `grep -rn "@Test" --include=*.kt app/src/test | wc -l` -> 888 on the r329 tree, 896 on the round tree, 896 on a
  copy of the r329 tree after `patch -p1`.
- Patch applies clean (`--dry-run` then real); `md5sum` of both changed files matches the round tree; the patch's
  three deleted lines are the `when` catch-alls rewritten in place.
- Harness run of the generated page script: `PASS qwen merged ["m1","m2","m3"] currentId m3`, with two calls -
  `?direction=up&limit=100` then `&cursor=m2` - and `Authorization: Bearer TOK-123` from
  `qwen_access_token_state`.
- Mutation: `limit=100` -> `limit=50` makes the same harness FAIL on the requested URL.

**Verified here (not by the agent):** applied clean on the r329 tree. Full testDebugUnitTest BUILD SUCCESSFUL in
3m14s, 896 tests, 0 failures, 0 errors, from fresh result XML; 8 @Test in PageDataLayerQwenTest. assembleDebug
6cea79d71d5f3f32e3d32f40e6c3ca01 (r329 was 8808f65a), qwen_access_token_state found twice in classes10.dex, so the
reader is in the shipped app. Rebuilt after restoring a mutated file: same md5.

**The value pin:** the route's limit=100 changed to limit=50 fails
theScriptAsksTheHistoryRouteWithThePagesOwnBearerAndPagesByCursor.

**What the survey actually establishes:** ophel reads Qwen by API and DOM (qwen-studio.ts:1667-1685 route,
:3762-3782 token, :1694-1708 shape and pagination, :1615-1651 merge and branch, :1750-1815 assistant text;
qwen-studio-config.ts:128-139 DOM) and ace reads the same route independently (qwen.js:4-12, :15-35). Six other
projects mention Qwen without reading it - a fixture, a page driver, a provider link, a logo, an Ollama model name,
an OpenAI-compatible mention - and eighteen mention it nowhere. That is the first provider in this run where the
evidence came from two projects agreeing on a route rather than one.

**Not verified:** no live Qwen page, so the fixtures come from ophel's interfaces and a site change would surface as
no_token/http_401/unexpected_shape in the diagnostic log rather than as a wrong file. Thinking blocks are not
written, matching ophel's default export. ophel's DOM selector set is quoted in the report and deliberately not
shipped in the same round as the reader.
## r331 — Qwen's DOM selectors carry ophel's set as well as ours

**State:** 900 tests (r330: 896), 4 new. No build run here.

**Why:** r330 shipped Qwen's data layer and left ophel's DOM selectors quoted but unshipped.

**Did:** re-read `ophel@cc7decd3 src/adapters/qwen-studio-config.ts:128-137`, then added the three selectors our
profile lacked - `.chat-user-message-wrapper` (`:129`), `.user-message-content` (`:131`), `pre.qwen-markdown-code`
(`:136`) - to `userMessageSelector`, `messageTurnSelector` and `codeBlockSelector`, keeping every existing entry.
`selectorsVerified: false` added explicitly, `selectorSource` names ophel with those lines and the rest as the r298
pack's generic set, "not checked against a live page". `QwenProfileSelectorsTest.kt` (4 tests).

**Decided:** keep both sets rather than replace (ophel's are unverified here, ours are already in use); the flag
stays false because no page was opened.

**Not verified:** no build here; no live page.

**Next:** `HarExport.kt:24` says MIT for har-schema; the clone's `LICENSE` is the ISC text ("Copyright (c) 2015,
Ahmad Nassri" + the ISC permission sentence), so the NOTICE is right and the comment needs the one-line fix.

**Verification:** tests 896 -> 900 on the round tree and on a patched copy; patch applies clean, md5 matches, asset
still parses; mutation deleting `.chat-user-message-wrapper` fails two tests.

**Verified here (not by the agent):** applied clean on the r330 tree; the asset still parses as JSON with 149
profiles. Full testDebugUnitTest BUILD SUCCESSFUL in 1m27s, 900 tests, 0 failures, 0 errors, from fresh result XML;
4 @Test in QwenProfileSelectorsTest. assembleDebug 5e72352b3e3dc91bca5fdc3330d72811 (r330 was 6cea79d7), and the
packaged assets/scraper_profiles.json carries .chat-user-message-wrapper three times, so the additions are in the
shipped app.

**The value pin:** deleting .chat-user-message-wrapper from the asset fails two tests -
ophelsUserSelectorsAreThereAlongsideOurs and theTurnSelectorCarriesTheSameAdditions.

**Not verified:** no page opened, which is why selectorsVerified stays false. The three additions are ophel's names
at cc7decd3, not a live reading of chat.qwen.ai.
## r332 — licence record audit: har-schema corrected, the record gap named

**State:** 904 tests (r331: 900), 4 new. No build run here.

**Why:** a wrong licence line is the one error here that could cost the owner something if he ever distributes.

**Did:** `HarExport.kt:24` said har-schema MIT; the clone's `LICENSE` is ISC ("Permission to use, copy, modify,
and/or distribute this software for any purpose with or without fee is hereby granted…"), and the NOTICE already
said ISC. The comment now says ISC and quotes that line. The NOTICE's Notes bullet that said the comment was "left
for the next round" now records the fix. A new Notes bullet names the three projects the code cites with no entry -
aihub (GPL-3.0, `521dd10a`), MoveChat (MIT), ai-chat-exporter (MIT, `24cde81c…`) - with the files that cite them,
and says each still needs its commit, file list and lines. `LicenceClaimsTest.kt` (4 tests).

**The sweep:** every in-code licence mention compared against the clone's `LICENSE` and the NOTICE entry. All
agree except har-schema. Three projects have correct licences in code but no NOTICE entry - the gap is now
visible. Every clone was present, so every row is a fresh read.

**Decided:** the gap is recorded, not filled - inventing a commit or a file list to complete an entry would be
worse than the gap. The stale note is corrected in place rather than left to describe a defect that is gone.

**Not verified:** no build here; the clone comparison is this round's read, not something the build re-runs. The
tests pin the tree's internal consistency (NOTICE vs sources), which is what a build can check.

**Verification:** tests 900 -> 904 on the round tree and on a patched copy; patch applies clean; md5 matches;
`grep har-schema` over `src/main` pairs it with MIT zero times. Mutation: restoring the MIT claim fails two tests,
changing the NOTICE to MIT fails one.

**Verified here (not by the agent), and the patch needed two fixes before it could run.** The agent's NOTICE hunk
was cut against the pre-r319 NOTICE and did not apply, so I applied HarExport.kt and the new test from the patch and
made the NOTICE edit by hand from the hunk's own text; the tree's NOTICE is now 294 lines with the har-schema
correction and the gap section naming aihub, MoveChat and ai-chat-exporter.

Then the new test failed three of four, and both failures were the agent's own defects, not the tree's:
- `File("NOTICE")` - the unit-test working directory is the app module, so the repo-root NOTICE is one level up;
  the test now tries NOTICE, ../NOTICE and ../../NOTICE and fails with the absolute path it searched.
- theHarExportCommentNamesIscAndQuotesTheLicenceLine asserted the ISC grant as one line, but KDoc wraps it; the
  test now flattens the comment before comparing.

Both fixed by me in the same file, and then: full testDebugUnitTest BUILD SUCCESSFUL in 32s, 904 tests, 0 failures,
0 errors, from fresh result XML. assembleDebug 015dd017f806ee3cc2dad19ccddc486a (r331 was 5e72352b). The APK differs
because the test source and the comment are compiled into debug artefacts; no runtime code changed.

**The lesson, fourth round running:** a test that reads a file by a bare relative path is the same class of bug as
one that asserts a constant against itself - it passes where the agent wrote it and fails where the build runs it.
The agent has no build; that is why its file-reading tests need a path that is found rather than assumed.

**Not verified:** the clone comparison is this round's read of each LICENSE, not something the build re-runs. The
tests pin the tree's internal consistency (NOTICE against sources), which is what a build can check; the five
projects named in the gap section still need their commits, file lists and lines before they can be entries.

## r333 - the entries the code was owed, merged rather than pasted

Record only. NOTICE and two test files; no runtime code, so the APK is byte-identical to r332
(015dd017f806ee3cc2dad19ccddc486a) - the honest signature of a record round. Tests re-counted here from the result
XML: 906, 0 failures, 0 errors (r332: 904).

**Why it exists.** r332's licence sweep found that the code cites projects the NOTICE did not carry an entry for.
This round turns that gap into entries with the clone's own commit, licence, files and lines, and with the lines on
OUR side that carry each citation, because a record that names only the source cannot be checked against the tree.

**What the agent got wrong, and how it was fixed.** It reported three projects with no entry: aihub, MoveChat and
ai-chat-exporter. Two of those were right and one was not - ai-chat-exporter has had an entry since the r319
reconstruction (commit 24cde81, rounds r279, r280, r284, r285, r287), which the agent could not see because it was
reading its own workspace's NOTICE rather than this tree's. Pasting its three blocks would have created a second
ai-chat-exporter entry, and this file's own first rule is that a project named by several rounds gets one entry.
So the three blocks were merged: aihub's entry gained r266 and r271 and an "our side" line on every item; MoveChat's
gained the attachment item and its full commit; ai-chat-exporter's gained the `files/` layout item. The Notes
bullet that described the gap now says what closed it.

**Three more fixes of mine.** The commit line had the clone's HEAD and the ledger's short form in a parenthetical,
which broke the new test's contiguous "commit <sha> licence <id>" assertion - the short-form note moved into the
taken text, where it belongs. The r332 test that asserted the gap bullet ("do not yet have an entry above") was
asserting a sentence this round deleted, so it was rewritten to assert the sentence that replaced it, with its
reason in the KDoc rather than being quietly dropped. And the patch's own NOTICE hunk failed again against this
tree - the agent moved that edit to paste-ready text, which is the right response to last round's failure.

**Verified here:** every one of the sixteen "our side" citations read back with sed at the stated line - all sixteen
land on a line that cites the right project and file. Full suite 906 green. The APK is unchanged, as it should be.

**Still open, deliberately:** MoveChat's and ai-chat-exporter's round numbers are written "r?" because the adopting
KDocs cite the file and commit without a round, and a round invented here would be a claim about our own record
that nothing supports.
## r334 — the free-only switch says the rule it applies

**State:** 910 tests (r333: 906), 4 new. No build run here.

**Audit (the three 2026-12-17 asks, all present):** failover `CompressionSettingsRepository.kt:584`; free-only rule
`:526`/`:564` with its switch at `SettingsScreen.kt:1214-1215` and backup key `SettingsBackup.kt:54`; cooldown
store `ProviderCooldowns.kt` with its view `ShellDialogs.kt:142`, wired at `BrowserScreen.kt:438`.

**Defect found:** the switch's description named two of the three rules `freeOnlyRefusal` applies and omitted the
one a user trips most - an endpoint matching no preset is refused (a LAN address), while `localhost`, `127.x` and
`10.0.2.2` are allowed.

**Did:** `freeOnlyRuleSentence()` added at `CompressionSettingsRepository.kt:534`, next to the rule;
`SettingsScreen.kt:1208` renders it and the old copy is gone (its second half kept as a suffix).
`FreeOnlyRuleSentenceTest.kt` (4 tests), the file-reading one locating `SettingsScreen.kt` by walking up.

**Decided:** the sentence lives beside the rule rather than in the screen, so a change to one is a change the test
sees in the other; the behaviour is untouched, only the words.

**Not verified:** no build here; no device, so the longer description's wrapping in the row is unverified.

**Verification:** tests 906 -> 910 on the round tree and on a patched copy; patch applies clean; md5 matches.
Mutations named: sentence wording fails test 1, restoring the old literal fails test 4, allowing a LAN address
fails test 2.

**Verified here (not by the agent):** applied clean on the r333 tree. Full testDebugUnitTest BUILD SUCCESSFUL in
3m17s, 910 tests, 0 failures, 0 errors, from fresh result XML; 4 @Test in FreeOnlyRuleSentenceTest. assembleDebug
c3a9cfb68a10fdb9dbb90feb41ec7f4b (r333 was 015dd017), and "matches no preset" is in classes3.dex, so the generated
sentence is in the shipped app. Rebuilt after restoring a mutated file: same md5.

**The value pin:** "matches no preset is refused" changed to "matches no preset is ALLOWED" fails
theSentenceNamesAllThreeRules.

**The audit this round rests on, since it is the answer to a question he asked five days ago:** all three of his
asks exist. Failover chain at CompressionSettingsRepository.kt:584 with the endpoint model at :121 and skip rules at
:322/:546; free-only rule at :526 and :564 with the switch at SettingsScreen.kt:1214-1215, state at :197-198, save
at :295/:320, menu filter at :625 and the count in the refusal at :1081; cooldown store in ProviderCooldowns.kt with
the view at ui/components/ShellDialogs.kt:142, wired at BrowserScreen.kt:438 and listed in Settings at :1125.

**The defect, and why it is the right size:** the switch's description named two of the three rules the rule applies.
The third - an endpoint matching no preset is refused because its price is unknown - is the one a user trips with a
self-hosted server on a LAN address, and only the refusal message said it. The sentence is now built beside the rule
(freeOnlyRuleSentence at :534) so the words cannot drift from the behaviour, which is the same discipline the
selectors and thresholds got in this run.

**Not verified:** no device, so how the longer description wraps in its row is the build's word, not a look.

## r335 — free-only mode on every request path

**State:** 912 tests (r334: 910), 2 new. No build run here.

**Audit:** (1) the failover chain asks `freeOnlyRefusal` for every endpoint (`CompressionSettingsRepository.kt:606`)
and the main send path does too (`CompressionService.kt:585`), but `testConnection` (`:258`) and `listModels`
(`:339`) sent to `settings.baseUrl` without asking - **defect, fixed** at `:268`/`:350`. (2) the cooldown view does
say when (`ProviderCooldowns.describe :176-188`, refreshed every 30 s at `BrowserScreen.kt:431-437`). (3) retries
before the cooldown ends are intended: `order()` moves resting providers to the back (`:262-278`), "Try again"
clears the cooldown (`BrowserScreen.kt:443-446`), a new tab or a restored document does not touch the sidecar.

**Did:** the two guards, returning the rule's own sentence through the existing result types.
`FreeOnlyRequestPathsTest.kt` (2 tests).

**Decided:** one defect fixed, the other two answers reported rather than changed, per the round's instruction.

**Not verified:** no build here; no device; the guard returns before any socket opens.

**Verification:** tests 910 -> 912 on the round tree and on a patched copy; patch applies clean; md5 matches.
Mutation: removing either guard fails its test.

**Verified here, not by the agent's word:** full suite on this tree, 912 tests, 0 failures, 0 errors from fresh
result XML (r334 was 910); 2 @Test in FreeOnlyRequestPathsTest.kt, and the class fails when either guard is removed.
assembleDebug b814841b08b897d63e3a4530108c265b (r334 was c3a9cfb6), and the compiled testConnection$2 and
listModels$2 classes both carry a freeOnlyRefusal call that was not there in r334 - classes3.dex shows three
references where r334 had one.

**One thing left undecided, and it is a real choice:** in testConnection the free-only guard now runs before the
API-key check, so a keyless paid endpoint with free-only on reports the free-only reason instead of "API key
required". Both are true; only the order is a judgement.

**Decision on the one thing left open at r335, his call at 227580279 ("مش هتفرق، شوف الافضل"):** the free-only
guard stays before the API-key check in `testConnection`. A key would not make the request go through, so the
free-only sentence is the actionable one and "API key required" would send the user to fix the wrong thing.
No code change: the tree as shipped already does this. A later round must not flip the order.

## r336 — the three least-verified readers, wire by wire

**State:** 914 tests (r335: 912), 2 new. No build run here.

**Why:** r335 asked for correctness rather than existence. The nine readers are the `DataLayerMechanism`
entries (`PageDataLayer.kt:24`); this round audits grok, kimi, huggingchat against the sources in their own
KDoc - endpoint, request shape, response path and the exact field each answer comes from, both sides cited.

**Did:** the audit table for each of the three, in the report. One defect fixed: `optString` turns a non-string
field into its JSON text, so HuggingChat exported `[hello, world]` as a user message where the source keeps only
a string (`hf-chat-api.ts:45`); the same rule now applies to the title (`:50`). Helper `stringField` at `:1130`,
used at `:1152` and `:1278`. Two tests, `PageDataLayerHuggingChatTest.kt:115`, `:131`.

**Decided:** Kimi's five missing headers, its expired-token preference, its branch seed and the Grok/Kimi
coercion are reported, not patched - the first three cannot be proved without a device or would re-open r316, and
one defect per round is the rule. Kimi's seed stays as r316 left it; the reference's `unique[0]` seed is quoted in
the report so the difference is on the record rather than smoothed.

**Not verified:** no build here; no live payload from any provider; no device.

**Verification:** tests 912 -> 914 on the round tree and on a patched copy of the r335 tree; patch applies clean;
md5 matches both files. Mutation: on the r335 tree the content test sees 2 messages instead of 1 and the title
test sees an object's text instead of null.

**Verified here, not by the agent's word:** full suite on this tree, 914 tests, 0 failures, 0 errors from fresh XML
(r335 was 912); PageDataLayerHuggingChatTest.kt now holds 9 @Test. Mutation proof run, not assumed: reverting
`stringField` to `obj.optString(key)` fails exactly the two named tests - aNonStringContentIsDroppedRatherThanTurnedIntoText
and aNonStringTitleIsNotUsed - 2 failures out of 9. assembleDebug 36075dfc99c8eeb039ddc1d73239cf6e (r335 was
b814841b), and `stringField` is a method on the compiled PageDataLayer class and a string in the shipped dex.

**Still open, and it is the larger half:** the same coercion is reported in the Grok reader (`query`/`message`) and
the Kimi reader (`text.content`), both guarded by their sources. Not fixed this round because the round fixed one
defect, but it is a real divergence and the next reader round should take it.

## r337 — ChatHub, read from the page's own storage

**State:** 925 tests (r336: 914), 11 new. No build run here.

**Why:** he ordered ChatHub as a page the app can open and capture. The saved page he sent carries none of the
app's JS (`grep` for `assets/*.js` over the MHT: 0 hits), so the round read the live app instead.

**Did:** read `app.chathub.gg/assets/manifest-c8e651e2.js` (the route table: `c/:historyId`, `chat/:botId`,
`group-chat/:groupChatId`, and no api route that returns a conversation), `assets/chat-history-GGKryRjp.js` (the
`chathub-db-<scope>` database, `chat-history` store keyed by id, record `{id,title,bots:[{botId,conversationId}]}`)
and `assets/conversation-Cjzoj4LK.js` (idb-keyval `keyval-store`/`keyval`, keys `conversations:<botId>` and
`conversation:<botId>:<cid>:messages`, `{schemaVersion:2,payload:{...parts}}`). Added `DataLayerMechanism.CHATHUB`,
the IndexedDB reader (`PageDataLayer.kt:614`), `parseChatHubConversation` (`:1318`), the `chathub` profile (host
`app.chathub.gg`, selectors unverified) and the catalogue entry that claims it. Also fixed r336's two remaining
coercions: Grok `query`/`message` (`:1212-1214`) and Kimi `text.content` (`:1118`) now go through `stringField`,
one test each.

**Decided:** no fetch is attempted for ChatHub - there is no conversation endpoint, and a guessed one would 404 on
his phone. `/chat/:botId` is not read (no conversation id in the URL) and says so. A multi-bot conversation is
grouped by bot because that is how the store keeps it. `pricing`/`privacy` are left unknown rather than invented;
`loginRequired` sits at the schema default and is named as unverified.

**Not done:** the duplicate `DataLayerMechanism.QWEN` branch in `parseDataLayerPayload` (`:976`, `:984`) is
reported, not deleted.

**Verification:** tests 914 -> 925 on the round tree and on a patched copy of the r336 tree; patch applies clean;
md5 matches all seven changed files. Mutations for him to run: revert the Grok, Kimi or ChatHub field to
`optString` and the named test must fail.

**Verified here, not by the agent's word:** full suite on this tree, 925 tests, 0 failures, 0 errors from fresh XML
in 101 files (r336 was 914 in 100). Three mutations run, one per claim: grok back to `optString` fails
`aNonStringFieldIsNotATurn` (expected 1 message, got 2); kimi back to `optString` fails `aNonStringTextBlockIsNotText`
(expected "the real answer", got `["a","b"]`); the ChatHub part text back to `optString` fails
`aNonStringTextIsNotText` (expected 1, got 2). assembleDebug 9f4904f7aca93e1dcd1359bbb1030e59 (r336 was 36075dfc);
`chathub-db-` and `CHATHUB` are in classes10.dex, and `chathub` appears three times in the shipped
scraper_profiles.json and four times in provider_catalog.json.

**What this round does not do, stated rather than smoothed:** only the multi-chat page (`c/:historyId`) reads - a
single chat at `/chat/:botId` has no conversation id in the URL, so the reader stops with `no_conversation_id` and the
DOM path runs. A multi-bot conversation comes out grouped by bot, because the store keeps each thread separately and
the payload carries no cross-bot order. `loginRequired` sits at the schema default `false` because nothing proved it
either way. And the IndexedDB walk has never run against a real page: `indexedDB.databases()` is how the history
database is found, and a WebView without it reports `no_history_record` and falls back to the DOM.

## r338 — three more readers audited; Kimi's token rule moved where a test can reach it

**State:** 937 tests (r337: 925), 12 new. No build run here.

**Why:** r336's method continued - gemini, deepseek, perplexity wire by wire against promptfold's adapters - plus the
Kimi token selection r336 reported and left alone.

**Did:** the audit tables (endpoint, request, response path, field, both sides cited). Gemini and Perplexity match
their sources on every wire fact; the only Perplexity difference is ours skipping a body equal to the query. Two
fixes: (1) DeepSeek's parser probed one location for the message array where the source probes three
(`deepseek-api.ts:52`), so `biz_data.messages` and `data.messages` payloads were dropped to the DOM - widened at
`TranscriptExtractor.kt:1498-1501`, 4 tests. (2) Kimi's token choice moved out of the page script into
`scraper/KimiAuth.kt` (`pick :43`, `isUsable :51`), with the script collecting candidates (`PageDataLayer.kt:409`,
`:451`) and `BrowserViewModel.kt:4356-4376` making the second start with the chosen token.

**Decided:** the token rule is Kotlin, not script, precisely because a script rule cannot be tested - that is what let
r337 ship "first JWT-shaped string wins". A token with no `exp` counts as no claim, matching the source's
empty-payload fallback.

**Not done:** the Perplexity branch has no `if (P === 'perplexity')` guard (`PageDataLayer.kt:840`) and is reached by
fall-through; reported with the one-line fix, not applied. The duplicate `DataLayerMechanism.QWEN` branch (`:989`,
`:997`) stays, as instructed.

**Verification:** tests 925 -> 937 on the round tree and on a patched copy of the r337 tree; patch applies clean; md5
matches all seven changed files. Mutations named in the report: `pick` -> first candidate, drop the skew, drop the
refresh check, revert the DeepSeek probe - each must fail its named test.

**His answer, applied in this round:** asked whether chathub needs a sign-in (r337 closeout), he replied at 227852836
that opening it lands on a sign-in page for Google or Apple. `provider_catalog.json` now carries
`"loginRequired": true` on the chathub entry; ProviderCatalogTest (13 tests) is green with it.

**Verified here, not by the agent's word:** full suite on this tree, 937 tests, 0 failures, 0 errors from fresh XML
in 103 files (r337 was 925 in 101). Four mutations run, one per claim: `pick` -> first candidate, dropping the skew,
and dropping the refresh check fail `aStaleTokenDoesNotStopTheSearchAtItself`,
`aTokenInsideTheSkewWindowCountsAsExpired`, `aRefreshTokenIsNeverUsed` and (because `pick` then checks nothing)
`somethingThatIsNotAJwtIsNotAToken`; reverting the DeepSeek probe to `chat_messages` only fails exactly
`theDataMessagesShapeIsReadToo` and `theBizDataMessagesShapeIsReadToo` and leaves the other two probe tests green.
assembleDebug bdea185dd68df24b72d63e4d6d77b4ce (r337 was 9f4904f7), `KimiAuth` is in classes7.dex and classes10.dex,
and the shipped catalog asset parses with chathub `loginRequired = true`.

**Decided, on the round's two open findings:** the duplicate QWEN branch stays (a `when` arm that can never be
reached costs nothing at runtime, and removing a branch is how an older documented behaviour gets swallowed - it is
named here instead). Perplexity's missing guard does not stay: the r338 report is right that its branch is reached by
fall-through after Claude, so a provider added to the supported list without its own branch would silently become a
Perplexity read. That guard is the first item of the next round.

**Not verified:** no device, so the two-phase Kimi start (collect candidates, pick, start again with the token) has
never run live; the token rule is proven against synthetic JWTs, not a captured one.

## r339 — the last reader gets its guard; qwen, chatgpt, claude audited

**State:** 941 tests (r338: 937), 4 new. No build run here.

**Why:** r338 found that Perplexity's branch was the only one reached by fall-through; he decided the guard goes in.
The audit of the last three readers (chatgpt, claude, qwen) finishes the nine.

**Did:** guarded Perplexity (`PageDataLayer.kt:855`) and ended the chain with `return unsupported('no_reader')`
(`:874`), so a provider without a branch reports "no data layer" instead of reading Perplexity's page.
`DataLayerProviderGuardTest` (3 tests) states the invariant over `DataLayerMechanism.entries`, so a future provider
without a branch fails the build. Fixed Qwen's missing `X-Request-Id` (`:580-594`, `qwRequestId()` with a
`crypto.randomUUID` fallback), which the source sends on every page request (`qwen-studio.ts:1682`); one test.

**Decided:** the guard test is written over the enum, not a hand list - a hand list would have to be edited by the
same round that forgets the branch. Reported, not fixed: ChatGPT's canvas replay keys on a tool-role node where the
source keys on an assistant node with a `canmore.` recipient, and ChatGPT's no-`current_node` fallback exports one
chain where the source exports everything by time.

**Not done:** nothing deleted. The duplicate QWEN arm stays as he decided; the ChatGPT canvas shape is a report.

**Verification:** tests 937 -> 941 on the round tree and on a patched copy of the r338 tree; patch applies clean; md5
matches all three changed files. Mutations named in the report: drop the guard, drop the fallback, move the fallback
above the branch, drop the header - each must fail its named test.

**Verified here, not by the agent's word:** full suite on this tree, 941 tests, 0 failures, 0 errors from fresh XML
in 104 files (r338 was 937 in 103). Mutations run: replacing the guard with `if (true)`, renaming the refusal, and
deleting the `X-Request-Id` line fail `everyReaderIsBehindItsOwnProviderGuard`,
`thePerplexityBranchKeepsItsOwnRequestInsideTheGuard`, `aProviderWithNoReaderSaysSoInsteadOfReadingSomeoneElsesPage`
and `theReaderSendsThePerRequestIdTheSourceSends` - the guard class goes 3/3 red, the Qwen class 1 of 9. The
agent's fourth mutation (moving the refusal above the branch) was not run separately; the position assertion inside
`thePerplexityBranchKeepsItsOwnRequestInsideTheGuard` is what covers that claim. assembleDebug
8ca881d50069627fbebf6250b570506a (r338 was bdea185d); `no_reader`, `X-Request-Id` and the perplexity guard text are
all in classes10.dex.

**Where the audit stands, since this closes the axis:** all nine providers have now been read against their sources -
grok, kimi, huggingchat (r336), gemini, deepseek, perplexity (r338), chatgpt, claude, qwen (r339). Four real defects
came out of it and are fixed: the non-string coercion, DeepSeek's single message-array location, Kimi's token order,
Qwen's missing request id. Two ChatGPT differences are reported and NOT fixed, and they are the next round: with no
`current_node` we export one chain where the source exports every message node by `create_time`, and the canvas
replay keys on a tool-role reply node whose parent call names the tool where the source keys on an assistant node
whose `recipient` starts `canmore.` - so a payload of the source's shape produces no canvas document here.

**Not verified:** no device, so none of these requests has been replayed against a live page; the guard is proven by
the script's shape, not by running it inside a page.

## r340 — ChatGPT's missing-branch fallback and the second canvas keying

**State:** 944 tests (r339: 941), 3 new. No build run here.

**Why:** the two ChatGPT differences r339 reported and left alone, both of them, on his instruction.

**Did:** the no-`current_node` fallback now exports every message-bearing node ordered by `create_time`
(`TranscriptExtractor.kt:855-888`), the source's own rule (`chatgpt-api.ts:126-131`), instead of walking the first
childless node and dropping the other branches. The canvas replay resolves a node under either keying through
`chatGptCanvasCall` (`:1334-1364`): ours (a `tool`-role reply whose parent call names the tool, unchanged) and the
source's (one assistant node whose `recipient` starts `canmore.`, `:157-159`, `:185-218`). Three tests in
`ChatGptFallbackAndCanvasKeyingTest`.

**Decided:** the old keying is kept as a branch of the resolver rather than replaced - our payloads have been
producing it, and the source's shape is added beside it. The fallback is time-ordered rather than branch-aware
because that is what the source does; a test pins that the normal path still walks the active branch.

**Not done:** nothing deleted or replaced.

**Verification:** tests 941 -> 944 on the round tree and on a patched copy of the r339 tree; patch applies clean; md5
matches both changed files. Mutations named in the report: restore the old fallback, disable the `canmore.` branch,
or force the time-ordered path - each must fail its named test.

**Verified here, not by the agent's word:** full suite on this tree, 944 tests, 0 failures, 0 errors from fresh XML
in 105 files (r339 was 941 in 104). Three mutations, one per claim, each run separately: forcing the time-ordered
fallback for every payload fails `withCurrentNodeTheActiveBranchStillWins` (4 where 3 is right) and also fails the
older `theWholeBranchIsRecoveredIncludingTheFirstTopic`, which is the proof the fallback cannot leak into the normal
path; disabling the `canmore.` keying fails `aCanmoreRecipientNodeIsTheCanvasCallTheSourceReads`; narrowing the
fallback to a single node fails `withoutCurrentNodeEveryBranchIsExportedInTimeOrder` (1 where 4 is right).
assembleDebug 4ec7332bc53a64b9e411f7a5c1cda65b (r339 was 8ca881d5), and `canmore.create_textdoc` is a string in the
shipped dex.

**What the round leaves unproven, stated rather than smoothed:** the assistant-`canmore.` shape is the source's
documented one and has never been seen on a real ChatGPT response by this reader - no captured payload, no device.
If the real payload uses a third keying, this round does not cover it.

## r341 — a single ChatHub chat reads its conversation id from the query

**State:** 946 tests (r340: 944), 2 new. No build run here.

**Why:** r337 named the gap - only `/c/:historyId` read, `/chat/:botId` fell back to the DOM, and a single chat is the
page a person is on most of the time.

**Did:** found the pointer in the live app: `assets/single-chat-main-B0LkXDF_.js` offset 1792 reads the conversation
id from the search params (`l.get('cid')`), and `assets/use-chat-D75_uEpU.js` offset 135470 links as
`/chat/<botId>?cid=<cid>`. The reader now takes the id from `?cid=` when the path has none
(`PageDataLayer.kt:646-664`) and finds the messages with `chScanByCid` (`:756-784`), which matches the keyval key by
the conversation id rather than by the bot id - a single chat has no history record to name its bot, and the app
remaps bot aliases when it writes the key. The `/c/` path is unchanged, and a `/chat` page with no `cid` still
answers `no_conversation_id`.

**Decided:** the id comes from the query because that is where the app puts it, not from "the newest conversation for
this bot" - which would have been a guess about which conversation the user is looking at.

**Not done:** nothing deleted; the parser and the multi-chat path are untouched.

**Verification:** tests 944 -> 946 on the round tree and on a patched copy of the r340 tree; patch applies clean; md5
matches both changed files. Mutations: delete the query read, or drop the scan branch - each must fail its named test.

**The patch's own test was wrong, and the full suite caught it.** `aSingleChatWithNoConversationIdStillRefuses`
compared `script.indexOf("chParams.get('cid')")` against `script.indexOf("reason: 'no_conversation_id'")` over the
WHOLE script - but every other provider refuses with that same sentence earlier in the file, so the comparison was
between the chathub read and gemini's refusal. On the agent's copy the test was never run; on the full suite it
failed with "the query read comes before the refusal" while the code was in fact correct. The test now scopes both
lookups to the substring after `if (P === 'chathub')`. The code is unchanged by that fix.

**Verified here, not by the agent's word:** full suite on this tree, 946 tests, 0 failures, 0 errors from fresh XML
in 105 files (r340 was 944 in 105) - after the scoping fix above, and the run before it was 1 failure in 946, which
is the evidence the fix was needed. Mutation: replacing `chScanByCid(chSingleCid)` with `chScanByCid('')` fails
`aSingleChatReadsItsConversationIdFromTheQuery`. assembleDebug 2b5c9154c83f4dd2aa171ece5a52fd7a (r340 was 4ec7332b),
and `chScanByCid` and `chParams.get('cid')` are strings in the shipped dex.

**Not verified:** no device, so the IndexedDB scan has never run against a real page. If a single chat's stored key
uses an id other than the URL's `cid`, the scan finds nothing, the reader answers `no_messages`, and the DOM path
runs - which is exactly where it ended before this round.

## r342 — a search over the saved chat library

**State:** 954 tests (r341: 946), 8 new. No build run here.

**Why:** the top of the parity queue. The library existed (`ChatTranscriptDao.observeAll`, `:14`) with no way to find
anything in it; MoveChat's library is the shape followed (`LibraryView.tsx:45`, `:122`, `:268`, MIT).

**Did:** `data/local/TranscriptSearch.kt` - `matches`, `filter`, `emptyMessage`, all pure over
`ChatTranscriptEntity` plus a body-text supplier, so the rule needs no database and no file. The archive dialog in
`BrowserScreen.kt` gained the query state, a `LaunchedEffect` that runs the filter on `Dispatchers.IO` reading
`transcriptFilePath` only for rows the title and preview missed (`:1833-1845`), the field itself (`:1884-1898`) and
the three-state empty message (`:1901`). Eight tests.

**Decided:** the body is supplied by the caller rather than read inside the search, so the search stays a pure
function; the search runs over the topic-filtered list, so the two filters compose instead of replacing each other.

**Not done:** selection and bulk actions - the next round, as he scoped it.

**Verification:** tests 946 -> 954 on the round tree and on a patched copy of the r341 tree; patch applies clean and
creates the new file; md5 matches all three changed files. Mutations named in the report: drop the preview check, drop
the body check, call the body reader before the title check, or collapse the empty states - each must fail its named
test.

**Two of the round's own tests were wrong, and the full suite caught both.** `aTitleHitDoesNotReadTheTranscriptFile`
expected zero file reads over a three-row library, but only the rows that do not match on their own text need the
file - two reads is the correct cost, not zero. It now asserts zero for a single matching row (the short-circuit it
actually claims) and two for the library. `theMatchIgnoresCase` searched for `KoRrOuTiNeS`, which lowercases to
"koroutines" and is not a substring of "Kotlin coroutines explained", so the assertion could never pass; the spelling
is now `CoRoUtInEs`. The rule itself is unchanged by either fix.

**Verified here, not by the agent's word:** full suite on this tree, 954 tests, 0 failures, 0 errors from fresh XML
in 106 files (r341 was 946 in 105) - after the two test fixes; the run before them was 2 failures, which is the
evidence they were needed. Three mutations, each red on the test it should be: dropping the preview check fails
`thePreviewIsSearchedToo`, dropping the body check fails `aHitOnlyInTheBodyMatches` and the library-reads assertion,
collapsing the empty states fails `anEmptySearchIsNotAnEmptyLibrary`. assembleDebug
6522fd07d3ff87f925ba49d06da98203 (r341 was 2b5c9154), and "Search saved chats" and "No saved chat matches" are
strings in the shipped dex.

**Not verified:** no device, so the field has never been typed into on a phone, and the `LaunchedEffect` wiring that
runs the filter on IO is proven by compilation only - the tests cover the rule, not the composition.

## r343 — selecting saved chats, and acting on the selection

**State:** 963 tests (r342: 954), 9 new. No build run here.

**Why:** the second half of the library item: MoveChat exports the library as one dated file (`LibraryView.tsx:114`),
ai-chat-exporter has select-all plus batch export (`ai-chat-exporter.user.js:2170`), MoveChat bulk-deletes
(`ProviderConversationsView.tsx:53`).

**Did:** `data/local/TranscriptSelection.kt` - toggle, selectAll (visible only, removes nothing), allVisibleSelected,
selectedRows (library order), filesOf (transcript + raw, distinct, blanks skipped), deleteMessage(count),
exportFileName(count, now). The dialog gained per-row checkboxes, a select-all row with the count and two buttons
(`BrowserScreen.kt:1905-1948`, `:1975-1986`), and a batch confirmation (`:2095-2120`).
`BrowserViewModel.deleteSavedConversations` (`:2465`) deletes rows, attachment records and then the files;
`exportSavedTranscripts` (`:2523`) writes one Markdown file in library order through the existing picker. Nine tests,
each traced in the report against the value the code produces.

**Decided:** the selection is an id set, so the r342 search composes with it and never silently changes it. Bulk
delete removes the files; the single-row delete still leaves them, as its own KDoc documents - flagged in the report
for him to unify if he wants.

**Not done:** share links, sorting, and a "select all in the whole library" (select-all covers the filtered set).

**Verification:** tests 954 -> 963 on the round tree and on a patched copy of the r342 tree; patch applies clean and
creates the new file; md5 matches all four changed files. Mutations named in the report: selectAll visible-only,
allVisibleSelected true for empty, filesOf skipping the raw path, deleteMessage plural-only, exportFileName without
the count.

**Verified here, not by the agent's word:** full suite on this tree, 963 tests, 0 failures, 0 errors from fresh XML
in 107 files (r342 was 954 in 106). This round the agent traced every assertion before sending, and none of the nine
failed - the first round in three where that held. Three mutations, each red on the tests it should be: select-all
keeping only the visible ids fails `selectAllCoversOnlyWhatIsOnScreenAndKeepsWhatWasAlreadyChosen` (1,2,3 -> 2,3);
`allVisibleSelected` true for an empty list fails `allVisibleSelectedIsFalseForAnEmptyList`; dropping the raw path
from `filesOf` fails `theFilesToDeleteAreBothPathsOfEverySelectedRow` and `theExportCarriesExactlyTheSelectedRows`.
assembleDebug c4aefef664d0d6ce4f11ec987969f250 (r342 was 6522fd07); `multiai-saved-` and the delete sentence are
strings in the shipped dex.

**Decided, on the question the round left open:** the single-row delete does not remove the file while the selection
delete does, and that asymmetry is worse than either choice - a person who deletes a saved chat should not have its
transcript still on disk. The next round unifies them: the single delete removes the same files `filesOf` names, and
its KDoc stops saying otherwise.

**Not verified:** no device. The checkboxes, the batch confirmation and the picker have not been touched on a phone,
and the `File.delete()` loop has never run against real files - the rule that picks the files is tested, the deletion
around it is not.

## r344 — the read deadline that fits the payload

**State:** 978 tests (r343: 963), 15 new. No build run here.

**Why:** he hit it on his phone: in Gemini, in endpoint-only mode, a chat of roughly two million words loaded
for about ten seconds, then the app switched to the scroll path and saved nothing. The cause was one number:
`DataLayerMechanism.readTimeoutMs` gave Gemini 3.8 s (`PageDataLayer.kt:35`), and the poll loop handed it to
`withTimeoutOrNull` (`BrowserViewModel.kt:4476` before this round), so a read still waiting on the page's own
request was declared dead without having failed. DeepSeek and Perplexity carry the same 3.8 s default.

**Did:** `scraper/DataLayerBudget.kt` - the rule, pure and tested: `HARD_CEILING_MS = 30_000` (`:33`),
`EXTENSION_STEP_MS = 4_000` (`:36`), `POLL_INTERVAL_MS = 250` (`:39`), `MAX_ATTEMPTS = 2` (`:42`),
`ceilingFor` (`:48`), `retryBudgetFor` (`:51`), `deadlineMs` (`:60`) which leaves the base alone when no request is
open and walks it forward a step at a time, never past the ceiling, while one is. The signal: `PageDataLayer`'s read
script routes all nine reader requests through `trackedFetch` (`:292`), which sets `state.inFlight` and clears it
when the body is consumed, not when the headers land (`:295-317`); the status script reports it (`:1003`).
`BrowserViewModel.readPageDataLayer` now runs `MAX_ATTEMPTS` attempts (`:4496`), the second on the ceiling and
re-issuing the page's own read with the Kimi token hoisted for it (`:4449-4451`), polls through
`pollDataLayerStatus` (`:4577`), logs `DATA_LAYER_TIMEOUT` with the elapsed milliseconds (`:4528`), and tells the
person `The <provider> endpoint read timed out after <n> ms, so the scroll capture ran instead.` (`:4537`). The
timeout is kept in `endpointTimeout` (`:4568`) so the scroll path's empty-capture refusal names both paths
(`describeRefusal`, `:4810`, applied at `:2702` and `:6051`; the manual-capture sentence at `:5366`).

**Taken from:** `ace@d1ff138c9ab7061462e2178753e0177e422454df` `packages/decant-core/ai/chatgpt.js:48-74`
(AGPL-3.0) - a 5 s acknowledgement timer replaced by a 45 s (60 s with images) response timer once the page
acknowledges. **Pattern only, no code taken**; the numbers are ours and argued in the KDoc.

**Decided:** no per-mechanism number changed - the rule covers all ten, so Kimi's 20 s and the 9 s readers keep
their first deadlines and only gain a ceiling. One retry, no second: a third attempt is another twenty-odd seconds
for a page that has already failed twice. Worst case a stalled page now costs about 60 s before the scroll
fallback (was 3.8 s), which is the price of not cutting a working read.

**Not done:** `MAX_PAYLOAD_CHARS = 8_000_000` (`PageDataLayer.kt:204`) still refuses the payload itself - about
twelve million characters for two million words - so that chat can now finish its read and still be refused at
`:990`. Raising the cap or streaming the parse is his call; flagged in the report.

**Verification:** 963 -> 978 tests on the round tree (`grep -rn "@Test" --include=*.kt app/src/test | wc -l`) in
108 files; patch applies clean to a pristine r343 copy and md5 matches all four changed files. Mutations named in
the report: the ceiling lowered to 3.8 s, `deadlineMs` never extending, `MAX_ATTEMPTS` raised to 3,
`retryBudgetFor` returning the base, the status script dropping `inFlight`, and `trackedFetch` dropping the body
wrapper.

**The deadline fix alone would not have saved that chat, and the cap is the other half.** `MAX_PAYLOAD_CHARS` was
8,000,000 (`PageDataLayer.kt:204`) and two million words is roughly twelve million characters, so the read could now
finish and still be refused as `payload_too_large` with the timeout sentence never firing. Raised to 24,000,000 -
twice the reported case, still a ceiling. If a phone ever struggles to hand a payload that size across the bridge,
the next step is a chunked read, not a larger number.

**The patch broke an older test and the full suite caught it.** r339's
`thePerplexityBranchKeepsItsOwnRequestInsideTheGuard` pinned `fetch('/rest/thread/'`; r344 routes every reader
request through `trackedFetch`, so the string moved. The assertion now pins the REQUEST (`'/rest/thread/'`) rather
than the helper that issues it, which is what the test was always about.

**Verified here, not by the agent's word:** full suite on this tree, 978 tests, 0 failures, 0 errors from fresh XML
in 108 files (r343 was 963 in 107) - after the guard-test fix; the run before it was 1 failure, which is the evidence
it was needed. Two mutations, red on eight of the fifteen budget tests: `HARD_CEILING_MS` -> 3_800 and
`MAX_ATTEMPTS` -> 3 fail the ceiling walk, the ceiling-for, the all-mechanisms, the retry, the retry-count and the
diagnostic-string tests together. assembleDebug e567c0214d85b70f0150696b64939bba (r343 was c4aefef6), and "endpoint
read timed out after" and "scroll capture read nothing from this" are strings in the shipped dex.

**The cost, stated because it is a real one:** a page that never answers now takes about 60 s (30 s + 30 s retry)
before the scroll fallback, where it took 3.8 s. That is the price of not cutting a read that is working.

**Not verified:** no device, and no two-million-word conversation to replay. The rules are tested; whether that page
now reads end to end is the thing he has to try. If it still fails, the diagnostic line names which of the two it
was - DATA_LAYER_TIMEOUT with the milliseconds, or payload_too_large with the character count.

## r345 — one delete rule for one row and for a selection

**State:** 981 tests (r344: 978), 3 new. No build run here.

**Why:** the single-row delete removed the row and its attachment record and left the Markdown and the raw copy on
disk, while r343's selection delete removed the files. Two delete buttons that leave different things behind is the
worse surprise, and the row's own KDoc called leaving the file deliberate.

**Did:** `data/local/SavedTranscriptDeletion.kt` - `pathsOf` (`:21`) is `TranscriptSelection.filesOf(listOf(row))`, the
selection delete's own call, not a second copy of the path logic; `Outcome(removed, failed, absent)` (`:27`);
`remove(paths, exists, delete)` (`:37`), one attempt per path with the filesystem passed in so the rule is testable;
`sentence(recordDeleted, outcome)` (`:59`) with three branches, including "Its files were already gone" and a named
failure. `deleteSavedConversation` now removes the files after the record delete (`BrowserViewModel.kt:2449-2455`),
logs `files removed / failed / already gone` (`:2457`), shows that sentence (`:2463`), and its KDoc says why the file
goes (`:2418-2422`). The selection delete's KDoc sentence that called the single delete's behaviour deliberate is
corrected (`:2470-2473`); its loop is untouched.

**Decided:** an absent file is not a failure - the row is the record of the chat - and a failed removal is named in
the sentence rather than folded into the count. The selection delete keeps its own loop and counters: it ships, it
works, and this round does not grow.

**Not done:** the view-model call itself is not under test (Android DAO and snackbar flow); the tests cover the rule.
PDF and image export is r346.

**Verification:** 978 -> 981 tests on the round tree (`grep -rn "@Test" --include=*.kt app/src/test | wc -l`) in 109
files; patch applies clean to a pristine copy of the r344 tree and md5 matches all three changed files; the patch
touches none of the three files edited after r344 shipped. Mutations named in the report: pathsOf dropping the raw
copy, an absent file counted as failed, the failed branch lost from the sentence, and the already-gone branch
claiming a count.

**Verified here, not by the agent's word:** full suite on this tree, 981 tests, 0 failures, 0 errors from fresh XML
in 109 files (r344 was 978 in 108). One mutation: `pathsOf` returning only the transcript path instead of
`TranscriptSelection.filesOf(listOf(row))` fails `theSingleDeleteRemovesExactlyThePathsTheSelectionDeleteWould` and
`aFileThatCouldNotBeRemovedIsNamedInsteadOfCountedAsGone`, which is the identity the round is built on.
assembleDebug 022ec8075c44a4c895128ff9a87e4542 (r344 was e567c021); "Its files were already gone" and
"could not be removed" are strings in the shipped dex.

**The KDoc this round had to correct:** both deletes carried a sentence saying the single one left the Markdown on
disk deliberately. That was true and is now false, so both sentences changed with the behaviour rather than being
left to rot - the selection delete's KDoc said the single one "deliberately leaves" the file, and it now does not.

**Not verified:** no device, and `deleteSavedConversation` itself is not covered - it needs the DAO and the snackbar
flow, so the tests prove the rule (paths, three outcomes, three sentences) and not the call site. From reading, the
call site is the only place that builds `exists`/`delete`, and it passes `File(path).isFile` and `File(path).delete()`,
which are the two cases the rule distinguishes.

## r346 — a saved conversation as a PDF

**State:** 988 tests (r345: 981), 7 new. No build run here.

**Why:** a conversation could leave the app as Markdown only (`TranscriptExporter.kt:55`). The page is the format
people forward.

**Taken from:** `MoveChat/src/shared/pdf.ts:700-760`, commit `aaa22af6a6d2cdb1a05886f95209a42e84bc0cfb` (MIT) - the
block is measured first, moved to a fresh page when it fits one and would not fit here (`:717-721`), and otherwise
filled line by line with a panel per page segment (`:735-748`); the panel-before-lines ordering is its lesson at
`:713`, and the slate panel colours are its `:745-750`. Pattern and numbers adopted; rendering is Android's
`PdfDocument`, so nothing runs in a browser and no code was copied.

**Did:** `data/export/pdf/PdfBlocks.kt` (115 lines, pure) reads the saved Markdown into TITLE / META / HEADING /
ROLE / PARAGRAPH / CODE blocks, fence-aware. `data/export/pdf/PdfLayout.kt` (199 lines, pure) places them: A4 in
points, margin 48, footer 28 reserved in the geometry so no line can land on the page number, body 10.5 pt, code
9 pt monospace, and the break rule above. `data/export/pdf/TranscriptPdfWriter.kt` (118 lines) draws what the
layout returned and decides nothing. `BrowserViewModel.exportSavedTranscriptAsPdf` (`:2601`) reads the file off the
main thread, lays it out with the real Paint measure, writes `cacheDir/exports/Chat_<Provider>_<stamp>.pdf` and
shares it as `application/pdf` through the existing FileProvider; `TranscriptExporter.buildChatPdfFileName` (`:50`)
names it like the Markdown export. `BrowserScreen` gets `Export PDF` beside `Export .md` on its own row
(`:2034-2045`). The r308 comment above Delete, made false by r345, is corrected (`:2048-2050`).

**Decided:** the PDF is the saved Markdown laid out, not a second model of the conversation, so the two exports of
one chat cannot disagree. A row whose file is gone says so rather than writing a title-only page. A block too tall
for any page still splits - no rule can keep it whole - but every split segment keeps its own panel.

**Not done:** image export (r347). The writer and the share sheet are not under test (Android `PdfDocument`, UI);
the tests cover the rule.

**Verification:** 981 -> 988 tests on the round tree (`grep -rn "@Test" --include=*.kt app/src/test | wc -l`) in 110
files; the patch applies clean to a pristine copy of the r345 tree and md5 matches all seven files. Mutations named
in the report: the keep-together rule forced false, the footer no longer reserved, the code gap swapped for the body
gap, panels left open across a break, the H1 read as a heading, and the fence reading blank lines as separators.

**Verified here, not by the agent's word:** full suite on this tree, 988 tests, 0 failures, 0 errors from fresh XML
in 110 files (r345 was 981 in 109). One mutation: `bodyBottomPt` no longer reserving the footer height fails
`aCodeBlockTallerThanAPageSplitsAndKeepsAPanelOnEachPage`, because the footer reservation is what decides how many
lines fit on a page. assembleDebug 63f70088a6f3c08a85707654c29cd318 (r345 was 022ec807); "Export PDF" and the
PdfLayout classes are in the shipped dex.

**What is proven and what is not:** the rule is proven - blocks, the keep-together decision, the split with a panel
per page segment, and the footer band. The renderer is not: `TranscriptPdfWriter` needs Android's PdfDocument, so
nothing here has drawn a page, and the share sheet has not been opened. That is the same line every round has drawn,
stated so it cannot be mistaken for "the PDF works".

**A stale comment this round had to fix:** the r308 sentence above Delete still claimed the saved file survives it,
which r345 made false. Two rounds in a row have had to correct a comment a previous round invalidated - which is the
argument for changing the sentence in the same patch as the behaviour, every time.
## r347 — a saved conversation as an image

**State:** 993 tests (r346: 988), 5 new. No build run here.

**Why:** r346 gave the PDF; the image is the other half of queue item 2. A conversation cannot be one bitmap on a
phone, so the round is mostly about the rule that decides how many images it becomes.

**Taken from:** `chatgpt-exporter/src/exporter/image.ts`, commit `84952cf52baef55e8d8d003650331edcfe1fcab2` (MIT) -
`MAX_SCREENSHOT_DIMENSION = 16_000` (`:13`), `MAX_TILE_PIXELS = 16_000_000` (`:14`) turned into a height at
`:901-904` (`tileHeight = min(16000, floor(16000000 / width))`), `MAX_PART_HEIGHT = 32_000` (`:593`, "most image
viewers cannot open a PNG taller than 32k or 64k pixels"), and `splitIntoParts` (`:598-625`): split at turn
boundaries, greedily, never cutting a turn. Numbers and rule adopted; the drawing is Android Canvas + Bitmap.

**Did:** `data/export/image/ImageLayout.kt` (144 lines, pure) - `heightCapFor` (`:88`) is the pixel budget first
(14 814 px at 1080 px wide, not the viewer's 32 000), `plan` (`:100`) packs measured turns into images with the
header on the first and a footer on every one, `Refusal` (`:120`) names the limit when a single turn is taller than
any image may be, and a first turn too tall beside the header gets a title image of its own (`:117`).
`data/export/image/TranscriptImageRenderer.kt` (244 lines) measures each turn with the same wrapping it draws with,
calls `plan`, and draws the parts on ARGB_8888 bitmaps at 1080 px; the top padding is charged through the footer
budget so a part's height is exactly what the plan said. `BrowserViewModel.exportSavedTranscriptAsImage` (`:2675`)
reads the file off the main thread, writes `Chat_<Provider>_<stamp>_<n>of<m>.png` into `cacheDir/exports` and
shares with `ACTION_SEND_MULTIPLE`; a refusal is logged as `IMAGE_EXPORT_REFUSED` and shown as its own sentence,
and nothing is written. `TranscriptExporter.buildChatImageFileNames` (`:65`) numbers the files.
`BrowserScreen` gets `Export as image` full width (`:2046-2055`). The PDF path is untouched.

**Decided:** the pixel budget decides the height before the viewer limit does, because a 1080-px-wide image hits
16 M pixels at 14 814 px while a viewer would allow 32 000. A conversation is never truncated: it becomes several
images, or it refuses with the number in the sentence. A turn is never split, so a break can only fall where the
conversation already has one.

**Not done:** the renderer itself has never drawn a bitmap (needs Android), and the share sheet is untested. The
tests cover the rule: one image, continuation, the cap, and the refusal.

**Verification:** 988 -> 993 tests on the round tree (`grep -rn "@Test" --include=*.kt app/src/test | wc -l`) in 111
files; the patch applies clean to a pristine copy of the r346 tree and md5 matches all six files. Mutations named in
the report: the pixel budget dropped from the cap, the split removed, the per-turn validation removed, the
header-card rule removed, and the footer not subtracted from the room.

**Verified here, not by the agent's word:** full suite on this tree, 993 tests, 0 failures, 0 errors from fresh XML
in 111 files (r346 was 988 in 110), matching the report's count. One mutation: dropping the pixel budget from
`heightCapFor` (so only the viewer's 32 000 and the 16 000 side cap remain) fails all five new tests - the cap the
plan packs against is what every assertion is arithmetic on. assembleDebug be57f1212286bba41024e713f44d7ab1
(r346 was 63f70088); `ImageLayout` is in the shipped dex (46 references across classes3/4/7) and "Export as image"
is in classes7.dex, so the button and the rule are both in the APK.

**What is proven and what is not:** the rule is proven - one image, the split at turn boundaries, the pixel budget
winning over the viewer limit, and the refusal naming its number. The renderer is not: it needs Android's Bitmap and
Canvas, so nothing here has drawn an image, and the share sheet has not been opened. One limit stated plainly: the
renderer draws every part into memory before any is written, so a conversation that splits into several images holds
several 1080-wide bitmaps at once (up to 64 MB each at the cap). A very long chat can therefore fail on memory, and
it fails with "Could not draw that conversation as an image." rather than silently. Drawing and writing one image at
a time is the fix, and it is queued as r348.
## r348 — one image part in memory at a time

**State:** 995 tests (r347: 993), 2 new. No build run here.

**Why:** r347's renderer drew every part into its own `Bitmap` and returned them all, and the view model compressed
them only afterwards. At 1080 px wide and the 14 814 px cap one part is ~16 million pixels of ARGB_8888 - **~64 MB**
- so a conversation that split into five images held ~320 MB before writing one file, and a phone that could not do
that showed "Could not draw that conversation as an image." and produced nothing. A whole export lost to a limit
nobody was told about.

**Did:** `TranscriptImageRenderer` now has two calls instead of one - `plan(blocks, widthPx)` measures, asks
[ImageLayout] and returns `Refused` or `Planned(parts, header, turns, widthPx)` without creating a bitmap, and
`drawPart(planned, index)` draws exactly one part and keeps no reference to it. New `ImageRenderLoop.run(count,
draw, emit, release)` is the order the export runs in: draw, write, recycle in a `finally`, and only then the next
draw; it is generic so the order is testable without Android. `BrowserViewModel.exportSavedTranscriptAsImage` drives
that loop and recycles each bitmap before the next exists. `ImageLayout` is not in the patch at all and its five
tests are unchanged; file names, the share sheet, the refusal path and every sentence are identical.

**Decided:** the plan stays separate from the drawing, so the number of images is still decided by the pure rule
before any pixel is allocated. The peak is one part (~64 MB at the cap) instead of one per image.

**Not done / unproven:** no device here has drawn a bitmap or opened the share sheet, and the peak is arithmetic
(16 M px x 4 bytes), not a measurement. The tests prove the order, not that a phone's heap holds one part.

**Verification:** 993 -> 995 tests on the round tree (`grep -rn "@Test" --include=*.kt app/src/test | wc -l`) in 112
files; the patch applies clean to a pristine copy of the r347 tree and md5 matches all four files; the patch does
not touch `ImageLayout.kt`. Mutations named in the report: release moved out of the `finally`, release after the
loop, and drawing every part before emitting any.

**Verified here, not by the agent's word:** full suite on this tree, 995 tests, 0 failures, 0 errors from fresh XML
in 112 files (r347 was 993 in 111), matching `grep -c "@Test"` = 995. One mutation: `release` moved out of the
`finally` (plain sequence instead of try/finally) fails `aPartIsReleasedEvenWhenWritingItFailsAndTheNextIsNotDrawn`
and leaves the order test green, which is what that pair is for - the order and the release-on-failure are separate
claims. assembleDebug 868669d31e831dd7ad16c6433af2c1f9 (r347 was be57f121); `ImageRenderLoop` and `drawPart` are in
the shipped dex (classes4/classes7).

**NOTICE correction, owed from r347:** r347 adopted chatgpt-exporter's `src/exporter/image.ts` numbers and split
rule and its NOTICE entry was not written in that patch - the r347 zip went out without it. It is in this tree now:
the chatgpt-exporter entry's `taken`/`rounds` lines carry r347 and a new `src/exporter/image.ts:13,14,593,598-625,
901-904, r347` entry names the three numbers and `splitIntoParts`, and states what was not taken (the drawing, and
the refusal, which is ours). A partial export also still leaves the parts already written in `cacheDir/exports` and
shares nothing; that is a leftover file, not a wrong result, and the sentence says the write failed.

**What is proven and what is not:** the order is proven - drawn, written, released, then the next drawn, and
released even when the write throws. The peak is arithmetic (16 M px x 4 bytes = 64 MB per part), not a measurement,
and no device here has drawn a bitmap or opened the share sheet. What this round can claim is that the export no
longer holds N parts at once; it cannot claim a phone's heap holds the one part.
## r349 — the settings backup carries every store, and a restore is all or nothing

**State:** 1000 tests (r348: 995), 5 new. No build run here.

**Why:** the v1 backup (r275) carried the compression settings, the provider lists, display, groups, dark sites and
UA exceptions - and silently omitted three stores the app keeps: the capture scroll preference, the selectors it
learned from pages, and the provider cooldowns. A restore handed back a phone that had to relearn both and forgot
whether it was allowed to scroll a capture. Also: a refused restore had no test that it wrote nothing.

**Taken from:** `ophel/src/core/backup-codec.ts`, commit `cc7decd3ace1425a832acfb3076bd090e87a8912` (GPL-3.0) - the
version is part of the document (`BACKUP_SCHEMA_VERSION = 4`, `:21`; `BackupDocument {version,timestamp,type,data}`,
`:27-32`) and a restore reports `restoredKeys` / `ignoredKeys` (`:34-38`) instead of a bare "done", with an explicit
excluded-key list (`:57-62`) and a known-key set (`:84`). **Pattern only, no code copied**; if an entry is wanted the
citation is that line and GPL-3.0, and none of its lines are in the patch.

**Did:** `SettingsBackupCodec` (446 lines) goes to `VERSION = 2` with three groups - `capture.autoScrollEnabled`,
`selectors.healed.*` (providerId, selector, savedAt, turns) and `cooldowns.*` (baseUrl, status, at, retryAfter) - and
epoch fields are parsed with a `long()` helper because a real timestamp does not fit an Int. The version rule: a newer
file is refused; an **older** file is read, its own fields restore, and the stores its version never had come back in
`Ok.leftAlone` and in the sentence; a field the file's own version should have had is still a refusal. New
`SettingsRestore` (91 lines) writes the document through a `Target` interface, writes **nothing** on a refusal and
returns the codec's own reason, and skips the three version-2 stores for an older file rather than writing the
defaults it decoded. `BrowserViewModel.settingsBackupText()` carries the three stores and `restoreSettingsBackup()`
goes through `SettingsRestore` with a `Target` over the real stores. Two KDocs that the change made half true (the
codec's "a field it expects but does not find is a refusal", and the view model's list of stores) were corrected in
the same patch. API keys are still in the file in clear, as in v1; the file is a secret and the screen says so.

**Decided:** an older backup restores what it holds instead of being refused - refusing it would make every backup a
person already has worthless the day the app grows - and it names what it could not carry. A store the file does not
carry is not written at all, because writing a default over a chosen setting is the silent change this round is
against.

**Not done:** the `Target` that talks to the real stores is only exercised through the interface; no file was picked
or written by the screen, and no device ran any of it. Secrets are not separated from the backup - that is a
different round.

**Verification:** 995 -> 1000 tests on the round tree (`grep -rn "@Test" --include=*.kt app/src/test | wc -l`) in 113
files; the patch applies clean to a pristine copy of the r348 tree and md5 matches all five files. The r275 test that
pinned `version=1` was moved to `version=3` in the same patch. Mutations named in the report: writes before the
refusal check, the older-version rule removed, the older-version skip removed, `int()` for epoch fields, and
`leftAlone` never populated.

**Verified here, not by the agent's word:** full suite on this tree, 1000 tests, 0 failures, 0 errors from fresh XML
in 113 files (r348 was 995 in 112), matching `grep -c "@Test"` = 1000. One mutation: the refused branch writing one
store before returning its reason fails `aRefusedRestoreWritesNothingAtAll` and nothing else - the all-or-nothing
promise is the thing that test owns. The NOTICE gained ophel's `src/core/backup-codec.ts:21,27-32,34-38,57-62,84,
r349` entry with "no code copied - read for the shape", and its `taken`/`rounds` lines carry r349.

**The version rule, stated so it cannot be misread:** a newer file is refused; an older file is READ, restores what
it carries, names the stores its version never had in the sentence, and skips writing them rather than writing the
defaults it decoded. A field the file's own version should have carried is still a refusal. The reasoning is in the
code: refusing every older file would make every backup a person already has worthless the day the app grows, and
writing a default over a chosen setting is the silent change the round exists to prevent.

**Secrets, unchanged and said plainly:** the backup file still carries API keys and profile keys in clear text, as
v1 did. The screen says the file is a secret. Moving keys to their own protected file is a different round.

**What is proven and what is not:** the codec and the order are proven - round trip, older version with its sentence,
unknown and missing fields refused, newer refused, and a refused restore calling nothing. The `Target` over the real
stores is exercised only through the interface, no file was picked or written by the screen, and no device ran any
of it.
## r350 — a stylesheet and a script attached to one host

**State:** 1014 tests (r349: 1000), 14 new. No build run here.

**Why:** queue item 4. A person can now attach CSS and JS to one host, both optional and independent, off by
default, with a switch beside the fields so a page that breaks is one tap from working again.

**Taken from:** `ophel/src/utils/hidden-paths.ts`, commit `cc7decd3ace1425a832acfb3076bd090e87a8912` (GPL-3.0) - a
pattern where `*` is any run of characters, anchored at both ends (`:11-18`), an invalid rule simply not applying
(`:21-30`), any-rule-matches (`:34-37`), and input parsing that keeps a leading `*` and takes the path from a pasted
URL (`:47-70`). Pattern and shape adopted, **no code copied**; two differences stated and tested: this rule matches
a host not a path, and it is case-insensitive because hosts are.

**Did:** `data/settings/SiteScripts.kt` - `SiteScript(host, css, js, enabled)`, `SiteScriptMatch.matches` (exact host,
`*.domain` covering the domain and its subdomains, `*` inside a pattern, case-insensitive, port and path ignored,
empty pattern and unreadable URL matching nothing), `entryFor` (first enabled entry that matches and has something to
inject), a JSON codec that drops an entry with no host or neither field, and a store. `webview/SiteScriptInjection.kt`
builds the injected script: the stylesheet kept by id and re-added by a MutationObserver when a re-render drops it,
the script guarded per URL on `window.__multiaiSiteJs` so an in-page navigation runs it again and a re-render does
not, and both values embedded with `JSONObject.quote`. `WebViewPool` gained `siteScriptProvider` and injects on
`onPageFinished` after the dark-mode injection (`:1617`); the view model owns the store and the state, and the
settings screen has the section with the access warning in plain words. The backup is **version 3** with
`siteScripts.*`: a v2 file restores what it has and the restore **skips** the scripts and names them (writing the
empty list a v2 file decodes to would delete them); a v1 file names all four it cannot carry; a newer file is
refused.

**Decided:** no implicit subdomain matching - a script that runs on a domain it was not written for is the accident
the rule exists to prevent - and the host is compared without port or path, because that is what "one host" means.
An entry with neither field is not stored at all.

**Not done:** nothing has injected into a real page; the observer and the URL hook are asserted as script text, not
as behaviour in a live WebView, and the settings section has never been rendered.

**Verification:** 1000 -> 1014 tests on the round tree (`grep -rn "@Test" --include=*.kt app/src/test | wc -l`) in 114
files; the patch applies clean to a pristine copy of the r349 tree and md5 matches all twelve files. Mutations named
in the report: exact rule as suffix match, `*.` dropped, whole URL compared, `enabled` ignored, `hasAnything` true
for empty fields, CSS embedded unquoted, and the backup group without the version rule.

**Verified here, not by the agent's word:** full suite on this tree, 1014 tests, 0 failures, 0 errors from fresh XML
in 114 files (r349 was 1000 in 113), matching `grep -c "@Test"` = 1014. One mutation: the exact-host rule turned into
a suffix match (`host == rule || host.endsWith("." + rule)`) fails `anExactHostMatchesThatHostAndNothingElse` and
leaves the `*.` test green - the two rules are separate on purpose, so the exact one cannot quietly become the
wildcard one. The NOTICE's ophel entry carries `src/utils/hidden-paths.ts:11-18,21-30,34-37,47-70, r350` with "no
code copied", and states the two differences: this rule matches a host, not a path, and it is case-insensitive.

**The version rule carried forward:** site scripts land in backup version 3. A v2 file is read, restores everything
it has, SKIPS the site scripts and says so; a v1 file names all four stores it cannot carry; a newer file is still
refused. The skip matters as much as the sentence: a v2 file decodes to an empty list and writing that would delete
the person's scripts.

**What is proven and what is not:** the match rule, the codec and the backup path are proven. Nothing has injected
into a real page - the MutationObserver and the per-URL hook are asserted as script text, not as behaviour in a live
WebView - and the settings section has never been rendered on a device.
## r351 — a prompt library, inserted into the page's own input

**State:** 1023 tests (r350: 1014), 9 new in 1 new file. No build run here.

**Why:** queue item 5. A person keeps saved prompts, puts one into the chat input, and edits or deletes them. A
prompt is a title and its text; inserting sends nothing.

**Taken from:** `ophel/src/utils/storage.ts:81-89` and `src/stores/prompts-store.ts:64-83`, commit
`cc7decd3ace1425a832acfb3076bd090e87a8912` (GPL-3.0) — the `Prompt` model (`id`, `title`, `content`), an
`addPrompt` that mints an id and appends, an `updatePrompt` that maps the list, and a `deletePrompt` that filters
the id out with no confirmation. Shape and operations adopted, **no code copied**; three differences stated and
tested: a prompt here is a title and its text only, insertion sends nothing (ophel's `prompt-actions.ts` sends),
and the input is found by this app's own `HandoffInjector` rather than a second finder.

**Did:** `data/settings/PromptLibrary.kt` — `SavedPrompt`, `PromptInsertion.SEPARATOR` with `textFor` (empty input
gets the trimmed prompt; an input with text keeps it, loses its trailing whitespace, and gets the separator then
the prompt; an empty prompt changes nothing), a JSON codec that drops a row with no id or no text and reads a
non-JSON file as empty, and a store. `HandoffInjector.buildInjectPromptScript` gained
`appendIfNotEmpty: Boolean = false` — the handoff still replaces, because a brief is the whole message — and in
append mode composes with the same rule and the same separator constant, and the r256 draft guard no longer
blocks a `user` verdict in that mode, because keeping that draft is the point. `BrowserViewModel.insertSavedPrompt`
builds that script for the active tab, evaluates it, parses the result with the existing parser, logs
`PROMPT_INSERT` and says in a snackbar that nothing was sent. The settings screen has the section: title, prompt,
Insert, Delete (immediate, no confirm), Add. The backup is **version 4** with `prompts.*`: a v3 file restores
everything else and the restore **skips** the library and names it; a v2 file names it and the site scripts; a v1
file names all five; a newer file is refused.

**Decided:** append, never replace — replacing would silently destroy what the person typed, and the draft guard
already exists because that loss matters. An empty prompt is a no-op rather than a separator, so a half-written
prompt cannot put a blank line into a draft. Delete is immediate because the text is the person's own and
re-typing it is the whole cost.

**Verified here, not by the agent's word:** full suite on this tree, 1023 tests, 0 failures, 0 errors from fresh XML
in 115 files (r350 was 1014 in 114), matching `grep -c "@Test"` = 1023. One mutation: `PromptInsertion.textFor` losing
its `trimEnd()` (plain concatenation instead of exactly one separator) fails
`anInputThatAlreadyHasTextKeepsItAndGetsThePromptAfterIt` and nothing else. The agent also caught its own no-op in
this patch before sending - the newer-build test had `.replace("version=4", "version=4")`, which would have asserted
a refusal of a file it never made newer; the attached patch has `version=5`.

**Backup versions now:** this build writes and reads 4. A 3 file restores everything else and skips the library,
naming it; a 2 file names the library and the site scripts; a 1 file names all five stores; anything newer than 4 is
refused with nothing written. The absent group in an older file is read as "older", never as an empty list written
over the person's library - the same rule r349 and r350 set.

**What is proven and what is not:** the separator rule, the codec, the row validation and the backup path are
proven. The insert script was checked for JavaScript syntax with `node --check` (305 lines) but has not run in a
WebView, so whether it lands in a textarea and a contenteditable on a real page is still his phone's question.
## r352 — a provider catalogue fetched from a remote source

**State:** 1034 tests (r351: 1023), 11 new in 1 new file. No build run here.

**Why:** queue item 6. A changed selector or a new provider no longer needs an app update, without letting a
fetched file decide where the app sends anything.

**Taken from:** `ophel/src/core/`, commit `cc7decd3ace1425a832acfb3076bd090e87a8912` (GPL-3.0) — a schema version
the build must recognise (`remote-config-constants.ts:1`, refused at `remote-config-types.ts:412`), a monotonic
revision so an older file cannot roll the app back (`remote-config-manager.ts:686`, `:694`), per-entry required
fields validated with the path of the bad field (`validatePackEntry`, `remote-config-types.ts:238-299`, with
top-level wildcards refused at `:209-235`), and a failure that keeps the previous state and says `failed`
(`performCheck`, `remote-config-manager.ts:621-628`). Pattern and shape adopted, **no code copied**; not taken, and
stated in the report: ophel's signature check (there is no key to trust here), its per-pack downloads, and its
24-hour background check (a refresh here is a button, because a background fetch is traffic nobody asked for).

**Did:** `scraper/RemoteCatalogue.kt` — the document model, the cache and fetch interfaces, `evaluate` (schema
version, a catalogue version floor against both the shipped version and the last accepted one, a 512 KB cap, the
parse, and per-profile rules), and `RemoteCatalogueRefresher`, which saves only on acceptance so a failed fetch or
a refused file leaves the table in use untouched. `scraper/RemoteCatalogueAndroid.kt` — a prefs cache and an
HTTPS-only fetch with timeouts and a byte cap, every failure as a value. `ScraperConfigRepository` gained
`parseWithRemote` with the order **edited file, then remote, then shipped**, `CatalogueOrigin`, `lastOrigin` and
`setRemoteCatalogue`; `parseWithFallback` is untouched. The view model applies the cached file at startup off the
main thread with no network, and offers refresh and back-to-shipped; the settings screen shows the live-now
sentence and the can/cannot rule.

**Decided:** a remote file may change selectors and a display name, and may add a provider on exact hosts it names;
it may not change the hosts of a provider this build ships, may not give a new provider a wildcard or an existing
provider's host, and carries no endpoint, API address or key at all. Nothing is fetched until the person pastes an
address and presses refresh. The accepted catalogue is **not** in the settings backup: it is a fetched artefact
with its own address, and a restore that carried it would move the app onto a stranger's catalogue.

**Not done:** a remote-added provider is used when a tab's host matches it but is not listed in the provider
drawer, which reads a different asset — its own round. No signing, and no periodic refresh, both stated above.

**Fixed here before it could ship:** the patch did not compile. `RemoteCatalogue.kt` declared both a `data class
RemoteCatalogue` (the document) and an `object RemoteCatalogue` (the rules and constants) in the same package - a
redeclaration, and the eleven `Unresolved reference` errors after it were the fallout. I renamed the document to
`RemoteCatalogueDocument` (declaration, the `Accepted` member, the constructor call inside the object, and the one
test helper that names the type), because the object is the name every call site uses and the document is the thing
that needed a name of its own. The rule is unchanged.

**Verified here, not by the agent's word:** full suite on this tree, 1034 tests, 0 failures, 0 errors from fresh XML
in 116 files (r351 was 1023 in 115), matching `grep -c "@Test"` = 1034. One mutation: the monotonic-version check
disabled (`if (false && version < floor)`) fails `aNewerVersionIsAcceptedAndAnOlderOneIsRefused` and nothing else.

**What a remote file can and cannot change, restated because it is the security of the round:** it may change the
selectors and the display name of a provider, and may add a provider on exact hosts it names. It may not move a
shipped provider's hosts, may not add a provider on a wildcard or on a host this build already ships, and cannot
carry any endpoint, API base URL or key - the document has no such field and a test proves adding one produces a
config equal to the file without it. Endpoints and keys live in Handoff settings, which no fetched file touches.

**Not in the settings backup, deliberately:** the accepted catalogue is a fetched artefact with its own address; a
restore carrying it would move the app onto a stranger's catalogue without anyone fetching anything. If he wants it
in version 5, that is his call.

**What is proven and what is not:** the parser, the precedence (edited file, then remote, then shipped), the version
floor, the host protections, the https check and the failed-fetch behaviour are proven. No fetch has run against a
real address and no remote catalogue has been applied on a device.
## r353 — the compare view's rules (partial)

**State:** 1041 tests (r352: 1034), 7 new in 1 new file. No build run here, and this round is partial on purpose.

**Why:** queue item 7, one prompt to two providers read side by side. The rule the screen stands on is what landed;
the screen itself is next round's first item, because a Compose surface cannot be compiled on this machine and an
uncompiled screen is how r352 arrived broken.

**Taken from:** `chathub`, commit `852efba00ca7f2888093510b3add33f3ee01dc9b` (MIT) — each bot's stream types its
own outcome, `{ type: 'ERROR', error: ChatError }` beside `ANSWER`/`DONE` (`src/app/bots/abstract-bot.ts:12-20`),
the error is handed to `controller.error` rather than dropped (`:62-71`), and the failures are named one by one
(`src/utils/errors.ts:1-30`) so a pane can say which one it was. Pattern and shape adopted, **no code copied**.

**Did:** `data/compare/CompareRules.kt` — the plan (prompt carried exactly as given, so both sides read the same
characters from one field), the pairing rule (two different providers, both in the catalogue in use, never the
shared `generic` profile), `CompareSide` with a status and a `failureReason` so a failed side says why instead of
leaving an empty pane, `CompareSession.settled`, and an honest model line (`model not reported by the page` unless
a caller that knows fills it). The view model wiring and the stacked pane are not in this patch.

**Decided:** both sends will go through `sendPromptToTab` (r214), which is the app's one way to talk to a provider,
and its Boolean becomes a reason first so a failure can be spoken; a comparison can be saved as one document
because `BroadcastRun` already sends one question to many tabs and writes one markdown file, so that part needs
wiring, not new machinery.

**Not done:** the screen, the sends, the document wiring. Also: no Kotlin compiler or Android SDK on this machine,
so instead of a compile I ran a static check for the r352 failure class (duplicate top-level declarations per
package) across every `.kt` file — it reports none. That is not a build and is not claimed as one.

**Fixed here, and it was a test bug:** the patch's own `thePairingRuleIsTwoDifferentProvidersFromTheCatalogue`
expected `'claude' is not in the provider list.` for the input `claude-2`, while the code - correctly - names the id
it was given. The test was wrong, not the message; the expectation now reads `'claude-2'`. That is the exact class of
error the round brief asks the agent to catch, and it survived to the patch.

**Verified here, not by the agent's word:** full suite on this tree, 1041 tests, 0 failures, 0 errors from fresh XML
in 117 files (r352 was 1034 in 116), matching `grep -c "@Test"` = 1041. One mutation: the plan trimming the prompt
before carrying it (`prompt.trim()`) fails `theSameTextGoesToBothSidesCharacterForCharacter` and nothing else - the
character-for-character promise is the round's whole claim.

**This round is half, and the notes say so first:** only the rules and their seven tests are in. There is no view
model wiring and no screen, so nothing new appears on the phone. The remaining work, in order: `sendPromptToTab`
returns a reason instead of a Boolean; the view model runs the two sends through that existing path and reads each
side back; then the stacked two-pane surface and the one-document save through `BroadcastRun`.

**Licence discrepancy, recorded not resolved:** the agent's report calls chathub MIT; this repository's existing
chathub entry records GPL-3.0 for commit 852efba0. The entry keeps GPL-3.0 and the r353 line is added under it. His
decision at 04:33 makes either licence fine for a private app, so nothing turns on it, but the record should not
carry two answers.
## r354 — the compare view, finished

**State:** 1045 tests (r353: 1041), 4 new in 1 new file. No build run here.

**Why:** queue item 7, the second half. r353 shipped the rules; this round makes them reachable: a reason from the
send, both sides read back, a stacked surface, and one document.

**Taken from:** nothing new. r353's chathub entry stands and its licence is **GPL-3.0** — the r353 report said MIT
and was wrong; `LICENSE` line 1-2 of the clone at commit `852efba0` is the GNU GPL version 3. No code was copied
from it in either round.

**Did:** `sendPromptToTab` now answers with `SendOutcome` (`Sent` / `Failed(reason)`) through a new
`sendPromptToTabOutcome`, and the Boolean function is a one-line face over it, so the broadcast loop and the second
opinion keep their behaviour exactly. `startComparison` plans with the r353 rule, sends the plan's own prompt to
two open tabs one after the other through that same path, reads each side back with the existing
`readTranscriptForCompare`, and settles each side with `CompareRules.fromSend` — a failed send keeps its reason, a
send with no readable answer says "the prompt was sent, and no answer was read back". `CompareDialog` is one
column of full-width cards, never two 180 dp columns, reachable from the shell menu as "Compare two tabs", each
card naming its provider, the honest model line, and either the answer or the failure. `saveComparisonDocument`
builds the file with `Broadcast.run` — the existing one-file-for-many-providers machinery — and writes it through
the existing exporter.

**Decided:** the document maps a side that answered to `ANSWERED` and a side that failed to `FAILED` by passing
`sent = status == ANSWERED` to `Broadcast.run`; the first version passed `sent = status != WAITING`, which would
have printed a failure as "no answer was read back" and lost its reason. A comparison uses two tabs that are
already open — the dialog says so when there are fewer than two — because opening tabs is its own behaviour with
its own confirmations. `ShellAction.COMPARE` was added to the shell menu, and `ShellOverflowTest`'s
`actionFunctions` map gained the one line that test requires; that is the only older test touched.

**Not done:** automatic tab opening; choosing a model per side (a web page does not expose it, so the card says
"model not reported by the page").

**Fixed here before it could ship:** the patch did not compile. `ShellAction.COMPARE` was added to the enum but the
icon `when` in `AiHubStyleAppBar.shellIcon` is exhaustive, so the build stopped on a missing branch. I added
`ShellAction.COMPARE -> Icons.Rounded.SwapHoriz` - `Icons.Rounded.Compare` does not exist in this project's icon set
(the first attempt failed with `Unresolved reference 'Compare'`), and SwapHoriz is already used here, so it is known
to resolve. The agent listed every call site it touched but not the exhaustive `when`s, which is exactly where an
enum entry breaks a build.

**Verified here, not by the agent's word:** full suite on this tree, 1045 tests, 0 failures, 0 errors from fresh XML
in 118 files (r353 was 1041 in 117), matching `grep -c "@Test"` = 1045. One mutation: the document's per-side
`sent = status == ANSWERED` widened to `status != WAITING` - the agent's own first draft - fails
`theDocumentIsBuiltFromTheSessionAndSaysWhatHappened`, which asserts the failed side's BroadcastAnswer.state is FAILED
with its reason rather than EMPTY. That is the trace the agent caught in its own work before sending.

**The honest gap in the feature:** the dialog compares tabs that are already open and says so when there are fewer
than two; it does not open the two tabs itself, and there is no per-side model choice because a page does not expose
one, so the card prints "model not reported by the page". Both are stated, not hidden.

**Licence:** chathub at commit 852efba0 is GPL-3.0 - the agent read LICENSE this time and corrected its r353 report.
Nothing was copied from chathub in either round.
## r355 — share a conversation as a public link (everything up to the host)

**State:** 1054 tests (r354: 1045), 9 new in 1 new file. No build run here.

**Why:** queue item 8, the last one. Opt-in, off by default, an explicit action and a confirm, never automatic.

**The question this round raises, not answers:** this app has no upload destination. `grep -rn setRequestMethod
app/src/main/java` returns only the r352 catalogue fetcher, and there is no other POST anywhere. So the confirm,
the switch, the gate and the ledger are here and the destination is `ShareDestination.NONE`; choosing the host is
the owner's decision, and the report lists what that choice has to guarantee — revocation, expiry, retention, and
the link's shape — because the person is told it before they tap.

**Taken from:** `chathub`, commit `852efba00ca7f2888093510b3add33f3ee01dc9b`, **GPL-3.0** (checked in the clone:
`LICENSE` line 1-2) — the confirm sentence printed before the button, naming the host and the word public
(`src/app/components/Share/ShareGPTView.tsx:34-40`), the upload only on a press (`:24-32`), one POST to one endpoint
with the link built from the returned id (`src/app/components/Share/sharegpt.ts:66-73`), and the fact that the
reference has no delete and no expiry, which is the fact this app tells its own user. Pattern and shape adopted,
no code copied.

**Did:** `data/share/ShareRules.kt` — the document (text, characters, UTF-8 bytes, SHA-256 fingerprint), the
destination with `NONE` and a link built only from a host's own template, the confirm sentence generated from the
document, and `gate` with four refusals in the order the promises are made (off / no host / not confirmed /
already shared); `ShareUploader` with `NoShareHost` as its only implementation. `data/share/ShareStore.kt` — the
switch, default false, and the ledger of fingerprints already shared. The shell menu gained `SHARE_LINK` behind
`ShellMenuContext.shareEnabled`, so with sharing off the action is absent rather than greyed. The view model builds
the document before the dialog opens, gates the confirm, and reports a failure with its own sentence. The dialog
shows the confirm sentence and then the text itself in a monospace box, with Yes disabled while there is no host.

**Decided:** no host is invented; the confirm cannot promise a link the build cannot make. The switch and the
ledger are not in the settings backup, because a restore that turned sharing on for someone else's phone would be
the opposite of an opt-in. A second share of the same text is refused by fingerprint and says when the first one
happened.

**Not done:** the upload itself, waiting on the host decision.

**Fixed here, and it was a real gap in the patch:** `everyActionHasExactlyOneLine` failed. `SHARE_LINK` is in the
enum and in the menu, but the menu line is drawn only when `ShellMenuContext.shareEnabled` is true, and the test's
"everything" fixture left it at its default false - so the enum had an action with no line. The fixture now sets
`shareEnabled = true`, because "everything" has to mean every line, and I added
`theShareLineIsAbsentWhenSharingIsOffRatherThanDrawnAndRefused`, which asserts the line is absent with sharing off and
present when it is on. That test is the one his 228349997 decision actually needs: absent, not greyed.

**Verified here, not by the agent's word:** full suite on this tree, 1055 tests, 0 failures, 0 errors from fresh XML
in 119 files (r354 was 1045 in 118), matching `grep -c "@Test"` = 1055. One mutation: the `if (!shareEnabled)` refusal
removed from `ShareRules.gate` fails `sharingOffIsRefusedBeforeAnythingElse` and nothing else - the off switch is the
first promise the gate keeps.

**The round's real limit, stated so it cannot be mistaken for a working feature:** this app has no upload destination.
`ShareDestination.NONE` is the only one in the build, the confirm says "This build has no share host, so nothing will
be uploaded and no link can be made", and the Yes button is disabled. Nothing uploads. Choosing the host is his
decision, and the report lists what that choice has to guarantee because the person is told it before tapping: can a
link be revoked, does it expire, what does the host keep, and what the link looks like. The reference implementation
only POSTs - no delete, no expiry - so a link made there is public forever, and that is what this app will say to its
own user rather than implying otherwise.

**Deliberately not in the settings backup:** the sharing switch and the shared-conversation ledger. A restore that
turned sharing on for someone else's phone would be the opposite of an opt-in. If he wants it, it is version 5.
## r356 — one provider list: a remote-added provider appears in the drawer

**State:** 1059 tests in 120 files in my tree, 5 new in 1 new file. No build run here. (Your tree is at 1055
because your r355 fixture fix added a test my copy does not have; 1055 + my 5 − your 1 = 1059.)

**Why:** the gap r352 left named. A provider added by a remote catalogue was scraped when a tab's host matched it
and never appeared in the drawer, because the drawer reads the bundled catalogue asset and the scraper table is a
different file. Two lists, one app.

**Did:** `data/catalog/ProviderCatalogue.kt` — `merged(shipped, profiles)` returns the bundled catalogue plus one
entry per scraper profile whose id the bundle does not ship, is not `generic`, and names a host: label from the
profile, `url`/`freshUrl` from the first host, group `REMOTE_GROUP` appended to `groupOrder` so the drawer's own
grouping draws it, `profileId` its own id, and no price, privacy or quota claim. With nothing to add it returns the
`shipped` object itself. In the view model, `providerCatalog` changed from a `val` read once to a `@Volatile var`
derived from a new `shippedProviderCatalog`, rebuilt by `applyProviderCatalogue()` at the three moments the table
changes: startup, a remote catalogue accepted, and one cleared. Every reader already went through that one field
(`providerEntries`, the drawer, the manage screen, `openProvider`), so the drawer and the scraper now agree by
construction.

**Decided:** the bundled catalogue decides which providers exist and the scraper table may only add; a profile
whose id is already shipped is ignored, which is what "a remote entry cannot displace a shipped provider" means in
one filter. A remote-added row carries no price, privacy or quota claim, because a fetched file must not write the
fields those screens read as facts.

**Not done:** the share host, untouched. A remote-added provider is not in the settings backup and gets no default
favourite. Nothing adopted from a source this round.

**Verified here, not by the agent's word:** full suite on this tree, 1060 tests, 0 failures, 0 errors from fresh XML
in 120 files (r355 was 1055 in 119), matching `grep -c "@Test"` = 1060 - the agent's report said 1059, which was its
own count before my r355 fixture test existed in its copy; the tree is what counts. One mutation: `id !in shippedIds`
dropped from `ProviderCatalogue.merged` fails four of the five new tests, the displacement one among them - the guard
that stops a remote entry taking a shipped row is the same line that keeps the shipped list intact.

**Why the drawer could disagree, and why it cannot now:** the drawer read the bundled catalogue asset while the
profiles came from `scraper_profiles.json` - two lists. `BrowserViewModel.providerCatalog` was a `val` read once; it
is now a volatile field always derived from the bundled catalogue plus the scraper table in use, and every reader
already went through it, so the drawer and the scraper agree by construction. `applyProviderCatalogue()` rebuilds it
at the three moments the table changes: startup after the cached remote catalogue, a remote catalogue accepted, one
cleared. The remote group is appended to `groupOrder`; without that the row would exist and never be drawn.

**What a remote-added provider can and cannot do in the drawer:** it can appear under "From the remote catalogue" with
the profile's name, be opened on its first host, and be scraped with its own profile. It cannot take over a shipped row
(the same id is ignored), cannot claim price, privacy or quota, cannot claim a shipped provider's host (r352 refuses
that before storage), and cannot survive clearing the catalogue. With nothing added, `merged` returns the shipped
object itself, so "the shipped list is unchanged" is a fact about the instance, not about fields matching.

**Still open:** the share host, waiting on his decision - untouched this round.
## r357 — the compare view opens its own tabs

**State:** 1064 tests in 121 files in my tree, 5 new in 1 new file. No build run here. (Your tree is 1060 and my copy
is still one test short of yours, so this patch takes yours to 1065.)

**Why:** the gap r354 named. The comparison refused when fewer than two tabs were open; now it opens the tabs it
needs, so a provider that is not open is still a provider you can compare.

**Did:** `CompareRules` gained `CompareTabChoice` (`Reuse(tabId)` / `Open(providerId)`), `CompareTabPlan`,
`tabPlan(left, right, openTabs)` (the first open tab for a provider is reused, so a provider with two accounts does
not grow a third), `openRefusedSentence(label)`, `tabsToClose(plan)` and `aftercareSentence(plan)`. The view model's
picker names providers rather than tabs, `startComparison` plans against the catalogue instead of the open tabs, and
`ensureTabForProvider` reuses an open tab or calls the app's own `openProvider`. Both tabs are resolved **before
any send**: if either cannot be opened, the comparison is cleared, nothing is sent, and the sentence names the
provider. The sends themselves still go through `sendPromptToTabOutcome`, untouched. The dialog lists providers and
prints the aftercare sentence.

**Decided:** a provider that cannot be opened refuses the whole comparison and nothing is sent to either side — the
only shape where no prompt has been typed when the failure is known. A side that fails after both tabs exist is
that side's own failure and the other side keeps its answer, because by then one real answer exists and throwing it
away would be worse. The tabs stay open and the dialog says so: the answer is on the page as well as in the
session, and closing one would mean selecting it first and moving the person's view.

**Not done:** the share host, untouched. A comparison reuses the first tab for a provider rather than choosing an
account slot. Nothing adopted from a source this round.

**Verified here, not by the agent's word:** full suite on this tree, 1065 tests, 0 failures, 0 errors from fresh XML
in 121 files (r356 was 1060 in 120), matching `grep -c "@Test"` = 1065. One mutation: `choiceFor` always returning
`Open` (never reusing an open tab) fails three of the five new tests - reuse, the two-tabs case, and the aftercare
sentence that depends on whether either side was opened.

**The three decisions this round made, so they are not re-litigated later:** a provider that cannot be opened refuses
the whole comparison and sends nothing to either side (both tabs are resolved before the first send); a side that
fails after both tabs exist keeps the other side's answer, because discarding a real answer is worse; and the tabs
stay open with the dialog saying so, because closing one would move the person's view without them asking.

**His answer on the share host, same afternoon:** "مش هتفرق" - it does not matter to him. That is not a choice of
host, and choosing one on his behalf would put his conversations on a third party's server by shrug. The switch stays
off, `NoShareHost` stays the only destination, and nothing uploads. He was told the one condition that would change it:
a host that lets a link be revoked, because otherwise a link is public forever.

**What is proven and what is not:** the tab plan, the reuse rule, the refusal sentence and the aftercare rule are
proven. No tab has actually been opened on a device, and `openProvider` is exercised only through its call site.
## r358 — the Gemini capture: r344's claim did not hold, and here is why

**State:** 1072 tests in 122 files in my tree, 8 new in 1 new file. No build run here, and no device: the
diagnosis is read from the code.

**Why:** the phone report — a very large Gemini chat "captured no messages at all", scroll mode still running the
endpoint first, and the fallback sometimes stopping. r344 was reported as the fix and was not one.

**What was actually wrong, in two defects.**

1. **One sentence for every failure.** `downloadActiveTabAsMarkdown` and `runExtractAndCompress` printed
   `EXTRACTION_TIMEOUT_MESSAGE` — "the chat history did not finish loading within 3 minutes" — whenever the
   transcript was null. That covered a timeout, an endpoint that answered and held no messages, a session API that
   returned nothing, a DOM read that matched nothing, and a scroll capture that read nothing. The budget's own
   sentence (`DataLayerBudget.timeoutMessage`) existed and was emitted as a *snackbar* inside the read, but the
   caller then replaced the outcome with the generic one. That is why it reads the same as before r344.
2. **A poll that could manufacture a timeout.** `pollDataLayerStatus` had `if (status?.optBoolean("done") ?: true)
   return lastRaw`. A status that could not be read at all — a dropped `evaluateJavascriptAsync` — was treated as
   **done**, returned a null payload, and the caller reported a timeout of one poll interval (~250 ms) for a read
   that was never given its budget. That is the "sometimes it moves to scroll and sometimes it just stops" shape.

**And what was not wrong:** scroll mode does not reach the data layer. `CaptureRoute.plan(MANUAL_SCROLL)` returns
`endpointFirst = false` and `obtainTranscript` runs the endpoint block only inside `if (plan.endpointFirst)`; the
only other caller of `extractTranscriptWithHydration` is the compare/second-opinion reader, not the capture button.
The r315 rule is intact. I turned it from a comment into `CaptureOutcome.mayReadDataLayer` so the next reader cannot
miss it. None of r350, r351, r352 or r356 can change what the reader sees with default settings — I read each diff
against the path rather than guessing, and the report says what each one could and could not do.

**Did:** `scraper/CaptureOutcome.kt` — `reasonFor(...)` (one sentence per fact: timeout, empty endpoint, empty
scroll, both, or an honest "did not say why"), `mayReadDataLayer(plan)`, and `isFinished(statusJson)` where an
unreadable status is **not** finished. `BrowserViewModel`: `ExtractionOutcome.Failed(reason)` added, the poll uses
`isFinished`, `obtainTranscript`'s tail turns a scroll capture that produced nothing into `Failed(reasonFor(...))`,
and both call sites print a `Failed` outcome's own sentence before the generic branch, which now logs
`CAPTURE_NO_TRANSCRIPT` so it cannot be silent again.

**Decided:** no route violation was found, so none is claimed. A capture that ends with no transcript now ends with
the sentence that names which of the five things happened; the generic timeout sentence survives only as a last
resort, and it logs when it is reached.

**Not done:** if the large chat still returns zero *with the endpoint named as empty*, the payload is arriving and
the parser is discarding it — a different round, and I asked for the `DATA_LAYER_EMPTY` diagnostic line from the
phone before touching `PageDataLayer.parseStatus`.
## r359 — the same class swept: the payload cap r344 claimed, and six silent verdicts

**State:** 1080 tests in 123 files in my tree, 8 new in 1 new file. Patch against the r358 tree. No build run here.

**Why:** the r358 report found that a capture with no transcript had one sentence for every cause. This round
sweeps the rest of that class and finds the one that explains his symptom.

**The find:** `PageDataLayer.MAX_PAYLOAD_CHARS` was **8_000_000**, not the 24_000_000 r344's report claimed. It is
checked in `parseStatus` and `describeStatus`, and a payload over it makes `parseStatus` return null — so a very
large conversation is read, is too big, and is discarded in a way the screen reports as "no messages at all". The
constant is now 24_000_000 and a payload over it is named: "The Gemini conversation is N characters, and this build
reads up to 24000000... use scroll mode for this conversation, or split it." A test asserts the constant, so a
report can no longer claim a number the code does not carry.

**Did:** `CaptureOutcome.reasonForStatus(...)` maps each `PageDataLayer.describeStatus` verdict — `payload_too_large`,
`empty_payload`, `not_finished`, `no_status`, `unreadable_status`, `error:X` — to its own sentence, adds a timeout
beside it when one also happened and the empty-scroll fact when the fallback read nothing, and falls back to
r358's rule for a verdict it does not know. `BrowserViewModel` keeps the page's verdict in `endpointStatus` and
builds the sentence from it instead of discarding it. Sweep table in the report: 8 fixed, 3 deliberately left with
the reason (the DOM path and the Tier-1 blank payload need a recorded payload from his phone before the parser is
touched; bulk export is a different path).

**Very large chats, stated:** extraction ceiling 180 s (unchanged, now the last resort rather than the first
sentence), page-data ceiling 30 s with 4 s extensions while the page is working (unchanged), payload 8 M → 24 M
with the new sentence, one retry (unchanged), the scroll capture's turn ceiling (unchanged, already honest), and
the new risk stated plainly: 24 M characters is about 48 MB of Java string plus the WebView's copy, which is the
ceiling this phone has shown it can hold — above it the sentence says so rather than the app dying mid-read.

**Not done:** the share host (yours), the DOM/Tier-1 empty paths (need his `DATA_LAYER_EMPTY` payload), and the
improvements queue resumes next round.
## r360 — the 200-message read: one frame of a multi-frame response, and a page boundary nobody named

**State:** 1085 tests in 124 files in my tree, 5 new in 1 new file. Patch against the r359 tree. No build run here.

**Why:** endpoint mode works again after r358/r359, and returns only the last 200 messages of a very large chat.

**Where 200 comes from — all three candidates checked.** Not a cap in our code (`grep "200"` in `PageDataLayer`
returns only HTTP statuses). It is a paginated response read one batch at a time, twice over: our own request asks
the Gemini read-conversation RPC for **1000 turns** (`[cid, 1000, null, 1, ...]`, `PageDataLayer.kt:362`) and the
server answers with **100**, which is 200 messages; and the reader returned on the **first** matching frame of a
stream that can carry several (`finishOk(...); return;`), so every frame after the first was discarded. And the
parser reads `root[0]` — the turn list of one payload — which was that one frame.

**Did:** the Gemini branch now collects every `wrb.fr`/`hNvQHb` frame and finishes once with all of them;
`parseGeminiPayloads` takes either form (a single payload parses exactly as before) and merges the pages through
`mergePages`, which reverses newest-first pages into reading order and keeps a message that straddles two pages
once, keyed by role and the first 120 characters of its first segment. A read that stops exactly on the boundary
logs `DATA_LAYER_PAGE_ONLY` and says: "Read 200 messages from Gemini, which is one full page of its history. The
older messages were not read: this build cannot ask this provider for the next page, so use scroll mode for the
whole conversation."

**Decided:** the sentence does not say "200 of N", because the total is not in the payload this build reads and the
page's own DOM only holds the loaded window — which is exactly why `TranscriptCompleteness` never caught this. A
number I cannot verify is the mistake r358 was about, so the sentence states what was read, that it is one page,
and the one thing that works today. Fetching the next page needs the continuation token from that positional
payload; guessing its field would be the same mistake, so it needs one recorded payload from his phone.

**Not done:** the continuation request (needs the payload), the share host (yours), and the improvements queue
resumes next round.

**r358, r359 and r360 shipped together as one capture fix, verified here:** full suite 1086 tests, 0 failures, 0
errors from fresh XML in 124 files (r357 was 1065 in 121), matching `grep -c "@Test"` = 1086. APK
62aacd0f9486ff8b242b235fcc006e66. The three rounds were verified as one tree because that is what ships; each was
also green on its own as it was applied (r358 1073, r359 1081, r360 1086).

**What was actually wrong, in one place so it is not lost:** r344's report claimed the payload cap was 24 000 000
characters. The code carried `8_000_000`. A very large Gemini conversation was read, exceeded 8 M, and `parseStatus`
returned null - which the screen reported as "it captured no messages at all". r359 set the constant to 24 M and made
an over-cap payload say its size and the limit instead of vanishing. r360 then found the other half: our request asks
the Gemini RPC for 1000 turns, the server answers with 100 turns = 200 messages, and the reader returned on the FIRST
matching frame of a stream that can carry several - so a paginated answer was read as one page. It now collects every
frame, merges pages newest-first into reading order, keeps a straddling message once, and says when a read stopped
exactly on a page boundary.

**A test gap I am naming rather than papering over:** the frame-collection change in `PageDataLayer` is a line inside
an injected JavaScript string. The new tests cover the merge rule, the page-boundary rule and the sentence, but no
test would fail if the frame collection went back to returning on the first frame - the agent said so itself (it did
not build a Gemini payload fixture because the shape is positional and a wrong fixture would prove nothing). That is
the next round's job, and a recorded `DATA_LAYER_OK` / `DATA_LAYER_PAGE_ONLY` line from his phone would settle the
continuation token at the same time.

**Still unproven and said so:** no device ran any of this, so what is proven is the sentences, the cap constant, the
merge rule and the page rule - not that his chat now reads whole. The one thing that would close it is the diagnostic
line from his phone on the new build.
## r361 — the round numbers: the false top, the ceilings that cut silently, and a timer that moves

**State:** 1118 tests in 128 files (was 1085 in 124). 33 new tests in 4 new files, one existing assertion updated.
Patch against the r360 tree, 11 files. No build run here.

**Why:** after r358/r359 the endpoint read worked and returned only the last 200 messages; on an older build the
scroll capture saved about 400 and ignored the rest however far he scrolled; and the scroll capture sometimes
announced the top of the conversation while the page was still fetching older turns. All three are the same
failure — a round number ending a capture without a word — and he asked for a longer timer on top of it.

**Did:**
- *The false top.* The manual capture called the top on two pixels of scroll position for 700 ms
  (`TranscriptExtractor.kt`, `state.atTop = distanceFromTop() <= 2`), and the auto-scroll loop did the same from
  the step script's `after <= 2`. Both now ask the page: `ManualCaptureTop.isTop` needs the top held for 3 s with
  nothing grown, no DOM mutation for 1.5 s and no visible spinner, and a page that grows after being called the
  top clears the flag. The auto-scroll waits while the page reports loading.
- *The ceilings.* The scroll capture's own turn ceiling is `maxTurns = 20_000` here and was reported without a
  number; the sentence and the file header now carry the ceiling the page reported. The completeness probe stopped
  at 400 prompts and handed that slice to `judge` as if it were the page — a 400-of-900 capture was certified
  complete; it now counts every distinct prompt in-page and compares against that total. The sweep's step ceiling
  and its clock each got their own reason, and the file note names the steps, the turns or the seconds.
- *The timer.* The settle went from 700 ms to 3,000 ms; the sweep's deadline now moves while the page grows (base
  90 s unchanged, 12 s of no progress before it may stop, 180 s ceiling); the auto-scroll runs on the same rule
  with a 1 s pause at the top instead of 380 ms; and every clock stop says it was the clock.
- *The missing read.* `readDomWithHydration` never read the sweep's status, so a DOM read that stopped early
  produced a file with no note at all. It reads it now and the note goes into the header.

**Decided:** a capture that is short because the page was still loading gets its own sentence, separate from "you
had not reached the top", because the two need different actions — wait for the page, or scroll up. And the probe's
bound stays on the payload (400 texts) rather than on the count, because the count is what has to be exact.

**Not done:** the Gemini next page still needs one recorded payload from his phone, the share host is his
decision, and the improvements queue resumes next round.

**Verified here, not by the agent's word:** full suite 1119 tests, 0 failures, 0 errors from fresh XML in 128 files
(r360 was 1086 in 124), matching `grep -c "@Test"` = 1119. No mutation this round: the run hit its time limit before
one could be run and rebuilt, so this entry records that the green suite is the whole verification and the mutation
step is owed on r361's claims - starting with the completeness probe (`out.length < 400`), which is the one that
matters, because it is the check that exists to catch a short capture and it was certifying one as complete.

**The behaviour change he must know about:** a long conversation whose capture is short will now be REFUSED
("Extraction looks incomplete...") where it used to save silently. That is the point - a silent short save is what he
kept finding - but it is a change he will feel, so it is said to him rather than discovered.

**The 400 he reported:** there is no 400-turn ceiling in this tree's scroll path (its ceiling is 20 000 turns). What
was 400 is the completeness probe reading the first 400 prompts and treating that slice as the page. The old build he
was on may have had a real 400; I cannot read that build, so that half is left unanswered rather than guessed at.

**Timers, with the numbers:** settle 700 ms -> 3 000 ms; "still loading" window 1 500 ms; sweep stops after 12 s with
no growth; ceiling 180 s; auto-scroll pauses 1 s at the top instead of 380 ms. Every clock stop says it was the clock,
in the file and on screen.
## r362 — the owed mutations, the frame-collection test, and a parity map that was out of date

**State:** 1124 tests in 130 files in my tree (the r361 tree shipped with 1119 in 128; the extra one is yours). Patch
against the r361 tree, 5 files, **no main-source change** — this round is tests and one document. No build run here.

**Why:** r360 changed the Gemini reader from returning on the first `wrb.fr` frame to collecting all of them, and that
line is inside injected JavaScript, so nothing would have failed if it reverted — which is the bug that gave the
phone 200 messages. The r361 mutations were owed and never run. And the parity document's round order still sent the
next rounds to work that had already shipped.

**Did:**
- *The mutations, as far as this sandbox allows.* There is no `javac`, `kotlinc`, Gradle or Android SDK here, so I
  could not run the suite. Instead each mutation is applied for real to a copy of the r361 tree and shipped as a
  patch (all five apply, one file each), and each failure is **derived** by evaluating the shipped and mutated
  expressions on the exact inputs the covering test uses, with the harness attached. The table is in
  `r362-mutations.md`.
- *What the mutations found in my own tests:* the 700 ms case in `ManualCaptureTopTest` sits exactly on the old
  rule's boundary, so a revert to `msAtTop > 700` survived it. A 1,000 ms case is added, and that is the one that
  catches the false-top revert.
- *The frame collection, pinned both ways.* `GeminiPayloadFixture` holds the one copy of the positional payload shape
  (moved out of `PageDataLayerTest`, which now delegates), and `GeminiMultiFrameTest` asserts that two frames produce
  every turn of both in reading order by role and text, that a straddling turn is kept once, that one frame reads the
  same as a plain payload, that a bare payload still reads, and that a response with no matching frame still fails.
  The script half asserts the collection is there and the single-frame `finishOk(..., frame[2], ...)` line is not.
- *The parity map corrected.* Rows 2, 3 and 6 of its round order are shipped, each with the code cited; row 1 is
  split into capture selectors (done) and extraction selectors (still 15 inline literals in `TranscriptExtractor.kt`);
  the round order is now row 1b, then row 5 only on evidence.

**Decided:** the fixture reuses the shape the existing passing tests already parse rather than inventing one — it is
as faithful as those tests and no more, and it does not substitute for a recorded payload. Each mutation is split
into its script half and its rule half, because each half has its own pin and reverting one alone would have looked
like coverage. Row 1b does not start in this round: it is the map's largest item and wants its own round and
fixtures.

**Not done:** row 1b (the extraction selector table) is the queue's next item; the Gemini continuation token still
needs one recorded `DATA_LAYER_OK`/`DATA_LAYER_PAGE_ONLY` line from his phone; the share host is his decision.

**Verified here, not by the agent's word:** full suite 1125 tests, 0 failures, 0 errors from fresh XML in 129 files
(r361 was 1119 in 128), matching `grep -c "@Test"` = 1125. The mutation I ran myself, because the agent cannot: the
frame collection reverted to `finishOk('gemini_batchexecute_hNvQHb', frame[2], 200); return;` inside the JS string
fails `theReaderScriptCollectsEveryFrameAndNoLongerReturnsOnTheFirst` in `GeminiMultiFrameTest`. **The 200-message bug
now has a test that goes red if it comes back** - that gap is closed. (First attempt filtered the wrong class and
reported a false pass; the filter was the mistake, not the test.)

**The agent's honesty about its own mutations:** it cannot run Gradle, so it shipped the five mutation patches and a
derivation harness instead of claiming three red builds. I ran one of them end to end (above). The other four are
still owed as runs, not derivations - the probe, the judge's total, the false top, and the sweep clock.

**A stale queue, found and corrected rather than worked:** three of the four remaining parity rows were already
shipped (achieved ratio, bounded retry, HAR export). The map now carries a verdict and the code that answers each row,
row 1 is split into capture selectors (done) and extraction selectors (15 inline literals in TranscriptExtractor.kt,
still open), and the round order is row 1b then row 5 only on evidence. Row 1b is next and wants its own round.

**What the fixture is not:** it is the same shape the existing Gemini tests already parse, not a recorded frame from
his phone. So it is exactly as faithful as the tests that were already green, and no more. The continuation token
stays open until he sends a DATA_LAYER_OK or DATA_LAYER_PAGE_ONLY line.
## r363 — the extraction selectors are a table

**State:** 1138 tests in 131 files (was 1124 in 130). Patch against the r362 tree, 7 files: 4 main (1 new), 2 test
(1 new), and the parity map. No build run here.

**Why:** the comparison map's last open row. The extraction script carried its provider markers as literals inside the
injected JavaScript - fifteen mentioning ChatGPT's own, the rest naming Claude's, Gemini's and DeepSeek's - so a page
change meant finding every one of them.

**Did:**
- *The table.* `scraper/ExtractionSelectors.kt` holds every marker the script used to type inline, as one `Row`:
  the role attributes and their query form, the user bubbles, the assistant content and its copy-turn action, the
  reasoning panels, the code badge, the ChatGPT turn test-id prefix, the sixteen turn candidates, the structural and
  live turn selectors, Gemini's own roots, and the content-signal tail. Twenty sites in `buildExtractionScript` now
  interpolate `sel.<field>`, quoted with `JSONObject.quote` so a selector holding quotes of both kinds cannot end the
  JavaScript string it is pasted into.
- *Nothing changed for any provider.* Every value is the string it replaced; the JavaScript differs only in quoting.
  The profile keeps owning the turn, user, assistant and code-block selectors (that half was already a table with
  `versions` rows), and structural CSS stayed put. No provider has its own row yet, because no provider's marker set
  differs from the union - a marker that is not on the page matches nothing - and `forProvider` is where a split
  would go when one is needed.
- *A miss says which provider and which role.* The script reports the role whose selector matched nothing
  (`firstMissedRole`), the transcript carries it, and the refusal uses it: "Nothing was read from this Gemini page:
  its assistant selector (model-response) matched no elements, so the page's layout has probably changed." A role the
  profile has no selector for gets its own sentence.
- *Two assertions updated, not deleted.* `TranscriptExtractorTest` pinned two literal JavaScript snippets; they now
  assert the interpolated form read from the table, so they cannot drift from the selector the script really uses.

**Decided:** Priority 1A and the live-mount count used two selectors that look alike and are not the same (the live
count adds `[data-message-author-role]`). My first pass pointed both at one field, which would have widened Priority
1A; the table now has two fields and a KDoc saying why. That was the failure this refactor was most likely to have,
and it is the reason the round's condition was "no behaviour change" rather than "clean it up while you are there".

**Named, not fixed** (the round's condition): the `conversation-turn-N` parity rule for untagged roles, the
`data-role` asymmetry between the attribute read and the query form, the hashed DeepSeek class `.fbb737a4`, and the
two generic UI selectors left in the noise list.

**Not done:** the four owed mutation runs (no compiler here); row 5 on evidence; the Gemini continuation token needs
one recorded line from his phone. The parity map's queue is now empty of real work.

**Fixed here, and it was the round's own class of bug:** `theChatGptScriptReadsChatGptsOwnMarkers` failed on the first
run. The table's markers are joined into one selector string and that whole string is JSON-quoted for JavaScript, so
ChatGPT's marker - the only one carrying double quotes - reaches the script escaped (`data-testid^=\"conversation-turn-\"`)
and a plain `contains(marker)` cannot find it. My first correction asserted the fully quoted form, which then failed for
the other three, because they are inside the joined string rather than quoted alone. The assertion now escapes the
marker the way the join does. Both attempts are recorded because the second one is the mistake a later reader would
make too.

**Verified here, not by the agent's word:** full suite 1139 tests, 0 failures, 0 errors from fresh XML in 130 files
(r362 was 1125 in 129), matching `grep -c "@Test"` = 1139. One mutation: `liveTurnSelector` collapsed into
`chatGptTurnSelector` - the exact near-miss the agent says its own first pass made - fails
`theShippedRowHoldsTheMarkersTheScriptUsedToCarry`. So the two look-alike selectors are pinned apart by a test, not by a
comment.

**What this round did not do, on purpose:** no provider's extraction changed. Every value in the table is the string it
replaced; the JavaScript differs only in quoting. Four things are named as suspicious and left alone: the
`conversation-turn-N` parity rule (if ChatGPT numbers from zero, the role is inverted - no recorded DOM to check), the
`data-role` asymmetry, DeepSeek's hashed classes (`.fbb737a4`), and two generic selectors in the noise list. A refactor
is not the place to fix a selector nobody has verified.

**Still owed:** the four r362 mutation runs (probe, judge total, false top, sweep clock) - the agent has no compiler,
so they stay as patches until I run them here.
## r364 — no clock ends a capture

**State:** 1130 tests in 132 files (was 1138 in 131). Patch against the r363 tree, 21 files: 9 main, 12 test (1 new).
No build run here.

**Why:** his message at 5:31 PM: any chat should be capturable however long it is, and the app kept deciding it had
waited long enough. The extraction had a 3-minute deadline (`EXTRACTION_TIMEOUT_MS = 180_000L`), the provider-data
read had a 30-second ceiling it walked toward 4 seconds at a time (`HARD_CEILING_MS`, `EXTENSION_STEP_MS`), the
session-API read had a 3.8-second cap, the auto-scroll had 240 steps and a 90-second budget, and scroll mode ended
itself by deciding it had reached the top (`SETTLE_MS = 3_000L`). Every one of them ended a capture the person was
watching, and the sentences they produced named a clock rather than a fact.

**Did:**
- *Every capture clock gone.* Both `withTimeoutOrNull(EXTRACTION_TIMEOUT_MS)` wrappers around `obtainTranscript` are
  removed with the constant and its 3-minute sentence; `DataLayerBudget` is now `POLL_INTERVAL_MS`, `MAX_ATTEMPTS`,
  `shouldStop(done, cancelled, elapsedMs)` and two sentences, with `deadlineMs`, `ceilingFor`, `retryBudgetFor`,
  `HARD_CEILING_MS`, `EXTENSION_STEP_MS` and `timeoutMessage` deleted; `DataLayerMechanism.readTimeoutMs` and its
  seven per-mechanism values are deleted because nothing read them any more; the session-API read polls until the page
  reports its own read finished instead of stopping at 3.8 s; `driveAutoScroll` is `while (true)` and returns only on
  `captureCancelRequested` or a null session.
- *Endpoint mode has a Cancel.* The progress banner's button reads **Cancel** while an endpoint read runs
  (`BrowserScreen.kt:595`) and still reads "Stop" for compressing and handoff injection. It reaches
  `stopCurrentOperation`, which sets `captureCancelRequested`, cancels the job, tells the page to stop, and emits
  `DataLayerBudget.cancelMessage(label, answered)` - "before it answered, so nothing was read" or "after the page
  answered. The transcript was not built". The two states are different facts and the sentence says which.
- *Scroll mode has no top.* The injected script lost `isAtTop`, `atTop`, `atTopSince`, `prevTurnCount`,
  `prevScrollHeight`, `lastGrowthAt` and `reachedTop`, and the status and stop answers no longer carry a top either.
  `ManualCaptureTop` keeps only `LOADING_WINDOW_MS = 1_500L`, `pageStillLoading` and the sentence it feeds. The pill
  draws the arrow the whole time the capture runs and saves on a tap at any point; X stops the mode.
- *The failure surface is unchanged.* Every sentence that names a real cause still comes out of the same two
  functions: empty payload, not finished, no status, unreadable status, the page's own error, payload over the cap,
  the empty scroll, the one-full-page boundary, the ceiling stop, the still-loading stop. What left is only the
  branch that named a clock.

**Decided:** the hydration sweep's clock (`HydrationBudget.BASE_MS = 90_000L`, `HARD_CEILING_MS = 180_000L`,
`NO_PROGRESS_MS = 12_000L`) stays, and this entry is where that decision is written rather than hidden. Its only
caller is `readDomWithHydration`, whose only call site is `readTranscriptForCompare` - the fan-out compare path r358
put out of bounds - and neither capture mode reaches it. The page-data ceiling (`MAX_PAYLOAD_CHARS = 24_000_000`)
also stays: it is a size, and half-parsing 24 M characters would write a file that looks complete and is not. Both are
named in the report as remaining rather than described as removed.

**Named, not fixed:** X in scroll mode still deletes the spool and says "Nothing was saved"; whether X should keep the
turns already written is his call, because it would make the icon and X the same button. Three non-capture clocks stay
too, with their reasons in the report: the 30-second renderer-install guard, `WebViewPool.DEFAULT_EVAL_TIMEOUT_MS =
5_000L`, and `TranscriptExtractor.awaitCompletion(timeoutMs = 240_000L)`, which no production code calls.

**Not done:** the four owed mutation runs (no compiler here) - the probe and the judge's total are still runnable, the
false-top one no longer applies because the rule it mutated is gone, and the sweep-clock one still applies. The Gemini
continuation token still needs one recorded line from his phone.

**Verified here, not by the agent's word:** full suite 1131 tests, 0 failures, 0 errors from fresh XML in 131 files
(r363 was 1139 in 130 - the count FELL because 16 tests pinned the clocks that were removed and 8 replaced them), and
`grep -c "@Test"` = 1131. APK 5fad25bc7292acb9fca601fee9261213, and a rebuild after restoring the mutated file produced
the same md5.

**A mutation that did NOT fail, which is the finding of this round:** I bounded `driveAutoScroll` to a single step
(`while (mutationSteps++ < 1)`) and `NoCaptureClockTest` stayed green. The reason is in the test: its auto-scroll case
asserts that the strings `AUTO_SCROLL_MAX_STEPS` and `AUTO_SCROLL_BUDGET_MS` are absent from the source and that the
function still exists - it is a text scan, not a behaviour. So "the auto-scroll has no ceiling" is not tested: a ceiling
re-introduced under a different name would pass. That is the same class of gap r344 was, and it is named here rather
than counted as coverage.

**His two verbs, kept apart:** the icon saves what has been detected; X stops the mode and discards. The agent asked
whether X should keep the partial file; his sentence distinguishes the two ("يحفظ" for the icon, "يوقف" for X), so X
discards and says "Nothing was saved." No question goes back to him for a decision his words already make.

**What stays, and why:** the hydration sweep clock (its only caller is the compare read, which neither capture mode
reaches), the 24 M payload cap (a size, not a clock - half-parsing it would write a file that looks complete), the 30 s
renderer-install guard, WebViewPool's 5 s single-eval default, and `awaitCompletion`'s 240 s (three test call sites, no
production caller).

**Still owed as runs:** the four r362 mutations - the probe and the judge's total are still runnable, the false-top one
no longer applies because the rule it mutated is gone, and the sweep-clock one still applies.
## r365 — the two capture loops are driven, not scanned

**State:** 1145 tests in 136 files (was 1130 in 132). Patch against the r364 tree, 11 files: 6 main (3 new), 5 test
(4 new). No build run here.

**Why:** his mutation bounded `driveAutoScroll` to a single step and `NoCaptureClockTest` stayed green. The r364
claim "the auto-scroll has no ceiling" was a scan of the ViewModel's text for two constant names, so a ceiling
re-introduced under any other name would have passed it. A test that cannot fail is worse than none, and this round
exists to replace the ones that could not.

**Did:**
- *The auto-scroll loop left the ViewModel.* `scraper/AutoScrollLoop.kt` is `run(isCancelled, hasSession, step,
  pause): Exit`, with the step source, the pause and both conditions injected. It takes no count and no elapsed time,
  so there is nothing for a ceiling to be compared against, and its only exits are `CANCELLED`, `SESSION_GONE` and
  `PAGE_STOPPED_ANSWERING`. `pauseFor` keeps r218's two numbers (380 ms, 1,000 ms while loading or at the top) as
  values a test asserts. `atTop` stays as an input because it changes the pause, never the exit - r364 removed the
  top as an ending, not as a fact.
- *The endpoint poll got the same shape.* `scraper/CapturePoll.kt` is `untilFinished(isCancelled, readStatus,
  isFinished, pause)`, and `pollDataLayerStatus` is three lines of wiring. This is the loop the removed extraction
  deadline used to end, so the deadline's removal is now tested where it can be tested without a device.
- *Two more decisions became values.* `CaptureControl.stopButtonLabel(isExtracting, isManualCaptureActive)` owns the
  Cancel/Stop word that r364 chose inline in the Compose tree, and `CaptureOutcome.reachedHistoryBoundary` /
  `historyBoundaryNote` own the completeness decision and its four-branch note that were computed inline in the save
  path.
- *The audit he asked for.* Seven r364 claims rested on a source scan. Three are gone entirely (the auto-scroll
  ceiling, the extraction deadline, the data-layer deadline) and replaced by driven loops. One was split into a value
  (the word, the sentence) plus one seam assertion, named as a seam. Two stay because the injected page script is
  only observable as text without a device - and the entry says so, with the structural counterparts that would catch
  a top rule reaching Kotlin. The three constant-value assertions stay because they assert values, not names.

**Decided:** the one source read left in the suite (`NoCaptureClockTest.theEndpointReadIsWiredToTheCancelFlag`) is
labelled in its own KDoc as the seam between three things each tested by value. "Which function a button invokes" has
no value to assert, so the choice is a named seam or no test at all; a Compose test is the real answer and is not in
this round.

**Named, not fixed:** `theLoopHasNoExitThatNamesATopOrACount` stays green under `mut-4` (a 240-step ceiling inside the
loop), because the exit set does not change when a ceiling is added. The count test is what fails. That is written
into the report so nobody reads the structural test as stronger than it is, and the same is said of `mut-5`, where
the return value is null either way and only the poll count discriminates.

**Not done:** the four r362 mutation runs are still runs I cannot do - this box has `java` and no `javac`, `kotlinc`,
Gradle or SDK. What changed is that three of them are now verified to apply to the r364 tree (`patch --dry-run`:
1a at 120 offset 9, 1b at 77 offset 9, 3a clean), the false-top one is void because its rule is gone, and this round
adds two mutations of its own for the new tests. The improvements queue resumes next round.

**Fixed here, and it was the round's own class of bug:** `noCombinationProducesANoteThatClaimsTheTopWasReached` failed
on the first run because it searched each note for the bare substring "top" - and "The capture s**top**ped at its own
turn ceiling" contains it. The assertion now checks phrases ("reached the top", "at the top", "from the start"). A
substring test that fails on a word it was never about is the same species as a test that cannot fail: both are about
the assertion, not the behaviour.

**Verified here, not by the agent's word:** full suite 1146 tests, 0 failures, 0 errors from fresh XML in 135 files
(r364 was 1131 in 131), matching `grep -c "@Test"` = 1146. And the mutation I asked for: the agent's `mut-4` puts a
240-step ceiling back into `AutoScrollLoop` under a different name, and `aStepSourceThatNeverStopsIsNeverStoppedByTheLoop`
goes red. **The gap my r364 mutation found is closed behaviourally** - the loop is driven by an injected step source and
pauses, and no count or elapsed time is available to compare against.

**The audit it owed, and what it found:** of the seven r364 claims that rested on a source scan, three are now driven
loops (auto-scroll ceiling, extraction deadline, data-layer deadline), one was split into values (the Cancel/Stop word
and the cancel sentence, each tested by value), two stay as scans because the injected page script is only observable as
text without a device - with their structural counterparts named (no `Exit` value for a top, and a boundary test that
no input produces a top note) - and three constant-value assertions stay because they assert values, not names.

**What is still not proven:** the `withTimeoutOrNull` removals are source facts, not behaviour, because they need a
WebView; the Compose seam is tested by value, not by a Compose test. Said here so the green suite is not read as more
than it is.
## r366 — the recovery sentence counts in days

**State:** 1146 tests in 136 files (was 1145 in 136). Patch against the r365 tree, 2 files. No build run here.

**Why:** the improvements queue had no open row. `COMPARISON-MAP.md`'s closing line says so, row 5 is open on evidence
(no provider reported unreadable), and the three named items of the direction - automatic failover, free-only mode,
the per-provider quota/cooldown view - are shipped (`ProviderExhaustion` r172-r178, `CompressionService.kt:642`
ordering by cooldown, `SettingsScreen.kt:1144` rendering the status rows). So the round took the highest-value open
defect in that same area: the one sentence whose job is to tell a person when their allowance comes back counted in
hours for ever.

**Did:**
- *One boundary in `ProviderExhaustion.inWords`.* Under a day counts in hours as before; a day and beyond counts in
  days, rounded at the half day. A quota that resets tomorrow read "in about 24 hours" and one that resets on the
  first of next month read "in about 720 hours"; they now read "in about 1 day" and "in about 30 days".
- *The boundaries are asserted either side of the change:* 1,439 minutes is still "in about 24 hours", 1,440 is "in
  about 1 day", 2,159 rounds down to one day and 2,160 is two, 7 days and 30 days are themselves. The existing
  150-minute case still reads "in about 3 hours", which is the assertion that would catch a boundary set too low.
- *The KDoc that stated the old rule as if it were the whole rule* now carries the reason a day is the boundary.

**Decided:** the half-day rounding rounds *down*, because rounding a wait up tells the person to come back later than
they need to. It is asserted rather than left to the reader.

**Named, not fixed:** the queue has no open row, so the next real feature needs his pick. Three ranked candidates are
in the report with the project each would be grounded in: a transcript library with search over saved captures
(grounded in the two exporter projects already in the ledger), markdown fidelity for nested lists and block quotes
(grounded in turndown's GFM rules), and row 5 on evidence.

**Not done:** the mutation runs (no compiler here: `java` and no `javac`, `kotlinc`, Gradle or SDK). No code was
adopted this round, so no ledger row and no NOTICE change.

**Verified here, not by the agent's word:** full suite 1147 tests, 0 failures, 0 errors from fresh XML in 135 files
(r365 was 1146 in 135), matching `grep -c "@Test"` = 1147. One mutation: the day boundary pushed out of reach
(`minutes < 1_000_000_000L`) fails `aDayAndBeyondCountsInDays` - the sentence the round exists for.

**Why this round and not a new feature:** the parity map has no open row. Its own closing line says so, row 5 is open
only on evidence (no provider reported unreadable), and the three items of his stated direction are shipped. So the
agent took the highest-value open defect in that area instead of inventing a row: `ProviderExhaustion.inWords` stopped
at hours, so a quota resetting tomorrow read "in about 24 hours" and one resetting on the first read "in about 720
hours" - a number the person has to divide, in the one sentence whose job is to save them from guessing.

**The direction decision is mine and it is made:** next is a searchable transcript library - the app writes a capture
per conversation and nothing can find one by what it said. It is what makes the capture rounds pay off, and both
reference projects are already in the ledger.
## r367 — the saved captures are searchable

**State:** 1163 tests in 137 files (was 1146 in 136). Patch against the r366 tree, 7 files: 5 main (2 new), 2 test
(1 new). No build run here.

**Why:** the app writes one transcript per capture and nothing could find a capture by what it said, so the capture work
only paid off if you remembered which conversation it was. This is the row he picked: a searchable transcript library.

**Did:**
- *`data/export/TranscriptLibrary.kt`.* Parses a capture file back into its header and its turns (the writer's own
  `# Title`, `- **Provider**: `, `- **Extracted**: `, `- **Messages**: `, `### Turn N` and `**User**` / `**Assistant**`
  lines), and searches them: bare words and `"quoted phrases"`, case-insensitive, every term in the same turn, newest
  capture first, 50 results with a sentence that says it stopped.
- *A result says which conversation, which turn and which line.* `match.lineInFile` is the line the turn's heading sits
  on, so opening it lands on the turn the term is in; the dialog shows that turn in full.
- *An honest empty answer.* The sentence names the query, the captures and turns searched, the provider filter when one
  was used, and the 500-capture cap when that is what limited it. A blank query asks for one instead of reporting a
  false negative.
- *The cost is stated and bounded.* The index holds one copy of the turn text and matches with
  `indexOf(term, ignoreCase = true)`, so nothing is lowercased per query: roughly the size of the transcripts
  themselves (300 captures of 40 KB is about 12 MB), built on `Dispatchers.IO` while the dialog says it is reading, and
  dropped when the dialog closes.
- *The surface.* `ui/TranscriptSearchDialog.kt`, plus `ShellAction.TRANSCRIPT_SEARCH` in the LIBRARY group, its icon in
  the exhaustive `shellIcon` when, and the fifth screen-owned surface in `BrowserScreen`. `ShellOverflowTest` walks
  `ShellAction.values()`, so the new action got its row there too; I checked its two regexes against the real call site
  and declaration rather than assuming.

**Decided:** terms are ANDed within one turn, not across the capture. A result opens at one turn, so two terms in two
different turns would open at a place that shows only half of what was asked for.

**Grounding:** the turn model from `Pionxzh/chatgpt-exporter` (MIT, 84952cf5) `src/exporter/markdown.ts:165`,
`src/api.ts:269` and `revivalstack/ai-chat-exporter` (MIT, 24cde81c) `ai-chat-exporter.user.js:677-680`. Neither project
has a search feature - they export and stop - so the search is this round's design and the report says so. No code
copied, so no KDoc adoption block and no NOTICE change; the NOTICE text is in the report if he wants it recorded.

**Named, not fixed:** the 500-capture cap (older captures are not searched, and the sentence says so when it bites),
and a turn body that genuinely ends in a horizontal rule loses it to the writer's own separator.

**Not done:** the three r362 mutation runs that still apply plus mut-5 - no compiler here.

**Verified here, not by the agent's word:** full suite 1164 tests, 0 failures, 0 errors from fresh XML in 136 files
(r366 was 1147 in 135), matching `grep -c "@Test"` = 1164. One mutation: the same-turn rule disabled (`&& false` on the
term check) fails six tests, `everyTermHasToBeInTheSameTurn` among them - the rule that makes a result openable is
pinned by behaviour, not by the comment that explains it.

**The decisions this round made, so they are not revisited:** matching is case-insensitive and allocation-free per turn
(`indexOf` with `ignoreCase`, no second lowercased copy); every term must appear in the SAME turn, because a result
opens at one turn and both terms have to be visible there; results are newest-first, capped at 50 with a sentence that
says it stopped; the index is built when the dialog opens and dropped when it closes, on Dispatchers.IO, so the cost is
about the size of the transcripts themselves and nothing is held between uses; the newest 500 captures are indexed and
the sentence says so when the cap limits a search; an unreadable file is skipped rather than fatal.

**Grounding, and its limit:** the turn model comes from Pionxzh/chatgpt-exporter and revivalstack/ai-chat-exporter
(both MIT, both already in the ledger). Neither project has search - they export and stop - so the search itself is this
round's design, and the report says that instead of implying a reference existed. No code copied, so no NOTICE block.

**What is not proven:** no capture has been searched on a device, and the 500-capture cap has never been reached on real
data. The tests use fixtures written by the real writer, which is the strongest thing available without a device.

## r367 — verified here

**Build:** applied to the r366 tree, `./gradlew testDebugUnitTest` green, `assembleDebug` rc=0. APK md5 `16d68aa38ec0201606f55b256c672254` (r366 was `5bbb5b90`), and `strings` on the dex finds "Search saved chats" in two dex files, so the action is really in the build rather than only in the source.

**Count:** 1164 tests in 136 files on this tree (the agent reported 1163 in 137 from its copy; mine is the one that ran).

**Mutation run:** disabling the same-turn term check (`&& false`) turned six tests red, `everyTermHasToBeInTheSameTurn` among them. The file was restored and `grep -c "&& false"` is 0.

**Still not proven:** nobody has searched a real capture on a device, and the 500-capture cap has never been reached with real data.

## r368 — the owed mutation runs, actually run

**State:** no code change. The tree is byte-identical to the r367 zip (`diff -r` over `app/src` is empty) and the APK md5 is unchanged at `16d68aa38ec0201606f55b256c672254`. So this round is evidence, not a build: say so rather than implying new code.

**Why:** four r362 mutation runs had never been executed, because the harvest agent has no compiler. A test that has never been seen to fail is a claim, not a proof. They run here.

**Ran, each mutation compiled and the assertion scoped to what it claims:**

| mutation | what it does | result |
|---|---|---|
| mut-1a probe | drops the seen-set and the total, caps the probe at 400 texts | `CompletenessProbeTest > theProbeScriptCountsEveryPromptAndSendsOnlyTheFirstSlice` red |
| mut-1b judge | `visibleTotal = visible.size`, ignoring the page's own total | `CompletenessProbeTest > aCaptureMeasuredAgainstTheProbesSliceIsNotCompleteWhenThePageHasMore` red |
| mut-3a sweep clock | `mayStopOnClock` drops the no-progress term | `HydrationBudgetTest > theBaseBudgetStopsTheSweepOnlyWhenNothingHasMoved` red |
| mut-5 poll ceiling | `CapturePoll` gives up after 900 polls | `CapturePollTest > aStatusSourceThatNeverFinishesIsNeverStoppedByAPollCount` red |

Every mutated file was restored and the restore is checked by grepping for the mutation's own marker (all four return 0).

**Obsolete, and why:** mut-2 (the false-top rule) no longer applies. r364 removed the top as an *ending* on his instruction, so `manualTopReached` and its `SETTLE_MS` no longer exist in `ManualCaptureTop.kt`; the patch fails at hunk 1 against the current file. The 1,000 ms case that r362 added for it is now moot. The honest reading is that the mutation is superseded, not that it passed.

**Still owed:** nothing from r362. Next patch round is the persistent incremental transcript index.
## r369 — the transcript index is on disk and incremental

**State:** 1176 tests in 138 files (was 1163 in 137). Patch against the r367 tree, 2 files: 1 main, 1 new test. No
build run here.

**Why:** r367 built the index from scratch on every dialog open - every capture opened, read and parsed, then thrown
away when the dialog closed. Fine at ten captures, wrong at three hundred: it re-read files that had not changed.

**Did:**
- *The index is a file beside the captures* (`.multiai-index.tsv`), written through a temporary file and a rename so a
  crash leaves the temporary file rather than a half-written index.
- *Each capture is keyed by size and modified time*, both `stat` calls that do not open the file. An open re-parses
  only the captures whose key changed, plus new ones; a deleted capture's record goes. The one case the key cannot
  catch - a rewrite that preserves both the byte count and the timestamp - is written down in the `Key` KDoc, the
  report and here, rather than glossed. Hashing every file would catch it and would read every file on every open,
  which is the cost this round removes.
- *Nothing partial is trusted.* No file, an unreadable file, a foreign version, a record that does not parse, a
  missing end marker, or an end count that disagrees with the records: each rebuilds instead of answering.
- *The sentence stays true.* A file that cannot be read is counted and the sentence says "1 file could not be read, so
  it was not searched"; the 500-capture cap keeps its own clause; a rebuilt index changes no sentence, because the
  counts come from what was actually indexed.
- *Nothing outlives the dialog.* The load runs in the dialog's `LaunchedEffect` on `Dispatchers.IO` while the dialog
  says it is reading; no timeout, no scheduled work, nothing after the load returns.

**Decided:** the key is size plus modified time, not a hash, for the reason above; and the index is a line-oriented
text file with an end marker and a record count instead of git's content checksum, because we write it ourselves and a
count catches a truncated write without hashing 12 MB on every open. The record format escaped the tab, the newline,
the carriage return and the backslash; the round-trip test caught two fields I had missed while writing it (the source
URL, and a null extracted time that came back as a sentinel).

**Grounding:** git's index as the reference for a persisted stat-keyed index - `git/git`
`dec13ab65fd1479d0d70a320aeac692fd289dcf2` (GPL-2.0), `Documentation/gitformat-index.adoc:72` (mtime from stat),
`:103` (size from stat), `:31` (version field), `:50` (content checksum). Fetched and read before citing. No code
copied, so no adoption block and no NOTICE change.

**Cost, before and after (estimates, not measurements):** before, every open opened and parsed 300 files; after, every
open does 300 `stat` calls plus one sequential read of the index (~12 MB, one copy of the turn text) and re-parses only
what changed. The index costs about the size of the transcripts on disk. The mechanism the estimate rests on is tested:
an unchanged open reads zero capture files, an open after one new capture reads exactly one.

**Not proven:** a real 300-capture library on a phone (the milliseconds are estimates); that `setReadable(false)`
behaves the same on the build machine (those two tests skip rather than fail if it does not); and an abrupt process
kill mid-write, which the rename and the end marker are designed for but which I have not performed.

## r369 — verified here

**Apply:** `patch -p1` clean, two files, nothing else touched.

**Tests:** 1177 in 137 files, 0 failures on this tree, `TranscriptIndexTest` contributing 13 with 0 skipped. (The agent reported 1176 in 138 from its copy; mine is the run.)

**Build:** `assembleDebug` rc=0 twice - once before the mutation, once after restoring it - and both builds give md5 `65a081e07f4dc2bdb680d99b09f1624f` (r367 was `16d68aa3`). `strings` on `classes3.dex` finds `MULTIAI-INDEX` twice, so the on-disk format is in the APK and not only in the source.

**Mutation:** `hit.key == key` replaced with `false`, so every open re-parses every capture. Four tests went red: `anUnchangedCaptureIsNotReadAgain`, `anUnchangedFileIsNotEvenOpened`, `aNewCaptureIsIndexedAndTheOldOneIsReused`, `everyFieldSurvivesTheIndex`. The file was restored and `grep -c "hit.key == key"` is 1.

**Sandbox note:** the first two attempts died to `Out of memory: Killed process (java)` on a 2 GB box with two daemons alive. What worked: one daemon, `-Xmx700m -XX:MaxMetaspaceSize=380m -XX:+UseSerialGC`, `-Dkotlin.compiler.execution.strategy=in-process` and `--max-workers=1`.

**Still not proven:** a real 300-capture library on a phone, `setReadable(false)` behaviour on his machine (two tests skip), and an abrupt kill mid-write.
## r370 — the index holds locators, and the text stays in the file

**State:** 1183 tests in 139 files (was 1176 in 138). Patch against the r369 tree, 5 files: 2 main, 3 test (1 new). No
build run here.

**Why:** r369's index kept a copy of every turn's body, so one very large capture produced an index as large as the
capture itself and a search held all of it in memory. That is right for 300 small captures and wrong for one 2M-word
conversation, which is his oldest standing complaint.

**Did:**
- *The index stores places, not text.* Per turn: the number, the role, the heading line, and the byte range of the body
  in the file. No turn text anywhere in it. Bytes rather than characters because `turnText` seeks with
  `RandomAccessFile`; a character offset would need the whole file decoded first.
- *Search streams.* Each capture is read once in 8 KB blocks, split into lines by hand (the byte offset of a line is
  what ties it to a turn), and each line is matched only against the turn whose range contains it. Memory per query is
  one line, a flag per term, and the snippet - whatever the size of the conversation.
- *The text is read when it is needed.* A match keeps the matching line as its snippet; opening a result calls
  `turnText`, which seeks to that turn's bytes and reads exactly them.
- *A file that changed or vanished is reported, never guessed.* Vanished: counted unreadable and the sentence says so,
  `turnText` returns null and the dialog says the capture changed. Changed: re-parsed for that search and counted in
  `Result.reRead`. Unreadable at open: counted and carried into every search sentence.
- *The index version went to 2*, so every r369 index is foreign and rebuilt rather than read as if it held locators.
  The rebuild rules are otherwise unchanged (missing, unreadable, wrong header, bad record, no end marker, count
  mismatch).
- *The dialog changed with the cost.* A query now reads files, so typing is debounced 250 ms, the search runs on
  `Dispatchers.IO`, and the dialog says "Searching the saved captures…" while it does - one search per pause, not one
  per keystroke.

**Decided:** the worst case is a query that matches nothing, because every capture must be read to know that; a query
that matches everywhere is cheaper because the scan stops at the result limit. Both are stated as work, not as
milliseconds. A turn with one very long line costs that line in memory; the design bounds turns, not lines.

**Grounding:** `universal-ctags/ctags` `30e86c5b4393067df66924d54f87fbac001ecd93` (GPL-2.0) - the tags file stores a
locator ("A decimal line number", `man/tags.5.rst.in:163`) and the reader opens the file at it (`:176`). Fetched and
read before citing. No code copied, so no adoption block and no NOTICE change.

**Named, not fixed:** the sizes are arithmetic from the record shape (300 captures ~0.5 MB against ~12 MB; one 2M-word
conversation ~120 KB against ~12 MB), not measurements - I cannot build a real library here.

**Not done:** the milliseconds on a phone are unmeasured, and a turn that is one very long line sets the memory
ceiling for that turn.

## r370 — verified here

**Apply:** `patch -p1` clean, five files.

**One fix I made in the patch:** `TranscriptIndexTest.theIndexIsWrittenBesideTheCaptures` still asserted the header `MULTIAI-INDEX\t1` while the round bumped `INDEX_VERSION` to 2 - the pinned-constant failure this log keeps predicting. I changed the assertion to read `TranscriptLibrary.INDEX_VERSION` instead of a literal, so a future bump cannot leave it behind. With that, 1184 tests in 138 files, 0 failures.

**Build:** `assembleDebug` rc=0 twice, md5 `378062aefc1bdbeabdb43679ca5f1b19` both times (r369 was `65a081e0`). `strings` finds `turnText` in `classes3.dex` and `classes7.dex` and `MULTIAI-INDEX` in `classes3.dex`.

**Mutation:** `file.seek(turn.byteStart)` replaced with `file.seek(0L)`, so every turn reads from the start of the file. `TranscriptLocatorTest > turnTextReadsExactlyThatTurnIncludingMultiByteText` went red. Restored, `grep -c "file.seek(turn.byteStart)"` is 1, and the rebuild gives the same md5 as the clean build.

**Memory, because it cost four attempts:** 2 GB box. A full run needs about `-Xmx820m -XX:MaxMetaspaceSize=512m`; at `-Xmx640m` the Kotlin compiler fails with "Not enough memory to run compilation", and two live daemons get one OOM-killed mid-build. Kill every daemon before a run rather than trusting `--stop` (a pending stop also kills the daemon the next launch creates: "stop command received").

**Still not proven:** the sizes are arithmetic, the phone timings are unmeasured, and a turn that is one very long line sets the memory ceiling for that turn.
## r372 — a capture that was cut off must not read as a complete one

**State:** 1190 tests in 140 files (was 1183 in 139). Patch against the r370 tree, 6 files: 4 main (1 new), 1 new
test. No build run here.

**Why:** his oldest complaint is a very large chat that does not save properly. A transcript is written header-first
and the header carries `- **Messages**: N`, so a kill, a full disk or a payload that arrives in pieces leaves a file
whose header claims the whole conversation and whose body stops part way. That file is valid Markdown, it parses, it is
indexed, and since r367 it is searchable and listed like any other capture. The bigger the conversation the longer the
write window, which is why a 2M-word chat is the case most exposed to it - and why it silently poisons the library the
last four rounds built.

**Did:**
- *The check.* `TranscriptLibrary.isIncomplete` is `declaredMessageCount > turns.size`. A header with no count claims
  nothing, so it is not flagged. A search counts the incomplete captures it searched and the sentence says so; the
  result row shows the numbers. An incomplete capture stays searchable - hiding it would lose the turns that did get
  written.
- *The prevention.* `data/export/AtomicFileWrite.kt` writes `<name>.tmp` and renames over the target, so the target is
  either the old file or the whole new one. A leftover `.tmp` is invisible to the library, which lists only `*.md`.
  If the temp cannot be written at all, the caller falls back to the old direct write rather than failing an export
  that used to succeed.
- *Every transcript write site converted:* `TranscriptExporter.exportFile`, `writeTemporaryTranscriptFile`, the merge
  in `BrowserViewModel` and - the one that matters for his case - the manual capture assembly, which writes the whole
  Markdown of a very long scroll capture in one call.

**Decided:** the fix is a check on the artefact rather than a rule per mode. Both modes build the header from the count
they intend to write, so a per-mode fix would have been two copies of one rule; reading the file covers every writer,
present and future. The payload-cap sentence already names the number and the provider, so it was left alone; only the
chat title is missing and that is named rather than quietly "improved".

**Named, not fixed:** the payload-cap sentence does not name the chat's title; a header claiming *fewer* turns than
the file holds is not flagged, because that cannot come from an interrupted write.

**Caught while writing:** my new test file was first named `TranscriptIntegrityTest.kt`, which already exists from
r317, and writing it overwrote that file. The test-file count not moving is what gave it away; the original was
restored byte for byte (md5 compared against the r370 tree) and my tests moved to `InterruptedCaptureTest.kt`. The
patch touches neither the r317 file nor its tests.

**Not proven:** a real SIGKILL mid-write on a device (the rename's atomicity is the filesystem's promise, not mine);
that no future code path writes a transcript in place - I grepped every `writeText` in `data/export` and
`ui/BrowserViewModel.kt` and converted the four transcript writers, and the check is what would catch a fifth.

## r372 — verified here

**Apply:** `patch -p1` clean, six files. The agent's claim that it restored the r317 `TranscriptIntegrityTest.kt` it had overwritten is true: that file's md5 matches the r370 zip byte for byte.

**One fix I made in the patch:** `anInterruptedWriteLeavesTheOldFileExactlyAsItWas` ended with `assertTrue(blocked.delete())`, but `AtomicFileWrite` already deletes the temp path in its catch block, so the directory was gone and the assertion failed for a reason that had nothing to do with the claim. It now asserts `assertFalse(blocked.exists())`, which is the contract the test is actually about ("the temporary path is cleaned up"). With that, 1191 tests in 139 files, 0 failures.

**Build:** `assembleDebug` rc=0, md5 `98915b5b1926ae0dfe4d0a8fd192ad43` (r370 was `378062ae`). `AtomicFileWrite` and `isIncomplete` are both in `classes3.dex` and `classes7.dex`.

**Mutation:** `AtomicFileWrite.write` made to write the target first and the temp second, so the old file is overwritten before anything is atomic. Two tests went red: `anInterruptedWriteLeavesTheOldFileExactlyAsItWas` and `aWriteThatSucceedsReplacesTheFileAndLeavesNoTemporaryBehind`. Restored, `grep -c "temp.writeText(content"` is 1.

**Memory again:** the first attempt died to `Out of memory: Killed process (java)`. What worked was killing every java process first (`pgrep java`, not just the Gradle daemons) and `-Xmx900m -XX:MaxMetaspaceSize=512m`.

**Still not proven:** a real SIGKILL mid-write on a device, and that no fifth code path writes a transcript in place.
## r374 — the endpoint merge keeps a turn once by identity, not by its first 120 characters

**State:** 1196 tests in 141 files (was 1190 in 140). Patch against the r372 tree, 2 files: 1 main, 1 new test. No
build run here.

**Why:** endpoint mode merges pages, and nobody had checked what it does when the pages are not clean. It kept a turn
once by `role` plus the first 120 characters of its first segment. That key is too loose - two different answers that
open with the same block collapse into one and a turn is silently lost - and too tight - a turn cut at a page
boundary whose visible fragment is under 120 characters has a different key from the whole turn, so the capture holds
it twice. The header count cannot catch either: it is built from the merged list, so the file always agrees with
itself. A wrong merge is a silent wrong capture, which is the worst kind.

**Did:**
- *Identity is the whole turn*: role plus every segment's type and text.
- *The boundary cut is handled where it can happen*: only between the last turn kept and the first turn of the next
  page, and only when one text is a prefix of the other; the turn is kept once, in the position it already had, with
  the longer text.
- *A floor on that rule*: the shorter side must be at least 40 characters, so "Yes" followed by "Yes, and here is why"
  stays two turns. A straddle fragment under 40 characters is not merged, and that trade-off is stated.
- *Ordering unchanged*: pages are still joined oldest-first by reversing the reader's newest-first list.

**Decided:** the fix is the identity rule rather than a position rule, because a page carries no position of its own
and inferring order from content would be a guess - the thing this round exists to remove. Out-of-order pages are
therefore **not** fixed and are named in the report.

**Grounding:** `Pionxzh/chatgpt-exporter` (`84952cf5`, MIT) merges paginated nodes by id, never by text -
`src/api.ts:1485` (`new Set(resultNodes.map(n => n.id))`) and `:1499` (`resultNodeIds.has(node.id)`). Our pages carry
no id, so the identity is the whole turn, and a prefix of it counts as one only at the one place a page boundary
provably cuts a turn in half. No code copied, no NOTICE change.

**Named, not fixed:** out-of-order pages (no metadata to detect them); a straddle fragment under 40 characters; a page
that overlaps by more than one turn is handled by identity but the prefix rule only looks at one boundary turn.

**Tests:** 6 new. Two fail against the old merge - I verified that by writing both merges out and running them on the
same fixtures: the shared-prefix case keeps 1 turn instead of 2, and the boundary case keeps 4 instead of 3. The other
four are guards, and the report says which is which rather than implying all six discriminate.

## r374 — verified here

**Apply:** `patch -p1` clean (two hunks at an offset of -5 lines), two files.

**Tests:** 1197 in 140 files, 0 failures.

**Build:** `assembleDebug` rc=0, md5 `1591d7d9efc634dcd94fb66402234478` (r372 was `98915b5b`).

**Mutation:** `turnKey` put back to the old truncated form (`role + first segment take(120)`). `PageMergeIdentityTest > twoTurnsThatBeginTheSameWayAreBothKept` went red - the exact defect the round names. Restored, marker grep is 1.

**What this round does not fix, and the report says so:** out-of-order pages (a page carries no position), a straddle fragment under 40 characters, and an overlap of more than one turn at a page boundary.

**r373, the measurement, run in this same tree before the patch and with the scratch test deleted afterwards** (`diff -r app/src` against the r372 zip was empty, so nothing shipped by it):

- A generated capture of 10,517,628 bytes and 3000 turns. Index file 106,377 bytes - about 1% of the text, which is close to the round's 120 KB estimate.
- `load` cold: 159 ms. `load` warm with the index: 19 ms, `reused=1`.
- `search` for a term that matches nothing: 279 ms (it reads the whole capture). `search` for a term that matches: 380 ms.
- Heap used before and after the load: 72 MB then 60 MB, so the load does not hold the conversation in memory.

These are JVM numbers on this box, not a phone. The ratio between cold and warm is the round's claim measured; the milliseconds on a device are still unmeasured.
## r375: a page the endpoint read could not parse is named in the file

### State

The endpoint read is capped at 24,000,000 characters (`PageDataLayer.kt:206`, enforced at `:1040`), and a read over the
cap is refused whole, not saved short. What was not accounted for is a page: a Gemini read arrives as several frames,
each frame is parsed on its own, and a frame that yielded no turn was dropped without a word while the file was
written as a complete conversation. It now counts its pages and writes the loss into the file.

### Why

The parent asked what endpoint mode does with a conversation bigger than the cap, and required that a truncated file
say so in the file itself. The cap case already refuses and already has a sentence that names the number and the
provider (`CaptureOutcome.kt:68-71`). The loss that no sentence covered was a dropped page, and it is the case a large
chat is most exposed to: the more pages a read has, the likelier one of them is the odd one.

### Did

- `PageDataLayer.PageRead` (`:1207-1215`) counts `requested` and `parsed` pages beside the turns, with `lostPages` and
  `isPartial`. A blank frame is not a page and is not counted.
- `PageDataLayer.readGeminiPages` (`:1217-1242`) is the r360 multi-frame read, counting as it goes; each frame is still
  parsed once. `parseGeminiPayloads` (`:1192-1193`) delegates to it, so the r362 test still covers the same entry point.
- `PageDataLayer.lostPagesNote` (`:1247-1249`) is the sentence, naming the lost count, the total and the provider.
- `parseStatus` (`:1124`, `:1150-1152`) passes `reachedHistoryBoundary` and the note into `buildTranscript`
  (`:1808-1824`, `:1839-1840`), which forwards them to `formatTranscriptMarkdown`, whose boundary-note line has existed
  since r361 (`TranscriptExtractor.kt:5057-5060`). The note is the file's second line, above the header facts.
- `LostPageReportTest.kt` (178 lines, 9 tests) pins the count, the sentence by value, and the file produced by the real
  `parseStatus`, and pins that a clean read writes no note and that a read with no turns still saves nothing.

### Decided

- The cap keeps refusing, and refusal is right: a body cut at 24 M reaches `parseGeminiPayload` as no turn list
  (`:1340-1342`), so it would surface as "no messages" instead of "too large", and the constant's KDoc (`:190-206`)
  gives the phone's memory ceiling as the reason the cap exists. Scroll is the only path that can still produce the
  whole conversation.
- The note counts pages, not turns, because the reader knows how many frames it was given and cannot know how many
  turns a frame it could not parse held.
- A blank frame is not a lost page: it carried nothing, and the reader skipped blanks before this round too.
- Grounded in `claude-chat-exporter` (MIT, `3cc9afc762bfefe38dfcf66724ae5735fb84c6c2`), `incompleteNote`
  (`claude-chat-exporter.js:377-385`) written into the exported document at `:415-421`, and in `chatgpt-exporter` (MIT,
  `84952cf52baef55e8d8d003650331edcfe1fcab2`), `SkippedFile` (`src/utils/conversationFiles.ts:15-20`) reported as
  `Files not saved: {{n}}` (`src/locales/en.json:93-95`). No code copied, so no NOTICE change.

### Not done

- `TranscriptLibrary.isIncomplete` (`TranscriptLibrary.kt:275-276`) cannot see a lost page, because the declared count
  and the parsed turns agree. The file's note is the only signal there.
- `BulkExport.kt:126` flags a partial file only by `HISTORY_BOUNDARY_WARNING`, so a lost-page file is not marked.
- No on-screen sentence for a lost page, and none for the over-cap case when scroll still saves something (the cap is
  in the diagnostic log at `BrowserViewModel.kt:5440-5441`). Both are screen changes, left for the parent to decide.

## r375 — verified here

**Apply:** `patch -p1` clean, five hunks at an offset of -5 lines, two files.

**Tests:** 1206 in 141 files, 0 failures; `LostPageReportTest` 9/9 with 0 skipped.

**Build:** `assembleDebug` rc=0, md5 `1cf633ae487189cd64009b554a37560d` (r374 was `1591d7d9`).

**Mutation:** `PageRead.lostPages` forced to 0, so a lost page can never be reported. Four tests went red: `theSavedFileSaysAPageCouldNotBeRead`, `aFrameThatCarriesNoTurnIsCountedAsAPageLost`, `aFrameInTheWrongShapeIsAlsoAPageLost`, `aReadThatParsesNothingStillSavesNothing`. Restored, marker grep is 1.

**The cap question, answered from the code and not changed:** `parseStatus` refuses a payload over 24,000,000 characters before parsing anything (`PageDataLayer.kt:1040`), so no file cut at the cap is ever written, and the refusal falls through to scroll mode. What this round fixes is the other half: a Gemini read arrives as several frames, a frame that yielded no turns was skipped silently, and the capture was still written as complete. The file now carries a second-line note naming how many pages could not be read.

**Left open by the round, and each is a separate decision:** `TranscriptLibrary.isIncomplete` cannot see a lost page because the declared count and the parsed turns agree, so the note in the file is the only signal; `BulkExport.kt:126` marks a partial file only by `HISTORY_BOUNDARY_WARNING`, so a lost-page file is not marked there; and there is no on-screen sentence for a lost page.

**Still not proven:** the fixture is the shape the readers parse, not bytes recorded from a phone.
## r376: a capture whose own file says pages were lost is partial, in the library and the search sentence

### State

r375 wrote the loss into the file: a capture that lost a page carries `> **Note:** N of M pages of this Gemini
conversation could not be read, so turns may be missing from this file.` as its second line. That was the only surface.
`isIncomplete` could not see it, because a capture that lost a page is internally consistent: its header count equals
the turns it kept. The row and the search sentence now say it, and they say it from the file.

### Why

The person has to open a file to read a line. Everything that lists or searches captures treated such a file as an
ordinary one, which is the same failure r372 fixed for an interrupted write, one layer down: a short capture that reads
as a complete one.

### Did

- `Capture.partialNote` (`TranscriptLibrary.kt:103-112`) is the file's own sentence, or null. It is set only by `parse`
  reading the header (`:578-579`, `:602`), and it is carried in the index record (`:385`, `:401`, `:451`), so a later
  open answers from the index without re-reading the file.
- `isPartial` (`:305`) is the predicate. `shortfall` (`:315-320`) is the one sentence a surface shows: the file's note,
  else the r372 incomplete sentence, else null.
- `lostPagesNoteIn` (`:337-346`) recognises the note: the header-note marker, then the whole sentence
  (`:348-351`), then `1 <= N <= M`. It is only asked inside the header, which is every line before the first
  `### Turn ` heading (`:565-579`), the block the writer owns.
- The result row shows `shortfall` verbatim (`TranscriptSearchDialog.kt:151-159`); the search sentence counts
  `isPartial` over the same records and adds a missing-pages clause in both of its branches (`:687`, `:148`,
  `:181-186`).
- `INDEX_VERSION` is 3 (`:56-61`), so an index that cannot answer is rebuilt rather than read as answering "no note".
- `PartialCaptureTest.kt` (281 lines, 11 tests) pins the count, the sentence, the index round trip, the stale-record
  rebuild, and the three ways the rule could misfire: the chronological-order note in the same header, a turn that
  quotes the sentence, and the r361 boundary notes.

### Decided

- `isIncomplete` keeps its r372 meaning. A lost page breaks no promise in the header, so folding it in would make the
  search sentence claim the header overstates the file, which is false for these captures. `shortfall` is the single
  "this capture is short" sentence; both surfaces come through it.
- Absent means unknown. A pre-r375 file and a complete post-r375 file are identical from the inside, so nothing is
  called complete and a file with no note is silent.
- Only the r375 lost-pages note is recognised. The r361 boundary notes (a scroll capture that stopped at a ceiling or
  ended while loading) describe a different fact and folding them in widens what "partial" means across every scroll
  capture; that needs a decision, and the boundary is pinned by a test so it is visible rather than accidental.
- The index version bump costs one rebuild of at most 500 files on the first open after the update, once.
- Grounding: the note in the file is `claude-chat-exporter` (MIT, `3cc9afc762bfefe38dfcf66724ae5735fb84c6c2`),
  `incompleteNote` (`claude-chat-exporter.js:377-385`, written into the document at `:415-421`); the per-record status
  and count is `chatgpt-exporter` (MIT, `84952cf52baef55e8d8d003650331edcfe1fcab2`),
  `src/utils/conversationFiles.ts:15-20` and `src/locales/en.json:86,93`. No project I have read reads such a marker
  back out of its own saved export, so the read-back rule is ours and the tests are its only evidence. No code copied,
  no NOTICE change.

### Not done

- `BulkExport.kt:126` still marks a file partial only by `HISTORY_BOUNDARY_WARNING`.
- No on-screen sentence at capture time.
- R361's boundary notes are outside the definition of "partial" (see Decided).

## r376 — verified here

**Apply:** `patch -p1` clean, three files.

**Tests:** 1217 in 142 files, 0 failures; `PartialCaptureTest` 11/11, 0 skipped.

**Build:** `assembleDebug` rc=0, md5 `7d0d387180ec23313b9569a09cd27b19` (r375 was `1cf633ae`).

**Mutation:** `lostPagesNoteIn` made to return null for every line, so a file that says pages were lost can never be read as partial. Six tests went red: `aFileThatSaysPagesWereLostIsPartial`, `theRecogniserAcceptsTheWritersSentenceAndNothingElse`, `theIndexCarriesTheNoteWithoutReadingTheFileAgain`, `aSearchThatFindsNothingStillSaysACaptureIsPartial`, `theSearchSentenceAndTheRowsCountTheSamePartialCaptures`, `anIndexThatCannotSayItIsRebuiltRatherThanTrusted`. Restored, marker grep is 0 (the `if (true)` line is gone).

**Decision left as the agent argued it, and I agree:** `isIncomplete` keeps the r372 meaning (the header claims more turns than the file holds) and `shortfall` is the single "this capture is short" sentence, because folding a lost page into `isIncomplete` would make the search sentence state something false about these files. Only the r375 lost-pages note counts as partial; the r361 boundary notes describe a different fact and are pinned as ignored by a test rather than quietly widened.

**Index version 3:** every existing index is rebuilt once on the next open, because an index that cannot say whether a capture is partial must not be read as saying it is complete.

**Still not proven:** the file shape is the real writer's, but no capture written by the app on a phone was read back here.
## r377: the capture screen says it when the saved conversation lost pages

### State

r375 put the lost-pages sentence in the file, r376 put it in the library row and the search sentence. The person who
just pressed save still learned it only by opening one of those. The screen that saved the capture now says it, once, in
the file's own words, and can be dismissed.

### Why

Three surfaces read the same fact and the person's own moment was the one without it. A capture that lost a page is
still a good capture, so the surface is a strip, not a dialog, and it must not outlive the capture it describes.

### Did

- `ExtractedTranscript.partialNote` (`TranscriptExtractor.kt:78-86`) carries the header note the endpoint read wrote,
  set in `buildTranscript` from the same value it hands to `formatTranscriptMarkdown` (`PageDataLayer.kt:1855`).
- `CaptureNotice` (`CaptureNotice.kt:23-38`) is the screen's state: `sentence`, `dismissed`, `visible`, `dismiss()`, and
  `afterSave(transcript)` which returns the file's sentence or null.
- `BrowserViewModel` holds it as `StateFlow<CaptureNotice?>` (`:212-213`), dismisses it (`:216-218`), sets it after the
  transcript row is written at both library save sites (`:3329`, `:7257`), and clears it when a new capture starts
  (`:5923`).
- `BrowserScreen` draws it at the top of the page area while visible, with a Dismiss button (`:621-655`).
- `CaptureNoticeTest.kt` (217 lines, 6 tests) pins the sentence being the file's, no notice on a complete save, no
  lost-page notice from a scroll save whose file is partial for another reason, the dismiss, and the wiring read from
  the two sources.

### Decided

- The strip sits where the capture's progress strip was, because that is the surface the person is already watching; it
  yields to the progress strip so the two never stack.
- Not a snackbar: it is gone in seconds, queues behind the "Saved N turns" line, and cannot be read again. Not a dialog:
  a partial capture is not a failure.
- The sentence is the file's own string, not a second sentence built for the screen, so the two cannot disagree. There
  is no separate count anywhere; the numbers are inside that sentence.
- A scroll capture has no pages and no note, so it cannot raise this notice; and every new capture clears the last
  notice at `obtainTranscript`, so a scroll save after a partial endpoint save leaves nothing stale behind.
- It survives a rotation and a return to the screen because it is view-model state, not an event. It does not survive
  the app being killed, and it can be missed by a person who is not looking at the top of the page: stated, not implied.
- Grounding: telling the person at save time what did not make it is `chatgpt-exporter` (MIT,
  `84952cf52baef55e8d8d003650331edcfe1fcab2`), `SkippedFile` at `src/utils/conversationFiles.ts:15-20` shown with
  `alert(i18n.t('Files Not Saved', ...))` at `src/exporter/markdown.ts:66-67` and the report strings at
  `src/locales/en.json:86,93`; writing it into the file is `claude-chat-exporter` (MIT,
  `3cc9afc762bfefe38dfcf66724ae5735fb84c6c2`), `incompleteNote` at `claude-chat-exporter.js:377-385`. No project I have
  read leaves a persistent dismissible notice on the capture screen, so that surface is ours and its tests are the only
  evidence. No code copied, no NOTICE change.

### Not done

- No Compose test and no device here: the strip's appearance is unverified by anything but the build and the eye.
- `BulkExport.kt:126` marking, the last of the three, still waits.

## r377 — verified here

**Apply:** `patch -p1` clean, six files (one hunk at -5 offset).

**Tests:** 1223 in 143 files, 0 failures; `CaptureNoticeTest` 6/6, 0 skipped.

**Build:** `assembleDebug` rc=0, md5 `3f9ac51b1ef8e7f4d997fc215cd31092` (r376 was `7d0d3871`).

**Mutation:** `CaptureNotice.afterSave` made to return null always. Two tests went red: `aSaveThatLostPagesLeavesTheFilesSentenceOnScreen` and `aDismissedNoticeKeepsItsSentenceAndStopsShowing`. Restored, marker grep is 1.

**What this round cannot prove, and I am not pretending otherwise:** the strip's appearance. There is no Compose test and no device here, so what I verified is that it compiles, that the two tests which read `BrowserViewModel.kt` and `BrowserScreen.kt` from disk find the call shapes they expect, and that the APK builds. Whether the strip sits where it should and reads well is something he will see and I will not.

**The count cannot disagree with the file:** `ExtractedTranscript.partialNote` is the same value `buildTranscript` hands to the header, so the screen and the file show one string. A complete capture draws nothing, and a scroll capture cannot raise it.

**Still open:** `BulkExport.kt:126` marking, the last of the three surfaces.
## r378: the archive says which kind of shortfall each file has, and calls nothing whole

### State

The bulk export marked a partial file only by `HISTORY_BOUNDARY_WARNING`, so a capture whose pages were lost exported
unmarked, and the three facts a saved file can state about itself were flattened into one. Each record in the archive's
manifest now carries a `completeness_kind`, the reason quotes the file's own sentence, and nothing in the archive is
called complete.

### Why

The archive is where a person stops looking at individual files, so it is the one place a flattened verdict does real
damage: "partial" for a lost page, "partial" for a capture that stopped at its ceiling and "complete" for a file that
merely says nothing are three different things to someone opening the zip a year later.

### Did

- `Completeness.Kind` (`BulkExport.kt:54`) with `PAGES`, `STOPPED`, `TURNS`, `NOT_STATED`, and the three "nothing
  usable" reasons. `Completeness` carries it (`:41-65`).
- `BulkExport.assess` (`:131-175`) reads the file once and returns, in order of authority: the lost-pages note, a stop
  note, a header that claims more turns than the body holds, then `unknown` with kind `not_stated`.
- `TranscriptLibrary.HeaderNote` and `headerNotes` (`TranscriptLibrary.kt:331-350`) return the header's note lines and
  whether each sits above the `- **Provider**:` field, which is how a stop note is told from the chronological-order,
  hydration and integrity lines without matching their prose.
- The manifest writes `completeness_kind` (`:242`) and `FORMAT_VERSION` is 2 (`:114`); the README explains all four
  kinds in plain words and says `not_stated` is not complete (`:388-403`).
- `buildArchive` assesses each conversation once (`:198-200`) and counts the verdicts it already has; the snackbar and
  the diagnostic log no longer name a "complete" count (`BrowserViewModel.kt:3543-3558`).
- `BulkExportCompletenessTest.kt` (193 lines, 8 tests) pins each kind with the file's own sentence, the two cases that
  must not be read as a shortfall, the manifest fields, the version and the README.

### Decided

- A file that says nothing is `unknown` with kind `not_stated`, never `complete`. No saved file says it is whole, and a
  pre-r375 file and a whole post-r375 file look the same from the inside. `State.COMPLETE` stays in the enum because the
  document path knows completeness at capture time; the archive never assigns it, and `complete_count` is 0 with the
  KDoc saying why.
- The stop note is recognised by position (above the first metadata field), not by matching any of the six sentences the
  app can write there, so a new sentence cannot silently fall out of the classification.
- The report is the manifest, not a second file: it is the artefact a later reader is already told to open, and a second
  file is the one that goes stale. JSON opens in any editor or `jq`, and the README explains every field.
- The export gets faster, not slower: one verdict per conversation instead of four, and one text walk for it instead of
  up to sixteen `contains` passes.
- Grounding: a per-record status with a reason in an export report is `chatgpt-exporter` (MIT,
  `84952cf52baef55e8d8d003650331edcfe1fcab2`), `src/utils/exportTarget.ts:14` and `:263-268`, reported at
  `src/ui/ExportDialog.tsx:80-96`. No project I have read splits a shortfall into kinds inside an archive manifest, so
  that part is ours. No code copied, no NOTICE change.

### Not done

- No archive built from a real library on a device; the manifest is read back out of the zip in tests only.
- A hydration warning or an integrity line in a header is not one of the three facts and does not make a file partial;
  such a file reports `not_stated` and its reason says no note names lost pages, a stop or a turn count.

## r378 — verified here

**Apply:** `patch -p1` clean, five files.

**Four failures I had to settle before this could pass, all in tests the round did not touch.** They are the "older test measuring a branch a round changed" case, and each one is a decision, not a test bent to pass:

1. `BulkExportSelectionTest` asserted a readable file's row reads `complete`. The round's whole point is that the archive never sees what the capture knew, so that row now reads `unknown`. Both assertions (the state label and the detail line) were updated to the shipped rule.
2. `BulkExportTest` asserted the README says `Format version: 1`. The manifest went to 2, so the assertion follows it.
3. `ConversationDocumentTest` asserted the document's completeness reason contains "scroll ceiling". The old `assess` paraphrased the boundary warning into its own sentence; the new one carries the file's note verbatim, which is the same principle as r375/r376. The assertion now names `TranscriptExtractor.HISTORY_BOUNDARY_WARNING`, so the document and the archive quote the file rather than two different paraphrases.

After those: 1231 tests in 144 files, 0 failures; `BulkExportCompletenessTest` 8/8.

**Build:** `assembleDebug` rc=0, md5 `4b6d698055ef02db6886442f9279dacb` (r377 was `3f9ac51b`).

**Mutation:** the `stopped` rule made to return null, so a capture that hit its ceiling can no longer be told from a file that says nothing. Two tests went red: `aFileThatStoppedAtItsCeilingIsPartialWithItsOwnSentence` and `theManifestNamesTheKindOfEveryShortfall`. Restored, marker grep is 1.

**User-visible consequence, stated because it is a change and not a detail:** the export's list now reads `unknown` for a file whose header says nothing about its completeness, where it used to read `complete`. That is the honest label and it is what "no note means unknown" costs.

**Still not proven:** no archive was built on the phone from a real library.
## r379: a search skips the captures that cannot contain its words

### State

The search streamed every capture because r370's index holds locators, not text: 279 ms for a miss and 380 ms for a
hit on a 10.5 MB capture. An inverted index was considered and measured, and rejected; a per-capture Bloom filter costs
a fifth to a seventh of it and cannot change an answer. The search now skips the captures whose own sketch proves they
cannot contain the query's words.

### Why

The library is where the person looks for a word they remember, and a word they remember is usually a distinctive one.
A sketch lets that search read a few captures instead of all of them, for 1 KB per capture, and it never makes a search
slower or different.

### Did

- `TermSketch` (`TermSketch.kt:1-116`): 8,192 bits, three FNV-1a probes, hex on disk, `wordsOf` as the single tokenizer
  for both the file and the query.
- `Capture.sketch` (`TranscriptLibrary.kt:121`) built in `parse` (`:648`), carried in the index record (`:445`, `:496`),
  `INDEX_VERSION` 4 (`:62`).
- `search` (`:768-775`) skips a capture whose current sketch rejects the query's words and counts it in
  `Result.skipped` (`:163`). A quoted phrase contributes its words to the test, which is a weaker condition than the
  phrase, so the skip stays sound and the unchanged streaming scan still decides every match.
- `BulkExport.assess` parses with `withSketch = false` (`BulkExport.kt:151`), so the archive does not pay for a sketch
  it throws away.
- `TermSketchTest.kt` (7 tests) pins the no-false-negative property, the false-positive bound, determinism, the
  encode/decode round trip, the damaged-input refusal, the all-words rule and the tokenizer.
- `SearchSketchTest.kt` (6 tests) pins that the answer is identical with and without sketches, that a phrase still
  matches, that a query of absent words skips the library, that the index carries the sketch, that a changed file is
  never skipped on a stale sketch, and that a pre-sketch index is rebuilt.

### Decided

- The inverted index is rejected on measurement: 24 to 34 per cent of the conversation text (a dictionary per capture
  plus delta-varint postings), 8 to 10 times the dictionary again if phrases are to be answered from word pairs, and it
  would still need the streaming scan for snippets. The sketch costs 2.4 per cent as bytes, 5 per cent as the hex the
  index carries.
- Measured on real text (3.4 MB of repository docs and this app's sources, 40 KB captures): a median of 897 distinct
  words per capture, a 1.4 per cent false-positive rate at this size, 3 per cent of captures passing a word that
  occurs in one, 80 per cent for one of the 200 commonest words. That last number is the honest worst case and is why
  the sentence above the results is unchanged.
- A capture whose key no longer matches is never skipped on the sketch in the index: that sketch describes text the
  file no longer holds. It is re-read, and the fresh parse builds a fresh sketch.
- `INDEX_VERSION` 4, so every existing index is rebuilt once on the next open and gets its sketches then.
- Grounding: no project I have read uses a sketch or an inverted index for this; the exporters and assistants in
  `repos/` stream or hold the text. The technique is textbook (Bloom, 1970); the sizes here are measured. No code
  copied, no NOTICE change.

### Not done

- No runtime measurement of the new search path. The 279 ms and 380 ms baselines are the parent's JVM numbers, and the
  gain here is estimated from the reduction in bytes read.
- The common-word case still reads the whole library, as it did before. An inverted index would not fix that either
  without reading the turns for their snippets.

## r379 — verified here

**Apply:** `patch -p1` clean, five files.

**Two fixes I made before it could compile or pass:**

1. `TermSketchTest` called `decoded.mayContain(word)` on a nullable local after `assertNotNull(decoded)` - `!!` does not smart-cast the variable. It now uses `requireNotNull(...)` with a message, so a sketch that fails to decode fails with that sentence instead of a null call.
2. `TranscriptIndexTest.everyFieldSurvivesTheIndex` compares a whole `Capture` from a parse against the one decoded from the index, and it failed because `TermSketch` holds a `ByteArray` and had no `equals`, so two sketches with the same bits compared by identity. It now has content `equals`/`hashCode`. That is a real gap the round introduced, not a test to weaken: a value object that cannot compare equal to its own encoding is wrong.

After those: 1244 tests in 146 files, 0 failures; `TermSketchTest` 7/7 and `SearchSketchTest` 6/6.

**Build:** `assembleDebug` rc=0, md5 `70ac85fbb191c09c4747b4bbd7cd93be` (r378 was `4b6d6980`).

**Mutation:** the skip condition forced to `false`, so no capture is ever skipped. Two tests went red: `aQueryOfAbsentWordsReadsNoCaptureAtAll` and `aPhraseQueryStillMatches`. Restored, marker grep is 0.

**What the round decided, which I accept:** no inverted index. Its own measurement over 3.4 MB of real text puts a term index at 24-34% of the conversation text and it still cannot answer a phrase without the same scan, while an 8,192-bit sketch per capture costs about 5% and can only ever cause a capture to be read, never a match to be missed. The streaming scan is unchanged, so the answer to a query is identical; only the number of files read falls.

**Still not proven:** any Kotlin runtime or phone timing for the search. The 279 ms and 380 ms baselines are mine from r373, and the improvement is extrapolated from bytes read, not measured.
## r380: the archive's search reads the index and the files that could match, not the whole library per keystroke

### State

The archive dialog's search (`SavedBriefsArchiveDialog`) read every transcript file on every keystroke, in a single
blocking call that cancelling the effect cannot interrupt: 300 captures of 40 KB meant about 12 MB of reads per
character typed. The search dialog got the index in r369 and the sketch in r379; the archive never did. It now waits for
a pause, reads the library index, and asks each row's sketch whether its file could hold the words.

### Why

Two searches over the same library, one of them on the index and one of them on the files, is the clumsiness a person
with 300 saved conversations hits: the browse surface is where they type to find a chat, and it was the slow one.

### Did

- `TranscriptSearch.filter` takes `mayHold` (`TranscriptSearch.kt:41-58`), asked only after the row's own title and
  preview failed to match, so a title hit is never read and never asked about. The default reads every candidate, which
  is what the search did before.
- `TranscriptSearch.mayHold(sketches, query)` (`:63-71`) builds the candidate test from the index's sketches; a row the
  index has not seen passes, and a query with no words passes everything.
- `TranscriptSearch.sketchesOf(index)` (`:73-74`) is the map it needs, keyed by the path a row names.
- The archive's search effect (`BrowserScreen.kt:1958-1982`) debounces 250 ms, loads the library index inside the same
  pass, and passes the candidate test. The index is read per search rather than cached for the dialog, so a capture
  added or changed since the last search cannot be skipped on an old sketch.
- The transcripts folder is hoisted (`:159`) and passed to the archive (`:940`, `:1917`), because it now reads the same
  folder's index the search dialog reads.
- `TranscriptSearchTest.kt` gained 8 tests and `ArchiveSearchIndexTest.kt` is new with 3, which read the archive's own
  function body for the debounce, the sketch call and the absence of the old three-argument call.

### Decided

- The archive, not the capture side. The capture side's open items are the share host (the user's decision) and the
  Gemini continuation token (needs a diagnostic line from his phone); neither is a 300-capture cost, and the archive's
  search was a measured one.
- The search, not the row list. The same dialog also composes every row at once (`BrowserScreen.kt:2095`), which is the
  next candidate; it lost this round because it has no JVM-testable core, while the search's decision is a pure
  function with real behaviour to pin.
- The index is read per search, not cached per dialog: 600 KB of sketches per search is cheap next to 12 MB of
  transcripts, and caching would let a file edited by another tool be skipped on a sketch that describes the old text.
- Grounding: the archive search follows MoveChat (`LibraryView.tsx:45`, `:122`, `:268`, MIT), which `TranscriptSearch`
  has cited since r342. The candidate test is r379's sketch and no project I have read does that. No code copied, no
  NOTICE change.

### Not done

- No runtime measurement; the 12 MB is arithmetic from the capture size r373 used, and the 3% is r379's measured skip.
- The archive's rows still say nothing about a capture being partial, and the list still composes every row at once.

## r380 — verified here

**Apply:** `patch -p1` clean, four files (one hunk at +5 offset).

**Three fixes I made before it could compile or pass:**

1. `filter` gained `mayHold` *after* `textOf`, so every existing call that passes the text reader as a trailing lambda silently re-bound that lambda to `mayHold` and the test file did not compile. I moved `mayHold` before `textOf` so `textOf` stays last: the trailing lambda means what it always meant, and the archive caller already uses named arguments.
2. `aRowTheSketchRejectsIsNotReadAtAll` queried "bridge", but the shared fixture's row 2 has "bridge" in its *preview*, so the row matched from its own text and the sketch was never asked - the test proved nothing and failed. It now queries "isolates", which is in no row's own text.
3. The same test asserted zero reads while counting reads of every row; it now asserts the two reads the sketch actually permits, which is the claim the test is making.

After those: 1255 tests in 147 files, 0 failures; `TranscriptSearchTest` 16/16 and `ArchiveSearchIndexTest` 3/3.

**Build:** `assembleDebug` rc=0, md5 `22058f43fd108a36037ef8d81fbbefb4` (r379 was `70ac85fb`).

**Mutation:** `mayHold` dropped from the filter condition, so every candidate is read. `aRowTheSketchRejectsIsNotReadAtAll` went red. Restored, marker grep is 1.

**What the round chose and why, which I accept:** the archive's own search read every transcript on every keystroke (about 12 MB per character at 300 captures, in a blocking call that cancel cannot interrupt). It now reads the index once and only the transcripts whose sketch says they could hold the words. The candidate that lost - the archive composing every row at once, 300 row surfaces on the main thread - is named as the next one, and it lost because it has no JVM-testable core, which is a reason about evidence rather than about importance.

**Still not proven:** no Kotlin or phone timing for the new search; the improvement is extrapolated from the 12 MB of reads and r379's measured 3% skip rate.
## r381: the archive composed every row at once; the list is lazy and a row's text is a value

### State

The saved-conversations archive (`SavedBriefsArchiveDialog`) composed every row before the dialog could be read: a
`Column` with `verticalScroll` and `visibleTranscripts.forEach`, so 300 saved conversations meant 300 row surfaces,
300 checkboxes, up to seven buttons each and 300 preview renderings on the main thread. It is a `LazyColumn` with
keyed `items` now, and what a row says is a pure function, built for the rows on screen and for no others.

### Why

This is the person's first second of the screen. The archive is where they go to find a conversation they saved, and it
spent that second building rows they were not looking at. r380 gave the same dialog a search that reads the index; this
is the list the search filters.

### Did

- `ui/ArchiveRow.kt` is new (59 lines): `ArchiveRow(title, meta, previewLine, shortfall)` and
  `of(entity, shortfall, formatTime)` (`:48-57`). The row's heading, its time and turn count, its preview reading and
  its partial sentence are values a JVM test can state, and `formatTime` is last so a trailing lambda cannot re-bind an
  argument.
- The list (`BrowserScreen.kt:2118-2124`): `LazyColumn` with `heightIn(max = 360.dp)` where the scrolling `Column` was,
  `items(visibleTranscripts, key = { it.id })` where the `forEach` was. The shape is aihub's saved-services list
  (`app/src/main/java/com/foss/aihub/ui/screens/ManageAiServicesScreen.kt:291-303`, GPL-3.0 at `521dd10a`; pattern
  followed, no code copied, no NOTICE change).
- The row (`:2136-2144`): `ArchiveRow.of` inside the item, so `PreviewLine.of` runs for a composed row and no other. The
  dialog no longer calls `PreviewLine.of` itself.
- The partial sentence (`:2174-2181`): drawn under the preview in `labelSmall` / `error`. It is
  `TranscriptLibrary.shortfall` (`TranscriptLibrary.kt:330`), the file's own lost-pages note or the r372 turn-count
  case, the same string the library and the capture screen show. The row composes no sentence of its own.
- The sentences arrive from one library index read when the dialog opens (`:1996-2008`), on `Dispatchers.IO`, mapped to
  path -> sentence, so the rows draw from the database while it runs. One lock (`:1965`) covers it and the search's own
  index read (`:1976`, `:1999`), so the two never overlap and the second reuses what the first wrote instead of
  reindexing the same files beside it.
- `ArchiveRowTest.kt` is new (213 lines, 10 tests): 7 on what a row says, 3 reading the archive's own function body for
  the lazy list, the single row construction inside the item, and the library-sourced sentence.

### Decided

- The platform's window, not a hand-rolled one. A `visibleRows(count, rowHeight, viewport, offset)` inside a scrolling
  `Column` is a second virtualiser beside Compose's, and it is where a list loses scroll position, item state and
  fling. Nothing would have called that function.
- The partial sentence belongs in this round, not the next. The row was being rewritten anyway, the sentence is one
  `Text`, and its read is the index the search already loads. Deferring it would have written the row model twice and
  left the one row surface that still said nothing.
- The search still loads its own index per search (r380's decision), under the same lock. A cached sketch can be stale
  and a stale skip is a missing result. The row's sentence can be stale within one dialog session if another tool
  rewrites a capture; that is a wrong label, not a missing answer, and the report says so.
- No NOTICE change: nothing was copied. The row model has no project to adopt it from, and the report says that plainly
  instead of dressing it in a citation.

### Not done

- No build and no device here: that Compose composes only the on-screen rows is documented behaviour, not something
  this round measured, and the `LazyColumn` inside the `AlertDialog` text slot, the dialog's total height and the fit of
  the red sentence under the preview are all unverified without a screen.
- No wall-clock number. The open-time index read (300 `stat` calls and one 600 KB index file) and the two to four rows
  composed at once are arithmetic from r379's measurements and a row about 200 dp tall, not timings.
- The seven buttons per row, which are what make a row about 200 dp and the list long, are still there. The merge
  dialog's candidate list (`:2331-2341`) is still a `Column` with `verticalScroll` and `forEach`, though it lists one
  provider's other captures rather than the library.

## r381 — verified here

**Apply:** `patch -p1` clean, three files (one new main file, one new test file).

**Tests:** 1265 in 148 files, 0 failures; `ArchiveRowTest` 10/10, 0 skipped.

**Build:** `assembleDebug` rc=0, md5 `9b85394f0a8e6aa48e5de2e760fdc4d6` (r380 was `22058f43`). The file imports `verticalScroll` from foundation, which is already on the classpath, so no build file change was needed - and the build proves that rather than assuming it.

**Mutation:** `ArchiveRow.of` made to drop the shortfall, so a partial capture's row says nothing. Two tests went red: `aPartialCapturesRowSaysWhatItsOwnFileSays` and `aHeaderThatClaimsMoreTurnsThanTheFileHoldsSaysSoOnItsRow`. Restored, marker grep is 1.

**The correction it made to my brief, which I accept:** I asked for a pure `visibleRows(count, rowHeight, viewport, offset)` function. That would have been a hand-rolled virtualiser beside Compose's inside a `verticalScroll` Column, which is where a list loses scroll position and fling. The list is now a `LazyColumn` with keyed items and the windowing is the platform's; what became pure is what a row *says*, which is the part that can be tested here. Asking for the other thing would have produced a function nothing calls and a worse list.

**What is not verified, and I told him:** that Compose composes only the on-screen rows is documented behaviour, not measured here; that a `LazyColumn` with `heightIn(max = 360.dp)` sits and scrolls correctly in the dialog's text slot next to the search field and chips, that the dialog still fits above the keyboard, and that the small red sentence reads well are all things only a screen can answer.
## r382: the search's sketch could hide a conversation that held the word you typed

### State

The saved-chat search matches the query as a substring of the body, so `sketch` finds a conversation that says
`sketches`, and `التخط` finds one that says `التخطيطي`. r379's sketch was built from whole words, so it was asked about
a word the file does not hold, answered no, and the capture was never read: the archive and the search dialog reported
"no saved chat matches" for a chat that was there. The sketch now holds the three-character pieces of every word, so a
rejection means no word in the file contains the query at all.

### Why

This is the one answer a skip test must never get wrong. A slow search costs a second; a missing result tells the person
their conversation is gone. Partial words are how people type into a search box, and Arabic words are long enough that
a prefix is usually what gets typed first.

### Did

- `TermSketch.kt` (+74/-30): the build adds every three-character piece of every word (`piecesOf`, `:115`; `of`, `:127`)
  and `mayContain` (`:37`) tests a word's pieces. A word of one or two characters has no pieces, so it passes every
  sketch: a read, never a result. `BITS` 8,192 and `HASHES` 3 are unchanged, so a sketch is still 1,024 bytes per
  capture and the index does not grow.
- The soundness argument is this tree's own code: both sides split on the same `[\p{L}\p{N}]+` (`:106`, `:149`), the body
  match is a substring match (`TranscriptSearch.kt:52`), and a substring of a word has only pieces that word has.
- `TranscriptLibrary.kt` (+11/-7): `INDEX_VERSION` 4 to 5 (`:64`). An index written before this round holds whole-word
  hashes, and read as pieces it would reject words the file holds, so it is rebuilt instead of misread. Three KDoc
  sentences that said the sketch holds words now say what it holds.
- `TranscriptSearch.kt` (+4): the `mayHold` KDoc claimed a false answer means the file cannot contain the query. That was
  the claim r380 wanted and could not make; it is true now.
- `PartialWordSearchTest.kt`, new, 218 lines, 9 tests: the wrong answer through `TranscriptSearch.filter` for a prefix,
  a middle piece and an Arabic prefix; the soundness property over every part of every held word; the short-query pass;
  the skip that still happens for an absent word; the search dialog's own path; and the index version that must be
  rebuilt.
- `TermSketchTest.kt` (+4/-2): the comment that explained the false-positive bound as arithmetic is false for pieces
  and now says what the bound rests on. No assertion changed.

### Decided

- Pieces of words, not whole words, and not an inverted index. Pieces are the smallest thing that makes a substring
  rejection sound; an inverted index costs 24 to 34 per cent of the text (r379's measurement) and still cannot answer a
  phrase without positions.
- The cost, taken deliberately: r379's whole-word sketch passed 1.4 per cent of absent words, so an absent-word query
  read about 3 per cent of the library. Pieces share more with words the file holds, so 13 per cent of 600 absent
  English words pass at 8,192 bits, measured by simulating the same hash and filter on this box over 40 KB of prose. A
  query of absent words now reads about one capture in seven instead of one in thirty. The answer is exact where it was
  wrong, and the index file is the same size.
- `INDEX_VERSION` is bumped rather than the sketch being made self-describing: an old sketch cannot say which rule built
  it, and the version line is the only place that can.
- Left alone: the archive's search matches titles and previews (`TranscriptSearch.kt:22-28`) while the search dialog
  matches only lines inside turns (`TranscriptLibrary.scan`, `:830`), so a query that is a saved chat's title finds it in
  one surface and nothing in the other. What the dialog should show for a hit with no turn to open is the user's
  decision, not this round's.

### Not done

- No build and no test run on this box: the 13 per cent is a Python simulation of the same hash and filter, not a
  measurement of `TermSketch`, and the Kotlin tests pin a bound rather than that number. The existing sketch tests
  (`TermSketchTest`'s seven, `TranscriptSearchTest`'s sketch tests, `SearchSketchTest`'s six) were traced against the new
  mechanism by simulating it, not by running them.
- Nothing device-side shipped, and nothing new was learned about the items that need a device: the share host, the Gemini
  continuation token, the PDF renderer and share sheet on a real page, chathub's IndexedDB walk, and whether the archive
  list scrolls correctly in its dialog.

## r382 — verified here

**Apply:** `patch -p1` clean, five files (three hunks at +13, one at +5).

**Tests:** 1274 in 149 files, 0 failures; `PartialWordSearchTest` 9/9, 0 skipped.

**Build:** `assembleDebug` rc=0, md5 `0741f783125aef97f80bf9c1da4d8c65` (r381 was `9b85394f`).

**Mutation:** `piecesOf` put back to indexing whole words, which is the r379 behaviour. Seven tests went red, including `theSearchFindsACaptureByTheStartOfAWord`, `theSearchFindsACaptureByAPieceFromTheMiddleOfAWord`, `anArabicPartialWordFindsItsCapture` and the soundness property `everyPartOfAWordTheFileHoldsPassesTheSketch`. Restored, marker grep is 1.

**This is the round that mattered most of the last ten, and it was a wrong answer rather than a cost.** r379's sketch indexed whole words while both searches match substrings, so a capture holding "sketches" was rejected for the query "sketch" and the person was told nothing matched. The sketch now holds the three-character pieces of every word, so a rejection means no word contains the query; a one- or two-character word has no pieces and passes every sketch, which costs a read and never a result.

**The price, taken deliberately:** an absent-word query now reads about one capture in seven instead of one in thirty (13% versus 1.4% pass rate, simulated with the same hash and filter over 40 KB of prose). Same 1,024 bytes per sketch, same index size, and `INDEX_VERSION` goes to 5 so an old whole-word index is rebuilt rather than misread.

**A second finding left for him, and I agree it is his decision:** the archive's search matches a row's title and preview, while the search dialog matches only lines inside turns. So a query that is exactly a saved chat's title finds it in the archive and nothing in the dialog, and what the dialog should show for a hit with no turn to open is a product decision rather than a bug fix.

**Still not verified:** no Kotlin or phone measurement of the new pass rate; 13% is a Python simulation of the same hash and filter, and the Kotlin test pins a bound rather than that number.
## r383: the bookkeeping, and the NOTICE text to place

### State

r382 was the last round that changed behaviour. This one changes no behaviour at all: it pays the documentation debt
the last eight rounds left, and it supplies the NOTICE text for the three projects that had no entry. Eight of the
eleven files in the patch are `app/src/main`, and every changed line in them is a comment with the file's line count
unchanged, which is what makes the APK byte-identical to r382's.

### Why

The rounds from r375 to r382 each corrected the sentences they made false in their own patch, so most of the KDoc is
current. What survived was the class of sentence no round owned: the index's own description of what it holds, written
in r370 and true only until r376 and r379 added to the record; the cost paragraph, written in r370 and false since
r379; and six citations that named a file without the path that would let a reader find it.

### Did

- `data/export/TranscriptLibrary.kt`, class KDoc: "What the index holds" now names the file's own lost-pages note
  (r376) and the term sketch (r379) beside the fields it already listed, and "What it costs" no longer says every
  capture is read: a capture whose sketch rejects the query is not read, so 300 captures of 40 KB cost about 1.6 MB per
  query instead of 12 MB, and the index is about 700 KB rather than "roughly half a megabyte".
- `ui/TranscriptSearchDialog.kt`: "a search reads the capture files" became "reads the capture files that could match".
- Six citations that named a file without its path: MoveChat's `LibraryView.tsx` is
  `src/popup/components/LibraryView.tsx` (`data/local/TranscriptSearch.kt`, `data/local/TranscriptSelection.kt`);
  aihub's `AppBar.kt` is `ui/components/AppBar.kt` (`model/ShellOverflow.kt`), `SettingsScreen.kt` twice is
  `ui/screens/SettingsScreen.kt` (`ui/SettingsScreen.kt`, `ui/components/SettingsRows.kt`), and
  `NavigationDrawerContent.kt` is `ui/components/NavigationDrawerContent.kt` (`ui/components/ProviderServiceCard.kt`).
- Two test-file class docs: `SearchSketchTest` said an absent-word query "reads nothing" and `TermSketchTest` said the
  sketch "never rejects a word the file holds"; r382 made both incomplete, and both now say so.
- `DocumentationClaimsTest.kt` is new with 4 tests: the NOTICE's `.kt:line` citations resolve to lines that exist, the
  sketch's KDoc states the size `TermSketch.BITS` builds, the index's KDoc names what the record carries, and the cost
  paragraph no longer claims every capture is read. The last two fail on the r382 tree.
- The NOTICE text for aihub, MoveChat and ai-chat-exporter is in the round report, with the rounds read out of the
  code's own comments and every citation checked on both sides. It is not in the patch, because r333 says the text
  comes to you and you place it.

### Decided

- The rounds in the NOTICE text are the ones the code's comments carry, not the rounds that touched the project:
  aihub r259, r260, r266, r268, r270, r272, r273, r274, r381; MoveChat r276, r342, r346; ai-chat-exporter r279, r342,
  r367. `SelectorVersioning.kt:5` cites both exporters with no round in the file and nothing in `NOTES.md` to settle
  it, so neither entry claims one.
- The comment-only constraint, held deliberately: eight main files, every changed line a comment, every line count
  unchanged. The APK should be byte for byte r382's, and the check that would have caught a slip was run here (zero
  non-comment lines changed, line counts compared per file).
- Left in place and listed in the report: `Completeness.State.COMPLETE` is unreachable in production (only two tests
  build it) so `ConversationOutline`'s COMPLETE sentence can never be shown; `ais.json` is a runtime file, not a
  checked-in one; the sketch's numbers are r382's simulation and the index size is arithmetic, not measurements; and
  the two searches still disagree about what a search is, which is the user's decision.

### Not done

- No behaviour changed, so nothing about the app was re-measured: the APK md5 is the check, and it is yours to run.
- The NOTICE itself is not in the patch and not placed. Until you paste §4 of the report, the tree's NOTICE still says
  the three projects have no entry, while `NoticeEntriesTest` expects the entries to be there.

## r383 — verified here

**Apply:** `patch -p1` clean, eleven files.

**Tests:** 1278 in 150 files, 0 failures; `DocumentationClaimsTest` 4/4.

**The md5 prediction was wrong, and the reason matters.** The round said the APK md5 must equal r382's `0741f783...` because only comments changed. It is `52a5440b42c75a85f872c478916c9283`. I checked the patch mechanically rather than trusting either claim: **zero** added or removed lines in `app/src/main` are anything but comments or blank, across all eight main files. So no behaviour changed and the difference comes from the build output, not the code - line numbers move in the class files when comment lines are added above statements even where the file's total line count is unchanged. The honest statement is: same behaviour, different bytes, and the check that proves it is the patch, not the md5.

**I did not apply its NOTICE text.** Its tree has no entries for aihub, MoveChat or ai-chat-exporter at all and it read that as "your copy is ahead". Mine is the one written at r333: it has the entries, it carries the same `r?` markers, and - the part that matters - it says in words why those markers are there ("a round number invented here would be a claim about our own record that nothing supports"). Its replacement block would have replaced that reasoning with round numbers I have not verified myself, so I left the file as it is. Its round numbers (MoveChat r342/r346, ai-chat-exporter r342/r367) are recorded here in the notes and can be folded in when someone checks them against the ledgers; they are not going into the licence record on one agent's word.

**What this round did fix, and it is real:** `TranscriptLibrary`'s "What the index holds" stopped at the fields and never mentioned the lost-pages note or the sketch, its "What it costs" still claimed a miss reads every capture and 12 MB (false since r379, doubly false since r382), and the index size said half a megabyte when it is about 700 KB. Those are the comments a future reader trusts most.

**Left open, from its section 8, and I agree it is not this round's:** `Completeness.State.COMPLETE` is unreachable in production - `Completeness.complete` is called only from tests - so `ConversationOutline`'s "and the transcript is complete" can never be shown. Removing the branch or the state is an API change and two tests use it as a fixture.


## r384 — the fallback says why it fell back, and the endpoint half gets its second try

**State:** patch against the r383 tree. 8 files: 5 main (1 new), 2 new test files, and this entry. **No build was run
here and none is claimed** - there is no JDK or Android SDK in this environment. The build column is the reviewer's
to fill.

**Why:** his message: "طريقة ال endpoint في سحب الشات ما عادتش بتشتغل بقت بتحولني علي طريقة السكرول مباشرة خاصة في
جيميناي" - the endpoint method for pulling a chat no longer works, it now drops him into the scroll method, Gemini
most of all. Reading the route rather than guessing at it: this is **not a crash and not a broken gate**. It is r315's
decision, seen from his side.

`BrowserViewModel.obtainTranscript` is the one place a capture's route is chosen. In `ENDPOINT_ONLY` it calls
`extractTranscriptWithHydration` (the page's data layer, then the provider's session API) and, when that returns null,
**continues as a scroll capture** - `BrowserViewModel.kt:5996-6042`, decided by `CaptureRoute.plan`
(`scraper/CaptureRoute.kt:36-53`). Before r315 the same situation *refused* and said so; r315 made it fall back
instead, so a provider whose endpoint read does not answer now changes route under the person's finger. Gemini is
where he sees it most because Gemini's endpoint half is one read and nothing else: the data layer's batchexecute RPC
(`scraper/PageDataLayer.kt:323-396`), after which `TranscriptExtractor.buildSessionApiFetchScript` **declines** Gemini
outright (`scraper/TranscriptExtractor.kt:1752`, returning `supported:false` at its own `tier:2` returns). ChatGPT and
Claude keep a session-API tier behind their data layer; Gemini has one shot.

So the fallback is right and stays. Three things were wrong with it, and all three are why his report could not be
answered from the app:

1. **It was silent.** The reason went to `DiagnosticRecorder.log("CAPTURE_FALLBACK", ...)`, and `DiagnosticRecorder`
   drops every line unless the person has started recording (`DiagnosticRecorder.kt:76-78`), which is off by default.
   The app knew the reason (`endpointStatus`) and wrote it nowhere.
2. **The skip exits recorded nothing.** `readPageDataLayer` has four early returns - no data layer, no conversation id,
   no `at` token, no usable token - and none of them set `endpointStatus`. The later sentence therefore said
   `no_status`, which reads as "the page did not answer the read at all". That is the opposite of a skip: the page
   answered and this build declined to start.
3. **The retry was never implemented.** `DataLayerBudget`'s header has promised since r364 that "a read that fails is
   retried once". The loop at `BrowserViewModel.kt:5455` never incremented `attempt` and left after the first poll
   whatever the page had said, so a read the page reported as failed - an HTTP 400 from a rotated `at` token is the
   common Gemini one - ended the endpoint attempt on its first answer.

**Did:**

- *The fallback speaks.* `CaptureOutcome.fallbackMessage` turns the status into a sentence, and `obtainTranscript` puts
  it in `_captureNotice`, the dismissible strip the capture screen already draws (`BrowserScreen.kt:630`). It renders
  exactly when it is needed: the strip draws while no progress message is set, and the fallback clears
  `compressionStatusMessage` immediately before the scroll capture starts.
- *The ledger, which is what he can send.* New `scraper/CaptureRouteLedger.kt`: one line per capture press in
  `files/diagnostics/capture-routes.log`, written whether or not diagnostic recording is on, newest 200 kept. It
  records the mode the app was actually in (`CaptureRoute.modeName`, new - `Plan.captureMode` describes the *route* and
  would have made a successful endpoint read claim a fallback), the endpoint answer, the message count, and the
  decision. `DiagnosticRecorder.saveToDownloads` appends it to the file Settings already writes to Downloads
  (`DiagnosticRecorder.kt:244`), so sending it needs no new screen.
- *Skips are reasons.* `PageDataLayer.describeSkip` writes `skipped:<reason>`; all four early returns set
  `endpointStatus`; `CaptureOutcome.reasonForStatus` and `fallbackMessage` both have a branch for it.
- *The retry exists.* `DataLayerBudget.retryAfterFailure(status)` is `status.startsWith("error:")` - the page's own
  failure - and the loop increments `attempt` and re-issues the read. Restarting re-reads the page's own `at` token,
  which is the point: the common Gemini failure is a token that expired between the page loading and the press.
- *A Gemini payload that changed shape names the step.* `PageDataLayer.describeStatusFor` appends
  `shape=<step>` to `empty_payload` for Gemini, from `describeGeminiShape` (`root_not_array`, `turns_not_array`,
  `no_turns`, `no_readable_turns`, or `ok:<n>`). A read that answers and parses to nothing is the one failure that
  cannot be told from outside, and it used to reach him as "the endpoint read answered, and it held no messages".

**Decided:** the fallback stays a fallback and the mode stays decisive - `CaptureRoute` is untouched in its decisions,
and `MANUAL_SCROLL` still never touches the endpoint tiers. What changed is that a fallback is now an *event with a
reason* rather than a route change that happens quietly. The alternative - making `ENDPOINT_ONLY` refuse again - was
rejected: he asked for the scroll method to stay available, and a refusal on a provider with no read would leave him
with nothing. The other alternative, silently retrying forever, is what r364 explicitly removed; the retry here fires
on an answer the page produced, not on a wait.

**Not done, deliberately:**

- *Gemini's request shape is unchanged.* The batchexecute query still sends `rpcids`, `source-path`, `_reqid`, `rt=c`
  and `hl`, and does not send the page's own `bl` (build label) or `f.sid`. Both are candidates for why a read that
  used to answer now fails, and I did not add them: I cannot verify a request shape from here, and a wrong extra
  parameter on a working request would turn "sometimes falls back" into "always 400". This is the next thing to try,
  and one line of his ledger - `endpoint=error:http_400 (http 400)` versus `endpoint=skipped:no_at_token` - is what
  tells us which it is.
- *The continuation token.* A Gemini read still returns one page (200 messages, `GEMINI_PAGE_MESSAGES`), and a capture
  that stops exactly there still says so. Unchanged from r360/r364, which named it as owed a recorded line from his
  phone.
- *No new UI.* The notice strip and the existing diagnostic download are the surfaces; there is no ledger screen, and
  nothing calls `CaptureRouteLedger.clear` yet.

**Verification, stated as what it is:** nothing here was compiled. What was done instead: every edited region was
re-read after the edit, the two new test files assert only pure functions (`CaptureRouteLedger.line`,
`CaptureOutcome.fallbackMessage`, `CaptureOutcome.reasonForStatus`, `DataLayerBudget.retryAfterFailure`,
`PageDataLayer.describeSkip/describeStatusFor/describeGeminiShape`, `CaptureRoute.modeName`), and no signature that
already had a caller was changed. The tests are unrun. If the build disagrees, the build is right.


## r385 — the read that started and never finished, and the status nobody could parse

**State:** patch against the r384 tree. 9 files: 3 main (1 new: `scraper/CaptureStall.kt`), 4 test files updated
(`CapturePollTest`, `NoCaptureClockTest`, `CaptureRouteLedgerTest`, `CaptureFallbackReasonTest`), and this entry.
**No build was run here and none is claimed** - no JDK or SDK in this environment.

**Why:** his diagnostic file, 25 December, 19:02. Three lines, then nothing:

```
19:02:37.095 [FUNCTION_ENTRY] extractTranscriptWithHydration(tabId=gemini-1, providerId=gemini, ...)
19:02:37.096 [DATA_LAYER_START] gemini via gemini batchexecute hNvQHb
```

No completion, no `DATA_LAYER_EMPTY`, no `CAPTURE_FALLBACK`, and no `CAPTURE ROUTES` line for 19:02 at all (the two
route lines in the file are 18:44 and 18:45, both `mode=manual_scroll endpoint=not_attempted`, which is the mode
record working as designed). The endpoint attempt started and never reached a decision. That is a third failure mode
neither of the last two rounds considered.

**The cause, traced rather than guessed, and it is two rules that are each right and together fatal.**

1. **`CaptureOutcome.isFinished` could not parse the status a WebView actually returns.** `WebView.evaluateJavascript`
   answers with a JSON-**encoded string**: a script whose last expression is `JSON.stringify({...})` comes back as
   `"{\"done\":false,...}"`, quotes and escapes included. Every other reader in this feature unwraps that first -
   `PageDataLayer.unwrapJsString` for the status and the payload, `parseEvalJsonObject` in the ViewModel for the start
   answers. `isFinished` parsed the raw value with `JSONObject(text)`, which threw on every real answer, so `done` was
   never read as true and the poll could never finish. It was introduced in r358 and its tests fed it bare JSON, which
   is why nothing caught it.
2. **r364 then removed the only thing that had been ending the poll.** `CapturePoll.untilFinished` returns on `done`
   or on the person's cancel and on nothing else, and `evaluateJavascriptAsync` gives up after five seconds and
   answers null, which r358's rule says is not an ending. With the deadline gone, a read that could not see `done`
   polled forever, silently, with the UI on "Preparing the transcript..." and no line anywhere.

The two reports fit this exactly, which is why I am confident in it: while a deadline existed (r344-r363) the same
read ended on the deadline and fell back to scrolling - his 23 December sentence was "it loads about ten seconds and
then switches me to the scroll method" - and when r364 removed the deadline the same bug became a hang.

**Did:**

- *The parse.* `CaptureOutcome.statusObject` unwraps a quoted answer and parses a bare one, so both forms work;
  `isFinished` is now `statusObject(...)?.optBoolean("done")`. This is the fix; everything else here is so that the
  next failure of this kind is visible instead of silent.
- *The stall rule.* New `scraper/CaptureStall.kt`. The rule is **not** a budget on the read and not a total clock:
  while the page reports a request of its own in flight (`inFlight`), the read is progressing and nothing ends it,
  however long it runs. What ends is silence - the page answering nothing at all for `SILENT_MS = 20_000` (four
  five-second evaluates), or answering "not done, nothing in flight" for `IDLE_MS = 20_000`. `waitOf` classifies what
  a status says into `IN_FLIGHT` / `IDLE` / `SILENT`, and `CaptureStall.evaluate` decides. Twenty seconds is long
  enough that a busy main thread is not mistaken for a dead one.
- *The poll says how it ended.* `CapturePoll.untilFinished` now takes `waitOf` and an injected `now` (so the silence
  rule is driven by a test with no sleeping) and returns `Result(lastStatus, stop, waitedMs)`, where `stop` is
  `FINISHED`, `CANCELLED`, `STALLED_SILENT` or `STALLED_IDLE`.
- *A stall is retried once, then named.* `readPageDataLayer` treats a stall like a page-reported failure for the
  retry it already had: the read is re-issued, which re-reads the page's own token and clears a wedged script. After
  the last attempt the read is over, `endpointStatus` becomes `stalled_silent:<ms>` or `stalled_idle:<ms>`, and the
  fallback carries it: the strip says the page stopped answering after N seconds and the scroll capture continues.
- *The ledger records the end of an attempt, not only the decision.* `CaptureRouteLedger.Attempt` gained `phase`,
  `waitedMs` and `waitingOn`, and `obtainTranscript` writes a `phase=start endpoint=pending` line **before** the read.
  A start with no end under it is now the record of an attempt that never decided - the exact case the file could not
  describe. `CaptureOutcome.waitingOn` maps a status to `page_status`, `data_layer_start` or `page_answer`.

**Decided:** the fallback stays a fallback, `CaptureRoute`'s decisions are untouched, and `MANUAL_SCROLL` still never
touches the endpoint tiers. On the r364 instruction - no clock ends a capture - this round does not put a clock back on
the read. It puts a bound on silence, which is a fact the page produces, and the test that proves a progressing read is
never cut is `theWindowIsMeasuredFromTheLastSignOfProgressNotFromTheStart` (nine minutes of an open request, then
silence, and it still ends four polls after the quiet starts). `NoCaptureClockTest`'s poll case now says
`inFlight:true` for the same reason: a read that is progressing is what "no ceiling may stop this" is true of.

**Not done, deliberately:**

- *The Gemini request shape is still unchanged.* No `bl` (build label) and no `f.sid` on the batchexecute query. If the
  r385 build still fails, the ledger line now distinguishes the three cases without another round of guessing:
  `endpoint=stalled_silent:...` means the page's JS is not running for that tab, `endpoint=stalled_idle:...` means the
  script is wedged, `endpoint=error:http_400 (http 400)` means the request was refused and the shape is the suspect.
- *The continuation token.* A Gemini read still returns one page (200 messages).
- *The JS-side reason a fetch can hang* is still not distinguishable inside the page. The app can only see the three
  states `waitOf` names, and saying which is honest.
- *No ledger screen, and nothing calls `CaptureRouteLedger.clear`.*

**Verification, stated as what it is:** nothing here was compiled or run. What was done instead: the decisive unit test
is `theStatusAWebViewActuallyReturnsIsUnderstood` in `CapturePollTest`, which feeds `isFinished` the quoted string a
WebView really returns; the poll, the stall rule and the ledger line are all pure and driven in tests; every edited
region was re-read after the edit and the patch re-applies to the tree it was cut against. If the build disagrees, the
build is right.


## r386 — Gemini's older history, page by page, and a payload ceiling that is a guard again

**State:** patch against the r385 tree. 6 files: 2 main (1 new: `scraper/GeminiPageSpool.kt`), 2 test files (1 new:
`GeminiContinuationTest`, and `CaptureOutcomeStatusTest`'s cap assertion moved with the constant), and this entry.
**No build was run here and none is claimed.**

**Why:** r385 made the read finish, and the app then said the true thing about his chat - "Read 200 messages from
Gemini #1, which is one full page of its history... this build cannot ask this provider for the next page". His
conversation spans more than seven months. This round asks for the next page.

**Where the next page is.** The `hNvQHb` response body is a JSON array: `[0]` is the turn list (newest first, which
`parseGeminiPayload` already walks backwards) and **`[1]` is the continuation cursor**, a string; absent or empty
means there is no older history. Two independent implementations of this RPC read it there - Gemini Conversation
Exporter (userscript 588720, `parseHistoryPage`) and Export All Chats (userscript 588990, `detailNextPageToken`) - and
both send it back in **slot 2** of the same `f.req` argument this app already sends, which is why the first page's
request is unchanged: `[cid, 1000, null, 1, [1], [4], null, 1]` becomes `[cid, 1000, <cursor>, 1, [1], [4], null, 1]`.

**Did:**

- *The reader and the request.* `PageDataLayer.geminiCursor(payload)` reads index 1 and accepts nothing but a
  non-blank string - a number or an object there is not a cursor, and coercing one would build a request from a value
  the server never gave. `buildReadScript` gained a `geminiCursor` parameter that fills slot 2.
- *The run.* `BrowserViewModel.continueGeminiHistory` reads pages until one of five endings: the provider's own
  missing cursor (`end`), a cursor that came back unchanged (`repeated_cursor`), a page with a cursor and no turns
  (`empty_page`), the character budget (`char_cap`), the page guard (`page_cap`), or the person's cancel
  (`cancelled`). Each page is paced 400 ms apart, and each one writes its own ledger line: `endpoint=page:N`.
  `readGeminiPage` reuses the same page script and the same r385 poll, so the stall rule covers every page.
- *The file, and what it says when it is short.* His condition at 254683420: if the chat is not saved in full, there
  must be a clear statement of what was saved. The run always ends with a transcript of everything read, and
  `PageDataLayer.buildGeminiTranscript` merges the pages; when the run did not end on the provider's own cursor,
  `geminiStopNote` writes one sentence into the file's **header**, above the metadata and the transcript: that this is
  a partial capture, how many pages and messages are in it, which end is missing (the older one - the read walks
  newest-first), and why it stopped in words (`geminiStopReason` turns the ledger's token into the sentence, from the
  same input, so the two cannot disagree). The strip on screen shows the same sentence, because it is the same
  `partialNote` r377 already renders - one mechanism, not a second one. `GEMINI_STOP_END` is the only ending with no
  note, and it is the only one that is proof rather than a limit: the provider's response carried no cursor, so it has
  no older history to give.
- *The sentence that became untrue.* r360 made a 200-message read say "this build cannot ask this provider for the
  next page, so use scroll mode". r386 can ask, and a 200-message read with no cursor is now a conversation that fits
  in one page, so that sentence is no longer shown; the count is still logged as `DATA_LAYER_PAGE_BOUNDARY`.
  `CaptureOutcome.onePageMessage` and `PageDataLayer.looksLikeOnePage` stay (tests pin them) but the app no longer says
  it.
- *The spool.* `GeminiPageSpool` appends each page's payload to `files/transcripts/gemini-pages-<ts>.jsonl` as it
  arrives, and the spool is deleted at every ending this code reaches. A process death mid-run leaves the pages on
  disk instead of in a heap that is gone. **Nothing assembles a leftover spool yet** - that file is evidence, not a
  capture the library will list, and it is named here rather than implied.
- *The numbers.* `GEMINI_MAX_PAGES = 1_000`: 100,000 turns, two orders of magnitude past a seven-month chat, so
  `page_cap` is a runaway guard against a cursor that never ends rather than a size limit. `GEMINI_MAX_TOTAL_CHARS =
  31_000_000`, one million under the payload ceiling with the headroom for JSON wrapping. `MAX_PAYLOAD_CHARS` itself
  went from 24,000,000 to **32,000,000**.

**Decided, and this is the part to keep straight:** raising `MAX_PAYLOAD_CHARS` is safe *because of paging*, not
because the guard was cosmetic. The ceiling protects against one enormous payload held in memory at once. Before this
round a Gemini conversation arrived as a single body, so the ceiling was a size limit on the conversation; now each
page is fetched, parsed and spooled on its own, so the peak is one page and raising the ceiling does not raise that
peak. For the providers that still deliver a whole conversation in one payload - ChatGPT, Claude, DeepSeek,
Perplexity, Kimi, Qwen, HuggingChat, ChatHub - it *does* raise their peak by the same third, and the comment on the
constant says so. It stops at 32 M and does not double: the peak for an un-paged payload is about three copies of the
text at two bytes a character, so 32 M is on the order of 190 MB and 48 M would be past the heap a mid-range phone
gives an app, turning a refusal into an out-of-memory kill. A payload over the ceiling is still refused whole; a
truncated JSON is not a transcript.

**Not done, deliberately:**

- *The request's other slots.* Slot 4 stays `[1]` (the reference implementations send `[0]`) and the query still omits
  `bl` and `f.sid`. Those are the unproven changes, and mixing them into a round that must not regress a working
  first page is how a working capture breaks. If Google refuses the cursor request from this exact `f.req`, page 2
  fails, page 1 is still saved, the ledger records the http status and the strip says so.
- *A spool recovery path*, above.
- *`onePageMessage` is now unused by production code*, deliberately and temporarily: its sentence is false since this
  round. Removing it means moving two tests, which is a cleaner round than this one.

**Verification, stated as what it is:** nothing here was compiled or run. What was done instead: the cursor's
position, the request it produces, the numbers, the endings and the file's note are all pure functions driven by
`GeminiContinuationTest`; every edited region was re-read after the edit; the patch re-applies to the r385 tree.
If the build disagrees, the build is right.


## r387 — the cursor was there all along: r386 read the wrong level, and a full page no longer claims completeness

**State:** patch against the r386 tree. 3 files (2 main, 1 test) plus this entry. **No build was run here and none is
claimed.**

**Why:** he captured his seven-month conversation on r386 and the file holds exactly 200 messages with **no partial
note** - which, by r386's own rule, means the code believed the provider had said there was no older history. It had
not said that. r386 was reading the cursor at the wrong level.

**The cause, and it is ours, not Google's.** The page script hands over `JSON.stringify(collected)`, where `collected`
is the list of `wrb.fr` frame bodies (`PageDataLayer.kt`, the gemini branch: `collected.push(frame[2])` then
`finishOk('gemini_batchexecute_hNvQHb', JSON.stringify(collected), 200)`). So a response with **one** frame arrives as
`["[turns,cursor]"]` - an array whose first element is a *string* - and that is the ordinary case. `readGeminiPages`
has known this since r360 and branches on exactly it (`pages.opt(0) is String`). r386's `geminiCursor` did not: it
parsed the outer array and read index 1, which for a one-frame response does not exist, so it returned null every
time and every capture concluded "no cursor, therefore complete". The cursor was never missing; the reader was looking
one level too high.

**Did:**

- *The reader, for both shapes.* `geminiCursor` now walks the collected form - each page body's index 1, deepest
  non-blank wins, because frames arrive newest first - and still reads index 1 of a bare page body. Anything that is
  not a non-blank string is still not a cursor.
- *Completeness is not concluded from an absence.* New `geminiEnding(messageCount, hasCursor)`: a cursor is
  `CONTINUE`; no cursor on a page that is **not** full is `COMPLETE` (the provider had room for more and gave
  nothing); no cursor on a **full** page is `UNVERIFIED`, because truncation and completeness are indistinguishable
  there. His capture - exactly 200 messages, no cursor - is that third case, and its file now says so in words:
  "This capture may be incomplete... the app does not claim it is complete." It is deliberately not called a plain
  partial capture either, because nothing proved it was truncated.
- *One line that answers where the cursor is.* `geminiPayloadShape` records the body's shape (pages, turns, what sits
  at index 1) and the page script now records `frameSig` - the first matching frame's length and the **types** of its
  slots 3 to 7 - into the status. Both reach the ledger with the unverified ending: `stop:unverified_end,pages=1,
  turns=100,idx1=absent;frame=len=6,3:null,4:array,5:string`. Types, never content, so the line can be sent as it is.
  If index 1 is absent and some other slot holds a string or an array, the next round moves the reader there; if the
  frame carries nothing, the limit is the provider's and he hears that from the answer rather than from another guess.

**Decided:** a capture may only call itself complete on evidence - either a cursor followed to the end, or a final
page that was not full. Every other ending writes a note into the file's header and shows the same sentence on the
capture strip, through the one mechanism r372/r376/r377 already use. This is the same rule as r385's: an absence the
code has not verified is not an answer.

**Not done, deliberately:** the request shape is still untouched (slot 4 `[1]`, no `bl`, no `f.sid`), a leftover
`GeminiPageSpool` is still not assembled by anything, and if the shape line says the cursor sits in a slot this build
does not read, moving the reader is the next round rather than a guess inside this one.

**Verification, stated as what it is:** nothing here was compiled or run. The cursor's two shapes, the ending rule,
the note's wording and the shape line are all pure and driven by `GeminiContinuationTest`, including the exact
one-frame shape his capture produced. If the build disagrees, the build is right.


## r388 — the budget was measuring packaging, not the conversation

**State:** patch against the r387 tree. 3 files (2 main, 1 test) plus this entry. **No build was run here and none is
claimed.**

**Why:** paging works - his r387 capture fetched 7 pages and 1,394 messages - and then stopped on the character
budget with about a fifth of the conversation read. The budget was `GEMINI_MAX_TOTAL_CHARS`, counting **raw payload**
characters, and a raw Gemini payload is roughly twenty times the text it carries: JSON scaffolding, per-turn metadata,
candidate arrays, and every part of the frame the reader never keeps. So a number that looked like a size limit was
measuring packaging, and it stopped a conversation that had barely started.

**Did:**

- *The measure.* `PageDataLayer.transcriptChars(messages)` sums the characters of every parsed turn's segments - the
  text that actually ends up in the file. The budget counts that, and nothing else: `GEMINI_MAX_TRANSCRIPT_CHARS =
  32_000_000`, replacing `GEMINI_MAX_TOTAL_CHARS`. The per-page raw-payload guard `MAX_PAYLOAD_CHARS = 32,000,000`
  stays exactly where it was, because that one is a memory guard on one page and it was written for the right thing.
- *One measure everywhere.* The stop reason, the file's header sentence, the closing ledger line (`stop:<reason>,
  chars=<n>`) and the diagnostic line all speak in transcript characters, so the log, the file and the budget can no
  longer describe three different quantities - which is exactly how r386 misled the next reader.
- *The number, and why it fits.* His 1,394 messages stopped at 31,000,000 payload characters, which puts the text at
  roughly 1,100 characters a message; a seven-month conversation of about 7,000 messages is therefore on the order of
  8,000,000 characters of text. 32,000,000 is about four times that, so his conversation fits with room. It also
  stops where the assembled transcript plus its markdown - about two copies, so ~128 MB at the cap - would start to
  be the reason the app dies.

**Decided:** the budget measures what is kept, because that is the quantity a person can reason about ("the file is
12 million characters") and the quantity that governs memory. The raw payload ceiling stays a per-page guard, and
paging is what keeps the raw peak at one page: each page is fetched, parsed and spooled, and the payload string is
dropped before the next request. **The memory peak of a 7-page run is still one page's payload plus the accumulated
parsed text** - the first half is bounded by `MAX_PAYLOAD_CHARS`, the second is exactly what this budget now counts.

**Not done:** the assembled transcript is still built as one string at the end, so the cap's peak is about two copies
of the text; streaming the assembly is the change that would let the number go higher safely, and it is a bigger
round than this one. The header sentence, the unverified-completeness rule, the page guard, the request shape and the
per-page spool are all unchanged.

**Verification, stated as what it is:** nothing here was compiled or run. `transcriptChars`, the measure, the reason
text and the closing ledger field are driven by `GeminiContinuationTest`; every edited region was re-read; the patch
re-applies to the r387 tree. If the build disagrees, the build is right.

## r389 — the budget is safe because the writing streams, not because the number is small

**State:** patch against the r388 tree (including the test fix you made to the char-cap assertion). 4 files (2 main,
1 new main, 1 new test) plus this entry. **No build was run here and none is claimed.**

**Why:** he said yes to the accounting fix and asked for the limit to go to 100,000,000. On its own that number kills
the app: r388 still kept every parsed turn in a list and joined the whole conversation into one Markdown string at the
end, so 100,000,000 characters is 200 MB of UTF-16 before the join and twice that during it. The number was never the
thing that made a long capture possible; the writing was.

**Did:**

- *The stream.* `GeminiTranscriptStream` writes each accepted turn to the file as it arrives. It opens with a header
  that says the capture is in progress, writes turn bodies as the pages land, and at close walks the pages backwards
  into a temporary file behind the final header and renames it over the target. The peak is one page plus one turn
  whose position the next page decides - not the conversation.
- *The order.* Pages arrive newest first and the file reads oldest first, so each written block records the page it
  belongs to and the closing walk emits them in reverse page order, assigning `### Turn N` during that walk, because
  the third turn of the file is not known until the pages are in their place.
- *The merge.* The same rules as `mergePages` - a duplicate is dropped, a first turn that continues the previous
  page's last turn replaces it when it is longer - with one difference stated in the class: the dedupe set holds a
  64-bit hash of each accepted turn instead of its full text, which is what keeps memory flat.
- *The single page.* A run of one page never opens the stream: the first page is held until a second arrives, so the
  one-page path that already worked keeps its old shape byte for byte. A stream that cannot be created for any reason
  falls back to the r388 in-memory build: a full disk should cost the memory saving, not the capture.
- *The header, at close.* It is written last, from the counts the file actually holds, through the same
  `geminiStopNote` / `formatTranscriptHeader` machinery as every other partial capture - so pages, messages, which end
  is missing and why are all in the file, and a run that stopped early says so in its own first lines.
- *A run that dies partway.* The file exists from the first page under a header that says the capture is still
  running, that the turns are in read order, and that a file still carrying that text never finished. That file is
  readable, it holds every turn that arrived, and it claims nothing it did not verify.
- *The budget.* `GEMINI_MAX_TRANSCRIPT_CHARS = 100_000_000`, in transcript characters, unchanged in meaning from
  r388; `MAX_PAYLOAD_CHARS` stays 32,000,000 as the per-page guard.
- *Two consumers that needed the text.* The second-opinion and share paths read the file back when a transcript's
  turns live there, bounded at 24 MB, and say so in the log when they refuse a larger one. The conversation document
  beside the transcript is skipped for a streamed capture, because it would be an empty shell built from an empty
  message list; the transcript file is the artifact for those runs, and the log says which one happened.

**Decided:** the peak is one page's payload (bounded by `MAX_PAYLOAD_CHARS`) plus one page's parsed turns plus one
undecided turn. It does not grow with the conversation, which is what makes 100,000,000 safe where 32,000,000 was not.
The alternative - raising the number and keeping the join - was rejected in those words in the class comment, so the
next reader sees why the number moved and what moved with it.

**Not done:** nothing assembles a leftover `GeminiPageSpool`; `CaptureOutcome.onePageMessage` is still unused by
production code; there is still no screen for the ledger. The image export refuses a streamed capture with the
sentence it already used for the manual capture ("Save this chat as Markdown first"), which is now true of the file
rather than the transcript - left alone rather than changed in a round that must not regress a working capture.

**Verification, stated as what it is:** nothing here was compiled or run. `GeminiTranscriptStreamTest` pins the file
the stream produces against the in-memory formatter for the same turns, the oldest-first order, the boundary merge,
the unfinished file's own words, and the budget; the r388 tests still apply unchanged, and the char-cap assertion you
fixed now follows the constant instead of the number, so moving it to 100,000,000 must leave that test passing. Every
edited region was re-read and the brace/paren balance checked; the patch re-applies to the r388 tree. If the build
disagrees, the build is right.

## r389a — the boundary was compared across the wrong two turns

**State:** same round, on top of the r389 edits above. **No build was run here and none is claimed.**

**Why:** your build found `aTurnCutAtThePageBoundaryIsWrittenOnceInItsLongerForm` failing with both halves in the
file. You were right about the cause, and it is worth stating plainly because it is the kind of mistake that reads
as correct: pages arrive newest first, so the turn that meets the previous page is the **incoming page's last turn**
against the **previous page's first turn**. r389 compared the incoming page's first turn with the previous page's
last turn - the two turns furthest apart in the conversation - so the check could never fire.

**Did:** the decision moved to the start of `acceptPage`, before anything in the incoming page is written, on the
pair that is actually adjacent. Two outcomes, both cheap:

- the older page's last turn is the shorter half: it is skipped and never written. It is the page's last message, so
  nothing already in the file has to move.
- the older page's last turn is the whole turn: the newer page's head block is the truncated half, so it is dropped.
  Each page records the index of its first written block, and the closing walk skips that one block for that page.
  No rewriting, no second pass, no extra text in memory.

`turns` is now what the file will hold - blocks written less dropped heads - so the header's message count is the
count in the file and not the count that was read.

**Peak memory after the change:** one page's raw payload (bounded by `MAX_PAYLOAD_CHARS`), one page's parsed turns,
one pending turn, one page-head turn, 8 bytes per accepted turn for the dedupe hash, 64 KB for the closing copy
buffer, and now 5 bytes per page for the two per-page lists (a boolean and an int, so 5 KB at the 1,000-page guard).
It still does not grow with the conversation.

**Verification:** the failing test is unchanged and must now pass; a second test covers the other outcome, where the
truncated half is the newer page's head. Not compiled here.

## r389b — a capture that reached the end says so in words

**State:** same round. 3 more files touched (`TranscriptExtractor`, `PageDataLayer`, `BulkExport`). **No build, no
compile claim.**

**Why:** you promised him r389 would stop leaving `completeness: unknown` on a capture that is whole. `unknown` was
the right verdict for a file that says nothing, and it is useless to the person holding the file: he cannot tell a
whole capture from an unknown one, which is the doubt that started this.

**Did:** `PageDataLayer.GEMINI_END_NOTE` is the sentence a run writes when it stops because the provider's own
response carried no page marker - evidence, not a limit, so it is phrased as a statement of fact. It goes through a
new `endNote` parameter on the header, which writes it in the same place above the metadata fields that a stop note
occupies, and `BulkExport.assess` recognises that exact sentence and answers `complete` with `Kind.END`. The
lost-pages sentence keeps its own recogniser, so the two cannot be confused.

**Decided:** the absence of any note still means `unknown`. A file that says nothing must keep saying nothing,
because an old file and a whole file are indistinguishable from the inside; only a file that states its end is called
complete. Every other ending keeps its note and its `partial` verdict, and `reachedHistoryBoundary` keeps its meaning
- a verified end is still the only ending that leaves the file without a partial note.

**Not done:** the conversation document is still skipped for a streamed capture (r389 above), so the `complete`
verdict reaches him through the transcript file itself and through the bulk export's manifest, not through a document
built from a message list that a streamed run no longer holds.

**Verification:** two tests pin the pair - a file carrying the sentence is `complete`/`END` with the sentence as its
reason, and a file carrying nothing is still `unknown`/`NOT_STATED`. Not compiled here.

## r390 to r402 — the rounds of 2026-12-25 and 2026-12-26, written down after the fact

**This section was written on 2026-12-26 at about 19:20, hours after the last of these rounds shipped, from each
round's own report, the patch it produced, and the tests that now pin it in this tree. It is not a
contemporaneous note and does not pretend to be one.** The rounds below ran from 20:15 on the 25th to 12:47 on the
26th with no NOTES entry written at the time; the reasoning lived in messages until now. Headings use the
versionCode the build was stamped with, because that is what he received. Each entry names the patch as it was
cut; the patch numbers and the version numbers drift apart by one or two from r393 onward, so both are given.

**Two mistakes from this stretch are worth more than any single fix:**

- **A second scrollable inside a Material3 menu throws at measure time.** The overflow menu became a bottom sheet
  in r398, and that sheet holds exactly one scrollable, its `LazyColumn`. `DropdownMenu` already carries a
  `ScrollState` of its own, so a change that looks like three lines can crash the app the moment the menu opens.
- **One try/catch whose failure path returns "not found" turns every exception into a claim about the page.** That
  is precisely how r401 produced "this page has no composer" while the composer was on screen. Every in-page
  search in this tree now carries its own counts, samples and exception, and a failure names itself.

### r390 — a capture that closes badly keeps what it wrote, and downloads stop lying

**State:** patch `multiai-r390-batch1.patch`, five files on the r389 tree. **No build was run where it was cut.**

**Why:** a stream close that failed lost the whole capture. The download messages asserted outcomes nobody
checked, and one of them named the wrong folder. The instant harvest labelled a turn by its position on the page.

**Did:** a run whose stream close fails now returns the in-progress file as the transcript - path, preview, code
blocks, turn count - so the library row points at it and its note says the file still opens with "Capture in
progress" and has no turn numbers. The ledger's `endpointMessages` and the `DATA_LAYER_PAGES` line report the
streamed count, and the fallback merge builds from the first page when the in-memory list is empty. Downloads
moved to `onFileDownloaded(fileName, outcome, detail)` with STARTED / SAVED_TO_DOWNLOADS / SAVED_INSIDE_APP_ONLY /
FAILED, the `data:` URL decode and write came off the UI thread, every silent return became a sentence, and the
blob bridge no longer lets an exception cross the `JavascriptInterface`. The second layer was the real one:
`TranscriptExporter` publishes transcripts to `Documents/MultiAI` and only binary downloads to `Downloads`, so
"Saved ... to Downloads" was wrong for every transcript it described; `ExportResult.publicLocation` now names the
folder that was used. The instant harvest takes a turn's role from the provider's own selectors or the page's
`data-role` / `data-testid`, expands a container that holds a question and an answer, and drops and counts a node
that yields no role rather than labelling it.

**Decided:** the bigger instance of the same guess, `inferTurnRole`'s `index % 2 === 0 ? 'user' : 'assistant'` in
the shared DOM script, was left for its own round, because dropping unattributed turns changes every provider's
capture and nobody could say how many turns that loses without a device.

**Not done:** no test pins the download messages; the check for those was reading every branch. The stream-close
wiring is ViewModel code the JVM suite cannot reach, so its check is a device run that makes close() fail.

**Verification, stated as what it is:** the role script was extracted from the source, its Kotlin interpolations
resolved, checked with `node --check`, then run against a hand-built four-node DOM before and after, side by side.
Both edited scripts parse. No compile and no device run is claimed.

### r390b — dark mode stops inverting pages it cannot prove are light, and About stops lying

**State:** patch `multiai-r390-batch2.patch`, 26 files, shipped as r390b (md5 11c7b58d, 1333 tests green there).

**Why:** dark mode inverted pages whose background it had never read, so a dark page could be inverted twice and a
photo could come out a negative. Add account had disappeared from the menu and the services sheet. Mistral's
reasoning was thrown away. About and the NOTICE described a build that no longer existed.

**Did:** dark mode was rebuilt around one rule, that the filter is used only when the page's own background proves
it light, and the WebView mechanism is never on. An already-dark page and a background that cannot be read are
both left alone; a guard inverts pictures back and re-measures when the page changes. Add account is back in the
menu and in the services sheet, always drawn and always enabled. Mistral's reasoning is captured. About says what
the build is, and the NOTICE names licences and commits.

**Decided, by hand on the way:** a duplicated `partsNote` argument, and a direct contradiction between two tests -
`NoticeEntriesTest` forbids line numbers in the NOTICE while `DocumentationClaimsTest` required at least four line
citations. The paths-only NOTICE stayed and `DocumentationClaimsTest` now counts the distinct files the NOTICE
names, with the reason in the test; a citation that does carry a line is still resolved.
`CaptureOutcomeStatusTest`'s stale `24000000` expectations now read `MAX_PAYLOAD_CHARS`.

**Verification:** `DarkModeStrategyTest` (7), `ForcedDarkPagesTest` (9), `ForcedDarkPagesGuardTest` (6),
`NoticeEntriesTest` (3), `DocumentationClaimsTest` (4), `ShellOverflowTest`. What the tests pin is the invariant:
the filter and only the filter for a page proven light, the WebView mechanism never on, dark mode off wins over
every verdict.

### r391 — a turn's role comes from evidence or the turn is dropped and counted

**State:** patch `multiai-r391-infer-turn-role.patch`, three files, on r390b.

**Why:** the positional rule was the last known wrong-answer path in the product, and it affected every provider
that captures by scrolling rather than one.

**Did:** both positional rules are gone, the `index % 2` fallback and the `conversation-turn-N` parity above it.
Role now comes from evidence, in order: the element's own role attribute, the same attribute on a role-marked
element inside it, a user-bubble or assistant-content marker when only one is present, the provider's own
user/assistant selectors, then the page's own names for the turn (class, test id, aria-label), then nothing. There
is one way into the turn list, `pushTurn(els, anchor, role)`, which drops and counts a roleless turn; every call
site goes through it, including the snapshot path and both semantic-fallback groupings. The count travels as
`unclassifiedTurns` and produces the note r390 already wrote, in the file header and in the save notice. Kotlin's
half drops a message whose role is neither user nor assistant instead of coercing it with an `else`.

**Decided:** the fifth rung stays, because markup the provider wrote is what keeps Claude's `.font-claude-message`
and DeepSeek's `.ds-markdown` attributed.

**Not done:** no profile is marked verified - 133 of 150 carry `selectorsVerified: false` and the 17 without the
key default to true. Three profiles have a turn selector that names no role (`notebooklm`, `joyland`,
`gemini-cloud-assist`) and lean on the runtime class name or their role pair.

**Verification:** `TranscriptExtractorTest`, `ExtractionSelectorsTest`; the patch was applied to a copy of the tree
it was cut from and the result was byte-identical. Not compiled there.

### r392 — Qwen opened a marketing page, not the chat

**State:** no code. The provider catalogue entry only.

**Why:** he reported that the Qwen page was wrong and would not open the sign-in page. Read from the site:
`qwen.ai` redirects to `qwen.ai/home`, a marketing homepage, and its own buttons open the chat at
`chat.qwen.ai`. The catalogue had the entry on the marketing host, so the tab opened a page with no composer and
no sign-in on it.

**Did:** the entry's `url` and `freshUrl` now read `https://chat.qwen.ai/`
(`app/src/main/assets/provider_catalog.json`).

**Decided:** the sign-in flow itself was checked and left alone. `onCreateWindow` is implemented and binds a popup
to the tab's own cookie profile, `setSupportMultipleWindows` is on, and the login navigates the same tab to
`chat.qwen.ai/auth`. Nothing in the app was blocking it.

**Not done:** no account was created and no sign-in was performed on his behalf.

**Verification:** the catalogue lines are the evidence. No build claim.

### r393 — the provider drawer gets a scrim that answers a tap

**State:** patch `multiai-r393-drawer-and-menu-insets.patch`, seven files (five edits, two new).

**Why:** two defects he reported. Tapping the empty space beside the drawer did nothing, and a sheet that ignores
a tap reads as part of the page rather than above it.

**Did:** the cause was `gesturesEnabled = false` on the `ModalNavigationDrawer`. Material3 guards the scrim's
`onClose` with that same flag, so a permanently false flag painted a scrim that ignored every tap. It is now
`gesturesEnabled = isProviderDrawerOpen`: while the sheet is open there is no page gesture left to protect, so tap
and drag dismiss it; while it is closed, an edge swipe still never reaches the drawer and the WebView keeps its
own horizontal gestures. The sheet was a fixed 320dp, which on a 360dp phone leaves 40dp of scrim, so the dimmed
strip was a sliver; it is now `min(320dp, 86% of screen width)`, which is the second half of "it looks like part
of the page". Back, the close button and the row tap are untouched.

**Decided:** not to flip `gesturesEnabled` to true, which would have re-armed the edge swipe the flag was
disabling for a real reason.

**Not done:** a Compose layout cannot be proven from a box with no device.

**Verification:** `DrawerAndMenuInsetsTest` (3) pins that the drawer never carries `gesturesEnabled = false` and
does carry `gesturesEnabled = isProviderDrawerOpen`, that the sheet no longer has a fixed width, and that every
`DropdownMenu` leaves room for the navigation bar. What needs his eyes: how the scrim and the strip look.

### r394 — every menu leaves room for the navigation bar

**State:** same round, the other half of the same patch.

**Why:** the overflow menu's last row, About, sat half under the bottom system edge.

**Did:** `MenuBottomInset()`, a spacer at the end of a menu's content in `ui/components/MenuInsets.kt`, not a
modifier on the popup: a modifier moves the popup, which is the anchor's business, while padding inside only
shortens the list, and the menu's own scroll can then bring the last row into view. The same defect was found on
four more menus that can reach the bottom edge and fixed the same way: the per-tab "More actions" overflow, the
summariser-tab chooser, the "Add API Profile" menu and the per-profile provider menu.

**Not done:** this menu's inset went away with the menu itself in r398.

### r395 — the overflow menu becomes a labelled bottom sheet

**State:** patch `multiai-r395-menu-sheet.patch`, four files (one new), cut on the desktop-viewport round; built
with the compare work as r398.

**Why:** the three-dot menu was a plain `DropdownMenu`, unlabelled, with thirty entries in one flat list.

**Did:** `ShellGroup` carries its label (Page, Chat, Topics, Status, Library, App). The grouping is a pure
function on the model, `ShellOverflow.sections(entries)`, returning labelled sections in `groupOrder` with empty
groups dropped and every entry kept, so the sheet draws what it is handed and cannot regroup. `ShellMenuSheet` is
a `ModalBottomSheet` with one `LazyColumn`, `heightIn(max = 75% of screen height)`, section labels that are
labels rather than rows, and the same `DropdownMenuItem` rows the menu used, so icons, `enabled`, `checked` and
`destructive` are the same code.

**Decided:** THEIRS is labelled "App" rather than "Theirs", because its rows are Settings, Clear site data, Sign
out of Google, Close tab and About. The label lives on the enum because the enum order is the drawing order.

**Not done:** no entry was removed. The sheet handles its own navigation-bar inset, so the r394 spacer went with
the `DropdownMenu`.

**Verification:** `ShellOverflowTest` (13), three of them added: every entry appears exactly once and in the same
order the flat list had, the section order is `groupOrder` with no empty section, and every group has a non-blank
label of its own.

### r396 — desktop mode forces the layout, not only the user agent

**State:** patch `multiai-r394-desktop-viewport.patch`, five files (two new), cut on the drawer round; built as
1.2.2 r396.

**Why:** a responsive page lays itself out from the layout viewport, so `width=device-width` won over the desktop
user agent. The toggle was changing a request header while the layout stayed a phone's.

**Did:** `webview/DesktopViewport.kt`, deliberately pure Kotlin so the parts that matter are testable without a
device: a document-start script that sets `meta[name=viewport]` to `width=1280` and keeps it set with a
`MutationObserver` that watches child additions only, so its own rewrite cannot re-trigger it; a probe that reads
`window.innerWidth` back; and the rule that turns that answer into a sentence. It is installed in `setDesktopMode`
before the reload, so it applies to the navigation the toggle causes, and again when a WebView is recreated for a
tab already in desktop mode. The probe runs on `onPageFinished` for the load the toggle asked for, so the snackbar
is the page's own answer: "desktop layout at 1280px", or "desktop site is on, but this page kept its own phone
layout (412px), so it still looks mobile", or "could not be given a desktop layout", or "the page could not be
checked".

**Decided:** the honest case is an install that fails, on a device whose System WebView has no document-start API
or on origins that cannot become a rule, and it says so instead of claiming desktop. A document-start script is
not an inline script, so a page CSP does not block it.

**Not done:** mobile mode is untouched: no override, no probe, the same string, and the handler is removed when
the toggle goes back.

**Verification:** `DesktopViewportTest` (7): the override is set before the page measures, the probe asks the page
its own width, a phone width is not called desktop even when the override ran, an answer that cannot be read is
not a guess, and the threshold sits between a phone and a desktop window.

### r398 — the menu sheet ships, and the two broken features are rebuilt

**State:** two patches, `multiai-r395-menu-sheet.patch` and `multiai-r396-compare-and-second-opinion.patch`,
built as 1.2.3 r398.

**Why:** Compare drew every provider in the build as a `FilterChip` in one `Row`, twice. With 172 providers each
chip was a few dp wide and the labels drew over each other. Second opinion did not carry the question, did not
press send, did not bring the target tab forward, and could not say which part failed.

**Did:** Compare now has two `ProviderChooser`s, a labelled `OutlinedButton` that prints the selected provider and
opens a capped, scrolling menu, side by side with equal weight at 380dp and wider and stacked below that, so no
label can collide at any width. The prompt field stays full width, the sheet keeps `heightIn(max = 640.dp)` and
wraps to its content, and the chooser menu got the navigation-bar inset. Second opinion gained
`data/compare/SecondOpinion.kt`, which picks the last assistant turn and the last user turn before it, skipping
empty trailing turns and returning null rather than sending half an exchange, and builds the prompt with the
question verbatim, the answer, and an explicit "Do not summarise or grade the answer - answer the question."
`submitSecondOpinion` now goes through `sendPromptToTabOutcome`, the path that does ready-check, inject, read-back
and then clicks the site's own send button, and `selectTab(targetId)` runs first so the typing, the send and the
answer are all in view. Each part that can fail has its own sentence.

**Not done:** the drawer, the settings screens and the browser bars were not touched.

**Verification:** `CompareDialogLayoutTest` (4), `SecondOpinionTest` (6), and `ShellOverflowTest` for the sheet.

### r399 — the compare waits, and Duck.ai's dead selectors are replaced

**State:** patch `multiai-r397-compare-wait.patch`, six files (two new), built as 1.2.4 r399.

**Why:** Duck.ai was never read, and a compare looked once instead of waiting, so an answer that arrived a second
late read as no answer.

**Did:** the duck.ai profile's selectors were dead. `[data-role="user"]` and `[data-role="assistant"]` match
nothing on today's page; a user turn is `div[data-testid="user-message"]` and an answer renders in
`div[data-citation-scope]` with no role attribute at all. The profile is now those two, marked
`selectorsVerified: true` with a `selectorSource` line saying it was read off the live page, and
`[data-citation-scope]` was added to the instant-harvest candidate list, which had the same blind spot.
`data/compare/AnswerWait.kt` records the page's text length before the send and polls every 2s for up to 60s,
reading the conversation only when the page has actually grown, and shows the last assistant turn rather than the
whole transcript, so a reused tab does not put its history in the card. Every wait has a ceiling: the send is
wrapped in `withTimeoutOrNull(45s)`.

**Decided:** four sentences, because they are four facts: answered and readable; answered and unreadable ("the
model answered, but this app could not read the reply: the page changed and no turn could be read from it"); no
answer appeared in 60s; and the send did not finish in 45s.

**Verification:** `AnswerWaitTest` (8), including that the two facts do not share a sentence, that a page which
grew with no readable turn is not reported as no answer, and that a hanging send settles with a sentence.

### r400 — the send is a chain of four rungs, each of which has to prove it worked

**State:** patch `multiai-r398-send-chain.patch`, four files (two new), built as 1.2.5 r400.

**Why:** the app typed the prompt and then looked for one button by name. On Gemini the send control is an arrow
with no "send" in its accessible name; on Duck.ai the click landed and nothing happened, and the app reported a
send it never made.

**Did:** `webview/ComposerSubmit.kt`, pure Kotlin, with the WebView calls left in the caller. Prepare finds the
composer (the profile's own input selectors first, then the generic shapes) and keeps it on the page's own global
so the next three calls act on the same element even if the site re-renders. Then four rungs in order: the
composer's own form (`requestSubmit`, else `submit`); Enter (keydown, keypress and keyup in the shape React and
Quill read); a send control in the composer's region (walk up to five ancestors, take the last visible enabled
control whose aria-label, title, data-testid, `type=submit`, class or own text says send, submit, ask or arrow,
and not stop, cancel, abort, attach, mic or dictate); then the nearest control after the composer.

**Decided:** corroboration, not hope. After a rung fires the app waits 1.2s and asks the page two things: is the
composer empty, and how much did the body's text grow. A rung counts only when the composer emptied or the page
grew by 24 characters. A rung that fires and changes nothing is not a send; the chain moves on, and if none
corroborates the answer names the rung that fired and says the text is still in the box. Four facts, four
sentences. The leftover-text guard in `HandoffInjector` now recognises our own text and sends it instead of
refusing it.

**Not done:** no provider-specific selectors.

**Verification:** `ComposerSubmitTest`, including that the chain tries the form before the key and the key before
a button, and that the four facts do not share a sentence.

### r401 — discovery covers the real composer shapes, and typing is proven by reading the box back

**State:** patch `multiai-r399-composer.patch`, three files, built as 1.2.6 r401.

**Why:** on r400 he got "the text did not survive injection" on Duck.ai and "nothing was typed: this page has no
composer" on Claude. Both are finding the composer and keeping the text in it, which is generic work rather than
two provider fixes.

**Did:** the generic list is now `textarea, [contenteditable], [contenteditable='plaintext-only'],
[role='textbox'], input[type='text']`, with the profile's own input selectors still first; `[contenteditable]`
with no value is the one that was missing, and ProseMirror-style editors are often `plaintext-only`. Frames are
counted and reported, so a composer inside a frame gets its own sentence. Typing is proven by read-back: the
native value setter plus `input`/`change` for fields, focus plus `execCommand('insertText')` and then a
`beforeinput`/`input` pair for editors, one retry on the other route, and only then a report. The stored element
is checked for staleness, so a page that re-rendered re-finds its composer instead of sending into a detached
node.

**Decided, from the live page:** Duck.ai's composer is a `<textarea aria-label="Ask anything privately">` inside a
form, with no shadow root and no frame. A direct `.value` write does stick in the DOM, which is why the text
appeared and then vanished: the field is framework-owned, so React re-rendered against its own tracker. The native
setter is the route. Claude's composer could not be read without signing in on his behalf, so it is handled
generically.

**Not done:** no provider-specific selectors, as instructed.

**Verification:** the four failure shapes each got their own outcome and sentence in `ComposerSubmitTest`. The
DOM-shape run against the real script came in the next round.

### r402 — rank instead of filter, and a sentence that says what was seen

**State:** patch `multiai-r401-composer-discovery.patch`, three files, built as 1.2.7 r402.

**Why:** r401 regressed discovery. It filtered candidates by "is it visible" and then took the last survivor.
Gemini's editor is a `.ql-editor` inside `div.rich-textarea` and measures zero height until it is focused, so the
filter emptied the list and the code reported `found: false`, and the sentence turned that into a claim about the
page. Worse, the whole script was wrapped in one try/catch whose failure path returned `found: false` too, so any
exception became "this page has no composer". Both were ours, and the second is the one that made a bug in this
app sound like a fact about the page.

**Did:** rank instead of filter, so a composer that measures zero is still the composer; unwrap a wrapper to the
real editable it contains (`[contenteditable]:not([contenteditable='false']), textarea, input[type=text]`); reuse
the typing step's element in the send step while it is still in the page, so the two stages cannot disagree about
which box is the composer. The sentences split into their own facts: no composer only when every shape counted
zero and the frames were searched; "found N text boxes on the page, none of which this app could type into", with
up to three samples, which is our limitation rather than the page's; and the exception reported with its message.
The diagnostic line carries counts, samples, frames and the error.

**Verification:** jsdom in the workspace, running the actual generated script against seven DOMs: a Quill editor
inside `div.rich-textarea`, `contenteditable="plaintext-only"`, contenteditable on a child of a `role=textbox`
wrapper, `role=textbox` on the wrapper only, a plain textarea, a page with no text box at all, and a
`role=textbox` that cannot be typed into. All seven behaved. `ComposerSubmitTest` here has 17 tests.

**Not done:** the send step still tested the prepare answer with a substring test and reused "no composer" for
every other shape of it, so a page that re-rendered between typing and send would still be told nothing was
typed. That is a defect of the same class, found by reading the tree rather than by him, and it is the next
round's work.

## r403 - the second look after typing

Written at the time, unlike the backfill above.

r402 fixed the composer search, and a reader of the tree found the same dishonesty one step later: the
prepare step's answer was tested with a string `contains("\"found\":true")` (BrowserViewModel.kt:3927-3929),
and everything else fell into `NoComposer` - "nothing was typed: this page has no composer this app could
find". That sentence was reachable after a successful typing in three ways: the evaluate returned null, the
prepare script's own catch answered found:false, or the page re-rendered between typing and the second look
so the stored element was disconnected. The third was reproduced in jsdom by removing the editor after
typing. The page did have a composer, and the text was typed into it.

Now: `parsePrepared` reads that answer the way `parseTyped` reads a typing answer, the four shapes and the
shadow hosts are counted in every answer that walked the page, and a second look that does not find the box
returns `ComposerLost` with its own sentence - the prompt was typed, the box was not found again, and this
is not a page without a composer. The diagnostic line carries found, counts, frames, shadowHosts and the
error. Typing's no-candidate branch also counts shadow hosts now, so a composer behind a closed shadow root
stops reading as a row of zeros.

Decided: `ComposerLost` does not reuse `ComposerInFrame`, because that sentence ends "so nothing could be
typed into it" and in this position the text was typed. A shared outcome would have needed a rewording
first, and a rewording is its own patch.
Not done: the NoComposer sentence still says "this page has no composer this app could find" when shadow
hosts are present. The qualifier keeps it honest; naming shadow hosts as their own fact is a third
sentence and a separate round.

## r404 — a setting with a writer and no reader — 2026-12-28

**State:** before cutting the "settings consolidation" round I checked what the settings screen actually is now,
rather than what it was when the item was written. It is already one ordered surface of eight groups drawn from
`SettingsCatalog`, and `SettingsGroupsTest` fails the build if a control sits outside a group or a group claims a
label it does not print. So the spread left is not inside that screen; it is settings that exist in the code and
are absent from it. I walked every store the screen could own (kept-light hosts, capture intent rules, healed
selectors, provider cooldowns, site scripts, prompt library, display preferences) and found exactly one with no
surface at all.

**Why:** "Keep this site light" writes a host into a stored list from the menu, one site at a time, and nothing in
the app ever displayed that list. A site added months ago could only be removed by visiting that site again and
toggling it back. That is a setting with a writer and no reader: the state is real, the user cannot see it, and
the only way out is to remember which site it was and go there. This is the same class as the defects he has been
reporting all week, where the app's account of itself did not match what was on screen.

**Did (3 source files, +NOTES):**
- `BrowserViewModel.kt`: one new function, `clearKeptLightSites()`, beside the toggle that writes the list. It
  empties the set through `darkSiteOverrides.replaceHosts(emptySet())`, re-syncs the web-view pool for the same
  reason the toggle does (the filter is applied when a page finishes loading), and says so in the snackbar. No
  existing line in that file changed.
- `SettingsScreen.kt`: two defaulted parameters (`keptLightHosts`, `onClearKeptLightHosts`) and one card in the
  Appearance group directly under the dark-mode switch, in that switch's shape. It prints the hosts, or a line
  explaining that none is kept light and where the toggle lives, and shows Clear only when there is something to
  clear.
- `BrowserScreen.kt`: passes `keptLightHosts.sorted()` and `viewModel::clearKeptLightSites` at the single
  `SettingsScreen(` call site.

**Verification, stated not implied:**
- `:app:compileReleaseKotlin` BUILD SUCCESSFUL on this tree (r404), and `:app:assembleRelease -x lintVitalRelease`
  produced the signed APK that shipped as 1.2.9 (r404). Both are real builds on this box, not inspection.
- `SettingsGroupsTest` RUN and PASSED on this box: `:app:testReleaseUnitTest --tests
  com.multiai.browser.SettingsGroupsTest` BUILD SUCCESSFUL, report `tests="11" failures="0" errors="0"`. The
  patch agent could not run it because its own box has no android.jar; this box has the android-35 platform, so
  the grouping claim is a test result here, not inspection. Still inspection only: that the card looks right
  beside the dark-mode switch, which is a question for his eyes.
- Nothing on the device has been verified: this round has not been in his hands.

**Decided:** to fix the missing reader rather than reshuffle the screen, because the screen is already ordered and
test-guarded and a reshuffle would be churn with no defect behind it. Also decided not to fold in two adjacent
items: the menu's Memory and Provider status dialogs duplicate settings groups that now carry the same names, and
pointing those menu entries at the settings groups touches the menu model, the dialogs, the screen and
`ShellOverflowTest`; the provider manage screen's per-provider switch stays where it is because it belongs to the
list of services, not to a settings section.

**Not done:** no per-host removal (Clear empties the list in one step; removing one host at a time is a small
follow-up if he wants it). The two menu dialogs above are still duplicated. Whether "Sites kept light" reads right
next to the dark-mode switch, and whether Clear is the right verb, are his calls.

## r411 - audit fixes on the r410 feature drop

- **Blind Arena identity leak:** the r410 blind mode relabelled the answer cards Model A / Model B but left
  the Open: chips and the Left/Right provider choosers on screen with the real provider names. Every
  control that names the selected providers is now hidden while hideIdentity is true, and Save/HTML/JSON
  exports are disabled until the vote reveals the identities.
- **Side-by-side Broadcast clipping:** the horizontal card row capped height at 380dp and had no vertical
  scroll inside the card, so long answers were clipped and unreadable. Each side-by-side card body now
  scrolls vertically; list mode is unchanged.
- **Privacy lock relock loop (API 28-29):** the keyguard/credential prompt is a separate activity. Its
  onPause set hasEverPausedWithLock, so returning from a successful unlock hit onResume, re-locked and
  relaunched the credential prompt. Added credentialPromptInFlight so our own credential launch is not
  counted as a background pause.
- **Workspace restore with running queue:** restoring a workspace JSON while the prompt queue was running
  left the old coroutine alive to consume the restored queue. The running queue job is cancelled and the
  restored queue state is idle. PromptQueueCodec.decode now caps oversized backups at MAX_ITEMS, matching
  what persistence keeps.

Verification: :app:testDebugUnitTest BUILD SUCCESSFUL, 1419 tests, 0 failures, 2 skipped (new
BlindArenaAndBroadcastLayoutTest).

## r412 - broadcast fan-out and queue/answer-wait audit fixes

- **Broadcast ran providers in series:** `executeBroadcastQuestion` sent and awaited each target one
  after another. A slow first provider delayed every later provider's send, and the per-provider latency
  used for the Fastest winner included that queueing wait. Targets now fan out with `coroutineScope` +
  `async`, each measured from its own send start and all bounded by the same broadcast deadline. A target
  that reaches the deadline records `TIMED_OUT`/`NOT_SENT` as before, and every answer already read is kept.
- **Closed tab held the answer wait:** `awaitAnswer` kept polling for the full 60s even when the tab was
  gone. It now returns a new `AnswerWait.Verdict.TabClosed` on the first poll after the tab disappears;
  the prompt queue stops instead of counting that prompt as completed. The sentence says the tab was
  closed before an answer was read.
- **Pause reported as a send failure:** `sendPromptToTabOutcome` caught `CancellationException` with
  `Throwable` and turned it into a failed send, so pausing the prompt queue overwrote "Paused by user."
  with "Stopped: Job was cancelled". Cancellation is rethrown now; genuine send errors still return
  `SendOutcome.Failed`.
- **Queue limit and stale target:** `addPromptToQueue` now enforces `PromptQueueCodec.MAX_ITEMS` in
  memory instead of accepting the prompt and silently dropping it on the next save. `startPromptQueue`
  resolves the active target tab inside its coroutine instead of using the tab captured before launch.

Verification: :app:testDebugUnitTest BUILD SUCCESSFUL; :app:assembleDebug BUILD SUCCESSFUL (new
R412BroadcastFanOutTest).

## r413 - attributed HTML and JSON export for broadcast and compare

- **Export lost provider attribution:** Broadcast and Compare both build a `BroadcastRun`, whose
  Markdown has one `## Provider` section per answer. Their HTML/JSON exports went through
  `MultiFormatExporter`'s transcript parser, which only knows `Turn N`/`ROLE` blocks, so every provider
  was folded into a single `assistant` turn and all but one provider's name disappeared.
- Added structured `BroadcastRun` overloads in `MultiFormatExporter`: JSON now carries question,
  start time, stopped-at-deadline flag, counts, fastest tab and one answer object per provider
  (`providerId`, `provider`, `tabId`, `state`, `answer`, `reason`, `latencyMs`); HTML gives each provider
  its own `<section>` with `data-provider-id`, `data-state`, latency and state label, escaping answer
  markup and keeping a failed/empty provider's reason in its own section. Compare exports use their own
  `multiai.compare.json` format and `Comparison` heading.
- `BrowserViewModel` exports now build these structured documents through one shared
  `exportFormattedPayload` writer instead of passing `run.markdown()` back into the transcript exporter.

Verification: :app:testDebugUnitTest BUILD SUCCESSFUL; :app:assembleDebug BUILD SUCCESSFUL (new
R413StructuredExportTest).

## r414 - robust URL privacy cleaner with host-scoped rules

- **Spaces and non-ASCII URLs skipped cleaning:** `UrlPrivacyCleaner.stripTrackers` built a
  `java.net.URI`, which throws on spaces or Arabic/non-ASCII paths, and the `runCatching` fallback
  returned the dirty URL unchanged. The cleaner now splits fragment and query manually, decodes each
  query key only for matching (so `utm%5Fsource` is recognised), keeps values and path bytes exactly as
  given, and leaves clean URLs byte-for-byte untouched.
- **Host-scoped rules (ClearURLs pattern):** global tracker names remain (`utm_*`, `fbclid`, `gclid`,
  `si`, `spm`, ...), plus prefixes `pk_`, `mtm_`, `hsa_` and more click ids. Ambiguous parameters are now
  removed only on the sites where they are tracking: Amazon (`tag`, `ref`, `linkcode`, ...), YouTube
  (`pp`, `feature`), X/Twitter (`s`, `t`), Facebook (`mibextid`), Instagram (`img_index`), TikTok
  (`_r`, `_t`, ...) and LinkedIn (`trk`, `lipi`, ...). A functional `ref=` or `s=` on another site is
  preserved, and Amazon host matching rejects lookalike domains such as `notamazon.com` and
  `amazon.com.evil.test`.

Verification: :app:testDebugUnitTest BUILD SUCCESSFUL; :app:assembleDebug BUILD SUCCESSFUL (new
R414UrlPrivacyCleanerTest).

## r415 - settings backup carries prompt category and pinned state

- **Partial prompt backup:** `SavedPrompt` gained `category` and `pinned` after the prompt library joined
  `SettingsBackupCodec` at r351, but the encoder still wrote only `id`, `title`, `text`. Restoring a
  settings backup silently reset every prompt's category to General and lost its pin.
- Bumped the settings backup format to version 5 and added `prompts.N.category` / `prompts.N.pinned`.
  Older version 4 files still restore their prompt library with the two new fields defaulted, while a
  current-version file missing either field is refused as a partial document; unknown fields remain
  refused and older v1-v3 files keep their existing `leftAlone` behavior. The round-trip fixture now sets
  a non-default category and `pinned = true`, and version tests derive their replacements from
  `SettingsBackupCodec.VERSION` instead of hardcoding a number.

Verification: :app:testDebugUnitTest BUILD SUCCESSFUL; :app:assembleDebug BUILD SUCCESSFUL (updated
SettingsBackupTest/SettingsRestoreTest).

## r416 - MCP structured content, pagination refusal and transport teardown

- **Structured tool results were dropped:** MCP 2025-06-18 servers may return `structuredContent` without
  a `text` content block. `McpContent.flatten` only read `content`, so a valid result became an empty
  string. It now falls back to the serialized `structuredContent` when there are no text/block parts
  (still capped at `MAX_CHARS`), and binary resource blocks keep their URI and size.
- **Silent truncation of `tools/list`:** `McpClient.listTools` stopped at `MAX_TOOL_PAGES` and returned
  a partial list as if complete. It now raises a named `McpException` when a `nextCursor` is still present
  after the page cap.
- **Waiters hung on close or dead SSE stream:** both transports' `close()` used `pending.clear()`, leaving
  in-flight callers waiting for their request timeout. They now fail pending waiters with "The MCP
  connection was closed.", refuse new sends after close, and `LegacySseTransport` resets its `ready`
  signal and clears `streamJob` in `finally` so a dead stream can reconnect on the next send. Streamable
  `ensureStream` is synchronized and rethrows cancellation.

Verification: :app:testDebugUnitTest BUILD SUCCESSFUL; :app:assembleDebug BUILD SUCCESSFUL (new
R416McpRobustnessTest).

## r417 - CommonMark fence and heading rules in the Markdown parser

- **Broken code blocks:** `MarkdownParser` closed a fenced code block on any line starting with three
  backticks. A model explaining Markdown inside a four-backtick fence, or a code sample containing a
  fence, closed the block early and rendered the rest as prose. Fences now track marker (`` ` `` or `~`),
  opening length and info string; a closing fence must use the same marker, be at least as long, and
  have only spaces after it. Tilde fences are supported and an unclosed fence still emits its content.
- **False headings:** any line starting with `#` became a heading, so `#1 issue` and `#hashtag` were
  rendered as headings and seven hashes were coerced to level 6. ATX headings now require 1-6 hashes
  followed by whitespace or end of line, and optional closing hashes (`## Title ##`) are stripped.

Verification: :app:testDebugUnitTest BUILD SUCCESSFUL; :app:assembleDebug BUILD SUCCESSFUL (new
R417MarkdownFenceTest).

## r418 - strict workspace backup version and field validation

- **Partial or future workspace files wiped data:** `WorkspaceDataBackupCodec.decode` checked only
  `format` (`multiai.workspace.v1`), ignored `version`, and read every missing collection or preference
  with empty/default values. A truncated file or a file from a newer build could therefore restore as
  all-empty and replace bookmarks, prompts, history, votes, queue and preferences. Decode now requires a
  readable integer `version == CURRENT_VERSION`, refuses unknown fields, and requires every v1 array,
  boolean and string with its exact JSON type plus a known language code.
- **Named refusal instead of generic null:** added `WorkspaceDataBackupCodec.decodeResult` returning
  `Result.Restored` or `Result.Refused(reason)`; `restoreWorkspaceJsonBackup` returns the reason and still
  performs no writes until the whole document is accepted. `decode` remains as a convenience wrapper.

Verification: :app:testDebugUnitTest BUILD SUCCESSFUL; :app:assembleDebug BUILD SUCCESSFUL (new
R418WorkspaceBackupValidationTest).

## r419 - fresh-launch guard and shared extraction for incoming intents

- **Stale share re-hand-off:** `MainActivity.onCreate` handled the launch `Intent` on every creation, so a
  recreated Activity received its original Process Text / Share intent again and overwrote the Quick Send
  draft with old shared text. `onCreate` now consumes the launch intent only when `savedInstanceState` is
  null; `onNewIntent` still handles every new share.
- **Shared text extraction moved to a pure rule:** `IncomingIntentRules.promptText` owns the trimmed
  Process Text value and the subject-then-text combination for Share, both read as `CharSequence` so senders
  passing a `Spanned` are not dropped. Shortcut action names and the share action constants live beside it
  and `MainActivity` uses them instead of inline strings.

Verification: :app:testDebugUnitTest BUILD SUCCESSFUL; :app:assembleDebug BUILD SUCCESSFUL (new
R419IncomingIntentTest).
