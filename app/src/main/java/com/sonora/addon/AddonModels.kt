package com.sonora.addon

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.util.Locale

/**
 * The wire shapes of the addon protocol SONORA speaks — the same protocol
 * BitChord/ReChord add-ons use: an ordinary HTTP server answering
 * `/manifest.json`, `/search?q=` and `/stream/{id}` with JSON. Nothing is
 * ever executed on this side.
 *
 * Parsed leniently with Gson: unknown keys are ignored, so an addon that
 * publishes more than this (video renditions, chapters, ISRCs) is fine.
 */

// ── Manifest ─────────────────────────────────────────────────────────────

data class AddonSettingOption(val value: String?, val label: String?)

data class AddonSetting(
    val key: String = "",
    val defaultValue: String? = null,
    val options: List<AddonSettingOption> = emptyList(),
)

data class AddonQualityOption(val value: String, val label: String)

data class AddonManifest(
    val id: String = "",
    val name: String = "",
    val version: String = "",
    val resources: List<String> = emptyList(),
    val settings: List<AddonSetting> = emptyList(),
    val allowDownloads: Boolean = true,
    val requiresLosslessOutput: Boolean = false,
    val requiresBitChordAuth: Boolean = false,
) {
    fun declares(resource: String): Boolean =
        resources.any { it.equals(resource, ignoreCase = true) }

    /** Only `search` is required, and only when the addon declared anything. */
    val isPlayable: Boolean get() = resources.isEmpty() || declares("search")

    val displayName: String get() = name.ifBlank { id }

    /** The renditions the listener can choose between, from a declared `quality` select. */
    val qualityOptions: List<AddonQualityOption>
        get() = settings.firstOrNull { it.key == AddonClient.QUALITY_KEY }
            ?.options.orEmpty()
            .mapNotNull { option ->
                val value = option.value ?: return@mapNotNull null
                AddonQualityOption(value, option.label ?: value)
            }
            .distinctBy { it.value }
            .takeIf { it.size > 1 }
            .orEmpty()

    companion object {
        fun fromJson(obj: JsonObject): AddonManifest = AddonManifest(
            id = obj.s("id").orEmpty(),
            name = obj.s("name").orEmpty(),
            version = obj.s("version").orEmpty(),
            resources = obj.getAsJsonArray("resources")?.mapNotNull {
                if (it.isJsonPrimitive && it.asJsonPrimitive.isString) it.asString else null
            }.orEmpty(),
            settings = obj.getAsJsonArray("settings")?.mapNotNull { element ->
                val setting = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                AddonSetting(
                    key = setting.s("key").orEmpty(),
                    defaultValue = setting.get("default")?.asQueryValue(),
                    options = setting.getAsJsonArray("options")?.mapNotNull { optionElement ->
                        val option = optionElement.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                        AddonSettingOption(
                            value = option.get("value")?.asQueryValue(),
                            label = option.get("label")?.asQueryValue(),
                        )
                    }.orEmpty(),
                )
            }.orEmpty(),
            allowDownloads = obj.get("allowDownloads").asFlag() ?: true,
            requiresLosslessOutput = obj.get("checkValidLossless").asFlag() ?: false,
            requiresBitChordAuth = obj.get("bitchordAuth").asFlag() ?: false,
        )
    }
}

// ── Search ───────────────────────────────────────────────────────────────

data class AddonTrack(
    val id: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    /** Seconds. */
    val durationSec: Int? = null,
    val artworkURL: String? = null,
    val albumArtworkURL: String? = null,
    /** `mp3`, `flac`, `aac`, `m4a` — what the row is, when the addon says. */
    val format: String = "",
    val audioQuality: String = "",
    val audioMode: String? = null,
    val audioModes: List<String> = emptyList(),
    val atmos: Boolean? = null,
    /** A stream URL for the row itself; the `/stream` call may be skipped. */
    val streamURL: String? = null,
) {
    val artwork: String? get() = artworkURL?.ifBlank { null } ?: albumArtworkURL?.ifBlank { null }

    val isDolbyAtmos: Boolean
        get() = atmos == true || ATMOS_HINT.containsMatchIn(
            "$audioQuality ${audioMode.orEmpty()} ${audioModes.joinToString(" ")} $format",
        )

    /** Whether the row names the hi-res tier — `HI_RES_LOSSLESS`, `hires-96`, `24-bit`. */
    val isHiRes: Boolean get() = HI_RES_HINT.containsMatchIn("$audioQuality $format")

    companion object {
        fun fromJson(obj: JsonObject): AddonTrack = AddonTrack(
            id = obj.s("id").orEmpty(),
            title = obj.s("title").orEmpty(),
            artist = obj.s("artist").orEmpty(),
            album = obj.s("album").orEmpty(),
            durationSec = obj.get("duration")?.takeIf { it.isJsonPrimitive }?.asDouble
                ?.takeIf { it > 0 }?.toInt(),
            artworkURL = obj.s("artworkURL"),
            albumArtworkURL = obj.s("albumArtworkURL"),
            format = obj.s("format").orEmpty(),
            audioQuality = obj.s("audioQuality").orEmpty(),
            audioMode = obj.s("audioMode"),
            audioModes = obj.getAsJsonArray("audioModes")?.mapNotNull {
                if (it.isJsonPrimitive && it.asJsonPrimitive.isString) it.asString else null
            }.orEmpty(),
            atmos = obj.get("atmos")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }
                ?.asBoolean,
            streamURL = obj.s("streamURL"),
        )
    }
}

// ── Stream ───────────────────────────────────────────────────────────────

data class AddonStream(
    val url: String = "",
    val format: String = "",
    val quality: String = "",
    val streamQuality: String = "",
    val audioQuality: String = "",
    val codec: String? = null,
    val container: String? = null,
    /** `none`, `hls` or `dash` — what the URL points at. */
    val manifest: String? = null,
    val mediaType: String? = null,
    val mimeType: String? = null,
    /** `false`, or the name of a DRM scheme. Anything but false is refused. */
    val encrypted: JsonElement? = null,
    val sampleRate: Double? = null,
    val bitDepth: Double? = null,
    val bitrate: Double? = null,
    val audioMode: String? = null,
    val audioModes: List<String> = emptyList(),
    val error: String? = null,
) {
    val statedCodec: String?
        get() = codec?.ifBlank { null }?.lowercase(Locale.ROOT)

    val statedContainer: String?
        get() = container?.ifBlank { null }?.lowercase(Locale.ROOT)

    /** Every free-text quality field at once, for the label readers to scan. */
    val qualityText: String get() = "$quality $streamQuality $audioQuality $format"

    val isEncrypted: Boolean
        get() {
            val element = encrypted?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: return false
            if (element.isBoolean) return element.asBoolean
            val content = if (element.isString) element.asString else return false
            return content.isNotBlank() &&
                !content.equals("false", ignoreCase = true) &&
                !content.equals("none", ignoreCase = true)
        }

    /**
     * The transport the addon declares, normalised, or null when it says the
     * URL is the audio itself — or says nothing at all. `format` is consulted
     * last: some addons state only `"format": "dash"` for a manifest URL.
     */
    val transport: String?
        get() {
            val stated = manifest?.ifBlank { null }
                ?: mediaType?.ifBlank { null }
                ?: format.ifBlank { null }
                ?: return null
            return when (stated.lowercase(Locale.ROOT)) {
                "hls", "m3u8", "application/x-mpegurl", "application/vnd.apple.mpegurl" -> HLS
                "dash", "mpd", "application/dash+xml" -> DASH
                else -> null
            }
        }

    val sampleRateHz: Int?
        get() = sampleRate?.takeIf { it > 0 }?.let {
            if (it < 1000) (it * 1000).toInt() else it.toInt()
        } ?: KHZ_LABEL.find(qualityText)?.groupValues?.get(1)?.toDoubleOrNull()
            ?.takeIf { it > 0 }?.let { (it * 1000).toInt() }

    val bits: Int?
        get() = bitDepth?.takeIf { it > 0 }?.toInt()
            ?: BIT_DEPTH_LABEL.find(qualityText)?.groupValues?.get(1)?.toIntOrNull()
                ?.takeIf { it in 8..32 }

    /** The bitrate in kbps, whichever unit the addon used. */
    val kbps: Int?
        get() = bitrate?.takeIf { it > 0 }?.let { if (it > 3_000) (it / 1000).toInt() else it.toInt() }
            ?: KBPS_LABEL.find(qualityText)?.groupValues?.get(1)?.toIntOrNull()

    val isDolbyAtmos: Boolean
        get() = ATMOS_HINT.containsMatchIn(
            "$qualityText ${audioMode.orEmpty()} ${audioModes.joinToString(" ")} ${statedCodec.orEmpty()}",
        )

    /** The codec that best describes what is really on the end of the URL. */
    val effectiveCodec: String?
        get() = statedCodec?.takeIf { it in AUDIO_CODECS }
            ?: statedContainer?.takeIf { it in SELF_DESCRIBING_CONTAINERS }
            ?: mimeType?.substringAfterLast('/')?.substringBefore(';')?.trim()
                ?.lowercase(Locale.ROOT)?.takeIf { it in AUDIO_CODECS }
            ?: if (isDolbyAtmos) {
                "eac3-joc"
            } else if (qualityTierOf(qualityText) == TIER_LOSSLESS) {
                "flac"
            } else {
                url.substringBefore('?').substringAfterLast('.')
                    .lowercase(Locale.ROOT).takeIf { it in AUDIO_CODECS }
            }

    val isLossless: Boolean
        get() = effectiveCodec?.lowercase(Locale.ROOT) in LOSSLESS_CODECS ||
            (effectiveCodec == null && qualityTierOf(qualityText) == TIER_LOSSLESS)

    /** Short human label for badges: `FLAC`, `FLAC 24-bit/96kHz`, `AAC 320 kbps`, … */
    val formatLabel: String
        get() {
            val codec = effectiveCodec?.uppercase(Locale.ROOT)
            val parts = mutableListOf<String>()
            if (!codec.isNullOrBlank()) parts += codec
            bits?.let { parts += "$it-bit" }
            sampleRateHz?.let { parts += "${it / 1000}kHz" }
            kbps?.takeIf { effectiveCodec !in LOSSLESS_CODECS }?.let { parts += "$it kbps" }
            return parts.joinToString(" · ").ifBlank { qualityText.trim().take(28) }
        }

    companion object {
        const val HLS = "hls"
        const val DASH = "dash"

        const val TIER_LOSSLESS = "LOSSLESS"
        const val TIER_HIGH = "HIGH"
        const val TIER_LOW = "LOW"

        val LOSSLESS_CODECS = setOf("flac", "alac", "wav", "aiff")

        val SELF_DESCRIBING_CONTAINERS = setOf("flac", "wav", "mp3", "aiff")

        val AUDIO_CODECS = setOf(
            "flac", "alac", "wav", "aiff", "mp3", "aac", "he-aac", "m4a", "mp4",
            "ogg", "opus", "vorbis", "webm", "eac3-joc", "ec3-joc",
        )

        fun fromJson(obj: JsonObject): AddonStream = AddonStream(
            url = obj.s("url").orEmpty(),
            format = obj.s("format").orEmpty(),
            quality = obj.s("quality").orEmpty(),
            streamQuality = obj.s("streamQuality").orEmpty(),
            audioQuality = obj.s("audioQuality").orEmpty(),
            codec = obj.s("codec") ?: obj.s("fileCodec"),
            container = obj.s("container") ?: obj.s("containerFormat"),
            manifest = obj.s("manifest"),
            mediaType = obj.s("mediaType"),
            mimeType = obj.s("mimeType"),
            encrypted = obj.get("encrypted"),
            sampleRate = obj.get("sampleRate")?.takeIf { it.isJsonPrimitive }?.asDouble,
            bitDepth = obj.get("bitDepth")?.takeIf { it.isJsonPrimitive }?.asDouble,
            bitrate = obj.get("bitrate")?.takeIf { it.isJsonPrimitive }?.asDouble,
            audioMode = obj.s("audioMode"),
            audioModes = obj.getAsJsonArray("audioModes")?.mapNotNull {
                if (it.isJsonPrimitive && it.asJsonPrimitive.isString) it.asString else null
            }.orEmpty(),
            error = obj.s("error"),
        )

        private val KBPS_LABEL = Regex("""(\d{2,4})\s*kbps""", RegexOption.IGNORE_CASE)
        private val KHZ_LABEL = Regex("""([\d.]+)\s*kHz""", RegexOption.IGNORE_CASE)
        private val BIT_DEPTH_LABEL = Regex("""(\d{1,2})\s*-?\s*bit""", RegexOption.IGNORE_CASE)
    }
}

/** Quality tier named by a free-text label, as the reference reads it. */
fun qualityTierOf(text: String): String = when {
    LOSSLESS_HINT.containsMatchIn(text) -> AddonStream.TIER_LOSSLESS
    Regex("""\b(320|256)\s*kbps\b|high""", RegexOption.IGNORE_CASE).containsMatchIn(text) -> AddonStream.TIER_HIGH
    else -> AddonStream.TIER_LOW
}

private val LOSSLESS_HINT = Regex("""lossless|flac|alac|hi[-_ ]?res""", RegexOption.IGNORE_CASE)
private val HI_RES_HINT = Regex("""hi[-_ ]?res|24[-_ ]?bit""", RegexOption.IGNORE_CASE)
private val ATMOS_HINT = Regex("""atmos|dolby|eac3[_-]?joc|ec-?3""", RegexOption.IGNORE_CASE)

// ── Tiny JSON helpers ────────────────────────────────────────────────────

internal fun JsonObject?.s(key: String): String? {
    val element = this?.get(key) ?: return null
    return if (element.isJsonPrimitive && element.asJsonPrimitive.isString) element.asString else null
}

/** A JSON scalar as the string that would go in a query parameter. */
internal fun JsonElement?.asQueryValue(): String? {
    if (this == null || isJsonNull) return null
    val primitive = takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: return null
    return if (primitive.isString) primitive.asString.ifBlank { null }
    else primitive.toString().ifBlank { null }
}

/** A manifest switch, however the addon wrote it; null means "use the default". */
internal fun JsonElement?.asFlag(): Boolean? {
    val primitive = this?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: return null
    if (primitive.isBoolean) return primitive.asBoolean
    val content = if (primitive.isString) primitive.asString else primitive.toString()
    return when (content.trim().lowercase(Locale.ROOT)) {
        "1", "true", "yes", "on" -> true
        "0", "false", "no", "off" -> false
        else -> content.toDoubleOrNull()?.let { it != 0.0 }
    }
}
