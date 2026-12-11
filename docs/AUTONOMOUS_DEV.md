# Autonomous develop / test / repair

Luna can build and fix a real JavaScript project inside her own workspace, with no external runtime.

## Capabilities (also exposed over CLI and MCP)
| id | what it does | approval |
|---|---|---|
| `project.develop` | goal -> writes code **and tests**, runs them, reads failures, repairs, repeats until green | required (writes files) |
| `project.test` | runs every `*.test.js` under a folder in the LunaJs engine; returns per-test results + failure feedback | none |
| `project.run` | runs an entry file, returns console output or the error with stack trace | none |

`project.develop` params: `goal` (required), `root` (default `project`), `max_iterations` (1..15, default 8).
It uses whatever model is configured (Gemini, your own endpoint via the palette, or on-device).

## The loop (`domain/lunajs/ProjectDevLoop.kt`)
1. Read the project folder; run its tests (if any).
2. Ask the model for edits (`write` / `patch` / `delete`) given the goal, current files, latest failures
   (error, stack frames, **source lines around the failure**), previous steps, and problems with its last reply.
3. Validate and apply edits atomically (safe relative paths, size limits, exact-once `patch` matching).
4. Run the tests again in LunaJs. Accept the step, update the workspace, and repeat.

## Guards
- **No cheating:** a step that lowers the test count or the assertion count is rejected and the model is told why.
  Tests with zero assertions do not count as green.
- **Stall detection:** the same failure fingerprint three times, or repeated unusable/no-op replies, stops the run.
- **Best-state restore:** if the run does not finish green, the highest-scoring state is written back.
- **Bounded:** step and time watchdogs per test file; per-file/project size limits; max iterations.
- Files only change inside the chosen project folder; each accepted step is written immediately so progress is visible.

## Engine
See `docs/LUNAJS.md`. Tests run in isolation per file (fresh interpreter), timers use a virtual clock (instant),
`require`/`import` resolve inside the project, plus `assert`, `events`, `path`, `util`, in-memory `fs`.

## Limits
JavaScript only; no npm packages; model quality decides how far it gets. Not yet run on a device in this change set.
