package com.sonora.ui.nowplaying

import androidx.compose.ui.platform.LocalResources
import com.sonora.R
import com.sonora.audio.RouteConfidence
import com.sonora.playback.openBackend
import com.sonora.core.audio.AudioSignalPathDiagnostics
import com.sonora.core.audio.RouteDevice
import com.sonora.core.audio.OutputAttempt
import com.sonora.core.audio.OutputBackend

enum class BitPerfectEvidence { SOFTWARE_VERIFIED, SYSTEM_REPORTED, UNVERIFIED }

/** Evidence is limited to what SONORA and Android can observe; no DAC capture is implied. */
fun AudioSignalPathDiagnostics.bitPerfectEvidence(): BitPerfectEvidence {
    val sourceRate = source?.sampleRate?.takeIf { it > 0 } ?: return BitPerfectEvidence.UNVERIFIED
    val client = clientStream
    if (fallbackReason != null || openBackend() == null || client.actualRate != sourceRate || routeIsCandidate() || capabilityWarning() != null) {
        return BitPerfectEvidence.UNVERIFIED
    }
    val route = platformRoute
    val hardware = route.reportedHardwareRate?.takeIf { it > 0 }
    val precision = source?.bitsPerSample?.takeIf { it > 0 } ?: return BitPerfectEvidence.UNVERIFIED
    val width = client.actualValidBits ?: client.actualEncoding.pcmWidth() ?: return BitPerfectEvidence.UNVERIFIED
    if (width < precision || (hardware != null && hardware != sourceRate) ||
        route.settings?.bitPerfectMode != true || route.gain != 1.0 || route.eqSlot != null || decoderLabel() != "Native FLAC") {
        return BitPerfectEvidence.UNVERIFIED
    }
    val dsp = pipeline ?: return BitPerfectEvidence.UNVERIFIED
    if (dsp.filters != 0 || dsp.preamp != 1.0 || dsp.dither || dsp.taps > 0) return BitPerfectEvidence.UNVERIFIED
    return when {
        client.sharingMode == "Exclusive" || route.bitPerfect -> BitPerfectEvidence.SOFTWARE_VERIFIED
        hardware == client.actualRate -> BitPerfectEvidence.SYSTEM_REPORTED
        else -> BitPerfectEvidence.UNVERIFIED
    }
}

internal fun OutputAttempt.description() = buildString {
    append(if (sharing == "Exclusive (usbfs)") "USB isochronous" else if (backend == OutputBackend.AAudio) "AAudio (Oboe)" else "AudioTrack (PCM)")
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

/** A routed stream wins over policy and probe candidates, even during a device change. */
fun AudioSignalPathDiagnostics.routeId(): Int? = clientStream.routedDeviceId?.takeIf { it > 0 }
    ?: platformRoute.profile?.takeIf { it.connected }?.deviceId

internal fun AudioSignalPathDiagnostics.observedUsb(): Boolean =
    clientStream.backend == "USB isochronous" && openBackend() != null &&
        clientStream.usbDeviceId != null && !clientStream.outputDeviceName.isNullOrBlank()

internal fun AudioSignalPathDiagnostics.hasObservedOutput(): Boolean = openBackend() != null && (observedUsb() || activeDevice() != null)

fun AudioSignalPathDiagnostics.routeIsCandidate(): Boolean = !observedUsb() &&
    (clientStream.routedDeviceId ?: 0) <= 0 && platformRoute.profile?.let {
        it.connected && it.confidence != RouteConfidence.ROUTED
    } == true

fun AudioSignalPathDiagnostics.activeDevice(): RouteDevice? {
    if (routeIsCandidate()) return null
    val id = routeId() ?: return null
    return platformRoute.devices.find { it.isSink && it.id == id }
}

fun AudioSignalPathDiagnostics.outputName(): String {
    if (observedUsb()) return requireNotNull(clientStream.outputDeviceName)
    activeDevice()?.let { return com.sonora.audio.HardwareAudioProfiler.name(it) }
    val id = routeId()
    val profile = platformRoute.profile?.takeIf { it.connected && it.deviceId == id }
    if (profile != null) return profile.displayName + if (routeIsCandidate()) " (candidate)" else ""
    return platformRoute.candidateName?.let { "$it (candidate)" } ?: "Output not reported"
}

private fun String?.pcmCode(): Int? = when (this?.uppercase()) {
    "I16", "2" -> 2
    "I24", "21" -> 21
    "I32", "22" -> 22
    "FLOAT", "4" -> 4
    else -> null
}

internal fun String?.pcmWidth(): Int? = when (pcmCode()) {
    2 -> 16
    21 -> 24
    22 -> 32
    else -> null
}

private fun encodingTag(code: Int) = when (code) {
    2 -> "I16"
    3 -> "I8"
    4 -> "Float"
    21 -> "I24"
    22 -> "I32"
    else -> "encoding $code"
}

/** Empty capability sets are unknown. Only compare a profile belonging to this stream's route. */
fun AudioSignalPathDiagnostics.capabilityWarning(): String? = capabilityWarning(null)

@androidx.compose.runtime.Composable
internal fun AudioSignalPathDiagnostics.displayWarning(): String? = capabilityWarning(LocalResources.current)

private fun AudioSignalPathDiagnostics.capabilityWarning(resources: android.content.res.Resources?): String? {
    val client = clientStream
    if (openBackend() == null || client.backend == "USB isochronous") return null
    val rate = client.actualRate ?: return null
    val encoding = client.actualEncoding.pcmCode()
    val hardwareEncoding = platformRoute.reportedHardwareFormat.pcmCode()
    val profile = platformRoute.profile?.takeIf { it.connected && it.deviceId == routeId() }
    val device = activeDevice()
    val rates = profile?.supportedSampleRates?.takeIf { it.isNotEmpty() } ?: device?.sampleRates.orEmpty()
    val encodings = profile?.supportedEncodings?.takeIf { it.isNotEmpty() } ?: device?.encodings.orEmpty()
    val rateMismatch = -1 !in rates && rates.any { it > 0 } && rate !in rates
    val pcmEncodings = encodings.filter { it in setOf(2, 3, 4, 21, 22) }
    val encodingMismatch = encoding != null && pcmEncodings.isNotEmpty() && encoding !in pcmEncodings
    val reportedMismatch = hardwareEncoding != null && encoding != null && hardwareEncoding != encoding
    if (!rateMismatch && !encodingMismatch && !reportedMismatch) return null
    return buildString {
        append("Stream: "+rateKHz(rate)+" kHz")
        if (encoding != null) append(" / "+encodingTag(encoding))
        if (rateMismatch || encodingMismatch) {
            append(if (routeIsCandidate()) ". Android candidate advertises " else ". Android advertises ")
            if (rateMismatch) append(rates.filter { it > 0 }.distinct().joinToString(limit = 6) { rateKHz(it) + " kHz" })
            if (rateMismatch && encodingMismatch) append(" / ")
            if (encodingMismatch) append(pcmEncodings.distinct().joinToString(limit = 6, transform = ::encodingTag))
        }
        if (reportedMismatch) append(". Hardware format reported: "+encodingTag(checkNotNull(hardwareEncoding)))
        if (resources == null) {
            append(if (rateMismatch) ". Android may resample" else ". Android may convert the format")
            append(". DAC output is unverified.")
        } else {
            appendLine()
            append(resources.getString(if (rateMismatch) R.string.mismatch_rate else R.string.mismatch_format))
        }
    }
}

/** Decoder identity is independent of backend preference and any historical fallback reason. */
internal fun AudioSignalPathDiagnostics.decoderLabel(): String {
    val mime = source?.mimeType?.substringBefore(';')?.trim()?.lowercase()
    return when {
        clientStream.backend.contains("Media3", true) -> "Media3"
        mime == "audio/x-dsf" || mime == "audio/x-dff" -> "DSD (DoP)"
        mime == "audio/flac" || mime == "audio/x-flac" || mime == "application/flac" -> "Native FLAC"
        pipeline != null && !mime.isNullOrBlank() -> "MediaCodec PCM bridge"
        else -> "Unavailable"
    }
}

fun AudioSignalPathDiagnostics.transportLabel(): String {
    val backend = openBackend() ?: return "Stream not opened"
    val output = when (backend) {
        "AAudio" -> "AAudio (Oboe)"
        "AudioTrack" -> "AudioTrack (PCM)"
        "Media3 fallback" -> "Media3"
        else -> backend
    }
    return when (val decoder = decoderLabel()) {
        "Media3", "Unavailable" -> output
        else -> "$decoder · $output"
    }
}

internal fun AudioSignalPathDiagnostics.conversion(): String? {
    val input = source?.sampleRate?.takeIf { it > 0 }
    val stream = clientStream.actualRate?.takeIf { it > 0 } ?: return null
    val output = platformRoute.reportedHardwareRate?.takeIf { it > 0 }
    return buildList {
        if (input != null && input != stream) {
            add("Source → client · $input → $stream Hz")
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
    val open = openBackend() != null
    if (!open) return FidelityEstimate(null, "No active stream", "Unverified", emptyList())
    val deductions = mutableListOf<Pair<String, Int>>()
    fun deduct(reason: String, cost: Int) { deductions += reason to cost }
    val srcRate = s?.sampleRate?.takeIf { it > 0 }
    val bits = s?.bitsPerSample?.takeIf { it > 0 }
    val width = c.actualEncoding.pcmWidth()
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
    if (capabilityWarning() != null) {
        return FidelityEstimate(null, "Conflicting format reports", "Unverified", sorted)
    }
    if (!requiredInputsKnown || routeIsCandidate()) {
        val label = if (c.backend == "AudioTrack") "AudioTrack: limited telemetry" else "Incomplete telemetry"
        return FidelityEstimate(null, label, "Unverified", sorted)
    }
    if (fallbackReason != null) {
        return FidelityEstimate(null, "Compatibility output", "Unverified", sorted)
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
    clientStream.streamState == "Closed" -> "Stream closed"
    clientStream.actualRate == null -> if (clientStream.backend.contains("Media3", true)) "Media3" else "Stream not reported"
    openBackend() == null -> "Stream inactive"
    capabilityWarning() != null -> "Format reports differ"
    conversion() != null -> "Rate mismatch"
    fallbackReason != null -> "Compatibility output"
    platformRoute.bitPerfect && platformRoute.gain == 1.0 -> "Bit-perfect preference confirmed"
    clientStream.actualRate == source?.sampleRate -> "Source-rate stream"
    else -> "Hardware path unknown"
}

fun AudioSignalPathDiagnostics.engineName(): String = transportLabel()

fun AudioSignalPathDiagnostics.statusLabel(): String {
    val sourceRate = source?.sampleRate?.takeIf { it > 0 }
    val hardware = platformRoute.reportedHardwareRate?.takeIf { it > 0 }
    return when {
        capabilityWarning() != null -> "Format reports differ"
        openBackend() != null && clientStream.backend == "AudioTrack" -> "AudioTrack (PCM)"
        openBackend() != null && decoderLabel() == "Media3" -> "Media3"
        openBackend() != null && decoderLabel() == "MediaCodec PCM bridge" -> "PCM bridge"
        sourceRate != null && hardware != null && hardware != sourceRate -> "Reported "+rateKHz(hardware)+"k"
        openBackend() != null && decoderLabel() == "Native FLAC" -> "FLAC · Signal Path"
        else -> "Signal Path"
    }
}

fun AudioSignalPathDiagnostics.rateExplanation(): String {
    capabilityWarning()?.let { return it }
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
