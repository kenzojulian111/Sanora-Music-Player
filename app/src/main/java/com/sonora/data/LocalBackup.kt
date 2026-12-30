package com.sonora.data

import com.sonora.audio.HardwareDeviceClass
import com.sonora.core.audio.OutputBackend
import com.sonora.data.history.PlaybackHistoryEntity
import com.sonora.player.OfflineShuffleMode
import com.sonora.player.PlayerTheme
import com.sonora.ui.lockscreen.LockscreenTheme
import kotlinx.serialization.json.*
import java.time.LocalDate

internal data class SavedLyrics(val trackId: String, val sourceId: String?, val raw: String?, val offsetMs: Long)

/** v1 lacked metadata snapshots, preferences and lyrics; only v2 authorizes replacement. */
internal data class LocalBackup(
    val createdAt: Long,
    val history: List<PlayHistoryEntity>,
    val playlists: List<PlaylistEntity>,
    val playlistTracks: List<PlaylistTrackEntity>,
    val favorites: List<String>,
    val events: List<PlaybackHistoryEntity>,
    val preferences: Map<String, Map<String, Any>>,
    val lyrics: List<SavedLyrics>,
    val legacy: Boolean = false,
)

private const val FORMAT = "sonora-local-backup"
internal const val MAX_BACKUP_BYTES = 16 * 1024 * 1024
internal const val LEGACY_EQ_SETTINGS = "equalizer_v1"

private fun JsonElement.string(max: Int = 16384) = jsonPrimitive.let {
    require(it.isString && it.content.length <= max && '\u0000' !in it.content)
    it.content
}
private fun JsonElement.integer(range: LongRange = 0L..Long.MAX_VALUE) = jsonPrimitive.let {
    require(!it.isString && it.long in range)
    it.long
}
private fun JsonElement.flag() = jsonPrimitive.let { require(!it.isString); it.boolean }
private fun JsonObject.id(key: String) = getValue(key).string(4096).also { require(it.isNotBlank()) }
private fun JsonObject.optional(key: String, max: Int = 16384) = get(key)?.takeUnless { it is JsonNull }?.string(max)
private fun <T, K> JsonObject.rows(key: String, id: (T) -> K, decode: JsonObject.() -> T): List<T> {
    val seen = HashSet<K>()
    return getValue(key).jsonArray.map { row -> decode(row.jsonObject).also { require(seen.add(id(it))) } }
}
private fun Any.primitive(): JsonPrimitive = when (this) {
    is String -> JsonPrimitive(this)
    is Number -> JsonPrimitive(this)
    is Boolean -> JsonPrimitive(this)
    else -> error("Unsupported backup setting")
}

// Never export login/session stores, addon URLs, SAF permissions or active download state.
internal object BackupPreferences {
    val files = setOf("sonora_playback_settings", "sonora_display", "audio_devices", "lyrics")
    private val legacyFiles = setOf(LEGACY_EQ_SETTINGS)
    private val booleans = setOf("forceMedia3Fallback", "gaplessPreopen", "pauseOnHeadsetDisconnect",
        "dynamicArtworkTint", "pureAmoled", "reducedEffects", "showTechnicalSpecs",
        "vinylLockscreen", "lockscreenOnWake")
    private val playerKeys = booleans + setOf("animationSpeed", "playerTheme", "lockscreenTheme", "renderProfile",
        "offlineShuffleMode", "preferredBackend")

    fun requireGroups(groups: Set<String>) {
        require(groups == files || groups == files + legacyFiles)
    }

    fun knownLegacy(file: String, key: String): Boolean = when (file) {
        LEGACY_EQ_SETTINGS -> true
        "sonora_playback_settings" -> key == "showReplayGainInfo"
        "audio_devices" -> key.endsWith("/gain") || key.endsWith("/dither")
        else -> false
    }

    fun included(file: String, key: String): Boolean = when (file) {
        "sonora_playback_settings" -> key in playerKeys
        "sonora_display" -> key == "high_performance" || key == "requested_hz"
        "audio_devices" -> key.substringAfterLast('/') in setOf("lock", "backend", "mixerfree")
        "lyrics" -> key == "romaji" || key == "readingMode" || key.substringBefore(':') in setOf("delay", "stretch", "durationDeltaMs") && ':' in key
        else -> false
    }

    fun validate(file: String, key: String, value: JsonElement): Any {
        require(included(file, key) && key.length <= 4200 && key.none { it.isISOControl() })
        return when (file) {
            "sonora_playback_settings" -> when (key) {
                "playerTheme" -> value.string().also { require(it == "Reel" || PlayerTheme.entries.any { t -> t.name == it }) }
                "lockscreenTheme" -> LockscreenTheme.valueOf(value.string()).name
                "renderProfile" -> value.string().also { require(it in setOf("Ultra", "Balanced", "Performance")) }
                "preferredBackend" -> OutputBackend.valueOf(value.string()).name
                "offlineShuffleMode" -> OfflineShuffleMode.valueOf(value.string()).name
                "animationSpeed" -> value.jsonPrimitive.let { require(!it.isString); it.float }
                    .also { require(it in listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)) }
                else -> value.flag()
            }
            "sonora_display" -> if (key == "requested_hz") value.integer(0L..1000L).toInt() else value.flag()
            "audio_devices" -> {
                HardwareDeviceClass.valueOf(key.substringBefore('/'))
                require(key.substringBeforeLast('/').contains('/') && key.length <= 512)
                when (key.substringAfterLast('/')) {
                    "backend" -> OutputBackend.valueOf(value.string()).name
                    else -> value.flag()
                }
            }
            "lyrics" -> when (key.substringBefore(':')) {
                "readingMode" -> value.string().also { require(it in setOf("Original", "Furigana", "Romaji")) }
                "delay" -> value.integer(-120000L..120000L).toInt()
                "stretch" -> value.integer(500L..2000L).toInt()
                "durationDeltaMs" -> value.integer(-86400000L..86400000L)
                else -> value.flag()
            }
            else -> error("Unsupported settings group")
        }
    }
}

internal fun LocalBackup.encode(): String {
    require(!legacy)
    BackupPreferences.requireGroups(preferences.keys)
    val settings = BackupPreferences.files.associateWith { file ->
        preferences.getValue(file).filterKeys { !BackupPreferences.knownLegacy(file, it) }.mapValues { (key, value) ->
            value.primitive().also { BackupPreferences.validate(file, key, it) }
        }
    }
    return buildJsonObject {
        put("format", FORMAT); put("version", 2); put("createdAt", createdAt)
        putJsonArray("history") { history.forEach { row -> addJsonObject {
            put("trackId", row.trackId); put("playCount", row.playCount)
            put("totalListenedMs", row.totalListenedMs); put("lastPlayedAt", row.lastPlayedAt)
        } } }
        putJsonArray("playlists") { playlists.forEach { row -> addJsonObject {
            put("id", row.id); put("name", row.name); put("pinned", row.pinned)
            put("coverUrl", row.coverUrl); put("origin", row.origin)
        } } }
        putJsonArray("playlistTracks") { playlistTracks.forEach { row -> addJsonObject {
            put("playlistId", row.playlistId); put("trackId", row.trackId); put("position", row.position)
        } } }
        putJsonArray("favorites") { favorites.forEach { id -> addJsonObject { put("trackId", id) } } }
        putJsonArray("playbackEvents") { events.forEach { row -> addJsonObject {
            put("eventId", row.eventId); put("trackId", row.trackId); put("playedAtEpochMs", row.playedAtEpochMs)
            put("listenedDurationMs", row.listenedDurationMs); put("hourOfDay", row.hourOfDay); put("dateKey", row.dateKey)
            put("title", row.title); put("artist", row.artist); put("album", row.album)
            put("genre", row.genre); put("artworkUri", row.artworkUri)
        } } }
        putJsonObject("settings") { settings.forEach { (file, entries) ->
            putJsonObject(file) { entries.forEach { (key, value) -> put(key, value) } }
        } }
        putJsonArray("lyrics") { lyrics.forEach { row -> addJsonObject {
            put("trackId", row.trackId); put("sourceId", row.sourceId); put("raw", row.raw); put("offsetMs", row.offsetMs)
        } } }
    }.toString()
}

/** Decode immutable rows before offering confirmation. No URI is read a second time on restore. */
internal fun decodeBackup(text: String): LocalBackup {
    val root = Json.parseToJsonElement(text).jsonObject
    require(root.getValue("format").string() == FORMAT)
    val legacy = root.getValue("version").integer(1L..2L) == 1L
    val required = setOf("format", "version", "createdAt", "history", "playlists", "playlistTracks", "favorites", "playbackEvents")
    require(root.keys == if (legacy) required else required + setOf("settings", "lyrics"))
    val timestamp = 0L..253402300799999L
    val history = root.rows("history", PlayHistoryEntity::trackId) {
        PlayHistoryEntity(id("trackId"), getValue("playCount").integer(0L..Int.MAX_VALUE.toLong()),
            getValue("totalListenedMs").integer(timestamp), getValue("lastPlayedAt").integer(timestamp))
    }
    val playlists = root.rows("playlists", PlaylistEntity::id) {
        PlaylistEntity(id("id"), id("name"), getValue("pinned").flag(), optional("coverUrl"), optional("origin"))
    }
    val playlistIds = playlists.mapTo(HashSet()) { it.id }
    val tracks = root.rows("playlistTracks", { row: PlaylistTrackEntity -> row.playlistId to row.trackId }) {
        PlaylistTrackEntity(id("playlistId").also { require(it in playlistIds) }, id("trackId"),
            getValue("position").integer(0L..Int.MAX_VALUE.toLong()).toInt())
    }
    val favorites = root.rows("favorites", { id: String -> id }) { id("trackId") }
    val events = root.rows("playbackEvents", PlaybackHistoryEntity::eventId) {
        fun label(field: String) = if (legacy) "" else getValue(field).string()
        PlaybackHistoryEntity(id("eventId"), id("trackId"), getValue("playedAtEpochMs").integer(timestamp),
            getValue("listenedDurationMs").integer(1L..253402300799999L), getValue("hourOfDay").integer(0L..23L).toInt(),
            id("dateKey").also { LocalDate.parse(it) }, label("title"), label("artist"), label("album"),
            optional("artworkUri"), label("genre"))
    }
    val settings = if (legacy) emptyMap() else root.getValue("settings").jsonObject.let { groups ->
        BackupPreferences.requireGroups(groups.keys)
        BackupPreferences.files.associateWith { file ->
            groups.getValue(file).jsonObject.filterKeys { !BackupPreferences.knownLegacy(file, it) }
                .mapValues { (key, value) -> BackupPreferences.validate(file, key, value) }
        }
    }
    val lyrics = if (legacy) emptyList() else root.rows("lyrics", SavedLyrics::trackId) {
        require(keys == setOf("trackId", "sourceId", "raw", "offsetMs"))
        val source = optional("sourceId", 256)
        val raw = optional("raw", 1_000_000)
        if (source == null || source == "none") require(raw == null)
        else {
            require(source.startsWith("manual:") || source.startsWith("local:"))
            require(!raw.isNullOrBlank() && raw.toByteArray().size <= 1_000_000)
        }
        SavedLyrics(id("trackId"), source, raw, getValue("offsetMs").integer(-120000L..120000L))
    }
    return LocalBackup(root.getValue("createdAt").integer(timestamp), history, playlists, tracks, favorites,
        events, settings, lyrics, legacy)
}
