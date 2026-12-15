package com.sonora.ui.nowplaying

import com.sonora.core.audio.AudioSignalPathDiagnostics
import com.sonora.core.audio.RouteDevice
import com.sonora.core.audio.OutputAttempt
import com.sonora.core.audio.OutputBackend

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
    platformRoute.devices.find { it.id == clientStream.routedDeviceId }

fun AudioSignalPathDiagnostics.outputName(): String {
    return activeDevice()?.let(com.sonora.audio.HardwareAudioProfiler::name)
        ?: platformRoute.candidateName?.let {"$it (candidate)"} ?: "Output not reported"
}

internal fun AudioSignalPathDiagnostics.conversion(): String? {
    val input = source?.sampleRate?.takeIf { it > 0 }
    val stream = clientStream.actualRate?.takeIf { it > 0 } ?: return null
    val output = platformRoute.reportedHardwareRate?.takeIf { it > 0 }
    return buildList {
        if (input != null && input != stream) {
            val stage = if (platformRoute.tier in 4..5 && stream < input) "SONORA downsampling" else "Source → client"
            add("$stage · $input → $stream Hz")
        }
        if (output != null && output != stream) add("Client → reported hardware · $stream → $output Hz\nConversion stage unknown")
    }.joinToString("\n").ifBlank { null }
}

fun AudioSignalPathDiagnostics.fidelityLabel() = when {
    clientStream.streamState == "Closed" -> "Stream closed"
    clientStream.actualRate == null -> if (clientStream.backend.contains("Media3", true)) "Media3" else "Stream not reported"
    platformRoute.tier in 4..5 -> "SONORA downsampling"
    conversion() != null -> "Rate mismatch"
    platformRoute.bitPerfect && platformRoute.gain == 1.0 -> "Bit-perfect preference confirmed"
    clientStream.actualRate == source?.sampleRate -> "Source-rate stream"
    else -> "Hardware path unknown"
}

fun AudioSignalPathDiagnostics.engineName(): String = when {
    clientStream.backend.contains("Media3", true) -> "Media3"
    clientStream.backend == "AudioTrack" -> "Native FLAC (Direct PCM)"
    clientStream.backend == "AAudio" -> "Native FLAC (AAudio / Oboe)"
    else -> "Stream not opened"
}

fun AudioSignalPathDiagnostics.statusLabel(): String {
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
