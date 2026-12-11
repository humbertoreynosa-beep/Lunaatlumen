# 01 — Project Inventory: Luna.OsX

> **Superseded in part (2026-12-08).** This handover predates the refocus on an AI development environment. Where it says Luna is Gemini-free or that `firebase-ai` is disabled, the code disagrees: `firebase-ai` is an active dependency and `LumenAiRepository` calls Gemini by default, now optionally routed to a user-supplied OpenAI-compatible endpoint. Current version is `6.0` (`versionCode = 6`). Release builds currently have `isMinifyEnabled = false`, so the R8 claims describe an earlier configuration. Test counts below are historical. See `docs/VISION.md` and `README.md` for the current picture.


**Revision Date:** 2026-12-03  
**Project Identity:** `Luna.OsX` (`com.aistudio.lumenoffice.qrmkzv`)  
**Version:** `3.0` (`versionCode = 3`, `minSdk = 24`, `compileSdk = 36`, `targetSdk = 36`)  
**Scope:** Complete verified inventory of root configuration files, main Kotlin modules, Android resources, and unit/Robolectric/emulator test suites.

---

## 1. Root & Build Configuration Files

| Path | Role | Notes |
|---|---|---|
| `/metadata.json` | AI Studio project metadata | `name="Luna.OsX"`, preserves required platform capability entry |
| `/settings.gradle.kts` | Gradle settings | `rootProject.name = "Luna.OsX"`, single module `:app`, `RepositoriesMode.FAIL_ON_PROJECT_REPOS` |
| `/build.gradle.kts` | Root Gradle plugin declarations | AGP `9.1.1`, Compose compiler, KSP, Secrets Gradle Plugin, Google Services (all `apply false`) |
| `/gradle.properties` | Build & JVM flags | `-Xmx4g`, `org.gradle.parallel=true`, configuration cache enabled, `googleServices.missing.passthrough=true` |
| `/gradle/libs.versions.toml` | Version catalog | AGP `9.1.1`, Kotlin `2.2.10`, KSP `2.3.5`, Compose BOM `2024.09.00`, Firebase BOM `34.17.0` |
| `/app/build.gradle.kts` | App module build config | `applicationId="com.aistudio.lumenoffice.qrmkzv"`, `namespace="com.example"`, `minSdk=24`, `compileSdk=36`, `targetSdk=36`, unit test timeout `Duration.ofMinutes(10)`, `firebase-ai` commented out |
| `/app/proguard-rules.pro` | R8 / ProGuard keep rules | Keeps Firestore `com.example.data.model.**`, `kotlin.Metadata`, `-dontwarn` for errorprone/conscrypt/bouncycastle |
| `/app/google-services.json` | Firebase Android config | Present on disk (`google-services` plugin active) |
| `/app/src/main/AndroidManifest.xml` | Android app manifest | Least-privilege permissions, `.MainActivity`, `LunaDaemonService` (`dataSync`), `LunaIpcService` (`exported=false`) |
| `/firebase.json` | Firebase CLI configuration | Named database `ai-studio-android-lumen-3c026e5a-e887-424f-a1ad-ea233a27bfc9`, Auth emulator `127.0.0.1:9099`, Firestore emulator `127.0.0.1:8085` |
| `/firebase-blueprint.json` | Firestore schema blueprint | Documents 7 collections/subcollections (`UserWorkspace`, `LumenAddressClaim`, `LumenNode`, `NodePayload`, `NodeRevision`, `MailMessage`, `LumenContact`) |
| `/firestore.rules` | Cloud Firestore security rules | Strict `request.auth.uid == userId` isolation, field whitelisting, `@lumen.com` address claim & inbox delivery validation |
| `/firestore.test.js` | Node.js Firestore rules test suite | 9 `@firebase/rules-unit-testing` subtests targeting emulator `127.0.0.1:8085` |
| `/.env.example` | Environment template | Documents that zero Gemini/external API keys are needed |
| `/debug.keystore.base64` | Base64 debug keystore | Build signing fixture |
| `/README.md` | Repository documentation | Updated to match Gemini-free Luna Core, 94 capabilities, offline tools, hardened remote access & self-pentest |

---

## 2. Main Application Kotlin Source Files (`app/src/main/java/com/example/`)

**Total Main Kotlin Files:** **107 files** (**81,747 lines**) across 7 top-level packages.

### 2.1 Root Entry (`com.example`) — 1 file (148 lines)
- `MainActivity.kt` (148L): Single-Activity entry point (`enableEdgeToEdge()`, installs Firebase App Check via `configureAppCheck`, monitors `PowerManager` Battery Saver receiver, renders `AuthGateRoot` in `LumenTheme`).

### 2.2 Security (`com.example.security`) — 1 file (62 lines)
- `AppCheckHelper.kt` (62L): Installs `DebugAppCheckProviderFactory` (with KTX `prefs.edit` debug secret persistence) in `BuildConfig.DEBUG`, or `RecaptchaAppCheckProviderFactory` using direct `R.string.recaptcha_site_key` resource lookup in release builds.

### 2.3 Background Runtime & Daemon (`com.example.background`) — 6 files (2,755 lines)
- `BackgroundOperationModels.kt` (106L): Models for `BackgroundConfig`, `BackgroundJobRecord`, `BackgroundExecutionEntry`, `BackgroundSessionContext`, and `BackgroundRuntimeSnapshot`.
- `BackgroundOperationStore.kt` (440L): `AtomicFileStore`-backed JSON persistence (`background_state.json`) exposed as `StateFlow<BackgroundRuntimeSnapshot>`.
- `BackgroundOperationManager.kt` (806L): Process-wide singleton coordinating `WorkManager`, `LunaDaemonService`, `SystemServiceSupervisor`, `LunaIpcBus`, `DeviceHardwareMonitor`, `DeviceInteractionEngine`, `ExternalStorageBridge`, `LunaPluginManager`, `RemoteAccessManager`, `LocalMemoryStore`, `LumenOrderCoordinator`, `DiagnosticsAndRecoveryEngine`, and maintenance sweeps.
- `LunaBackgroundWorker.kt` (72L): `CoroutineWorker` executing scheduled sweeps (`executeMaintenanceSweep`) or unattended orders (`processPendingOrders`).
- `LunaDaemonService.kt` (255L): Android foreground service (`foregroundServiceType="dataSync"`) running periodic 60s sweeps, notification updates, and Android 14/15 `onTimeout` WorkManager handoff.
- `HeadlessCapabilityBridge.kt` (1,076L): Headless `CapabilityRuntimeBridge` enabling WorkManager, daemon loops, unattended orders, and remote gateway requests to execute capabilities without a mounted UI.

### 2.4 Capability System (`com.example.capabilities`) — 18 files (10,476 lines)
- `CapabilityModels.kt` (1,256L): Core types (`CapabilityDefinition`, `ParamSpec`, `CapabilityAnnotations`, `PreconditionRule`, `CapabilityResult`, `CapabilityChannel`, `CapabilityRuntimeBridge`, `DefaultBridgeLocalMemoryRegistry`, MCP JSON converters).
- `CapabilityRegistry.kt` (288L): Thread-safe central registry of all **94** capabilities; enforces schema validation, canonical default merging (`resolveCanonicalArgs`), `UnifiedAuthorizationAuthority`, preconditions, exception wrapping, and event telemetry.
- `BuiltinCapabilities.kt` (1,626L): Aggregates core definitions (22 defs: `fs.read_tree/read_file/write_file/delete_file`, `proc.*`, `plan.*`, `workspace.*`, `autonomous.*`) plus Extended, Coding/Diagnostics, Offline/Local, and Security Pentest modules.
- `ExtendedCapabilities.kt` (767L): `fs.*` extended (4), app editors (`doc.edit`, `sheet.edit`, `slides.edit`, `mail.list`, `mail.send`), `bg.*` (3), and `sys.status` (13 defs) plus sub-registries.
- `CodingAndDiagnosticsCapabilities.kt` (738L): `code.analyze`, `code.patch`, `code.refactor`, `code.eval_test`, `diag.self_check`, `diag.isolate`, `diag.repair` (7 defs).
- `OfflineLocalCapabilities.kt` (573L): `local.status`, `local.search`, `local.memory`, `local.export_bundle` (4 defs).
- `SecurityPentestCapabilities.kt` (162L): `sec.pentest_workspace`, `sec.pentest_remote_gateway`, `sec.pentest_app_posture` (3 defs).
- `DeviceInteractionCapabilities.kt` (550L): `device.*` (5 defs) and `order.*` (3 defs).
- `ExternalStorageCapabilities.kt` (500L): `ext.*` capabilities for local/SAF/USB/MTP storage (9 defs).
- `LunaControlCapabilities.kt` (647L): `ui.*`, `media.create_image`, `plugin.*`, and `remote.*` capabilities (11 defs).
- `LunaCoreCapabilities.kt` (390L): `core.*` multi-agent reasoning, resource collection, delegation, objective checkpoint/resume, and accountability explain capabilities (7 defs).
- `SystemOsCapabilities.kt` (444L): `sys.services`, `sys.service_control`, `ipc.*`, `hw.*`, and `diag.*` capabilities (10 defs).
- `DirectorCapabilityHarness.kt` (337L): Maps `AiScreenOperation` models into `CapabilityCall`s and invokes steps with optional cryptographic `ApprovalGrant`.
- `CapabilityCliAdapter.kt` (336L): Parses shell-like CLI strings into capability calls and formats structured JSON/text responses.
- `McpCapabilityServer.kt` (127L): JSON-RPC 2.0 MCP adapter exposing `initialize`, `tools/list`, and `tools/call` over `CapabilityRegistry`.
- `SandboxedExecutionBackend.kt` (1,168L): Allowlisted command parser (`ControlledRuntimePolicy`), isolated temp workspace jail (`SandboxedProcessManager`) with API-24-compatible process lifecycle helpers, resource bounds, and snapshot diff sync-back.
- `WorkspaceSnapshot.kt` (445L): Deterministic SHA-256 VFS snapshot capture, diffing, directory materialization, and restore (`WorkspaceSnapshotStore`).
- `OsEnvironmentStore.kt` (122L): Persisted OS environment variables (`os_env.json`) with reserved-key filtering for subprocesses.

### 2.5 OS Kernel & Device Subsystems (`com.example.os`) — 16 files (11,264 lines)
- `UnifiedAuthorizationAuthority.kt` (483L): Single enforcement point across all execution channels; issues/verifies canonical SHA-256 `ApprovalGrant`s, enforces `RemoteLeasePrincipal` & `PluginTrustPrincipal` isolation, blocks remote escalation into `sec.*`/`diag.repair`/`local.memory(clear)`, and manages global emergency revocation.
- `SystemServiceSupervisor.kt` (292L): Dependency-ordered service lifecycle registry, health probes, and auto-restart for 9 named OS services.
- `LunaIpcBus.kt` (364L): Persisted IPC envelope queue with monotonic sequence IDs, correlation IDs, ACK tracking, TTL expiration, and dead-letter handling.
- `LunaIpcService.kt` (214L): Private Android `Service` (`exported="false"`) wrapping `Messenger` IPC over `LunaIpcBus`.
- `DeviceHardwareMonitor.kt` (405L): Telemetry for battery, thermal, memory, storage, connectivity (`ConnectivityManager`), `DisplayManager` external displays, `InputManager` hardware keyboards, sensors, and haptics.
- `DeviceInteractionEngine.kt` (672L): Direct Android clipboard, notification channels/posts, `AudioManager` stream control, `TextToSpeech` voice synthesis, and external `Intent` launching (`url`, `dial`, `sms`, `settings`) with API 24-safe notification settings fallback.
- `DiagnosticsAndRecoveryEngine.kt` (331L): Uncaught exception crash marker persistence (`crash_marker.json`), `AtomicFileStore` workspace audits, orphan sandbox cleanup, IPC recovery, and diagnostic reports.
- `SelfDiagnosticRepairEngine.kt` (827L): Autonomous multi-layer health self-checks, fault isolation, and deterministic auto-repair across workspace, code, background, IPC, and atomic stores.
- `SecurityPentestEngine.kt` (479L): Self-scoped static security scanner (secrets, XSS, SQLi, cleartext URLs, traversal), loopback `RemoteAccessManager` self-probe suite, and multi-layer app security posture verifier.
- `LocalMemoryStore.kt` (149L): Atomic persistent key-value + tag offline memory store (`luna_local_memory/local_memory.json`).
- `LumenOrderCoordinator.kt` (958L): Persistent queue and multi-round headless execution engine for unattended user orders (`lumen_orders.json`), with startup crash reconciliation.
- `ExternalStorageBridge.kt` (1,545L): Unified external storage abstraction over app-external files, Android Storage Access Framework (`DocumentFile`/URIs), and USB mass-storage/MTP transports.
- `UsbExternalDrivers.kt` (848L): Low-level `UsbManager` SCSI Bulk-Only Transport (BOT) block driver (`ScsiUsbMassStorageVolume`) and Android MTP (`MtpDevice`) wrapper.
- `Fat32VolumeReader.kt` (951L): Pure-Kotlin FAT32 BPB, FAT table, cluster chain, LFN directory, read, write, mkdir, and delete implementation over raw 512-byte sectors.
- `LunaPluginManager.kt` (1,298L): Built-in declarative plugin catalog + workspace/HTTPS manifest parser (API 24-safe bounded streaming and Base64 decoding), ECDSA-SHA256 signature verifier, sandboxed step workflow runner, and plugin state persistence.
- `RemoteAccessManager.kt` (1,451L): Embedded HTTPS (`SSLServerSocket`) gateway with ephemeral RSA-2048 X.509 certificate (including LAN IPv4 SANs when bound on `0.0.0.0`), randomized 256-bit keystore passphrase, AES-256-GCM sealed pairing tokens (`version = 3` + v2 migration + `0600` file permissions), strict HTTP header/payload bounds (`400`/`413`/`431`), replay nonce window, takeover approval leases, and persisted emergency kill switch.

### 2.6 Data Layer (`com.example.data`) — 15 files (5,637 lines)
- `data/ai/LumenAiRepository.kt` (555L): Pure self-contained AI repository routing 100% through `LunaCoreIntelligence`, `LunaVisualSynthesizer`, and `OfflineHelpers` with zero Gemini API calls and `LunaModerationConfig` (`LunaModerationLevel.OFF`).
- `data/ai/LunaCoreIntelligence.kt` (703L): Self-contained streaming dialogue, context-grounded memory recall, deep NLU command planner, recovery replanner, and autonomous step planner.
- `data/ai/LunaVisualSynthesizer.kt` (591L): Self-contained procedural bitmap image generator and non-destructive Canvas/ColorMatrix image editor.
- `data/ai/OfflineHelpers.kt` (179L): Deterministic text summarization, grammar cleanup, email templates, slide outlines, and fallback heuristics.
- `data/auth/AuthHelper.kt` (198L): Jetpack `CredentialManager` (`GetSignInWithGoogleOption`) + Firebase Auth Google credential sign-in and sign-out.
- `data/firebase/FirestoreErrorHandler.kt` (61L): Maps `FirebaseFirestoreException` codes to human-readable diagnostics.
- `data/model/LumenModels.kt` (381L): Core domain models (`LumenNode`, `LumenSpace`, `MailMessage`, `LumenContact`, `ClipboardTrayItem`, `SlideDeck`, `SheetCell`, `UserProfile`).
- `data/persistence/AtomicFileStore.kt` (330L): Atomic temp-write + `.bak` backup fallback + SHA-256 verification utility for local JSON stores.
- `data/prefs/LumenPreferences.kt` (138L): Jetpack DataStore Preferences (`darkTheme`, `liteMode`, `focusMode`, `customLumenAddress`, `desktopPreviewEnabled`).
- `data/repository/WorkspaceRepository.kt` (124L): Storage interface for workspaces, nodes, payloads, revisions, messages, and contacts.
- `data/repository/LocalWorkspaceRepository.kt` (997L): Full in-memory + `AtomicFileStore`-backed implementation of `WorkspaceRepository` for Local Preview and offline execution.
- `data/repository/LumenRepository.kt` (1,301L): Cloud Firestore implementation of `WorkspaceRepository` with batched workspace seeding, split `/payload/current` + `/revisions`, real-time snapshot listeners, and `@lumen.com` cross-user inbox delivery.
- `data/service/UserProfileService.kt` (47L), `LocalUserProfileService.kt` (165L), `FirestoreUserProfileService.kt` (397L): Local and Firestore `@lumen.com` profile & handle claim services.

### 2.7 Domain Layer (`com.example.domain`) — 21 files (19,179 lines)
- `LumenCoreModels.kt` (555L), `DirectorCoordinator.kt` (919L), `AutonomousDirector.kt` (429L)
- `LunaCoreEngine.kt` (2,748L): 7 `SpecialistAgentRole`s, resource collector, intent/hypothesis reasoning, multi-agent orchestrator, and verification loops.
- `CodeIntelligenceEngine.kt` (3,029L): AST/lexical balance checker, complexity/smell analyzer, surgical patcher, refactoring templates, and sandbox script evaluator.
- `LunaChatHistoryStore.kt` (81L): Persistent conversation turn store (`luna_chat_history.json`).
- `LunaExecutionLedgerStore.kt` (658L): 7-field action accountability records and objective checkpoints (`luna_execution_ledger.json`).
- `DesktopModeState.kt` (286L): Multi-window state model (`DesktopWindow`, `DesktopSnapZone`, taskbar pinning).
- `WorkspaceTerminalEngine.kt` (4,440L), `TerminalAdvancedCommands.kt` (756L), `MiniReplEvaluator.kt` (708L).
- `FormulaEngine.kt` (675L), `RichTextModels.kt` (256L), `RichTextCodec.kt` (692L), `RichTextEditorController.kt` (1,119L), `HtmlSanitizer.kt` (239L), `LumenPackage.kt` (520L), `ContactShareHelper.kt` (160L), `BitmapUtils.kt` (363L), `VideoGeneratorUtils.kt` (226L), `LumenDefaults.kt` (427L).

### 2.8 UI Layer (`com.example.ui`) — 29 files (26,226 lines)
- **State & Host:** `LumenViewModel.kt` (8,623L), `LumenApp.kt` (1,693L).
- **Theme (`ui/theme/`):** `Color.kt` (47L), `Theme.kt` (278L), `Type.kt` (109L).
- **Components (`ui/components/`):** `LumenCoreOverlay.kt` (2,698L), `CapabilitiesInspectorDialog.kt` (1,816L), `LumenDialogs.kt` (1,479L), `LumenChrome.kt` (1,281L), `TerminalMultiPaneView.kt` (957L), `RichTextPaperCanvas.kt` (841L), `RichTextFormattingToolbar.kt` (771L), `LumenGlassPrimitives.kt` (325L), `LunaSyntheticHumanoid.kt` (302L), `CodeSyntaxHighlighter.kt` (140L).
- **Screens (`ui/screens/`):** `MailScreen.kt` (1,357L), `SystemActivityScreen.kt` (1,163L), `HomeScreen.kt` (811L), `SheetsScreen.kt` (767L), `MediaStudioScreen.kt` (752L), `CodeScreen.kt` (723L), `DocsScreen.kt` (709L), `SlidesScreen.kt` (688L), `FilesScreen.kt` (671L), `AuthScreen.kt` (323L).
- **Desktop (`ui/desktop/`):** `DesktopShellScreen.kt` (952L), `PhoneControllerScreen.kt` (900L), `ExternalDisplayPresentation.kt` (216L), `DesktopInputBridge.kt` (194L).

---

## 3. Android Resources (`app/src/main/res/`)

- **Drawables (`res/drawable/`):** `ic_launcher_background.xml`, `ic_launcher_foreground.xml`, `ic_lumen_launcher_1794542442137.jpg`, `img_epoch_horizon_bg.jpg`, `img_luna_core_emblem.jpg`
- **Bundled Fonts (`res/font/`):** `inter.ttf`, `jetbrains_mono.ttf`, `orbitron.ttf`, `space_grotesk.ttf`
- **Mipmaps:** `mipmap-anydpi-v26/ic_launcher.xml`, `ic_launcher_round.xml`, plus density PNGs (`mdpi`..`xxxhdpi`)
- **Values (`res/values/`):** `strings.xml` (40L), `colors.xml` (4L, cleaned of unused template entries), `themes.xml` (5L), `firebase_applet_config.xml` (4L, holds `recaptcha_site_key` & `firestore_database_id`)
- **XML (`res/xml/`):** `backup_rules.xml`, `data_extraction_rules.xml` (both explicitly exclude `luna_remote/`, `luna_plugins/`, `luna_ledger/`, `luna_director_journal/`, `luna_local_memory/`, `luna_orders/`, and App Check debug store prefs)
