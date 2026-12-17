package com.sonora.addon

import android.content.Context
import android.net.Uri
import android.util.Log
import com.sonora.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * One searchable/playable row from an addon catalogue, as SONORA shows it.
 * Its [toTrack] carries an `addon://` URI that [AddonStreamResolver] turns
 * into a real stream URL at open time, per the same pattern as Qobuz/YTM.
 */
data class AddonSong(
    val configId: String,
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0,
    val artworkUrl: String? = null,
    /** What the row says it is: `FLAC`, `AAC`, … from its format/quality fields. */
    val formatHint: String = "",
    val isDolbyAtmos: Boolean = false,
) {
    fun toTrack(): Track = Track(
        id = "addon:$configId:$trackId",
        uri = "addon://$configId/${Uri.encode(trackId)}",
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        mimeType = mimeForFormat(formatHint),
        artworkUri = artworkUrl,
    )

    val formatLabel: String get() = formatHint.ifBlank { "Addon" }

    companion object {
        fun mimeForFormat(format: String): String? = when (format.lowercase(Locale.ROOT).trim()) {
            "flac" -> "audio/flac"
            "aac", "m4a", "mp4" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "opus", "ogg", "vorbis" -> "audio/ogg"
            "webm" -> "audio/webm"
            "wav" -> "audio/wav"
            "alac" -> "audio/mp4"
            else -> null
        }
    }
}

/**
 * Turns `addon://{configId}/{trackId}` tracks into openable streams through
 * the configured addon servers, and answers catalogue searches across all of
 * them. Streams play through SONORA's own playback engine like every other
 * source; only the URL minting lives here.
 */
object AddonStreamResolver {

    private const val TAG = "SonoraAddon"

    class Extracted(
        val url: String,
        val mimeType: String?,
        val formatLabel: String,
        val isLossless: Boolean,
        val headers: Map<String, String> = emptyMap(),
    )

    @Volatile private var store: AddonStore? = null
    private val clients = ConcurrentHashMap<String, AddonClient>()

    /** Search rows' own direct URLs, remembered as a fallback when `/stream` has nothing. */
    private val rowStreamUrls = ConcurrentHashMap<String, String>()

    @Synchronized
    fun ensureInit(context: Context) {
        if (store == null) store = AddonStore(context.applicationContext)
    }

    /** Drops cached clients (call after adding/removing/editing an addon). */
    fun invalidate(configId: String? = null) {
        if (configId == null) {
            clients.values.forEach { it.clearCache() }
            clients.clear()
            rowStreamUrls.clear()
        } else {
            clients.remove(configId)?.clearCache()
        }
    }

    private fun clientFor(config: AddonConfig): AddonClient {
        val key = "${config.id}:${config.pickedQuality.orEmpty()}"
        return clients.getOrPut(key) {
            AddonClient(config.baseUrl) { config.pickedQuality }
        }
    }

    suspend fun configs(context: Context): List<AddonConfig> {
        ensureInit(context)
        return withContext(Dispatchers.IO) { store!!.list() }
    }

    /** Searches every configured addon at the lossless tier; failures are skipped per-addon. */
    suspend fun searchAll(context: Context, query: String): List<AddonSong> {
        ensureInit(context)
        val configs = withContext(Dispatchers.IO) { store!!.list() }
        if (configs.isEmpty() || query.isBlank()) return emptyList()
        val out = mutableListOf<AddonSong>()
        for (config in configs) {
            val tracks = clientFor(config).search(query, AddonStream.TIER_LOSSLESS).getOrElse { failure ->
                Log.w(TAG, "${config.displayName}: search failed — ${failure.message}")
                emptyList()
            }
            tracks.filter { it.id.isNotBlank() && it.title.isNotBlank() }.forEach { track ->
                track.streamURL?.takeIf { it.isNotBlank() }?.let { rowStreamUrls[track.id] = it }
                out += AddonSong(
                    configId = config.id,
                    trackId = track.id,
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    durationMs = (track.durationSec ?: 0) * 1000L,
                    artworkUrl = track.artwork,
                    formatHint = formatHintOf(track),
                    isDolbyAtmos = track.isDolbyAtmos,
                )
            }
        }
        return out
    }

    private fun formatHintOf(track: AddonTrack): String {
        val codec = track.format.ifBlank { track.audioQuality }
        val label = when {
            Regex("""hi[-_ ]?res|24[-_ ]?bit""", RegexOption.IGNORE_CASE).containsMatchIn("${track.audioQuality} ${track.format}") ->
                codec.uppercase(Locale.ROOT).ifBlank { "HI-RES" }
            else -> codec.uppercase(Locale.ROOT)
        }
        return label.ifBlank { "ADDON" }
    }

    /**
     * Mints the stream for one addon track at the lossless tier, falling back
     * to the search row's own URL when the addon has no `/stream` answer.
     * Returns null when the addon simply does not hold the track.
     */
    suspend fun extract(context: Context, configId: String, trackId: String): Extracted? {
        ensureInit(context)
        val config = withContext(Dispatchers.IO) { store!!.find(configId) }
            ?: throw IOException("Addon is not configured anymore")
        val client = clientFor(config)
        val answer = client.stream(trackId, AddonStream.TIER_LOSSLESS).getOrElse { failure ->
            when (failure) {
                is AddonNotFound -> return rowFallback(trackId)
                is AddonException -> throw IOException(failure.message ?: "Addon stream failed")
                is AddonUnavailable -> throw IOException(failure.message ?: "Addon unavailable")
                else -> throw IOException(failure.message ?: "Addon stream failed")
            }
        }
        if (answer.isEncrypted) {
            throw IOException("This addon sent an encrypted stream, which SONORA did not ask for")
        }
        val url = answer.url.ifBlank { null } ?: run {
            Log.w(TAG, "${config.displayName}: no stream for $trackId${answer.error?.let { " — $it" }.orEmpty()}")
            return rowFallback(trackId)
        }
        return Extracted(
            url = validatedStreamUrl(url),
            mimeType = mimeOf(answer),
            formatLabel = answer.formatLabel,
            isLossless = answer.isLossless,
        )
    }

    private fun rowFallback(trackId: String): Extracted? {
        val url = rowStreamUrls[trackId]?.takeIf { it.isNotBlank() } ?: return null
        return Extracted(url = validatedStreamUrl(url), mimeType = null, formatLabel = "Addon", isLossless = false)
    }

    /** Addon responses are untrusted: only HTTP(S) audio URLs may reach the player. */
    private fun validatedStreamUrl(url: String): String {
        val scheme = Uri.parse(url).scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") throw IOException("Addon returned an unsupported stream URL")
        return url
    }

    private fun mimeOf(answer: AddonStream): String? = when (answer.transport) {
        AddonStream.DASH -> "application/dash+xml"
        AddonStream.HLS -> "application/vnd.apple.mpegURL"
        else -> answer.mimeType ?: AddonSong.mimeForFormat(answer.effectiveCodec.orEmpty())
            ?: AddonSong.mimeForFormat(answer.format)
    }
}
