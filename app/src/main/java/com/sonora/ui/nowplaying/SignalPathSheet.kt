package com.sonora.ui.nowplaying

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sonora.core.audio.*
import com.sonora.ui.SignalPathCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun SignalPathSheet(signal: AudioSignalPathDiagnostics,backend: OutputBackend,onBackend: (OutputBackend)->Unit,onDismiss: ()->Unit) {
 ModalBottomSheet(onDismissRequest=onDismiss,containerColor=MaterialTheme.colorScheme.background) {
  Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
   SignalPathCard(signal,backend,onBackend)
   Spacer(Modifier.height(32.dp))
  }
 }
}
