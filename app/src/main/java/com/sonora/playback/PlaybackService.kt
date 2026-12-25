@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.sonora.playback

import android.app.PendingIntent
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.*
import android.media.*
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.session.*
import android.os.Bundle
import android.os.PowerManager
import android.view.KeyEvent
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.sonora.data.LibraryDatabase
import com.sonora.ui.lockscreen.VinylArtworkRenderer
import com.sonora.ui.ArtworkLoader
import java.io.ByteArrayOutputStream
import androidx.core.net.toUri
import androidx.media3.session.MediaSessionService
import androidx.media3.common.Player
import com.sonora.MainActivity
import com.sonora.core.audio.usb.DIRECT_USB_BACKEND
import com.sonora.core.audio.usb.DirectUsbRuntime
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import androidx.room.withTransaction

class PlaybackService: MediaSessionService() {
 private companion object {
  const val PLAYBACK_CHANNEL_ID = "sonora_playback"
  // Serialize the renderer's shared Paint even when rapid skips cancel a render.
  val artworkDispatcher = Dispatchers.Default.limitedParallelism(1)
 }
 private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
 private var session: MediaSession?=null
 private lateinit var coordinator: EngineCoordinator
 private lateinit var usbRoutes: Job
 private var facade: SonoraSessionPlayer?=null
 private lateinit var audio: AudioManager
 private val favoriteCommand=SessionCommand("com.sonora.FAVORITE",Bundle.EMPTY)
 private val repeatCommand=SessionCommand("com.sonora.REPEAT",Bundle.EMPTY)
 private val wake by lazy { getSystemService(PowerManager::class.java)
  .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"sonora:AudioEngineWakeLock").apply {setReferenceCounted(false)} }
 private val dao by lazy { LibraryDatabase.get(applicationContext).library() }
 private var favorites=emptySet<String>()
  private val notificationArt = object:android.util.LruCache<String,ByteArray>(1024*1024) {
   override fun sizeOf(key:String,value:ByteArray)=value.size
  }
  private val vinylArt = object:android.util.LruCache<String,ByteArray>(512*1024) {
   override fun sizeOf(key:String,value:ByteArray)=value.size
  }
  private var artworkJob:Job?=null
 private fun buttons(player:Player):List<CommandButton> {
  val liked=player.currentMediaItem?.mediaId in favorites
  val repeat=when(player.repeatMode) {
   Player.REPEAT_MODE_ALL -> CommandButton.ICON_REPEAT_ALL
   Player.REPEAT_MODE_ONE -> CommandButton.ICON_REPEAT_ONE
   else -> CommandButton.ICON_REPEAT_OFF
  }
  return listOf(CommandButton.Builder(if(liked) CommandButton.ICON_STAR_FILLED else CommandButton.ICON_STAR_UNFILLED)
   .setDisplayName(if(liked) "Remove favorite" else "Favorite").setSessionCommand(favoriteCommand).build(),
   CommandButton.Builder(repeat).setDisplayName("Repeat").setSessionCommand(repeatCommand).build())
 }
 private fun updateButtons() {
  session?.let { val actions=buttons(it.player);it.setCustomLayout(actions);it.setMediaButtonPreferences(actions) }
 }
 private val commands=object:MediaSession.Callback {
  override fun onConnect(session:MediaSession,controller:MediaSession.ControllerInfo):MediaSession.ConnectionResult {
   // Vendor DAP controllers may not be marked trusted by Android.
   // Permit transport controls; custom library commands remain trusted-only.
   val allowed=MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(favoriteCommand).add(repeatCommand).build()
   // The service is exported, so any app can connect. Untrusted controllers
   // (headsets, car units, other apps) get transport + read commands only -
   // never queue replacement or opening arbitrary URIs through SONORA.
   val playerCommands=if(controller.isTrusted || controller.packageName==packageName)
    MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
   else Player.Commands.Builder()
    .add(Player.COMMAND_PLAY_PAUSE)
    .add(Player.COMMAND_PREPARE)
    .add(Player.COMMAND_STOP)
    .add(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
    .add(Player.COMMAND_SEEK_TO_NEXT)
    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
    .add(Player.COMMAND_SEEK_TO_MEDIA_ITEM)
    .add(Player.COMMAND_GET_CURRENT_MEDIA_ITEM)
    .add(Player.COMMAND_GET_TIMELINE)
    .add(Player.COMMAND_GET_METADATA)
    .add(Player.COMMAND_RELEASE)
    .build()
   return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
    .setAvailableSessionCommands(allowed)
    .setAvailablePlayerCommands(playerCommands)
    .build()
  }
  override fun onCustomCommand(session:MediaSession,controller:MediaSession.ControllerInfo,customCommand:SessionCommand,args:Bundle):ListenableFuture<SessionResult> {
   if(!controller.isTrusted && controller.packageName!=packageName)
    return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
   val player=session.player
   when(customCommand) {
    repeatCommand -> player.repeatMode=nextRepeat(player.repeatMode)
    favoriteCommand -> player.currentMediaItem?.mediaId?.let { id ->
     val result=com.google.common.util.concurrent.SettableFuture.create<SessionResult>()
     scope.launch {try {dao.toggleFavorite(id);result.set(SessionResult(SessionResult.RESULT_SUCCESS))}
      catch(e:kotlinx.coroutines.CancellationException){result.set(SessionResult(SessionError.ERROR_UNKNOWN));throw e}
      catch(e:Exception){result.setException(e)}}
     return result
    }
    else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
   }
   return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
  }
 }
 private val plays=com.sonora.data.history.MeaningfulPlayAccumulator()
 private val historyWrites= kotlinx.coroutines.channels.Channel<Triple<com.sonora.data.Track?,Long,Long>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
 private var historyJob: Job?=null
 private var focusHeld=false
 private lateinit var focus: AudioFocusRequest
 private fun abandonFocus() {
  if (!focusHeld) return
  focusHeld=false
  audio.abandonAudioFocusRequest(focus)
 }
 private val focusListener=AudioManager.OnAudioFocusChangeListener {change ->
  if (!focusHeld) return@OnAudioFocusChangeListener
  when(change) {
   AudioManager.AUDIOFOCUS_GAIN -> coordinator.setFocusSuppressed(false)
   AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> coordinator.setFocusSuppressed(true)
   AudioManager.AUDIOFOCUS_LOSS -> {focusHeld=false;session?.player?.pause()}
  }
 }
 private val noisy=object: BroadcastReceiver() {override fun onReceive(context: Context,intent: Intent) {
  // The USB claim can generate NOISY while the DAC remains physically attached.
  // Physical loss is observed separately via the USB target and transport.
  if(intent.action!=AudioManager.ACTION_AUDIO_BECOMING_NOISY || !PlaybackRuntime.pauseOnNoisy.value) return
  if(suppressUsbCallbacks() && (DirectUsbRuntime.status.value.busy ||
     coordinator.diagnostics.value.openBackend()==DIRECT_USB_BACKEND)) return
  session?.player?.pause()
 }}
 // Optional lockscreen player: show it over the keyguard when the screen
 // wakes while the device is locked. Needs the "display over other apps"
 // permission, otherwise Android blocks the background activity start.
 private val screenOn=object: BroadcastReceiver() {override fun onReceive(context: Context,intent: Intent) {
  if(intent.action!=Intent.ACTION_SCREEN_ON) return
  if(!com.sonora.ui.lockscreen.LockscreenSettings.wakeEnabled(this@PlaybackService)) return
  if(getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked!=true) return
  if(session?.player?.currentMediaItem==null) return
  try {
   startActivity(Intent(this@PlaybackService,com.sonora.ui.lockscreen.LockscreenActivity::class.java)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
  } catch(e: Exception) {
   android.util.Log.w("SonoraService","Lockscreen launch blocked",e)
  }
 }}
 private val routes=object: AudioDeviceCallback() {
  override fun onAudioDevicesAdded(devices: Array<out AudioDeviceInfo>) = update(devices)
  override fun onAudioDevicesRemoved(devices: Array<out AudioDeviceInfo>) = update(devices)
  private fun update(devices: Array<out AudioDeviceInfo>) {
   if (devices.any { it.isSink }) updateOutputs()
  }
 }
 private fun suppressUsbCallbacks() = coordinator.activeEngineType.value == ActiveEngineType.NATIVE_FLAC &&
   DirectUsbRuntime.suppressUsbRouteChanges

 private fun updateOutputs() {
  // A delayed removal callback may describe an endpoint that has already reconnected.
  coordinator.outputsChanged(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).associate { it.id to it.type },
   suppressUsbChanges=suppressUsbCallbacks())
 }
 override fun onCreate() {
  super.onCreate();audio=getSystemService(AudioManager::class.java)
   if (android.os.Build.VERSION.SDK_INT >= 26) {
    val manager = getSystemService(NotificationManager::class.java)
    val channel = NotificationChannel(PLAYBACK_CHANNEL_ID, getString(com.sonora.R.string.playback_notification_channel), NotificationManager.IMPORTANCE_LOW).apply {
     setShowBadge(false)
     lockscreenVisibility = Notification.VISIBILITY_PUBLIC
    }
    manager.createNotificationChannel(channel)
   }
  coordinator=EngineCoordinator(applicationContext,scope, backend=PlaybackRuntime.backendController,
   preferences=BackendPreferences(applicationContext))
  PlaybackRuntime.coordinator=coordinator
  scope.launch {
   // NOISY during driver handover is synthetic. On physical unplug honor the
   // user's disconnect preference before the Android fallback can resume.
   DirectUsbRuntime.physicalDetach.collect {
    if (PlaybackRuntime.pauseOnNoisy.value && coordinator.activeEngineType.value==ActiveEngineType.NATIVE_FLAC) {
     session?.player?.pause() ?: coordinator.pause()
    }
   }
  }
  usbRoutes=coordinator.watchDirectUsb(DirectUsbRuntime.targets(PlaybackRuntime.retainUsb(this))) {
   DirectUsbRuntime.status.value.busy
  }
  focus=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
   .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
   .setWillPauseWhenDucked(true).setAcceptsDelayedFocusGain(false).setOnAudioFocusChangeListener(focusListener).build()
  historyJob=scope.launch(Dispatchers.IO) {
   val db=com.sonora.data.LibraryDatabase.get(this@PlaybackService)
   for((snap,count,ms) in historyWrites) {
     val id = snap?.id ?: continue
    val now=System.currentTimeMillis()
    if(count>0) plays.begin(id,now,snap.durationMs)
    plays.add(id,ms,now,snap.durationMs)?.let {(event,delta) ->
     db.withTransaction {db.history().put(event.copy(title = snap?.title.orEmpty(), artist = snap?.artist.orEmpty(), album = snap?.album.orEmpty(), artworkUri = snap?.artworkUri))
      // Streamed tracks (YouTube Music, addons, Drive) are not in the local
      // library; registering the snapshot once they have genuinely played
      // lets Recents and Replay count them like local songs.
      if (snap != null && snap.folder == "Streamed") {
       val existing = db.library().trackById(id)
       if (existing == null) db.library().put(listOf(com.sonora.data.TrackEntity.from(snap)))
       else if (!existing.isDownloaded && snap.videoUri != null && existing.uri == snap.uri) {
        db.library().put(listOf(existing.copy(uri = com.sonora.data.TrackEntity.from(snap).uri)))
       }
      };db.library().record(id,if(event.listenedDurationMs==delta) 1 else 0,delta,now)}
    }
   }
  }
  val player=SonoraSessionPlayer(coordinator,scope,requestFocus={
   focusHeld || (audio.requestAudioFocus(focus)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED).also {focusHeld=it}
  },abandonFocus=::abandonFocus,recordListening={id,plays,listened -> historyWrites.trySend(Triple(id,plays,listened));Unit})
  facade=player
  PlaybackRuntime.session.value=player
   setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this)
    .setChannelId(PLAYBACK_CHANNEL_ID)
    .setChannelName(com.sonora.R.string.playback_notification_channel)
    .build().apply { setSmallIcon(com.sonora.R.drawable.sonora_mark) })
   val activity=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java)
    .setAction(MainActivity.ACTION_OPEN_NOW_PLAYING)
    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
  session=MediaSession.Builder(this,player).setSessionActivity(activity).setCallback(commands)
   .setMediaButtonPreferences(buttons(player)).build()
  scope.launch {dao.observeFavorites().collect {favorites=it.toSet();updateButtons()}}
  scope.launch {
   coordinator.needsWake.collectLatest { active ->
    if (active) {
     try {
      while (isActive) {
       wake.acquire(30 * 60_000L)
       delay(25 * 60_000L)
      }
     } finally { if (wake.isHeld) wake.release() }
    }
   }
  }
  player.addListener(object:Player.Listener {
   override fun onRepeatModeChanged(repeatMode:Int)=updateButtons()
   override fun onMediaItemTransition(mediaItem:androidx.media3.common.MediaItem?,reason:Int) {
    updateButtons()
    artworkJob?.cancel()
    val id=mediaItem?.mediaId ?: return
    artworkJob=scope.launch {
     val bytes=try { withContext(Dispatchers.IO) {
      val t=dao.trackById(id)?.track() ?: mediaItem.localConfiguration?.let { cfg ->
       // Streamed tracks are not in the local database; their MediaItem
       // metadata carries the same fields (including the artwork URI).
       val meta=mediaItem.mediaMetadata
       com.sonora.data.Track(id, cfg.uri.toString(), meta.title?.toString().orEmpty(), meta.artist?.toString().orEmpty(),
         meta.albumTitle?.toString().orEmpty(), 0, cfg.mimeType, meta.artworkUri?.toString())
      } ?: return@withContext null
      // Drive links carry no metadata in the queue entry: register them in the
      // library as soon as they play (so Albums/Library show them) and enrich
      // title/artist/album/duration/cover from the stream when it has any.
      val enriched = if (t.uri.startsWith("drive://")) {
       val driveId = t.uri.removePrefix("drive://")
       val seen = getSharedPreferences("drive_metadata", MODE_PRIVATE)
       val base = if (t.folder.isBlank()) t.copy(folder = "Google Drive") else t
       if (driveId.isBlank() || seen.getBoolean(driveId, false)) base
       else {
        val meta = runCatching { com.sonora.playback.DriveStream.metadata(applicationContext, driveId) }.getOrNull()
        val row = base.copy(
         title = meta?.title?.takeIf { it.isNotBlank() } ?: base.title,
         artist = meta?.artist?.takeIf { it.isNotBlank() } ?: base.artist,
         album = meta?.album?.takeIf { it.isNotBlank() } ?: base.album,
         durationMs = meta?.durationMs?.takeIf { it > 0 } ?: base.durationMs,
         artworkUri = meta?.artwork?.toString() ?: base.artworkUri,
        )
        runCatching { dao.put(listOf(com.sonora.data.TrackEntity.from(row))) }
        if (meta != null) seen.edit().putBoolean(driveId, true).apply()
        row
       }
      } else t
      ensureActive()
      if (enriched.pictureOffset == null && enriched.artworkUri.isNullOrBlank()) return@withContext null
      val key="${enriched.uri}:${enriched.modified}:${enriched.pictureOffset}:${enriched.pictureLength}:${enriched.artworkUri}"
      val vinylEnabled = getSharedPreferences("sonora_playback_settings", MODE_PRIVATE).getBoolean("vinylLockscreen", true)
      val artKey = if (vinylEnabled) "vinyl:${enriched.id}:$key" else key
      val cache = if (vinylEnabled) vinylArt else notificationArt
      cache.get(artKey)?.let { return@withContext it }
      val image=ArtworkLoader.load(contentResolver,applicationContext,enriched,key,512) ?: return@withContext null
      withContext(artworkDispatcher) {
       val output = if (vinylEnabled) VinylArtworkRenderer.render(image) else image
       try {
        ensureActive()
        val out = ByteArrayOutputStream(64 * 1024)
        val ok = output.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out)
        ensureActive()
        if (ok && out.size() in 1..(384 * 1024)) out.toByteArray().also { cache.put(artKey, it) } else null
       } finally {
        // Only the new rendering is ours; the input bitmap can be on screen.
        if (output !== image) output.recycle()
       }
      }
     }
     } catch (cancelled:CancellationException) { throw cancelled } catch (_:Exception) { null }
     if (bytes != null && player.currentMediaItem?.mediaId == id && !bytes.contentEquals(player.mediaMetadata.artworkData)) {
      player.updateArtwork(id, bytes)
     }
    }
   }
  })
  setListener(object: MediaSessionService.Listener {
   override fun onForegroundServiceStartNotAllowedException() {
    android.util.Log.w("SonoraService","Foreground playback was denied; stopping playback")
    session?.player?.stop()
   }
  })
  ContextCompat.registerReceiver(this,noisy,IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),ContextCompat.RECEIVER_NOT_EXPORTED)
  ContextCompat.registerReceiver(this,screenOn,IntentFilter(Intent.ACTION_SCREEN_ON),ContextCompat.RECEIVER_NOT_EXPORTED)
  updateOutputs()
  audio.registerAudioDeviceCallback(routes,Handler(Looper.getMainLooper()))
 }
  override fun onStartCommand(intent: Intent?,flags: Int,startId: Int): Int {
   val result=super.onStartCommand(intent,flags,startId)
   intent?.let {
    if(it.action==MediaButtonReceiver.ACTION_MEDIA_BUTTON) {
     session?.player?.let { p ->
      when(it.getIntExtra(MediaButtonReceiver.EXTRA_KEY_CODE,0)) {
       KeyEvent.KEYCODE_MEDIA_PLAY -> p.play()
       KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> if(p.playWhenReady) p.pause() else p.play()
       KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> p.pause()
       KeyEvent.KEYCODE_MEDIA_NEXT -> p.seekToNextMediaItem()
       KeyEvent.KEYCODE_MEDIA_PREVIOUS -> p.seekToPreviousMediaItem()
       KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if(p.currentPosition>0) p.seekTo(p.currentPosition+10_000L)
       KeyEvent.KEYCODE_MEDIA_REWIND -> if(p.currentPosition>0) p.seekTo((p.currentPosition-10_000L).coerceAtLeast(0L))
      }
     }
    }
    if(com.sonora.BuildConfig.DEBUG && it.action=="SONORA_LAB") {
     scope.launch {
      try {
      val p=session!!.player
      when(it.getStringExtra("labCommand")) {
       "SCAN" -> com.sonora.data.FlacLibraryScanner(this@PlaybackService).scan(false,forceFull=true) { message ->
        android.util.Log.i("SonoraLabScan",message)
       }
       "OPEN_URI" -> {
        val uri=requireNotNull(it.getStringExtra("trackUri")).toUri()
        require(uri.scheme=="content") {"Only library content URIs are accepted"}
        facade?.setForceMedia3(it.getBooleanExtra("forceMedia3",false))
        val item=androidx.media3.common.MediaItem.Builder().setMediaId("qa:$uri").setUri(uri)
         .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(it.getStringExtra("title") ?: "QA library track")
          .setArtworkUri(it.getStringExtra("artworkUri")?.toUri()).build()).build()
        p.setMediaItem(item);p.prepare();p.play()
       }
       "OPEN" -> {
        val names=it.getStringExtra("fixtures").orEmpty().split(',')
        require(names.all {it.matches(Regex("test-[a-zA-Z0-9.-]+"))})
        val media=names.map {name -> androidx.media3.common.MediaItem.Builder().setMediaId("fixture:$name").setUri(android.net.Uri.fromFile(java.io.File(filesDir,name))).setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(name).setArtist("SONORA test fixture").setAlbumTitle("Engine validation").setArtworkUri(it.getStringExtra("artworkUri")?.toUri()).build()).build()}
        facade?.setForceMedia3(it.getBooleanExtra("forceMedia3",false))
        p.setMediaItems(media);p.prepare();p.play()
       }
       "PAUSE" -> p.pause()
       "RESUME" -> p.play()
       "SEEK" -> p.seekTo(it.getLongExtra("positionMs",0))
       "NEXT" -> p.seekToNextMediaItem()
       "BACKEND" -> coordinator.switchBackend(if(it.getBooleanExtra("direct",false)) com.sonora.core.audio.OutputBackend.DirectPcm else com.sonora.core.audio.OutputBackend.AAudio)
       "PERFORMANCE" -> coordinator.selectLowLatency(it.getBooleanExtra("lowLatency",false))
       "FALLBACK" -> PlaybackRuntime.selectFallback(it.getBooleanExtra("enabled",true))
       "NOISY" -> {noisy.onReceive(this@PlaybackService,Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY));delay(50)}
       "FOCUS_TRANSIENT" -> scope.launch(Dispatchers.Main.immediate) {focusListener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);delay(250);focusListener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)}
       "STOP" -> p.stop()
       "REPEAT" -> p.repeatMode=nextRepeat(p.repeatMode)
       "SHUFFLE" -> p.shuffleModeEnabled=!p.shuffleModeEnabled
       "STATUS" -> android.util.Log.i("SonoraLab","cover=${p.mediaMetadata.artworkData?.size} shuffle=${p.shuffleModeEnabled} repeat=${p.repeatMode}")
      }
      delay(400)
      android.util.Log.i("SonoraLab","state=${coordinator.state.value} progress=${coordinator.progress.value} signal=${coordinator.diagnostics.value}")
     } catch(cancelled: CancellationException) {throw cancelled} catch(error: Exception) {
      android.util.Log.w("SonoraLab","Diagnostic command failed",error)
     }
    }
   }
   }
   return result
  }
 override fun onGetSession(controllerInfo: MediaSession.ControllerInfo)=session
 override fun onTaskRemoved(rootIntent: Intent?) {
  // Swiping the app from Recents intentionally keeps an actively playing
  // session alive (standard music-app behaviour); a paused/idle service
  // stops itself instead of lingering as a zombie foreground service.
  if (session?.player?.isPlaying != true) stopSelf()
 }
 override fun onDestroy() {
  usbRoutes.cancel()
  unregisterReceiver(noisy);unregisterReceiver(screenOn);audio.unregisterAudioDeviceCallback(routes)
  abandonFocus()
  coordinator.pause()
  PlaybackRuntime.session.compareAndSet(facade, null)
  session?.release();session=null
  if(wake.isHeld) wake.release()
  // Never block the main looper while a handoff needs it to close a Media3 renderer.
  val serviceJob=scope.coroutineContext[Job]!!
  val writer=historyJob
  // Close the channel first and let the writer drain it: cancelling the scope
  // immediately would drop the last queued listening-history events.
  historyWrites.close()
  if(PlaybackRuntime.coordinator===coordinator) PlaybackRuntime.coordinator=null
  CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate).launch {
   try {
    writer?.join()
    serviceJob.cancel();serviceJob.join()
    coordinator.release()
   } finally {PlaybackRuntime.releaseUsb();cancel()}
  }
  super.onDestroy()
 }
}
