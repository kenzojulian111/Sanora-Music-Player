package com.sonora.core.audio
internal object NativeEngine {
 init { System.loadLibrary("sonora_native") }
 external fun setEq(rate:Int,packet:DoubleArray):Boolean
 external fun compareEq(held:Boolean)
 external fun nativeSnapshot(): NativeSnapshot
 external fun nativeSetNextTrack(fd: Int): Int
 external fun nativeCancelNext(): Boolean
 external fun configureOutput(encoding:Int, rate:Int, oboe:Boolean, shared:Boolean, lowLatency:Boolean,gain:Double,dither:Boolean):Int
 external fun openDirect(fd: Int): Boolean
 external fun sourceRate(): Int
 external fun sourceChannels(): Int
 external fun sourceBits(): Int
 external fun nativeGetActualPlaybackFrame(): Long
 external fun nativeGetRingSubmittedFrames(): Long
 external fun bindDirectBuffer(buffer: java.nio.ByteBuffer?): Boolean
 external fun readDirectPcm(maxFrames: Int, bytesPerSample: Int): Int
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
