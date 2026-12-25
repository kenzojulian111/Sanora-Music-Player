package com.sonora.playback

import android.content.Context
import android.media.AudioManager
import com.sonora.audio.HardwareAudioProfiler
import com.sonora.core.audio.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** Auto is a policy. The renderer may instead report a concrete native, USB or Media3 stream. */
data class OutputBackendUiState(
    val selectedBackend: OutputBackend = OutputBackend.Auto,
    val isSwitching: Boolean = false,
    val activeBackend: String? = null,
    val switchError: String? = null,
)

internal fun AudioSignalPathDiagnostics.openBackend(): String? {
    val client = clientStream
    // The JNI snapshot carries an API name even before any stream exists.
    if ((client.actualRate ?: 0) <= 0 || client.streamState == "Closed" || client.streamState == "Stopped" || client.streamState == "Disconnected" ||
        negotiation?.phase == RoutePhase.CLOSED || negotiation?.phase == RoutePhase.FAILED) return null
    return client.backend.takeIf { it.isNotBlank() }
}

internal fun String?.nativeBackend(): OutputBackend? = when {
    this == null || contains("Media3", true) -> null
    // The existing DirectPcm branch can report a permitted USB transport. Keep its
    // actual label for display; map only for verification and rollback.
    contains("AudioTrack", true) || equals("USB isochronous", true) -> OutputBackend.DirectPcm
    contains("AAudio", true) || contains("Oboe", true) -> OutputBackend.AAudio
    else -> null
}

/** Auto is a preference, never an assertion that this transport actually opened. */
internal fun OutputBackend.firstNativeOutput(): OutputBackend =
    if (this == OutputBackend.Auto) OutputBackend.AAudio else this

internal data class OutputPolicy(val backend: OutputBackend, val route: PlatformRouteInfo = PlatformRouteInfo()) {
    val mixerFree get() = route.settings?.mixerFree == true
}

/** Service main looper owns transitions. A request token prevents a stale renderer completing a new switch. */
internal class OutputBackendController {
    private val mutable = MutableStateFlow(OutputBackendUiState())
    val state = mutable.asStateFlow()
    class Request(val target: OutputBackend, val previous: OutputBackend)
    private var pending: Request? = null
    val selected get() = state.value.selectedBackend

    fun restore(saved: OutputBackend) {
        if (pending == null && selected != saved) mutable.value = state.value.copy(selectedBackend = saved, switchError = null)
    }

    fun begin(target: OutputBackend): Request? {
        val old = state.value
        if (pending != null || (target == selected && old.switchError == null)) return null
        val request = Request(target, old.activeBackend.nativeBackend() ?: selected)
        pending = request
        mutable.value = old.copy(selectedBackend = target, isSwitching = true, switchError = null)
        return request
    }

    fun report(actual: String?) {
        if (actual != state.value.activeBackend) mutable.value = state.value.copy(activeBackend = actual)
    }

    fun resumeVerification(request: Request): Boolean {
        if (pending != null || selected != request.target) return false
        pending = request
        mutable.value = state.value.copy(isSwitching = true)
        return true
    }

    fun restoring(request: Request) {
        if (pending === request) mutable.value = state.value.copy(selectedBackend = request.previous)
    }

    fun finish(request: Request, error: String? = null) {
        if (pending !== request) return
        pending = null
        val actual = state.value.activeBackend
        val choice = if (error == null) request.target else actual.nativeBackend() ?: request.previous
        mutable.value = OutputBackendUiState(choice, activeBackend = actual, switchError = error)
    }
}

/** Reuse the per-output preference already read by the engine. Never rewrite EQ/lock flags on a backend tap. */
internal interface BackendStore {
    suspend fun policy(): OutputPolicy
    suspend fun read(): OutputBackend = policy().backend
    suspend fun save(backend: OutputBackend, route: String?): String
}

internal class BackendPreferences(private val context: Context) : BackendStore {
    private fun routeKey(): String {
        val profile = HardwareAudioProfiler.inspect(context.getSystemService(AudioManager::class.java))
        return DeviceAudioProfileStore(context).load(profile).key
    }

    override suspend fun policy(): OutputPolicy = withContext(Dispatchers.IO) {
        val profile = HardwareAudioProfiler.inspect(context.getSystemService(AudioManager::class.java))
        val settings = DeviceAudioProfileStore(context).load(profile)
        val saved = context.getSharedPreferences("audio_devices", 0).getString("${settings.key}/backend", null)
            ?: context.getSharedPreferences("sonora_playback_settings", 0).getString("preferredBackend", null)
        val selected = OutputBackend.entries.firstOrNull { it.name == saved } ?: OutputBackend.Auto
        OutputPolicy(selected, PlatformRouteInfo(profile = profile, settings = settings))
    }

    override suspend fun save(backend: OutputBackend, route: String?): String = withContext(Dispatchers.IO) {
        val key = route ?: routeKey()
        context.getSharedPreferences("audio_devices", 0).edit().putString("$key/backend", backend.name).apply()
        key
    }
}
