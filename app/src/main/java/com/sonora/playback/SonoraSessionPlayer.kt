@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.sonora.playback

import android.os.Looper
import androidx.media3.common.*
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.sonora.core.audio.EngineState
import com.sonora.core.audio.usb.DirectUsbRuntime
import com.sonora.core.audio.usb.UsbVolumeState
import com.sonora.data.Track
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Media3 session facade; this class never decodes or renders PCM. */
class SonoraSessionPlayer(private val coordinator: EngineCoordinator,private val scope: CoroutineScope,
 private val requestFocus: ()->Boolean, private val recordListening: (Track?,Long,Long)->Unit = {_,_,_->},
 private val abandonFocus: ()->Unit = {}): SimpleBasePlayer(Looper.getMainLooper()) {
 private val controls=Mutex()
 private val queue=SessionQueue<MediaItem>(scope, { it.mediaMetadata.extras?.getString("queueEntry") }, ::shuffleOrder)
 internal val queueState=queue.state
 internal val shuffleEnabled=queue.shuffleEnabled
 private val items get()=queueState.value.items
 private var index: Int
  get()=queueState.value.index
  set(value) { queue.select(value) }
 private var ready=false
 private val usbDevice = DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE)
  .setMaxVolume(UsbVolumeState.MAX_STEP).build()
 private fun ownsVolume() = ready && DirectUsbRuntime.status.value.ownsVolume()
 internal val buttons = PhysicalMediaButtons(scope, ::ownsVolume) { action ->
  when (action) {
   ButtonAction.PLAY -> play()
   ButtonAction.PAUSE -> pause()
   ButtonAction.TOGGLE -> if (playWhenReady) pause() else play()
   ButtonAction.STOP -> stop()
   ButtonAction.NEXT -> skipQueue(1)
   ButtonAction.PREVIOUS -> skipQueue(-1)
   ButtonAction.FORWARD, ButtonAction.REWIND -> if (isCommandAvailable(COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) {
    val offset = if (action == ButtonAction.FORWARD) 10_000L else -10_000L
    seekTo((currentPosition + offset).coerceIn(0L, duration.takeIf { it > 0 } ?: Long.MAX_VALUE))
   }
   ButtonAction.LOUDER -> DirectUsbRuntime.adjustVolume(1)
   ButtonAction.QUIETER -> DirectUsbRuntime.adjustVolume(-1)
   ButtonAction.TOGGLE_MUTE -> DirectUsbRuntime.toggleMute()
  }
 }
 private var prepared=false
 private var opening=false
 private var repeat=REPEAT_MODE_OFF
 private val shuffle get()=queueState.value.shuffleEnabled
 private var queuedIndex: Int?=null
 private var nextRevision=coordinator.outputRevision.value
 private var nextAttempted=false
 private var historyId: String?=null
 private var historyAt=android.os.SystemClock.elapsedRealtime()
 private var lastHistoryPosition=0L
 private var historyCounted=false
 private var historyAccumulated=0L
 private var historyTrack: Track?=null
 /** Title/artist/album snapshot of a queue item, carried into history writes. */
 private fun snapshotOf(item: MediaItem?, id: String?): Track? {
  if (item == null || id == null) return null
  val meta = item.mediaMetadata
  val cfg = item.localConfiguration
  return Track(id, cfg?.uri?.toString().orEmpty(), meta.title?.toString().orEmpty(),
   meta.artist?.toString().orEmpty(), meta.albumTitle?.toString().orEmpty(),
   coordinator.progress.value.durationMs, cfg?.mimeType, meta.artworkUri?.toString(), folder = "Streamed",
   videoUri = cfg?.uri?.toString()?.takeIf { item.isYtmMusicVideo() })
 }
 private var playVersion=0L
 private var sourceVersion=0L
 private var seekVersion=0L
 private val positionSupplier=SimpleBasePlayer.PositionSupplier {
  (coordinator.progress.value.positionMs-startMs()).coerceIn(0,duration().coerceAtLeast(0))
 }
 private var playlistItems: List<MediaItem>? = null
 private var playlistIndex = -1
 private var playlistDuration = -1L
 private var playlistSeekable = false
 private var playlistData = emptyList<MediaItemData>()
 /** Last visible state, so the 100 ms poll only invalidates on real changes. */
 private var stateSignature: Any? = null
 private var errorText: String? = null
 private var sessionError: PlaybackException? = null
 init {
  scope.launch {
   DirectUsbRuntime.status.map { if (it.ownsVolume()) it.volume else null }
    .distinctUntilChanged().collect { invalidateState() }
  }
  scope.launch { coordinator.outputRevision.drop(1).collect { controls.withLock {
   // Reopening a renderer discards its decoder's lookahead, not the session queue.
   if(nextRevision!=coordinator.outputRevision.value) {
    queuedIndex=null;nextAttempted=false
   }
  }}}
  scope.launch {coordinator.transitions.collect {event -> controls.withLock {
   val next=queuedIndex
   if(next!=null && items.getOrNull(next)?.localConfiguration?.uri==event.uri) {
    android.util.Log.i("SonoraSessionPlayer", "session-item-transition index=$next seamless=${event.seamless}")
    index=next;queuedIndex=null;nextAttempted=false;invalidateState()
   }
  }}}
  scope.launch { coordinator.activeEngineType.collectLatest { invalidateState() } }
  scope.launch { coordinator.playbackState.collectLatest { state ->
   // Recovery paths (native -> Media3 fallback) can resume the engine outside
   // a session request; mirror the real transport so the UI does not stay on
   // pause while audio is already playing.
   if (state == EngineState.Playing && !ready && coordinator.wantsPlayback && coordinator.error.value == null) ready = true
   invalidateState()
  } }
  scope.launch { coordinator.focusSuppressed.collectLatest { invalidateState() } }
  scope.launch { coordinator.usbPending.collectLatest { invalidateState() } }

  scope.launch { coordinator.error.collectLatest { error ->
   if (error != null) pauseSession()
   invalidateState()
  } }
  scope.launch {
  while(isActive) {
   if(!PlaybackRuntime.gaplessPreopen.value && queuedIndex!=null) {
    controls.withLock {
     discardCommittedNext()
    }
   }
   if(ready && !nextAttempted && !opening) controls.withLock { preopenNext() }
   val now=android.os.SystemClock.elapsedRealtime()
   val id=items.getOrNull(index)?.mediaId?.takeUnless { it.startsWith("fixture:") }
   val currentPosition=coordinator.progress.value.positionMs
   if(id!=historyId) {
    if(historyId!=null && historyAccumulated>0) recordListening(historyTrack,0,historyAccumulated)
    historyAccumulated=0;historyId=id;historyCounted=false;historyTrack=snapshotOf(items.getOrNull(index),id)
   } else if(ready && coordinator.state.value in listOf(EngineState.Playing,EngineState.Draining) && currentPosition>lastHistoryPosition) {
    if(!historyCounted && id!=null) {recordListening(historyTrack,1,0);historyCounted=true}
    historyAccumulated+=minOf((now-historyAt).coerceAtLeast(0),currentPosition-lastHistoryPosition)
    if(historyAccumulated>=1000) {id?.let {recordListening(historyTrack,0,historyAccumulated)};historyAccumulated=0}
   }
   historyAt=now;lastHistoryPosition=currentPosition
   if (atEnd()) controls.withLock { if (atEnd()) advance() }
   // getState() rebuilds the whole playlist; only do it when something that
   // it exposes actually changed (position is served lazily by the supplier).
   val signature=listOf(coordinator.state.value,coordinator.activeEngineType.value,items.size,index,
    ready,prepared,opening,queuedIndex,repeat,shuffle,playVersion)
   if(signature!=stateSignature) {stateSignature=signature;invalidateState()}
   delay(100)
  }
 }}
 private fun nextCandidate(): Int? = if(repeat==REPEAT_MODE_ONE) index else queueState.value.adjacent(1,repeat==REPEAT_MODE_ALL)
 private suspend fun preopenNext() {
  if (!PlaybackRuntime.gaplessPreopen.value || !prepared || !ready || nextAttempted || queuedIndex!=null || coordinator.focusSuppressed.value) return
  if (coordinator.state.value!=EngineState.Playing && coordinator.state.value!=EngineState.Draining) return
  nextAttempted=true
  nextRevision=coordinator.outputRevision.value
  // Short files can be fully decoded before the last two wall-clock seconds.
  val candidate=nextCandidate() ?: return
  val next=items.getOrNull(candidate) ?: return
  if ((next.mediaMetadata.extras?.getLong("startMs",0) ?: 0)!=0L || (items[index].mediaMetadata.extras?.getLong("endMs",-1) ?: -1)>=0) return
  val config=next.localConfiguration ?: return
  // YouTube Music streams are minted per open in the coordinator; there is
  // no URL to pre-open. The next track opens on demand at the boundary.
  if(config.uri.scheme=="ytm" || config.uri.scheme=="addon" || items[index].localConfiguration?.uri?.scheme=="ytm" || items[index].localConfiguration?.uri?.scheme=="addon") return
  val result=coordinator.setNextTrack(config.uri,config.mimeType)
  nextRevision=coordinator.outputRevision.value
  if(result.isSuccess) queuedIndex=candidate
  android.util.Log.i("SonoraSessionPlayer", "queue-next index=$candidate success=${result.isSuccess} reason=${result.exceptionOrNull()?.message}")
 }
 private fun atEnd(): Boolean {
  if (!ready || opening || !prepared || coordinator.focusSuppressed.value || coordinator.usbOutputPending || coordinator.error.value != null) return false
  val end=items.getOrNull(index)?.mediaMetadata?.extras?.getLong("endMs",-1) ?: -1
  return coordinator.state.value==EngineState.Stopped || end>0 && coordinator.progress.value.positionMs>=end
 }
 private fun startMs()=items.getOrNull(index)?.mediaMetadata?.extras?.getLong("startMs",0) ?: 0
 private fun duration(): Long {
  val end=items.getOrNull(index)?.mediaMetadata?.extras?.getLong("endMs",-1) ?: -1
  return if(end>0) (end-startMs()).coerceAtLeast(0) else coordinator.progress.value.durationMs
 }
 override fun getState(): State {
  val e=coordinator.state.value
  val playback=sessionPlaybackState(items.isNotEmpty(),prepared,opening,e,coordinator.error.value!=null)
  val canSeek=coordinator.progress.value.isSeekable || coordinator.activeEngineType.value==ActiveEngineType.NATIVE_FLAC
  val commandCodes=listOf(COMMAND_PLAY_PAUSE,COMMAND_PREPARE,COMMAND_STOP,COMMAND_RELEASE,
   COMMAND_SET_MEDIA_ITEM,COMMAND_CHANGE_MEDIA_ITEMS,COMMAND_GET_CURRENT_MEDIA_ITEM,COMMAND_GET_TIMELINE,COMMAND_GET_METADATA,
   COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,COMMAND_SEEK_TO_MEDIA_ITEM,COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
   COMMAND_SEEK_TO_NEXT,COMMAND_SEEK_TO_PREVIOUS,COMMAND_SET_REPEAT_MODE,COMMAND_SET_SHUFFLE_MODE)
  val commandBuilder=Player.Commands.Builder()
  commandCodes.filter { canSeek || it !in listOf(COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,COMMAND_SEEK_TO_MEDIA_ITEM) }.forEach { commandBuilder.add(it) }
  // Media3 1.8 builds the session's relative VolumeProviderCompat from this pair
  // and DeviceInfo.REMOTE. Never advertise absolute SET_DEVICE_VOLUME on attach.
  val usbStatus = DirectUsbRuntime.status.value
  val volumeCommands = usbStatus.volumeCommands(ready)
  volumeCommands.forEach { commandBuilder.add(it) }
  val usbVolume = usbStatus.volume.takeIf { volumeCommands.isNotEmpty() }
  val commands=commandBuilder.build()
  val duration=duration()
  if(playlistItems!==items || playlistIndex!=index || playlistDuration!=duration || playlistSeekable!=canSeek) {
   playlistItems=items;playlistIndex=index;playlistDuration=duration;playlistSeekable=canSeek
   playlistData=items.mapIndexed { i,item -> val currentCover=cover?.takeIf {i==index && item.mediaId==coverId}
    val display=if(currentCover==null) item else item.buildUpon().setMediaMetadata(item.mediaMetadata.buildUpon()
     .setArtworkData(currentCover,MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()).build()
    MediaItemData.Builder(queueState.value.entryKeys[i]).setMediaItem(display)
    .setIsSeekable(i==index && canSeek).setDurationUs(if(i==index && duration>0) duration*1000 else C.TIME_UNSET).build() }
  }
  val result=State.Builder().setAvailableCommands(commands)
   .setPlaylist(playlistData)
   .setPlayWhenReady(ready,PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
   .setPlaybackSuppressionReason(when {
    coordinator.focusSuppressed.value -> PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
    ready && coordinator.usbOutputPending -> PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_OUTPUT
    else -> PLAYBACK_SUPPRESSION_REASON_NONE
   })
   .setPlaybackState(playback).setRepeatMode(repeat).setShuffleModeEnabled(shuffle)
   .setContentPositionMs(positionSupplier)
   .setIsLoading(playback==STATE_BUFFERING)
  // A fresh local State uses USAGE_MEDIA / STREAM_MUSIC without modifying its gain.
  if (usbVolume != null) result.setDeviceInfo(usbDevice).setDeviceVolume(usbVolume.step)
   .setIsDeviceMuted(usbVolume.muted)
  if(items.isNotEmpty()) result.setCurrentMediaItemIndex(index)
  val message=coordinator.error.value.takeIf {playback==STATE_IDLE}
  if(message!=errorText) {
   errorText=message
   sessionError=message?.let(::sessionPlaybackError)?.let { PlaybackException(it.message,null,it.code) }
  }
  result.setPlayerError(sessionError)
  return result.build()
 }
 private fun usbVolumeCommand(delta: Int, mute: Boolean? = null): ListenableFuture<*> {
  if (ownsVolume()) {
   if (com.sonora.BuildConfig.DEBUG) android.util.Log.d("SonoraUSBKey", "provider delta=$delta mute=$mute")
   if (mute != null) DirectUsbRuntime.setMuted(mute) else DirectUsbRuntime.adjustVolume(delta)
  }
  return Futures.immediateVoidFuture()
 }
 override fun handleIncreaseDeviceVolume(flags: Int) = usbVolumeCommand(1)
 override fun handleDecreaseDeviceVolume(flags: Int) = usbVolumeCommand(-1)
 override fun handleSetDeviceMuted(muted: Boolean, flags: Int) = usbVolumeCommand(0, muted)

 private fun action(block: suspend ()->Unit): ListenableFuture<*> {
  val future=SettableFuture.create<Void>()
  scope.launch {try {controls.withLock {block();invalidateState()};future.set(null)} catch(e: Exception) {future.setException(e)}}
  return future
 }
 private suspend fun open(position: Long=0) {
  val version=sourceVersion
  val item=items.getOrNull(index) ?: return
  val uri=item.localConfiguration?.uri ?: return
  queuedIndex=null;nextAttempted=false;opening=true
  prepared=false
  val result=try {coordinator.openTrack(uri,PlaybackRuntime.fallback.value,item.localConfiguration?.mimeType,item.isYtmMusicVideo())} finally {opening=false}
  if(version!=sourceVersion) return
  prepared=result.isSuccess
  if(result.isSuccess) {
   val extras=item.mediaMetadata.extras;val frame=extras?.getLong("startFrame",0) ?: 0;val rate=extras?.getInt("sourceRate",0) ?: 0
   prepared=when {
    frame>0 && position==0L -> coordinator.seekToFrame(frame,rate).isSuccess
    position+startMs()>0 -> coordinator.seekToMs(position+startMs()).isSuccess
    else -> true
   }
   if(prepared && ready && version==sourceVersion) playWithFocus()
  }
 }
 private fun playWithFocus() {
  if(requestFocus()) coordinator.play() else ready=false
 }
 // Invalidate queued Play even when Media3 still reports playWhenReady=false during preparation.
 internal fun interruptPlayback() {
  buttons.reset()
  pauseSession()
  invalidateState()
 }
 private fun pauseSession() {
  playVersion++
  ready=false
  coordinator.pause()
  abandonFocus()
 }
 override fun handleSetMediaItems(mediaItems: List<MediaItem>,startIndex: Int,startPositionMs: Long): ListenableFuture<*> =
  replaceQueue(mediaItems,startIndex,startPositionMs,startShuffled=false)
 internal fun playShuffled(media: List<MediaItem>) {
  if(media.isNotEmpty()) replaceQueue(media,0,0,startShuffled=true)
 }
 private fun replaceQueue(mediaItems: List<MediaItem>,startIndex: Int,startPositionMs: Long,startShuffled: Boolean): ListenableFuture<*> {
  val version=++sourceVersion
  val requestedPlay=playVersion
  seekVersion++
  coordinator.cancelPendingOpen()
  return action {
   if(version!=sourceVersion) return@action
   queue.replace(mediaItems,startIndex,startShuffled)
   prepared=false;queuedIndex=null;nextAttempted=false
   if(startShuffled && requestedPlay==playVersion) ready=true
   if(items.isNotEmpty()) open(startPositionMs.takeIf {it!=C.TIME_UNSET} ?: 0) else {pauseSession();coordinator.release()}
  }
 }
 override fun handlePrepare(): ListenableFuture<*> {
  val version=sourceVersion
  return action {if(version==sourceVersion && !prepared && items.isNotEmpty()) open()}
 }
 override fun handleAddMediaItems(index: Int,mediaItems: List<MediaItem>): ListenableFuture<*> = action {
  editOrder { queue.insert(index,mediaItems,index==this@SonoraSessionPlayer.index+1 && index<items.size) }
 }
 internal fun enqueueItems(media: List<MediaItem>, next: Boolean) {
  action { editOrder { queue.insert(if(next) index+1 else items.size,media,next) } }
 }
 override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
  // A noisy or user pause must revoke play even while a suspended open holds controls.
  if(!playWhenReady) pauseSession()
  val version=playVersion
  val source=sourceVersion
  return action {
   if(!playWhenReady || version!=playVersion) return@action
   ready=true
   if(source!=sourceVersion) return@action
   if(prepared && coordinator.hasUsbFailure) {
    // Retry the current occurrence at the last completed USB frame. A fresh
    // open() here would discard that head and restart the song at zero.
    queuedIndex=null;nextAttempted=false
    playWithFocus()
   } else if(!prepared || coordinator.error.value!=null || coordinator.state.value==EngineState.Stopped) open() else playWithFocus()
  }
 }
 override fun handleSeek(mediaItemIndex: Int,positionMs: Long,seekCommand: Int): ListenableFuture<*> {
  val version=++seekVersion
  return action {
   if(version!=seekVersion || items.isEmpty()) return@action
   val target=mediaItemIndex.coerceIn(0,items.lastIndex)
   val ms=positionMs.takeIf {it!=C.TIME_UNSET} ?: 0
   seekItem(target,ms)
  }
 }
 private suspend fun seekItem(target: Int, ms: Long) {
  // A committed decoder boundary must be discarded by reopen before a manual seek/skip.
  if(!prepared || queuedIndex!=null || target!=index) {index=target;open(ms)} else coordinator.seekToMs(ms+startMs())
 }
 internal fun skipQueue(delta: Int) {
  val source=sourceVersion
  action {
   if(source!=sourceVersion || items.isEmpty()) return@action
   val target=queueState.value.adjacent(delta,repeat==REPEAT_MODE_ALL)
   if(target!=null) seekItem(target,0) else if(delta<0) seekItem(index,0)
  }
 }
 internal fun selectQueue(index: Int) {
  val key=queueState.value.entryKeys.getOrNull(index) ?: return
  val requestedPlay=playVersion
  action {
   val target=queueState.value.entryKeys.indexOf(key)
   if(target<0) return@action
   if(requestedPlay==playVersion) ready=true
   this@SonoraSessionPlayer.index=target
   open()
  }
 }
 private suspend fun advance() {
  if(repeat==REPEAT_MODE_ONE) {open();return}
  val next=nextCandidate()
  if(next!=null) {
   val previousItem=items.getOrNull(index);val nextItem=items[next]
   if(previousItem?.localConfiguration?.uri==nextItem.localConfiguration?.uri && (nextItem.mediaMetadata.extras?.getLong("startFrame",0) ?: 0)>0 && queuedIndex==null) {
    index=next;nextAttempted=false
    val extras=nextItem.mediaMetadata.extras!!
    if(coordinator.seekToFrame(extras.getLong("startFrame"),extras.getInt("sourceRate")).isSuccess && ready) coordinator.play()
   } else {index=next;open()}
  } else pauseSession()
 }
 override fun handleStop(): ListenableFuture<*> {
  buttons.reset()
  sourceVersion++;seekVersion++
  playVersion++;ready=false;coordinator.stop();abandonFocus()
  return action {prepared=false;queuedIndex=null;nextAttempted=false}
 }
 override fun handleRelease(): ListenableFuture<*> {
  buttons.reset()
  sourceVersion++;seekVersion++
  coordinator.cancelPendingOpen()
  pauseSession()
  return action {coordinator.release()}
 }
  private suspend fun discardCommittedNext() {if(queuedIndex!=null && coordinator.setNextTrack(null).isSuccess) queuedIndex=null}
  override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> = action {repeat=repeatMode;discardCommittedNext();nextAttempted=false}
 private var coverId:String?=null
 private var cover:ByteArray?=null
 fun updateArtwork(id:String, bytes:ByteArray) {
  if(items.getOrNull(index)?.mediaId!=id) return
  coverId=id
  cover=bytes
  playlistItems=null
  invalidateState()
 }
 fun setForceMedia3(value: Boolean) { PlaybackRuntime.selectFallback(value) }
 internal fun toggleShuffle() {
  // Read inside the serialized action: two rapid taps must not both observe the old flag.
  action { editOrder(queue::toggle) }
 }
 override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> = action {
  editOrder { queue.setShuffle(shuffleModeEnabled) }
 }
 private fun shuffleOrder(source: List<MediaItem>, keepThrough: Int): List<Int> {
  val order=source.indices.toList()
  val byGenre=PlaybackRuntime.offlineShuffleMode.value==com.sonora.player.OfflineShuffleMode.BY_GENRE
  return if(byGenre && source.all { item ->
   item.localConfiguration?.uri?.scheme !in setOf("ytm", "addon", "drive", "qobuz", "http", "https")
  }) SessionQueueOrder.shuffleUpcomingByGenre(order,keepThrough,
   genre={source[it].mediaMetadata.extras?.getString("genre")},
   artist={source[it].mediaMetadata.artist?.toString()},album={source[it].mediaMetadata.albumTitle?.toString()})
  else SessionQueueOrder.shuffleUpcoming(order,keepThrough)
 }
 private suspend fun editOrder(edit: () -> Unit) {
  val before=queueState.value
  val pending=queuedIndex?.let(before.entryKeys::getOrNull)
  edit() // Publish the flag, order and current occurrence together, before any decoder I/O.
  val after=queueState.value
  if(before===after) return
  queuedIndex=pending?.let(after.entryKeys::indexOf)?.takeIf { it>=0 }
  if(queuedIndex!=null && queuedIndex!=nextCandidate()) {
   discardCommittedNext()
   // Native PCM beyond an irrevocable gapless boundary must not restart the playing song.
   // Pin that one entry if shuffling; on OFF retain its remapped index in the restored timeline.
   val committed=queuedIndex
   if(shuffle && committed!=null && committed>index+1) {
    queue.move(committed,committed+1,index+1)
    queuedIndex=index+1
   }
  }
  nextAttempted=queuedIndex!=null
 }
 internal fun moveQueueItem(from: Int, to: Int) {
  val expected=queueState.value.entryKeys
  action { if(expected===queueState.value.entryKeys) editOrder { queue.move(from,from+1,to) } }
 }
 override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int): ListenableFuture<*> = action {
  editOrder { queue.move(fromIndex,toIndex,newIndex) }
 }
}

