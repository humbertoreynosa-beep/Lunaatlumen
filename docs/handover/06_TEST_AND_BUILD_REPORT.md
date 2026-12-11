# 06 — Test & Build Report: Luna.OsX

> **Superseded in part (2026-12-08).** This handover predates the refocus on an AI development environment. Where it says Luna is Gemini-free or that `firebase-ai` is disabled, the code disagrees: `firebase-ai` is an active dependency and `LumenAiRepository` calls Gemini by default, now optionally routed to a user-supplied OpenAI-compatible endpoint. Current version is `6.0` (`versionCode = 6`). Release builds currently have `isMinifyEnabled = false`, so the R8 claims describe an earlier configuration. Test counts below are historical. See `docs/VISION.md` and `README.md` for the current picture.


**Revision Date:** 2026-12-03  
**Project Name:** `Luna.OsX` (`com.aistudio.lumenoffice.qrmkzv`)  
**Verification Scope:** Full Debug & Release R8 builds, Android Lint (`minSdk = 24`, `compileSdk = 36`), and all **35** Kotlin unit & Robolectric test classes (**149** `@Test` cases) executed directly against the final upgraded codebase.

---

## 1. Build & Lint Verification Summary

| Command | Result | Duration & Verified Output |
|---|---|---|
| `compile_applet` (debug compilation) | **PASSED** | Main Kotlin, Compose compiler, KSP, resources, and manifest compile cleanly. |
| `gradle :app:lintDebug --console=plain` | **PASSED** | `2m 46s` — **0 Errors**, 150 Warnings across `minSdk = 24` / `compileSdk = 36`. All 8 prior `[NewApi]` errors eliminated. |
| `gradle :app:buildReleasePreBundle --console=plain` | **PASSED** | `4m 24s` (36 tasks) — Release Kotlin compilation, ProGuard/R8 (`:app:minifyReleaseWithR8`), and resource shrinking succeeded cleanly. *(Full signed `:app:assembleRelease` / `:app:bundleRelease` requires release keystore env vars `KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`.)* |

---

## 2. Android Lint Verification (`:app:lintDebug`)

**Report Path:** `app/build/intermediates/lint_intermediate_text_report/debug/lintReportDebug/lint-results-debug.txt`

- **Errors:** **0** (all prior API 26/33/35 `[NewApi]` violations fixed via API-24-compatible helpers in `LunaPluginManager`, `RemoteAccessManager`, `SandboxedExecutionBackend`, `DeviceInteractionEngine`, `LunaDaemonService`, and `ExternalStorageBridge`).
- **Warnings:** **150** (informational dependency version notices, `UseKtx`, launcher shape/location hints; zero functional or Play policy blockers).
- **Fixed Security & Hygiene Warnings:** Direct `R.string.recaptcha_site_key` resource lookup in `AppCheckHelper`, KTX `prefs.edit`, `Locale.US` explicit formatting in `CodeScreen` & `ExternalStorageBridge`, locked-down `WebView` preview in `CodeScreen`, removed redundant activity label in `AndroidManifest.xml`, and pruned unused colors in `res/values/colors.xml`.

---

## 3. Unit & Robolectric Test Results (149 `@Test` Methods Across 35 Classes)

Unit test timeout in `app/build.gradle.kts` is configured to `Duration.ofMinutes(10)` so the complete unfiltered suite executes reliably in a single Gradle invocation (`gradle :app:testDebugUnitTest --continue --console=plain`).

### 3.1 Aggregate Test Counts

| Scope | Classes | Total `@Test` | Passed | Failed | Skipped | Status |
|---|---|---|---|---|---|---|
| **Offline JVM & Robolectric Suites** | **33** | **140** | **140** | **0** | **0** | **100% PASSED** |
| **Firebase Emulator Rule Suites (`*RuleTest`)** | 2 | 9 | 0 | 9 | 0 | **Blocked by Container Environment** (`Connection refused` on `127.0.0.1:8085` / `9099`; requires `firebase emulators:start --only auth,firestore`) |
| **Total Executed via Gradle (`:app:testDebugUnitTest`)** | **35** | **149** | **140** | **9** | **0** | **140/140 offline tests pass** |
| Node.js Firestore Rules (`firestore.test.js`) | — | 9 | — | — | — | Requires live Firestore Emulator on `127.0.0.1:8085` |
| Android Instrumented (`ExampleInstrumentedTest`) | 1 | 1 | — | — | — | Requires device / ADB (unavailable in container) |

### 3.2 Complete 35-Suite Execution Ledger

#### A. Pure Domain, AI Core, Terminal, Rich Text & Workspace (`56 / 56 Passed`)
| Test Class | `@Test` | Passed | Failed |
|---|---|---|---|
| `com.example.ExampleUnitTest` | 1 | 1 | 0 |
| `com.example.ExampleRobolectricTest` | 1 | 1 | 0 |
| `com.example.data.ai.LunaConversationAndMediaTest` | 4 | 4 | 0 |
| `com.example.data.repository.LocalWorkspaceRepositoryTest` | 1 | 1 | 0 |
| `com.example.data.service.LocalUserProfileServiceTest` | 2 | 2 | 0 |
| `com.example.domain.AiAgentAndContactShareTest` | 5 | 5 | 0 |
| `com.example.domain.DesktopModeTest` | 5 | 5 | 0 |
| `com.example.domain.FormulaAndPackageTest` | 8 | 8 | 0 |
| `com.example.domain.LunaCoreMultiAgentTest` | 3 | 3 | 0 |
| `com.example.domain.RichTextEditorTest` | 3 | 3 | 0 |
| `com.example.domain.WorkspaceTerminalEngineTest` | 5 | 5 | 0 |
| `com.example.domain.DirectorCodingAndSelfRepairTest` | 6 | 6 | 0 |
| `com.example.domain.DirectorLoopAndRecoveryTest` | 6 | 6 | 0 |
| `com.example.domain.AutonomousOperationTest` | 6 | 6 | 0 |

#### B. Capabilities, Background, OS Kernel, Security Hardening & Offline/Pentest (`52 / 52 Passed`)
| Test Class | `@Test` | Passed | Failed |
|---|---|---|---|
| `com.example.background.PersistentBackgroundOperationTest` | 3 | 3 | 0 |
| `com.example.capabilities.CapabilitiesArchitectureTest` | 10 | 10 | 0 |
| `com.example.capabilities.LunaUiPluginRemoteControlTest` | 4 | 4 | 0 |
| `com.example.capabilities.UnifiedOsCapabilitiesTest` | 3 | 3 | 0 |
| `com.example.os.DeviceInteractionAndUnattendedOrderTest` | 4 | 4 | 0 |
| `com.example.os.ExternalStorageAndAdvancedTerminalTest` | 3 | 3 | 0 |
| `com.example.os.HardwareAndRecoveryDiagnosticsTest` | 3 | 3 | 0 |
| `com.example.os.LunaSecurityHardeningTest` | 9 | 9 | 0 |
| `com.example.os.ReliabilityAndAccountabilityTest` | 5 | 5 | 0 |
| `com.example.os.SecurityPentestAndOfflineCapabilitiesTest` | 3 | 3 | 0 |
| `com.example.os.SystemOsLifecycleAndIpcTest` | 5 | 5 | 0 |

#### C. Jetpack Compose UI & Auth Gate (`32 / 32 Passed`)
| Test Class | `@Test` | Passed | Failed |
|---|---|---|---|
| `com.example.ui.CapabilitiesInspectorComposeTest` | 1 | 1 | 0 |
| `com.example.ui.CodeTerminalAndHudComposeTest` | 4 | 4 | 0 |
| `com.example.ui.DesktopModeComposeTest` | 3 | 3 | 0 |
| `com.example.ui.GlassPrimitivesComposeTest` | 4 | 4 | 0 |
| `com.example.ui.GoogleSignInAuthTest` | 5 | 5 | 0 |
| `com.example.ui.LumenCoreOverlayComposeTest` | 6 | 6 | 0 |
| `com.example.ui.LunaUpgradeFeaturesTest` | 5 | 5 | 0 |
| `com.example.ui.SystemActivityAndAdaptiveComposeTest` | 4 | 4 | 0 |

#### D. Firebase Emulator Security Rule Suites (`0 / 9` — Local Emulator Required)
| Test Class | `@Test` | Passed | Failed | Cause |
|---|---|---|---|---|
| `com.example.data.repository.LumenRepositoryRuleTest` | 6 | 0 | 6 | `FirebaseException: Connection refused (connect failed)` (`127.0.0.1:8085` / `9099` unavailable) |
| `com.example.data.service.FirestoreUserProfileServiceRuleTest` | 3 | 0 | 3 | `FirebaseException: Connection refused (connect failed)` (`127.0.0.1:8085` / `9099` unavailable) |

*(Total verification check: `56 + 52 + 32 = 140` offline tests passed across `14 + 11 + 8 = 33` classes; `+ 9` emulator rule tests across `2` classes = `149` total `@Test`s across `35` classes.)*

---

## 4. Environment Boundaries (Not Verifiable Headlessly)

1. **Firebase Auth & Firestore Emulator Suites (`18` total subtests across `*RuleTest` & `firestore.test.js`):** Require running `firebase emulators:start --only auth,firestore` alongside tests.
2. **Physical Device / Streaming Emulator Interactions:** Live Google Sign-In (`CredentialManager`), `SurfaceSyncGroup` visual compositor frames, physical USB OTG SCSI/MTP drives, SAF system picker URIs, Android 14/15 `LunaDaemonService.onTimeout`, hardware TTS playback, and `ExampleInstrumentedTest` (no ADB/emulator in build container).
3. **Signed Play Store Distribution Artifacts:** Signing `:app:bundleRelease` / `:app:assembleRelease` requires providing upload keystore credentials via CI/owner environment variables.
