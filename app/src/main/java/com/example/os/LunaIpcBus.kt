package com.example.os

import com.example.data.persistence.AtomicFileStore
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class IpcDeliveryStatus(val wire: String) {
    PENDING("pending"),
    DELIVERED("delivered"),
    ACKNOWLEDGED("acknowledged"),
    DEAD_LETTER("dead_letter")
}

data class IpcEnvelope(
    val id: String,
    val seq: Long,
    val correlationId: String,
    val sender: String,
    val recipient: String,
    val topic: String,
    val payloadJson: String,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val attempts: Int = 0,
    val maxAttempts: Int = 3,
    val status: IpcDeliveryStatus = IpcDeliveryStatus.PENDING,
    val ackedAtMs: Long? = null,
    val ackBy: String? = null,
    val lastError: String? = null
) {
    fun toCapabilityMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "seq" to seq,
        "correlation_id" to correlationId,
        "sender" to sender,
        "recipient" to recipient,
        "topic" to topic,
        "payload" to payloadJson,
        "created_at_ms" to createdAtMs,
        "expires_at_ms" to expiresAtMs,
        "attempts" to attempts,
        "max_attempts" to maxAttempts,
        "status" to status.wire,
        "acked_at_ms" to ackedAtMs,
        "ack_by" to ackBy,
        "last_error" to lastError
    )
}

data class IpcBusStatusSnapshot(
    val totalEnvelopes: Int = 0,
    val pendingCount: Int = 0,
    val deliveredCount: Int = 0,
    val acknowledgedCount: Int = 0,
    val deadLetterCount: Int = 0,
    val nextSeq: Long = 1L,
    val boundServiceConnected: Boolean = false,
    val recentEnvelopes: List<IpcEnvelope> = emptyList()
) {
    fun toCapabilityMap(): Map<String, Any?> = mapOf(
        "total" to totalEnvelopes,
        "pending" to pendingCount,
        "delivered" to deliveredCount,
        "acknowledged" to acknowledgedCount,
        "dead_letter" to deadLetterCount,
        "next_seq" to nextSeq,
        "bound_service_connected" to boundServiceConnected,
        "envelopes" to recentEnvelopes.map { it.toCapabilityMap() }
    )
}

/**
 * Reliable, persisted inter-process communication (IPC) message bus backed by [AtomicFileStore].
 *
 * Bridges UI / ViewModel, [LunaDaemonService], [LunaBackgroundWorker], and bound [LunaIpcService]
 * with monotonic sequence numbers, correlation IDs, explicit ACKs, retry budgets, and dead-lettering.
 */
class LunaIpcBus(
    private val storageDir: File? = null
) {
    private val ioLock = Any()
    private var nextSeq: Long = 1L
    private val envelopes = mutableListOf<IpcEnvelope>()
    private var boundConnected: Boolean = false

    private val _statusFlow = MutableStateFlow(IpcBusStatusSnapshot())
    val statusFlow: StateFlow<IpcBusStatusSnapshot> = _statusFlow.asStateFlow()

    private val _liveEvents = MutableSharedFlow<IpcEnvelope>(replay = 0, extraBufferCapacity = 32)
    val liveEvents: SharedFlow<IpcEnvelope> = _liveEvents.asSharedFlow()

    init {
        loadFromDisk()
        publishLocked()
    }

    fun setBoundServiceConnected(connected: Boolean) {
        synchronized(ioLock) {
            boundConnected = connected
            publishLocked(persist = false)
        }
    }

    fun send(
        sender: String,
        recipient: String,
        topic: String,
        payloadJson: String = "{}",
        correlationId: String = "corr_${UUID.randomUUID().toString().take(8)}",
        ttlMs: Long = DEFAULT_TTL_MS,
        maxAttempts: Int = 3
    ): IpcEnvelope {
        val now = System.currentTimeMillis()
        val env = synchronized(ioLock) {
            val item = IpcEnvelope(
                id = "ipc_${UUID.randomUUID().toString().take(10)}",
                seq = nextSeq++,
                correlationId = correlationId.ifBlank { "corr_${UUID.randomUUID().toString().take(8)}" },
                sender = sender.trim().ifEmpty { "kernel" },
                recipient = recipient.trim().ifEmpty { "*" },
                topic = topic.trim().ifEmpty { "os.event" },
                payloadJson = payloadJson,
                createdAtMs = now,
                expiresAtMs = now + ttlMs.coerceIn(5_000L, 86_400_000L),
                attempts = 0,
                maxAttempts = maxAttempts.coerceIn(1, 10),
                status = IpcDeliveryStatus.PENDING
            )
            envelopes += item
            trimLocked()
            publishLocked(persist = true)
            item
        }
        _liveEvents.tryEmit(env)
        return env
    }

    fun poll(
        recipient: String? = null,
        topic: String? = null,
        includeAcked: Boolean = false,
        markDelivered: Boolean = true,
        limit: Int = 25
    ): List<IpcEnvelope> {
        val now = System.currentTimeMillis()
        return synchronized(ioLock) {
            var changed = false
            // Expire old undelivered envelopes first
            for (i in envelopes.indices) {
                val e = envelopes[i]
                if ((e.status == IpcDeliveryStatus.PENDING || e.status == IpcDeliveryStatus.DELIVERED) && now > e.expiresAtMs) {
                    envelopes[i] = e.copy(
                        status = IpcDeliveryStatus.DEAD_LETTER,
                        lastError = "TTL expired before ACK"
                    )
                    changed = true
                }
            }

            val recNorm = recipient?.trim()?.takeIf { it.isNotEmpty() && it != "*" }
            val topNorm = topic?.trim()?.takeIf { it.isNotEmpty() }

            val matchedIndices = envelopes.indices.filter { idx ->
                val e = envelopes[idx]
                val matchesRecipient = recNorm == null || e.recipient == "*" || e.recipient.equals(recNorm, ignoreCase = true)
                val matchesTopic = topNorm == null || e.topic.equals(topNorm, ignoreCase = true)
                val matchesStatus = if (includeAcked) true else {
                    e.status == IpcDeliveryStatus.PENDING || e.status == IpcDeliveryStatus.DELIVERED
                }
                matchesRecipient && matchesTopic && matchesStatus
            }.takeLast(limit.coerceIn(1, 100))

            val out = mutableListOf<IpcEnvelope>()
            for (idx in matchedIndices) {
                val e = envelopes[idx]
                val updated = if (markDelivered && e.status == IpcDeliveryStatus.PENDING) {
                    val nextAttempt = e.attempts + 1
                    val nextStatus = if (nextAttempt > e.maxAttempts) IpcDeliveryStatus.DEAD_LETTER else IpcDeliveryStatus.DELIVERED
                    changed = true
                    e.copy(
                        attempts = nextAttempt,
                        status = nextStatus,
                        lastError = if (nextStatus == IpcDeliveryStatus.DEAD_LETTER) "Exceeded max delivery attempts" else null
                    ).also { envelopes[idx] = it }
                } else {
                    e
                }
                out += updated
            }
            if (changed) publishLocked(persist = true)
            out
        }
    }

    fun ack(envelopeId: String, ackBy: String = "consumer"): IpcEnvelope? {
        return synchronized(ioLock) {
            val idx = envelopes.indexOfFirst { it.id == envelopeId }
            if (idx < 0) return null
            val updated = envelopes[idx].copy(
                status = IpcDeliveryStatus.ACKNOWLEDGED,
                ackedAtMs = System.currentTimeMillis(),
                ackBy = ackBy.trim().ifEmpty { "consumer" },
                lastError = null
            )
            envelopes[idx] = updated
            publishLocked(persist = true)
            updated
        }
    }

    fun nack(envelopeId: String, error: String): IpcEnvelope? {
        return synchronized(ioLock) {
            val idx = envelopes.indexOfFirst { it.id == envelopeId }
            if (idx < 0) return null
            val cur = envelopes[idx]
            val nextAttempts = cur.attempts + 1
            val nextStatus = if (nextAttempts >= cur.maxAttempts) {
                IpcDeliveryStatus.DEAD_LETTER
            } else {
                IpcDeliveryStatus.PENDING
            }
            val updated = cur.copy(
                attempts = nextAttempts,
                status = nextStatus,
                lastError = error.take(200)
            )
            envelopes[idx] = updated
            publishLocked(persist = true)
            updated
        }
    }

    fun sweepAndRecover(): Int {
        val now = System.currentTimeMillis()
        return synchronized(ioLock) {
            var recovered = 0
            for (i in envelopes.indices) {
                val e = envelopes[i]
                if (e.status == IpcDeliveryStatus.DEAD_LETTER && now <= e.expiresAtMs && e.attempts < e.maxAttempts) {
                    envelopes[i] = e.copy(status = IpcDeliveryStatus.PENDING, lastError = null)
                    recovered++
                }
            }
            val before = envelopes.size
            // Evict expired acked/dead-letter records older than 6 hours if bus holds many entries
            if (envelopes.size > 60) {
                val cutoff = now - 6 * 3_600_000L
                envelopes.removeAll { it.status == IpcDeliveryStatus.ACKNOWLEDGED && (it.ackedAtMs ?: it.createdAtMs) < cutoff }
            }
            val cleaned = before - envelopes.size
            if (recovered > 0 || cleaned > 0) {
                publishLocked(persist = true)
            }
            recovered + cleaned
        }
    }

    fun statusSnapshot(): IpcBusStatusSnapshot = _statusFlow.value

    private fun trimLocked() {
        if (envelopes.size > MAX_ENVELOPES) {
            val dropCount = envelopes.size - MAX_ENVELOPES
            repeat(dropCount) { envelopes.removeAt(0) }
        }
    }

    private fun publishLocked(persist: Boolean = false) {
        val snap = IpcBusStatusSnapshot(
            totalEnvelopes = envelopes.size,
            pendingCount = envelopes.count { it.status == IpcDeliveryStatus.PENDING },
            deliveredCount = envelopes.count { it.status == IpcDeliveryStatus.DELIVERED },
            acknowledgedCount = envelopes.count { it.status == IpcDeliveryStatus.ACKNOWLEDGED },
            deadLetterCount = envelopes.count { it.status == IpcDeliveryStatus.DEAD_LETTER },
            nextSeq = nextSeq,
            boundServiceConnected = boundConnected,
            recentEnvelopes = envelopes.takeLast(25).reversed()
        )
        _statusFlow.value = snap
        if (persist) {
            persistToDiskLocked()
        }
    }

    private fun persistToDiskLocked() {
        val dir = storageDir ?: return
        runCatching {
            val arr = JSONArray()
            envelopes.forEach { e ->
                arr.put(
                    JSONObject().apply {
                        put("id", e.id)
                        put("seq", e.seq)
                        put("correlationId", e.correlationId)
                        put("sender", e.sender)
                        put("recipient", e.recipient)
                        put("topic", e.topic)
                        put("payloadJson", e.payloadJson)
                        put("createdAtMs", e.createdAtMs)
                        put("expiresAtMs", e.expiresAtMs)
                        put("attempts", e.attempts)
                        put("maxAttempts", e.maxAttempts)
                        put("status", e.status.wire)
                        e.ackedAtMs?.let { put("ackedAtMs", it) }
                        e.ackBy?.let { put("ackBy", it) }
                        e.lastError?.let { put("lastError", it) }
                    }
                )
            }
            val root = JSONObject().apply {
                put("nextSeq", nextSeq)
                put("envelopes", arr)
            }
            AtomicFileStore.writeTextAtomic(File(dir, IPC_FILE), root.toString())
        }
    }

    private fun loadFromDisk() {
        val dir = storageDir ?: return
        val file = File(dir, IPC_FILE)
        val raw = AtomicFileStore.readTextOrNull(file) ?: return
        runCatching {
            val root = JSONObject(raw)
            nextSeq = root.optLong("nextSeq", 1L).coerceAtLeast(1L)
            val arr = root.optJSONArray("envelopes") ?: return
            envelopes.clear()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val statusWire = o.optString("status", "pending")
                val status = IpcDeliveryStatus.entries.firstOrNull { it.wire == statusWire } ?: IpcDeliveryStatus.PENDING
                envelopes += IpcEnvelope(
                    id = o.optString("id", "ipc_$i"),
                    seq = o.optLong("seq", i + 1L),
                    correlationId = o.optString("correlationId", ""),
                    sender = o.optString("sender", "kernel"),
                    recipient = o.optString("recipient", "*"),
                    topic = o.optString("topic", "os.event"),
                    payloadJson = o.optString("payloadJson", "{}"),
                    createdAtMs = o.optLong("createdAtMs", 0L),
                    expiresAtMs = o.optLong("expiresAtMs", Long.MAX_VALUE),
                    attempts = o.optInt("attempts", 0),
                    maxAttempts = o.optInt("maxAttempts", 3),
                    status = status,
                    ackedAtMs = if (o.has("ackedAtMs") && !o.isNull("ackedAtMs")) o.optLong("ackedAtMs") else null,
                    ackBy = o.optString("ackBy").takeIf { it.isNotEmpty() },
                    lastError = o.optString("lastError").takeIf { it.isNotEmpty() }
                )
            }
        }
    }

    companion object {
        private const val IPC_FILE = "ipc_bus.json"
        private const val MAX_ENVELOPES = 120
        private const val DEFAULT_TTL_MS = 3_600_000L
    }
}
