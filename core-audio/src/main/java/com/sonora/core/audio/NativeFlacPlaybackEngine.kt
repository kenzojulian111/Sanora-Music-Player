package com.sonora.core.audio

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Own one instance at a time. No focus, broadcast receiver, service, or notification ownership. */
class NativeFlacPlaybackEngine(context: Context, private val forceShared: Boolean=false, private val forceDirect: Boolean=false) : SonoraPlaybackEngine {
 private val context=context.applicationContext
 private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
 private val lock=Mutex()
 private val state=MutableStateFlow(EngineState.Idle)
 private val position=MutableStateFlow(PlaybackProgress())
 private val signal=MutableStateFlow(AudioSignalPathDiagnostics())
 override val playbackState=state.asStateFlow()
 override val progress=position.asStateFlow()
 override val diagnostics=signal.asStateFlow()
 private val events=MutableSharedFlow<TrackTransitionEvent>(extraBufferCapacity=4)
 override val transitions=events.asSharedFlow()
 private var nextUri: Uri?=null
 private var nextInfo: SourceStreamInfo?=null
 private var direct: DirectPcmAudioOutput?=null
 private var backend=OutputBackend.AAudio
 private var source: SourceStreamInfo?=null
 private var opened=false
 private var closed=false
 private var token=0L
 init { scope.launch { while(isActive) { delay(100);lock.withLock {if(opened) refresh()} } } }
 private fun release() {token++;nextUri=null;nextInfo=null;direct?.stop();direct=null;NativeEngine.stop();opened=false}
 override suspend fun open(uri: Uri,backend: OutputBackend): Result<SourceStreamInfo> = withContext(Dispatchers.IO) {lock.withLock {
  runCatching {
   check(!closed);release();this@NativeFlacPlaybackEngine.backend=backend
   context.contentResolver.openFileDescriptor(uri,"r")?.use { fd ->
    check(if(backend==OutputBackend.DirectPcm) NativeEngine.openDirect(fd.fd) else NativeEngine.open(fd.fd,forceShared)) {NativeEngine.report()}
   } ?: error("Cannot open source")
   val info=SourceStreamInfo(NativeEngine.sourceRate(),NativeEngine.sourceBits(),NativeEngine.sourceChannels(),NativeEngine.nativeGetTotalFrames(),"audio/flac")
   source=info;opened=true;refresh();info
  }.onFailure {release();state.value=EngineState.Error;signal.value=signal.value.copy(detail=it.message ?: "Native open failed")}
 } }
 override suspend fun setNextTrack(uri: Uri?): Result<SourceStreamInfo> = withContext(Dispatchers.IO) {lock.withLock {runCatching {
  if(uri==null) {check(nextUri==null) {"Committed next track requires reopen to cancel"};return@runCatching source ?: SourceStreamInfo()}
  check(opened && nextUri==null)
  val metadata=context.contentResolver.openInputStream(uri)!!.use(FlacMetadataReader::read).source
  check(metadata.sampleRate==source?.sampleRate && metadata.channels==source?.channels) {"Rate/channel change requires endpoint reconfiguration"}
  // AudioTrack packed24 cannot carry a following 32-bit source without precision loss.
  check(direct?.actualEncoding!=21 || (metadata.bitsPerSample ?: 32)<=24) {"Next precision requires I32 endpoint"}
  context.contentResolver.openFileDescriptor(uri,"r")!!.use {check(NativeEngine.nativeSetNextTrack(it.fd)==0) {"Next track could not be committed before decoder EOF"}}
  nextUri=uri;nextInfo=metadata;metadata
 } } }
 private fun command(block: ()->Unit) {scope.launch {lock.withLock {try {if(opened) {block();refresh()}} catch(e: Exception) {release();state.value=EngineState.Error;signal.value=signal.value.copy(detail=e.message ?: "Native control failed")}}}}
 override fun play()=command {
  if(state.value==EngineState.Playing || state.value==EngineState.Draining) return@command
  if(backend==OutputBackend.DirectPcm && direct==null) {
   val active=token
   direct=DirectPcmAudioOutput(context.getSystemService(AudioManager::class.java)) {reason -> scope.launch {lock.withLock {if(token==active) {refresh();release();state.value=if(reason.contains("error")) EngineState.Error else EngineState.Stopped}}}}
   direct!!.start(forceDirect)
  } else {check(NativeEngine.nativeResume()==0);direct?.resumeFeeder()}
 }
 override fun pause()=command {if(state.value in listOf(EngineState.Playing,EngineState.Draining)) {direct?.pauseFeeder();check(NativeEngine.nativePause()==0)}}
 override fun resume()=play()
 override suspend fun seekToMs(positionMs: Long): Result<Unit> = seekToFrame(if(positionMs>= (source?.durationMs ?: 0)) source?.totalSamples ?: 0 else positionMs.coerceAtLeast(0)*(source?.sampleRate ?: 0)/1000)
 suspend fun seekToFrame(frame: Long): Result<Unit> = withContext(Dispatchers.IO) {lock.withLock {runCatching {
  check(opened);check(NativeEngine.nativeCanSeek()==0) {"Source cannot seek or has a committed next track"}
  val playing=state.value in listOf(EngineState.Playing,EngineState.Draining)
  direct?.let {it.pauseFeeder();NativeEngine.nativePause();it.flushForSeek()}
  check(NativeEngine.nativeSeekToFrame(frame.coerceIn(0,source!!.totalSamples))==0) {"Native seek failed"}
  if(playing && direct!=null) {check(NativeEngine.nativeResume()==0);direct?.resumeFeeder()}
  refresh()
 } } }
 override fun stop()=command {refresh();release();state.value=EngineState.Stopped}
 override fun close() {runBlocking(Dispatchers.IO) {lock.withLock {if(!closed) {release();closed=true;state.value=EngineState.Stopped}}};scope.cancel()}
 fun refreshRoute()=command { }
 private fun refresh() {
  direct?.refreshDiagnostics()
  val report=NativeEngine.report()
  state.value=EngineState.entries.getOrElse(NativeEngine.nativeGetState()) {EngineState.Error}
  val generation=NativeEngine.nativeGetSeekGeneration()
  if(nextUri!=null && generation>position.value.seekGeneration) {
   source=nextInfo;events.tryEmit(TrackTransitionEvent(nextUri!!,true,NativeEngine.nativeGetSeekGeneration()));nextUri=null;nextInfo=null
  }
  position.value=PlaybackProgress(NativeEngine.nativeGetActualPlaybackFrame(),NativeEngine.nativeGetRingSubmittedFrames(),NativeEngine.nativeGetTotalFrames(),NativeEngine.nativeGetPositionMs(),NativeEngine.nativeGetDurationMs(),NativeEngine.nativeGetSeekGeneration())
  val text=report+if(direct!=null) "\n"+DirectPcmAudioOutput.diagnostics else ""
  fun number(pattern: String)=Regex(pattern).find(text)?.groupValues?.get(1)?.toIntOrNull()
  val actual=report.substringAfter("ACTUAL:","").substringBefore('\n')
  val hardware=report.substringAfter("HARDWARE","").substringBefore('\n')
  val audio=context.getSystemService(AudioManager::class.java)
  val route=PlatformRouteInfo(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map {RouteDevice(it.id,it.type,it.productName.toString(),it.sampleRates.toList(),it.encodings.toList(),it.channelCounts.toList())},audio.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull(),Regex("rate=(\\d+)").find(hardware)?.groupValues?.get(1)?.toIntOrNull(),Regex("format=(\\w+)").find(hardware)?.groupValues?.get(1))
  val client=if(direct!=null) ClientStreamInfo("AudioTrack",source?.sampleRate,direct?.actualRate,actualEncoding=direct?.actualEncoding?.toString(),channels=source?.channels,sessionId=direct?.session,routedDeviceId=direct?.deviceId) else ClientStreamInfo("AAudio",source?.sampleRate,Regex("rate=(\\d+)").find(actual)?.groupValues?.get(1)?.toIntOrNull(),"I32",Regex("format=(\\w+)").find(actual)?.groupValues?.get(1),source?.channels,Regex("sharing=(\\w+)").find(actual)?.groupValues?.get(1),routedDeviceId=Regex("device=(\\d+)").find(actual)?.groupValues?.get(1)?.toIntOrNull())
  signal.value=AudioSignalPathDiagnostics(source,client,route,direct?.underruns ?: number("xruns=(-?\\d+)"),number("starvation=(\\d+)")?:0,number("decodeError=(\\d+)")?:0,report.substringAfter("Fallback: ").substringBefore(';'),text)
  if(state.value in listOf(EngineState.Stopped,EngineState.Error)) {release()}
 }
}
