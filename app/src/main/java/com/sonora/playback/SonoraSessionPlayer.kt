@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.sonora.playback

import android.os.Looper
import androidx.media3.common.*
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.sonora.core.audio.EngineState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Media3 session facade; this class never decodes or renders PCM. */
class SonoraSessionPlayer(private val coordinator: EngineCoordinator,private val scope: CoroutineScope,
 private val requestFocus: ()->Boolean, private val recordListening: (String,Long,Long)->Unit = {_,_,_->}): SimpleBasePlayer(Looper.getMainLooper()) {
 private val controls=Mutex()
 private var items=emptyList<MediaItem>()
 private var index=0
 private var ready=false
 private var prepared=false
 private var opening=false
 private var repeat=REPEAT_MODE_OFF
 private var shuffle=false
 private var queuedIndex: Int?=null
 private var nextAttempted=false
 private var historyId: String?=null
 private var historyAt=android.os.SystemClock.elapsedRealtime()
 private var lastHistoryPosition=0L
 private var historyCounted=false
 private var historyAccumulated=0L
 private var openVersion=0L
 private val positionSupplier=SimpleBasePlayer.PositionSupplier {
  (coordinator.progress.value.positionMs-startMs()).coerceIn(0,duration().coerceAtLeast(0))
 }
 private var playlistItems: List<MediaItem>? = null
 private var playlistIndex = -1
 private var playlistDuration = -1L
 private var playlistSeekable = false
 private var playlistData = emptyList<MediaItemData>()
 private var errorText: String? = null
 private var sessionError: PlaybackException? = null
 init {
  scope.launch {coordinator.transitions.collect {event -> controls.withLock {
   val next=queuedIndex
   if(next!=null && items.getOrNull(next)?.localConfiguration?.uri==event.uri) {
    android.util.Log.i("SonoraSessionPlayer", "session-item-transition index=$next uri=${event.uri} seamless=${event.seamless}")
    index=next;queuedIndex=null;nextAttempted=false;invalidateState()
   }
  }}}
  scope.launch { coordinator.activeEngineType.collectLatest { invalidateState() } }
  scope.launch { coordinator.playbackState.collectLatest { invalidateState() } }

  scope.launch { coordinator.error.collectLatest { invalidateState() } }
  scope.launch {
  var observedEnd=false
  while(isActive) {
   if(!PlaybackRuntime.gaplessPreopen.value && queuedIndex!=null) {
    controls.withLock {
     discardCommittedNext()
    }
   }
   if(PlaybackRuntime.gaplessPreopen.value && prepared && !opening && ready && !nextAttempted && queuedIndex==null && coordinator.state.value in listOf(EngineState.Playing,EngineState.Draining)) {
    nextAttempted=true
    // Preopen promptly: short files can be fully decoded before the last two wall-clock seconds.
    val candidate=if(repeat==REPEAT_MODE_ONE) index else if(index+1<items.size) index+1 else if(repeat==REPEAT_MODE_ALL && items.isNotEmpty()) 0 else -1
    val next=items.getOrNull(candidate)
    if(next!=null && (next.mediaMetadata.extras?.getLong("startMs",0) ?: 0)==0L && (items[index].mediaMetadata.extras?.getLong("endMs",-1) ?: -1)<0) {
     controls.withLock {
      val nextUri=next.localConfiguration!!.uri
      val result=coordinator.setNextTrack(nextUri,next.localConfiguration?.mimeType)
      if(result.isSuccess) queuedIndex=candidate
      android.util.Log.i("SonoraSessionPlayer", "queue-next index=$candidate success=${result.isSuccess} reason=${result.exceptionOrNull()?.message}")
     }
    }
   }
   val now=android.os.SystemClock.elapsedRealtime()
   val id=items.getOrNull(index)?.mediaId
   val currentPosition=coordinator.progress.value.positionMs
   if(id!=historyId) {
    if(historyId!=null && historyAccumulated>0) recordListening(historyId!!,0,historyAccumulated)
    historyAccumulated=0;historyId=id;historyCounted=false
   } else if(ready && coordinator.state.value in listOf(EngineState.Playing,EngineState.Draining) && currentPosition>lastHistoryPosition) {
    if(!historyCounted && id!=null) {recordListening(id,1,0);historyCounted=true}
    historyAccumulated+=minOf((now-historyAt).coerceAtLeast(0),currentPosition-lastHistoryPosition)
    if(historyAccumulated>=1000) {id?.let {recordListening(it,0,historyAccumulated)};historyAccumulated=0}
   }
   historyAt=now;lastHistoryPosition=currentPosition
   val ended=coordinator.state.value==EngineState.Stopped && prepared && !opening
   val end=items.getOrNull(index)?.mediaMetadata?.extras?.getLong("endMs",-1) ?: -1
   val cueEnd=end>0 && coordinator.progress.value.positionMs>=end
   if((ended || cueEnd) && ready && !observedEnd) {observedEnd=true;controls.withLock {advance()}}
   if(!ended && !cueEnd) observedEnd=false
   invalidateState();delay(100)
  }
 }}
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
  val commands=commandBuilder.build()
  val duration=duration()
  if(playlistItems!==items || playlistIndex!=index || playlistDuration!=duration || playlistSeekable!=canSeek) {
   playlistItems=items;playlistIndex=index;playlistDuration=duration;playlistSeekable=canSeek
   playlistData=items.mapIndexed { i,item -> val currentCover=cover?.takeIf {i==index && item.mediaId==coverId}
    val display=if(currentCover==null) item else item.buildUpon().setMediaMetadata(item.mediaMetadata.buildUpon()
     .setArtworkData(currentCover,MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()).build()
    MediaItemData.Builder("$i:${item.mediaId}").setMediaItem(display)
    .setIsSeekable(i==index && canSeek).setDurationUs(if(i==index && duration>0) duration*1000 else C.TIME_UNSET).build() }
  }
  val result=State.Builder().setAvailableCommands(commands)
   .setPlaylist(playlistData)
   .setPlayWhenReady(ready,PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
   .setPlaybackState(playback).setRepeatMode(repeat).setShuffleModeEnabled(shuffle)
   .setContentPositionMs(positionSupplier)
   .setIsLoading(playback==STATE_BUFFERING)
  if(items.isNotEmpty()) result.setCurrentMediaItemIndex(index)
  val message=coordinator.error.value.takeIf {playback==STATE_IDLE}
  if(message!=errorText) {errorText=message;sessionError=message?.let {PlaybackException(it,null,PlaybackException.ERROR_CODE_UNSPECIFIED)}}
  result.setPlayerError(sessionError)
  return result.build()
 }
 private fun action(block: suspend ()->Unit): ListenableFuture<*> {
  val future=SettableFuture.create<Void>()
  scope.launch {try {controls.withLock {block();invalidateState()};future.set(null)} catch(e: Exception) {future.setException(e)}}
  return future
 }
 private suspend fun open(position: Long=0) {
  val item=items.getOrNull(index) ?: return
  val uri=item.localConfiguration?.uri ?: return
  queuedIndex=null;nextAttempted=false;opening=true;val version=++openVersion
  prepared=false
  val result=try {coordinator.openTrack(uri,PlaybackRuntime.fallback.value,item.localConfiguration?.mimeType)} finally {opening=false}
  if(version!=openVersion) return
  prepared=result.isSuccess
  if(result.isSuccess) {
   val extras=item.mediaMetadata.extras;val frame=extras?.getLong("startFrame",0) ?: 0;val rate=extras?.getInt("sourceRate",0) ?: 0
   if(frame>0 && position==0L) coordinator.seekToFrame(frame,rate) else if(position+startMs()>0) coordinator.seekToMs(position+startMs());if(ready && requestFocus()) coordinator.play()}
 }
 override fun handleSetMediaItems(mediaItems: List<MediaItem>,startIndex: Int,startPositionMs: Long): ListenableFuture<*> = action {
  items=mediaItems;index=if(items.isEmpty()) 0 else startIndex.coerceIn(0,items.lastIndex);prepared=false
  if(items.isNotEmpty()) open(startPositionMs.takeIf {it!=C.TIME_UNSET} ?: 0) else coordinator.stop()
 }
 override fun handlePrepare(): ListenableFuture<*> = action {if(!prepared && items.isNotEmpty()) open()}
 override fun handleAddMediaItems(index: Int,mediaItems: List<MediaItem>): ListenableFuture<*> = action {
  if(mediaItems.isEmpty()) return@action
  val position=(coordinator.progress.value.positionMs-startMs()).coerceAtLeast(0)
  val committed=queuedIndex!=null
  val insertion=index.coerceIn(0,items.size)
  val wasEmpty=items.isEmpty()
  items=items.toMutableList().apply {addAll(insertion,mediaItems)}
  if(!wasEmpty && insertion<=this@SonoraSessionPlayer.index) this@SonoraSessionPlayer.index+=mediaItems.size
  queuedIndex=null;nextAttempted=false
  if(committed) open(position)
 }
 override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> = action {
  ready=playWhenReady
  if(ready) {
   if(!prepared || coordinator.state.value==EngineState.Stopped) open()
   if(prepared && requestFocus()) coordinator.play() else if(prepared) ready=false
  } else coordinator.pause()
 }
 override fun handleSeek(mediaItemIndex: Int,positionMs: Long,seekCommand: Int): ListenableFuture<*> = action {
  val target=mediaItemIndex.coerceIn(0,(items.size-1).coerceAtLeast(0))
  val ms=positionMs.takeIf {it!=C.TIME_UNSET} ?: 0
  // A committed decoder boundary must be discarded by reopen before a manual seek/skip.
  if(queuedIndex!=null) {queuedIndex=null;index=target;open(ms)} else if(target!=index) {index=target;open(ms)} else coordinator.seekToMs(ms+startMs())
 }
 private suspend fun advance() {
  if(repeat==REPEAT_MODE_ONE) {open();return}
   val next=index+1
  if(next<items.size) {
   val previousItem=items.getOrNull(index);val nextItem=items[next]
   if(previousItem?.localConfiguration?.uri==nextItem.localConfiguration?.uri && (nextItem.mediaMetadata.extras?.getLong("startFrame",0) ?: 0)>0 && queuedIndex==null) {
    index=next;nextAttempted=false
    val extras=nextItem.mediaMetadata.extras!!
    coordinator.seekToFrame(extras.getLong("startFrame"),extras.getInt("sourceRate"));coordinator.play()
   } else {index=next;open()}
  } else if(repeat==REPEAT_MODE_ALL) {index=0;open()} else {ready=false;coordinator.pause()}
 }
 override fun handleStop(): ListenableFuture<*> = action {ready=false;prepared=false;coordinator.stop()}
 override fun handleRelease(): ListenableFuture<*> = action {ready=false;coordinator.release()}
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
  override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> = action {
   shuffle=shuffleModeEnabled
   discardCommittedNext()
   if(shuffle && items.size-index>2) {
    val committed=queuedIndex?.let(items::getOrNull)
    if(committed==null) items=SessionQueueOrder.shuffleUpcoming(items,index)
    else {
     val pending=queuedIndex!!
     if(pending>index) {
      items=items.take(index+1)+committed+items.drop(index+1).filterIndexed { offset, _ -> index+1+offset!=pending }.shuffled()
      queuedIndex=index+1
     } else items=SessionQueueOrder.shuffleUpcoming(items,index)
    }
   }
   nextAttempted=false
  }
  override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int): ListenableFuture<*> = action {
   if(fromIndex<=index || newIndex<=index || toIndex<=fromIndex || toIndex>items.size || newIndex>items.size-(toIndex-fromIndex)) return@action
   val order=items.indices.toMutableList()
   val moving=order.subList(fromIndex,toIndex).toList()
   order.subList(fromIndex,toIndex).clear()
   order.addAll(newIndex,moving)
   discardCommittedNext()
   queuedIndex=queuedIndex?.let(order::indexOf)
   items=order.map(items::get);nextAttempted=false
  }
}

