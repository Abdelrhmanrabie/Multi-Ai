# Multi-Ai Browser

A private Android app that keeps several AI chat providers open side by side in isolated tabs, so a
conversation can be extracted from one provider, compressed into a handoff brief, and injected into
another. Built for personal use and a handful of friends. It is not published on Google Play.

## What it does

- Five providers as account slots: ChatGPT, Claude, Gemini, DeepSeek and DuckDuckGo AI. Each slot
  has its own cookie jar and its own storage snapshot.
- At most two live `WebView`s at a time (an LRU pool). The third slot is evicted to disk and
  recreated on demand.
- Extract the visible conversation, compress it to a brief (a summarizer tab, or an external API),
  then inject the brief plus optional attachments into the next provider.
- Per-tab "Clear Site Data" and a separate "Sign Out of Google".
- Optional dark mode for provider pages, and a diagnostic recorder that is off by default.

## Build

Requirements: JDK 17 and an Android SDK with platform 35.

```
./gradlew assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/app-debug.apk`.

Release builds need a keystore, supplied through environment variables so no secrets live in the
repo: `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. Without them
`assembleRelease` produces an unsigned build rather than failing.

## Patches in order

This tree is the original project plus four patches. Apply them in this order, each on top of the
last:

```
patch -p1 < multi-ai-p0-fixes.patch
patch -p1 < multi-ai-p1-fixes.patch
patch -p1 < multi-ai-p1-batch-b.patch
patch -p1 < multi-ai-p2-fixes.patch
```

Each patch ships with a change note that says what it changed and what to test on a device. The
first build has never been run on this tree, so read `APPLY-ORDER.md` before starting.

## Where things live

| What | Where | Editable at runtime |
| --- | --- | --- |
| Provider CSS selectors, quota phrases | `app/src/main/assets/scraper_profiles.json` | Settings, seeded into `filesDir` |
| Per-site user agent exceptions | `app/src/main/assets/user_agent_exceptions.json` | Settings, seeded into `filesDir` |
| Compression settings and API keys | encrypted SharedPreferences | Settings |
| Transcripts, topics, visited sites | Room, schema version 8 | no |
| Diagnostics | app-private storage; the buffer is flushed there on a crash | no |

If the Android Keystore is unavailable, the API key is kept in memory for that session and is never
written to disk in the clear.

## Tests

```
./gradlew test                     # JVM unit tests
./gradlew connectedDebugAndroidTest # instrumentation tests, needs a device or emulator
```

The instrumentation tests are the only ones that run the injected JavaScript against a real
`WebView`; the JVM tests mostly assert generated strings.

## Known limitations

- **Google sign-in inside a WebView is not supported by Google.** The app reduces the user agent to
  look like Chrome, which sometimes gets a Google login through, and fails on some accounts. It is a
  workaround, not a fix. Per-site exceptions live in Settings.
- Providers change their markup without notice. Selectors are editable in Settings so a break does
  not need a rebuild, but a break is still a break.
- Extracting a very long conversation depends on the provider's own lazy-loading behaviour; the app
  forces hydration and waits up to 155 seconds.
- No localisation: every string is a Kotlin literal, English only.

## What is not used

The repo still contains the AI Studio web scaffolding the project started from: `index.html`,
`src/`, `public/`, `vite.config.ts`, `package.json`, `tsconfig.json`, `metadata.json`,
`launcher-icon-visual-preview.html` and the `commit-*.cjs` scripts. None of it is part of the Android
app. It is left in place because removing it is not worth the diff; nothing in the Gradle build
reads it.
