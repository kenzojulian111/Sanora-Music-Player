@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.sonora.playback

import android.content.Context
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.sonora.core.audio.ClientStreamInfo
import com.sonora.core.audio.PlatformRouteInfo
import com.sonora.core.audio.RouteDevice
import java.lang.ref.WeakReference

internal class VideoRenderers(context: Context) : DefaultRenderersFactory(context) {
    // Media3 owns the AudioTrack. Publish the request and its output together across threads.
    private class Output(val config: AudioSink.AudioTrackConfig, track: AudioTrack) {
        val track = WeakReference(track)
    }

    @Volatile private var output: Output? = null
    private val unavailable = ClientStreamInfo(backend = "Media3 · AudioTrack") to PlatformRouteInfo()

    init {
        setEnableDecoderFallback(true)
        setMediaCodecSelector { mime, secure, tunneling ->
            val codecs = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
            when {
                !MimeTypes.isVideo(mime) -> codecs
                mime == MimeTypes.VIDEO_VP9 || mime == MimeTypes.VIDEO_AV1 ->
                    codecs.filter { it.hardwareAccelerated && !it.softwareOnly }
                else -> codecs.sortedByDescending { it.hardwareAccelerated && !it.softwareOnly }
            }
        }
    }

    override fun buildAudioSink(
        context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink = DefaultAudioSink.Builder(context)
        .setEnableFloatOutput(enableFloatOutput)
        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
        .setAudioTrackProvider { config, attributes, session, ctx ->
            DefaultAudioSink.AudioTrackProvider.DEFAULT.getAudioTrack(config, attributes, session, ctx)
                .also { output = Output(config, it) }
        }.build()

    /** Client PCM and Android's routed sink only. Neither proves the hardware rate or USB bypass. */
    fun route(): Pair<ClientStreamInfo, PlatformRouteInfo> {
        val current = output ?: return unavailable
        val track = current.track.get() ?: return unavailable
        return try {
            if (track.state != AudioTrack.STATE_INITIALIZED) return unavailable
            val device = track.routedDevice?.takeIf { it.isSink && it.id > 0 }?.let {
                RouteDevice(it.id, it.type, it.productName.toString(), it.sampleRates.sorted(),
                    it.encodings.sorted(), it.channelCounts.toList(), it.isSink, it.isSource)
            }
            val stream = ClientStreamInfo(
                backend = unavailable.first.backend,
                requestedRate = current.config.sampleRate,
                requestedEncoding = encoding(current.config.encoding),
                actualRate = track.sampleRate.takeIf { it > 0 },
                actualEncoding = encoding(track.audioFormat),
                channels = track.channelCount.takeIf { it > 0 },
                sessionId = track.audioSessionId.takeIf { it > 0 },
                routedDeviceId = device?.id,
            )
            stream to PlatformRouteInfo(devices = listOfNotNull(device))
        } catch (_: RuntimeException) {
            // A seek or a route change may have released the sink during this sample.
            unavailable
        }
    }

    private fun encoding(value: Int) = when (value) {
        AudioFormat.ENCODING_PCM_16BIT -> "I16"
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> "I24"
        AudioFormat.ENCODING_PCM_32BIT -> "I32"
        AudioFormat.ENCODING_PCM_FLOAT -> "Float"
        else -> null
    }
}
