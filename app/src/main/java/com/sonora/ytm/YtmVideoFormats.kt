@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.sonora.ytm

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import com.sonora.ytm.YtmStreamResolver.Extracted
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal val preferredVideoMimeTypes = listOf(MimeTypes.VIDEO_H264, MimeTypes.VIDEO_VP9, MimeTypes.VIDEO_AV1)

/** Only call with a decoded frame's dimensions, never the user's requested cap. */
internal fun videoQualityLabel(height: Int?): String = when {
    height == null || height <= 0 -> "Auto"
    height >= 2160 -> "4K"
    height >= 1440 -> "QHD"
    height >= 1080 -> "FullHD"
    height >= 720 -> "HD"
    height >= 360 -> "SD"
    else -> "${height}p"
}

internal fun videoHeights(reported: List<Int>, selected: Int?): List<Int> =
    (reported + listOfNotNull(selected)).filter { it > 0 }.distinct().sortedDescending()

/** A stale explicit choice returns to Auto when a fresh response no longer offers it. */
internal fun selectVideoHeight(requested: Int?, available: List<Int>): Int? =
    requested?.takeIf { it > 0 && it in available }

/** InnerTubeX exposes one pair per height cap, not one URL per codec. A decoder
 * mismatch may request one lower, advertised height. HTTP failures propagate. */
internal suspend fun resolvePlayableVideo(
    maxHeight: Int?,
    hardwareSupported: (Extracted) -> Boolean,
    resolve: suspend (Int) -> Extracted?,
): Extracted? {
    val limit = maxHeight?.takeIf { it > 0 } ?: 1080
    val first = resolve(limit) ?: return null
    if (hardwareSupported(first)) return first
    val lower = first.availableVideoHeights.filter { it in 1 until minOf(limit, first.videoHeight ?: limit) }
        .maxOrNull() ?: return null
    currentCoroutineContext().ensureActive()
    return resolve(lower)?.takeIf(hardwareSupported)
}

internal fun hardwareVideoSupported(stream: Extracted): Boolean {
    val mime = MimeTypes.getVideoMediaMimeType(stream.videoCodecs) ?: stream.videoMimeType
    // Container-only metadata is resolved by the player's MediaCodecSelector.
    if (mime != MimeTypes.VIDEO_VP9 && mime != MimeTypes.VIDEO_AV1) return true
    return try {
        val format = Format.Builder().setSampleMimeType(mime).setCodecs(stream.videoCodecs)
            .setWidth(stream.videoWidth ?: Format.NO_VALUE).setHeight(stream.videoHeight ?: Format.NO_VALUE).build()
        MediaCodecUtil.getDecoderInfos(mime, false, false).any {
            it.hardwareAccelerated && !it.softwareOnly && it.isFormatSupported(format)
        }
    } catch (_: MediaCodecUtil.DecoderQueryException) {
        false
    } catch (_: RuntimeException) {
        // Vendor codec lists can throw while inspecting an unsupported profile.
        false
    }
}
