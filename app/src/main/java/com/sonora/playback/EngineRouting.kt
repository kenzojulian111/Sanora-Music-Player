package com.sonora.playback

internal object EngineRouting {
    fun prefersNative(mime: String?, name: String?, magicMatches: () -> Boolean): Boolean =
        mime?.substringBefore(';')?.trim()?.lowercase() in listOf("audio/flac", "audio/x-flac", "application/flac") ||
            name?.endsWith(".flac", ignoreCase = true) == true || magicMatches()

    private val losslessExtensions = listOf(".flac", ".wav", ".ape", ".alac", ".tta", ".wv", ".aif", ".aiff", ".aifc")
    // These containers may contain ALAC. Keep them on Media3 until the
    // bridge negotiates decoder precision instead of assuming PCM16.
    private val ambiguousExtensions = listOf(".m4a", ".mp4")
    private val ambiguousMimes = setOf("audio/mp4", "video/mp4", "audio/x-m4a", "audio/m4a")
    private val losslessMimes = setOf(
        "audio/flac", "audio/x-flac", "application/flac", "audio/wav", "audio/x-wav", "audio/vnd.wave",
        "audio/alac", "audio/x-alac", "audio/aiff", "audio/x-aiff",
    )
    private val lossyExtensions = listOf(".mp3", ".opus", ".ogg", ".oga", ".aac", ".webm", ".wma")
    private val lossyMimes = setOf(
        "audio/mpeg", "audio/mp3", "audio/ogg", "audio/opus", "audio/aac", "audio/x-aac",
        "application/ogg", "video/webm", "audio/webm",
        "audio/x-ms-wma",
    )

    /**
     * Lossy containers/codecs that decode through the PCM16 bridge. Lossless
     * extensions win first: FLAC-in-Ogg and ALAC-in-MP4 must never be routed
     * to the 16-bit bridge and silently lose their bit depth.
     */
    fun isLossy(mime: String?, name: String?): Boolean {
        val lowerName = name?.lowercase()
        if ((losslessExtensions + ambiguousExtensions).any { lowerName?.endsWith(it) == true }) return false
        val lowerMime = mime?.substringBefore(';')?.trim()?.lowercase()
        if (lowerMime in losslessMimes || lowerMime in ambiguousMimes || mime?.contains("alac", true) == true) return false
        return lowerMime in lossyMimes || lossyExtensions.any { lowerName?.endsWith(it) == true }
    }

    private val bridgeAddonTokens = listOf("aac", "opus", "webm", "mp3", "mpeg", "ogg")

    /**
     * Pure routing decision for the PCM bridge (MediaCodec -> native ring ->
     * Oboe). YTM is deliberately excluded: it stays on Media3 because its
     * WebM/Opus ranges have no usable seek cues for the bridge (see the
     * coordinator's historical note). Drive is excluded from the PCM16
     * bridge: its FLAC uses the native descriptor and other formats Media3.
     */
    fun useBridge(
        forceMedia3: Boolean,
        isYtm: Boolean,
        isDrive: Boolean,
        isAddon: Boolean,
        bridgeMime: String,
        localLossy: Boolean,
    ): Boolean {
        if (forceMedia3 || isDrive || isYtm) return false
        return if (isAddon) {
            val mime = bridgeMime.lowercase()
            val container = mime.substringBefore(';').trim()
            container !in ambiguousMimes && container !in losslessMimes &&
                "alac" !in mime && "flac" !in mime && bridgeAddonTokens.any { it in mime }
        } else {
            localLossy
        }
    }
}
