package com.sonora.ui.nowplaying

import com.sonora.core.audio.AudioSignalPathDiagnostics
import com.sonora.core.audio.RouteDevice

/** Available devices and the primary-rate hint do not establish the active hardware path. */
fun AudioSignalPathDiagnostics.activeDevice(): RouteDevice? =
    platformRoute.devices.find { it.id == clientStream.routedDeviceId }

fun AudioSignalPathDiagnostics.outputName(): String {
    return activeDevice()?.let(com.sonora.audio.HardwareAudioProfiler::name)
        ?: platformRoute.candidateName?.let {"$it (preferred)"} ?: "Output not reported"
}

internal fun AudioSignalPathDiagnostics.conversion(): String? {
    val input = source?.sampleRate?.takeIf { it > 0 }
    val stream = clientStream.actualRate?.takeIf { it > 0 } ?: return null
    val output = platformRoute.reportedHardwareRate?.takeIf { it > 0 }
    return buildList {
        if (input != null && input != stream) add("Player resampling · $input → $stream Hz")
        if (output != null && output != stream) add("Android resampling · $stream → $output Hz")
    }.joinToString("\n").ifBlank { null }
}

fun AudioSignalPathDiagnostics.fidelityLabel() = when {
    clientStream.actualRate == null -> if (clientStream.backend.contains("Media3", true)) "Media3" else "Stream not reported"
    platformRoute.tier == 5 -> "Platform Mixer"
    platformRoute.tier == 4 -> "64-Bit Resampled Hi-Res"
    conversion() != null -> "Platform Mixer"
    platformRoute.bitPerfect && platformRoute.gain == 1.0 -> "Bit-Perfect Direct HAL"
    (clientStream.actualRate ?: 0) > 48000 -> "Hi-Res Native Stream"
    else -> "Platform policy"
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
        hardware != null && hardware != sourceRate -> "Mixer ${rateKHz(hardware)}k"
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
            "Android's output path converts the $client Hz client stream to the reported $hardware Hz hardware rate."
        hardware != null && sourceRate != null && hardware != sourceRate ->
            "The $sourceRate Hz source reaches a reported $hardware Hz hardware stream; sample-rate conversion occurs in the output path."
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
