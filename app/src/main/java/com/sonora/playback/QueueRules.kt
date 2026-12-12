package com.sonora.playback

object QueueRules {
    fun selectedIndex(ids: List<String>, selected: String): Int? = ids.indexOf(selected).takeIf { it >= 0 }
    fun seekPosition(requested: Long, duration: Long): Long = requested.coerceIn(0, duration.coerceAtLeast(0))
}
