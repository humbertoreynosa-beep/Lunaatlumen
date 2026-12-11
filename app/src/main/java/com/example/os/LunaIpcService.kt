package com.example.os

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import com.example.background.BackgroundOperationManager
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Private bound Android Messenger Service providing real Android IPC transport
 * over [LunaIpcBus] between Activity/Compose UI, [LunaDaemonService], and workers.
 */
class LunaIpcService : Service() {

    private val clients = CopyOnWriteArraySet<Messenger>()
    private lateinit var messenger: Messenger

    override fun onCreate() {
        super.onCreate()
        messenger = Messenger(IncomingHandler(WeakReference(this)))
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    private fun ipcBus(): LunaIpcBus =
        BackgroundOperationManager.getInstance(applicationContext).ipcBus

    private fun handleMessage(msg: Message) {
        when (msg.what) {
            MSG_REGISTER_CLIENT -> {
                msg.replyTo?.let { clients.add(it) }
                ipcBus().setBoundServiceConnected(true)
            }
            MSG_UNREGISTER_CLIENT -> {
                msg.replyTo?.let { clients.remove(it) }
                if (clients.isEmpty()) {
                    ipcBus().setBoundServiceConnected(false)
                }
            }
            MSG_PING -> {
                val reply = Message.obtain(null, MSG_PONG).apply {
                    data = Bundle().apply {
                        putLong("timestamp_ms", System.currentTimeMillis())
                        putInt("pending", ipcBus().statusSnapshot().pendingCount)
                    }
                }
                msg.replyTo?.let { runCatching { it.send(reply) } }
            }
            MSG_SEND_ENVELOPE -> {
                val b = msg.data
                val env = ipcBus().send(
                    sender = b.getString(KEY_SENDER, "ipc_client"),
                    recipient = b.getString(KEY_RECIPIENT, "*"),
                    topic = b.getString(KEY_TOPIC, "os.event"),
                    payloadJson = b.getString(KEY_PAYLOAD, "{}"),
                    correlationId = b.getString(KEY_CORRELATION_ID, "")
                )
                broadcastEnvelope(env)
                msg.replyTo?.let { replyTo ->
                    val ackMsg = Message.obtain(null, MSG_ENVELOPE_DELIVERY).apply {
                        data = envelopeToBundle(env)
                    }
                    runCatching { replyTo.send(ackMsg) }
                }
            }
            MSG_ACK_ENVELOPE -> {
                val b = msg.data
                val id = b.getString(KEY_ENVELOPE_ID, "")
                val by = b.getString(KEY_SENDER, "ipc_client")
                if (id.isNotEmpty()) {
                    ipcBus().ack(id, by)
                }
            }
        }
    }

    private fun broadcastEnvelope(env: IpcEnvelope) {
        val deadClients = mutableListOf<Messenger>()
        clients.forEach { client ->
            val out = Message.obtain(null, MSG_ENVELOPE_DELIVERY).apply {
                data = envelopeToBundle(env)
            }
            val ok = runCatching { client.send(out) }.isSuccess
            if (!ok) deadClients += client
        }
        clients.removeAll(deadClients.toSet())
    }

    private class IncomingHandler(
        private val serviceRef: WeakReference<LunaIpcService>
    ) : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            serviceRef.get()?.handleMessage(msg)
        }
    }

    companion object {
        const val MSG_REGISTER_CLIENT = 1
        const val MSG_UNREGISTER_CLIENT = 2
        const val MSG_PING = 3
        const val MSG_PONG = 4
        const val MSG_SEND_ENVELOPE = 5
        const val MSG_ACK_ENVELOPE = 6
        const val MSG_ENVELOPE_DELIVERY = 7

        const val KEY_ENVELOPE_ID = "envelope_id"
        const val KEY_SENDER = "sender"
        const val KEY_RECIPIENT = "recipient"
        const val KEY_TOPIC = "topic"
        const val KEY_PAYLOAD = "payload"
        const val KEY_CORRELATION_ID = "correlation_id"
        const val KEY_SEQ = "seq"

        fun envelopeToBundle(env: IpcEnvelope): Bundle = Bundle().apply {
            putString(KEY_ENVELOPE_ID, env.id)
            putLong(KEY_SEQ, env.seq)
            putString(KEY_CORRELATION_ID, env.correlationId)
            putString(KEY_SENDER, env.sender)
            putString(KEY_RECIPIENT, env.recipient)
            putString(KEY_TOPIC, env.topic)
            putString(KEY_PAYLOAD, env.payloadJson)
        }

        fun bindClient(
            context: Context,
            ipcBus: LunaIpcBus,
            onEnvelopeReceived: (Bundle) -> Unit = {}
        ): BoundIpcClient {
            val client = BoundIpcClient(context.applicationContext, ipcBus, onEnvelopeReceived)
            client.bind()
            return client
        }
    }
}

class BoundIpcClient(
    private val appContext: Context,
    private val ipcBus: LunaIpcBus,
    private val onEnvelopeReceived: (Bundle) -> Unit
) {
    private var serverMessenger: Messenger? = null
    private var bound = false
    private val replyMessenger = Messenger(
        object : Handler(Looper.getMainLooper()) {
            override fun handleMessage(msg: Message) {
                if (msg.what == LunaIpcService.MSG_ENVELOPE_DELIVERY) {
                    onEnvelopeReceived(msg.data)
                }
            }
        }
    )

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val srv = Messenger(service)
            serverMessenger = srv
            ipcBus.setBoundServiceConnected(true)
            val reg = Message.obtain(null, LunaIpcService.MSG_REGISTER_CLIENT).apply {
                replyTo = replyMessenger
            }
            runCatching { srv.send(reg) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serverMessenger = null
            ipcBus.setBoundServiceConnected(false)
        }
    }

    fun bind() {
        if (bound) return
        val intent = Intent(appContext, LunaIpcService::class.java)
        bound = runCatching {
            appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
    }

    fun sendViaMessenger(sender: String, recipient: String, topic: String, payloadJson: String): Boolean {
        val srv = serverMessenger ?: return false
        val msg = Message.obtain(null, LunaIpcService.MSG_SEND_ENVELOPE).apply {
            replyTo = replyMessenger
            data = Bundle().apply {
                putString(LunaIpcService.KEY_SENDER, sender)
                putString(LunaIpcService.KEY_RECIPIENT, recipient)
                putString(LunaIpcService.KEY_TOPIC, topic)
                putString(LunaIpcService.KEY_PAYLOAD, payloadJson)
            }
        }
        return runCatching { srv.send(msg) }.isSuccess
    }

    fun unbind() {
        if (!bound) return
        serverMessenger?.let { srv ->
            val unreg = Message.obtain(null, LunaIpcService.MSG_UNREGISTER_CLIENT).apply {
                replyTo = replyMessenger
            }
            runCatching { srv.send(unreg) }
        }
        runCatching { appContext.unbindService(connection) }
        bound = false
        serverMessenger = null
        ipcBus.setBoundServiceConnected(false)
    }
}
