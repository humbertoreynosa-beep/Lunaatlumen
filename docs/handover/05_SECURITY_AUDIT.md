# 05 — Security & Execution Integrity Audit: Luna.OsX

**Revision Date:** 2026-12-03  
**Scope:** End-to-end verification of `UnifiedAuthorizationAuthority`, cryptographic `ApprovalGrant` binding, `RemoteAccessManager` AES-256-GCM sealing & HTTP validation, `LunaPluginManager` signature verification, subprocess containment, WebView sandboxing, Firestore Rules, and self-scoped security pentest probes (`sec.*`).

---

## 1. Security Posture Summary

Every critical & high-priority security defect identified in the initial freeze audit (`TD-01` grant digest mismatch, `TD-03` bridged operation grant bypass, `TD-04` plaintext persisted remote token & static keystore passphrase, `TD-05` unrestricted preview WebView JS/network surface, and `TD-02` `[NewApi]` runtime compatibility errors) has been **resolved and verified** across code inspection, Android Lint (**0 errors**), and automated hardening tests.

---

## 2. Core Controls & Remediated Findings

### 2.1 `UnifiedAuthorizationAuthority` & Canonical Grant Binding
- **Resolved (`TD-01` & `TD-03`):**
  - `AuthorizationPolicyEvaluator.grantForExecution` (`DirectorCoordinator.kt`) resolves schema defaults via `CapabilityRegistry.resolveCanonicalArgs` before minting `ApprovalGrant` SHA-256 digests.
  - `LumenViewModel.executeCoreSteps` resolves bridged `mappingForOperation` calls canonically, retrieves the step's `ApprovalGrant`, verifies zero target/arg drift (`APPROVAL_BINDING_MISMATCH`), and forwards `approvalGrant = grant` to `DirectorCapabilityHarness.invokeCapabilityStep`.
- **Channel Isolation:**
  - **Global Emergency Kill (`EMERGENCY_REVOKED`):** Clears active grants and blocks all channels across process restarts until locally cleared (`RemoteAccessManager.clearEmergencyStop(localUserConfirmed = true)`). UI also exposes local **Clear Lock** controls inside `CapabilitiesInspectorDialog`.
  - **Remote / MCP Callers (`RemoteLeasePrincipal`):** Blocks `ui.*` (`REMOTE_UI_FORBIDDEN`) and `device.*`/`hw.*`/`ext.*` (`REMOTE_DEVICE_FORBIDDEN`) unless explicitly scoped; unconditionally blocks (`REMOTE_ESCALATION_BLOCKED`) `remote.*`, `plugin.install`/`manage`, `bg.schedule`/`control`, `order.submit`/`control`, `sys.service_control`, `proc.spawn`, `autonomous.start`/`control`, `core.execute_objective`/`delegate_agent`/`resume_objective`, `diag.repair`, `sec.*`, and destructive `local.memory(clear)`.
  - **Plugin Callers (`PluginTrustPrincipal`):** Enforces `PLUGIN_ALWAYS_BLOCKED` (including `sec.*`, `diag.repair`, `remote.*`, `proc.*`, `plugin.*`, `mail.send`, `device.*`), `PLUGIN_TRUSTED_EXTRA_CAPABILITIES`, and `local.memory(clear|delete)` isolation.

### 2.2 Hardened `RemoteAccessManager` (Config Schema v3)
- **AES-256-GCM Token Sealing (`TD-04` Resolved):**
  - Pairing tokens persisted to `filesDir/luna_remote/remote_access.json` are encrypted via **AES/GCM/NoPadding** using `AndroidKeyStore` alias `luna_remote_token_v1` (with owner-only `0600` `.luna_seal_key` fallback on pre-M / JVM environments).
  - Plaintext `pairing_token` is never written to `remote_access.json` (`pairing_token_sealed` only); legacy v2 configs automatically migrate to v3 and scrub plaintext tokens on load.
- **Ephemeral TLS & HTTP Hardening:**
  - RSA-2048 X.509 certificate generated per start with a randomized 256-bit CSPRNG PKCS12 keystore passphrase (`generateRandomKeystorePassword()`).
  - Enumerates local site-local LAN IPv4 addresses (`enumerateLocalLanIpv4Addresses()`) into certificate SAN extensions and pinned hostname verification when bound on `0.0.0.0`.
  - `readHttpHeader()` and `handleHttpClient()` strictly reject headers > 16 KB (`431 REMOTE_HEADER_TOO_LARGE`), malformed request lines (`400`), `Transfer-Encoding: chunked` (`400`), negative/non-numeric `Content-Length` (`400`), and request bodies > 512 KB (`413 REMOTE_PAYLOAD_TOO_LARGE`).

### 2.3 Android Backup & Transfer Exclusions
- `app/src/main/res/xml/backup_rules.xml` and `data_extraction_rules.xml` explicitly exclude `luna_remote/`, `luna_plugins/`, `luna_ledger/`, `luna_director_journal/`, `luna_local_memory/`, `luna_orders/`, and Firebase App Check debug token preferences from cloud backup and device-to-device transfers.

### 2.4 WebView Preview Isolation (`CodeScreen.kt` — `TD-05` Resolved)
- HTML preview `WebView` sets `allowFileAccess = false`, `allowContentAccess = false`, `domStorageEnabled = false`, disables file/universal URL access on API < 30, and attaches a strict `WebViewClient` blocking non-`about:`/`data:` navigations and returning HTTP `403` empty responses for any external subresource request in `shouldInterceptRequest`.

### 2.5 Self-Scoped Pen-Test & Posture Verification (`SecurityPentestEngine.kt`)
- Strictly authorized for self-inspection (workspace VFS files, loopback `RemoteAccessManager`, and on-device security controls):
  - `sec.pentest_workspace`: Detects hardcoded secrets (API keys, private keys, JWT/bearer tokens, passwords — masking values in reports), DOM XSS/`eval()`, SQL string concatenation, cleartext `http://` URLs, and path traversal sequences.
  - `sec.pentest_remote_gateway`: Non-destructive loopback probes validating cleartext TCP rejection on TLS listener, `401` rejection without valid token, replay nonce rejection, and `403` anti-self-approval enforcement.
  - `sec.pentest_app_posture`: Verifies cryptographic grant tampering rejection (`APPROVAL_BINDING_MISMATCH`), untrusted plugin privilege isolation, AES-GCM token sealing, atomic store checksum health, MCP anti-escalation, and workspace secret hygiene.

### 2.6 Subprocess Sandbox, USB/SAF, App Check & Firestore Rules
- **Subprocess Sandbox (`SandboxedExecutionBackend.kt`):** Allowlisted POSIX binaries only, shell/traversal/reserved-env blocking, resource limits, and API-24-compatible process lifecycle handling.
- **Scoped Storage:** Zero broad storage permissions (`READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, `MANAGE_EXTERNAL_STORAGE`, `READ_MEDIA_*` absent); uses SAF, `getExternalFilesDir`, and `UsbManager` user permission prompts.
- **App Check & Firestore Rules:** Direct `R.string.recaptcha_site_key` lookup in release, Jetpack `CredentialManager` Google Sign-In (`signInAnonymously()` never used), and zero-trust `firestore.rules` owner isolation (`request.auth.uid == userId`). *(Dynamic execution of `firestore.rules` remains gated on local Firebase Emulator availability.)*
