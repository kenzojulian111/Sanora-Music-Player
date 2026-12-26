package com.sonora.data

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal data class LyricsTrackMeta(
    val matcherVersion: Int = 0,
    val isManual: Boolean = false,
    val isNone: Boolean = false,
    val offsetMs: Long = 0L,
    val sourceId: String? = null,
)

/** Only small flags and timestamps live in preferences. User text is independent of Room's cache. */
internal class LyricsOverrideStore(
    private val prefs: SharedPreferences,
    private val directory: () -> File,
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences("lyrics_cache_meta", Context.MODE_PRIVATE),
        { File(context.applicationContext.filesDir, "lyrics_overrides") },
    )

    // Preserve the original 12-byte prefix used by existing override files. No String.format per byte.
    private fun hashId(trackId: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(trackId.toByteArray())
        val digits = "0123456789abcdef"
        return buildString(24) {
            for (i in 0 until 12) {
                val b = bytes[i].toInt() and 255
                append(digits[b ushr 4])
                append(digits[b and 15])
            }
        }
    }

    fun meta(trackId: String): LyricsTrackMeta {
        val id = hashId(trackId)
        return LyricsTrackMeta(
            matcherVersion = prefs.getInt("${id}_ver", 0),
            isManual = prefs.getBoolean("${id}_manual", false),
            isNone = prefs.getBoolean("${id}_none", false),
            offsetMs = prefs.getLong("${id}_offset", 0L),
            sourceId = prefs.getString("${id}_src", null),
        )
    }

    fun markAutoMatched(trackId: String, version: Int = LYRICS_MATCHER_VERSION) {
        val id = hashId(trackId)
        prefs.edit().putInt("${id}_ver", version).remove("${id}_weak").apply()
    }

    fun isLowConfidence(trackId: String, providerId: String): Boolean =
        providerId in prefs.getStringSet("${hashId(trackId)}_weak", emptySet()).orEmpty()

    fun setLowConfidence(trackId: String, providerId: String, low: Boolean) {
        val key = "${hashId(trackId)}_weak"
        val ids = prefs.getStringSet(key, emptySet()).orEmpty()
        if (low != (providerId in ids)) prefs.edit().putStringSet(key, if (low) ids + providerId else ids - providerId).apply()
    }

    /** Called on IO. Commit the side file before advertising the selection to readers. */
    fun saveManualLyrics(trackId: String, rawLyrics: String, sourceLabel: String) {
        require(LrcParser.accepts(rawLyrics) && rawLyrics.toByteArray().size <= LrcParser.MAX_BYTES)
        require(rawLyrics.isNotBlank() && (sourceLabel.startsWith("manual:") || sourceLabel.startsWith("local:")))
        val id = hashId(trackId)
        val dir = directory()
        Files.createDirectories(dir.toPath())
        val tmp = File.createTempFile("lrc", ".tmp", dir)
        try {
            tmp.writeText(rawLyrics)
            Files.move(tmp.toPath(), File(dir, "$id.lrc").toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
        prefs.edit().putString("${id}_track", trackId).putBoolean("${id}_manual", true)
            .putBoolean("${id}_none", false).putString("${id}_src", sourceLabel)
            .remove("${id}_weak").putInt("${id}_ver", LYRICS_MATCHER_VERSION).apply()
    }

    fun readManualLyrics(trackId: String): String? {
        val id = hashId(trackId)
        if (!prefs.getBoolean("${id}_manual", false) || prefs.getBoolean("${id}_none", false)) return null
        val file = File(directory(), "$id.lrc")
        if (!file.isFile) return null
        return try {
            file.inputStream().use(LrcParser::readFile)
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: java.io.IOException) {
            null
        }
    }

    fun setNone(trackId: String) {
        val id = hashId(trackId)
        prefs.edit().putString("${id}_track", trackId).putBoolean("${id}_manual", false)
            .putBoolean("${id}_none", true).putString("${id}_src", "none").remove("${id}_weak").apply()
        File(directory(), "$id.lrc").delete()
    }

    fun clearOverride(trackId: String) {
        val id = hashId(trackId)
        val edit = prefs.edit().remove("${id}_manual").remove("${id}_none").remove("${id}_src")
            .remove("${id}_weak").putInt("${id}_ver", LYRICS_MATCHER_VERSION)
        if (!prefs.contains("${id}_offset")) edit.remove("${id}_track")
        edit.apply()
        File(directory(), "$id.lrc").delete()
    }

    fun offsetMs(trackId: String, legacy: Long): Long =
        prefs.getLong("${hashId(trackId)}_offset", legacy).coerceIn(-120_000L, 120_000L)

    fun setOffsetMs(trackId: String, offsetMs: Long) {
        val id = hashId(trackId)
        prefs.edit().putString("${id}_track", trackId).putLong("${id}_offset", offsetMs.coerceIn(-120_000L, 120_000L)).apply()
    }

    /** Include streamed tracks that have never had a Room library row in a user backup. */
    fun overrideTrackIds(): Set<String> = prefs.all.mapNotNullTo(mutableSetOf()) { (key, value) ->
        if (key.endsWith("_track")) value as? String else null
    }
}
