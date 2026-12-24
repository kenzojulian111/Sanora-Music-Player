package com.sonora.player

enum class PlayerTheme { Default, Vinyl, Poster, Video, Cassette, Reel }
enum class OfflineShuffleMode { RANDOM, BY_GENRE }

data class SonoraSettings(
    val forceMedia3Fallback: Boolean = false,
    val gaplessPreopen: Boolean = true,
    val pauseOnHeadsetDisconnect: Boolean = true,
    val showReplayGainInfo: Boolean = false,
    val dynamicArtworkTint: Boolean = true,
    val pureAmoled: Boolean = false,
    val reducedEffects: Boolean = false,
    val playerTheme: PlayerTheme = PlayerTheme.Vinyl,
    val showTechnicalSpecs: Boolean = true,
    /** Render a Picture Disc Vinyl on the lockscreen / system media controls instead of plain cover art. */
    val vinylLockscreen: Boolean = true,
    /** Global animation speed multiplier (0.5x–2x); see SonoraAppMotion. */
    val animationSpeed: Float = 1f,
    /** Adaptive rendering profile: "Ultra" | "Balanced" (default) | "Performance". */
    val renderProfile: String = "Balanced",
    val offlineShuffleMode: OfflineShuffleMode = OfflineShuffleMode.RANDOM,
)
