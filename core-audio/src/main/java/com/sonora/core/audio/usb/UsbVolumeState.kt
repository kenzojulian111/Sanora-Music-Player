package com.sonora.core.audio.usb

import kotlin.math.abs

/** Immutable snapshot of the most recent control transaction. Null hardware values were not verified. */
data class UsbVolumeState(
    val step: Int = START_STEP,
    val muted: Boolean = false,
    val hardwareDb: Double? = null,
    val softwareDb: Double = -35.0,
    val hardwareMuted: Boolean? = null,
    val hardwareVerified: Boolean = false,
    val unitId: Int? = null,
    val controlInterface: Int? = null,
    val minDb: Double? = null,
    val maxDb: Double? = null,
    val resolutionDb: Double? = null,
    val fallbackReason: String? = null,
    val hardwareRequested: Boolean = false,
) {
    companion object {
        const val MAX_STEP = 32
        const val START_STEP = 14

        // Zero selects a real mute. The two outer transitions are 1 dB, the others 2 dB.
        fun dbForStep(step: Int): Int = (2 * step.coerceIn(0, MAX_STEP) - 63).coerceIn(-60, 0)

        // Resolve a midpoint towards quieter playback, including knob values between grid points.
        internal fun nearestStep(db: Double): Int = (1..MAX_STEP).minBy { abs(dbForStep(it) - db) }
    }

    val mode: String get() = when {
        !hardwareRequested -> "SW only"
        !hardwareVerified -> "SW fallback"
        softwareDb < 0.0 -> "Hybrid"
        else -> "HW FU$unitId + SW unity"
    }

    fun report(): String = buildString {
        append("REPORTED · Mode: $mode · Mute=$muted · SW trim $softwareDb dB")
        if (!hardwareRequested) {
            append("\nREPORTED · HW vol: read-only · opt-in OFF")
            fallbackReason?.let { append(" · $it") }
        } else if (!hardwareVerified) append("\nUNAVAILABLE · HW vol: unavailable · SW fallback · " + (fallbackReason ?: "unverified"))
        if (unitId != null) {
            append("\nREPORTED · FU $unitId master CN=0x00 · IF $controlInterface · Mute=${hardwareMuted ?: "UNAVAILABLE"}")
            append("\nVERIFIED · CUR ${hardwareDb ?: "UNAVAILABLE"} · MIN ${minDb ?: "UNAVAILABLE"} · MAX ${maxDb ?: "UNAVAILABLE"} · RES ${resolutionDb ?: "UNAVAILABLE"} dB")
        }
    }
}

/** UAC1 master volume in signed 1/256 dB units. The reserved -infinity value is not a finite gain. */
internal data class UsbVolumeRange(val min: Int, val max: Int, val resolution: Int) {
    val valid get() = min in -32767..-1 && max in (min + 1)..32767 && resolution in 1..(max - min)

    fun hardwareFor(db: Int): Int {
        require(valid)
        val ceiling = minOf(0, max)
        val raw = db.coerceIn(-60, 0) * 256
        val offset = raw.coerceIn(min, ceiling) - min
        val ticks = (offset + (resolution - 1) / 2) / resolution
        val quantized = min + minOf(ticks, (ceiling - min) / resolution) * resolution
        // Even a coarse one-tick device must never round a negative request to unity.
        return if (raw < 0 && quantized == 0) -resolution else quantized
    }

    // Startup must round toward the quieter setting even on a coarse hardware grid.
    fun safeStart(): Int {
        require(valid)
        val raw = (-35 * 256).coerceIn(min, max)
        return min + (raw - min) / resolution * resolution
    }

    // Round residual attenuation down to an integer supported by the native gain table.
    fun softwareFor(db: Int): Int = Math.floorDiv(minOf(0, db.coerceIn(-60, 0) * 256 - min), 256)
}
