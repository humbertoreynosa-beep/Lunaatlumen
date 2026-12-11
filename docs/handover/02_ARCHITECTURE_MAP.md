# 02 — Architecture Map: Luna.OsX

> **Superseded in part (2026-12-08).** This handover predates the refocus on an AI development environment. Where it says Luna is Gemini-free or that `firebase-ai` is disabled, the code disagrees: `firebase-ai` is an active dependency and `LumenAiRepository` calls Gemini by default, now optionally routed to a user-supplied OpenAI-compatible endpoint. Current version is `6.0` (`versionCode = 6`). Release builds currently have `isMinifyEnabled = false`, so the R8 claims describe an earlier configuration. Test counts below are historical. See `docs/VISION.md` and `README.md` for the current picture.


**Revision Date:** 2026-12-03  
**Scope:** Source-verified architecture across all 19 operational subsystems, distinguishing self-contained local engines, cryptographic security controls, persistence guarantees, and hardware/cloud boundaries.

---

## 1. Luna Core Engine
- **Responsibility:** Multi-stage objective coordinator (`executeObjective` / `resumeObjective`), workspace resource collector (`LunaResourceCollector`), 7-role delegation (`LunaMultiAgentOrchestrator`), idempotency deduplication, SHA-256 snapshot tracking, and VFS/external verification loops.
- **Primary Source Files:** `domain/LunaCoreEngine.kt`, `capabilities/LunaCoreCapabilities.kt` (`core.*`).
- **Persistence:** `LunaExecutionLedgerStore` (`luna_execution_ledger.json` via `AtomicFileStore`).
- **Authorization:** Parameter bounds clamping, role capability allowlists (updated to cover `code.*`, `diag.*`, `local.*`, `sec.*`), blocked for remote callers and plugins (`REMOTE_ESCALATION_BLOCKED`, `PLUGIN_PRIVILEGE_ESCALATION_BLOCKED`).

## 2. Luna Core Intelligence (Self-Contained NLU, Dialogue & Visual Synthesis)
- **Responsibility:** Pure on-device conversational streaming, context-grounded memory recall, structured NLU command planning (`planCommand`), autonomous step synthesis (`planAutonomousStep`), failure replanning (`planRecovery`), procedural image generation/editing (`LunaVisualSynthesizer`), and multi-frame GIF storyboards (`VideoGeneratorUtils`).
- **Primary Source Files:** `data/ai/LumenAiRepository.kt`, `data/ai/LunaCoreIntelligence.kt`, `data/ai/LunaVisualSynthesizer.kt`, `data/ai/OfflineHelpers.kt`.
- **Cloud / Gemini Status:** **Zero Gemini API / `Firebase.ai` dependencies.** `firebase-ai` is disabled in `app/build.gradle.kts`.
- **Moderation Policy:** `LunaModerationConfig` defaults to `LunaModerationLevel.OFF` across all text and image channels (`moderationEnabled = false`, `contentFilteringEnabled = false`).

## 3. Code Intelligence & Auto Self-Diagnostic/Repair Engine
- **Responsibility:** Multi-language lexical & structural code analysis, symbol extraction, multi-hunk surgical patching, deterministic refactoring, sandboxed script evaluation, multi-layer OS self-checks, fault isolation, and automated storage/IPC/sandbox repair.
- **Primary Source Files:** `domain/CodeIntelligenceEngine.kt`, `os/SelfDiagnosticRepairEngine.kt`, `capabilities/CodingAndDiagnosticsCapabilities.kt` (`code.analyze`, `code.patch`, `code.refactor`, `code.eval_test`, `diag.self_check`, `diag.isolate`, `diag.repair`).

## 4. Offline & Local Autonomy Engine
- **Responsibility:** Zero-cloud workspace telemetry, cross-space full-text search (Docs HTML-stripped + Sheets + Slides + Code + Mail + Local Memory), persistent atomic key-value memory, and SHA-256-verified `.lumen.json` offline workspace bundles.
- **Primary Source Files:** `os/LocalMemoryStore.kt` (`luna_local_memory/local_memory.json`), `capabilities/OfflineLocalCapabilities.kt` (`local.status`, `local.search`, `local.memory`, `local.export_bundle`).

## 5. Authorized Defensive Security & Pen-Test Engine
- **Responsibility:** Self-scoped static security scanning (secrets, DOM XSS, SQLi, cleartext HTTP, path traversal), loopback-only `RemoteAccessManager` self-probes (plaintext rejection, 401 token check, replay nonce rejection, 403 remote self-approval check), and multi-layer app security posture validation.
- **Primary Source Files:** `os/SecurityPentestEngine.kt`, `capabilities/SecurityPentestCapabilities.kt` (`sec.pentest_workspace`, `sec.pentest_remote_gateway`, `sec.pentest_app_posture`).
- **Compliance Boundary:** Strictly self-target / workspace & loopback scoped (zero external targets, zero offensive exploit payloads, zero prohibited permissions).

## 6. Autonomous Director & Plan Coordinator
- **Responsibility:** Bounded multi-round autonomous missions (`AutonomyPolicy`, `AutonomyBudget`), escalation approval pausing, workspace watchers (`SNAPSHOT_GUARD`, `CODE_HEALTH_AUDIT`), heartbeat ticks, and persistent interruption recovery.
- **Primary Source Files:** `domain/AutonomousDirector.kt`, `domain/DirectorCoordinator.kt`, `os/LumenOrderCoordinator.kt`.
- **Canonical Grant Binding Fix:** `AuthorizationPolicyEvaluator.grantForExecution` and `LumenViewModel.executeCoreSteps` both resolve canonical schema-normalized arguments via `CapabilityRegistry.resolveCanonicalArgs` before minting and verifying SHA-256 `ApprovalGrant`s (resolving prior TD-01 and TD-03).

## 7. Capability Registry (`CapabilityRegistry` — 94 Capabilities)
- **Responsibility:** Thread-safe registry of all **94** capabilities (`Builtin`, `Extended`, `SystemOs`, `DeviceInteraction`, `ExternalStorage`, `LunaCore`, `LunaControl`, `CodingAndDiagnostics`, `OfflineLocal`, `SecurityPentest`), enforcing arg normalization, `UnifiedAuthorizationAuthority`, preconditions, and a 200-event audit `StateFlow`.

## 8. Capability Execution & Multi-Channel Dispatch
- **Channels:** `APP`, `CLI` (`app cap ...`), `MCP` (`/mcp` JSON-RPC 2.0), `INTERNAL_HARNESS` (`DirectorCapabilityHarness`), `BACKGROUND_WORKER` (`HeadlessCapabilityBridge`), `INSPECTOR`.
- **Shared Runtime Bridge:** `CapabilityRuntimeBridge` exposes workspace VFS, sandboxed processes, external storage, `LocalMemoryStore`, `RemoteAccessManager`, and `LunaPluginManager` uniformly across UI and headless services.

## 9. Unified Authorization Authority (`UnifiedAuthorizationAuthority.kt`)
- **Enforces:** Global persistent emergency revocation (`EMERGENCY_REVOKED`), SHA-256 canonical argument-bound `ApprovalGrant`s, `RemoteLeasePrincipal` restrictions (`REMOTE_UI_FORBIDDEN`, `REMOTE_DEVICE_FORBIDDEN`, `REMOTE_ESCALATION_BLOCKED`), local-user-only controls for `remote.server`/`remote.session(approve|deny)`, and `PluginTrustPrincipal` isolation (plus explicit protection of `sec.*`, `diag.repair`, and `local.memory(clear)`).

## 10. Persistence & Integrity Layer
- **`AtomicFileStore`**: Atomic `.tmp` -> rename writes, `.bak` fallback, `.sha256` sidecars, and corrupt file quarantine across ledger, director journal, orders, IPC bus, plugins, remote config, local workspaces, chat history, and local memory.
- **Backup Exclusions:** `backup_rules.xml` & `data_extraction_rules.xml` exclude sensitive local runtime stores (`luna_remote/`, `luna_plugins/`, `luna_ledger/`, `luna_director_journal/`, `luna_local_memory/`, `luna_orders/`, App Check debug prefs).
- **Cloud Sync:** Cloud Firestore (`LumenRepository`, `FirestoreUserProfileService`) governed by `firestore.rules`.

## 11. Recovery, Snapshots & Crash Resilience
- **`WorkspaceSnapshotStore`**: SHA-256 VFS capture, diffing, and transactional restore (`workspace.snapshot_*`).
- **`DiagnosticsAndRecoveryEngine`**: Uncaught exception crash marker capture, corrupt store auditing, orphan sandbox reaping, and startup interruption restoration.

## 12. Background Daemon & WorkManager Services
- **`BackgroundOperationManager`**, **`LunaDaemonService`** (`dataSync`, API 24-safe `stopForeground(STOP_FOREGROUND_REMOVE)` + FGS `onTimeout` handoff), **`LunaBackgroundWorker`**, **`SystemServiceSupervisor`**, **`LunaIpcBus`**, and private `LunaIpcService` (`exported="false"`).

## 13. Subprocess Sandbox (`SandboxedExecutionBackend.kt`)
- Allowlisted POSIX command runner in ephemeral sandbox directory with optional SHA-256 `sync_back`, shell/traversal rejection, output/time limits, and API-24-compatible process liveness/termination/wait helpers.

## 14. External Storage, SAF, USB BOT & Pure-Kotlin FAT32
- **`ExternalStorageBridge.kt`**, **`UsbExternalDrivers.kt`**, **`Fat32VolumeReader.kt`**: Scoped-storage compliant (`ACTION_OPEN_DOCUMENT_TREE`, `getExternalFilesDir`, `UsbManager` permission prompt, MTP & raw SCSI FAT32). Uses `Locale.US` across formatting.

## 15. Embedded HTTPS / MCP Remote Gateway (`RemoteAccessManager.kt`)
- Ephemeral RSA-2048 X.509 certificate (including enumerated local LAN IPv4 SANs when bound on `0.0.0.0`), randomized 256-bit PKCS12 keystore passphrase, **AES-256-GCM** sealed persisted pairing token (`version = 3` in `AndroidKeyStore` with restricted `.luna_seal_key` fallback and `0600` POSIX permissions), constant-time bearer check, 60s nonce replay cache, strict HTTP header/body bounds (`431`/`413`/`400`), local takeover approval leases, and UI-accessible **Clear Lock** recovery.

## 16. Plugin Ecosystem (`LunaPluginManager.kt`)
- Declarative catalog + workspace/HTTPS JSON manifests with API-24-safe bounded stream reads and pure-Kotlin Base64 decoding, `SHA256withECDSA` publisher key verification, disk SHA-256 tamper quarantine, and plugin privilege isolation.

## 17. Android Lifecycle, Auth & App Check
- **`MainActivity.kt`**, **`AuthHelper.kt`** (Jetpack `CredentialManager` Google Sign-In), **`AppCheckHelper.kt`** (direct `R.string.recaptcha_site_key` & KTX `prefs.edit`), **`AndroidManifest.xml`** (least-privilege permissions, clean label configuration).

## 18. Desktop & Multi-Window Shell
- **`DesktopModeState.kt`**, **`DesktopShellScreen.kt`**, **`PhoneControllerScreen.kt`**, **`ExternalDisplayPresentation.kt`**, **`DesktopInputBridge.kt`**.

## 19. Presentation Layer & Hardened Editors
- 10 Jetpack Compose screens (`Auth`, `Home`, `Activity`, `Files`, `Docs`, `Sheets`, `Slides`, `Media`, `Mail`, `Code`), synthetic humanoid stage (`LunaSyntheticHumanoid.kt`), hardened offline HTML preview `WebView` in `CodeScreen.kt` (external network/navigation blocked via `WebViewClient`, storage & file-URL access disabled), unified Glass theme (`Theme.kt`, `Color.kt`, `Type.kt`), and `CapabilitiesInspectorDialog` (now covering all 94 capabilities + local Remote Emergency Clear action).
