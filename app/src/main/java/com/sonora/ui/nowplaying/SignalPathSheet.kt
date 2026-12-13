package com.sonora.ui.nowplaying

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sonora.core.audio.*
import com.sonora.ui.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignalPathSheet(signal: AudioSignalPathDiagnostics, backend: OutputBackend, onBackend: (OutputBackend) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = androidx.compose.ui.graphics.Color(0xF0151519), contentColor = androidx.compose.ui.graphics.Color.White,
        scrimColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = .45f),
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp), tonalElevation = 0.dp) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 30.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Signal Path", style = MaterialTheme.typography.headlineMedium)
                Text("From your file to the output stream", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SignalStage("01", "Source file", signal.source?.let { s ->
                "${s.mimeType?.substringAfter('/')?.uppercase() ?: "Audio"} · ${s.bitsPerSample?.let { "$it-bit" } ?: "Depth not reported"}"
            } ?: "No source open", signal.source?.let { s ->
                "${s.sampleRate.takeIf { it > 0 }?.let { "$it Hz" } ?: "Rate not reported"} · ${s.channels.takeIf { it > 0 }?.let { "${it}ch" } ?: "Channels not reported"}"
            }.orEmpty())
            SignalStage("02", "Audio engine & stream", signal.engineName() + if(backend==OutputBackend.Auto) " · Auto" else "", buildString {
                val c = signal.clientStream
                append("Actual: ${c.actualRate?.takeIf { it > 0 }?.let { "$it Hz" } ?: "Rate not reported"} · ${pcmLabel(c.actualEncoding)}")
                append("\nRequested: ${c.requestedRate?.let { "$it Hz" } ?: "Not reported"} · ${pcmLabel(c.requestedEncoding)}")
                append("\n${c.sharingMode ?: "Sharing mode not reported"} · Session ${c.sessionId ?: "not reported"}")
            })
            signal.platformRoute.settings?.let { s ->
                val store=DeviceAudioProfileStore(androidx.compose.ui.platform.LocalContext.current)
                fun save(value:DeviceSettings) {
                    store.save(value.copy(backend=backend))
                    com.sonora.playback.PlaybackRuntime.coordinator?.routeChanged()
                }
                Text(if(s.locked) "Digital gain 100% locked / ReplayGain bypassed" else "Digital gain %.2f dB".format(20*kotlin.math.log10(signal.platformRoute.gain)))
                Text(if(signal.platformRoute.tier in 4..5) "64-bit Sinc to " + signal.clientStream.actualRate + " Hz" else "Sample rate conversion bypassed")
                Row { Text("Bit-perfect volume lock",Modifier.weight(1f)); Switch(s.locked,{save(s.copy(locked=it))}) }
                Row { ReplayGainMode.entries.forEach { mode -> FilterChip(s.mode==mode,{save(s.copy(mode=mode))},label={Text(mode.name)},enabled=!s.locked) } }
            }
            SignalStage("03", "Platform / hardware output", signal.outputName(), buildString {
                val r = signal.platformRoute
                appendLine(signal.fidelityLabel())
                appendLine(if(r.bitPerfect) "MIXER_BEHAVIOR_BIT_PERFECT" else "Mixer bypass unconfirmed")
                append("Reported hardware: ${r.reportedHardwareRate?.takeIf { it > 0 }?.let { "$it Hz" } ?: "Not reported"}")
                append("\n${pcmLabel(r.reportedHardwareFormat)} · ${signal.clientStream.sharingMode ?: "Sharing mode not reported"}")
                append("\nPrimary rate hint: ${r.primaryRateHint?.let { "$it Hz" } ?: "Not reported"}")
                append("\nXRuns: ${signal.xrunCount ?: "Not reported"} · Starvations: ${signal.starvationCount}")
            })
            GlassSurface { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(signal.rateExplanation(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Physical endpoint is not measured. A direct client stream does not establish bit-perfect output.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Native output backend", style = MaterialTheme.typography.titleSmall)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf(OutputBackend.Auto to "Auto", OutputBackend.AAudio to "AAudio (Oboe)", OutputBackend.DirectPcm to "Direct PCM").forEachIndexed { index, (value, label) ->
                        SegmentedButton(selected = backend == value, onClick = { onBackend(value) }, shape = SegmentedButtonDefaults.itemShape(index, 3)) { Text(label, style = MaterialTheme.typography.labelMedium) }
                    }
                }
                Text("Direct PCM uses AudioTrack. Switching reopens the native stream at its current position.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            signal.fallbackReason?.takeIf { it.isNotBlank() && it != "none" }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary) }
            Text("Decode errors: ${signal.decodeErrorCount}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SignalStage(number: String, label: String, title: String, detail: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Surface(shape = CircleShape, color = androidx.compose.ui.graphics.Color(0xFF29292C), border = BorderStroke(1.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = .1f))) {
            Text(number, Modifier.padding(10.dp), style = MaterialTheme.typography.labelSmall)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), color = androidx.compose.ui.graphics.Color(0xFFBDBAC4), textAlign = TextAlign.Start)
        }
    }
}
