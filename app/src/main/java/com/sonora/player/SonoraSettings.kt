package com.sonora.player

data class SonoraSettings(
    val forceMedia3Fallback: Boolean = false,
    val gaplessPreopen: Boolean = true,
    val pauseOnHeadsetDisconnect: Boolean = true,
    val showReplayGainInfo: Boolean = false,
    val dynamicArtworkTint: Boolean = true,
    val showTechnicalSpecs: Boolean = true,
)
