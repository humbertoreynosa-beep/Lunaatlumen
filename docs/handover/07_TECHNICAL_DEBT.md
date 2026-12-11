# 07 — Technical Debt & Resolution Status: Luna.OsX

> **Superseded in part (2026-12-08).** This handover predates the refocus on an AI development environment. Where it says Luna is Gemini-free or that `firebase-ai` is disabled, the code disagrees: `firebase-ai` is an active dependency and `LumenAiRepository` calls Gemini by default, now optionally routed to a user-supplied OpenAI-compatible endpoint. Current version is `6.0` (`versionCode = 6`). Release builds currently have `isMinifyEnabled = false`, so the R8 claims describe an earlier configuration. Test counts below are historical. See `docs/VISION.md` and `README.md` for the current picture.


**Revision Date:** 2026-12-03  
**Overview:** Tracks all original baseline backlog items (showing what is now **RESOLVED**) alongside remaining architectural/modularization and physical-hardware notes.

---

## Resolved Items (Completed & Verified)

| ID | Original Issue | Resolution Implemented |
|---|---|---|
| **TD-01 (P0)** | `ApprovalGrant` digest mismatch (`APPROVAL_BINDING_MISMATCH`) on defaulted params | `AuthorizationPolicyEvaluator.grantForExecution` now calls `CapabilityRegistry.resolveCanonicalArgs(...)` before minting/storing SHA-256 grants (`DirectorCoordinator.kt`). |
| **TD-02 (P1)** | 8 Android Lint `[NewApi]` errors (`minSdk = 24`) | Fixed `auditLog.removeAt(lastIndex)` (`RemoteAccessManager`), bounded `ByteArrayOutputStream` stream reads & pure-Kotlin Base64 decoder (`LunaPluginManager`), and API-24 compat helpers for `Process` lifecycle (`SandboxedExecutionBackend`). `:app:lintDebug` now reports **0 errors**. |
| **TD-03 (P1)** | Bridged non-`CapabilityCall` ops passed `approvalGrant = null` | `LumenViewModel.executeCoreSteps` now resolves canonical args for `bridgeMapping` and passes verified `approvalGrant = grant` into `DirectorCapabilityHarness.invokeCapabilityStep`. |
| **TD-04 (P1)** | Plaintext `pairingToken` in `remote_access.json` & static TLS keystore passphrase | Upgraded `RemoteAccessManager` config schema to `v3` (`pairing_token_sealed` AES-256-GCM via `AndroidKeyStore` / `0600` `.luna_seal_key`), randomized 256-bit PKCS12 keystore passphrase, hardened HTTP header/body limits (`431`/`413`/`400`), added LAN IPv4 SAN support, and added backup exclusions in XML rules. |
| **TD-05 (P1)** | Unrestricted HTML preview `WebView` (`CodeScreen.kt`) | Locked down `WebView` with `domStorageEnabled = false`, `allowContentAccess = false`, `allowFileAccessFromFileURLs = false`, and a `WebViewClient` blocking all non-`about:`/`data:` requests (`403`). |
| **TD-06 (P1)** | `LunaSecurityHardeningTest` error-code precedence drift | Updated and expanded `LunaSecurityHardeningTest` to verify exact precedence, canonical coercion, HTTP framing limits, and AES-GCM token sealing. |
| **TD-08 (P1)** | Unfiltered `:app:testDebugUnitTest` hit 2-minute timeout | Raised `tasks.withType<Test>` timeout in `app/build.gradle.kts:150` from 2m to **10m** so full Robolectric runs succeed in a single invocation. |
| **TD-10 (P2)** | `AppCheckHelper` `getIdentifier` reflection, `apply()` lint, `AndroidManifest` redundant label, `DeviceInteractionEngine` `[InlinedApi]`/`[ObsoleteSdkInt]`, `ExternalStorageBridge` `[DefaultLocale]`, unused `colors.xml` | Resolved across `AppCheckHelper.kt`, `AndroidManifest.xml`, `DeviceInteractionEngine.kt`, `LunaDaemonService.kt`, `ExternalStorageBridge.kt`, and `colors.xml`. |
| **TD-11 (P2)** | External Gemini/Imagen cloud coupling | Removed active `firebase-ai` dependency (`LumenAiRepository` uses self-contained `LunaCoreIntelligence` & `LunaVisualSynthesizer` with `LunaModerationLevel.OFF`). |

---

## Remaining Open Engineering Notes (Non-Blocking)

### 1. Large Orchestration & UI Files (`P2 Maintainability`)
- Several long-lived files remain large (`LumenViewModel.kt` ~8,623L, `WorkspaceTerminalEngine.kt` ~4,440L, `CodeIntelligenceEngine.kt` ~3,029L, `LunaCoreEngine.kt` ~2,748L, `LumenCoreOverlay.kt` ~2,698L, `CapabilitiesInspectorDialog.kt` ~1,816L). Future refactors can extract ViewModel feature delegates (e.g., `DirectorDelegate`, `TerminalDelegate`, `RemoteDelegate`) cleanly without changing external APIs.

### 2. Unused Pre-Provisioned Catalog Entries (`P2 Housekeeping`)
- `gradle/libs.versions.toml` retains optional unused dependency declarations (e.g., `navigation-compose`, `room-*`, `retrofit`, `okhttp`, `moshi-*`, `camera-*`, `play-services-location`, `accompanist-permissions`), all properly commented out in `app/build.gradle.kts`.

### 3. Container-Gated Emulator & Hardware Coverage (`P2 Environment`)
- Live **Firebase Auth/Firestore Emulator** suites (`firestore.test.js` + `*RuleTest`) require running `firebase emulators:start` (`Auth :9099`, `Firestore :8085`).
- Physical **Android hardware / ADB / USB OTG SCSI/MTP**, interactive Credential Manager UI, `TextToSpeech` voice output, and `ExampleInstrumentedTest` require a real Android device or local GUI emulator.
