package com.sonora.core.audio
internal object NativeEngine {
 @Volatile var available: Boolean = false
  private set
 init {
  // A device whose loader rejects the library (ABI/page-size/ROM quirks)
  // must degrade to Media3 fallback, not crash with UnsatisfiedLinkError.
  available = try { System.loadLibrary("sonora_native"); true } catch (t: Throwable) {
   android.util.Log.w("SonoraNative", "sonora_native failed to load: $t"); false
  }
 }
 external fun setEq(rate:Int,packet:DoubleArray):Boolean
 external fun compareEq(held:Boolean)
 external fun dspProcessing():Boolean
 external fun nativeSnapshot(): NativeSnapshot
 external fun nativeSetNextTrack(fd: Int): Int
 external fun nativeCancelNext(): Boolean
 external fun configureOutput(encoding:Int, rate:Int, oboe:Boolean, shared:Boolean, lowLatency:Boolean,gain:Double,dither:Boolean):Int
 external fun openDirect(fd: Int): Boolean
    external fun openPcm(rate: Int, channels: Int, totalFrames: Long): Boolean
    external fun prefillPcm(targetMs: Int)
    external fun writePcm(buffer: java.nio.ByteBuffer): Int
    external fun writePcm24Packed(buffer: java.nio.ByteBuffer): Int
    external fun pcmEof()
    external fun pcmFail()
    external fun pcmSeek(targetFrame: Long): Int
 external fun sourceRate(): Int
 external fun sourceChannels(): Int
 external fun sourceBits(): Int
 external fun nativeGetActualPlaybackFrame(): Long
 external fun nativeGetRingSubmittedFrames(): Long
 external fun bindDirectBuffer(buffer: java.nio.ByteBuffer?): Boolean
 external fun readDirectPcm(maxFrames: Int, bytesPerSample: Int): Int
 external fun usbStart(fd: Int, endpoint: Int, bytesPerSample: Int, maxPacketSize: Int, interval: Int, feedbackEndpoint: Int, feedbackMaxPacketSize: Int): Int
 external fun usbFlush(): Int
 external fun usbStop()
 // Synchronous, borrowed UsbDeviceConnection FD. No transfer thread or audio output.
 external fun usbProbeSpeed(fd: Int): IntArray
 external fun usbAudioDriver(fd: Int, number: Int): Int
 external fun usbClaimAudio(fd: Int, number: Int, detachAudio: Boolean): Int
 external fun usbReleaseAudio(fd: Int, number: Int): Int
 external fun usbRestoreAudio(fd: Int, number: Int): IntArray
 // U4 test and U7 music use one queue under a shared USB lease. Only usbToneRun generates the test tone.
 external fun usbToneReset()
 external fun usbToneRun(fd: Int, gainDb: Int): Int
 external fun usbToneStop(detach: Boolean)
 external fun usbMusicAbortDrain()
 external fun usbToneStats(): IntArray
 external fun usbMusicPrepare(session: Long, endpoint: Int, highSpeed: Boolean, interval: Int,
     maxPacketSize: Int, rate: Int, subslot: Int, bits: Int, bitPerfectRequested: Boolean, replayGain: Double, trimDb: Int,
     feedbackEndpoint: Int, feedbackBytes: Int, feedbackInterval: Int, feedbackRefresh: Int): Boolean
 external fun usbMusicRun(session: Long, fd: Int): Int
 external fun usbMusicGain(db: Int)
 external fun usbMusicPosition(session: Long): LongArray?
 external fun usbRestorePause(): Int
 external fun usbMusicFinish(session: Long)
 external fun nativePause(): Int
 external fun nativeResume(): Int
 external fun nativeSeekToFrame(targetFrame: Long): Int
 external fun nativeCanSeek(): Int
 external fun nativeGetState(): Int
 external fun nativeGetTotalFrames(): Long
 external fun nativeGetSampleRate(): Int
 external fun nativeGetSeekGeneration(): Long
 external fun nativeGetSeekBaseFrame(): Long
 external fun nativeGetPositionMs(): Long
 external fun nativeGetDurationMs(): Long
 external fun nativeUpdateDirectHead(head: Long, reset: Boolean)
 external fun stop()
 external fun report(): String
}
