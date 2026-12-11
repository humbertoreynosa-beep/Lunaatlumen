# 08 — Configuration & Dependencies: Luna.OsX

> **Superseded in part (2026-12-08).** This handover predates the refocus on an AI development environment. Where it says Luna is Gemini-free or that `firebase-ai` is disabled, the code disagrees: `firebase-ai` is an active dependency and `LumenAiRepository` calls Gemini by default, now optionally routed to a user-supplied OpenAI-compatible endpoint. Current version is `6.0` (`versionCode = 6`). Release builds currently have `isMinifyEnabled = false`, so the R8 claims describe an earlier configuration. Test counts below are historical. See `docs/VISION.md` and `README.md` for the current picture.


**Revision Date:** 2026-12-03

---

## 1. Gradle Toolchain, SDK & Build Variants

- **Build Tooling (`gradle/libs.versions.toml`):**
  - Android Gradle Plugin (`agp`): `9.1.1`
  - Kotlin: `2.2.10` (`org.jetbrains.kotlin.plugin.compose`)
  - KSP: `2.3.5` (no active KSP processors currently enabled)
  - Secrets Gradle Plugin: `2.0.1`
  - Google Services Plugin: `4.5.0` (`MissingGoogleServicesStrategy.WARN`)
- **Project Identity & SDK (`app/build.gradle.kts` & `settings.gradle.kts`):**
  - `rootProject.name`: `"Luna.OsX"` (single module `:app`)
  - `applicationId`: `"com.aistudio.lumenoffice.qrmkzv"`
  - `namespace`: `"com.example"`
  - `compileSdk`: `36` (`minorApiLevel = 1`), `targetSdk`: `36`, `minSdk`: `24`
  - `versionCode`: `3`, `versionName`: `"3.0"`
  - Java compatibility: `VERSION_11`
  - Unit Test Timeout (`tasks.withType<Test>`): **`Duration.ofMinutes(10)`**
- **Gradle Runtime Settings (`gradle.properties`):**
  - `org.gradle.jvmargs=-Xmx4g -Dfile.encoding=UTF-8`
  - Parallel build, build cache, configuration cache enabled (`workers.max = 4`)
  - `android.nonTransitiveRClass=true`, `googleServices.missing.passthrough=true`

### Signing & Build Types
- **`debug`:** Signed via `signingConfigs.debugConfig` using `${rootDir}/debug.keystore`.
- **`release`:** `isMinifyEnabled = true`, `isShrinkResources = true`, `isCrunchPngs = false`, ProGuard rules `proguard-android-optimize.txt` + `app/proguard-rules.pro`; reads `KEYSTORE_PATH` (default `${rootDir}/my-upload-key.jks`), `STORE_PASSWORD`, `keyAlias = "upload"`, `KEY_PASSWORD`.

---

## 2. Active vs. Disabled Dependencies (`app/build.gradle.kts`)

### Active `implementation` Dependencies
- **Compose BOM (`2024.09.00`):** `ui`, `ui-graphics`, `ui-tooling-preview`, `material3`, `material-icons-core`, `material-icons-extended`
- **AndroidX Core & Lifecycle:** `core-ktx` (`1.18.0`), `activity-compose` (`1.10.1`), `lifecycle-runtime-ktx` (`2.8.7`), `lifecycle-viewmodel-compose` (`2.8.7`), `lifecycle-runtime-compose` (`2.8.7`), `datastore-preferences` (`1.1.7`), `profileinstaller` (`1.4.1`), `work-runtime-ktx` (`2.10.0`)
- **Firebase BOM (`34.17.0`):** `firebase-firestore`, `firebase-auth`, `firebase-appcheck-recaptcha`, `firebase-appcheck-debug` *(Note: `firebase-ai` is intentionally commented out because Luna Core is 100% self-contained and Gemini-free.)*
- **Identity / Auth:** `androidx.credentials` (`1.5.0`), `credentials-play-services-auth` (`1.5.0`), `googleid` (`1.1.1`)
- **Media & Concurrency:** `coil-compose` (`2.7.0`), `kotlinx-coroutines-android` (`1.10.2`), `kotlinx-coroutines-core` (`1.10.2`)

### Active `testImplementation` & `androidTestImplementation` Dependencies
- **Unit / Robolectric:** `junit` (`4.13.2`), `androidx.test:core` (`1.6.1`), `androidx.test.ext:junit` (`1.3.0`), `kotlinx-coroutines-test` (`1.10.2`), `robolectric` (`4.16.1`), `androidx-work-testing` (`2.10.0`), `androidx-compose-ui-test-junit4`
- **Instrumented / Debug:** `androidx.espresso:espresso-core` (`3.7.0`), `androidx.test:runner` (`1.6.2`), `androidx-compose-ui-test-manifest`, `androidx-compose-ui-tooling`

---

## 3. AndroidManifest Permissions, Components & Backup Exclusions

- **`app/src/main/AndroidManifest.xml`:**
  - **Permissions:** `INTERNET`, `ACCESS_NETWORK_STATE`, `VIBRATE`, `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`.
  - **Hardware Features:** `<uses-feature android:name="android.hardware.usb.host" android:required="false" />`.
  - **Components:** `.MainActivity` (`exported="true"`), `LunaDaemonService` (`exported="false"`, `dataSync`), `LunaIpcService` (`exported="false"`).
- **Backup & Device Transfer Rules (`res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml`):**
  - Exclude sensitive app-private runtime directories (`luna_remote/`, `luna_plugins/`, `luna_ledger/`, `luna_director_journal/`, `luna_local_memory/`, `luna_orders/`) and App Check debug token preferences.

---

## 4. Firebase, App Check & Offline Operation

- **Google Services (`app/google-services.json`):** Configured for `com.aistudio.lumenoffice.qrmkzv`.
- **Firestore & App Check (`res/values/firebase_applet_config.xml`):** Holds `firestore_database_id` (`ai-studio-android-lumen-3c026e5a-e887-424f-a1ad-ea233a27bfc9`) and `recaptcha_site_key` (referenced directly via `R.string.recaptcha_site_key` in `AppCheckHelper.kt`).
- **Offline Preview Mode:** Supported end-to-end without Firebase sign-in or network access via `LocalWorkspaceRepository`, `LocalUserProfileService`, `LocalMemoryStore`, `LunaCoreIntelligence`, and `LunaVisualSynthesizer`.
