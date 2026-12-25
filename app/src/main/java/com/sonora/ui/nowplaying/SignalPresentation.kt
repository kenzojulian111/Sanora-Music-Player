package com.sonora.ui.nowplaying

import com.sonora.core.audio.AudioSignalPathDiagnostics
import com.sonora.core.audio.RouteDevice
import com.sonora.core.audio.OutputAttempt
import com.sonora.core.audio.OutputBackend
import com.sonora.core.audio.usb.DIRECT_USB_BACKEND
import com.sonora.playback.openBackend

internal val AudioSignalPathDiagnostics.directUsb get() = clientStream.backend == DIRECT_USB_BACKEND
internal val AudioSignalPathDiagnostics.usbOpening get() = directUsb && !usbOutputBlocked && clientStream.streamState == "Opening"
internal val AudioSignalPathDiagnostics.usbOpen get() = !usbOutputBlocked && !usbOpening && openBackend() == DIRECT_USB_BACKEND

enum class BitPerfectEvidence { SOFTWARE_VERIFIED, SYSTEM_REPORTED, UNVERIFIED }

/** Evidence is limited to what SONORA and Android can observe; no DAC capture is implied. */
fun AudioSignalPathDiagnostics.bitPerfectEvidence(): BitPerfectEvidence {
    if (directUsb) return BitPerfectEvidence.UNVERIFIED
    val sourceRate = source?.sampleRate?.takeIf { it > 0 } ?: return BitPerfectEvidence.UNVERIFIED
    val client = clientStream
    if (client.streamState == "Closed" || client.actualRate != sourceRate) return BitPerfectEvidence.UNVERIFIED
    val settings = platformRoute.settings ?: return BitPerfectEvidence.UNVERIFIED
    if (!settings.bitPerfectMode || platformRoute.gain != 1.0) return BitPerfectEvidence.UNVERIFIED
    val pipeline = pipeline
    if (pipeline != null && (pipeline.filters != 0 || pipeline.preamp != 1.0 || pipeline.dither)) {
        return BitPerfectEvidence.UNVERIFIED
    }
    val noDsp = pipeline?.let { it.filters == 0 && it.preamp == 1.0 && !it.dither } ?: platformRoute.bitPerfect
    return if (noDsp && platformRoute.bitPerfect) BitPerfectEvidence.SOFTWARE_VERIFIED
    else BitPerfectEvidence.SYSTEM_REPORTED
}

internal fun OutputAttempt.description() = buildString {
    append(if (backend == OutputBackend.AAudio) "AAudio" else "AudioTrack")
    append(" · $rate Hz · ${pcmLabel(encoding)}")
    sharing?.let { append(" · $it") }
    mixer?.let {
        append("\nMixer preference · ")
        append(when {
            it.accepted == false -> "declined"
            it.accepted == null -> "unavailable"
            it.readBackMatches == true -> "accepted, readback matches"
            it.readBackMatches == false -> "accepted, readback differs"
            else -> "accepted, readback unavailable"
        })
    }
    append("\n" + (detail ?: failure?.name?.lowercase()?.replace('_', ' ') ?: "Opening"))
}

/** Available devices and the primary-rate hint do not establish the active hardware path. */
fun AudioSignalPathDiagnostics.activeDevice(): RouteDevice? =
    if (directUsb) null else platformRoute.devices.find { it.id == clientStream.routedDeviceId }

fun AudioSignalPathDiagnostics.outputName(): String {
    if (usbOutputBlocked) return "Direct USB blocked"
    if (usbOpening) return "Opening Direct USB"
    if (directUsb) return if (usbOpen) DIRECT_USB_BACKEND else "USB stream closed"
    return activeDevice()?.let(com.sonora.audio.HardwareAudioProfiler::name)
        ?: platformRoute.candidateName?.let {"$it (candidate)"} ?: "Output not reported"
}

internal fun AudioSignalPathDiagnostics.conversion(): String? {
    val input = source?.sampleRate?.takeIf { it > 0 }
    val stream = clientStream.actualRate?.takeIf { it > 0 } ?: return null
    val output = platformRoute.reportedHardwareRate?.takeIf { it > 0 && !directUsb }
    return buildList {
        if (input != null && input != stream) {
            add((if (directUsb) "Source → USB" else "Source → client") + " · $input → $stream Hz")
        }
        if (output != null && output != stream) add("Client → reported hardware · $stream → $output Hz\nConversion stage unknown")
    }.joinToString("\n").ifBlank { null }
}

internal data class FidelityEstimate(
    val score: Int?, val label: String, val badge: String,
    val deductions: List<Pair<String, Int>>,
)

/**
 * Reported-path estimate (0–100). We only publish a score when the source
 * rate/precision, client format/sharing mode, and reported hardware rate are
 * all available. Missing telemetry stays Unknown and never becomes a penalty.
 * This is not a measurement of bit identity at the physical DAC.
 */
internal fun AudioSignalPathDiagnostics.fidelityScore(): FidelityEstimate {
    val s = source
    val c = clientStream
    val r = platformRoute
    val p = pipeline
    val open = if (directUsb) usbOpen else c.actualRate != null && c.streamState != "Closed"
    if (!open) return FidelityEstimate(null, "No active stream", "Unverified", emptyList())
    if (directUsb) {
        val conversion = conversion()
        return FidelityEstimate(null, conversion ?: "USB output unverified",
            if (conversion != null) "Rate mismatch" else "Unverified", emptyList())
    }
    val deductions = mutableListOf<Pair<String, Int>>()
    fun deduct(reason: String, cost: Int) { deductions += reason to cost }
    val srcRate = s?.sampleRate?.takeIf { it > 0 }
    val bits = s?.bitsPerSample
    val width = when (c.actualEncoding) { "I16" -> 16; "I24" -> 24; "I32" -> 32; else -> null }
    val media = c.backend.contains("Media3", true)
    val mime = s?.mimeType?.lowercase().orEmpty()
    val lossy = listOf("mpeg", "mp4a", "aac", "opus", "ogg", "vorbis").any { it in mime }
    var rateConverted = false
    var modified = false
    if (srcRate != null && c.actualRate != srcRate) {
        deduct("Sample rate changed · $srcRate → ${c.actualRate} Hz", 40); rateConverted = true
    }
    if (p != null && p.taps > 0) { deduct("Sample-rate conversion active", 20); rateConverted = true }
    val hardware = r.reportedHardwareRate?.takeIf { it > 0 }
    if (hardware != null && hardware != c.actualRate) {
        deduct("Platform reports hardware at $hardware Hz", 15); rateConverted = true
    }
    if (width != null && bits != null && width < bits) {
        deduct("Reduced precision · $bits-bit source → $width-bit stream", 15); modified = true
    }
    if (media) deduct("Media3 fallback transport", 10)
    if (lossy) deduct("Lossy source decoded to PCM", 6)
    if (p != null && p.filters > 0 || r.eqSlot != null) { deduct("EQ modifies samples", 10); modified = true }
    when (c.sharingMode) {
        "Shared" -> deduct("Shared stream through Android mixer", 10)
        "Exclusive" -> Unit
        else -> Unit
    }
    if (c.actualEncoding == "Float" || c.actualEncoding == "FLOAT") { deduct("Float stream conversion", 5); modified = true }
    if (r.gain != 1.0) { deduct("Gain applied (ReplayGain / preamp)", 5); modified = true }
    if (p != null && p.filters == 0 && p.preamp != 1.0) { deduct("Preamp gain applied", 5); modified = true }
    if (p?.dither == true) { deduct("TPDF dither applied", 3); modified = true }
    val sorted = deductions.sortedByDescending { it.second }
    val requiredInputsKnown = srcRate != null && bits != null && width != null &&
        c.sharingMode in listOf("Shared", "Exclusive") && hardware != null
    if (!requiredInputsKnown) {
        return FidelityEstimate(null, "Incomplete telemetry", "Unverified", sorted)
    }
    val score = (100 - sorted.sumOf { it.second }).coerceIn(0, 100)
    val label = when {
        score >= 100 -> "No reported deviations"
        score >= 90 -> "Near bit-perfect"
        score >= 75 -> "High fidelity"
        score >= 50 -> "Reduced fidelity"
        else -> "Low fidelity"
    }
    val badge = when {
        score >= 100 -> "Pure"
        rateConverted -> "Converted"
        modified -> "Modified"
        else -> "Unverified"
    }
    return FidelityEstimate(score, label, badge, sorted)
}

fun AudioSignalPathDiagnostics.fidelityLabel() = when {
    usbOpening || usbOutputBlocked -> outputName()
    clientStream.streamState == "Closed" || directUsb && !usbOpen -> "Stream closed"
    clientStream.actualRate == null -> if (clientStream.backend.contains("Media3", true)) "Media3" else "Stream not reported"
    directUsb -> if (conversion() != null) "USB rate mismatch" else DIRECT_USB_BACKEND
    conversion() != null -> "Rate mismatch"
    platformRoute.bitPerfect && platformRoute.gain == 1.0 -> "Bit-perfect preference confirmed"
    clientStream.actualRate == source?.sampleRate -> "Source-rate stream"
    else -> "Hardware path unknown"
}

fun AudioSignalPathDiagnostics.engineName(): String = when {
    directUsb -> "Native FLAC · $DIRECT_USB_BACKEND"
    clientStream.backend.contains("Media3", true) -> "Media3"
    clientStream.backend == "AudioTrack" -> "Native FLAC (Direct PCM)"
    clientStream.backend == "AAudio" -> "Native FLAC (AAudio / Oboe)"
    else -> "Stream not opened"
}

fun AudioSignalPathDiagnostics.statusLabel(): String {
    if (directUsb || usbOutputBlocked) return outputName()
    val sourceRate = source?.sampleRate?.takeIf { it > 0 } ?: return "Signal Path"
    val hardware = platformRoute.reportedHardwareRate?.takeIf { it > 0 }
    return when {
        hardware != null && hardware != sourceRate -> "Reported ${rateKHz(hardware)}k"
        clientStream.backend == "AudioTrack" -> "Direct PCM"
        source?.mimeType?.contains("flac", true) == true -> "FLAC · Signal Path"
        else -> "Signal Path"
    }
}

fun AudioSignalPathDiagnostics.rateExplanation(): String {
    val sourceRate = source?.sampleRate?.takeIf { it > 0 }
    val client = clientStream.actualRate?.takeIf { it > 0 }
    if (directUsb) return when {
        client == null || !usbOpen -> "No active USB stream reported."
        sourceRate == null -> "USB stream $client Hz. Source rate unavailable."
        sourceRate != client -> "Unexpected USB rate mismatch · source $sourceRate Hz · stream $client Hz"
        else -> "USB and source rates match at $client Hz. SRC OFF. DAC output unverified."
    }
    val hardware = platformRoute.reportedHardwareRate?.takeIf { it > 0 }
    return when {
        hardware != null && client != null && hardware != client ->
            "Client $client Hz · reported hardware $hardware Hz. Conversion stage unknown."
        hardware != null && sourceRate != null && hardware != sourceRate ->
            "Source $sourceRate Hz · reported hardware $hardware Hz. Conversion stage unknown."
        hardware != null && client != null ->
            "Client and reported hardware rates match at $hardware Hz. This does not establish bit-perfect physical output."
        else -> "Hardware rate is not reported. Android AudioFlinger may resample; the primary rate hint does not verify the active mixer or hardware rate."
    }
}

fun pcmLabel(value: String?): String = when (value) {
    "I16", "2" -> "PCM 16-bit"
    "I24", "21" -> "PCM 24-bit packed"
    "I32", "22" -> "PCM 32-bit integer"
    "Float", "FLOAT", "4" -> "PCM float"
    null, "", "Unknown", "unknown" -> "Format not reported"
    else -> value
}

private fun rateKHz(rate: Int): String = java.math.BigDecimal(rate)
    .divide(java.math.BigDecimal(1000)).stripTrailingZeros().toPlainString()
