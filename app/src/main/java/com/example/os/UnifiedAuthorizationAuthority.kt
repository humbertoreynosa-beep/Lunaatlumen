package com.example.os

import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityDefinition
import com.example.capabilities.CapabilityInvocationContext
import com.example.capabilities.CapabilityRiskLevel
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class RemoteLeasePrincipal(
    val sessionId: String,
    val controllerName: String,
    val allowUiControl: Boolean,
    val allowDeviceControl: Boolean,
    val tokenEpoch: Long,
    val leaseExpiresAtMs: Long,
    val activeValidator: ((RemoteLeasePrincipal) -> String?)? = null
)

data class PluginTrustPrincipal(
    val pluginId: String,
    val publisherId: String,
    val trustedPublisher: Boolean,
    val sha256: String,
    val source: String
)

data class ApprovalGrant(
    val grantId: String,
    val capabilityId: String,
    val argsSha256: String,
    val categoryWire: String,
    val taskId: String = "",
    val issuedAtMs: Long = System.currentTimeMillis(),
    val expiresAtMs: Long = System.currentTimeMillis() + 15 * 60_000L
)

data class AuthorizationDecision(
    val allowed: Boolean,
    val errorCode: String? = null,
    val reason: String? = null
)

/**
 * Common authorization authority enforcing:
 *  - Global emergency revocation across EVERY channel (APP, CLI, MCP, INTERNAL_HARNESS, BACKGROUND_WORKER, INSPECTOR)
 *  - Remote lease UI/device scopes and anti-escalation across HTTP, MCP, remote.execute, and CLI
 *  - Plugin trust & declarative workflow privilege boundaries
 *  - Operation- and parameter-bound ApprovalGrants preventing post-approval mutation
 */
object UnifiedAuthorizationAuthority {

    private val emergencyRevokedFlag = AtomicBoolean(false)
    @Volatile
    private var emergencyReason: String = ""

    private val grants = ConcurrentHashMap<String, ApprovalGrant>()
    @Volatile
    private var revokedAllGrantsBeforeMs: Long = 0L

    private val remoteSessionLock = Any()
    @Volatile
    private var registeredRemoteManagerIdentity: Int? = null
    @Volatile
    private var registeredRemotePrincipal: RemoteLeasePrincipal? = null

    private val REMOTE_ESCALATION_BLOCKED = setOf(
        "remote.server",
        "remote.session",
        "remote.execute",
        "plugin.install",
        "plugin.manage",
        "bg.schedule",
        "bg.control",
        "order.submit",
        "order.control",
        "sys.service_control",
        "proc.spawn",
        "autonomous.start",
        "autonomous.control",
        "core.execute_objective",
        "core.delegate_agent",
        "core.resume_objective",
        "code.patch",
        "code.refactor",
        "diag.repair",
        "sec.pentest_remote_gateway",
        "sec.pentest_app_posture",
        "local.export_bundle",
        "terminal.exec",
        "github.connect"
    )

    private val PLUGIN_ALWAYS_BLOCKED = setOf(
        "plugin.install",
        "plugin.manage",
        "remote.server",
        "remote.session",
        "remote.execute",
        "proc.spawn",
        "fs.delete_file",
        "fs.edit_file",
        "ext.write",
        "ext.mkdir",
        "ext.delete",
        "ext.export",
        "bg.schedule",
        "bg.control",
        "order.submit",
        "order.control",
        "sys.service_control",
        "mail.send",
        "device.open",
        "device.clipboard",
        "device.notify",
        "device.audio",
        "autonomous.start",
        "autonomous.control",
        "core.execute_objective",
        "core.delegate_agent",
        "core.resume_objective",
        "code.patch",
        "code.refactor",
        "diag.repair",
        "sec.pentest_workspace",
        "sec.pentest_remote_gateway",
        "sec.pentest_app_posture",
        "local.export_bundle",
        "terminal.exec",
        "screen.capture",
        "screen.inspect",
        "screen.interact",
        "github.connect",
        "github.clone",
        "github.file",
        "github.issues_prs"
    )

    private val PLUGIN_TRUSTED_EXTRA_CAPABILITIES = setOf(
        "ext.mount",
        "ext.import",
        "fs.write_file"
    )

    fun isEmergencyRevoked(): Boolean = emergencyRevokedFlag.get()

    fun setEmergencyRevoked(revoked: Boolean, reason: String = "Emergency revocation activated") {
        emergencyRevokedFlag.set(revoked)
        emergencyReason = if (revoked) reason else ""
        if (revoked) {
            revokedAllGrantsBeforeMs = System.currentTimeMillis()
            grants.clear()
        }
    }

    fun resetState() {
        emergencyRevokedFlag.set(false)
        emergencyReason = ""
        grants.clear()
        revokedAllGrantsBeforeMs = 0L
        synchronized(remoteSessionLock) {
            registeredRemoteManagerIdentity = null
            registeredRemotePrincipal = null
        }
    }

    fun registerRemotePrincipal(managerIdentity: Int, principal: RemoteLeasePrincipal?) {
        synchronized(remoteSessionLock) {
            registeredRemoteManagerIdentity = managerIdentity
            registeredRemotePrincipal = principal
        }
    }

    fun clearRemotePrincipal(managerIdentity: Int) {
        synchronized(remoteSessionLock) {
            if (registeredRemoteManagerIdentity == managerIdentity) {
                registeredRemoteManagerIdentity = null
                registeredRemotePrincipal = null
            }
        }
    }

    fun activeRemotePrincipal(): RemoteLeasePrincipal? = synchronized(remoteSessionLock) {
        registeredRemotePrincipal
    }

    fun canonicalArgsDigest(capabilityId: String, args: Map<String, Any?>): String {
        val canonicalJson = canonicalizeValue(args).toString()
        val payload = "${capabilityId.trim()}|$canonicalJson"
        return MessageDigest.getInstance("SHA-256")
            .digest(payload.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun canonicalizeValue(v: Any?): Any = when (v) {
        null, JSONObject.NULL -> JSONObject.NULL
        is Map<*, *> -> {
            val obj = JSONObject()
            v.entries.mapNotNull { (k, value) -> k?.toString()?.let { it to value } }
                .sortedBy { it.first }
                .forEach { (k, value) -> obj.put(k, canonicalizeValue(value)) }
            obj
        }
        is JSONObject -> {
            val obj = JSONObject()
            val keys = v.keys().asSequence().toList().sorted()
            keys.forEach { k -> obj.put(k, canonicalizeValue(v.opt(k))) }
            obj
        }
        is Iterable<*> -> JSONArray().apply { v.forEach { put(canonicalizeValue(it)) } }
        is JSONArray -> JSONArray().apply {
            for (i in 0 until v.length()) put(canonicalizeValue(v.opt(i)))
        }
        is Boolean, is Int, is Long, is Double, is Float, is String -> v
        else -> v.toString()
    }

    fun mintApprovalGrant(
        capabilityId: String,
        args: Map<String, Any?>,
        categoryWire: String,
        taskId: String = "",
        ttlMs: Long = 15 * 60_000L
    ): ApprovalGrant {
        val resolution = com.example.capabilities.CapabilityRegistry.resolveCanonicalArgs(capabilityId, args)
        if (resolution is com.example.capabilities.CapabilityRegistry.CanonicalArgsResolution.Invalid) {
            throw IllegalArgumentException(resolution.reason)
        }
        val valid = resolution as com.example.capabilities.CapabilityRegistry.CanonicalArgsResolution.Valid
        val now = System.currentTimeMillis()
        val grant = ApprovalGrant(
            grantId = "grant_${UUID.randomUUID().toString().replace("-", "").take(12)}",
            capabilityId = valid.definition.id,
            argsSha256 = canonicalArgsDigest(valid.definition.id, valid.normalizedArgs),
            categoryWire = categoryWire,
            taskId = taskId,
            issuedAtMs = now,
            expiresAtMs = now + ttlMs.coerceIn(10_000L, 60 * 60_000L)
        )
        if (grants.size > 512) {
            grants.entries.removeIf { now > it.value.expiresAtMs }
        }
        grants[grant.grantId] = grant
        return grant
    }

    fun tryMintApprovalGrant(
        capabilityId: String,
        args: Map<String, Any?>,
        categoryWire: String,
        taskId: String = "",
        ttlMs: Long = 15 * 60_000L
    ): Result<ApprovalGrant> = runCatching {
        mintApprovalGrant(capabilityId, args, categoryWire, taskId, ttlMs)
    }

    fun getGrant(grantId: String?): ApprovalGrant? {
        if (grantId.isNullOrBlank()) return null
        return grants[grantId]
    }

    fun revokeTaskGrants(taskId: String) {
        if (taskId.isBlank()) return
        grants.entries.removeIf { it.value.taskId == taskId }
    }

    fun verifyApprovalGrant(
        grant: ApprovalGrant,
        capabilityId: String,
        args: Map<String, Any?>,
        now: Long = System.currentTimeMillis()
    ): AuthorizationDecision {
        if (emergencyRevokedFlag.get()) {
            return AuthorizationDecision(
                allowed = false,
                errorCode = "EMERGENCY_REVOKED",
                reason = emergencyReason.ifBlank { "Emergency revocation halted execution." }
            )
        }
        val stored = grants[grant.grantId]
            ?: return AuthorizationDecision(
                allowed = false,
                errorCode = "APPROVAL_BINDING_MISMATCH",
                reason = "Approval grant '${grant.grantId}' is missing or revoked."
            )
        if (stored.issuedAtMs < revokedAllGrantsBeforeMs || now > stored.expiresAtMs || now > grant.expiresAtMs) {
            return AuthorizationDecision(
                allowed = false,
                errorCode = "APPROVAL_BINDING_MISMATCH",
                reason = "Approval grant '${grant.grantId}' expired or was revoked."
            )
        }
        val cleanCapId = capabilityId.trim()
        if (stored.capabilityId != cleanCapId || grant.capabilityId != cleanCapId) {
            return AuthorizationDecision(
                allowed = false,
                errorCode = "APPROVAL_BINDING_MISMATCH",
                reason = "Approval grant '${grant.grantId}' is bound to '${stored.capabilityId}' and does not authorize '$capabilityId'."
            )
        }
        val resolution = com.example.capabilities.CapabilityRegistry.resolveCanonicalArgs(cleanCapId, args)
        if (resolution is com.example.capabilities.CapabilityRegistry.CanonicalArgsResolution.Invalid) {
            return AuthorizationDecision(
                allowed = false,
                errorCode = resolution.errorCode,
                reason = resolution.reason
            )
        }
        val valid = resolution as com.example.capabilities.CapabilityRegistry.CanonicalArgsResolution.Valid
        val expectedDigest = canonicalArgsDigest(valid.definition.id, valid.normalizedArgs)
        if (stored.argsSha256 != expectedDigest || grant.argsSha256 != expectedDigest) {
            return AuthorizationDecision(
                allowed = false,
                errorCode = "APPROVAL_BINDING_MISMATCH",
                reason = "Approval grant '${grant.grantId}' is bound to '${stored.capabilityId}' and does not authorize '${valid.definition.id}' with modified arguments."
            )
        }
        return AuthorizationDecision(allowed = true)
    }

    fun authorize(
        def: CapabilityDefinition,
        normalizedArgs: Map<String, Any?>,
        context: CapabilityInvocationContext
    ): AuthorizationDecision {
        val capId = def.id

        // 1. Global Emergency Revocation across EVERY channel
        if (emergencyRevokedFlag.get()) {
            return AuthorizationDecision(
                allowed = false,
                errorCode = "EMERGENCY_REVOKED",
                reason = "Emergency revocation active across all channels (${emergencyReason.ifBlank { "halted" }})."
            )
        }

        // 2. Bound Approval Grant verification (prevents post-approval swap or arg tampering)
        context.approvalGrant?.let { grant ->
            val grantCheck = verifyApprovalGrant(grant, capId, normalizedArgs)
            if (!grantCheck.allowed) return grantCheck
        }

        // 3. Remote Principal enforcement (HTTP, /mcp, remote.execute, and MCP channel when a remote lease is registered)
        val effectiveRemote = context.remotePrincipal
            ?: if (context.channel == CapabilityChannel.MCP) registeredRemotePrincipal else null

        if (effectiveRemote != null) {
            val validationError = effectiveRemote.activeValidator?.invoke(effectiveRemote)
            if (validationError != null) {
                return AuthorizationDecision(
                    allowed = false,
                    errorCode = "REMOTE_SESSION_INACTIVE",
                    reason = validationError
                )
            }
            if (System.currentTimeMillis() > effectiveRemote.leaseExpiresAtMs) {
                return AuthorizationDecision(
                    allowed = false,
                    errorCode = "REMOTE_SESSION_INACTIVE",
                    reason = "Remote session '${effectiveRemote.sessionId}' lease has expired."
                )
            }
            if ((capId.startsWith("ui.") || capId.startsWith("screen.")) && !effectiveRemote.allowUiControl) {
                return AuthorizationDecision(
                    allowed = false,
                    errorCode = "REMOTE_UI_FORBIDDEN",
                    reason = "Remote lease forbids UI/screen control ('ui.*' / 'screen.*')."
                )
            }
            if ((capId.startsWith("device.") || capId.startsWith("hw.") || capId.startsWith("ext.")) &&
                !effectiveRemote.allowDeviceControl
            ) {
                return AuthorizationDecision(
                    allowed = false,
                    errorCode = "REMOTE_DEVICE_FORBIDDEN",
                    reason = "Remote lease forbids host/external device control ('$capId')."
                )
            }
            if (capId == "remote.session") {
                val action = (normalizedArgs["action"] as? String)?.trim()?.lowercase().orEmpty()
                val autoApprove = (normalizedArgs["auto_approve"] as? Boolean) ?: false
                val isPrivilegedSessionMutation = action == "approve" || action == "deny" || autoApprove
                if (isPrivilegedSessionMutation &&
                    (!context.isLocalUserOrigin ||
                        context.channel == CapabilityChannel.MCP ||
                        context.remotePrincipal != null ||
                        context.pluginPrincipal != null)
                ) {
                    return AuthorizationDecision(
                        allowed = false,
                        errorCode = "REMOTE_SELF_APPROVAL_FORBIDDEN",
                        reason = "Remote, MCP, or plugin callers cannot approve remote control sessions."
                    )
                }
            }
            if (capId in REMOTE_ESCALATION_BLOCKED) {
                return AuthorizationDecision(
                    allowed = false,
                    errorCode = if (capId.startsWith("remote.")) "REMOTE_SELF_ESCALATION_BLOCKED" else "REMOTE_ESCALATION_BLOCKED",
                    reason = "Remote callers cannot invoke privileged capability '$capId'."
                )
            }
        }

        // 4. Prevent remote / MCP callers from self-approving or mutating remote control sessions or server state
        if (capId == "remote.session") {
            val action = (normalizedArgs["action"] as? String)?.trim()?.lowercase().orEmpty()
            val autoApprove = (normalizedArgs["auto_approve"] as? Boolean) ?: false
            val isPrivilegedSessionMutation = action == "approve" || action == "deny" || autoApprove
            if (isPrivilegedSessionMutation &&
                (!context.isLocalUserOrigin ||
                    context.channel == CapabilityChannel.MCP ||
                    context.remotePrincipal != null ||
                    context.pluginPrincipal != null)
            ) {
                return AuthorizationDecision(
                    allowed = false,
                    errorCode = "REMOTE_SELF_APPROVAL_FORBIDDEN",
                    reason = "Remote, MCP, or plugin callers cannot approve remote control sessions."
                )
            }
        }
        if (capId == "remote.server" &&
            (!context.isLocalUserOrigin || context.channel == CapabilityChannel.MCP || context.remotePrincipal != null || context.pluginPrincipal != null)
        ) {
            return AuthorizationDecision(
                allowed = false,
                errorCode = "REMOTE_SELF_ESCALATION_BLOCKED",
                reason = "Remote, MCP, or plugin callers cannot control the remote server or rotate pairing tokens."
            )
        }

        // 5. Plugin workflow isolation & anti-escalation
        context.pluginPrincipal?.let { plugin ->
            if (!isCapabilityAllowedForPlugin(def, normalizedArgs, plugin.trustedPublisher)) {
                return AuthorizationDecision(
                    allowed = false,
                    errorCode = "PLUGIN_PRIVILEGE_ESCALATION_BLOCKED",
                    reason = "Plugin '${plugin.pluginId}' (trusted=${plugin.trustedPublisher}) cannot escalate to capability '$capId'."
                )
            }
        }

        return AuthorizationDecision(allowed = true)
    }

    fun isCapabilityAllowedForPlugin(
        def: CapabilityDefinition,
        normalizedArgs: Map<String, Any?>,
        trustedPublisher: Boolean
    ): Boolean {
        val capId = def.id
        if (capId in PLUGIN_ALWAYS_BLOCKED) return false

        if (capId == "ext.mount") {
            val action = (normalizedArgs["action"] as? String)?.trim()?.lowercase().orEmpty()
            return trustedPublisher && (action.isEmpty() || action == "refresh" || action == "scan" || action == "list" || action == "status")
        }

        if (capId in PLUGIN_TRUSTED_EXTRA_CAPABILITIES) {
            return trustedPublisher
        }

        if (capId == "web.search") {
            return true
        }

        if (capId == "browser.control") {
            val act = (normalizedArgs["action"] as? String)?.trim()?.lowercase().orEmpty()
            return act in setOf("status", "open", "close", "navigate", "back", "forward", "reload", "stop", "extract_dom")
        }

        if (def.annotations.destructiveHint ||
            def.annotations.openWorldHint ||
            def.annotations.riskLevel == CapabilityRiskLevel.DESTRUCTIVE
        ) {
            return false
        }

        if (!trustedPublisher && (def.annotations.requiresApproval || def.annotations.riskLevel == CapabilityRiskLevel.PERMISSION_REQUIRED)) {
            return false
        }

        if (capId == "local.memory") {
            val memAct = (normalizedArgs["action"] as? String)?.trim()?.lowercase().orEmpty()
            if (memAct == "clear" || memAct == "delete") return false
            return trustedPublisher || memAct in setOf("get", "list")
        }

        if (capId == "ui.control") {
            val uiAct = (normalizedArgs["action"] as? String)?.trim()?.lowercase().orEmpty()
            if (uiAct in setOf("open_settings", "open_inspector", "set_desktop_preview")) {
                return trustedPublisher
            }
        }

        return true
    }
}
