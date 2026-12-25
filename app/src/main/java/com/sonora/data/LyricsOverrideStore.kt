package com.sonora.data

import android.content.Context
import java.io.File
import java.security.MessageDigest

internal data class LyricsTrackMeta(
    val matcherVersion: Int = 0,
    val isManual: Boolean = false,
    val isNone: Boolean = false,
    val offsetMs: Long = 0L,
    val sourceId: String? = null,
)

/**
 * Stores ONLY lightweight per-track lyrics metadata in SharedPreferences("lyrics_cache_meta")
 * (never full .lrc text and never inside romajiJson). Full manual/imported .lrc text lives
 * in filesDir/lyrics_overrides/<sha256(trackId)>.lrc.
 */
internal class LyricsOverrideStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("lyrics_cache_meta", Context.MODE_PRIVATE)
    private val overrideDir = File(context.applicationContext.filesDir, "lyrics_overrides").apply { mkdirs() }

    private fun key(trackId: String, field: String) = "${hashId(trackId)}_$field"

    private fun hashId(trackId: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(trackId.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    private fun overrideFile(trackId: String) = File(overrideDir, "${hashId(trackId)}.lrc")

    fun meta(trackId: String): LyricsTrackMeta = LyricsTrackMeta(
        matcherVersion = prefs.getInt(key(trackId, "ver"), 0),
        isManual = prefs.getBoolean(key(trackId, "manual"), false),
        isNone = prefs.getBoolean(key(trackId, "none"), false),
        offsetMs = prefs.getLong(key(trackId, "offset"), 0L),
        sourceId = prefs.getString(key(trackId, "src"), null),
    )

    fun markAutoMatched(trackId: String, version: Int = LYRICS_MATCHER_VERSION) {
        prefs.edit().putInt(key(trackId, "ver"), version).apply()
    }

    fun isAutoMatchStale(trackId: String): Boolean {
        val m = meta(trackId)
        if (m.isManual || m.isNone) return false
        return m.matcherVersion < LYRICS_MATCHER_VERSION
    }

    fun saveManualLyrics(trackId: String, rawLyrics: String, sourceLabel: String) {
        overrideFile(trackId).writeText(rawLyrics, Charsets.UTF_8)
        prefs.edit()
            .putBoolean(key(trackId, "manual"), true)
            .putBoolean(key(trackId, "none"), false)
            .putString(key(trackId, "src"), sourceLabel)
            .putInt(key(trackId, "ver"), LYRICS_MATCHER_VERSION)
            .apply()
    }

    fun readManualLyrics(trackId: String): String? {
        val m = meta(trackId)
        if (!m.isManual || m.isNone) return null
        val f = overrideFile(trackId)
        return if (f.exists()) f.readText(Charsets.UTF_8) else null
    }

    fun setNone(trackId: String) {
        overrideFile(trackId).delete()
        prefs.edit()
            .putBoolean(key(trackId, "manual"), false)
            .putBoolean(key(trackId, "none"), true)
            .putString(key(trackId, "src"), "none")
            .apply()
    }

    fun clearOverride(trackId: String) {
        overrideFile(trackId).delete()
        prefs.edit()
            .remove(key(trackId, "manual"))
            .remove(key(trackId, "none"))
            .remove(key(trackId, "src"))
            .remove(key(trackId, "ver"))
            .apply()
    }

    fun setOffsetMs(trackId: String, offsetMs: Long) {
        prefs.edit().putLong(key(trackId, "offset"), offsetMs.coerceIn(-10_000L, 10_000L)).apply()
    }
}
