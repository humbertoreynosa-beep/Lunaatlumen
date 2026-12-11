# 09 — Owner Reproduction & Maintenance Guide: Luna.OsX

**Revision Date:** 2026-12-03  
**Purpose:** Instructions for building, linting, running automated tests, and configuring Firebase services for **Luna.OsX**.

---

## 1. Toolchain Prerequisites

1. **JDK:** JDK 17 or JDK 21 (project compiles Java 11 bytecode with AGP `9.1.1` / Kotlin `2.2.10`).
2. **Android SDK:** Platforms SDK `36` (`compileSdk = 36`, `targetSdk = 36`, `minSdk = 24`).
3. **Gradle:** System `gradle` command matching root project configuration.
4. **Optional Firebase Emulator Tooling (for Security Rules Suites only):** Node.js v18+ + `firebase-tools` (`firebase emulators:start --only auth,firestore`).

---

## 2. Building & Verifying Locally

1. **Android SDK Path:** Ensure `ANDROID_SDK_ROOT` is exported in your environment (or configure a local gitignored `sdk.dir` outside AI Studio).
2. **Debug Keystore:** Built with `signingConfigs.debugConfig` referencing `${rootDir}/debug.keystore` (`debug.keystore.base64`).
3. **CLI Commands:**
   ```bash
   # Assemble debug APK
   gradle :app:assembleDebug --console=plain

   # Verify Android Lint (0 fatal errors)
   gradle :app:lintDebug --console=plain

   # Verify Release R8 shrinking & pre-bundle compilation
   gradle :app:buildReleasePreBundle --console=plain

   # Run full offline JVM + Robolectric + Compose UI test suite (10m timeout configured)
   gradle :app:testDebugUnitTest --console=plain
   ```
4. **Building a Signed Release Bundle (`bundleRelease`):**
   ```bash
   export KEYSTORE_PATH=/path/to/my-upload-key.jks
   export STORE_PASSWORD='***'
   export KEY_PASSWORD='***'
   gradle :app:bundleRelease --console=plain
   ```

---

## 3. Cloud Sync (Optional) & Emulator Security Rules

- **Offline Mode Ready Out-of-Box:** Because Luna Core (`LunaCoreIntelligence` + `LunaVisualSynthesizer`) and local storage (`LocalWorkspaceRepository` + `LocalMemoryStore`) operate 100% locally without Gemini or Firebase AI Logic, offline builds & Local Preview require no API keys or `.env` configuration.
- **Google Sign-In & Firestore Sync:** Register your Android app SHA-1/SHA-256 and Web OAuth Client ID in Firebase Console for `com.aistudio.lumenoffice.qrmkzv`, place `app/google-services.json`, deploy `firestore.rules` (`firebase deploy --only firestore:rules`), and enable Google provider + App Check (Debug secret or reCAPTCHA Enterprise `recaptcha_site_key`).
- **Running Firestore Rule Tests Against Emulators:**
  ```bash
  firebase emulators:start --only auth,firestore
  node --test firestore.test.js
  gradle :app:testDebugUnitTest \
    --tests "com.example.data.repository.LumenRepositoryRuleTest" \
    --tests "com.example.data.service.FirestoreUserProfileServiceRuleTest"
  ```
