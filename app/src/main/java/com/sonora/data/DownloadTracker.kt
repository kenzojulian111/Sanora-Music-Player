package com.sonora.data

import android.content.Context
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import androidx.work.workDataOf
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID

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
    private val app = context.applicationContext
    private val prefs by lazy { app.getSharedPreferences("sonora_download_jobs", Context.MODE_PRIVATE) }
    private val gson by lazy { com.google.gson.Gson() }
    private val workManager = WorkManager.getInstance(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeStates = listOf(WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED)
    private fun jobs(states: List<WorkInfo.State>) = workManager.getWorkInfosFlow(
        WorkQuery.Builder.fromTags(listOf(DOWNLOAD_WORK_TAG)).addStates(states).build()
    )

    val completed = LibraryDatabase.get(app).cache().observeDownloadCount().distinctUntilChanged()

    // Library needs only a percentage. Don't load job metadata or scan terminal work here.
    val activeProgress = jobs(activeStates).map { infos ->
        infos.maxOfOrNull { it.progress.getInt(KEY_DOWNLOAD_PROGRESS, 0).coerceIn(0, 100) }
    }.distinctUntilChanged()

    // The details screen also shows failed jobs for retry. Keep only the current work IDs,
    // so a retry reads the new snapshot and byte updates never reparse the entire history.
    val downloads = flow<Map<String, DownloadState>> {
        var previous = emptyMap<UUID, DownloadState>()
        jobs(activeStates + WorkInfo.State.FAILED).collect { infos ->
            val states = mutableMapOf<UUID, DownloadState>()
            val visible = mutableMapOf<String, DownloadState>()
            for (info in infos) {
                val stage = info.stage()
                val old = previous[info.id]
                val state = when {
                    old == null -> loadState(info, stage)
                    old.stage == stage -> old
                    else -> old.copy(stage = stage)
                }
                states[info.id] = state
                if (stage !is DownloadStage.Failed || state.videoId !in visible) visible[state.videoId] = state
            }
            previous = states
            emit(visible)
        }
    }.flowOn(Dispatchers.IO)

    internal val artworkIssues = kotlinx.coroutines.flow.MutableStateFlow(emptySet<String>())

    init {
        scope.launch {
            try { recoverDownloadRegistry(app) }
            catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (e: Exception) { android.util.Log.w("SonoraDownload", "Could not recover old download registry", e) }
            try { artworkIssues.value = migrateDownloadArtwork(app) }
            catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (e: Exception) { android.util.Log.w("SonoraDownload", "Could not migrate download covers", e) }
        }
    }

    private fun WorkInfo.stage(): DownloadStage = when (state) {
        WorkInfo.State.RUNNING -> when (progress.getString(KEY_DOWNLOAD_STAGE)) {
            "REMUXING" -> DownloadStage.Remuxing
            "COMPLETED" -> DownloadStage.Completed
            else -> DownloadStage.Downloading(progress.getInt(KEY_DOWNLOAD_PROGRESS, 0).coerceIn(0, 100),
                progress.getLong(KEY_DOWNLOAD_BYTES, 0), progress.getLong(KEY_DOWNLOAD_TOTAL, 0))
        }
        WorkInfo.State.FAILED -> DownloadStage.Failed(outputData.getString(YtmDownloadWorker.KEY_ERROR).orEmpty("Download failed"))
        WorkInfo.State.SUCCEEDED -> DownloadStage.Completed
        WorkInfo.State.CANCELLED -> DownloadStage.Cancelled
        else -> DownloadStage.Queued
    }

    private fun loadState(info: WorkInfo, stage: DownloadStage): DownloadState {
        val videoId = info.tags.firstOrNull { it.startsWith("video:") }?.removePrefix("video:") ?: info.id.toString()
        val track = runCatching { gson.fromJson(prefs.getString(videoId, null), Track::class.java) }.getOrNull()
        return DownloadState(videoId, track?.title ?: "YouTube Music download", track?.artist.orEmpty(),
            track?.album.orEmpty(), track?.artworkUri, stage, track?.mimeType, track?.folder,
            info.outputData.getString(YtmDownloadWorker.KEY_URI))
    }

    fun cancelDownload(videoId: String) {
        workManager.cancelAllWorkByTag("video:$videoId")
    }

    fun retryDownload(videoId: String) {
        runCatching { gson.fromJson(prefs.getString(videoId, null), Track::class.java) }.getOrNull()?.let {
            YtmDownloadWorker.enqueue(app, it, retry = true)
        }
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
