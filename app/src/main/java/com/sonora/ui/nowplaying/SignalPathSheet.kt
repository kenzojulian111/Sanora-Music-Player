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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sonora.core.audio.*
import com.sonora.ui.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignalPathSheet(signal: AudioSignalPathDiagnostics, backend: OutputBackend, onBackend: (OutputBackend) -> Unit, bitrate: Long? = null, onDismiss: () -> Unit) {
    val studio = remember { mutableStateOf(false) }
    if(studio.value) {
        SquigEqualizerSheet(signal) { studio.value=false }
        return
    }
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
            val native = signal.pipeline != null
            val report = remember(signal,bitrate) { signal.report(bitrate) }
            report.stages.forEachIndexed { i, stage ->
                SignalStage("0"+(i+1), stage.label, stage.title, stage.facts)
            }
            Text(signal.outputName(), style=MaterialTheme.typography.titleMedium)
            val stream = signal.clientStream
            Text("Route ID " + (stream.routedDeviceId ?: "unknown") + " / Session " + (stream.sessionId ?: "unknown"), style=MaterialTheme.typography.bodySmall)
            GlassSurface {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    report.findings.forEach { finding ->
                        Text(finding.observed+" / "+finding.comparison, style=MaterialTheme.typography.titleSmall)
                        Text(listOfNotNull(finding.evidence, if(finding.verified) "Observed" else "Unverified", finding.action).joinToString(" / "), style=MaterialTheme.typography.bodySmall, color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            OutlinedButton({ studio.value=true }) { Text("AutoEQ Studio") }
            ExportSignal(report)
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
            signal.negotiation?.let { trace ->
                val expanded = remember(trace.generation) { mutableStateOf(false) }
                TextButton(onClick = { expanded.value = !expanded.value }) {
                    Text(if (expanded.value) "Hide output attempts" else "Output attempts (${trace.attempts.size})")
                }
                if (expanded.value) {
                    Text("Follow Source · ${trace.phase.name.lowercase().replace('_', ' ')}", style = MaterialTheme.typography.titleSmall)
                    if (native || stream.backend.contains("Media3")) Text(signal.detail, style = MaterialTheme.typography.bodySmall)
                    for (attempt in trace.attempts) {
                        Text(attempt.description(), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            signal.platformRoute.settings?.let { s ->
                val context = androidx.compose.ui.platform.LocalContext.current
                val store = remember(context) { DeviceAudioProfileStore(context) }
                fun save(value:DeviceSettings) {
                    store.save(value.copy(backend=backend))
                    com.sonora.playback.PlaybackRuntime.coordinator?.routeChanged()
                }
                if (s.locked) Text("Digital gain locked at 100% · ReplayGain bypassed", style = MaterialTheme.typography.bodySmall)
                Row { Text("Application volume lock",Modifier.weight(1f)); Switch(s.locked,{save(s.copy(locked=it))}) }
                Text("Use device volume for listening level. The lock keeps app gain at unity.", style = MaterialTheme.typography.bodySmall)
                Row {
                    Text("TPDF dither on bit-depth reduction", Modifier.weight(1f))
                    Switch(s.dither && !s.locked, {save(s.copy(dither=it))}, enabled = !s.locked)
                }
                Row { ReplayGainMode.entries.forEach { mode -> FilterChip(s.mode==mode,{save(s.copy(mode=mode))},label={Text(mode.name)},enabled=!s.locked) } }
            }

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
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), color = androidx.compose.ui.graphics.Color(0xFFBDBAC4), textAlign = TextAlign.Start)
        }
    }
}
