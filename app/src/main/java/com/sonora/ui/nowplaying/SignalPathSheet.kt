package com.sonora.ui.nowplaying

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import com.sonora.ui.components.liquidGlass
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import com.sonora.BuildConfig
import com.sonora.core.audio.*
import com.sonora.core.audio.usb.DirectUsbRuntime
import com.sonora.core.audio.usb.DirectUsbStatus
import com.sonora.core.audio.usb.UsbAudioDeviceInfo
import com.sonora.core.audio.usb.UsbRatePlan
import com.sonora.core.audio.usb.capabilitySummary
import com.sonora.playback.PlaybackRuntime
import com.sonora.playback.UsbAudioProbe
import com.sonora.ui.*
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// Uniform parameter scale for this page: every value/title/fact uses the
// same modest size; only category labels stay small and the page title and
// fidelity score keep a slightly larger display size.
private val paramStyle = TextStyle(fontSize = 13.sp, lineHeight = 17.sp)
private val paramStrong = TextStyle(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold)
private val captionStyle = TextStyle(fontSize = 11.sp, lineHeight = 14.sp)
private val headingStyle = TextStyle(fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
private val scoreStyle = TextStyle(fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)

/**
 * Credential/URL redaction for Raw diagnostics and PNG export (spec §5.8):
 * masks query secrets, auth headers and long token-like runs so nothing
 * sensitive leaves the device in a snapshot.
 */
internal fun redactSensitive(text: String): String {
    var out = text
    out = Regex("https?://[^\\s\"']+").replace(out) { m ->
        val url = m.value
        url.substringBefore('?').let { if (it.length < url.length) "$it?•••" else url }
    }
    out = Regex("(?i)\\b(authorization|cookie|set-cookie|token|access_token|refresh_token|api[-_]?key|sig|signature|expires|password|passwd|secret)\\b\\s*[:=]\\s*[^\\s&,;\"']+")
        .replace(out) { "${it.groupValues[1]}=•••" }
    out = Regex("\\b[A-Za-z0-9_-]{32,}\\b").replace(out) { m ->
        // Keep short hex-ish ids (route/session numbers are short); mask long token runs.
        if (m.value.any { it.isLetter() } && m.value.any { it.isDigit() }) "•••" else m.value
    }
    return out
}

/**
 * Level 1 audio output sheet (spec §5.5): active device, Cast row, volume,
 * and one summary row that opens the full pipeline modal.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioOutputSheet(signal: AudioSignalPathDiagnostics, onBackend: (OutputBackend) -> Unit, bitrate: Long? = null, onDismiss: () -> Unit) {
    var pipeline by remember { mutableStateOf(false) }
    if (pipeline) {
        SignalPathSheet(signal, onBackend, bitrate) { pipeline = false }
        return
    }
    val stream = signal.clientStream
    val evidence = signal.bitPerfectEvidence()
    val verified = evidence == BitPerfectEvidence.SOFTWARE_VERIFIED
    val evidenceLabel = when (evidence) {
        BitPerfectEvidence.SOFTWARE_VERIFIED -> "Verified"
        BitPerfectEvidence.SYSTEM_REPORTED -> "System-reported"
        BitPerfectEvidence.UNVERIFIED -> "Unverified"
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color.Transparent, contentColor = Color.White, dragHandle = null,
        scrimColor = Color.Black.copy(alpha = .45f), tonalElevation = 0.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 8.dp)
            .liquidGlass(RoundedCornerShape(28.dp), Color(0xEF242427)).padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Spacer(Modifier.width(36.dp).height(4.dp).background(Color.White.copy(.35f), CircleShape).align(Alignment.CenterHorizontally))
            Text("Audio Output", Modifier.padding(top = 12.dp), style = headingStyle)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (evidence != BitPerfectEvidence.UNVERIFIED) Box(Modifier.size(9.dp).background(SonoraTokensAccent(), CircleShape))
                else Box(Modifier.size(9.dp).border(1.5.dp, SonoraTokensUnverified(), CircleShape))
                Text(signal.outputName(), Modifier.weight(1f), style = paramStrong)
                Text(evidenceLabel, style = captionStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (verified) Text("✓", style = paramStrong, color = SonoraTokensAccent())
            }
            Text("Cast · Unavailable in this build", style = paramStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HardwareVolume()
            val formatSummary = listOfNotNull(
                signal.source?.let { src ->
                    listOfNotNull(
                        src.bitsPerSample?.let { "$it-bit" },
                        src.sampleRate.takeIf { it > 0 }?.let { rateLabel(it) + " kHz" },
                    ).joinToString(" · ").ifBlank { null }
                },
            ).firstOrNull() ?: stream.actualEncoding ?: "Source format unavailable"
            Row(Modifier.fillMaxWidth()
                .background(Color.White.copy(.065f), RoundedCornerShape(16.dp))
                .clickable { pipeline = true }
                .padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Audio Pipeline · $formatSummary", Modifier.weight(1f), style = paramStrong)
                Text("›", style = paramStrong, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onDismiss, Modifier.fillMaxWidth()) { Text("Done", color = Color.White) }
        }
    }
}

private fun SonoraTokensAccent() = com.sonora.ui.theme.SonoraTokens.Accent
private fun SonoraTokensUnverified() = com.sonora.ui.theme.SonoraTokens.Unverified

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignalPathSheet(signal: AudioSignalPathDiagnostics, onBackend: (OutputBackend) -> Unit, bitrate: Long? = null, onDismiss: () -> Unit) {
    val studio = remember { mutableStateOf(false) }
    var rawTab by remember { mutableIntStateOf(0) }
    if(studio.value) {
        SquigEqualizerSheet(signal) { studio.value=false }
        return
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color.Transparent, contentColor = Color.White, dragHandle = null,
        scrimColor = Color.Black.copy(alpha = .45f), tonalElevation = 0.dp) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.86f).padding(horizontal = 22.dp, vertical = 8.dp)
            .liquidGlass(RoundedCornerShape(28.dp), Color(0xEF242427)).padding(horizontal = 18.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.width(36.dp).height(4.dp).background(Color.White.copy(.35f), CircleShape))
            Text("Audio Pipeline", Modifier.padding(top = 12.dp), style = headingStyle)
            Text("Live signal path, decoder to output", Modifier.padding(bottom = 8.dp), style = captionStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutputBackendStatus()
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                listOf("Overview", "Raw").forEachIndexed { index, label ->
                    SegmentedButton(selected = rawTab == index, onClick = { rawTab = index }, shape = SegmentedButtonDefaults.itemShape(index, 2)) {
                        Text(label, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val stream = signal.clientStream
            if (rawTab == 0) {
            val report = remember(signal, bitrate) { signal.copy(progress = null).report(bitrate) }
            val fidelity = remember(signal) { signal.fidelityScore() }
            Row(Modifier.fillMaxWidth().background(Color.White.copy(.065f), RoundedCornerShape(20.dp)).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                val accent = MaterialTheme.colorScheme.primary
                val rate = stream.actualRate?.takeIf { it > 0 && stream.streamState != "Closed" &&
                    (!signal.directUsb || signal.usbOpen) }
                Box(Modifier.size(72.dp).background(accent.copy(.07f), CircleShape), contentAlignment = Alignment.Center) {
                    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                        drawArc(if (rate == null) Color.Gray else accent, 130f, 280f, false,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(rate?.let { rateLabel(it) } ?: "--", style = paramStrong)
                        Text("kHz", style = MaterialTheme.typography.labelSmall, color = accent)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text("STREAM RATE", style = MaterialTheme.typography.labelSmall, color = accent)
                    Text(signal.fidelityLabel(), style = paramStrong)
                    Text(signal.outputName(), style = paramStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val srcRate = signal.source?.sampleRate?.takeIf { it > 0 }
                    val hwRate = signal.platformRoute.reportedHardwareRate?.takeIf { !signal.directUsb && it > 0 }
                    val pct = fidelity.score?.let { "$it%" } ?: "—"
                    val verdict = when {
                        srcRate == null || rate == null -> "rate not reported"
                        srcRate != rate -> "rate mismatch $srcRate → $rate Hz"
                        signal.directUsb -> "USB rate matches source"
                        hwRate != null && hwRate != rate -> "client exact · hardware reports $hwRate Hz"
                        else -> "exact · no conversion"
                    }
                    val readout = buildString {
                        srcRate?.let { append("src ${rateLabel(it)} kHz · ") }
                        append(rate?.let { "stream ${rateLabel(it)} kHz" } ?: "stream —")
                        hwRate?.let { append(" · hw ${rateLabel(it)} kHz") }
                        append(" · fidelity $pct · $verdict")
                    }
                    Text(readout, style = captionStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            FidelityCard(fidelity)
            BitPerfectEvidenceCard(signal)
            if (!signal.directUsb) DeviceCapabilitiesCard(signal.platformRoute.profile)
            UsbAudioCard()
            report.stages.forEachIndexed { i, stage ->
                SignalStage("0"+(i+1), stage.label, stage.title, stage.facts)
            }
            GlassSurface {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    report.findings.forEach { finding ->
                        Text(finding.observed+" / "+finding.comparison, style=paramStrong)
                        Text(listOfNotNull(finding.evidence, if(finding.verified) "Observed" else "Unverified", finding.action).joinToString(" / "), style=captionStyle, color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            } else {
            if (!signal.directUsb) Text("Route ID " + (stream.routedDeviceId ?: "unknown") + " / Session " + (stream.sessionId ?: "unknown"), style=captionStyle)
            UsbDescriptorPanel()
            OutlinedButton({ studio.value=true }) { Text("EQ Advanced") }
            ExportSignal { PlaybackRuntime.diagnostics.value.report(bitrate) }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (signal.directUsb || signal.usbOutputBlocked) "Android backend when Direct USB is off" else "Native output backend", style = paramStrong)
                OutputBackendSelector(onBackend, showStatus = false)
            }
            signal.fallbackReason?.takeIf { it.isNotBlank() && it != "none" }?.let { Text(it, style = captionStyle, color = MaterialTheme.colorScheme.secondary) }
            if (!signal.directUsb) signal.negotiation?.let { trace ->
                val expanded = remember(trace.generation) { mutableStateOf(false) }
                TextButton(onClick = { expanded.value = !expanded.value }) {
                    Text(if (expanded.value) "Hide output attempts" else "Output attempts (${trace.attempts.size})")
                }
                if (expanded.value) {
                    Text("Follow Source · ${trace.phase.name.lowercase().replace('_', ' ')}", style = paramStrong)
                    if (signal.pipeline != null) Text(redactSensitive(signal.detail), style = captionStyle)
                    for (attempt in trace.attempts) {
                        Text(redactSensitive(attempt.description()), style = captionStyle)
                    }
                }
            }
            if (!signal.directUsb) signal.platformRoute.settings?.let { DeviceOutputOptions(it, signal.negotiation?.phase == RoutePhase.FAILED) }
            } // else (Raw tab)

        }
            TextButton(onDismiss, Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Done", color = Color.White) }
        }
    }
}

@Composable
private fun DeviceOutputOptions(s: DeviceSettings, failed: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val store = remember(context) { DeviceAudioProfileStore(context) }
    val backend by PlaybackRuntime.outputBackend.collectAsStateWithLifecycle()
    val enabled = !backend.isSwitching
    fun save(change: DeviceSettings.() -> DeviceSettings) {
        // The store writes the whole profile. A stale route snapshot must not
        // undo the backend switch when the user changes another preference.
        val current = PlaybackRuntime.outputBackend.value
        if (current.isSwitching) return
        val route = PlaybackRuntime.diagnostics.value.platformRoute
        if (route.settings?.key != s.key) return
        val latest = route.profile?.let(store::load) ?: s
        if (latest.key != s.key) return
        store.save(latest.change().copy(backend = current.selectedBackend))
        PlaybackRuntime.coordinator?.bitPerfectModeChanged()
    }
    Row {
        Text("Bit-Perfect Mode", Modifier.weight(1f))
        Switch(s.bitPerfectMode, { save { copy(locked = it) } }, enabled = enabled)
    }
    Row {
        Text("No Android mixer", Modifier.weight(1f))
        Switch(s.mixerFree, { save { copy(mixerFree = it) } }, enabled = enabled)
    }
    Text(if (s.mixerFree) "Fail instead of using the mixer: only Exclusive AAudio or a confirmed bit-perfect USB mixer mode may open. If your device offers neither at the source rate, playback will not start."
        else "Allow the Android mixer (Shared) when Exclusive or bit-perfect output is unavailable.", style = captionStyle)
    Text(if (s.bitPerfectMode) "Original rate and precision only. EQ, ReplayGain and dither are off. Use device volume. Android may still resample."
        else "Always opens at the exact FLAC source rate — no upsampling, no downsampling. Reduced precision is allowed only if needed.", style = captionStyle)
    if (s.locked && failed) {
        Text("Could not open Bit-Perfect Mode output. Try another device or turn off Bit-Perfect Mode for compatibility.")
    }
    Row {
        Text("TPDF dither on bit-depth reduction", Modifier.weight(1f))
        Switch(s.dither && !s.locked, { save { copy(dither = it) } }, enabled = enabled && !s.locked)
    }
    Row {
        ReplayGainMode.entries.forEach { mode ->
            FilterChip(s.mode == mode, { save { copy(mode = mode) } }, label = { Text(mode.name) }, enabled = enabled && !s.locked)
        }
    }
}

private val OutputBackend.label: String get() = when (this) {
    OutputBackend.Auto -> "Auto"
    OutputBackend.AAudio -> "AAudio (Oboe)"
    OutputBackend.DirectPcm -> "AudioTrack (PCM)"
}

@Composable
private fun OutputBackendStatus() {
    val state by PlaybackRuntime.outputBackend.collectAsStateWithLifecycle()
    val active = when (val name = state.activeBackend) {
        "AAudio" -> OutputBackend.AAudio.label
        "AudioTrack" -> OutputBackend.DirectPcm.label
        else -> name?.takeIf { it.isNotBlank() } ?: "Not reported"
    }
    Column(Modifier.fillMaxWidth().background(Color.White.copy(.06f), RoundedCornerShape(12.dp))
        .padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("Active backend · $active", style = MaterialTheme.typography.labelMedium, color = SonoraTokensAccent())
        if (state.isSwitching) {
            Text("Switching to ${state.selectedBackend.label}…", style = captionStyle)
        }
        state.switchError?.let { Text(redactSensitive(it), style = captionStyle, color = MaterialTheme.colorScheme.error) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OutputBackendSelector(onBackend: (OutputBackend) -> Unit, showStatus: Boolean) {
    val state by PlaybackRuntime.outputBackend.collectAsStateWithLifecycle()
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        OutputBackend.entries.forEachIndexed { index, value ->
            SegmentedButton(
                selected = state.selectedBackend == value,
                onClick = { onBackend(value) },
                enabled = !state.isSwitching,
                shape = SegmentedButtonDefaults.itemShape(index, OutputBackend.entries.size),
            ) {
                Text(value.label, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    if (showStatus) OutputBackendStatus()
    Text(when (state.selectedBackend) {
        OutputBackend.Auto -> "Auto prefers AAudio (Oboe) for native playback."
        OutputBackend.AAudio -> "Use AAudio (Oboe) for native playback when supported."
        OutputBackend.DirectPcm -> "AudioTrack (PCM) offers compatibility with limited telemetry."
    }, style = captionStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun BitPerfectEvidenceCard(signal: AudioSignalPathDiagnostics) {
    val (title, detail) = when (signal.bitPerfectEvidence()) {
        BitPerfectEvidence.SOFTWARE_VERIFIED -> "Software path verified" to
            "Source rate, strict mode, and an exclusive or confirmed bit-perfect output path match. Physical DAC output is not measured."
        BitPerfectEvidence.SYSTEM_REPORTED -> "System-reported match" to
            "The reported stream rate matches the source. Android does not confirm the physical DAC bit stream."
        BitPerfectEvidence.UNVERIFIED -> "Unverified" to
            "The available route or processing data cannot verify a bit-perfect software path."
    }
    GlassSurface {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = paramStrong)
            Text(detail, style = captionStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun UsbDescriptorPanel() {
    val manager = PlaybackRuntime.usbRouteManager ?: return
    val probe = remember(manager) { UsbAudioProbe(manager) }
    val devices by probe.devices.collectAsStateWithLifecycle()
    val tone by manager.tone.collectAsStateWithLifecycle()
    val direct by DirectUsbRuntime.status.collectAsStateWithLifecycle()
    val eligible = remember(manager, devices) { devices.filter(manager::canTestTone) }
    val session by PlaybackRuntime.session.collectAsStateWithLifecycle()
    val player: Player? = session
    var playing by remember(player) { mutableStateOf(player?.playWhenReady == true) }
    LifecycleResumeEffect(manager, player) {
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                playing = playWhenReady
                if (playing) manager.stopTone()
            }
        }
        player?.addListener(listener)
        playing = player?.playWhenReady == true
        if (playing) manager.stopTone()
        onPauseOrDispose {
            player?.removeListener(listener)
            manager.stopTone()
        }
    }
    if (tone.active) {
        val view = LocalView.current
        DisposableEffect(view) {
            val previous = view.keepScreenOn
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = previous }
        }
    }
    val scope = rememberCoroutineScope()
    var pending by remember(manager) { mutableStateOf<String?>(null) }
    var result by remember(manager) { mutableStateOf<UsbAudioProbe.Result?>(null) }
    var copyStatus by remember(manager, tone.active) { mutableStateOf<String?>(null) }
    fun runProbe(device: UsbAudioDeviceInfo, test: Boolean) {
        if (pending != null || manager.tone.value.active || DirectUsbRuntime.status.value.busy) return
        manager.clearToneReport()
        pending = when {
            !device.hasPermission -> "Waiting for USB permission…"
            test -> "Opening USB device…"
            else -> "Reading descriptors…"
        }
        copyStatus = null
        result = null
        scope.launch {
            try {
                result = if (test) probe.testOpenRelease(device) { done ->
                    scope.launch { if (pending != null) pending = "Open/Release · $done/20" }
                } else probe.probe(device)
            } finally { pending = null }
        }
    }
    DirectUsbControls(direct, testsRunning = pending != null || tone.active)
    GlassSurface {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("USB DAC · Diagnostics", style = paramStrong)
            Text("Stop playback, calls and recording before tests. Probe and Open/Release are silent.", style = captionStyle)
            if (devices.isEmpty()) Text("No USB audio device connected", style = paramStyle)
            val idle = pending == null && !tone.active && !direct.busy
            devices.forEach { device ->
                Text(device.displayName, style = paramStyle)
                OutlinedButton(onClick = { runProbe(device, false) }, enabled = idle,
                    modifier = Modifier.fillMaxWidth()) { Text("Probe USB DAC Descriptors") }
                OutlinedButton(onClick = { runProbe(device, true) }, enabled = idle && !playing,
                    modifier = Modifier.fillMaxWidth()) { Text("Test Open/Release 20x") }
                if (BuildConfig.DEBUG && device in eligible) {
                    Text(UsbRatePlan.sweepMessage(device), style = captionStyle)
                    UsbToneControls(device.attachmentId, enabled = idle && !playing,
                        running = tone.active && tone.deviceId == device.deviceId,
                        stopping = tone.stopping, onStop = manager::stopTone) { gainDb ->
                        if (pending == null && !manager.tone.value.active && !DirectUsbRuntime.status.value.busy &&
                            PlaybackRuntime.session.value?.playWhenReady != true) {
                            result = null
                            copyStatus = null
                            manager.startTone(device, gainDb)
                        }
                    }
                }
            }
            if (BuildConfig.DEBUG && eligible.isEmpty() && !tone.active) {
                Text("For the 440 Hz test, connect AB13X, tap Probe and grant USB access.", style = captionStyle)
            }
            if (tone.report.isNotEmpty()) {
                UsbCopyReport(true, copyStatus, { copyStatus = it }) { manager.tone.value.report.takeIf { it.isNotEmpty() } }
                Text(tone.report, style = paramStyle)
            } else if (pending != null || result != null) {
                UsbProbeReport(probe, result, probe.copyText(result), pending, copyStatus) { copyStatus = it }
            }
        }
    }
}

@Composable
private fun DirectUsbControls(status: DirectUsbStatus, testsRunning: Boolean) {
    var copyStatus by remember(status.sessionId, status.busy) { mutableStateOf<String?>(null) }
    GlassSurface {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("AB13X · U3 hardware reading", style = captionStyle)
            Text("LEPAS IEM sebelum play pertama — FU 2 masih 0.0 dB", style = paramStrong, color = Color(0xFFFFCC80))
            Text("USB gain is separate from Android volume. Each stream starts at −35 dB.", style = captionStyle)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Direct USB (UAC) · " + if (status.enabled) "ON" else "OFF", Modifier.weight(1f), style = paramStrong)
                Switch(checked = status.enabled, onCheckedChange = { DirectUsbRuntime.setEnabled(it) },
                    enabled = status.enabled || (!testsRunning && !status.busy))
            }
            Text(if (status.enabled) "With a USB DAC connected, only native FLAC at the original sample rate can play. Android mixer fallback is disabled."
                else "Android output is enabled and may resample audio.", style = captionStyle)
            // Replacing the slider cancels unfinished gestures from a previous DAC session.
            androidx.compose.runtime.key(status.sessionId, status.active) {
                Text("U7 Safe SW Gain · "+(if (status.active) status.gainDb else -35)+" dB", style = paramStyle)
                Slider(value = if (status.active) status.gainDb.toFloat() else -35f,
                    onValueChange = { DirectUsbRuntime.setGainDb(status.sessionId, it.roundToInt().coerceIn(-60, 0)) },
                    valueRange = -60f..0f, enabled = status.active && status.enabled)
            }
            if (status.report.isNotBlank()) {
                if (!status.busy) Text("Last USB report", style = captionStyle)
                UsbCopyReport(true, copyStatus, { copyStatus = it }) {
                    DirectUsbRuntime.status.value.takeIf { it.sessionId == status.sessionId }?.report
                }
                Text(status.report, style = paramStyle)
            } else {
                Text("Grant USB access to a compatible DAC. Direct USB is used for native FLAC when enabled.", style = captionStyle)
            }
        }
    }
}

@Composable
private fun UsbToneControls(attachmentId: Long, enabled: Boolean, running: Boolean, stopping: Boolean,
                            onStop: () -> Unit, onStart: (Int) -> Unit) {
    var gainDb by remember(attachmentId) { mutableIntStateOf(-40) }
    Text("440 Hz · Software gain", style = paramStrong)
    if (running) {
        Text("Gain locked for this run. Stop or leave Raw to end the tone.",
            modifier = Modifier.heightIn(min = 48.dp), style = paramStyle)
    } else {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(-40, -35, -30).forEachIndexed { index, gain ->
                SegmentedButton(selected = gainDb == gain, onClick = { gainDb = gain },
                    enabled = enabled, shape = SegmentedButtonDefaults.itemShape(index, 3)) {
                    Text("$gain dB", style = paramStyle)
                }
            }
        }
    }
    Text("LEPAS IEM sebelum tekan tes", style = paramStrong, color = Color(0xFFFFCC80))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = {
            onStart(gainDb)
            gainDb = -40
        }, enabled = enabled, modifier = Modifier.weight(1f)) { Text("Test 440Hz Sine (60s)") }
        Button(onClick = onStop, enabled = running && !stopping) { Text(if (stopping && running) "Stopping…" else "Stop") }
    }
}

@Composable
private fun UsbCopyReport(enabled: Boolean, copyStatus: String?, onCopy: (String) -> Unit, content: () -> String?) {
    val context = LocalContext.current
    TextButton(onClick = {
        val text = content() ?: return@TextButton
        onCopy(try {
            val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("USB DAC report", text))
            "Report copied"
        } catch (_: RuntimeException) {
            "Could not copy the report"
        })
    }, enabled = enabled) { Text("Copy Report") }
    if (enabled) copyStatus?.let { Text(it, style = captionStyle) }
}

@Composable
private fun UsbProbeReport(probe: UsbAudioProbe, result: UsbAudioProbe.Result?, report: String?, pending: String?,
                           copyStatus: String?, onCopy: (String) -> Unit) {
    UsbCopyReport(report != null, copyStatus, onCopy) { probe.copyText(result) }
    val message = when {
        pending != null -> pending
        result == UsbAudioProbe.Result.Detached -> "USB device detached."
        result == UsbAudioProbe.Result.Denied -> "USB permission denied. Tap Probe to retry."
        result == UsbAudioProbe.Result.Empty -> "The device returned no descriptors."
        result == UsbAudioProbe.Result.Failed -> "Could not read USB descriptors. Tap Probe to retry."
        result != null && report == null -> "Device changed. Probe again."
        else -> report
    }
    if (message != null) Text(message, style = captionStyle, maxLines = 18,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}

/** USB DACs attached to the device, with the capabilities parsed from their own descriptors. */
@Composable
private fun UsbAudioCard() {
    val manager = PlaybackRuntime.usbRouteManager ?: return
    val devices by manager.devices.collectAsStateWithLifecycle()
    val direct by DirectUsbRuntime.status.collectAsStateWithLifecycle()
    val hardwareVolume by com.sonora.core.audio.usb.UsbAudioRuntime.hardwareVolumePercent.collectAsState()
    val volumeDrag = remember { mutableStateOf(100f) }
    androidx.compose.runtime.LaunchedEffect(hardwareVolume) { hardwareVolume?.let { volumeDrag.value = it } }
    if (devices.isEmpty()) return
    GlassSurface {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("USB AUDIO", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            devices.forEach { device ->
                Text(device.displayName, style = paramStrong)
                Text(device.capabilitySummary(), style = paramStyle)
                if (device.hasPermission && device.descriptors.hasVolumeControl && hardwareVolume != null) {
                    Text("DAC hardware volume · ${volumeDrag.value.toInt()}%", style = captionStyle)
                    Slider(
                        value = volumeDrag.value,
                        onValueChange = { volumeDrag.value = it },
                        onValueChangeFinished = {
                            com.sonora.core.audio.usb.UsbAudioRuntime.setHardwareVolumePercent(volumeDrag.value)
                        },
                        valueRange = 0f..100f,
                    )
                }
                if (device.hasPermission) {
                    Text("USB access granted · descriptors read from the device", style = captionStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text("USB access not granted yet", style = captionStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton({ manager.requestPermission(device.deviceId) }, enabled = !direct.busy) {
                        Text("Grant USB access")
                    }
                }
            }
        }
    }
}

/** What this specific device/HAL advertises, probed at route detection. */
@Composable
private fun DeviceCapabilitiesCard(profile: com.sonora.audio.HardwareProfile?) {
    fun encName(value: Int) = when (value) {
        1 -> "I8"; 2 -> "I16"; 4 -> "Float"; 21 -> "I24"; 22 -> "I32"; else -> "enc$value"
    }
    fun modeName(mode: com.sonora.audio.MixerMode): String {
        // mode.mask is a channel-position bitmask, not a channel count.
        val ch = when (mode.mask) { 4 -> "mono"; 12 -> "stereo"; else -> "${Integer.bitCount(mode.mask)}ch" }
        return "${mode.rate / 1000}kHz ${encName(mode.encoding)} $ch"
    }
    fun modesText(modes: List<com.sonora.audio.MixerMode>): String {
        val distinct = modes.distinct()
        if (distinct.isEmpty()) return "none reported"
        val shown = distinct.take(6).joinToString(" · ") { modeName(it) }
        return if (distinct.size > 6) "$shown · +${distinct.size - 6} more" else shown
    }
    GlassSurface {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("DEVICE CAPABILITIES", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (profile == null) {
                Text("No device profile yet — play a track first.", style = paramStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(profile.displayName.ifBlank { "Current output" }, style = paramStrong)
                val rates = profile.supportedSampleRates.distinct().sortedDescending()
                Text(
                    "Sample rates · " + if (rates.contains(-1)) "Any (HAL advertises -1)" else rates.joinToString(" · ") { "${it / 1000.0}kHz" }.ifBlank { "not reported" },
                    style = paramStyle,
                )
                val encs = profile.supportedEncodings.distinct()
                if (encs.isNotEmpty()) Text("Encodings · " + encs.joinToString(" · ") { encName(it) }, style = paramStyle)
                Text(
                    "Device class · " + profile.deviceClass.name.lowercase().replace('_', ' ') +
                        " · confidence " + profile.confidence.name.lowercase(),
                    style = paramStyle,
                )
                profile.nativeMixerRateHz?.let { Text("Native mixer rate · ${it / 1000.0}kHz", style = paramStyle) }
                Text(
                    "Direct modes · " + modesText(profile.directModes),
                    style = paramStyle,
                )
                Text(
                    "Bit-perfect modes · " + modesText(profile.bitPerfectModes),
                    style = paramStyle,
                )
                Text(
                    "AAudio · " + if (android.os.Build.VERSION.SDK_INT >= 27) "available (API ${android.os.Build.VERSION.SDK_INT})" else "not available (needs API 27+, this device is API ${android.os.Build.VERSION.SDK_INT})",
                    style = paramStyle,
                )
                Text(
                    "Media policy match · " + if (profile.mediaPolicyMatch) "yes" else "no" +
                        " · sources · " + profile.provenance.joinToString(", ") { it.name.lowercase().replace('_', ' ') }.ifBlank { "none" },
                    style = paramStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun FidelityCard(estimate: FidelityEstimate) {
    val score = estimate.score
    val color = when {
        score == null -> Color(0xFF9AA1AD)
        // Sole-accent gauge (spec §2): gold arc, dimmed as confidence drops.
        score >= 75 -> com.sonora.ui.theme.SonoraTokens.Accent
        score >= 50 -> com.sonora.ui.theme.SonoraTokens.Accent.copy(alpha = .55f)
        else -> com.sonora.ui.theme.SonoraTokens.TextTertiary
    }
    GlassSurface {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(
                            9.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                        drawArc(Color.White.copy(alpha = .14f), 135f, 270f, false, style = stroke)
                        if (score != null && score > 0) {
                            drawArc(color, 135f, 270f * score / 100f, false, style = stroke)
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(score?.toString() ?: "–", style = scoreStyle, color = color)
                        Text("/ 100", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("REPORTED PATH ESTIMATE", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(estimate.label, style = paramStrong)
                    Box(Modifier
                        .background(color.copy(alpha = .14f), RoundedCornerShape(50))
                        .border(1.dp, color.copy(alpha = .6f), RoundedCornerShape(50))
                        .padding(horizontal = 12.dp, vertical = 4.dp)) {
                        Text(estimate.badge, style = MaterialTheme.typography.labelMedium, color = color)
                    }
                }
            }
            if (estimate.deductions.isEmpty()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(if (score == null) "Required route data is unavailable; unknown states are not scored" else "No observed deviations in the reported inputs",
                        Modifier.weight(1f), style = paramStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (score != null) Text("0", style = paramStrong, color = color)
                }
            } else {
                HorizontalDivider(color = Color.White.copy(alpha = .1f))
                estimate.deductions.forEach { (reason, cost) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(reason, Modifier.weight(1f), style = paramStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("−$cost", style = paramStrong, color = color)
                    }
                }
            }
            Text("Estimate from the reported stream path. Android provides no DAC sample capture, so this is not a measured bit-perfect percentage.",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SignalStage(number: String, label: String, title: String, detail: String) {
    val reduced = com.sonora.ui.theme.LocalReducedEffects.current
    val reveal = remember { androidx.compose.animation.core.Animatable(if (reduced) 1f else 0f) }
    androidx.compose.runtime.LaunchedEffect(reduced) {
        if (reduced) reveal.snapTo(1f) else reveal.animateTo(1f, androidx.compose.animation.core.tween(220, (number.toInt() - 1) * 40))
    }
    Row(Modifier.height(IntrinsicSize.Min).graphicsLayer {
        alpha = (reveal.value * 2f).coerceAtMost(1f)
        translationY = (1f - reveal.value) * 6.dp.toPx()
    }, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha=.13f)) {
                Text(number, Modifier.padding(10.dp), color=MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
            }
            if (number != "04") Box(Modifier.width(1.dp).weight(1f).graphicsLayer {
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, 0f)
                scaleY = (2f * reveal.value - 1f).coerceAtLeast(0f)
            }.background(MaterialTheme.colorScheme.primary.copy(alpha=.4f)))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(title, style = paramStrong)
            if (label == "Decoder") DecoderFrameCounter()
            if (detail.isNotBlank()) Text(detail.trimStart('\n'), style = paramStyle.copy(fontFeatureSettings = "tnum"), color = androidx.compose.ui.graphics.Color(0xFFE1E1E6), textAlign = TextAlign.Start)
        }
    }
}

// Only the frame readout observes the position clock. The selector, route and
// rest of the report use structural changes; export freezes a snapshot on tap.
@Composable
private fun DecoderFrameCounter() {
    val live by PlaybackRuntime.diagnostics.collectAsStateWithLifecycle()
    val progress = live.progress ?: return
    val prefix = if (live.clientStream.backend.contains("Media3")) "Estimated frame" else "Frame"
    val total = progress.totalFrames.takeIf { it > 0 } ?: "unknown"
    Text("$prefix ${progress.actualPlaybackFrame} / $total", style = paramStyle.copy(fontFeatureSettings = "tnum"), color = Color(0xFFE1E1E6))
}
