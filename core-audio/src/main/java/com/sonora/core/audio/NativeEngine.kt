package com.sonora.core.audio
object NativeEngine {
 init { System.loadLibrary("sonora_native") }
 external fun nativeSetNextTrack(fd: Int): Int
 external fun open(fd: Int, shared: Boolean): Boolean
 external fun openDirect(fd: Int): Boolean
 external fun sourceRate(): Int
 external fun sourceChannels(): Int
 external fun sourceBits(): Int
 external fun bindDirectBuffer(buffer: java.nio.ByteBuffer): Boolean
 external fun readDirectPcm(maxFrames: Int, bytesPerSample: Int): Int
 external fun nativePause(): Int
 external fun nativeResume(): Int
 external fun nativeSeekToFrame(targetFrame: Long): Int
 external fun nativeCanSeek(): Int
 external fun nativeGetState(): Int
 external fun nativeGetTotalFrames(): Long
 external fun nativeGetSampleRate(): Int
 external fun nativeGetRingSubmittedFrames(): Long
 external fun nativeGetSeekGeneration(): Long
 external fun nativeGetSeekBaseFrame(): Long
 external fun nativeGetActualPlaybackFrame(): Long
 external fun nativeGetPositionMs(): Long
 external fun nativeGetDurationMs(): Long
 external fun nativeUpdateDirectHead(head: Long, reset: Boolean)
 external fun stop()
 external fun report(): String
}
