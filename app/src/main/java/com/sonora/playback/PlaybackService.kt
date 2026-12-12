package com.sonora.playback

import android.app.PendingIntent
import android.content.*
import android.media.*
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.sonora.MainActivity
import kotlinx.coroutines.*
import androidx.room.withTransaction

class PlaybackService: MediaSessionService() {
 private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
 private var session: MediaSession?=null
 private lateinit var coordinator: EngineCoordinator
 private lateinit var audio: AudioManager
 private val plays=com.sonora.data.history.MeaningfulPlayAccumulator()
 private val historyWrites= kotlinx.coroutines.channels.Channel<Triple<String,Long,Long>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
 private var focusHeld=false
 private var resumeAfterFocus=false
 private val focus=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
  .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
  .setOnAudioFocusChangeListener {change ->
   when(change) {
    AudioManager.AUDIOFOCUS_GAIN -> {focusHeld=true;if(resumeAfterFocus) session?.player?.play();resumeAfterFocus=false}
    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {resumeAfterFocus=session?.player?.playWhenReady==true;session?.player?.pause();focusHeld=false}
    AudioManager.AUDIOFOCUS_LOSS -> {resumeAfterFocus=false;session?.player?.pause();focusHeld=false}
   }
  }.build()
 private val noisy=object: BroadcastReceiver() {override fun onReceive(context: Context,intent: Intent) {if(intent.action==AudioManager.ACTION_AUDIO_BECOMING_NOISY) {resumeAfterFocus=false;session?.player?.pause()}}}
 private val routes=object: AudioDeviceCallback() {
  override fun onAudioDevicesAdded(devices: Array<out AudioDeviceInfo>) {coordinator.refreshRoute()}
  override fun onAudioDevicesRemoved(devices: Array<out AudioDeviceInfo>) {coordinator.refreshRoute()}
 }
 override fun onCreate() {
  super.onCreate();audio=getSystemService(AudioManager::class.java)
  coordinator=EngineCoordinator(this,scope);PlaybackRuntime.coordinator=coordinator
  scope.launch(Dispatchers.IO) {
   val db=com.sonora.data.LibraryDatabase.get(this@PlaybackService)
   for((id,count,ms) in historyWrites) {
    val now=System.currentTimeMillis()
    if(count>0) plays.begin(id,now)
    plays.add(id,ms,now)?.let {(event,delta) ->
     db.withTransaction {db.history().put(event);db.library().record(id,if(event.listenedDurationMs==delta) 1 else 0,delta,now)}
    }
   }
  }
  val player=SonoraSessionPlayer(coordinator,scope,requestFocus={
   focusHeld || (audio.requestAudioFocus(focus)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED).also {focusHeld=it}
  },recordListening={id,plays,listened -> historyWrites.trySend(Triple(id,plays,listened));Unit})
  val activity=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
  session=MediaSession.Builder(this,player).setSessionActivity(activity).build()
  ContextCompat.registerReceiver(this,noisy,IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),ContextCompat.RECEIVER_EXPORTED)
  audio.registerAudioDeviceCallback(routes,Handler(Looper.getMainLooper()))
 }
 override fun onStartCommand(intent: Intent?,flags: Int,startId: Int): Int {
  val result=super.onStartCommand(intent,flags,startId)
  if(com.sonora.BuildConfig.DEBUG && intent?.action=="SONORA_LAB") {
   scope.launch {
    val p=session!!.player
    when(intent.getStringExtra("labCommand")) {
     "OPEN" -> {
      val names=intent.getStringExtra("fixtures").orEmpty().split(',')
      require(names.all {it.matches(Regex("test-[a-zA-Z0-9.-]+"))})
      val media=names.map {name -> androidx.media3.common.MediaItem.Builder().setMediaId("fixture:$name").setUri(android.net.Uri.fromFile(java.io.File(filesDir,name))).setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(name).setArtist("SONORA test fixture").setAlbumTitle("Engine validation").build()).build()}
      p.setMediaItems(media);p.prepare();p.play()
     }
     "PAUSE" -> p.pause()
     "RESUME" -> p.play()
     "SEEK" -> p.seekTo(intent.getLongExtra("positionMs",0))
     "NEXT" -> p.seekToNextMediaItem()
     "BACKEND" -> coordinator.switchBackend(if(intent.getBooleanExtra("direct",false)) com.sonora.core.audio.OutputBackend.DirectPcm else com.sonora.core.audio.OutputBackend.AAudio)
     "STOP" -> p.stop()
     "STATUS" -> Unit
    }
    delay(400)
    android.util.Log.i("SonoraLab","state=${coordinator.state.value} progress=${coordinator.progress.value} signal=${coordinator.diagnostics.value}")
   }
  }
  return result
 }
 override fun onGetSession(controllerInfo: MediaSession.ControllerInfo)=session
 override fun onDestroy() {
  unregisterReceiver(noisy);audio.unregisterAudioDeviceCallback(routes);audio.abandonAudioFocusRequest(focus)
  session?.run {player.release();release()};session=null
  // release() of the facade is asynchronous; close engines before cancelling its scope.
  scope.launch {coordinator.release();PlaybackRuntime.coordinator=null;scope.cancel()}
  super.onDestroy()
 }
}
