package com.example.background

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.os.ServiceLifecycleState
import com.example.os.SystemServiceSupervisor

/**
 * Android WorkManager worker providing durable periodic and on-demand background execution
 * for Luna.OsX across app closes and device reboots, with telemetry & failure streak tracking.
 */
class LunaBackgroundWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val source = inputData.getString(KEY_SOURCE) ?: "workmanager"
        val manager = BackgroundOperationManager.getInstance(applicationContext)
        return try {
            if (source.startsWith("order")) {
                manager.serviceSupervisor.updateObservedState(
                    SystemServiceSupervisor.SVC_WORKMANAGER_SCHEDULER,
                    ServiceLifecycleState.RUNNING,
                    "Processing unattended orders ($source)"
                )
                val processed = manager.processPendingOrders(source = source)
                manager.store.clearFailureStreak()
                manager.ipcBus.send(
                    sender = "workmanager.scheduler",
                    recipient = "*",
                    topic = "worker.orders_processed",
                    payloadJson = """{"source":"$source","processed":$processed}"""
                )
            } else {
                manager.serviceSupervisor.updateObservedState(
                    SystemServiceSupervisor.SVC_WORKMANAGER_SCHEDULER,
                    ServiceLifecycleState.RUNNING,
                    "Running sweep ($source)"
                )
                val snap = manager.executeMaintenanceSweep(source = source)
                manager.store.clearFailureStreak()
                manager.ipcBus.send(
                    sender = "workmanager.scheduler",
                    recipient = "*",
                    topic = "worker.sweep_completed",
                    payloadJson = """{"source":"$source","sweepCount":${snap.sweepCount}}"""
                )
            }
            Result.success()
        } catch (t: Throwable) {
            val errMsg = t.message ?: t.javaClass.simpleName
            Log.e(TAG, "Background sweep failed (attempt=$runAttemptCount)", t)
            manager.store.recordWorkerFailure("worker($source): $errMsg")
            manager.diagnosticsEngine.recordEvent("error", "workmanager", "Sweep failed: $errMsg")
            manager.serviceSupervisor.updateObservedState(
                SystemServiceSupervisor.SVC_WORKMANAGER_SCHEDULER,
                ServiceLifecycleState.DEGRADED,
                "Last sweep failed",
                errMsg
            )
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val KEY_SOURCE = "source"
        private const val TAG = "LunaBgWorker"
    }
}
