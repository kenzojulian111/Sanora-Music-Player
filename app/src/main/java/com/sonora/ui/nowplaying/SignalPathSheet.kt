package com.sonora.ui.nowplaying

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sonora.core.audio.*
import com.sonora.ui.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignalPathSheet(signal: AudioSignalPathDiagnostics, backend: OutputBackend, onBackend: (OutputBackend) -> Unit, bitrate: Long? = null, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = androidx.compose.ui.graphics.Color(0xF0151519), contentColor = androidx.compose.ui.graphics.Color.White,
        scrimColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = .45f),
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp), tonalElevation = 0.dp) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 30.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Signal Path", style = MaterialTheme.typography.headlineMedium)
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha=.14f)) {
                    Text(signal.fidelityLabel(), Modifier.padding(horizontal=14.dp,vertical=6.dp), color=MaterialTheme.colorScheme.primary, style=MaterialTheme.typography.labelMedium)
                }
            }
            val stream = signal.clientStream
            val route = signal.platformRoute
            val conversion = signal.conversion()
            val native = stream.backend == "AAudio" || stream.backend == "AudioTrack"
            val source = signal.source
            SignalStage("01", "Source file", source?.let {
                listOfNotNull(it.mimeType?.substringAfter('/')?.uppercase() ?: "Audio", it.bitsPerSample?.let { b -> "$b-bit" },
                    it.sampleRate.takeIf { hz -> hz > 0 }?.let { hz -> "$hz Hz" }).joinToString(" · ")
            } ?: "No source open", listOfNotNull(bitrate?.let { "$it kbps" }, when (source?.channels) {
                1 -> "Mono"; 2 -> "Stereo"; else -> source?.channels?.takeIf { it > 0 }?.let { "${it}ch" }
            }).joinToString(" · "))
            SignalStage("02", "Audio engine & stream", signal.engineName() + if (native && backend == OutputBackend.Auto) " · Auto" else "", buildString {
                append("${stream.actualRate?.let { "$it Hz" } ?: "Rate not reported"} · ${pcmLabel(stream.actualEncoding)}")
                if (stream.requestedRate != null && (stream.requestedRate != stream.actualRate || stream.requestedEncoding != stream.actualEncoding))
                    append("\nRequested ${stream.requestedRate} Hz · ${pcmLabel(stream.requestedEncoding)}")
                append("\n${stream.sharingMode ?: "Sharing not reported"} · Session ${stream.sessionId ?: "unknown"}")
                if (native) append("\nlibFLAC · " + if (route.gain == 1.0) "Unity gain · 0 dB" else "%.2f dB".format(20*kotlin.math.log10(route.gain)))
            })
            SignalStage("03", "Platform / hardware output", signal.outputName(), buildString {
                append(route.reportedHardwareRate?.takeIf { it > 0 }?.let { "$it Hz" } ?: "Hardware rate not reported")
                append(" · ${pcmLabel(route.reportedHardwareFormat)}")
                append(if (route.bitPerfect) "\nMIXER_BEHAVIOR_BIT_PERFECT" else "\nMixer bypass unconfirmed")
                route.primaryRateHint?.let { append("\nPrimary rate hint: $it Hz") }
            })
            GlassSurface {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(conversion ?: signal.rateExplanation(), style = MaterialTheme.typography.bodySmall,
                        color = if (conversion != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (native) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        listOf("XRuns" to signal.xrunCount, "Starvations" to signal.starvationCount, "Decode errors" to signal.decodeErrorCount).forEach { (label,count) ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(count?.toString() ?: "—", style = MaterialTheme.typography.titleLarge,
                                    color = if ((count ?: 0) > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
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
            signal.platformRoute.settings?.let { s ->
                val context = androidx.compose.ui.platform.LocalContext.current
                val store = remember(context) { DeviceAudioProfileStore(context) }
                fun save(value:DeviceSettings) {
                    store.save(value.copy(backend=backend))
                    com.sonora.playback.PlaybackRuntime.coordinator?.routeChanged()
                }
                if (s.locked) Text("Digital gain locked at 100% · ReplayGain bypassed", style = MaterialTheme.typography.bodySmall)
                Row { Text("Bit-perfect volume lock",Modifier.weight(1f)); Switch(s.locked,{save(s.copy(locked=it))}) }
                Row { ReplayGainMode.entries.forEach { mode -> FilterChip(s.mode==mode,{save(s.copy(mode=mode))},label={Text(mode.name)},enabled=!s.locked) } }
            }

        }
    }
}

@Composable
private fun SignalStage(number: String, label: String, title: String, detail: String) {
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha=.13f)) {
                Text(number, Modifier.padding(10.dp), color=MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
            }
            if (number != "03") Box(Modifier.width(1.dp).weight(1f).background(MaterialTheme.colorScheme.primary.copy(alpha=.4f)))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), color = androidx.compose.ui.graphics.Color(0xFFBDBAC4), textAlign = TextAlign.Start)
        }
    }
}
