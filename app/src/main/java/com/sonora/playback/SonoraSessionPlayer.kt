@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.sonora.playback

import android.os.Looper
import androidx.media3.common.*
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.sonora.core.audio.EngineState
import kotlinx.coroutines.*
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
 init {
  scope.launch {coordinator.transitions.collect {event -> controls.withLock {
   val next=queuedIndex
   if(next!=null && items.getOrNull(next)?.localConfiguration?.uri==event.uri) {index=next;queuedIndex=null;nextAttempted=false;invalidateState()}
  }}}
  scope.launch {
  var observedEnd=false
  while(isActive) {
   if(prepared && !opening && ready && !nextAttempted && queuedIndex==null && coordinator.state.value in listOf(EngineState.Playing,EngineState.Draining)) {
    nextAttempted=true
    // Preopen promptly: short files can be fully decoded before the last two wall-clock seconds.
    val candidate=if(repeat==REPEAT_MODE_ONE) index else if(shuffle && items.size>1) items.indices.filter {it!=index}.random() else if(index+1<items.size) index+1 else if(repeat==REPEAT_MODE_ALL && items.isNotEmpty()) 0 else -1
    val next=items.getOrNull(candidate)
    if(next!=null && (next.mediaMetadata.extras?.getLong("startMs",0) ?: 0)==0L && (items[index].mediaMetadata.extras?.getLong("endMs",-1) ?: -1)<0) {
     controls.withLock {if(coordinator.setNextTrack(next.localConfiguration!!.uri).isSuccess) queuedIndex=candidate}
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
  val playback=when {items.isEmpty() || !prepared -> STATE_IDLE;opening -> STATE_BUFFERING;e==EngineState.Error -> STATE_IDLE;e==EngineState.Stopped -> STATE_ENDED;else -> STATE_READY}
  val commands=Player.Commands.Builder().addAll(COMMAND_PLAY_PAUSE,COMMAND_PREPARE,COMMAND_STOP,COMMAND_RELEASE,
   COMMAND_SET_MEDIA_ITEM,COMMAND_CHANGE_MEDIA_ITEMS,COMMAND_GET_CURRENT_MEDIA_ITEM,COMMAND_GET_TIMELINE,COMMAND_GET_METADATA,
   COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,COMMAND_SEEK_TO_MEDIA_ITEM,COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
   COMMAND_SEEK_TO_NEXT,COMMAND_SEEK_TO_PREVIOUS,COMMAND_SET_REPEAT_MODE,COMMAND_SET_SHUFFLE_MODE).build()
  val playlist=items.mapIndexed { i,item -> MediaItemData.Builder("$i:${item.mediaId}").setMediaItem(item).setIsSeekable(true)
   .setDurationUs(if(i==index && duration()>0) duration()*1000 else C.TIME_UNSET).build() }
  val result=State.Builder().setAvailableCommands(commands).setPlaylist(playlist).setPlayWhenReady(ready,PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
   .setPlaybackState(playback).setRepeatMode(repeat).setShuffleModeEnabled(shuffle)
   .setContentPositionMs((coordinator.progress.value.positionMs-startMs()).coerceIn(0,duration().coerceAtLeast(0)))
  if(items.isNotEmpty()) result.setCurrentMediaItemIndex(index)
  coordinator.error.value?.let {result.setPlayerError(PlaybackException(it,null,PlaybackException.ERROR_CODE_UNSPECIFIED))}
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
  val result=coordinator.openTrack(uri)
  if(version!=openVersion) return
  opening=false;prepared=result.isSuccess
  if(result.isSuccess) {
   val extras=item.mediaMetadata.extras;val frame=extras?.getLong("startFrame",0) ?: 0;val rate=extras?.getInt("sourceRate",0) ?: 0
   if(frame>0 && position==0L) coordinator.seekToFrame(frame,rate) else if(position+startMs()>0) coordinator.seekToMs(position+startMs());if(ready && requestFocus()) coordinator.play()}
 }
 override fun handleSetMediaItems(mediaItems: List<MediaItem>,startIndex: Int,startPositionMs: Long): ListenableFuture<*> = action {
  items=mediaItems;index=if(items.isEmpty()) 0 else startIndex.coerceIn(0,items.lastIndex);prepared=false
  if(items.isNotEmpty()) open(startPositionMs.takeIf {it!=C.TIME_UNSET} ?: 0) else coordinator.stop()
 }
 override fun handlePrepare(): ListenableFuture<*> = action {if(!prepared && items.isNotEmpty()) open()}
 override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> = action {
  ready=playWhenReady
  if(ready) {if(!prepared || coordinator.state.value==EngineState.Stopped) open();if(requestFocus()) coordinator.play() else ready=false}
  else coordinator.pause()
 }
 override fun handleSeek(mediaItemIndex: Int,positionMs: Long,seekCommand: Int): ListenableFuture<*> = action {
  val target=mediaItemIndex.coerceIn(0,(items.size-1).coerceAtLeast(0))
  val ms=positionMs.takeIf {it!=C.TIME_UNSET} ?: 0
  // A committed decoder boundary must be discarded by reopen before a manual seek/skip.
  if(queuedIndex!=null) {queuedIndex=null;index=target;open(ms)} else if(target!=index) {index=target;open(ms)} else coordinator.seekToMs(ms+startMs())
 }
 private suspend fun advance() {
  if(repeat==REPEAT_MODE_ONE) {open();return}
  val next=if(shuffle && items.size>1) (items.indices.filter {it!=index}).random() else index+1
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
 override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> = action {val committed=queuedIndex!=null;repeat=repeatMode;if(committed) open((coordinator.progress.value.positionMs-startMs()).coerceAtLeast(0)) else nextAttempted=false}
 override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> = action {val committed=queuedIndex!=null;shuffle=shuffleModeEnabled;if(committed) open((coordinator.progress.value.positionMs-startMs()).coerceAtLeast(0)) else nextAttempted=false}
}
