package com.example.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.os.ServiceLifecycleState
import com.example.os.SystemServiceSupervisor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Play-compliant `dataSync` foreground daemon service for persistent interactive Luna.OsX background loops,
 * watchdog sweeps, API 34/35 timeout compliance, and live capability execution when enabled by the user.
 */
class LunaDaemonService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loopJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = BackgroundOperationManager.getInstance(applicationContext)
        if (intent?.action == ACTION_STOP_DAEMON) {
            isInstanceAlive = false
            manager.store.updateConfig { it.copy(daemonEnabled = false) }
            manager.store.updateRuntimeFlags(daemonRunning = false)
            manager.serviceSupervisor.updateObservedState(
                SystemServiceSupervisor.SVC_DAEMON_FOREGROUND,
                ServiceLifecycleState.STOPPED,
                "Stopped by user action"
            )
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        ensureNotificationChannel()
        val notification = buildNotification(
            contentText = getString(R.string.bg_daemon_text)
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to enter foreground for LunaDaemonService", t)
            isInstanceAlive = false
            manager.store.updateRuntimeFlags(daemonRunning = false)
            manager.diagnosticsEngine.recordEvent("warn", "daemon", "FGS promotion blocked: ${t.message}")
            manager.serviceSupervisor.updateObservedState(
                SystemServiceSupervisor.SVC_DAEMON_FOREGROUND,
                ServiceLifecycleState.FAILED,
                "FGS start failed",
                t.message
            )
            stopSelf()
            return START_NOT_STICKY
        }

        isInstanceAlive = true
        manager.store.recordDaemonHeartbeat()
        manager.serviceSupervisor.updateObservedState(
            SystemServiceSupervisor.SVC_DAEMON_FOREGROUND,
            ServiceLifecycleState.RUNNING,
            "Foreground dataSync daemon active"
        )
        manager.ipcBus.send(
            sender = "daemon.foreground",
            recipient = "*",
            topic = "daemon.started",
            payloadJson = """{"startId":$startId}"""
        )

        if (loopJob?.isActive != true) {
            loopJob = scope.launch {
                while (isActive) {
                    val snap = manager.store.currentSnapshot()
                    if (!snap.config.daemonEnabled) {
                        stopSelfCleanly()
                        break
                    }
                    runCatching {
                        manager.store.recordDaemonHeartbeat()
                        val updated = manager.executeMaintenanceSweep("daemon")
                        updateNotificationText(updated.lastSweepSummary)
                    }.onFailure { err ->
                        manager.store.recordWorkerFailure("daemon: ${err.message ?: err.javaClass.simpleName}")
                        manager.diagnosticsEngine.recordEvent("error", "daemon", "Daemon tick failed: ${err.message}")
                    }
                    delay(DAEMON_TICK_MS)
                }
            }
        }

        return START_STICKY
    }

    /**
     * Android 14/15 (API 34+) `dataSync` foreground service time-limit safeguard.
     * Stops foreground cleanly, records diagnostics, and hands off continuation to WorkManager.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        val manager = BackgroundOperationManager.getInstance(applicationContext)
        isInstanceAlive = false
        manager.store.updateConfig { it.copy(daemonEnabled = false) }
        manager.store.updateRuntimeFlags(daemonRunning = false)
        manager.diagnosticsEngine.recordEvent(
            "warn",
            "daemon",
            "Foreground service timeout reached (startId=$startId, type=$fgsType); handing off to WorkManager"
        )
        manager.ipcBus.send(
            sender = "daemon.foreground",
            recipient = "ui",
            topic = "daemon.timeout",
            payloadJson = """{"startId":$startId,"fgsType":$fgsType}"""
        )
        manager.serviceSupervisor.updateObservedState(
            SystemServiceSupervisor.SVC_DAEMON_FOREGROUND,
            ServiceLifecycleState.STOPPED,
            "Handed off after FGS quota timeout"
        )
        if (manager.store.currentSnapshot().config.persistentEnabled) {
            manager.enqueueImmediateWorkManagerSweep()
        }
        stopSelfCleanly()
    }

    private fun stopSelfCleanly() {
        isInstanceAlive = false
        loopJob?.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun updateNotificationText(summary: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching {
            nm.notify(NOTIFICATION_ID, buildNotification(summary.take(120)))
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val launchPending = PendingIntent.getActivity(
            this,
            10,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, LunaDaemonService::class.java).apply {
            action = ACTION_STOP_DAEMON
        }
        val stopPending = PendingIntent.getService(
            this,
            11,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.bg_daemon_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setContentIntent(launchPending)
            .addAction(0, getString(R.string.bg_daemon_stop), stopPending)
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.bg_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.bg_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        isInstanceAlive = false
        loopJob?.cancel()
        scope.cancel()
        val manager = BackgroundOperationManager.getInstance(applicationContext)
        manager.store.updateRuntimeFlags(daemonRunning = false)
        manager.serviceSupervisor.updateObservedState(
            SystemServiceSupervisor.SVC_DAEMON_FOREGROUND,
            ServiceLifecycleState.STOPPED,
            "Service destroyed"
        )
        super.onDestroy()
    }

    companion object {
        private const val TAG = "LunaDaemonSvc"
        private const val CHANNEL_ID = "luna_bg_daemon"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_STOP_DAEMON = "com.example.background.ACTION_STOP_DAEMON"
        private const val DAEMON_TICK_MS = 60_000L

        @Volatile
        var isInstanceAlive: Boolean = false
            internal set

        fun start(context: Context) {
            val intent = Intent(context.applicationContext, LunaDaemonService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.applicationContext.startForegroundService(intent)
                } else {
                    context.applicationContext.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            isInstanceAlive = false
            val intent = Intent(context.applicationContext, LunaDaemonService::class.java)
            runCatching {
                context.applicationContext.stopService(intent)
            }
        }
    }
}
