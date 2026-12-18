package com.sonora.core.audio

import android.media.*
import android.os.Build
import android.os.Process
import java.nio.ByteBuffer
import java.util.concurrent.locks.LockSupport

/** One consumer; stop/join must complete before native decoder reset or buffer rebinding. */
internal class DirectPcmAudioOutput(private val audio: AudioManager, private val finished: (String) -> Unit) : PcmOutput {
 companion object { @Volatile var diagnostics = "Direct PCM idle" }
 @Volatile private var stopping=false
 @Volatile private var paused=false
 @Volatile private var parked=false
 @Volatile private var epoch=0L
 override val diagnosticsText get()=diagnostics
 override fun pauseFeeder() {
  paused=true;track?.pause()
  val deadline=System.nanoTime()+3_000_000_000L
  while(writer?.isAlive==true && !parked && System.nanoTime()<deadline) Thread.sleep(1)
  check(writer?.isAlive!=true || parked) { "Feeder pause acknowledgement timeout" }
  track?.let { NativeEngine.nativeUpdateDirectHead(it.playbackHeadPosition.toLong() and 0xffffffffL,false) }
 }
 override fun flushForSeek() {
  check(paused && (parked || writer?.isAlive!=true))
  track?.flush();epoch++;submittedFrames=0
  NativeEngine.nativeUpdateDirectHead(0,true)
 }
 override fun resumeFeeder() {
  track?.play()
  paused=false
  LockSupport.unpark(writer)
 }

 private var writer: Thread?=null
 private var track: AudioTrack?=null
 val actualRate: Int? get()=track?.sampleRate
 private lateinit var request: StreamPlan
 private var clearMixer:(()->Unit)?=null
 private var confirmedDevice:Int?=null
 override val perfect get()=confirmedDevice!=null && deviceId==confirmedDevice &&
  runCatching { !NativeEngine.dspProcessing() }.getOrDefault(false)
 override fun clientInfo()=ClientStreamInfo(
  backend="AudioTrack",requestedRate=request.rate,actualRate=actualRate,
  requestedEncoding=encodingName(request.encoding),actualEncoding=encodingName(actualEncoding),
  streamState=when(track?.playState) {
   AudioTrack.PLAYSTATE_PLAYING -> "Playing"
   AudioTrack.PLAYSTATE_PAUSED -> "Paused"
   AudioTrack.PLAYSTATE_STOPPED -> "Stopped"
   else -> null
  },
  channels=track?.channelCount,sessionId=session,routedDeviceId=deviceId,
  requestedChannels=NativeEngine.sourceChannels(),actualChannels=track?.channelCount,
  requestedPerformanceMode="None",actualPerformanceMode=track?.performanceMode?.let {when(it){0->"None";1->"Low latency";2->"Power saving";else->it.toString()}},
 )
 override val actualEncoding: Int? get()=track?.audioFormat
 val session: Int? get()=track?.audioSessionId
 val deviceId: Int? get()=track?.routedDevice?.id
 override val underruns: Int? get()=track?.underrunCount
 private var buffer: ByteBuffer?=null
 @Volatile private var submittedFrames=0L
 private var supportReport=""
 override fun refreshDiagnostics() {
  val output=track ?: return
  NativeEngine.nativeUpdateDirectHead(output.playbackHeadPosition.toLong() and 0xffffffffL,false)
  diagnostics="$supportReport\nCLIENT AudioTrack rate=${output.sampleRate} channels=${output.channelCount} encoding=${output.audioFormat} bufferFrames=${output.bufferSizeInFrames} underruns=${output.underrunCount} session=${output.audioSessionId} routedDevice=${output.routedDevice?.id} submitted=$submittedFrames\nPLATFORM/HAL: inspect correlated session in dumpsys; client rate is not hardware rate"
 }
 override fun start(plan:StreamPlan, deviceId:Int, burst:Int, record:(MixerRequest)->Unit) {
  val rate=plan.rate
  val channels=NativeEngine.sourceChannels()
  val encoding=plan.encoding
  request=plan
  val attributes=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
  val mask=if(channels==1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
  val format=AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(encoding).build()
  val device=audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).find {it.id==deviceId}
  if(plan.perfect && Build.VERSION.SDK_INT>=34) {
   record(MixerRequest())
   if(device==null) throw OutputRejected(OpenFailure.DEVICE_DISCONNECTED,"USB audio output disconnected")
   val match=audio.getSupportedMixerAttributes(device).firstOrNull {
    it.mixerBehavior==AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT && it.format.sampleRate==rate && it.format.encoding==encoding && it.format.channelMask==mask
   } ?: throw OutputRejected(OpenFailure.FORMAT_UNSUPPORTED,"Mixer mode no longer offered")
   val accepted=audio.setPreferredMixerAttributes(attributes,device,match)
   record(MixerRequest(accepted))
   if(!accepted) throw OutputRejected(OpenFailure.PLATFORM_REJECTED_REQUEST,"Android declined mixer preference")
   clearMixer={audio.clearPreferredMixerAttributes(attributes,device)}
  }
  val bytes=when(encoding) {2->2;21->3;else->4}
  val frameSize=channels*bytes
  val minimum=AudioTrack.getMinBufferSize(rate,mask,encoding)
  check(minimum>0) { "getMinBufferSize failed: $minimum" }
  val frames=maxOf((minimum*2+frameSize-1)/frameSize,(rate*12+99)/100)
  val size=((frames+burst-1)/burst)*burst*frameSize
  val output=AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(format).setTransferMode(AudioTrack.MODE_STREAM)
   .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE).setBufferSizeInBytes(size).build()
  track=output
  // Ordinary streams follow Android media policy for USB, analog and wireless outputs.
  // Only a device-specific bit-perfect mixer request needs an explicit endpoint.
  if(plan.perfect && device!=null) output.preferredDevice=device
  if(output.state!=AudioTrack.STATE_INITIALIZED) throw OutputRejected(OpenFailure.PLATFORM_REJECTED_REQUEST,"AudioTrack not initialized")
  if(output.sampleRate!=rate) throw OutputRejected(OpenFailure.RATE_UNSUPPORTED,"AudioTrack returned ${output.sampleRate} Hz")
  if(output.channelCount!=channels || output.audioFormat!=encoding) throw OutputRejected(OpenFailure.FORMAT_UNSUPPORTED,"AudioTrack returned a different PCM format")
  val pcm=ByteBuffer.allocateDirect(4096*frameSize);buffer=pcm
  check(NativeEngine.bindDirectBuffer(pcm))
  supportReport="PCM tier ${plan.tier}"
  output.play()
  check(output.playState==AudioTrack.PLAYSTATE_PLAYING)
  if(plan.perfect && Build.VERSION.SDK_INT>=34) {
   val preference=audio.getPreferredMixerAttributes(attributes,requireNotNull(device))
   val matches=preference?.mixerBehavior==AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
       preference.format.sampleRate==rate && preference.format.encoding==encoding && preference.format.channelMask==mask
   record(MixerRequest(true,matches))
   if(output.routedDevice?.id!=deviceId || !matches) throw OutputRejected(OpenFailure.PLATFORM_REJECTED_REQUEST,"Mixer readback or route differs")
   confirmedDevice=deviceId
  }
  refreshDiagnostics()
  check(NativeEngine.nativeResume()==0)
  writer=Thread({
   var reason="Direct PCM EOF drained"
   try {
    runCatching {Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)}
    var localEpoch=epoch
    var submitted=0L
    var draining=false
    var drainDeadline=0L
    var previousHead=0L
    var extendedHead=0L
    pcm.limit(0)
    while(!stopping) {
     if(paused) {
      val pauseStart = System.nanoTime()
      parked=true
      while(paused && !stopping) LockSupport.park(this)
      parked=false
      if (draining) drainDeadline += System.nanoTime() - pauseStart
     }
     if(stopping) break
     if(localEpoch!=epoch) {
      localEpoch=epoch;submitted=0;draining=false;previousHead=0;extendedHead=0;pcm.position(0);pcm.limit(0)
     }
     val head=output.playbackHeadPosition.toLong() and 0xffffffffL
     extendedHead+=(head-previousHead) and 0xffffffffL;previousHead=head
     if(draining) {
      if(extendedHead>=submitted) break
      check(System.nanoTime()<drainDeadline) { "EOF drain timeout" }
      Thread.sleep(2);continue
     }
     if(!pcm.hasRemaining()) {
      val frames=NativeEngine.readDirectPcm(4096,if(encoding==4) -4 else bytes)
      if(frames == -1) {draining=true;drainDeadline=System.nanoTime()+5_000_000_000L;continue}
      check(frames>=0) { "Native pull error $frames" }
      if(frames==0) {Thread.sleep(2);continue}
      pcm.position(0);pcm.limit(frames*frameSize)
     }
     if(paused) continue
     val written=output.write(pcm,pcm.remaining(),AudioTrack.WRITE_BLOCKING)
     if(written==0 && paused) continue
     check(written>0) { "AudioTrack write failed $written (DEAD_OBJECT=-6)" }
     check(written%frameSize==0) { "Unaligned AudioTrack write" }
     submitted+=written/frameSize;submittedFrames=submitted
    }
   } catch(e: Exception) { reason="Direct PCM error: ${e.message}" }
   finally { if(!stopping) finished(reason) }
  },"SonoraDirectWriter").also { it.start() }
 }

 override fun stop() {
  stopping=true;paused=false
  LockSupport.unpark(writer)
  // pause/flush unblocks WRITE_BLOCKING before join; release only after consumer exits.
  track?.let { runCatching { it.pause();it.flush() } }
  writer?.join();writer=null
  try { track?.let { runCatching { it.stop() };it.release() } } finally {
   track=null
   runCatching {clearMixer?.invoke()};clearMixer=null
   NativeEngine.bindDirectBuffer(null);buffer=null
  }
 }
}

