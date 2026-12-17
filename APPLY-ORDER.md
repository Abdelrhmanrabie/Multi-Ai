# Apply order

Twelve patches, in this order. Each one is built on top of the one before it, so they cannot be
reordered or skipped.

You need: the original project folder (`Multi-Ai_Browser-main`), JDK 17, and an Android SDK with
platform 35. `patch` is present on macOS and Linux; on Windows use Git Bash or WSL.

## 1. Start clean

```
cd Multi-Ai_Browser-main
git status          # if this is a git repo, you want a clean tree before you start
```

If you have already applied any patch, start again from a fresh extraction of the original zip.
Applying a patch twice fails, and a half-applied patch is worse than starting over.

## 2. Apply, in order

Put the twelve patches in the project folder (the one that contains `app/` and `settings.gradle.kts`),
then:

```
patch -p1 < multi-ai-p0-fixes.patch
patch -p1 < multi-ai-p1-fixes.patch
patch -p1 < multi-ai-p1-batch-b.patch
patch -p1 < multi-ai-p2-fixes.patch
patch -p1 < multi-ai-final-fixes.patch
patch -p1 < multi-ai-webkit-fix.patch
patch -p1 < multi-ai-extraction-fix.patch
patch -p1 < multi-ai-roles-fix.patch
patch -p1 < multi-ai-inference-fix.patch
patch -p1 < multi-ai-manual-capture.patch
patch -p1 < multi-ai-capture-hint.patch
patch -p1 < multi-ai-context-counter.patch
```

The last six are meant to go on after your first build passes, not before. The fifth is the
contained P2 batch; the sixth is the dependency fix for the `WebStorageCompat` compile error from the
first build; the seventh fixes the duplicate turns and the speaker labels visible in the first real
extraction output; the eighth adds the role to every turn; the ninth fixes the one type-inference
compile error in the eighth; the tenth makes extraction manual, streams turns to disk as you scroll,
and fixes the provider bar and the recording banner; the eleventh adds the floating scroll hint and
the stopped-capture state; the twelfth fixes the live context counter. All of them must be applied
before the next build attempt.

Each command prints one `patching file ...` line per file. That output is the confirmation.

Check each one before moving on:

```
patch -p1 --dry-run < multi-ai-p1-fixes.patch
```

`--dry-run` prints `checking file ...` lines and changes nothing. Do that for the next patch before
applying it. If it reports a failure, stop and read the next section.

## 3. If a patch fails

A failure looks like:

```
patching file app/src/main/java/com/multiai/browser/ui/BrowserViewModel.kt
Hunk #3 FAILED at 2118.
1 out of 3 hunks failed
```

That almost always means the previous patch was not applied, or was applied in the wrong folder.

1. Check you are in the folder that contains `app/` and `settings.gradle.kts`, not one level above
   or below it.
2. Check the previous patch actually went in: `patch -p1 --dry-run < multi-ai-p1-fixes.patch`
   should say `checking file` for every file with no `FAILED` lines.
3. If a patch half-applied (some hunks ok, one failed), do not patch around it. Delete the folder,
   extract the original zip again, and start from step 2.

Each patch also ships a `.zip` with the same files at their repo paths. If `patch` keeps refusing,
unzip that zip over the project root and move on:

```
unzip -o multi-ai-p1-fixes.zip
```

The zips contain whole files, so they overwrite rather than merge. Use them one batch at a time, in
the same order.

## 4. Build

```
./gradlew assembleDebug
```

The APK is at `app/build/outputs/apk/debug/app-debug.apk`. This is the first build of this tree, so
expect it to take a few minutes.

Tests, if you want them:

```
./gradlew test                       # JVM unit tests
./gradlew connectedDebugAndroidTest  # needs a device or emulator plugged in
```

## 5. If the build fails

Send back the first error block from the Gradle output, from the line that starts with `e: ` or
`error:` through the next ten lines or so. That is enough to tell whether it is a missing symbol, a
dependency that did not resolve, or a Kotlin version mismatch. The full log is usually not needed,
and the first error is the only one that matters; the rest are usually fallout from it.

## What each patch is

| Patch | What it is |
| --- | --- |
| `multi-ai-p0-fixes.patch` | The five blockers: session isolation, extraction completion, injection verification, database migrations, user-agent handling |
| `multi-ai-p1-fixes.patch` | Batch A: per-tab clear and Google sign-out, quota prompt instead of lockout, code-safe brief sanitizer, API key out of the URL, explicit exports, scoped microphone, loopback cleartext, normalised user agent with per-site exceptions |
| `multi-ai-p1-batch-b.patch` | Batch B: diagnostics cost, quota observer scan cost, dark mode no longer writes site preference keys, the busy-tab check, first behavioural tests |
| `multi-ai-p2-fixes.patch` | Request header, cookie flush and page-finish injection cost, extraction poll cadence, diagnostic log size and URL redaction, README and superseded docs |
| `multi-ai-final-fixes.patch` | The remaining P2s in contained form: extraction hook capped, scoped and removed, plus a partial-transcript guard; session snapshot debounce, cap and last-known-good fallback; dead AppCompat night path; state-update side effects; two stubs deleted |
| `multi-ai-webkit-fix.patch` | androidx.webkit 1.12.1 to 1.14.0, which is the first version with `WebStorageCompat`, plus the per-tab clear no longer handing Google hosts to a platform call that deletes the whole registrable domain |
| `multi-ai-extraction-fix.patch` | Duplicate turns: the hydration snapshot is keyed by node identity and content instead of pixel offset, identical neighbouring turns are dropped on parse, provider speaker labels are stripped out of the message text, and the completeness check compares distinct turns |
| `multi-ai-roles-fix.patch` | Every turn says whether it is the user or the assistant, and the file header records which extraction path produced it |
| `multi-ai-inference-fix.patch` | The compile fix for the turn parser: explicit list types so the duplicate filter does not depend on builder type inference |
| `multi-ai-manual-capture.patch` | Extraction is manual: the app no longer scrolls the page, turns are written to the file as you scroll past them, a setting chooses manual or the provider's instant endpoint, the bottom bar comes back after Settings, and the recording banner respects the status bar |
| `multi-ai-capture-hint.patch` | The translucent "Scroll up" pill over the page, replacing the capture strip, plus a stopped-capture state so an evicted or navigated page asks you to save instead of freezing the counter |
| `multi-ai-context-counter.patch` | The live context counter: the two bridge callbacks that called themselves are renamed, the measurement falls back to generic turn shapes and then to the reading column instead of reporting zero, it re-measures on scroll and on return to the app, and the label counts characters honestly instead of rounding to "0k" |

The change note that ships with each patch is the thing to read before testing: it says what to try
on the device and what could not be verified without a build.
