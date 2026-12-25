package com.sonora.core.audio.usb

import java.util.concurrent.CancellationException

/** UI eligibility only. A microphone FU or per-channel volume is insufficient. */
fun UsbAudioDeviceInfo.supportsMasterVolume(): Boolean {
    val control = descriptors.control ?: return false
    val device = descriptors.device ?: return false
    if (!hasPermission || device.vendorId != vendorId || device.productId != productId ||
        control.version != 0x0100 || control.protocol != 0) return false
    return descriptors.playbackStreams.any { stream ->
        val target = runCatching { UsbProbeTarget.select(descriptors, stream) }.getOrNull()
        val master = target?.feature?.controls?.firstOrNull() ?: 0
        UsbQuirkTable.production.lookup(this, stream)?.disableFeatureUnit != true &&
            stream.protocol == 0 && master and UsbAudioFeatureUnit.VOLUME != 0
    }
}

/** Only the master channel of the descriptor-linked playback unit can be addressed. */
internal class UsbVolumeControls(control: Int, unitId: Int) {
    init { require(control in 0..255 && unitId in 1..255) }
    private val index = (unitId shl 8) or control
    val mute = UsbControlRead(0xA1, 0x81, 0x0100, index, 1)
    val volume = UsbControlRead(0xA1, 0x81, 0x0200, index, 2)
    val minimum = volume.copy(request = 0x82)
    val maximum = volume.copy(request = 0x83)
    val resolution = volume.copy(request = 0x84)

    fun setMute(muted: Boolean) = Set(mute, byteArrayOf(if (muted) 1 else 0))
    fun setVolume(raw: Int): Set {
        require(raw in -32767..0)
        return Set(volume, byteArrayOf(raw.toByte(), (raw shr 8).toByte()))
    }

    class Set(val readback: UsbControlRead, val payload: ByteArray) {
        val type = 0x21
        val request = 0x01
        val value = readback.value
        val index = readback.index
    }
}

/** Control-plane only. The sink serializes calls, fades to digital silence before SET_CUR and
 * keeps the USB lease alive until the last transfer returns. Never called from the URB loop. */
internal class UsbVolumeController(
    private val port: UsbMusicPort,
    target: UsbProbeTarget,
    private val hardwareRequested: Boolean,
    private val checkOpen: () -> Unit,
) {
    private val master = target.feature?.controls?.firstOrNull() ?: 0
    private val hasMute = master and UsbAudioFeatureUnit.MUTE != 0
    private val controls = target.feature?.let { UsbVolumeControls(target.control, it.id) }
    private var range: UsbVolumeRange? = null
    @Volatile var state = UsbVolumeState(unitId = target.feature?.id, controlInterface = target.control,
        hardwareRequested = hardwareRequested)
        private set

    private class ControlFailure(message: String) : Exception(message)

    private inline fun <T> transfer(label: String, action: () -> T): T {
        checkOpen()
        return try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            throw e
        } catch (e: RuntimeException) {
            checkOpen()
            throw ControlFailure("$label failed")
        }
    }

    private fun read(request: UsbControlRead): Int {
        val bytes = transfer("GET 0x${request.request.toString(16)}") { port.readFeature(request) }
        if (bytes.size != request.length) throw ControlFailure("short GET response")
        if (request.length == 1) {
            val mute = bytes[0].toInt()
            if (mute !in 0..1) throw ControlFailure("invalid mute")
            return mute
        }
        return (bytes[1].toInt() shl 8) or (bytes[0].toInt() and 255)
    }

    private fun write(data: UsbVolumeControls.Set) {
        check(hardwareRequested) { "USB Feature Unit is read-only" }
        val count = transfer("SET_CUR") { port.writeFeature(data) }
        if (count != data.payload.size) throw ControlFailure("SET_CUR returned $count")
        val actual = read(data.readback)
        val expected = if (count == 1) data.payload[0].toInt()
            else (data.payload[1].toInt() shl 8) or (data.payload[0].toInt() and 255)
        if (actual != expected) throw ControlFailure("SET_CUR readback mismatch")
    }

    private fun current(c: UsbVolumeControls): Int {
        val raw = read(c.volume)
        check(raw <= 0) { "Hardware gain exceeds 0 dB" }
        if (raw == Short.MIN_VALUE.toInt()) throw ControlFailure("hardware gain is minus infinity")
        return raw
    }

    /** No PCM has been submitted. A hardware mute brackets the first safe level when available. */
    fun initialize() {
        val c = controls
        if (c == null || master and UsbAudioFeatureUnit.VOLUME == 0) {
            state = state.copy(fallbackReason = "no playback master volume")
            return
        }
        var attemptedMute = false
        try {
            val oldMute = hasMute && read(c.mute) != 0
            val old = current(c)
            val limits = UsbVolumeRange(read(c.minimum), read(c.maximum), read(c.resolution))
            state = state.copy(minDb = limits.min / 256.0, maxDb = limits.max / 256.0,
                resolutionDb = limits.resolution / 256.0)
            if (!limits.valid || old !in limits.min..limits.max) throw ControlFailure("invalid hardware range")
            range = limits
            if (!hardwareRequested) {
                state = state.copy(hardwareDb = old / 256.0, hardwareMuted = oldMute.takeIf { hasMute },
                    fallbackReason = null)
                return
            }
            // Never turn one phone key press into a large hardware jump. Refuse
            // the entire write path (including mute) before the first SET_CUR.
            if (limits.resolution > 2 * 256) throw ControlFailure("hardware RES exceeds 2 dB")
            if (hasMute && !oldMute) {
                attemptedMute = true
                write(c.setMute(true))
            }
            val safe = limits.safeStart()
            write(c.setVolume(safe))
            if (hasMute) write(c.setMute(false))
            state = state.copy(hardwareVerified = true, hardwareDb = safe / 256.0,
                hardwareMuted = false.takeIf { hasMute }, softwareDb = limits.softwareFor(-35).toDouble())
        } catch (e: ControlFailure) {
            if (!hardwareRequested) {
                state = state.copy(hardwareDb = null, hardwareMuted = null, fallbackReason = e.message)
                return
            }
            // A device can accept the mute but reject the volume. Restore our own transient
            // mute before software-only startup, while no URB exists. Never restore 0 dB.
            if (attemptedMute) try { write(c.setMute(false)) } catch (_: ControlFailure) { /* report below */ }
            fallback(e, UsbVolumeState.START_STEP)
        }
    }

    /** Some firmware resets its Feature Unit during rate negotiation. Unity is unsafe until rechecked. */
    fun verifyAfterRate() {
        if (!hardwareRequested) {
            if (range != null) refresh()
            return
        }
        if (!state.hardwareVerified) return
        val c = checkNotNull(controls)
        try {
            if (current(c) / 256.0 != state.hardwareDb || (hasMute && read(c.mute) != 0)) {
                throw ControlFailure("Feature Unit changed after rate selection")
            }
        } catch (e: ControlFailure) {
            fallback(e, UsbVolumeState.START_STEP)
        }
    }

    private fun fallback(e: ControlFailure, step: Int) {
        val c = checkNotNull(controls)
        // After an ambiguous write an old hardware setting must never authorize SW unity.
        val db = try { current(c) / 256.0 } catch (_: ControlFailure) { null }
        val mute = if (hasMute) try { read(c.mute) != 0 } catch (_: ControlFailure) { null } else null
        safeSoftware(e.message, step, db, mute)
    }

    private fun safeSoftware(reason: String?, step: Int, db: Double?, mute: Boolean?) {
        // Neither a failed upward SET nor a local reset is consent to raise playback.
        val safe = if (mute == true || state.muted) 0 else minOf(UsbVolumeState.START_STEP, state.step, step)
        state = state.copy(step = safe, muted = safe == 0, hardwareVerified = false,
            hardwareDb = db, hardwareMuted = mute, fallbackReason = reason,
            softwareDb = UsbVolumeState.dbForStep(safe).toDouble())
    }

    /** Rebase the next key step on a local knob change. A refresh never sends SET_CUR. */
    fun refresh(): UsbVolumeState {
        if (hardwareRequested && !state.hardwareVerified) return state
        if (!hardwareRequested && range == null) {
            initialize() // Retry unavailable GETs only on explicit refresh.
            return state
        }
        val c = checkNotNull(controls)
        val limits = checkNotNull(range)
        try {
            val raw = current(c)
            val hwMute = if (hasMute) read(c.mute) != 0 else null
            if (raw !in limits.min..limits.max) throw ControlFailure("CUR outside hardware range")
            val db = raw / 256.0
            // A knob or firmware reset can return the FU to unity without any
            // command from us. Never turn that observation into a full-scale
            // target, including values that round to the highest slider step.
            val previousDb = state.hardwareDb
            val unsafeRise = previousDb != null && db > previousDb &&
                (db >= -1.0 || (db - previousDb > 2.0 && db + state.softwareDb > -35.0))
            val loudUnmute = state.hardwareMuted == true && hwMute == false && db + state.softwareDb > -35.0
            if ((unsafeRise || loudUnmute) && (hardwareRequested || state.softwareDb > -35.0)) {
                safeSoftware("external hardware level change · safe trim", state.step, db, hwMute)
            } else if (!hardwareRequested) {
                // Ordinary read-only refreshes never move the software slider.
                state = state.copy(hardwareDb = db, hardwareMuted = hwMute, fallbackReason = null)
            } else if (db != state.hardwareDb || hwMute != state.hardwareMuted) {
                val muted = hwMute ?: state.muted
                state = state.copy(step = if (muted) 0 else UsbVolumeState.nearestStep(db + state.softwareDb),
                    muted = muted, hardwareDb = db, hardwareMuted = hwMute)
            }
        } catch (e: ControlFailure) {
            // No extra GET retries while a live stream may still be at unity.
            if (hardwareRequested || state.softwareDb > -35.0) safeSoftware(e.message, state.step, null, null)
            else state = state.copy(hardwareDb = null, hardwareMuted = null, fallbackReason = e.message)
        }
        return state
    }

    fun change(requested: Int): UsbVolumeState {
        val target = requested.coerceIn(0, UsbVolumeState.MAX_STEP)
        val previous = state.step
        if (state.hardwareVerified) {
            refresh()
            if (!state.hardwareVerified) {
                // Never carry an upward request across a failed read. Mute still takes effect digitally.
                if (target == 0) state = state.copy(step = 0, muted = true, softwareDb = -60.0)
                return state
            }
        }
        // An external knob may have moved since the UI sent its relative key event.
        val step = if (target != 0 && previous > 0 && kotlin.math.abs(previous - target) == 1) {
            (state.step + target - previous).coerceIn(0, UsbVolumeState.MAX_STEP)
        } else target
        val db = UsbVolumeState.dbForStep(step)
        if (!state.hardwareVerified) {
            val muted = step == 0 || (hardwareRequested && state.hardwareMuted == true)
            state = state.copy(step = if (muted) 0 else step, muted = muted,
                softwareDb = if (muted) -60.0 else db.toDouble())
            return state
        }
        val c = checkNotNull(controls)
        val limits = checkNotNull(range)
        try {
            if (step == 0 && hasMute && state.hardwareMuted != true) write(c.setMute(true))
            val raw = if (step == 0) limits.min else limits.hardwareFor(db)
            if (raw / 256.0 != state.hardwareDb) write(c.setVolume(raw))
            if (step != 0 && state.hardwareMuted == true) write(c.setMute(false))
            state = state.copy(step = step, muted = step == 0, hardwareDb = raw / 256.0,
                hardwareMuted = (step == 0).takeIf { hasMute }, softwareDb = limits.softwareFor(db).toDouble())
        } catch (e: ControlFailure) {
            fallback(e, step)
        }
        return state
    }
}
