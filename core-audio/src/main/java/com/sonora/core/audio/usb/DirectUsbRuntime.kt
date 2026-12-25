package com.sonora.core.audio.usb

import android.content.Context
import android.content.SharedPreferences
import com.sonora.core.audio.NativeEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.sonora.core.audio.SourceStreamInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach

const val DIRECT_USB_BACKEND = "Direct USB (UAC)"

data class DirectUsbStatus(
    val enabled: Boolean = true,
    val busy: Boolean = false,
    val active: Boolean = false,
    val sessionId: Long = 0,
    val volume: UsbVolumeState = UsbVolumeState(),
    val switching: Boolean = false,
    val attachmentId: Long? = null,
    val failure: String? = null,
    val reconnect: Boolean = false,
    val releaseFailed: Boolean = false,
    val report: String = "",
    val overview: String? = null,
    val hardwareAvailable: Boolean = false,
    internal val hardwareAttachment: Long? = null,
) {
    val hardwareRequested: Boolean get() = hardwareAttachment != null
}

internal fun DirectUsbStatus.afterDeviceRefresh(devices: List<UsbAudioDeviceInfo>): DirectUsbStatus =
    if (switching && !busy && devices.none { it.playbackAttached }) copy(switching = false) else this

/** Granting Android access never grants hardware volume control. Consent lives for one attachment. */
internal fun DirectUsbStatus.withHardwareDevice(device: UsbAudioDeviceInfo?): DirectUsbStatus {
    val available = device?.supportsMasterVolume() == true
    return copy(hardwareAvailable = available,
        hardwareAttachment = hardwareAttachment?.takeIf { available && it == device?.attachmentId })
}

internal fun DirectUsbStatus.opening(attachment: Long? = null) = DirectUsbStatus(
    sessionId = sessionId + 1, busy = true, attachmentId = attachment, report = "REPORTED · Direct USB · Opening",
    hardwareAvailable = hardwareAvailable, hardwareAttachment = hardwareAttachment?.takeIf { it == attachment },
)

internal class UsbOutputBlocked(message: String, val reported: Boolean = false) : IllegalStateException(message)

internal data class UsbOutputTarget(val device: UsbAudioDeviceInfo, val choice: UsbRateChoice)

// The presence of an OUT endpoint reserves playback even before permission.
// An unsupported source is not a transport fault and must not poison the next track.
internal data class UsbRoutePolicy(
    val enabled: Boolean = true,
    val failed: Long? = null,
    val lastFault: Long? = null,
    val consecutiveFailures: Int = 0,
    val reconnectMessage: String? = null,
) {
    /** Never schedules a restart. After the original fault, allow two explicit retries.
     * A new attachment, clean session or 10 s of completed audio starts a fresh budget. */
    fun afterClose(attachment: Long, fault: UsbTransportFailure?, completedMs: Int): UsbRoutePolicy {
        if (!enabled || fault == null) return UsbRoutePolicy(enabled)
        val attempts = if (lastFault == attachment && completedMs < 10_000) consecutiveFailures + 1 else 1
        val blocked = fault.needsReconnect || attempts >= 3
        return copy(failed = if (blocked) attachment else null, lastFault = attachment,
            consecutiveFailures = attempts, reconnectMessage = if (blocked) fault.message(true) else null)
    }

    fun requiresDirect(devices: List<UsbAudioDeviceInfo>) = enabled && devices.any { it.playbackAttached }

    // Positive IDs are ready, negative IDs are reserved. Do not turn transport
    // failures into detach events or trigger an automatic reopen loop.
    fun routeId(devices: List<UsbAudioDeviceInfo>): Long? {
        if (!requiresDirect(devices)) return null
        val ready = copy(failed = null).target(devices)
        return ready?.attachmentId ?: -devices.first { it.playbackAttached }.attachmentId
    }

    /** null is the sole permission to use Android. All other refusals stop playback. */
    fun select(devices: List<UsbAudioDeviceInfo>, source: SourceStreamInfo): UsbOutputTarget? {
        if (!requiresDirect(devices)) return null
        val attached = devices.filter { it.playbackAttached }
        val permitted = attached.filter { it.hasPermission }
        if (permitted.isEmpty()) throw UsbOutputBlocked("Grant USB permission in Audio Pipeline → Raw")
        val device = permitted.singleOrNull() ?: throw UsbOutputBlocked("Connect one USB DAC at a time")
        if (device.read !is UsbDescriptorRead.Ready) throw UsbOutputBlocked("USB descriptors unavailable · run Probe in Raw")
        if (failed == device.attachmentId) throw UsbOutputBlocked(reconnectMessage ?: "USB transport failed · reconnect the DAC to retry", reported = true)
        val ready = target(devices) ?: throw UsbOutputBlocked("Unsupported Direct USB profile or unknown bus speed")
        if (source.channels !in 1..2) throw UsbOutputBlocked("Direct USB requires mono or stereo FLAC")
        val choice = plan(ready, source) ?: run {
            val formats = ready.descriptors.playbackStreams.filter { it.formatTag == 1 && it.altSetting > 0 }
                .flatMap { it.formats }
            val rates = formats.flatMap { it.sampleRates }.distinct().sorted()
            if (rates.isNotEmpty() && source.sampleRate !in rates && formats.none { it.continuous }) {
                throw UsbOutputBlocked("Track ${source.sampleRate} Hz · DAC supports ${rates.joinToString()} Hz · SRC OFF")
            }
            val advertised = if (rates.isEmpty()) "" else " · DAC ${rates.joinToString()} Hz"
            throw UsbOutputBlocked("No Direct USB format for ${source.sampleRate} Hz$advertised")
        }
        return UsbOutputTarget(ready, choice)
    }

    fun target(devices: List<UsbAudioDeviceInfo>): UsbAudioDeviceInfo? {
        if (!enabled) return null
        // Never pick arbitrarily between two permitted playback devices.
        val info = devices.singleOrNull { it.hasPermission && it.playbackAttached } ?: return null
        if (info.read !is UsbDescriptorRead.Ready || info.read.bytes.isEmpty() || failed == info.attachmentId) return null
        if (info.vendorId == 0x001F && info.productId == 0x0B21 &&
            runCatching { UsbToneSetup.validate(info) }.isFailure) return null
        return info.takeIf { UsbRatePlan.supports(it, 48000) ||
            it.descriptors.playbackStreams.any { stream -> stream.formats.any { format ->
                if (format.continuous) UsbRatePlan.supports(info, maxOf(44_100, format.minRate))
                else format.sampleRates.any { rate -> UsbRatePlan.supports(info, rate) }
            } }
        }
    }

    fun plan(info: UsbAudioDeviceInfo, source: SourceStreamInfo): UsbRateChoice? {
        if (source.channels !in 1..2 || target(listOf(info)) == null) return null
        val choice = UsbRatePlan.choose(info, source.sampleRate, source.bitsPerSample) ?: return null
        val maxInterval = if (info.speed == UsbSpeed.FULL) 1 else 4
        return choice.takeIf { it.stream.interval in 1..maxInterval }
    }
}

/** Control-plane state only. Neither polling nor these locks run in the USB transfer loop. */
object DirectUsbRuntime {
    private val policy = MutableStateFlow(UsbRoutePolicy())
    private val state = MutableStateFlow(DirectUsbStatus())
    val status: StateFlow<DirectUsbStatus> = state.asStateFlow()
    private val mutableAccess = MutableStateFlow<UsbAccessState>(UsbAccessState.NoDevice)
    val access = mutableAccess.asStateFlow()
    private var observer: Job? = null
    private var preferences: SharedPreferences? = null
    private var controls: UsbVolumeWorker? = null
    private const val ENABLED = "directUsbEnabled"

    /** One process receiver shared by the service and Activities. No permission popup on attach. */
    fun bind(context: Context, manager: UsbAudioRouteManager) {
        val prefs = context.applicationContext.getSharedPreferences("direct_usb", Context.MODE_PRIVATE)
        preferences = prefs
        val enabled = prefs.getBoolean(ENABLED, true)
        policy.value = UsbRoutePolicy(enabled)
        state.value = state.value.copy(enabled = enabled, switching = false, hardwareAttachment = null, hardwareAvailable = false)
        observer?.cancel()
        observer = CoroutineScope(Dispatchers.Main.immediate).launch {
            val attachments = manager.devices.onEach { devices -> devicesChanged(devices) }
            combine(attachments, status) { devices, s -> usbAccessState(devices, s) }
                .distinctUntilChanged { a, b -> a::class == b::class && a.deviceLabel == b.deviceLabel &&
                    a.vidPid == b.vidPid && a.message == b.message && a.canRetry == b.canRetry }
                .collect { mutableAccess.value = it }
        }
    }

    @Synchronized fun unbind() {
        state.value = state.value.copy(switching = false, hardwareAttachment = null, hardwareAvailable = false)
        observer?.cancel()
        observer = null
        preferences = null
        mutableAccess.value = UsbAccessState.NoDevice
    }

    @Synchronized private fun devicesChanged(devices: List<UsbAudioDeviceInfo>) {
        val s = state.value
        val current = devices.singleOrNull { s.busy && it.attachmentId == s.attachmentId }
            ?: devices.singleOrNull { it.playbackAttached && it.hasPermission }
        // ON racing detach may collapse the target flow from null back to null.
        // There is no switch to acknowledge when there is no remaining output.
        state.value = s.withHardwareDevice(current).afterDeviceRefresh(devices)
    }

    @Synchronized fun requestHardwareVolume(enabled: Boolean) {
        val s = state.value
        if (s.busy || s.switching || !s.enabled) return
        val devices = UsbAudioRuntime.manager?.devices?.value.orEmpty()
        val selected = devices.singleOrNull { it.playbackAttached && it.hasPermission }
        if (enabled && (selected == null || selected.read !is UsbDescriptorRead.Ready ||
                !selected.supportsMasterVolume())) return
        state.value = s.copy(hardwareAttachment = if (enabled) selected?.attachmentId else null)
    }

    fun grantAccess() {
        val manager = UsbAudioRuntime.manager ?: return
        if (state.value.busy || state.value.switching) return
        manager.refresh()
        val device = manager.devices.value.singleOrNull { it.playbackAttached } ?: return
        if (!device.hasPermission) manager.requestPermission(device.deviceId)
    }

    fun copyReport(): String {
        val s = state.value
        val devices = UsbAudioRuntime.manager?.devices?.value.orEmpty()
        val a = usbAccessState(devices, s)
        val permission = when {
            a is UsbAccessState.NoDevice -> "No device"
            a is UsbAccessState.PermissionDenied -> "Denied"
            devices.any { it.playbackAttached && it.hasPermission } -> "Granted"
            else -> "Required"
        }
        return buildString {
            appendLine("REPORTED · Direct USB: " + (if (s.enabled) "ON" else "OFF") + " · Permission: $permission · " + a.message)
            if (a.deviceLabel.isNotBlank()) appendLine("REPORTED · " + a.deviceLabel + " · " + a.vidPid)
            appendLine("REPORTED · HW volume opt-in: " + (if (s.hardwareRequested) "ON" else "OFF"))
            if (!s.busy && s.report.isNotBlank()) appendLine("Last session")
            if (s.report.isNotBlank()) append(s.report)
        }.trimEnd()
    }

    @Volatile private var restoredAt = 0L
    private var owner: Long? = null
    private var removed = false
    private var stopping = false
    // Visible Activity count is diagnostic only. The service owns playback across app switches.
    @Volatile private var visibleActivities = 0
    val isForeground: Boolean get() = visibleActivities > 0
    fun activityVisibility(started: Boolean) {
        visibleActivities = (visibleActivities + if (started) 1 else -1).coerceAtLeast(0)
    }
    val suppressUsbRouteChanges: Boolean get() = state.value.busy || state.value.switching ||
        (restoredAt != 0L && System.nanoTime() - restoredAt < 750_000_000L)

    fun targets(manager: UsbAudioRouteManager): Flow<Long?> =
        combine(manager.devices, policy, ::targetId).distinctUntilChanged()

    /** Recheck after suspending for a drain or decoder reopen. A new attachment gets a new ID. */
    fun isCurrentTarget(manager: UsbAudioRouteManager, id: Long?): Boolean =
        manager === UsbAudioRuntime.manager && targetId(manager.devices.value, policy.value) == id

    private fun targetId(devices: List<UsbAudioDeviceInfo>, config: UsbRoutePolicy): Long? {
        val current = state.value
        return if (config.enabled && current.busy && devices.any { it.attachmentId == current.attachmentId && it.hasPermission })
            current.attachmentId else config.routeId(devices)
    }

    val requiresDirect: Boolean get() = policy.value.requiresDirect(UsbAudioRuntime.manager?.devices?.value.orEmpty())

    internal fun select(manager: UsbAudioRouteManager, source: SourceStreamInfo) =
        policy.value.select(manager.devices.value, source)

    fun rejectAndroidOutput(): String = blocked("This source requires Android audio. Direct USB supports native FLAC only.")

    internal fun requirePlatformAllowed() {
        if (state.value.busy) throw UsbOutputBlocked("USB cleanup in progress · wait before Play")
        if (requiresDirect) throw UsbOutputBlocked("Android output blocked · reopen on Direct USB")
    }

    @Synchronized internal fun blocked(reason: String): String {
        if (owner == null) state.value = state.value.copy(sessionId = state.value.sessionId + 1,
            report = "REPORTED · Playback blocked · SRC OFF · Android fallback disabled\n$reason")
        return reason
    }

    @Synchronized fun setEnabled(enabled: Boolean) {
        if (!state.value.canSwitch(enabled)) return
        val manager = UsbAudioRuntime.manager
        if (enabled) manager?.refresh()
        val hasOutput = manager?.devices?.value?.any { it.playbackAttached } == true
        val waitForRoute = hasOutput && policy.subscriptionCount.value > 0
        preferences?.edit()?.putBoolean(ENABLED, enabled)?.apply()
        state.value = state.value.copy(enabled = enabled, switching = waitForRoute,
            active = false, failure = null, reconnect = false)
        if (!enabled) stop(state.value.sessionId)
        policy.value = UsbRoutePolicy(enabled)
    }

    @Synchronized fun handoverPaused() {
        val current = state.value
        if (!current.enabled) state.value = current.copy(report = current.report +
            "\nPlayback paused · Android USB output or driver restoration not confirmed. Check output before Play.")
    }

    @Synchronized fun switchComplete() {
        if (state.value.switching) state.value = state.value.copy(switching = false)
    }

    @Synchronized private fun activeControls() = controls?.takeIf {
        state.value.enabled && state.value.active && !stopping
    }
    fun setVolume(step: Int) { activeControls()?.set(step) }
    fun adjustVolume(delta: Int) { activeControls()?.adjust(delta) }
    fun toggleMute() { activeControls()?.mute(null) }
    fun setMuted(muted: Boolean) { activeControls()?.mute(muted) }
    fun refreshVolume() { activeControls()?.refresh() }

    @Synchronized internal fun linkVolume(id: Long, worker: UsbVolumeWorker, volume: UsbVolumeState) {
        if (!running(id)) return
        controls = worker
        state.value = state.value.copy(volume = volume)
    }

    @Synchronized internal fun volumeChanged(id: Long, volume: UsbVolumeState) {
        if (running(id)) state.value = state.value.copy(volume = volume)
    }

    internal fun target(manager: UsbAudioRouteManager): UsbAudioDeviceInfo? {
        val lease = state.value.takeIf { it.busy }?.attachmentId
        val devices = manager.devices.value
        return policy.value.target(if (lease == null) devices else devices.filter { it.attachmentId == lease })
    }
    internal fun plan(info: UsbAudioDeviceInfo, source: SourceStreamInfo) = policy.value.plan(info, source)

    @Synchronized internal fun begin(info: UsbAudioDeviceInfo): Long {
        check(owner == null && policy.value.enabled && policy.value.failed != info.attachmentId)
        NativeEngine.usbToneReset()
        removed = false
        stopping = false
        owner = info.attachmentId
        val next = state.value.withHardwareDevice(info).opening(info.attachmentId)
        state.value = next
        return next.sessionId
    }

    @Synchronized internal fun permissionLost(attachment: Long) {
        if (state.value.hardwareAttachment == attachment) state.value = state.value.withHardwareDevice(null)
        if (owner == attachment) stop(state.value.sessionId)
    }

    @Synchronized internal fun detached(attachment: Long) {
        if (state.value.hardwareAttachment == attachment) state.value = state.value.withHardwareDevice(null)
        if (owner != attachment) return
        removed = true
        stop(state.value.sessionId)
    }

    @Synchronized internal fun isRemoved(id: Long) = state.value.sessionId == id && removed
    @Synchronized internal fun running(id: Long) = state.value.sessionId == id && owner != null && !stopping

    @Synchronized internal fun stop(id: Long, abort: Boolean = false) {
        if (state.value.sessionId != id || owner == null) return
        stopping = true
        controls?.endControls()
        state.value = state.value.copy(active = false)
        when {
            removed -> NativeEngine.usbToneStop(true)
            abort -> NativeEngine.usbMusicAbortDrain()
            else -> NativeEngine.usbToneStop(false)
        }
    }

    @Synchronized internal fun update(id: Long, report: String, transfersConfirmed: Boolean, overview: String? = null) {
        if (owner == null || state.value.sessionId != id) return
        state.value = state.value.copy(active = !stopping && transfersConfirmed, report = report,
            overview = overview?.takeIf { !stopping && transfersConfirmed })
    }

    @Synchronized internal fun timedOut(id: Long) {
        if (state.value.sessionId != id || owner == null) return
        // The open/release lease remains held until the worker actually closes the FD.
        state.value = state.value.copy(active = false, report = "USB stop drain timeout · worker still owns the FD")
    }

    @Synchronized internal fun finish(id: Long, report: String, fault: UsbTransportFailure?, completedMs: Int = 0): String? {
        val attachment = owner ?: return null
        if (id != state.value.sessionId) return null
        val activeFault = fault?.takeUnless { removed || !policy.value.enabled }
        val next = policy.value.afterClose(attachment, activeFault, completedMs)
        val message = activeFault?.message(next.failed == attachment)
        controls = null
        owner = null
        restoredAt = System.nanoTime()
        policy.value = next
        val failedRelease = !removed && fault == UsbTransportFailure.cleanup
        state.value = DirectUsbStatus(enabled = next.enabled, sessionId = id, attachmentId = attachment,
            switching = state.value.switching && !removed, releaseFailed = failedRelease,
            hardwareAttachment = state.value.hardwareAttachment, hardwareAvailable = state.value.hardwareAvailable,
            failure = if (failedRelease) "USB driver restore or release failed · Check Raw" else message,
            reconnect = next.failed == attachment,
            report = if (message != null) "$report\n$message" else report)
        return message
    }
}
