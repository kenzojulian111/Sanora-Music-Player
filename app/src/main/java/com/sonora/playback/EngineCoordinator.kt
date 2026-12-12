package com.sonora.playback

import android.content.Context
import android.net.Uri
import android.util.Log
import com.sonora.core.audio.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Main application/service process bus. No engine is constructed by a composable or ViewModel. */
object PlaybackRuntime {
 val diagnostics=MutableStateFlow(AudioSignalPathDiagnostics())
 val backend=MutableStateFlow(OutputBackend.AAudio)
 var coordinator: EngineCoordinator?=null
 fun selectBackend(value: OutputBackend) {coordinator?.switchBackend(value)}
}

class EngineCoordinator(private val context: Context,private val scope: CoroutineScope) {
 private val mutex=Mutex()
 private var engine: SonoraPlaybackEngine?=null
 private var observers=emptyList<Job>()
 private var current: Uri?=null
 private var forceFallback=false
 private var pendingNext: Uri?=null
 val transitions=MutableSharedFlow<TrackTransitionEvent>(extraBufferCapacity=4)
 val state=MutableStateFlow(EngineState.Idle)
 val progress=MutableStateFlow(PlaybackProgress())
 val error=MutableStateFlow<String?>(null)
 val activeEngineType=MutableStateFlow<String?>(null)
 val diagnostics=PlaybackRuntime.diagnostics
 val preferredNativeBackend=PlaybackRuntime.backend
 private suspend fun dispose() {
  observers.forEach(Job::cancel);observers=emptyList()
  val old=engine;engine=null
  if(old is NativeFlacPlaybackEngine) withContext(Dispatchers.IO) {old.close()} else old?.close()
 }
 suspend fun openTrack(uri: Uri,forceMedia3: Boolean=false): Result<SourceStreamInfo> = mutex.withLock {
  dispose();state.value=EngineState.Prepared;progress.value=PlaybackProgress();error.value=null;diagnostics.value=AudioSignalPathDiagnostics()
  current=uri;pendingNext=null;forceFallback=forceMedia3
  val native= !forceMedia3 && withContext(Dispatchers.IO) {
   context.contentResolver.getType(uri) in listOf("audio/flac","audio/x-flac") || uri.lastPathSegment?.endsWith(".flac",true)==true ||
    runCatching {context.contentResolver.openInputStream(uri)?.use { stream -> val b=ByteArray(4);stream.read(b)==4 && b.contentEquals(byteArrayOf(102,76,97,67))} == true}.getOrDefault(false)
  }
  val selected=if(native) NativeFlacPlaybackEngine(context) else Media3FallbackEngine(context)
  engine=selected;activeEngineType.value=if(native) "Native FLAC" else "Media3 fallback"
  val result=selected.open(uri,preferredNativeBackend.value)
  state.value=selected.playbackState.value;progress.value=selected.progress.value;diagnostics.value=selected.diagnostics.value
  observers=listOf(scope.launch {selected.transitions.collect {current=it.uri;pendingNext=null;transitions.emit(it)}},scope.launch {selected.playbackState.collect {state.value=it}},scope.launch {selected.progress.collect {progress.value=it}},scope.launch {selected.diagnostics.collect {diagnostics.value=it}})
  result.onFailure { error.value=it.message;state.value=EngineState.Error }
  Log.i("SonoraCoordinator","open engine=${activeEngineType.value} uri=$uri success=${result.isSuccess}")
  result
 }
 suspend fun setNextTrack(uri: Uri?): Result<SourceStreamInfo> = mutex.withLock {(engine?.setNextTrack(uri) ?: Result.failure(IllegalStateException("No open track"))).onSuccess {pendingNext=uri}}
 fun play() {scope.launch {mutex.withLock {engine?.play()}}}
 fun pause() {scope.launch {mutex.withLock {engine?.pause()}}}
 fun resume()=play()
 suspend fun seekToMs(ms: Long): Result<Unit> {
  if(pendingNext!=null) {val uri=current ?: return Result.failure(IllegalStateException("No open track"));val playing=state.value in listOf(EngineState.Playing,EngineState.Draining);val reopened=openTrack(uri,forceFallback);if(reopened.isFailure) return Result.failure(reopened.exceptionOrNull()!!);val result=mutex.withLock {engine!!.seekToMs(ms)};if(playing) play();return result}
  return mutex.withLock {engine?.seekToMs(ms) ?: Result.failure(IllegalStateException("No open track"))}
 }
 suspend fun seekToFrame(frame: Long,rate: Int): Result<Unit> = mutex.withLock {(engine as? NativeFlacPlaybackEngine)?.seekToFrame(frame) ?: engine?.seekToMs(if(rate>0) frame*1000/rate else 0) ?: Result.failure(IllegalStateException("No open track"))}
 fun stop() {scope.launch {mutex.withLock {engine?.stop()}}}
 fun refreshRoute() {(engine as? NativeFlacPlaybackEngine)?.refreshRoute()}
 fun switchBackend(value: OutputBackend) {scope.launch {
  if(value==preferredNativeBackend.value) return@launch
  val uri=current ?: run {preferredNativeBackend.value=value;return@launch}
  val position=progress.value.positionMs;val playing=state.value in listOf(EngineState.Playing,EngineState.Draining)
  preferredNativeBackend.value=value
  if(openTrack(uri,forceFallback).isSuccess) {seekToMs(position);if(playing) play()}
 }}
 suspend fun release()=mutex.withLock {dispose();state.value=EngineState.Idle}
}
