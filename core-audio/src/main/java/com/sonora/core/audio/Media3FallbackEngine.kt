package com.sonora.core.audio

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Media3 owns no focus/noisy receiver here; the application service owns those policies. */
class Media3FallbackEngine(context: Context) : SonoraPlaybackEngine {
 private var nextUri: Uri?=null
 private val events=MutableSharedFlow<TrackTransitionEvent>(extraBufferCapacity=4)
 override val transitions=events.asSharedFlow()
 override suspend fun setNextTrack(uri: Uri?): Result<SourceStreamInfo> = withContext(Dispatchers.Main.immediate) {runCatching {if(uri==null) {if(player.mediaItemCount>1) player.removeMediaItems(1,player.mediaItemCount)} else {nextUri=uri;player.addMediaItem(MediaItem.fromUri(uri))};SourceStreamInfo()}}
 private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
 private val player=ExoPlayer.Builder(context).setLooper(Looper.getMainLooper()).build().apply {setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),false);setHandleAudioBecomingNoisy(false)}
 private val state=MutableStateFlow(EngineState.Idle)
 private val position=MutableStateFlow(PlaybackProgress())
 private val signal=MutableStateFlow(AudioSignalPathDiagnostics())
 override val playbackState=state.asStateFlow()
 override val progress=position.asStateFlow()
 override val diagnostics=signal.asStateFlow()
 init {
  player.addListener(object: Player.Listener {
   override fun onMediaItemTransition(mediaItem: MediaItem?,reason: Int) {
    if(reason==Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && nextUri!=null) {val uri=nextUri!!;nextUri=null;events.tryEmit(TrackTransitionEvent(uri,true,0));if(player.currentMediaItemIndex>0) player.removeMediaItems(0,player.currentMediaItemIndex)}
   }
   override fun onEvents(player: Player,events: Player.Events)=update()
   override fun onPlayerError(error: PlaybackException) {state.value=EngineState.Error;signal.value=signal.value.copy(detail=error.message ?: error.errorCodeName)}
  })
  scope.launch {while(isActive) {update();delay(100)}}
 }
 private fun update() {
  val duration=player.duration.takeIf {it!=C.TIME_UNSET}?.coerceAtLeast(0)?:0
  val format=player.audioFormat
  val rate=format?.sampleRate?.takeIf {it>0}?:0
  position.value=PlaybackProgress(actualPlaybackFrame=player.currentPosition*rate/1000,totalFrames=duration*rate/1000,positionMs=player.currentPosition.coerceAtLeast(0),durationMs=duration)
  if(state.value!=EngineState.Error) state.value=when {player.playbackState==Player.STATE_ENDED -> EngineState.Stopped;player.isPlaying -> EngineState.Playing;player.playbackState==Player.STATE_READY -> if(player.playWhenReady) EngineState.Playing else EngineState.Paused;player.playbackState==Player.STATE_BUFFERING -> EngineState.Prepared;else -> EngineState.Idle}
  signal.value=signal.value.copy(source=SourceStreamInfo(rate,null,format?.channelCount?:0,duration*rate/1000,format?.sampleMimeType),clientStream=ClientStreamInfo("Media3 fallback",actualRate=null),detail="Media3 decoded format is source/decoder information. Hardware output configuration unavailable; no bypass claim.")
 }
 override suspend fun open(uri: Uri,backend: OutputBackend): Result<SourceStreamInfo> = withContext(Dispatchers.Main.immediate) {runCatching {player.stop();player.clearMediaItems();state.value=EngineState.Prepared;player.setMediaItem(MediaItem.fromUri(uri));player.prepare();SourceStreamInfo(mimeType=null)}}
 override fun play() {scope.launch {player.play()}}
 override fun pause() {scope.launch {player.pause()}}
 override fun resume()=play()
 override suspend fun seekToMs(positionMs: Long): Result<Unit> = withContext(Dispatchers.Main.immediate) {runCatching {player.seekTo(positionMs.coerceAtLeast(0))}}
 override fun stop() {scope.launch {player.stop();state.value=EngineState.Stopped}}
 override fun close() {check(Looper.myLooper()==Looper.getMainLooper());scope.cancel();player.release();state.value=EngineState.Stopped}
}
