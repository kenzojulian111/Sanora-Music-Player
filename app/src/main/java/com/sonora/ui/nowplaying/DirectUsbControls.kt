package com.sonora.ui.nowplaying

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.core.audio.usb.DirectUsbRuntime
import com.sonora.core.audio.usb.DirectUsbStatus
import com.sonora.core.audio.usb.UsbAccessState
import com.sonora.core.audio.usb.UsbVolumeState
import com.sonora.ui.GlassSurface
import com.sonora.ui.theme.SonoraTokens
import kotlin.math.roundToInt

private val warning = Color(0xFFFFCC80)

/** A transport counter tick should not invalidate the whole player or the Settings page. */
@Composable
internal fun directUsbControlStatus(): State<DirectUsbStatus> {
    val source = DirectUsbRuntime.status.collectAsStateWithLifecycle()
    return remember(source) { derivedStateOf(structuralEqualityPolicy()) { source.value.copy(report = "", overview = null) } }
}

@Composable
internal fun DirectUsbOverview() {
    val state by DirectUsbRuntime.status.collectAsStateWithLifecycle()
    val live = state.takeIf { it.active && it.busy && !it.switching }?.overview ?: return
    Text(live, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Both entry points observe the playback service. Neither one owns a USB connection. */
@Composable
internal fun DirectUsbControls(showDetails: Boolean, testsRunning: Boolean = false) {
    val status by if (showDetails) DirectUsbRuntime.status.collectAsStateWithLifecycle() else directUsbControlStatus()
    val access by DirectUsbRuntime.access.collectAsStateWithLifecycle()
    val switching = status.switching || access is UsbAccessState.Switching
    val permissionNeeded = access is UsbAccessState.PermissionRequired || access is UsbAccessState.PermissionDenied
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    GlassSurface {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Direct USB (UAC) · " + if (status.enabled) "ON" else "OFF",
                    Modifier.weight(1f), style = type.titleSmall)
                Switch(checked = status.enabled, enabled = !testsRunning && !switching,
                    modifier = Modifier.semantics { contentDescription = "Direct USB (UAC)" },
                    onCheckedChange = { DirectUsbRuntime.setEnabled(it) })
            }
            UsbAccessBadge(access)
            val device = listOf(access.deviceLabel, access.vidPid).filter(String::isNotBlank).joinToString(" · ")
            if (device.isNotEmpty()) Text("REPORTED · $device", style = type.bodySmall)
            if (access is UsbAccessState.Error) {
                Text(redactSensitive(access.message), style = type.bodySmall, color = colors.error)
            }
            if (permissionNeeded) {
                Button(onClick = { DirectUsbRuntime.grantAccess() }, modifier = Modifier.fillMaxWidth(),
                    enabled = !status.busy && !testsRunning) { Text("Grant USB Access") }
            }
            Text(when {
                switching -> "Menunggu perubahan rute USB selesai."
                status.releaseFailed -> "Android belum mengonfirmasi pemulihan driver USB."
                !status.enabled -> "Nonaktif · Android mengatur pemakaian DAC bersama aplikasi lain."
                access is UsbAccessState.Active -> "SONORA memakai USB DAC secara eksklusif. Suara aplikasi lain mungkin tidak lewat DAC."
                else -> "Akses eksklusif ke USB DAC dimulai saat pemutaran Direct USB aktif."
            }, style = type.bodySmall, color = colors.onSurfaceVariant)
            if (status.enabled) {
                Text("Saat FLAC diputar, rate lagu harus didukung DAC. Matikan Direct USB untuk mengembalikan DAC ke Android.",
                    style = type.labelSmall, color = colors.onSurfaceVariant)
            }
            if (showDetails) {
                if (access !is UsbAccessState.NoDevice) {
                    Text("Video YTM memakai Android (Media3). Matikan Direct USB agar suara video keluar lewat DAC.",
                        style = type.labelSmall, color = colors.onSurfaceVariant)
                }
                HorizontalDivider(color = SonoraTokens.Hairline)
                Text("LEPAS IEM sebelum tes pertama", style = type.labelLarge, color = warning)
                Text("REPORTED · Target awal −35 dB · Ramp 20 ms", style = type.bodySmall)
                UsbHardwareOptIn(status, access, testsRunning)
                DirectUsbVolume(status)
                var copyStatus by remember(status.sessionId, status.busy, status.enabled) { mutableStateOf<String?>(null) }
                UsbCopyReport(true, copyStatus, { copyStatus = it }) { DirectUsbRuntime.copyReport() }
                if (status.report.isNotBlank()) {
                    if (!status.busy) Text("Laporan sesi terakhir", style = type.labelMedium, color = colors.onSurfaceVariant)
                    Text(status.report, style = type.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun UsbAccessBadge(access: UsbAccessState) {
    val label = when (access) {
        is UsbAccessState.NoDevice -> "No device"
        is UsbAccessState.PermissionRequired -> "Permission required"
        is UsbAccessState.PermissionDenied -> "Permission denied"
        is UsbAccessState.GrantedStandby -> "Granted · Standby"
        is UsbAccessState.Active -> "Granted · Active"
        is UsbAccessState.Switching -> "Switching…"
        is UsbAccessState.Error -> "USB error"
    }
    val tint = when (access) {
        is UsbAccessState.PermissionDenied, is UsbAccessState.Error -> MaterialTheme.colorScheme.error
        is UsbAccessState.NoDevice -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> SonoraTokens.Accent
    }
    val evidence = when (access) {
        is UsbAccessState.NoDevice -> "UNAVAILABLE"
        is UsbAccessState.Active -> "VERIFIED"
        else -> "REPORTED"
    }
    Surface(shape = RoundedCornerShape(20.dp), color = tint.copy(alpha = .12f), contentColor = tint) {
        Text("$evidence · $label", Modifier.padding(horizontal = 10.dp, vertical = 5.dp), style = MaterialTheme.typography.labelMedium)
    }
}

internal fun DirectUsbStatus.canOptIntoHardware(access: UsbAccessState, testsRunning: Boolean) =
    enabled && hardwareAvailable && !active && !busy && !switching && !testsRunning && access is UsbAccessState.GrantedStandby

@Composable
private fun UsbHardwareOptIn(status: DirectUsbStatus, access: UsbAccessState, testsRunning: Boolean) {
    val available = status.canOptIntoHardware(access, testsRunning)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Hardware Volume (Feature Unit)", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Switch(checked = status.hardwareRequested, enabled = available,
            modifier = Modifier.semantics { contentDescription = "Hardware Volume (Feature Unit)" },
            onCheckedChange = { requested ->
                val live = DirectUsbRuntime.status.value
                if (DirectUsbRuntime.access.value === access && live.sessionId == status.sessionId &&
                    live.canOptIntoHardware(access, testsRunning)) {
                    DirectUsbRuntime.requestHardwareVolume(requested)
                }
            })
    }
    val hint = when {
        testsRunning -> "Hentikan tes USB untuk mengubah mode volume."
        status.busy || status.active -> "Jeda pemutaran dan tunggu Standby untuk mengubah mode volume."
        !status.enabled -> "Aktifkan Direct USB untuk memilih kontrol volume DAC."
        access !is UsbAccessState.GrantedStandby -> "Perlu izin USB dan status Standby."
        !status.hardwareAvailable -> "UNAVAILABLE · DAC belum melaporkan kontrol volume master untuk playback."
        status.hardwareRequested -> "REPORTED · Opt-in ON untuk koneksi ini. Kontrol DAC aktif setelah verifikasi saat Play."
        else -> "REPORTED · Opt-in OFF. SONORA hanya membaca volume DAC dan mengatur volume lewat software."
    }
    Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private val UsbVolumeState.loud: Boolean
    get() = !muted && maxOf(UsbVolumeState.dbForStep(step).toDouble(), (hardwareDb ?: 0.0) + softwareDb) > -12.0

@Composable
private fun DirectUsbVolume(status: DirectUsbStatus) {
    val active = status.active && status.enabled && !status.switching
    val volume = status.volume
    LaunchedEffect(status.sessionId, active) {
        if (active) DirectUsbRuntime.refreshVolume()
    }
    Text("Direct USB Volume", style = MaterialTheme.typography.titleSmall)
    if (active) {
        val mute = if (volume.muted) "ON" else "OFF"
        Text("REPORTED · ${volume.mode} · SW ${volume.softwareDb} dB · Mute $mute",
            style = MaterialTheme.typography.bodySmall)
        val hardware = volume.hardwareDb?.let { "VERIFIED · HW $it dB" } ?: "UNAVAILABLE · HW dB"
        val hwMute = volume.hardwareMuted?.let { "VERIFIED · HW mute " + if (it) "ON" else "OFF" }
            ?: "UNAVAILABLE · HW mute"
        Text("$hardware · $hwMute", style = MaterialTheme.typography.labelMedium, color = SonoraTokens.Accent)
        if (!volume.hardwareVerified && (volume.hardwareMuted == true || (volume.hardwareDb ?: 0.0) < 0.0)) {
            Text("DAC masih meredam suara. Pengaturan software berlaku di atas redaman DAC.",
                style = MaterialTheme.typography.bodySmall, color = warning)
        }
    }
    DirectUsbVolumeSlider(status, Modifier.fillMaxWidth())
    Text(if (active && volume.loud) "Volume tinggi · di atas −12 dB" else "Mute · −60 hingga 0 dB · Hati-hati di atas −12 dB",
        style = MaterialTheme.typography.labelSmall, color = if (active && volume.loud) MaterialTheme.colorScheme.error else warning)
    if (active) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                if (DirectUsbRuntime.status.value.sessionId == status.sessionId) DirectUsbRuntime.toggleMute()
            }) {
                Text(if (volume.muted) "Unmute" else "Mute")
            }
            if (status.hardwareAvailable && (!volume.hardwareRequested || volume.hardwareVerified)) {
                TextButton(onClick = { DirectUsbRuntime.refreshVolume() }) { Text("Refresh HW") }
            }
        }
    }
}

/** Replacing a session cancels unfinished slider gestures so a replug starts at safe gain. */
@Composable
internal fun DirectUsbVolumeSlider(status: DirectUsbStatus, modifier: Modifier) = key(status.sessionId, status.active, status.enabled) {
    val volume = status.volume
    val max = UsbVolumeState.MAX_STEP
    val interaction = remember { MutableInteractionSource() }
    // Only the preview belongs to the gesture. One release submits one command, even on a long drag.
    var preview by remember(volume.step, volume.muted) { mutableStateOf<Int?>(null) }
    LaunchedEffect(interaction, volume.step, volume.muted) {
        interaction.interactions.collect { if (it is DragInteraction.Cancel) preview = null }
    }
    val step = preview ?: if (volume.muted) 0 else volume.step
    val db = UsbVolumeState.dbForStep(step)
    val loud = if (preview == null) volume.loud else step > 0 && db > -12
    val color = if (loud) MaterialTheme.colorScheme.error else SonoraTokens.Accent
    Slider(value = step.toFloat(), valueRange = 0f..max.toFloat(), steps = max - 1, interactionSource = interaction,
        enabled = status.enabled && status.active && !status.switching,
        colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color),
        modifier = modifier.semantics {
            contentDescription = "Direct USB Volume"
            stateDescription = if (step == 0) "Mute" else "$db dB"
        },
        onValueChange = { preview = it.roundToInt().coerceIn(0, max) },
        onValueChangeFinished = {
            val live = DirectUsbRuntime.status.value
            val target = preview
            preview = null
            if (target != null && live.enabled && live.active && !live.switching && live.sessionId == status.sessionId) {
                DirectUsbRuntime.setVolume(target)
            }
        })
}
