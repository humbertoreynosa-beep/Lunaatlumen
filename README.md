# Luna.OsX

**A development environment for AI, on your phone.** Give the Luna agent a goal. It plans, edits code, runs it in a
sandboxed terminal, checks the result, and fixes what broke, while you steer and approve.

See [`docs/VISION.md`](docs/VISION.md) for focus, roadmap and known gaps. The earlier long-form feature list is kept in
[`docs/FULL_FEATURE_REFERENCE.md`](docs/FULL_FEATURE_REFERENCE.md).

## What you get
- **Luna** - agent chat, queued orders, autonomy policies with approval gates.
- **Code** - editor, multi-pane terminal, git/GitHub, REPL, static analysis and surgical patching.
- **Files** - workspace tree, snapshots/diff/restore, import/export, external storage.
- **Activity** - runs, processes, execution ledger, diagnostics.
- Everything runs against a capability registry that is also exposed over CLI and MCP.

Docs, Sheets, Slides, Media and Mail are still in the codebase but hidden by default (`DEV_FIRST`, see below).

## Bring your own model
Open the command palette (long-press the orb) and choose **AI model: use your own endpoint**.
- Any OpenAI-compatible server: OpenAI, OpenRouter, Ollama (`http://<host>:11434/v1`), LM Studio, llama.cpp, vLLM.
- Base URL and model name are required; the API key is optional for local servers and is stored encrypted (Android Keystore).
- **Test** sends one small request. **Use Gemini** clears the endpoint. Changes apply to the very next request.
- Image generation still uses Gemini. If the endpoint is unreachable in *Auto* mode, Luna falls back to its on-device runtime.

## Build and test
```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest        # JVM + Robolectric + Compose tests
```
Requires JDK 17+, Android SDK 36. Cloud sync is optional (add `app/google-services.json`, deploy `firestore.rules`).
Firestore rule tests: `firebase emulators:start --only auth,firestore` then `node --test firestore.test.js`.

## Switches
- `DEV_FIRST` (`app/build.gradle.kts`, default `true`): `false` restores all nine spaces in the launcher, grid and palette.

## Status
Version 6.0. The 6.0 changes (dev-first navigation, custom endpoint, cleanup) were unit-tested in isolation but have
not yet been through a full Gradle build; run the test task before relying on them.
