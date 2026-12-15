package com.sonora.prototype

import android.app.*
import android.content.*
import android.media.*
import android.os.*
import android.util.Log
import com.sonora.core.audio.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class NativePlaybackService: Service() {
 companion object { @Volatile var report="Idle" }
 private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
 private val openings = Mutex()
 private var engine: SonoraPlaybackEngine?=null
 private lateinit var audio: AudioManager
 private var focus: AudioFocusRequest?=null
 private val noisy=object: BroadcastReceiver() {override fun onReceive(c: Context?,i: Intent?) {engine?.pause()}}
 override fun onCreate() {
  super.onCreate();audio=getSystemService(AudioManager::class.java)
  getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("native","Native audio prototype",NotificationManager.IMPORTANCE_LOW))
  if(Build.VERSION.SDK_INT>=33) registerReceiver(noisy,IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),RECEIVER_NOT_EXPORTED) else registerReceiver(noisy,IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
  scope.launch {while(isActive) {engine?.let {report="State: ${it.playbackState.value}\n${it.progress.value}\n${it.diagnostics.value.detail}";Log.i("SonoraNative",report)};delay(500)}}
 }
 override fun onStartCommand(intent: Intent?,flags: Int,startId: Int): Int {
  if(intent?.action=="STOP") {stopSelf();return START_NOT_STICKY}
  val command=intent?.action
  if(command in listOf("PAUSE","RESUME","SEEK","STATUS")) {
   scope.launch {val e=engine ?: return@launch
    when(command) {"PAUSE"->e.pause();"RESUME"->e.resume();"SEEK"->Log.i("SonoraNative","seek result=${e.seekToMs((intent?.getLongExtra("frame",0)?:0)*1000/(e.diagnostics.value.source?.sampleRate?:1))}")}
   };return START_NOT_STICKY
  }
  val stop=PendingIntent.getService(this,1,Intent(this,javaClass).setAction("STOP"),PendingIntent.FLAG_IMMUTABLE)
  startForeground(1,Notification.Builder(this,"native").setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("SONORA Native Lab").addAction(Notification.Action.Builder(null,"Stop",stop).build()).build())
  intent?.data?.let {uri -> scope.launch { openings.withLock {
   val previous = engine
   engine = null
   if (previous != null) withContext(NonCancellable + Dispatchers.IO) { previous.close() }
   ensureActive()
   engine=NativeFlacPlaybackEngine(this@NativePlaybackService,intent.getBooleanExtra("shared",false),intent.getBooleanExtra("forceDirect",false))
   focus?.let {audio.abandonAudioFocusRequest(it)}
   focus=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).setOnAudioFocusChangeListener {if(it<0) engine?.pause()}.build()
   if(audio.requestAudioFocus(focus!!)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
    val result=engine!!.open(uri,if(intent.getBooleanExtra("direct",false)) OutputBackend.DirectPcm else OutputBackend.AAudio)
    Log.i("SonoraNative","open=$result");if(result.isSuccess) engine?.play()
   }
  }}}
  return START_NOT_STICKY
 }
 override fun onDestroy() {
  scope.cancel()
  engine?.let { last -> CoroutineScope(Dispatchers.IO).launch { last.close() } }
  engine = null
  focus?.let { audio.abandonAudioFocusRequest(it) }
  unregisterReceiver(noisy)
  super.onDestroy()
 }
 override fun onBind(intent: Intent?)=null
}
