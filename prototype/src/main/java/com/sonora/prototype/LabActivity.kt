package com.sonora.prototype

import com.sonora.core.audio.*
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

class LabActivity : ComponentActivity() {
 private fun play(uri: Uri, shared: Boolean, direct: Boolean=false, forceDirect: Boolean=false) {
  startForegroundService(Intent(this, NativePlaybackService::class.java).setData(uri).putExtra("shared", shared).putExtra("direct",direct).putExtra("forceDirect",forceDirect))
 }
 override fun onNewIntent(next: Intent) {
  super.onNewIntent(next)
  if(!BuildConfig.DEBUG) return
  val command=next.getStringExtra("command")
  if(command in listOf("PAUSE","RESUME","SEEK","STOP","STATUS")) {
   startService(Intent(this,NativePlaybackService::class.java).setAction(command).putExtra("frame",next.getLongExtra("frame",0)))
  } else next.getStringExtra("fixture")?.takeIf { it.matches(Regex("[a-zA-Z0-9_.-]+")) }?.let {
   play(Uri.fromFile(java.io.File(filesDir,it)),next.getBooleanExtra("shared",false),next.getBooleanExtra("direct",false),next.getBooleanExtra("forceDirect",false))
  }
 }
 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  if(BuildConfig.DEBUG) intent.getStringExtra("command")?.takeIf { it in listOf("PAUSE","RESUME","SEEK","STOP","STATUS") }?.let { command ->
   startService(Intent(this,NativePlaybackService::class.java).setAction(command).putExtra("frame",intent.getLongExtra("frame",0)))
   finish();return
  }
  // Debug-only private fixture runner; path restricted to prototype files directory.
  if (BuildConfig.DEBUG) intent.getStringExtra("fixture")?.let { name ->
   if (name.matches(Regex("[a-zA-Z0-9_.-]+"))) play(Uri.fromFile(java.io.File(filesDir, name)), intent.getBooleanExtra("shared",false),intent.getBooleanExtra("direct",false),intent.getBooleanExtra("forceDirect",false))
  }
  setContent {
   var direct by remember { mutableStateOf(intent.getBooleanExtra("direct",false)) }
   var forceDirect by remember { mutableStateOf(false) }
   var shared by remember { mutableStateOf(false) }
   var report by remember { mutableStateOf("Idle") }
   val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { play(it,shared,direct,forceDirect) } }
   LaunchedEffect(Unit) { while(true) { report=withContext(Dispatchers.IO) { NativePlaybackService.report };delay(1000) } }
   val audio=getSystemService(AudioManager::class.java)
   MaterialTheme {
    Surface(Modifier.fillMaxSize()) {
     Column(Modifier.safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState())) {
      Text("SONORA Native Lab",style=MaterialTheme.typography.headlineSmall)
      Text("Prototype diagnostics ? no bit-perfect claim")
      Row { Checkbox(direct,{direct=it});Text(if(direct) "Direct PCM (AudioTrack)" else "AAudio (Oboe)") }
      Row { Checkbox(forceDirect,{forceDirect=it});Text("Force unsupported Direct PCM (diagnostic)") }
      Row { Checkbox(shared,{shared=it});Text("Force Shared (test only)") }
      Button({picker.launch(arrayOf("audio/flac","audio/x-flac","application/octet-stream"))}) {Text("Open FLAC")}
      Button({startService(Intent(this@LabActivity,NativePlaybackService::class.java).setAction("STOP"))}) {Text("Stop and release")}
      Text(report)
      Text("Primary output rate hint: ${audio.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE) ?: "unknown"}")
      Text("DEVICES (empty capabilities = unspecified)")
      // Re-evaluated with diagnostic refresh to reflect routing changes.
      audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).forEach { device ->
       Text("id=${device.id} type=${device.type} ${device.productName} rates=${device.sampleRates.toList()} encodings=${device.encodings.toList()} channels=${device.channelCounts.toList()}")
      }
     }
    }
   }
  }
 }
}
