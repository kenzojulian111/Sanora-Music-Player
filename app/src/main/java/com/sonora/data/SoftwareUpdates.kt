package com.sonora.data

import com.sonora.R
import android.content.Context
import android.os.Build
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sonora.BuildConfig
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.io.IOException

internal const val DAY = 86_400_000L
internal data class UpdatePreferences(
    val auto: Boolean = true, val lastCheck: Long = 0, val snoozedVersionTag: String = "",
    val until: Long = 0, val etag: String? = null, val cached: String? = null,
) {
    fun due(now: Long) = auto && (lastCheck == 0L || now - lastCheck !in 0L until DAY)
    fun prompt(tag: String, now: Long, debug: Boolean, id: String) = auto && !debug && id == "com.sonora" &&
        (tag != snoozedVersionTag || now >= until)
    fun snooze(tag: String, now: Long) = copy(snoozedVersionTag = tag, until = now + DAY)
}

private class UpdateStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "software-update.json"))
    fun load(): UpdatePreferences = runCatching {
        val data = JSONObject(file.readFully().decodeToString())
        UpdatePreferences(data.optBoolean("auto", true), data.optLong("lastCheck"), data.optString("snoozedVersionTag"),
            data.optLong("until"), data.optString("etag").ifBlank { null }, data.optString("cached").ifBlank { null })
    }.getOrDefault(UpdatePreferences())

    fun save(p: UpdatePreferences) {
        val output = file.startWrite()
        try {
            output.write(JSONObject().put("auto", p.auto).put("lastCheck", p.lastCheck)
                .put("snoozedVersionTag", p.snoozedVersionTag).put("until", p.until)
                .put("etag", p.etag).put("cached", p.cached).toString().encodeToByteArray())
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }
}

internal sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data object Available : UpdateState
    data class Downloading(val bytes: Long) : UpdateState
    data object Verifying : UpdateState
    data class ReadyToInstall(val file: File) : UpdateState
    data class Error(val reason: UpdateFailure, val duringCheck: Boolean = false) : UpdateState
}

internal class UpdateSession {
    var release by mutableStateOf<Release?>(null)
        private set
    var state by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set
    var visible by mutableStateOf(false)
    private var prompted = false
    val busy get() = state is UpdateState.Downloading || state == UpdateState.Verifying || state == UpdateState.Checking

    fun checking() { state = UpdateState.Checking }
    fun checked(result: Release?, prompt: Boolean, manual: Boolean) {
        release = result
        if (result == null) visible = false
        state = if (result == null) UpdateState.UpToDate else UpdateState.Available
        if (result != null && (manual || (prompt && !prompted))) {
            visible = true
            prompted = true
        }
    }
    fun downloading(bytes: Long) { state = UpdateState.Downloading(bytes) }
    fun verifying() { state = UpdateState.Verifying }
    fun ready(file: File) { state = UpdateState.ReadyToInstall(file) }
    fun cancelled() { state = UpdateState.Available }
    fun failed(reason: UpdateFailure) { state = UpdateState.Error(reason, state == UpdateState.Checking) }
}

// Process lifetime keeps transfers independent of navigation and activity recreation.
internal object SoftwareUpdates {
    val session = UpdateSession()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val storage = Dispatchers.IO.limitedParallelism(1)
    private lateinit var app: android.app.Application
    private lateinit var store: UpdateStore
    private var prefs by mutableStateOf(UpdatePreferences())
    val auto get() = prefs.auto
    var initialized by mutableStateOf(false)
        private set
    private var request: UpdateRequest? = null

    private fun persist(value: UpdatePreferences) {
        prefs = value
        scope.launch(storage) { runCatching { store.save(value) } }
    }
    fun setAuto(enabled: Boolean) = persist(prefs.copy(auto = enabled))
    fun snooze() {
        session.release?.let { persist(prefs.snooze(it.tag, System.currentTimeMillis())) }
        session.visible = false
    }
    private fun parse(raw: String) = UpdateChecker.parse(raw, BuildConfig.VERSION_NAME, Build.SUPPORTED_ABIS.toList())
    private fun prompt(tag: String) = prefs.prompt(tag, System.currentTimeMillis(), BuildConfig.DEBUG, app.packageName)

    fun start(context: Context) {
        if (::app.isInitialized) {
            if (initialized && prefs.due(System.currentTimeMillis()) && !session.visible && session.state !is UpdateState.ReadyToInstall) check(false)
            return
        }
        app = context.applicationContext as android.app.Application
        scope.launch {
            val (saved, release) = withContext(storage) {
                runCatching { cleanUpdates(app) }
                store = UpdateStore(app)
                val p = store.load()
                p to runCatching { p.cached?.let(::parse) }.getOrNull()
            }
            prefs = saved
            initialized = true
            val due = saved.due(System.currentTimeMillis())
            if (release != null) session.checked(release, !due && prompt(release.tag), false)
            if (due) check(false)
        }
    }

    fun check(manual: Boolean = true) {
        if (!initialized || session.busy) return
        session.visible = false
        session.checking()
        persist(prefs.copy(lastCheck = System.currentTimeMillis()))
        val previous = prefs
        scope.launch {
            try {
                val (raw, etag, release) = withContext(Dispatchers.IO) {
                    val (raw, etag) = UpdateRequest().latest(previous.etag, previous.cached)
                    Triple(raw, etag, parse(raw))
                }
                persist(prefs.copy(cached = raw, etag = etag))
                session.checked(release, release != null && prompt(release.tag), manual)
            } catch (e: Exception) {
                session.failed(e.description())
            }
        }
    }

    fun cancel() { request?.cancel() }
    fun download() {
        val release = session.release ?: return
        if (session.busy || release.apk == null) return
        val transfer = UpdateRequest()
        request = transfer
        session.downloading(0)
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    transfer.download(app, release, session::downloading, session::verifying)
                }
                session.ready(file)
            } catch (e: Exception) {
                if (transfer.cancelled) session.cancelled() else session.failed(e.description())
            } finally {
                request = null
            }
        }
    }
    private fun Exception.description() = when (this) {
        is UpdateFailure -> this
        is IOException -> UpdateFailure(R.string.upd_offline)
        else -> UpdateFailure(R.string.upd_data)
    }
}
