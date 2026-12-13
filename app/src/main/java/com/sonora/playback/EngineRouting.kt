package com.sonora.playback

internal object EngineRouting {
    fun prefersNative(mime: String?, name: String?, magicMatches: () -> Boolean): Boolean =
        mime?.substringBefore(';')?.trim()?.lowercase() in listOf("audio/flac", "audio/x-flac", "application/flac") ||
            name?.endsWith(".flac", ignoreCase = true) == true || magicMatches()
}
