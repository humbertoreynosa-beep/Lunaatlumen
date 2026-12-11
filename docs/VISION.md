# Luna.OsX: product focus

## What this is
**A development environment for AI, on a phone.** You give an agent a goal; it plans, edits code, runs it, reads the
result, and fixes what broke, while you watch, steer, and approve. Everything else in the app exists to serve that loop.

## The loop (what every change should make better)
1. **Goal** - you describe the work in the Luna chat (or queue an order).
2. **Plan** - the agent proposes operations (`code_update`, `file_create`, `terminal_run`, `capability_call`).
3. **Act** - edits land in the workspace; commands run in the sandboxed terminal; git/GitHub and the browser are tools.
4. **Verify** - `code.analyze`, `code.eval_test`, snapshots and diffs check the result; failures trigger a replan.
5. **Account** - the execution ledger and Activity space show what ran, what was approved, and what changed; snapshots allow rollback.

## Core (surfaced by default)
| Space | Role |
|---|---|
| **Luna** (Home) | Agent chat, orders, autonomy controls |
| **Code** | Editor, multi-pane terminal, git/GitHub, REPL |
| **Files** | Workspace tree, snapshots, import/export, external storage |
| **Activity** | Runs, processes, ledger, approvals, diagnostics |

Models: Gemini (default), **any OpenAI-compatible endpoint** (OpenAI, OpenRouter, Ollama / LM Studio / llama.cpp / vLLM on your LAN),
or on-device. Choose via the command palette: *AI model: use your own endpoint*.

## Parked (kept, not surfaced)
Docs, Sheets, Slides, Media, Mail. The code remains and agents can still reach these spaces. A build flag brings them back:
`buildConfigField("boolean", "DEV_FIRST", "false")` in `app/build.gradle.kts`.
They return only if they earn a place in the dev loop (for example, Docs as specs/notes the agent reads).

## Non-goals
- Being a general productivity suite.
- Shipping every capability. 94 capabilities is too many; each should justify itself against the loop.

## Roadmap
**Done**
- Bring-your-own model endpoint (dialog, encrypted key, live routing, structured-output hints).
- Dev-first navigation.
- **Autonomous develop / test / repair** (`project.develop`, `project.test`, `project.run`): see `docs/AUTONOMOUS_DEV.md`.
**Next**
1. Project instructions: read `LUNA.md` / `AGENTS.md` from the workspace root into the agent's context.
2. Surface `project.develop` in the Luna chat UI (progress view, per-iteration diff, rollback button).
3. Native tool-calling for custom endpoints (OpenAI `tools`) instead of the JSON-plan format.
4. A run timeline in Activity: prompt, plan, each operation, result, diff, with one-tap rollback.
5. Model setup surfaced in Settings (today only via the palette).
**Later**
- Evals: replay a task suite against different models and compare pass rate and cost.
- Prune or modularize low-use capabilities; split `LumenViewModel` (~9k lines) and `WorkspaceTerminalEngine` (~4k).

## Known gaps (honest list)
- Safety filters default to OFF (`LunaModerationLevel.OFF`, `HarmBlockThreshold.OFF`). Revisit before any store release.
- `isMinifyEnabled = false` for release; R8 needs re-verifying before shipping.
- The embedded on-device LM is tiny (2 layers, d_model 96); treat it as an offline fallback, not a coding model.
- Custom endpoints: image generation still uses Gemini; structured plans rely on JSON mode plus prompt hints, which smaller models may follow imperfectly.
- This change set was type-checked in isolation and unit-tested on the JVM, but **not built with Gradle/Android in this environment**. Run `./gradlew :app:testDebugUnitTest` first.
