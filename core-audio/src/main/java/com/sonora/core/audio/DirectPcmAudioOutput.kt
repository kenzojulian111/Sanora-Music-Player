package com.sonora.core.audio

import android.media.*
import android.os.Build
import android.os.Process
import android.util.Log
import java.nio.ByteBuffer

/** One consumer; stop/join must complete before native decoder reset or buffer rebinding. */
class DirectPcmAudioOutput(private val audio: AudioManager, private val finished: (String) -> Unit) {
 companion object { @Volatile var diagnostics = "Direct PCM idle" }
 @Volatile private var stopping=false
 @Volatile private var paused=false
 @Volatile private var parked=false
 @Volatile private var epoch=0L
 fun pauseFeeder() {
  paused=true;track?.pause()
  val deadline=System.nanoTime()+3_000_000_000L
  while(writer?.isAlive==true && !parked && System.nanoTime()<deadline) Thread.sleep(1)
  check(writer?.isAlive!=true || parked) { "Feeder pause acknowledgement timeout" }
  track?.let { NativeEngine.nativeUpdateDirectHead(it.playbackHeadPosition.toLong() and 0xffffffffL,false) }
 }
 fun flushForSeek() {
  check(paused && (parked || writer?.isAlive!=true))
  track?.flush();epoch++;submittedFrames=0
  NativeEngine.nativeUpdateDirectHead(0,true)
 }
 fun resumeFeeder() { track?.play();paused=false }

 private var writer: Thread?=null
 private var track: AudioTrack?=null
 val actualRate: Int? get()=track?.sampleRate
 val actualEncoding: Int? get()=track?.audioFormat
 val session: Int? get()=track?.audioSessionId
 val deviceId: Int? get()=track?.routedDevice?.id
 val underruns: Int? get()=track?.underrunCount
 private var buffer: ByteBuffer?=null
 @Volatile private var submittedFrames=0L
 private var supportReport=""
 fun refreshDiagnostics() {
  val output=track ?: return
  NativeEngine.nativeUpdateDirectHead(output.playbackHeadPosition.toLong() and 0xffffffffL,false)
  diagnostics="$supportReport\nCLIENT AudioTrack rate=${output.sampleRate} channels=${output.channelCount} encoding=${output.audioFormat} bufferFrames=${output.bufferSizeInFrames} underruns=${output.underrunCount} session=${output.audioSessionId} routedDevice=${output.routedDevice?.id} submitted=$submittedFrames\nPLATFORM/HAL: inspect correlated session in dumpsys; client rate is not hardware rate"
 }
 fun start(force: Boolean) {
  val rate=NativeEngine.sourceRate()
  val channels=NativeEngine.sourceChannels()
  val attributes=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
  val mask=if(channels==1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
  val profiles=if(Build.VERSION.SDK_INT>=33) audio.getDirectProfilesForAttributes(attributes).joinToString { "encoding=${it.format} rates=${it.sampleRates.toList()} masks=${it.channelMasks.toList()}" } else "unavailable before API 33"
  fun format(encoding: Int)=AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(encoding).build()
  fun support(encoding: Int)=if(Build.VERSION.SDK_INT>=33) AudioManager.getDirectPlaybackSupport(format(encoding),attributes) else if(Build.VERSION.SDK_INT>=29 && AudioTrack.isDirectPlaybackSupported(format(encoding),attributes)) 1 else 0
  fun label(value: Int): String = if(value==0) "DIRECT_NOT_SUPPORTED" else buildList {
   if(value and AudioManager.DIRECT_PLAYBACK_OFFLOAD_SUPPORTED!=0) add("DIRECT_OFFLOAD_SUPPORTED")
   if(value and AudioManager.DIRECT_PLAYBACK_OFFLOAD_GAPLESS_SUPPORTED!=0) add("DIRECT_OFFLOAD_GAPLESS_SUPPORTED")
   if(value and AudioManager.DIRECT_PLAYBACK_BITSTREAM_SUPPORTED!=0) add("DIRECT_BITSTREAM_SUPPORTED")
  }.joinToString("|")
  val packed=if(Build.VERSION.SDK_INT>=31) support(AudioFormat.ENCODING_PCM_24BIT_PACKED) else 0
  val i32=if(Build.VERSION.SDK_INT>=31) support(AudioFormat.ENCODING_PCM_32BIT) else 0
  diagnostics="DIRECT profiles: $profiles\nSupport packed24=$packed (${label(packed)}) I32=$i32 (${label(i32)}); force=$force"
  Log.i("SonoraNative",diagnostics)
  check(Build.VERSION.SDK_INT>=31) { "Direct integer PCM requires API 31+" }
  val encoding=when { NativeEngine.sourceBits()<=24 && packed!=0 -> AudioFormat.ENCODING_PCM_24BIT_PACKED; i32!=0 -> AudioFormat.ENCODING_PCM_32BIT; force -> AudioFormat.ENCODING_PCM_32BIT; else -> error("Neither precision-preserving integer encoding reports direct support") }
  val bytes=if(encoding==AudioFormat.ENCODING_PCM_24BIT_PACKED) 3 else 4
  val frameSize=channels*bytes
  val minimum=AudioTrack.getMinBufferSize(rate,mask,encoding)
  check(minimum>0) { "getMinBufferSize failed: $minimum" }
  val size=((minimum*4+frameSize-1)/frameSize)*frameSize
  val output=AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(format(encoding)).setTransferMode(AudioTrack.MODE_STREAM).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE).setBufferSizeInBytes(size).build()
  track=output
  check(output.state==AudioTrack.STATE_INITIALIZED) { "AudioTrack not initialized" }
  val pcm=ByteBuffer.allocateDirect(4096*frameSize);buffer=pcm
  check(NativeEngine.bindDirectBuffer(pcm))
  supportReport=diagnostics
  refreshDiagnostics()
  check(NativeEngine.nativeResume()==0)
  output.play()
  writer=Thread({
   var reason="Direct PCM EOF drained"
   try {
    Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
    var localEpoch=epoch
    var submitted=0L
    var draining=false
    var drainDeadline=0L
    var previousHead=0L
    var extendedHead=0L
    pcm.limit(0)
    while(!stopping) {
     if(paused) {
      parked=true
      while(paused && !stopping) Thread.sleep(1)
      parked=false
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
      val frames=NativeEngine.readDirectPcm(4096,bytes)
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

 fun stop() {
  stopping=true;paused=false
  // pause/flush unblocks WRITE_BLOCKING before join; release only after consumer exits.
  track?.let { runCatching { it.pause();it.flush() } }
  writer?.join();writer=null
  track?.let { runCatching { it.stop() };it.release() };track=null;buffer=null
 }
}

