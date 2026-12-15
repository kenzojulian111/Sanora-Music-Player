package com.sonora.player

enum class PlayerTheme { Default, Vinyl, Poster }

data class SonoraSettings(
    val forceMedia3Fallback: Boolean = false,
    val gaplessPreopen: Boolean = true,
    val pauseOnHeadsetDisconnect: Boolean = true,
    val showReplayGainInfo: Boolean = false,
    val dynamicArtworkTint: Boolean = true,
    val reducedEffects: Boolean = false,
    val playerTheme: PlayerTheme = PlayerTheme.Vinyl,
    val showTechnicalSpecs: Boolean = true,
    /** Global animation speed multiplier (0.5x–2x); see SonoraAppMotion. */
    val animationSpeed: Float = 1f,
)
