package com.sonora.data

internal data class YtmMetadata(val videoId: String?, val navigationType: String?, val overlayType: String? = null)

/** Only explicit, consistent audio-track metadata can produce a match. */
internal fun Iterable<YtmMetadata>.firstAtv(): YtmMetadata? = firstOrNull { item ->
    val types = listOfNotNull(item.navigationType, item.overlayType)
    !item.videoId.isNullOrBlank() && types.isNotEmpty() && types.all { it == "ATV" || it == "MUSIC_VIDEO_TYPE_ATV" }
}
