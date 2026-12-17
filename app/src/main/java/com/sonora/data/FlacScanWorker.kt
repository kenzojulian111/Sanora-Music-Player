package com.sonora.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException

class FlacScanWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    /**
     * Scans can run far longer than WorkManager's ten-minute execution limit
     * (a full rescan re-reads every FLAC through SAF), so the worker is
     * promoted to a foreground service when the platform allows it.
     */
    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo()
    private fun foregroundInfo(): ForegroundInfo {
        val context = applicationContext
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL_ID, "Library scan", NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("SONORA")
            .setContentText("Scanning local music")
            .setOngoing(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }
    override suspend fun doWork(): Result {
        return try {
            val includeMediaStore = inputData.getBoolean(KEY_MEDIASTORE, false)
            val forceFull = inputData.getBoolean(KEY_FORCE_FULL, false)
            Log.i(TAG, "Scan started (includeMediaStore=$includeMediaStore, forceFull=$forceFull)")
            // A background-started worker may not be allowed to become a
            // foreground service; the scan then keeps the ten-minute budget.
            runCatching { setForeground(foregroundInfo()) }
                .onFailure { Log.w(TAG, "Foreground promotion unavailable", it) }
            var lastProgressAt = 0L
            val startedAt = android.os.SystemClock.elapsedRealtime()
            FlacLibraryScanner(applicationContext).scan(includeMediaStore, forceFull, progress = { message ->
                val now = android.os.SystemClock.elapsedRealtime()
                if (now-lastProgressAt >= 250 || !message.contains("\u00b7")) {
                    setProgress(workDataOf(KEY_PROGRESS to message.take(MAX_PROGRESS_CHARS)))
                    lastProgressAt = now
                }
            })
            setProgress(workDataOf(KEY_PROGRESS to "Scan completed"))
            Log.i(TAG, "Scan completed durationMs=${android.os.SystemClock.elapsedRealtime()-startedAt}")
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e(TAG, "Local library scan failed", error)
            Result.failure(workDataOf(KEY_ERROR to (error.message ?: "Local library scan failed").take(MAX_ERROR_CHARS)))
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "sonora-local-library-scan"
        const val KEY_MEDIASTORE = "include_media_store"
        const val KEY_FORCE_FULL = "force_full_scan"
        const val KEY_PROGRESS = "progress_message"
        const val KEY_ERROR = "error_message"
        private const val TAG = "SonoraLibraryScan"
        private const val CHANNEL_ID = "library-scan"
        private const val NOTIFICATION_ID = 42
        private const val MAX_PROGRESS_CHARS = 160
        private const val MAX_ERROR_CHARS = 512
    }
}

object FlacScanScheduler {
    fun enqueue(
        context: Context,
        includeMediaStore: Boolean,
        forceFull: Boolean = false,
        policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP,
    ) {
        val work = OneTimeWorkRequestBuilder<FlacScanWorker>()
            .setInputData(Data.Builder()
                .putBoolean(FlacScanWorker.KEY_MEDIASTORE, includeMediaStore)
                .putBoolean(FlacScanWorker.KEY_FORCE_FULL, forceFull)
                .build())
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            FlacScanWorker.UNIQUE_WORK_NAME, policy, work,
        )
    }
}
