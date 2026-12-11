package com.example.os

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityInvocationContext
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.CapabilityRuntimeBridge
import com.example.capabilities.McpCapabilityServer
import com.example.capabilities.jsonObjectToMap
import com.example.capabilities.mapToJsonObject
import com.example.data.persistence.AtomicFileStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import kotlin.math.abs

enum class RemoteSessionStatus(val wire: String) {
    NONE("none"),
    PENDING_APPROVAL("pending_approval"),
    ACTIVE("active"),
    DENIED("denied"),
    REVOKED("revoked"),
    EXPIRED("expired")
}

data class RemoteControlSession(
    val sessionId: String,
    val controllerName: String,
    val reason: String,
    val status: RemoteSessionStatus,
    val allowUiControl: Boolean = true,
    val allowDeviceControl: Boolean = true,
    val createdAtMs: Long = System.currentTimeMillis(),
    val approvedAtMs: Long? = null,
    val leaseExpiresAtMs: Long = System.currentTimeMillis() + 15 * 60_000L,
    val lastCommandAtMs: Long? = null,
    val commandsExecuted: Int = 0
) {
    fun effectiveStatus(now: Long = System.currentTimeMillis()): RemoteSessionStatus {
        return if (status == RemoteSessionStatus.ACTIVE && now > leaseExpiresAtMs) {
            RemoteSessionStatus.EXPIRED
        } else status
    }

    fun toMap(now: Long = System.currentTimeMillis()): Map<String, Any?> = mapOf(
        "session_id" to sessionId,
        "controller_name" to controllerName,
        "reason" to reason,
        "status" to effectiveStatus(now).wire,
        "allow_ui_control" to allowUiControl,
        "allow_device_control" to allowDeviceControl,
        "created_at_ms" to createdAtMs,
        "approved_at_ms" to approvedAtMs,
        "lease_expires_at_ms" to leaseExpiresAtMs,
        "last_command_at_ms" to lastCommandAtMs,
        "commands_executed" to commandsExecuted
    )
}

data class RemoteAuditEntry(
    val id: String,
    val timestampMs: Long,
    val source: String,
    val action: String,
    val ok: Boolean,
    val detail: String
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "timestamp_ms" to timestampMs,
        "source" to source,
        "action" to action,
        "ok" to ok,
        "detail" to detail
    )
}

data class RemoteAccessSnapshot(
    val serverRunning: Boolean = false,
    val bindHost: String = "127.0.0.1",
    val port: Int = 0,
    val bindUrl: String = "",
    val pairingTokenHint: String = "",
    val tokenEpoch: Long = 1L,
    val tlsCertSha256: String = "",
    val emergencyStopped: Boolean = false,
    val activeSession: RemoteControlSession? = null,
    val recentAudit: List<RemoteAuditEntry> = emptyList()
) {
    fun toMap(): Map<String, Any?> {
        val now = System.currentTimeMillis()
        val effSession = activeSession?.toMap(now)
        val isActiveControl = activeSession?.effectiveStatus(now) == RemoteSessionStatus.ACTIVE && !emergencyStopped
        return mapOf(
            "server_running" to serverRunning,
            "bind_host" to bindHost,
            "port" to port,
            "bind_url" to bindUrl,
            "tls_enabled" to true,
            "tls_cert_sha256" to tlsCertSha256,
            "pairing_token_hint" to pairingTokenHint,
            "token_epoch" to tokenEpoch,
            "emergency_stopped" to emergencyStopped,
            "remote_control_active" to isActiveControl,
            "session_status" to (activeSession?.effectiveStatus(now)?.wire ?: RemoteSessionStatus.NONE.wire),
            "active_session" to effSession,
            "audit_count" to recentAudit.size,
            "recent_audit" to recentAudit.map { it.toMap() }
        )
    }
}

/**
 * Hardened embedded HTTPS + JSON-RPC/MCP remote access gateway for Luna.OsX:
 *  - Mutual/pinned TLS (`SSLServerSocket` over self-signed RSA-2048 X.509 v3 certificate) — rejects
 *    unencrypted HTTP connections during handshake before reading bearer credentials.
 *  - Epoch-scoped replay protection (`X-Luna-Timestamp` within +/-60s and single-use `X-Luna-Nonce`).
 *  - Token rotation invalidates prior credentials, replay window, and active/pending sessions immediately.
 *  - Persisted emergency kill-switch (`remote_access.json`) survives restarts and synchronizes with
 *    [UnifiedAuthorizationAuthority] across every execution channel.
 *  - Remote clients cannot self-approve sessions, mutate server tokens, or escalate outside lease scopes.
 */
class RemoteAccessManager(
    private val storageDir: File,
    private val bridgeProvider: () -> CapabilityRuntimeBridge
) {
    private val configFile: File
        get() = File(storageDir.apply { mkdirs() }, "remote_access.json")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val auditLog = mutableListOf<RemoteAuditEntry>()
    private val seenNonces = ConcurrentHashMap<String, Long>()

    @Volatile
    private var serverSocket: SSLServerSocket? = null
    @Volatile
    private var acceptJob: Job? = null
    @Volatile
    private var pairingToken: String = ""
    @Volatile
    private var tokenEpoch: Long = 1L
    @Volatile
    private var emergencyStopped: Boolean = false
    @Volatile
    private var activeSession: RemoteControlSession? = null
    @Volatile
    private var bindHost: String = "127.0.0.1"
    @Volatile
    private var boundPort: Int = 0

    private data class TlsIdentity(
        val serverSslContext: SSLContext,
        val clientSslContext: SSLContext,
        val certificate: X509Certificate,
        val certSha256: String
    )

    private val tlsIdentityLazy = lazy { buildEphemeralTlsIdentity() }
    private val tlsIdentity: TlsIdentity get() = tlsIdentityLazy.value

    private val _state = MutableStateFlow(RemoteAccessSnapshot())
    val state: StateFlow<RemoteAccessSnapshot> = _state.asStateFlow()

    init {
        loadOrInitConfig()
    }

    fun createPinnedSslContext(): SSLContext = tlsIdentity.clientSslContext

    fun pinnedHostnameVerifier(): HostnameVerifier = HostnameVerifier { hostname, _ ->
        val clean = hostname.trim()
        clean.equals("127.0.0.1", ignoreCase = true) ||
            clean.equals("localhost", ignoreCase = true) ||
            clean.equals("0.0.0.0", ignoreCase = true) ||
            clean.equals(bindHost, ignoreCase = true) ||
            (bindHost == "0.0.0.0" && enumerateLocalLanIpv4Addresses().any { it.hostAddress == clean })
    }

    fun securityPostureSummary(): Map<String, Any?> = synchronized(lock) {
        val rawText = runCatching { configFile.takeIf { it.exists() }?.readText() }.getOrNull().orEmpty()
        val rawObj = if (rawText.isNotBlank()) runCatching { JSONObject(rawText) }.getOrNull() else null
        mapOf(
            "server_running" to (serverSocket != null && acceptJob?.isActive == true && boundPort > 0),
            "bind_host" to bindHost,
            "port" to boundPort,
            "tls_enforced" to true,
            "tls_cert_sha256" to if (tlsIdentityLazy.isInitialized()) tlsIdentity.certSha256 else "",
            "token_sealed_on_disk" to (rawObj?.has("pairing_token_sealed") == true && !rawObj.has("pairing_token")),
            "config_exists" to configFile.exists(),
            "emergency_stopped" to emergencyStopped,
            "token_epoch" to tokenEpoch,
            "replay_nonces_tracked" to seenNonces.size,
            "lan_ipv4_san_count" to enumerateLocalLanIpv4Addresses().size,
            "audit_count" to auditLog.size
        )
    }

    fun statusSnapshot(includeSecretToken: Boolean = false): Map<String, Any?> {
        val snap = synchronized(lock) { buildSnapshotLocked() }
        val base = snap.toMap().toMutableMap()
        base["ok"] = true
        if (includeSecretToken) {
            base["pairing_token"] = pairingToken
        }
        return base
    }

    fun currentLeasePrincipal(): RemoteLeasePrincipal? = synchronized(lock) {
        val cur = activeSession ?: return@synchronized null
        if (emergencyStopped || cur.effectiveStatus() != RemoteSessionStatus.ACTIVE) return@synchronized null
        buildLeasePrincipalLocked(cur)
    }

    fun startServer(port: Int = 0, host: String = "127.0.0.1"): Map<String, Any?> {
        synchronized(lock) {
            if (serverSocket != null && acceptJob?.isActive == true && boundPort > 0) {
                return statusSnapshot(includeSecretToken = true) + mapOf(
                    "summary" to "Remote TLS access server already listening at https://$bindHost:$boundPort"
                )
            }
            val safeHost = if (host == "0.0.0.0" || host == "127.0.0.1" || host == "localhost") host else "127.0.0.1"
            val requestedPort = if (port <= 0) 0 else port.coerceIn(1024, 65535)
            val ss = try {
                (tlsIdentity.serverSslContext.serverSocketFactory
                    .createServerSocket(requestedPort, 16, InetAddress.getByName(safeHost)) as SSLServerSocket).apply {
                    enabledProtocols = supportedProtocols
                        .filter { it == "TLSv1.3" || it == "TLSv1.2" }
                        .toTypedArray()
                        .ifEmpty { enabledProtocols }
                }
            } catch (e: Exception) {
                return mapOf(
                    "ok" to false,
                    "error_code" to "REMOTE_BIND_FAILED",
                    "error_message" to (e.message ?: "Failed to bind TLS port $requestedPort on $safeHost")
                )
            }
            serverSocket = ss
            bindHost = safeHost
            boundPort = ss.localPort
            // Preserve persisted emergencyStopped state across startServer() / restarts
            if (emergencyStopped) {
                UnifiedAuthorizationAuthority.setEmergencyRevoked(true, "Persisted emergency stop active")
            }
            appendAuditLocked("local", "server.start", true, "Listening on https://$bindHost:$boundPort (emergency_stopped=$emergencyStopped)")
            publishLocked()

            acceptJob = scope.launch {
                while (isActive && !ss.isClosed) {
                    val client = try {
                        ss.accept()
                    } catch (_: Exception) {
                        break
                    }
                    launch {
                        handleHttpClient(client)
                    }
                }
            }
            return statusSnapshot(includeSecretToken = true) + mapOf(
                "summary" to "Remote HTTPS access server listening on https://$bindHost:$boundPort"
            )
        }
    }

    fun stopServer(): Map<String, Any?> {
        synchronized(lock) {
            acceptJob?.cancel()
            acceptJob = null
            runCatching { serverSocket?.close() }
            serverSocket = null
            boundPort = 0
            UnifiedAuthorizationAuthority.clearRemotePrincipal(System.identityHashCode(this))
            appendAuditLocked("local", "server.stop", true, "Stopped remote HTTPS listener")
            publishLocked()
            return statusSnapshot(includeSecretToken = false) + mapOf(
                "summary" to "Stopped remote access server"
            )
        }
    }

    fun rotateToken(): Map<String, Any?> {
        synchronized(lock) {
            tokenEpoch += 1L
            seenNonces.clear()
            pairingToken = generateToken()
            activeSession = activeSession?.copy(status = RemoteSessionStatus.REVOKED)
            UnifiedAuthorizationAuthority.clearRemotePrincipal(System.identityHashCode(this))
            appendAuditLocked("local", "token.rotate", true, "Rotated pairing token (epoch=$tokenEpoch) and revoked active session")
            saveConfigLocked()
            publishLocked()
            return statusSnapshot(includeSecretToken = true) + mapOf(
                "summary" to "Rotated remote pairing token (epoch $tokenEpoch)"
            )
        }
    }

    fun requestTakeover(
        controllerName: String,
        reason: String,
        leaseMinutes: Int = 15,
        allowUiControl: Boolean = true,
        allowDeviceControl: Boolean = true,
        autoApproveLocal: Boolean = false,
        source: String = "local",
        callerIsLocalUser: Boolean = (source == "local" || source == "user")
    ): Map<String, Any?> {
        synchronized(lock) {
            if (!callerIsLocalUser && autoApproveLocal) {
                appendAuditLocked(source, "session.request_takeover", false, "Blocked: non-local caller attempted auto_approve")
                publishLocked()
                return mapOf(
                    "ok" to false,
                    "http_status" to 403,
                    "error_code" to "REMOTE_SELF_APPROVAL_FORBIDDEN",
                    "error_message" to "Remote callers cannot auto-approve takeover sessions."
                )
            }
            if (emergencyStopped) {
                appendAuditLocked(source, "session.request_takeover", false, "Blocked: emergency stop is active")
                publishLocked()
                return mapOf(
                    "ok" to false,
                    "http_status" to 403,
                    "error_code" to "REMOTE_EMERGENCY_LOCKED",
                    "error_message" to "Emergency stop is active. Clear it locally before initiating remote takeover."
                )
            }
            val now = System.currentTimeMillis()
            val clampedLease = leaseMinutes.coerceIn(1, 120)
            val status = if (autoApproveLocal && callerIsLocalUser) {
                RemoteSessionStatus.ACTIVE
            } else {
                RemoteSessionStatus.PENDING_APPROVAL
            }
            val session = RemoteControlSession(
                sessionId = "rs_${UUID.randomUUID().toString().take(8)}",
                controllerName = controllerName.trim().ifBlank { "Remote Controller" },
                reason = reason.trim().ifBlank { "Remote UI & device control request" },
                status = status,
                allowUiControl = allowUiControl,
                allowDeviceControl = allowDeviceControl,
                createdAtMs = now,
                approvedAtMs = if (status == RemoteSessionStatus.ACTIVE) now else null,
                leaseExpiresAtMs = now + clampedLease * 60_000L
            )
            activeSession = session
            syncRegisteredPrincipalLocked()
            appendAuditLocked(
                source,
                "session.request_takeover",
                true,
                "${session.controllerName} -> ${status.wire} (lease=${clampedLease}m, ui=$allowUiControl, dev=$allowDeviceControl)"
            )
            publishLocked()
            return statusSnapshot(includeSecretToken = false) + mapOf(
                "summary" to if (status == RemoteSessionStatus.ACTIVE) {
                    "Remote takeover active for '${session.controllerName}' (${clampedLease}m lease)"
                } else {
                    "Remote takeover requested by '${session.controllerName}' (awaiting local approval)"
                }
            )
        }
    }

    fun approveSession(
        sessionId: String? = null,
        leaseMinutes: Int? = null,
        callerIsLocalUser: Boolean = true
    ): Map<String, Any?> {
        synchronized(lock) {
            if (!callerIsLocalUser) {
                appendAuditLocked("remote", "session.approve", false, "Blocked: remote client attempted self-approval")
                publishLocked()
                return mapOf(
                    "ok" to false,
                    "http_status" to 403,
                    "error_code" to "REMOTE_SELF_APPROVAL_FORBIDDEN",
                    "error_message" to "Remote clients cannot approve their own takeover sessions."
                )
            }
            if (emergencyStopped) {
                appendAuditLocked("user", "session.approve", false, "Blocked: emergency stop active")
                publishLocked()
                return mapOf(
                    "ok" to false,
                    "http_status" to 403,
                    "error_code" to "REMOTE_EMERGENCY_LOCKED",
                    "error_message" to "Emergency stop is active. Explicitly clear emergency lock before approving."
                )
            }
            val cur = activeSession ?: RemoteControlSession(
                sessionId = "rs_${UUID.randomUUID().toString().take(8)}",
                controllerName = "Authorized Remote Client",
                reason = "Approved via UI/Luna",
                status = RemoteSessionStatus.PENDING_APPROVAL
            )
            if (!sessionId.isNullOrBlank() && cur.sessionId != sessionId.trim()) {
                return mapOf(
                    "ok" to false,
                    "error_code" to "REMOTE_SESSION_NOT_FOUND",
                    "error_message" to "Remote session '$sessionId' not found."
                )
            }
            val now = System.currentTimeMillis()
            val lease = (leaseMinutes ?: 15).coerceIn(1, 120)
            val next = cur.copy(
                status = RemoteSessionStatus.ACTIVE,
                approvedAtMs = now,
                leaseExpiresAtMs = now + lease * 60_000L
            )
            activeSession = next
            syncRegisteredPrincipalLocked()
            appendAuditLocked("user", "session.approve", true, "Approved ${next.sessionId} for ${next.controllerName}")
            publishLocked()
            return statusSnapshot(includeSecretToken = false) + mapOf(
                "summary" to "Approved remote session ${next.sessionId} for '${next.controllerName}'"
            )
        }
    }

    fun denySession(
        sessionId: String? = null,
        callerIsLocalUser: Boolean = true
    ): Map<String, Any?> {
        synchronized(lock) {
            if (!callerIsLocalUser) {
                appendAuditLocked("remote", "session.deny", false, "Blocked: non-local caller attempted session deny")
                publishLocked()
                return mapOf(
                    "ok" to false,
                    "http_status" to 403,
                    "error_code" to "REMOTE_SELF_APPROVAL_FORBIDDEN",
                    "error_message" to "Remote clients cannot mutate session approvals."
                )
            }
            val cur = activeSession ?: return mapOf(
                "ok" to false,
                "error_code" to "REMOTE_SESSION_NOT_FOUND",
                "error_message" to "No active or pending remote session to deny."
            )
            if (!sessionId.isNullOrBlank() && cur.sessionId != sessionId.trim()) {
                return mapOf(
                    "ok" to false,
                    "error_code" to "REMOTE_SESSION_NOT_FOUND",
                    "error_message" to "Remote session '$sessionId' not found."
                )
            }
            activeSession = cur.copy(status = RemoteSessionStatus.DENIED)
            syncRegisteredPrincipalLocked()
            appendAuditLocked("user", "session.deny", true, "Denied remote session ${cur.sessionId}")
            publishLocked()
            return statusSnapshot(includeSecretToken = false) + mapOf(
                "summary" to "Denied remote session ${cur.sessionId}"
            )
        }
    }

    fun revokeOrEmergencyStop(emergency: Boolean = false): Map<String, Any?> {
        synchronized(lock) {
            if (emergency) {
                emergencyStopped = true
                UnifiedAuthorizationAuthority.setEmergencyRevoked(true, "Emergency stop activated via RemoteAccessManager")
                saveConfigLocked()
            }
            val prev = activeSession
            if (prev != null) {
                activeSession = prev.copy(status = RemoteSessionStatus.REVOKED)
            }
            syncRegisteredPrincipalLocked()
            appendAuditLocked(
                "user",
                if (emergency) "session.emergency_stop" else "session.revoke",
                true,
                "Revoked remote control${if (emergency) " (emergency kill switch persisted)" else ""}"
            )
            publishLocked()
            return statusSnapshot(includeSecretToken = false) + mapOf(
                "summary" to if (emergency) "Emergency stop activated — all execution channels locked." else "Revoked active remote control session."
            )
        }
    }

    fun clearEmergencyStop(localUserConfirmed: Boolean = true): Map<String, Any?> {
        synchronized(lock) {
            if (!localUserConfirmed) {
                return mapOf(
                    "ok" to false,
                    "error_code" to "REMOTE_LOCAL_CONFIRMATION_REQUIRED",
                    "error_message" to "Clearing the emergency kill switch requires explicit local user confirmation."
                )
            }
            emergencyStopped = false
            UnifiedAuthorizationAuthority.setEmergencyRevoked(false)
            saveConfigLocked()
            appendAuditLocked("user", "session.emergency_clear", true, "Cleared persisted emergency stop locally")
            publishLocked()
            return statusSnapshot(includeSecretToken = false) + mapOf(
                "summary" to "Cleared emergency kill switch."
            )
        }
    }

    suspend fun executeRemoteCommand(
        capabilityId: String? = null,
        capabilityArgs: Map<String, Any?> = emptyMap(),
        prompt: String? = null,
        token: String? = null,
        requireTokenCheck: Boolean = false
    ): Map<String, Any?> {
        if (requireTokenCheck && !isTokenValid(token)) {
            recordAudit("remote_http", "remote.execute", false, "Rejected: invalid or missing pairing token")
            return mapOf(
                "ok" to false,
                "http_status" to 401,
                "error_code" to "REMOTE_UNAUTHORIZED",
                "error_message" to "Invalid or missing pairing token."
            )
        }

        val (sessionCheckError, principal) = synchronized(lock) {
            val now = System.currentTimeMillis()
            val cur = activeSession
            val err = when {
                emergencyStopped || UnifiedAuthorizationAuthority.isEmergencyRevoked() ->
                    "Remote access emergency stop is active."
                cur == null ->
                    "No active remote takeover session. Request & approve a session first."
                cur.effectiveStatus(now) == RemoteSessionStatus.EXPIRED -> {
                    activeSession = cur.copy(status = RemoteSessionStatus.EXPIRED)
                    syncRegisteredPrincipalLocked()
                    publishLocked()
                    "Remote takeover session '${cur.sessionId}' has expired."
                }
                cur.effectiveStatus(now) != RemoteSessionStatus.ACTIVE ->
                    "Remote session '${cur.sessionId}' is ${cur.effectiveStatus(now).wire} (not active)."
                else -> null
            }
            val lease = if (err == null && cur != null) buildLeasePrincipalLocked(cur) else null
            err to lease
        }

        if (sessionCheckError != null || principal == null) {
            val msg = sessionCheckError ?: "Remote session inactive."
            recordAudit("remote", "remote.execute", false, msg)
            return mapOf(
                "ok" to false,
                "http_status" to 403,
                "error_code" to "REMOTE_SESSION_INACTIVE",
                "error_message" to msg
            )
        }

        val resolvedCapId: String
        val resolvedArgs: Map<String, Any?>
        if (!capabilityId.isNullOrBlank()) {
            resolvedCapId = capabilityId.trim()
            resolvedArgs = capabilityArgs
        } else if (!prompt.isNullOrBlank()) {
            resolvedCapId = "core.execute_objective"
            resolvedArgs = mapOf("objective" to prompt.trim())
        } else {
            return mapOf(
                "ok" to false,
                "http_status" to 400,
                "error_code" to "REMOTE_COMMAND_EMPTY",
                "error_message" to "Provide either 'capability' or 'prompt'."
            )
        }

        val bridge = bridgeProvider()
        val res = CapabilityRegistry.invoke(
            capabilityId = resolvedCapId,
            rawArgs = resolvedArgs,
            context = CapabilityInvocationContext(
                channel = CapabilityChannel.INTERNAL_HARNESS,
                bridge = bridge,
                remotePrincipal = principal,
                isLocalUserOrigin = false
            )
        )

        synchronized(lock) {
            if (res.ok) {
                activeSession = activeSession?.let {
                    it.copy(lastCommandAtMs = System.currentTimeMillis(), commandsExecuted = it.commandsExecuted + 1)
                }
            }
            appendAuditLocked(
                principal.controllerName,
                resolvedCapId,
                res.ok,
                if (res.ok) res.summary else (res.errorMessage ?: res.summary)
            )
            publishLocked()
        }

        val httpStatus = when {
            res.ok -> 200
            res.errorCode in FORBIDDEN_ERROR_CODES -> 403
            else -> 422
        }
        return mapOf(
            "ok" to res.ok,
            "http_status" to httpStatus,
            "capability" to resolvedCapId,
            "summary" to res.summary,
            "mutated" to res.mutated,
            "data" to res.data,
            "error_code" to res.errorCode,
            "error_message" to res.errorMessage,
            "session_id" to principal.sessionId
        )
    }

    fun isTokenValid(candidate: String?): Boolean {
        val raw = candidate?.trim()?.removePrefix("Bearer ")?.trim().orEmpty()
        if (raw.isEmpty() || pairingToken.isEmpty()) return false
        return MessageDigest.isEqual(
            raw.toByteArray(Charsets.UTF_8),
            pairingToken.toByteArray(Charsets.UTF_8)
        )
    }

    private fun validateReplayHeaders(headers: Map<String, String>): Pair<Int, String>? {
        val tsRaw = headers["x-luna-timestamp"]?.trim().orEmpty()
        val nonce = headers["x-luna-nonce"]?.trim().orEmpty()
        if (tsRaw.isEmpty() || nonce.isEmpty()) {
            return 400 to "REMOTE_REPLAY_HEADERS_MISSING"
        }
        val parsedTs = tsRaw.toLongOrNull() ?: return 400 to "REMOTE_TIMESTAMP_INVALID"
        val tsMs = if (parsedTs in 1L..9_999_999_999L) parsedTs * 1000L else parsedTs
        val now = System.currentTimeMillis()
        if (abs(now - tsMs) > REPLAY_WINDOW_MS) {
            return 401 to "REMOTE_TIMESTAMP_EXPIRED"
        }
        if (!nonce.matches(NONCE_REGEX)) {
            return 400 to "REMOTE_NONCE_INVALID"
        }
        val cutoff = now - REPLAY_WINDOW_MS
        if (seenNonces.size > MAX_REPLAY_NONCES) {
            seenNonces.entries.removeIf { it.value < cutoff }
        }
        val epochKey = "$tokenEpoch:$nonce"
        val prior = seenNonces.putIfAbsent(epochKey, now)
        if (prior != null) {
            return 409 to "REMOTE_REPLAY_DETECTED"
        }
        return null
    }

    private fun handleHttpClient(socket: Socket) {
        socket.use { client ->
            runCatching {
                client.soTimeout = 10_000
                if (client is SSLSocket) {
                    try {
                        client.startHandshake()
                    } catch (e: SSLException) {
                        recordAudit(
                            "tls",
                            "tls.rejected_unencrypted",
                            false,
                            "Rejected unencrypted or untrusted connection: ${e.message ?: "TLS required"}"
                        )
                        return
                    }
                }
                val input = BufferedInputStream(client.getInputStream())
                val out = client.getOutputStream()
                val headerRead = readHttpHeader(input) ?: return
                if (headerRead.tooLarge) {
                    recordAudit("remote_http", "http.rejected_header", false, "HTTP header exceeded $MAX_HTTP_HEADER_BYTES bytes")
                    writeHttpResponse(
                        out,
                        431,
                        reasonPhrase(431),
                        JSONObject().put("ok", false).put("error_code", "REMOTE_HEADER_TOO_LARGE").toString()
                    )
                    return
                }
                val headerText = headerRead.bytes.toString(Charsets.ISO_8859_1)
                val lines = headerText.split("\r\n")
                val requestLine = lines.firstOrNull().orEmpty()
                val parts = requestLine.split(" ")
                val method = parts.getOrNull(0)?.uppercase().orEmpty()
                val rawTarget = parts.getOrNull(1).orEmpty()
                val path = rawTarget.substringBefore('?')
                if (parts.size < 3 || method.isBlank() || !path.startsWith("/")) {
                    writeHttpResponse(
                        out,
                        400,
                        reasonPhrase(400),
                        JSONObject().put("ok", false).put("error_code", "REMOTE_MALFORMED_REQUEST").toString()
                    )
                    return
                }

                val headers = linkedMapOf<String, String>()
                lines.drop(1).forEach { line ->
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                    }
                }
                if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
                    writeHttpResponse(
                        out,
                        400,
                        reasonPhrase(400),
                        JSONObject().put("ok", false).put("error_code", "REMOTE_CHUNKED_UNSUPPORTED").toString()
                    )
                    return
                }
                val rawContentLen = headers["content-length"]
                val contentLen = if (rawContentLen == null) {
                    0
                } else {
                    val parsedLen = rawContentLen.toIntOrNull()
                    if (parsedLen == null || parsedLen < 0) {
                        writeHttpResponse(
                            out,
                            400,
                            reasonPhrase(400),
                            JSONObject().put("ok", false).put("error_code", "REMOTE_INVALID_CONTENT_LENGTH").toString()
                        )
                        return
                    }
                    if (parsedLen > MAX_HTTP_BODY_BYTES) {
                        recordAudit("remote_http", "http.rejected_payload", false, "Payload length $parsedLen exceeded $MAX_HTTP_BODY_BYTES")
                        writeHttpResponse(
                            out,
                            413,
                            reasonPhrase(413),
                            JSONObject().put("ok", false).put("error_code", "REMOTE_PAYLOAD_TOO_LARGE").toString()
                        )
                        return
                    }
                    parsedLen
                }
                val bodyBytes = if (contentLen > 0) readFixedBytes(input, contentLen) else ByteArray(0)
                val bodyText = bodyBytes.toString(Charsets.UTF_8)
                val authToken = headers["x-luna-token"] ?: headers["authorization"]

                when {
                    method == "GET" && path == "/remote/status" -> {
                        val valid = isTokenValid(authToken)
                        val json = if (valid) {
                            mapToJsonObject(statusSnapshot(includeSecretToken = false))
                        } else {
                            JSONObject().apply {
                                put("ok", true)
                                put("server_running", true)
                                put("tls_enabled", true)
                                put("requires_token", true)
                                put("session_status", _state.value.activeSession?.effectiveStatus()?.wire ?: "none")
                            }
                        }
                        writeHttpResponse(out, 200, "OK", json.toString())
                    }
                    method == "POST" && path == "/remote/takeover" -> {
                        if (!isTokenValid(authToken)) {
                            recordAudit("remote_http", "POST /remote/takeover", false, "Unauthorized token")
                            writeHttpResponse(out, 401, "Unauthorized", JSONObject().put("ok", false).put("error_code", "REMOTE_UNAUTHORIZED").toString())
                            return
                        }
                        validateReplayHeaders(headers)?.let { (errCode, errKey) ->
                            recordAudit("remote_http", "POST /remote/takeover", false, errKey)
                            writeHttpResponse(out, errCode, reasonPhrase(errCode), JSONObject().put("ok", false).put("error_code", errKey).toString())
                            return
                        }
                        val reqJson = runCatching { JSONObject(bodyText.ifBlank { "{}" }) }.getOrNull() ?: JSONObject()
                        val requestedAutoApprove = reqJson.optBoolean("auto_approve", false)
                        val res = requestTakeover(
                            controllerName = reqJson.optString("controller_name", "Remote HTTP Client"),
                            reason = reqJson.optString("reason", "Remote takeover request"),
                            leaseMinutes = reqJson.optInt("lease_minutes", 15),
                            allowUiControl = reqJson.optBoolean("allow_ui_control", true),
                            allowDeviceControl = reqJson.optBoolean("allow_device_control", true),
                            autoApproveLocal = requestedAutoApprove,
                            source = "remote_http",
                            callerIsLocalUser = false
                        )
                        val code = if (res["ok"] == true) 202 else (res["http_status"] as? Int ?: 403)
                        writeHttpResponse(out, code, reasonPhrase(code), mapToJsonObject(res).toString())
                    }
                    method == "POST" && path == "/remote/command" -> {
                        if (!isTokenValid(authToken)) {
                            recordAudit("remote_http", "POST /remote/command", false, "Unauthorized token")
                            writeHttpResponse(out, 401, "Unauthorized", JSONObject().put("ok", false).put("error_code", "REMOTE_UNAUTHORIZED").toString())
                            return
                        }
                        validateReplayHeaders(headers)?.let { (errCode, errKey) ->
                            recordAudit("remote_http", "POST /remote/command", false, errKey)
                            writeHttpResponse(out, errCode, reasonPhrase(errCode), JSONObject().put("ok", false).put("error_code", errKey).toString())
                            return
                        }
                        val reqJson = runCatching { JSONObject(bodyText) }.getOrNull()
                        if (reqJson == null) {
                            writeHttpResponse(out, 400, "Bad Request", JSONObject().put("ok", false).put("error_code", "INVALID_JSON").toString())
                            return
                        }
                        val cap = reqJson.optString("capability", "").trim().ifBlank { null }
                        val prompt = reqJson.optString("prompt", "").trim().ifBlank { null }
                        val args = jsonObjectToMap(reqJson.optJSONObject("args"))
                        val res = runBlocking {
                            executeRemoteCommand(
                                capabilityId = cap,
                                capabilityArgs = args,
                                prompt = prompt,
                                token = authToken,
                                requireTokenCheck = false
                            )
                        }
                        val code = (res["http_status"] as? Int) ?: if (res["ok"] == true) 200 else 400
                        writeHttpResponse(out, code, reasonPhrase(code), mapToJsonObject(res).toString())
                    }
                    method == "POST" && path == "/remote/revoke" -> {
                        if (!isTokenValid(authToken)) {
                            writeHttpResponse(out, 401, "Unauthorized", JSONObject().put("ok", false).put("error_code", "REMOTE_UNAUTHORIZED").toString())
                            return
                        }
                        validateReplayHeaders(headers)?.let { (errCode, errKey) ->
                            writeHttpResponse(out, errCode, reasonPhrase(errCode), JSONObject().put("ok", false).put("error_code", errKey).toString())
                            return
                        }
                        val res = revokeOrEmergencyStop(emergency = true)
                        writeHttpResponse(out, 200, "OK", mapToJsonObject(res).toString())
                    }
                    method == "POST" && path == "/mcp" -> {
                        if (!isTokenValid(authToken)) {
                            writeHttpResponse(out, 401, "Unauthorized", JSONObject().put("ok", false).put("error_code", "REMOTE_UNAUTHORIZED").toString())
                            return
                        }
                        validateReplayHeaders(headers)?.let { (errCode, errKey) ->
                            writeHttpResponse(out, errCode, reasonPhrase(errCode), JSONObject().put("ok", false).put("error_code", errKey).toString())
                            return
                        }
                        val rpcObj = runCatching { JSONObject(bodyText) }.getOrNull()
                        val rpcMethod = rpcObj?.optString("method", "").orEmpty()
                        val needsSession = rpcMethod == "tools/call"
                        val principal = currentLeasePrincipal()
                        if (needsSession && principal == null) {
                            writeHttpResponse(
                                out,
                                403,
                                "Forbidden",
                                JSONObject()
                                    .put("ok", false)
                                    .put("error_code", "REMOTE_SESSION_INACTIVE")
                                    .put("error_message", "Active remote takeover approval required before tools/call.")
                                    .toString()
                            )
                            return
                        }
                        val rpcResp = runBlocking {
                            McpCapabilityServer.handleJsonRpc(
                                rawRequestJson = bodyText,
                                bridge = bridgeProvider(),
                                channel = CapabilityChannel.MCP,
                                remotePrincipal = principal
                            )
                        }
                        if (needsSession) {
                            synchronized(lock) {
                                activeSession = activeSession?.let {
                                    it.copy(lastCommandAtMs = System.currentTimeMillis(), commandsExecuted = it.commandsExecuted + 1)
                                }
                                appendAuditLocked(
                                    "remote_mcp",
                                    rpcObj?.optJSONObject("params")?.optString("name", "tools/call") ?: "mcp",
                                    true,
                                    "Executed MCP JSON-RPC"
                                )
                                publishLocked()
                            }
                        }
                        writeHttpResponse(out, 200, "OK", rpcResp)
                    }
                    else -> {
                        writeHttpResponse(out, 404, "Not Found", JSONObject().put("ok", false).put("error_code", "NOT_FOUND").toString())
                    }
                }
            }.onFailure { err ->
                recordAudit(
                    "remote_http",
                    "connection.error",
                    false,
                    "${err::class.java.simpleName}: ${err.message ?: "unexpected error"}"
                )
            }
        }
    }

    private fun buildLeasePrincipalLocked(session: RemoteControlSession): RemoteLeasePrincipal {
        val capturedEpoch = tokenEpoch
        return RemoteLeasePrincipal(
            sessionId = session.sessionId,
            controllerName = session.controllerName,
            allowUiControl = session.allowUiControl,
            allowDeviceControl = session.allowDeviceControl,
            tokenEpoch = capturedEpoch,
            leaseExpiresAtMs = session.leaseExpiresAtMs,
            activeValidator = { candidate ->
                synchronized(lock) {
                    val now = System.currentTimeMillis()
                    val cur = activeSession
                    when {
                        emergencyStopped || UnifiedAuthorizationAuthority.isEmergencyRevoked() ->
                            "Emergency stop is active."
                        tokenEpoch != candidate.tokenEpoch ->
                            "Remote pairing token rotated; prior session invalidated."
                        cur == null || cur.sessionId != candidate.sessionId ->
                            "Remote session '${candidate.sessionId}' is no longer registered."
                        cur.effectiveStatus(now) != RemoteSessionStatus.ACTIVE ->
                            "Remote session '${candidate.sessionId}' is ${cur.effectiveStatus(now).wire}."
                        else -> null
                    }
                }
            }
        )
    }

    private fun syncRegisteredPrincipalLocked() {
        val mgrId = System.identityHashCode(this)
        val cur = activeSession
        if (cur != null && !emergencyStopped && cur.effectiveStatus() == RemoteSessionStatus.ACTIVE) {
            UnifiedAuthorizationAuthority.registerRemotePrincipal(mgrId, buildLeasePrincipalLocked(cur))
        } else {
            UnifiedAuthorizationAuthority.clearRemotePrincipal(mgrId)
        }
    }

    private fun reasonPhrase(code: Int): String = when (code) {
        200 -> "OK"
        202 -> "Accepted"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        409 -> "Conflict"
        413 -> "Payload Too Large"
        431 -> "Request Header Fields Too Large"
        else -> "Unprocessable Entity"
    }

    private data class HttpHeaderRead(val bytes: ByteArray, val tooLarge: Boolean)

    private fun readHttpHeader(input: BufferedInputStream): HttpHeaderRead? {
        val buf = ByteArrayOutputStream()
        var state = 0
        while (buf.size() < MAX_HTTP_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return if (buf.size() == 0) null else HttpHeaderRead(buf.toByteArray(), tooLarge = false)
            buf.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
            if (state == 4) return HttpHeaderRead(buf.toByteArray(), tooLarge = false)
        }
        return HttpHeaderRead(buf.toByteArray(), tooLarge = true)
    }

    private fun readFixedBytes(input: BufferedInputStream, length: Int): ByteArray {
        val out = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(out, offset, length - offset)
            if (read <= 0) break
            offset += read
        }
        return if (offset == length) out else out.copyOf(offset)
    }

    private fun writeHttpResponse(out: java.io.OutputStream, code: Int, reason: String, body: String) {
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(headers.toByteArray(Charsets.ISO_8859_1))
        out.write(bodyBytes)
        out.flush()
    }

    private fun recordAudit(source: String, action: String, ok: Boolean, detail: String) {
        synchronized(lock) {
            appendAuditLocked(source, action, ok, detail)
            publishLocked()
        }
    }

    private fun appendAuditLocked(source: String, action: String, ok: Boolean, detail: String) {
        auditLog.add(
            0,
            RemoteAuditEntry(
                id = "aud_${UUID.randomUUID().toString().take(8)}",
                timestampMs = System.currentTimeMillis(),
                source = source,
                action = action,
                ok = ok,
                detail = detail.take(240)
            )
        )
        while (auditLog.size > 40) auditLog.removeAt(auditLog.lastIndex)
    }

    private fun loadOrInitConfig() {
        synchronized(lock) {
            restrictFileOwnerOnly(storageDir, isDirectory = true)
            val read = AtomicFileStore.readTextWithRecovery(configFile, validateJson = true)
            val txt = read.text.orEmpty()
            val root = if (txt.isNotBlank()) runCatching { JSONObject(txt) }.getOrNull() else null
            val sealedToken = root?.optString("pairing_token_sealed", "").orEmpty()
            val legacyPlainToken = root?.optString("pairing_token", "").orEmpty()
            tokenEpoch = (root?.optLong("token_epoch", 1L) ?: 1L).coerceAtLeast(1L)
            emergencyStopped = root?.optBoolean("emergency_stopped", false) ?: false
            if (emergencyStopped) {
                UnifiedAuthorizationAuthority.setEmergencyRevoked(true, "Persisted emergency kill switch active across restart")
            }
            val unsealed = if (sealedToken.isNotBlank()) unsealPairingToken(sealedToken) else null
            when {
                !unsealed.isNullOrBlank() && unsealed.length >= 16 -> {
                    pairingToken = unsealed
                    if (legacyPlainToken.isNotBlank()) saveConfigLocked()
                }
                legacyPlainToken.length >= 16 -> {
                    pairingToken = legacyPlainToken
                    // Migrate legacy plaintext token immediately to sealed format
                    saveConfigLocked()
                }
                else -> {
                    pairingToken = generateToken()
                    saveConfigLocked()
                }
            }
            publishLocked()
        }
    }

    private fun saveConfigLocked() {
        restrictFileOwnerOnly(storageDir, isDirectory = true)
        val sealed = sealPairingToken(pairingToken)
        val root = JSONObject().apply {
            put("version", 3)
            put("pairing_token_sealed", sealed)
            put("token_epoch", tokenEpoch)
            put("emergency_stopped", emergencyStopped)
            put("updated_at_ms", System.currentTimeMillis())
        }
        AtomicFileStore.writeTextAtomic(configFile, root.toString(2))
        restrictFileOwnerOnly(configFile, isDirectory = false)
    }

    private fun sealPairingToken(plainToken: String): String {
        val aksSecret = getOrCreateAndroidKeystoreSecret()
        if (aksSecret != null) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, aksSecret)
            val encrypted = cipher.doFinal(plainToken.toByteArray(Charsets.UTF_8))
            return "aks1:${encodeBase64Compat(cipher.iv)}:${encodeBase64Compat(encrypted)}"
        }
        val localSecret = getOrCreateLocalSealKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        cipher.init(Cipher.ENCRYPT_MODE, localSecret, GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plainToken.toByteArray(Charsets.UTF_8))
        return "loc1:${encodeBase64Compat(iv)}:${encodeBase64Compat(encrypted)}"
    }

    private fun unsealPairingToken(sealed: String): String? {
        val parts = sealed.split(":")
        if (parts.size != 3) return null
        val scheme = parts[0]
        val iv = runCatching { decodeBase64Compat(parts[1]) }.getOrNull() ?: return null
        val ciphertext = runCatching { decodeBase64Compat(parts[2]) }.getOrNull() ?: return null
        val key: SecretKey = when (scheme) {
            "aks1" -> getOrCreateAndroidKeystoreSecret() ?: return null
            "loc1" -> getOrCreateLocalSealKey()
            else -> return null
        }
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun getOrCreateAndroidKeystoreSecret(): SecretKey? {
        return runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore")
            ks.load(null)
            (ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey)?.let { return@runCatching it }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return@runCatching null
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            val spec = KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            gen.init(spec)
            gen.generateKey()
        }.getOrNull()
    }

    private fun getOrCreateLocalSealKey(): SecretKey {
        val keyFile = File(storageDir.apply { mkdirs() }, ".luna_seal_key")
        val raw = if (keyFile.exists()) {
            runCatching { decodeBase64Compat(keyFile.readText().trim()) }.getOrNull()
        } else null
        val keyBytes = if (raw != null && raw.size == 32) raw else {
            ByteArray(32).also { SecureRandom().nextBytes(it) }.also { bytes ->
                AtomicFileStore.writeTextAtomic(keyFile, encodeBase64Compat(bytes))
                restrictFileOwnerOnly(keyFile, isDirectory = false)
            }
        }
        return SecretKeySpec(keyBytes, "AES")
    }

    private fun restrictFileOwnerOnly(target: File, isDirectory: Boolean) {
        runCatching {
            target.setReadable(false, false)
            target.setWritable(false, false)
            target.setReadable(true, true)
            target.setWritable(true, true)
            if (isDirectory) {
                target.setExecutable(false, false)
                target.setExecutable(true, true)
            }
        }
    }

    private fun encodeBase64Compat(bytes: ByteArray): String = runCatching {
        Base64.encodeToString(bytes, Base64.NO_WRAP)
    }.getOrElse {
        pureKotlinBase64Encode(bytes)
    }

    private fun decodeBase64Compat(raw: String): ByteArray = runCatching {
        Base64.decode(raw, Base64.DEFAULT)
    }.getOrElse {
        pureKotlinBase64Decode(raw)
    }

    private fun pureKotlinBase64Encode(bytes: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val sb = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val hasB1 = i + 1 < bytes.size
            val hasB2 = i + 2 < bytes.size
            val b1 = if (hasB1) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) bytes[i + 2].toInt() and 0xFF else 0
            val triple = (b0 shl 16) or (b1 shl 8) or b2
            sb.append(alphabet[(triple ushr 18) and 0x3F])
            sb.append(alphabet[(triple ushr 12) and 0x3F])
            sb.append(if (hasB1) alphabet[(triple ushr 6) and 0x3F] else '=')
            sb.append(if (hasB2) alphabet[triple and 0x3F] else '=')
            i += 3
        }
        return sb.toString()
    }

    private fun pureKotlinBase64Decode(input: String): ByteArray {
        val clean = input.filterNot { it.isWhitespace() }
        val table = IntArray(128) { -1 }
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        for (idx in alphabet.indices) table[alphabet[idx].code] = idx
        val out = ByteArrayOutputStream((clean.length * 3) / 4)
        var buffer = 0
        var bitsCollected = 0
        for (ch in clean) {
            if (ch == '=') break
            val code = ch.code
            val value = if (code < 128) table[code] else -1
            if (value < 0) continue
            buffer = (buffer shl 6) or value
            bitsCollected += 6
            if (bitsCollected >= 8) {
                bitsCollected -= 8
                out.write((buffer shr bitsCollected) and 0xFF)
            }
        }
        return out.toByteArray()
    }

    private fun buildSnapshotLocked(): RemoteAccessSnapshot {
        val running = serverSocket != null && acceptJob?.isActive == true && boundPort > 0
        val url = if (running) "https://$bindHost:$boundPort" else ""
        val hint = if (pairingToken.length >= 8) "${pairingToken.take(8)}****" else "****"
        return RemoteAccessSnapshot(
            serverRunning = running,
            bindHost = bindHost,
            port = boundPort,
            bindUrl = url,
            pairingTokenHint = hint,
            tokenEpoch = tokenEpoch,
            tlsCertSha256 = if (tlsIdentityLazy.isInitialized()) tlsIdentity.certSha256 else "",
            emergencyStopped = emergencyStopped,
            activeSession = activeSession,
            recentAudit = auditLog.toList()
        )
    }

    private fun publishLocked() {
        _state.value = buildSnapshotLocked()
    }

    private fun generateToken(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02x".format(it) }
        return "luna_rt_${hex.take(20)}"
    }

    private fun buildEphemeralTlsIdentity(): TlsIdentity {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val now = System.currentTimeMillis()
        val notBefore = Date(now - 3600_000L)
        val notAfter = Date(now + 365L * 86_400_000L)
        val serial = BigInteger(63, SecureRandom()).abs().max(BigInteger.ONE)

        val sha256WithRsaAlgId = derSeq(
            derOid(byteArrayOf(0x2a, 0x86.toByte(), 0x48, 0x86.toByte(), 0xf7.toByte(), 0x0d, 0x01, 0x01, 0x0b)),
            byteArrayOf(0x05, 0x00)
        )
        val cnAttr = derSeq(
            derOid(byteArrayOf(0x55, 0x04, 0x03)),
            derTag(0x0C, "luna.osx.local".toByteArray(Charsets.UTF_8))
        )
        val name = derSeq(derTag(0x31, cnAttr))
        val validity = derSeq(derTime(notBefore), derTime(notAfter))
        val basicConstraintsExt = derSeq(
            derOid(byteArrayOf(0x55, 0x1d, 0x13)),
            byteArrayOf(0x01, 0x01, 0xFF.toByte()),
            derTag(0x04, derSeq(byteArrayOf(0x01, 0x01, 0xFF.toByte())))
        )
        val sanEntries = mutableListOf<ByteArray>(
            derTag(0x82, "localhost".toByteArray(Charsets.US_ASCII)),
            derTag(0x87, byteArrayOf(127, 0, 0, 1)),
            derTag(0x87, byteArrayOf(0, 0, 0, 0))
        )
        enumerateLocalLanIpv4Addresses().forEach { addr ->
            val rawIp = addr.address
            if (rawIp.size == 4) {
                sanEntries += derTag(0x87, rawIp)
            }
        }
        val sanExt = derSeq(
            derOid(byteArrayOf(0x55, 0x1d, 0x11)),
            derTag(
                0x04,
                derSeq(*sanEntries.toTypedArray())
            )
        )
        val extensions = derTag(0xA3, derSeq(basicConstraintsExt, sanExt))
        val tbs = derSeq(
            derTag(0xA0, derInteger(BigInteger.valueOf(2))),
            derInteger(serial),
            sha256WithRsaAlgId,
            name,
            validity,
            name,
            keyPair.public.encoded,
            extensions
        )

        val sig = Signature.getInstance("SHA256withRSA").apply {
            initSign(keyPair.private)
            update(tbs)
        }.sign()

        val certDer = derSeq(
            tbs,
            sha256WithRsaAlgId,
            derBitString(sig)
        )
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate

        val passBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val pass = passBytes.joinToString("") { "%02x".format(it) }.toCharArray()
        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, pass)
            setKeyEntry("luna_remote", keyPair.private, pass, arrayOf(cert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore, pass)
        }
        val trustStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("luna_remote_cert", cert)
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(trustStore)
        }
        val serverCtx = SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, tmf.trustManagers, SecureRandom())
        }
        val clientCtx = SSLContext.getInstance("TLS").apply {
            init(null, tmf.trustManagers, SecureRandom())
        }
        val certSha = MessageDigest.getInstance("SHA-256")
            .digest(cert.encoded)
            .joinToString("") { "%02x".format(it) }
        return TlsIdentity(
            serverSslContext = serverCtx,
            clientSslContext = clientCtx,
            certificate = cert,
            certSha256 = certSha
        )
    }

    private fun derLength(len: Int): ByteArray = when {
        len < 0x80 -> byteArrayOf(len.toByte())
        len <= 0xFF -> byteArrayOf(0x81.toByte(), len.toByte())
        len <= 0xFFFF -> byteArrayOf(0x82.toByte(), (len shr 8).toByte(), len.toByte())
        else -> byteArrayOf(0x83.toByte(), (len shr 16).toByte(), (len shr 8).toByte(), len.toByte())
    }

    private fun derTag(tag: Int, body: ByteArray): ByteArray {
        val len = derLength(body.size)
        return ByteArray(1 + len.size + body.size).apply {
            this[0] = tag.toByte()
            System.arraycopy(len, 0, this, 1, len.size)
            System.arraycopy(body, 0, this, 1 + len.size, body.size)
        }
    }

    private fun derSeq(vararg items: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        items.forEach { out.write(it) }
        return derTag(0x30, out.toByteArray())
    }

    private fun derOid(encodedBody: ByteArray): ByteArray = derTag(0x06, encodedBody)

    private fun derInteger(value: BigInteger): ByteArray = derTag(0x02, value.toByteArray())

    private fun derBitString(bytes: ByteArray): ByteArray {
        val payload = ByteArray(bytes.size + 1)
        payload[0] = 0
        System.arraycopy(bytes, 0, payload, 1, bytes.size)
        return derTag(0x03, payload)
    }

    private fun derTime(date: Date): ByteArray {
        val cal = java.util.Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { time = date }
        val year = cal.get(java.util.Calendar.YEAR)
        return if (year in 1950..2049) {
            val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            derTag(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
        } else {
            val fmt = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            derTag(0x18, fmt.format(date).toByteArray(Charsets.US_ASCII))
        }
    }

    private fun enumerateLocalLanIpv4Addresses(): List<Inet4Address> = runCatching {
        val result = mutableListOf<Inet4Address>()
        val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
        while (ifaces.hasMoreElements()) {
            val nif = ifaces.nextElement()
            if (!nif.isUp || nif.isLoopback) continue
            val addrs = nif.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                    result += addr
                }
            }
        }
        result.distinctBy { it.hostAddress }.take(4)
    }.getOrDefault(emptyList())

    companion object {
        private const val KEYSTORE_ALIAS = "luna_remote_token_v1"
        private const val MAX_HTTP_HEADER_BYTES = 16_384
        private const val MAX_HTTP_BODY_BYTES = 524_288
        private const val REPLAY_WINDOW_MS = 60_000L
        private const val MAX_REPLAY_NONCES = 2048
        private val NONCE_REGEX = Regex("""[a-zA-Z0-9_.:-]{8,128}""")
        private val FORBIDDEN_ERROR_CODES = setOf(
            "EMERGENCY_REVOKED",
            "REMOTE_SESSION_INACTIVE",
            "REMOTE_UI_FORBIDDEN",
            "REMOTE_DEVICE_FORBIDDEN",
            "REMOTE_SELF_ESCALATION_BLOCKED",
            "REMOTE_ESCALATION_BLOCKED",
            "REMOTE_SELF_APPROVAL_FORBIDDEN",
            "REMOTE_EMERGENCY_LOCKED"
        )
    }
}
