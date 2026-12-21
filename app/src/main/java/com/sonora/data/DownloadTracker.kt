package com.sonora.data

import android.content.Context
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import java.util.concurrent.ConcurrentHashMap

sealed class DownloadStage {
    object Queued : DownloadStage()
    data class Downloading(val percent: Int, val bytesRead: Long, val totalBytes: Long) : DownloadStage()
    object Remuxing : DownloadStage()
    object Completed : DownloadStage()
    data class Failed(val error: String) : DownloadStage()
    object Cancelled : DownloadStage()
}

data class DownloadState(
    val videoId: String,
    val title: String,
    val artist: String,
    val album: String,
    val artworkUri: String?,
    val stage: DownloadStage,
    val mimeType: String?,
    val folder: String?,
    val uri: String?,
)

object DownloadStageSerialiser {
    fun toString(stage: DownloadStage): String = when (stage) {
        is DownloadStage.Queued -> "QUEUED"
        is DownloadStage.Downloading -> "DOWNLOADING"
        is DownloadStage.Remuxing -> "REMUXING"
        is DownloadStage.Completed -> "COMPLETED"
        is DownloadStage.Failed -> "FAILED"
        is DownloadStage.Cancelled -> "CANCELLED"
    }
}

const val DOWNLOAD_WORK_TAG = "sonora-download"

const val KEY_DOWNLOAD_STAGE = "download_stage"
const val KEY_DOWNLOAD_PROGRESS = "download_progress"
const val KEY_DOWNLOAD_BYTES = "download_bytes"
const val KEY_DOWNLOAD_TOTAL = "download_total"

fun workDataForDownload(stage: DownloadStage, progress: Int = 0, bytesRead: Long = 0, totalBytes: Long = 0): androidx.work.Data {
    return workDataOf(
        KEY_DOWNLOAD_STAGE to DownloadStageSerialiser.toString(stage),
        KEY_DOWNLOAD_PROGRESS to progress,
        KEY_DOWNLOAD_BYTES to bytesRead,
        KEY_DOWNLOAD_TOTAL to totalBytes,
    )
}

class DownloadTracker private constructor(context: Context) {
    private val _downloads = MutableStateFlow(emptyMap<String, DownloadState>())
    val downloads: StateFlow<Map<String, DownloadState>> = _downloads.asStateFlow()
    private val workManager = WorkManager.getInstance(context.applicationContext)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        scope.launch {
            workManager.getWorkInfosByTagLiveData(DOWNLOAD_WORK_TAG).observeForever { infos ->
                val map = mutableMapOf<String, DownloadState>()
                for (info in infos) {
                    val videoId = info.tags.firstOrNull { it.startsWith("video:") }?.removePrefix("video:") ?: info.id.toString()
                    val title = ""
                    val artist = ""
                    val album = ""
                    val artworkUri: String? = null
                    val mimeType: String? = null
                    val folder: String? = null
                    val uri: String? = null

                    val stage = when {
                        info.state == WorkInfo.State.ENQUEUED -> DownloadStage.Queued
                        info.state == WorkInfo.State.RUNNING -> {
                            val progress = info.progress.getInt(KEY_DOWNLOAD_PROGRESS, 0)
                            val bytesRead = info.progress.getLong(KEY_DOWNLOAD_BYTES, 0)
                            val totalBytes = info.progress.getLong(KEY_DOWNLOAD_TOTAL, 0)
                            if (progress >= 100) DownloadStage.Remuxing
                            else DownloadStage.Downloading(progress.coerceIn(0, 100), bytesRead, totalBytes)
                        }
                        info.state == WorkInfo.State.SUCCEEDED -> DownloadStage.Completed
                        info.state == WorkInfo.State.FAILED -> DownloadStage.Failed(info.outputData.getString(YtmDownloadWorker.KEY_ERROR).orEmpty("Download failed"))
                        info.state == WorkInfo.State.CANCELLED -> DownloadStage.Cancelled
                        else -> DownloadStage.Queued
                    }

                    map[videoId] = DownloadState(videoId, title, artist, album, artworkUri, stage, mimeType, folder, uri)
                }
                _downloads.value = map.toMap()
            }
        }
    }

    fun cancelDownload(videoId: String) {
        workManager.cancelAllWorkByTag("video:$videoId")
    }

    fun retryDownload(videoId: String) {
        // Retry re-queues the download; input data is not stored in WorkInfo,
        // so retry is a no-op until download metadata is persisted separately.
    }

    fun activeCount(): Int {
        return _downloads.value.values.count { it.stage is DownloadStage.Queued || it.stage is DownloadStage.Downloading || it.stage == DownloadStage.Remuxing }
    }

    fun completedCount(): Int {
        return _downloads.value.values.count { it.stage == DownloadStage.Completed }
    }

    companion object {
        @Volatile private var instance: DownloadTracker? = null
        fun get(context: Context): DownloadTracker {
            return instance ?: synchronized(this) {
                instance ?: DownloadTracker(context.applicationContext).also { instance = it }
            }
        }
    }
}

private fun String?.orEmpty(default: String): String = this?.takeIf { it.isNotEmpty() } ?: default
