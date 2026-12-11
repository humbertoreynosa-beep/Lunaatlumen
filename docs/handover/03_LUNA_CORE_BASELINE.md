# 03 — Luna Core Baseline & Intelligence Architecture

> **Superseded in part (2026-12-08).** This handover predates the refocus on an AI development environment. Where it says Luna is Gemini-free or that `firebase-ai` is disabled, the code disagrees: `firebase-ai` is an active dependency and `LumenAiRepository` calls Gemini by default, now optionally routed to a user-supplied OpenAI-compatible endpoint. Current version is `6.0` (`versionCode = 6`). Release builds currently have `isMinifyEnabled = false`, so the R8 claims describe an earlier configuration. Test counts below are historical. See `docs/VISION.md` and `README.md` for the current picture.


**Revision Date:** 2026-12-03  
**Objective:** Document the exact intelligence, planning, synthesis, and authorization architecture of **Luna Core**, which runs **100% self-contained on-device without Gemini or cloud LLM dependencies**.

---

## 1. End-to-End Request Lifecycle

```text
[1] User / System Input
     │  (Orb / Prompt Bar / Terminal `app cap` / Remote HTTPS / MCP / Unattended Order)
     ▼
[2] Entry Routing & Context Assembly  [Kotlin]
     │  • LumenViewModel.sendLunaCommand / runAiAction / startAutonomousMission
     │  • Headless path: LumenOrderCoordinator / RemoteAccessManager / McpCapabilityServer
     │  • Assembles active space, open file context, workspace index & persisted chat history
     ▼
[3] Self-Contained Luna Core Intelligence  [`LunaCoreIntelligence` + `LunaReasoningEngine`]
     ├── Dialogue Stream ─────────► `LunaCoreIntelligence.streamDialogue(...)`
     │                              • Context-grounded answers, memory recall, code explanation,
     │                                summaries, grammar cleanup, spreadsheet formula inference
     ├── Action Planning ─────────► `LunaCoreIntelligence.planCommand(...)` -> `AiAgentPlan`
     │                              • Synthesizes typed `AiScreenOperation` & `CapabilityCall` plans
     │                                for Docs, Sheets, Slides, Code, Mail, Offline Local, Security Pentest
     ├── Autonomous Rounds ───────► `LunaCoreIntelligence.planAutonomousStep(...)` / `DirectorAutonomousEngine`
     ├── Recovery Planning ───────► `LunaCoreIntelligence.planRecovery(...)`
     └── Media Synthesis ─────────► `LunaVisualSynthesizer.synthesize(...)` + `VideoGeneratorUtils`
     ▼
[4] Plan Materialization & Risk Classification
     │  • `CoreRiskClassifier.buildPlanSteps(...)`
     │  • `DirectorCapabilityHarness.buildCapabilityStep(...)` + `resolveCanonicalArgs(...)`
     │  • `AuthorizationPolicyEvaluator.classifyCategory(...)` -> SAFE_LOCAL / SENSITIVE_ACTION / EXTERNAL_ACCESS / DESTRUCTIVE
     ▼
[5] Authorization Gate & Cryptographic Binding
     │  • SAFE_LOCAL / SAFE_LOCAL_ONLY auto-proceeds when policy allows
     │  • Multi-step / PERMISSION_REQUIRED / EXTERNAL_ACCESS / DESTRUCTIVE -> `AwaitingApproval`
     │  • User approves -> `AuthorizationPolicyEvaluator.grantForExecution` mints canonical SHA-256 `ApprovalGrant`
     ▼
[6] Capability Dispatch & Kernel Enforcement
     │  • `CapabilityRegistry.invoke` -> normalize -> `UnifiedAuthorizationAuthority.authorize` -> preconditions -> executor
     ▼
[7] Outcome Verification, Accountability & Persistence
        • `DirectorResultInspector` + `LunaMultiAgentOrchestrator.verifyActionOutcome`
        • Persists to `DirectorJournalStore`, `AutonomousJournalStore`, `LunaExecutionLedgerStore`, `LunaChatHistoryStore`
```

---

## 2. Gemini-Free Self-Contained Design & Content Policy

- **Zero External Model Calls:** `LumenAiRepository` delegates strictly to on-device Kotlin engines (`LunaCoreIntelligence`, `LunaVisualSynthesizer`, `OfflineHelpers`, `VideoGeneratorUtils`) with `firebase-ai` disabled in `app/build.gradle.kts`.
- **Zero Moderation / Content Filtering:** `LunaModerationConfig` and `LunaModerationLevel.OFF` keep `moderationEnabled = false`, `contentFilteringEnabled = false`, `promptModerationEnabled = false`, `imageModerationEnabled = false`, and all 9 text/image safety categories at `OFF`.
- **Resilience Guarantee:** Every chat dialogue, NLU command plan, offline search, memory storage operation, image generation, code patch, self-repair, and security scan succeeds identically offline and in airplane mode.

---

## 3. Specialist Agent Roles (`SpecialistAgentRole` — 7 Roles)

Defined in `app/src/main/java/com/example/domain/LunaCoreEngine.kt`:

| Role | Wire | Primary Allowed Capabilities |
|---|---|---|
| `RESEARCHER` | `researcher` | `fs.read_tree/read_file/grep`, `code.analyze`, `diag.self_check/isolate`, `local.status/search/memory`, `sec.pentest_workspace/app_posture`, `ext.devices/ls/read`, `mail.list`, `device.state`, `hw.status`, `ui.inspect`, `plugin.search/list`, `remote.status` |
| `REASONER` | `reasoner` | `core.collect_resources`, `core.reason`, `plan.revise`, `workspace.context` |
| `CODER_ENGINEER` | `coder_engineer` | `code.analyze/patch/refactor/eval_test`, `diag.self_check/isolate`, `local.search/memory/export_bundle`, `sec.pentest_workspace`, `fs.*`, `proc.*`, `workspace.snapshot_*`, `ui.control`, `plugin.*` |
| `OFFICE_PRODUCER` | `office_producer` | `doc.edit`, `sheet.edit`, `slides.edit`, `media.create_image`, `fs.write_file/read_file`, `workspace.*`, `ui.control` |
| `EXTERNAL_BRIDGE` | `external_bridge` | `ext.devices`, `ext.ls`, `ext.read`, `ext.write`, `ext.mkdir`, `ext.delete`, `ext.import`, `ext.export`, `ext.mount` |
| `SYSTEM_OPS` | `system_ops` | `sys.*`, `ipc.*`, `hw.*`, `diag.*`, `local.status/memory/export_bundle`, `sec.*`, `bg.*`, `device.*`, `ui.*`, `plugin.*`, `remote.*` |
| `COMMUNICATIONS` | `communications` | `mail.list`, `mail.send`, `device.clipboard` |

**Execution Semantics:** `LunaMultiAgentOrchestrator` dispatches sub-steps sequentially through role allowlist verification, idempotency deduplication in `LunaExecutionLedgerStore`, pre/post VFS snapshot diffing, and capability invocation via `CapabilityRegistry`.

---

## 4. Verification & Enforcement Invariants

1. **Canonical Grant Consistency:** Both `CapabilityCall` and bridged `AiScreenOperation` steps (`CodeUpdate`, `FileRename`, `DocReplaceHtml`, `SheetSetCells`, `SlidesAddSlide`, etc.) resolve canonical schema defaults before minting `ApprovalGrant`s and verify the exact SHA-256 digest before invoking `DirectorCapabilityHarness.invokeCapabilityStep`.
2. **Independent Outcome Checks:** File writes, deletes, renames, external storage writes/imports/exports, local bundles, offline memories, and code patches perform read-back / SHA-256 checksum verification (`verifyActionOutcome`, `DirectorResultInspector`).
3. **Emergency Kill Switch:** When active, `UnifiedAuthorizationAuthority` clears all issued grants and rejects every channel with `EMERGENCY_REVOKED` until locally cleared by the user.
