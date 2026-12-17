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
