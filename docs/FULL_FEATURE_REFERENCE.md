> Historical feature reference. For current focus see `VISION.md`.

# Luna.OsX

> **A futuristic mobile operating environment for Docs, Sheets, Slides, Media, Code, Mail, External Storage, Phone Launching, and System Automation — powered by Gemini (Firebase AI Logic) and Luna Core.**

**Luna.OsX** (`com.aistudio.lumenoffice.qrmkzv`) unifies productivity, sandboxed development, phone browser/dialer/app control, offline autonomy, and local security auditing inside an adaptive **Liquid Glass** Jetpack Compose workspace. Conversational chat, structured action planning, and runtime image generation run through **Firebase AI Logic** (`gemini-4-hydrogen`, `gemini-3.5-flash-lite`, and `gemini-nano-banana-2.1`) protected by **Firebase App Check**, paired with **94 typed capabilities**, deterministic on-device fallbacks for offline utilities, cryptographic approval bindings, and verifiable outcomes.

---

## Key Highlights & Architecture

### 1. Ultra-Clear Liquid Glass & Synthetic Humanoid Interface
- **Adaptive Spatial Workspace (`LumenApp` & `LumenChrome`)**: Navigates seamlessly across nine workspaces — **Home (Luna + Synthetic Humanoid)**, **Activity (`SystemActivityScreen`)**, **Files**, **Docs**, **Sheets**, **Slides**, **Media**, **Mail**, and **Code** — via a bottom dynamic **Luna Orb** (swipe to switch space, tap for Floating Spatial Grid, long-press for Command Palette).
- **Calibrated Glass Tiers (`Theme.kt`, `LumenGlassPrimitives.kt`)**: Three translucency tiers (`STANDARD`, `CANVAS`, `ELEVATED`), specular catchlight rims (`specularTopSheen`), Dark / Light / Lite themes, and Android 12+ `RenderEffect` backdrop blur (`lumenBackdropBlur`).
- **Desktop Multi-Window Canvas (`ui/desktop/`)**: Overlapping & snapped floating windows, taskbar pinning, hardware keyboard support, and external display telemetry (`DesktopShellScreen`, `PhoneControllerScreen`).

### 2. Gemini via Firebase AI Logic + Luna Core Automation
- **Gemini Chat, Planning & Image Studio (`LumenAiRepository`)**: Integrates `Firebase.ai` (`gemini-4-hydrogen` + `ThinkingLevel.LOW` primary, `gemini-3.5-flash-lite` transient failover, `gemini-nano-banana-2.1` image synthesis/editing) configured with `HarmBlockThreshold.OFF` safety settings and secured via Firebase App Check (`AppCheckHelper`).
- **Clear Communication Port & Descriptive Tools (`HomeScreen`, `LumenCoreOverlay`)**: Features a dedicated **Talk to Luna** communication port on the welcome screen and an organized **Tools** drawer with Quick Phone Launchers (**Browser**, **Dialer**, **Settings**), plain-English names, and descriptions for every tool.
- **Phone Browser, Dialer & App Launching (`DeviceInteractionEngine`, `device.open`)**: Opens the default web browser, URLs, web searches, phone dialer/numbers (`ACTION_DIAL`), SMS, camera, maps, calculator, calendar, settings panels, and any installed launcher app via Play-compliant `<queries>` intents.
- **`LunaCoreIntelligence` & `LunaCoreEngine`**: Deterministic direct phone/workspace routing, local multi-role orchestration across **7 specialist roles**, parameter bounds enforcement, SHA-256 snapshot diffing, and persisted execution accountability (`LunaExecutionLedgerStore`).
- **`CodeIntelligenceEngine` & `SelfDiagnosticRepairEngine`**: Multi-language static code analysis, surgical multi-hunk patching, refactoring templates, sandboxed script evaluation, autonomous health self-checks, problem isolation, and verified repair (`code.*`, `diag.*`).

### 3. Offline & Local Autonomy Suite (`local.*` + `LocalMemoryStore`)
Designed to stay 100% functional without internet connectivity or Google Cloud access:
- **`local.status`**: Reports offline readiness, zero cloud AI dependency, moderation policy (`off`), workspace counts, persisted local memory count, and external primary mount availability.
- **`local.search`**: Full-text relevance-scored search across local Docs (HTML-stripped), Sheets, Slides, Code, Mail, and persistent local memory.
- **`local.memory`**: Durable atomic JSON key-value memory (`luna_local_memory/local_memory.json` via `AtomicFileStore`) with tags, query filtering, and crash-safe persistence across restarts.
- **`local.export_bundle`**: Exports and verifies SHA-256-checksummed `.lumen.json` offline workspace + memory snapshot bundles, optionally mirrored to `/AppExternal/`.

### 4. Hardened Remote Gateway & Defensive Self-Pentest Suite
- **Hardened Embedded HTTPS/MCP Gateway (`RemoteAccessManager`)**:
  - Persisted pairing tokens sealed at rest with **AES-256-GCM** (`AndroidKeyStore` alias `luna_remote_token_v1` with `0600` owner-only local seal fallback) and automatic migration from legacy plaintext v2 configs.
  - Ephemeral **RSA-2048 X.509** TLS listener with randomized 256-bit PKCS12 keystore passphrase, LAN IPv4 SAN support when bound on `0.0.0.0`, constant-time token verification (`MessageDigest.isEqual`), 60-second nonce replay protection, takeover lease approval gates, strict HTTP parser size/encoding limits (`400`/`413`/`431`), and local **Clear Lock** emergency kill-switch controls.
- **Authorized Self-Scoped Security & Pen-Test Suite (`SecurityPentestEngine` / `sec.*`)**:
  - `sec.pentest_workspace`: Static secret-leak scan, DOM XSS/eval check, SQL interpolation, cleartext HTTP, and path traversal checks across workspace files (masked previews).
  - `sec.pentest_remote_gateway`: Non-destructive loopback TLS, unauthenticated `401` check, replay rejection, and `403` remote self-approval probes against `RemoteAccessManager`.
  - `sec.pentest_app_posture`: End-to-end verification of `UnifiedAuthorizationAuthority` SHA-256 grant binding, plugin privilege isolation, AES-GCM token sealing, atomic store checksums, and MCP anti-escalation.

---

## Project Layout

```text
app/src/main/java/com/example/
├── MainActivity.kt                      # Single-activity host, App Check init, Battery Saver observer
├── security/
│   └── AppCheckHelper.kt                # Debug / reCAPTCHA Enterprise App Check configuration
├── background/                          # WorkManager worker, FGS Daemon, HeadlessCapabilityBridge
├── capabilities/                        # CapabilityRegistry (94 tools), CLI adapter, MCP JSON-RPC, Sandbox
│   ├── BuiltinCapabilities.kt           # Core fs.*, proc.*, plan.*, workspace.*, autonomous.* (22)
│   ├── ExtendedCapabilities.kt          # fs.* ext, doc/sheet/slides/mail, bg.*, sys.status (13)
│   ├── CodingAndDiagnosticsCapabilities.kt # code.*, diag.self_check/isolate/repair (7)
│   ├── OfflineLocalCapabilities.kt      # local.status/search/memory/export_bundle (4)
│   ├── SecurityPentestCapabilities.kt   # sec.pentest_workspace/remote_gateway/app_posture (3)
│   ├── SystemOsCapabilities.kt          # sys.*, ipc.*, hw.*, diag.* (10)
│   ├── DeviceInteractionCapabilities.kt # device.*, order.* (8)
│   ├── ExternalStorageCapabilities.kt   # ext.* over SAF, AppExternal & USB FAT32/MTP (9)
│   ├── LunaCoreCapabilities.kt          # core.* multi-agent orchestration & ledger (7)
│   └── LunaControlCapabilities.kt       # ui.*, media.create_image, plugin.*, remote.* (11)
├── os/                                  # Kernel services, Auth, IPC, FAT32/USB, Plugins, Remote HTTPS, Pentest
├── data/
│   ├── ai/                              # LumenAiRepository, LunaCoreIntelligence, LunaVisualSynthesizer, OfflineHelpers
│   ├── auth/                            # Jetpack CredentialManager Google Sign-In
│   ├── persistence/                     # AtomicFileStore (atomic tmp/.bak + SHA-256 integrity)
│   ├── prefs/                           # Jetpack DataStore Preferences
│   ├── repository/                      # Firestore (LumenRepository) & offline LocalWorkspaceRepository
│   └── service/                         # Firestore & Local user profile services
├── domain/                              # LunaCoreEngine, CodeIntelligenceEngine, DirectorCoordinator, Formula/RichText/Terminal
└── ui/                                  # LumenViewModel, LumenApp, screens/ (10), components/ (10), desktop/ (4), theme/ (3)
```

---

## Cloud Sync & Offline Preview Modes

- **Cloud Sync Mode (Optional)**: Uses Google Sign-In via Jetpack **Credential Manager** federated with **Firebase Authentication** and **Cloud Firestore** (`firestore.rules` enforces strict `request.auth.uid == userId` isolation and atomic `@lumen.com` handle reservation under `/lumenAddresses/{handle}`).
- **Offline Workspace & Local Utilities**: Users can choose **Try locally (no cloud sync)** from `AuthScreen` (`LocalWorkspaceRepository` + `LocalMemoryStore`) and run offline text/code/formula/memory/search/security tools (`local.*`, `OfflineHelpers`) without internet access.
- **No Gemini API Key in `.env`**: `firebase-ai` is enabled in `app/build.gradle.kts` and authenticates seamlessly through Firebase App Check (`AppCheckHelper`) with zero hardcoded or `.env` API keys required.

---

## Build, Lint & Verification Commands

Run from the repository root using system `gradle`:

```bash
# Assemble debug APK
gradle :app:assembleDebug --console=plain

# Run Android Lint (0 errors verified on minSdk 24 / compileSdk 36)
gradle :app:lintDebug --console=plain

# Verify Release R8 shrinking & pre-bundle compilation
gradle :app:buildReleasePreBundle --console=plain

# Run all offline JVM & Robolectric unit/Compose tests
gradle :app:testDebugUnitTest --console=plain
```

> **Firebase Emulator Security Rules Tests**: `LumenRepositoryRuleTest`, `FirestoreUserProfileServiceRuleTest`, and `node --test firestore.test.js` target local Firebase Auth (`127.0.0.1:9099`) and Firestore (`127.0.0.1:8085`) emulators (`firebase emulators:start --only auth,firestore`).
