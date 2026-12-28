package com.sonora.ui.library

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.R
import com.sonora.data.DriveImport
import com.sonora.ui.theme.sonoraPressScale

@Composable internal fun DriveButton(show: () -> Unit) {
    val presses = remember { MutableInteractionSource() }
    IconButton(show, Modifier.size(48.dp).sonoraPressScale(presses), interactionSource = presses) {
        Image(painterResource(R.drawable.ic_google_drive), stringResource(R.string.drive_pick), Modifier.size(24.dp))
    }
}

@Composable internal fun DriveBadge(modifier: Modifier) {
    Box(modifier.size(24.dp).background(Color(0xBC111217), CircleShape)
        .border(1.dp, Color.White.copy(.20f), CircleShape), contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.ic_google_drive), stringResource(R.string.drive_origin), Modifier.size(14.dp))
    }
}

@Composable internal fun DrivePicker(importer: DriveImport, picked: () -> Unit) {
    var error by remember { mutableStateOf(false) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isNotEmpty()) { importer.begin(it); picked() }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) { importer.begin(listOf(uri), true); picked() }
    }
    val status by importer.progress.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth().padding(horizontal=24.dp,vertical=12.dp), verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.drive_pick), style=MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.drive_pick_help), style=MaterialTheme.typography.bodySmall)
        Button({
            try { files.launch(arrayOf("audio/*", "application/ogg", "application/octet-stream", "image/jpeg", "image/png")) }
            catch (_: ActivityNotFoundException) { error = true }
        }, Modifier.fillMaxWidth(), enabled = status?.running != true) { Text(stringResource(R.string.drive_choose)) }
        OutlinedButton({
            try { folder.launch(null) } catch (_: ActivityNotFoundException) { error = true }
        }, Modifier.fillMaxWidth(), enabled = status?.running != true) { Text(stringResource(R.string.drive_folder)) }
        if (error) Text(stringResource(R.string.drive_failure))
    }
}

@Composable internal fun DriveStatus(importer: DriveImport) {
    val status by importer.progress.collectAsStateWithLifecycle()
    val current = status ?: return
    val message = when {
        current.cancelled -> stringResource(R.string.drive_stop)
        current.running && current.total == 0 -> stringResource(R.string.radio_loading)
        current.running -> stringResource(R.string.drive_progress, current.index, current.total)
        current.added + current.duplicates == 0 -> stringResource(R.string.drive_failure)
        else -> stringResource(R.string.drive_summary, current.added, current.duplicates, current.failed)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp), verticalAlignment=Alignment.CenterVertically) {
        Text(message, Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
        if (current.running) TextButton(importer::cancel) { Text(stringResource(R.string.drive_cancel)) }
        else TextButton(importer::dismiss) { Text(stringResource(android.R.string.ok)) }
    }
}
