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
