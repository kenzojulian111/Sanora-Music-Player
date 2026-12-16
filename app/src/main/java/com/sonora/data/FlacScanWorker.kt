package com.sonora.data

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException

class FlacScanWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        return try {
            val includeMediaStore = inputData.getBoolean(KEY_MEDIASTORE, false)
            val forceFull = inputData.getBoolean(KEY_FORCE_FULL, false)
            Log.i(TAG, "Scan started (includeMediaStore=$includeMediaStore, forceFull=$forceFull)")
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
