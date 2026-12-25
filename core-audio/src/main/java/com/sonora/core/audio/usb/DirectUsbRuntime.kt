package com.sonora.core.audio.usb

import com.sonora.core.audio.NativeEngine
import com.sonora.core.audio.SourceStreamInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

internal const val USB_START_DB = -35
const val DIRECT_USB_BACKEND = "Direct USB (UAC)"

// usbfs can report ENODEV just before Android delivers its physical detach broadcast.
internal fun playbackDetached(id: Long, owner: Long?, failed: Long?, restoring: Boolean) =
    id == owner || (owner == null && restoring && failed == id)

data class DirectUsbStatus(
    val enabled: Boolean = true,
    val busy: Boolean = false,
    val active: Boolean = false,
    val sessionId: Long = 0,
    val gainDb: Int = USB_START_DB,
    val report: String = "",
)

internal fun DirectUsbStatus.opening() = DirectUsbStatus(
    sessionId = sessionId + 1, busy = true, report = "Direct USB · Opening",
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
    private val unplug = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val physicalDetach = unplug.asSharedFlow()
    private val state = MutableStateFlow(DirectUsbStatus())
    val status: StateFlow<DirectUsbStatus> = state.asStateFlow()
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
    val suppressUsbRouteChanges: Boolean get() = state.value.busy ||
        (restoredAt != 0L && System.nanoTime() - restoredAt < 750_000_000L)

    fun targets(manager: UsbAudioRouteManager): Flow<Long?> = combine(manager.devices, policy) { devices, config ->
        config.routeId(devices)
    }.distinctUntilChanged()

    val requiresDirect: Boolean get() = policy.value.requiresDirect(UsbAudioRuntime.manager?.devices?.value.orEmpty())

    internal fun select(manager: UsbAudioRouteManager, source: SourceStreamInfo) =
        policy.value.select(manager.devices.value, source)

    fun rejectAndroidOutput(): String = blocked("This source requires Android audio. Direct USB supports native FLAC only.")

    internal fun requirePlatformAllowed() {
        if (requiresDirect) throw UsbOutputBlocked("Android output blocked · reopen on Direct USB")
    }

    @Synchronized internal fun blocked(reason: String): String {
        if (owner == null) state.value = state.value.copy(sessionId = state.value.sessionId + 1,
            report = "U7 · Playback blocked · SRC OFF · Android mixer disabled\n$reason")
        return reason
    }

    @Synchronized fun setEnabled(enabled: Boolean) {
        if (enabled == state.value.enabled) return
        policy.value = UsbRoutePolicy(enabled)
        state.value = state.value.copy(enabled = enabled)
        if (!enabled) stop(state.value.sessionId)
    }

    @Synchronized fun setGainDb(sessionId: Long, db: Int) {
        val current = state.value
        if (sessionId != current.sessionId || !current.active || stopping || db !in -60..0) return
        NativeEngine.usbMusicGain(db)
        state.value = current.copy(gainDb = db)
    }

    internal fun target(manager: UsbAudioRouteManager) = policy.value.target(manager.devices.value)
    internal fun plan(info: UsbAudioDeviceInfo, source: SourceStreamInfo) = policy.value.plan(info, source)

    @Synchronized internal fun begin(info: UsbAudioDeviceInfo): Long {
        check(owner == null && policy.value.enabled && policy.value.failed != info.attachmentId)
        NativeEngine.usbToneReset()
        removed = false
        stopping = false
        owner = info.attachmentId
        val next = state.value.opening()
        state.value = next
        return next.sessionId
    }

    @Synchronized internal fun detached(attachment: Long) {
        if (playbackDetached(attachment, owner, policy.value.lastFault, suppressUsbRouteChanges)) unplug.tryEmit(Unit)
        if (owner != attachment) return
        removed = true
        stop(state.value.sessionId)
    }

    @Synchronized internal fun isRemoved(id: Long) = state.value.sessionId == id && removed
    @Synchronized internal fun running(id: Long) = state.value.sessionId == id && owner != null && !stopping

    @Synchronized internal fun stop(id: Long, abort: Boolean = false) {
        if (state.value.sessionId != id || owner == null) return
        stopping = true
        state.value = state.value.copy(active = false)
        when {
            removed -> NativeEngine.usbToneStop(true)
            abort -> NativeEngine.usbMusicAbortDrain()
            else -> NativeEngine.usbToneStop(false)
        }
    }

    @Synchronized internal fun update(id: Long, report: String) {
        if (owner == null || state.value.sessionId != id) return
        state.value = state.value.copy(active = !stopping, report = report)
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
        owner = null
        restoredAt = System.nanoTime()
        policy.value = next
        state.value = DirectUsbStatus(enabled = next.enabled, sessionId = id,
            report = if (message != null) "$report\n$message" else report)
        return message
    }
}
