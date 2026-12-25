package com.sonora.data

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteBuffer

/** Changes only the container; encoded Opus packets are never decoded or re-encoded. */
internal object OpusDownloadRemuxer {
    suspend fun remux(source: File, output: File) {
        check(Build.VERSION.SDK_INT >= 29) { "Opus remuxing requires Android 10 or newer." }
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        try {
            extractor.setDataSource(source.absolutePath)
            val input = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/opus"
            } ?: error("The downloaded stream has no Opus audio track.")
            val format = extractor.getTrackFormat(input)
            extractor.selectTrack(input)
            val writer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
            muxer = writer
            val track = writer.addTrack(format)
            writer.start(); started = true
            val capacity = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE))
                format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceIn(64 * 1024, 4 * 1024 * 1024) else 1024 * 1024
            val buffer = ByteBuffer.allocateDirect(capacity)
            val info = MediaCodec.BufferInfo()
            while (true) {
                currentCoroutineContext().ensureActive()
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.set(0, size, extractor.sampleTime.coerceAtLeast(0), 0)
                writer.writeSampleData(track, buffer, info)
                extractor.advance()
            }
            writer.stop(); started = false
            check(output.length() > 0) { "Opus remuxer returned an empty file." }
        } finally {
            if (started) runCatching { muxer?.stop() }
            muxer?.release()
            extractor.release()
        }
    }
}
