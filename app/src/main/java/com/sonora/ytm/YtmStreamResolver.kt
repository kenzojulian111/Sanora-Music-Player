package com.sonora.ytm

import android.content.Context
import android.util.Log
import com.metrolist.innertubex.InnerTube
import com.sonora.BuildConfig
import com.metrolist.innertubex.InnerTubeLogger
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.extraction.generateClientPlaybackNonce
import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.innertubex.models.YouTubeLocale
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * YouTube stream extraction for SONORA through InnerTubeX: its
 * live-benchmarked client catalog, cipher tiers and the BotGuard PoToken
 * provider above. Audio extraction is cached separately from on-demand video.
 *
 * A stream InnerTubeX mints has to be fetched wearing the identity of the
 * client that minted it (googlevideo bakes `c=`/`cver=` into the URL), so
 * [Extracted.headers] travels with the URL and the playback engine dresses
 * the media request with them.
 */
object YtmStreamResolver {

    private const val TAG = "SonoraYtm"

    /** A stream InnerTubeX found, and the identity its media fetch has to wear. */
    class Extracted(
        val videoId: String,
        val url: String,
        val kbps: Int,
        val mimeType: String,
        val clientName: String,
        val profileId: String,
        val headers: Map<String, String>,
        /** Separate video stream for the same track, when the extractor found one. */
        val videoUrl: String? = null,
        val videoMimeType: String? = null,
        val videoHeight: Int? = null,
        val videoWidth: Int? = null,
        val videoCodecs: String? = null,
        val availableVideoHeights: List<Int> = emptyList(),
    )

    @Volatile private var initialized = false
    @Volatile private var store: YtmAuthStore? = null
    @Volatile private var client: YtmInnerTubeClient? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** What each minted URL was, so its fetch can be dressed and its refusal attributed. */
    private val minted = ConcurrentHashMap<String, Extracted>()

    /** Clients refused a track mid-playback, by videoId, and until when. */
    private val excluded = ConcurrentHashMap<String, ConcurrentHashMap<String, Long>>()

    /** A stream minted recently enough that re-extracting would only risk a stall. */
    private class Remembered(val extracted: Extracted, val atMs: Long)
    private val remembered = ConcurrentHashMap<String, Remembered>()

    private val http = HttpClient(OkHttp) {
        engine {
            preconfigured = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
        }
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true })
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 20_000
        }
        expectSuccess = false
    }

    private val logger = InnerTubeLogger { event ->
        // Library messages and details can contain request data.
        if (BuildConfig.DEBUG) Log.d(TAG, "InnerTubeX level=${event.level}")
    }

    private val repository = object : PlayerConfigRepository {
        override val enabled: Boolean get() = prefs != null
        override val sourceUrl: String = PLAYER_CONFIG_URL
        override val defaultSourceUrl: String = PLAYER_CONFIG_URL
        override var cachedJson: String
            get() = prefs?.getString("json", null).orEmpty()
            set(value) { prefs?.edit()?.putString("json", value)?.apply() }
        override var cachedAtMs: Long
            get() = prefs?.let { if (it.contains("cached_at_ms")) it.getLong("cached_at_ms", 0L) else 0L } ?: 0L
            set(value) { prefs?.edit()?.putLong("cached_at_ms", value)?.apply() }
        override var cachedSourceUrl: String
            get() = prefs?.getString("source_url", null).orEmpty()
            set(value) { prefs?.edit()?.putString("source_url", value)?.apply() }
        override var cachedEtag: String
            get() = prefs?.getString("etag", null).orEmpty()
            set(value) { prefs?.edit()?.putString("etag", value)?.apply() }
    }

    private val remoteStore = RemotePlayerConfigStore(http, repository, logger)
    private val cipherService = YouTubeCipherService(http, remoteStore, logger)
    private val innerTube = InnerTube(http, logger = logger)
    // InnerTube is one shared mutable client (cookie/visitorData/locale are
    // per-call fields): concurrent extractions - audio plus the background
    // video - must not interleave their per-call mutation.
    private val extractLock = Mutex()

    private var prefs: android.content.SharedPreferences? = null
    private var playerDir: File? = null

    private val extractor = InnerTubeExtractor(
        configParser = YtConfigParserImpl(http, innerTube, remoteStore, logger),
        cipherService = cipherService,
        innerTube = innerTube,
        tokenProvider = object : com.metrolist.innertubex.extraction.TokenProvider {
            override val capabilities: com.metrolist.innertubex.extraction.TokenProviderCapabilities
                get() = tokenProvider?.capabilities
                    ?: com.metrolist.innertubex.extraction.TokenProviderCapabilities(providers = emptySet(), usesWebView = false)

            override suspend fun getPoToken(
                videoId: String,
                visitorData: String,
                cookie: String?,
            ): com.metrolist.innertubex.extraction.PoTokenResult? =
                tokenProvider?.getPoToken(videoId, visitorData, cookie)

            override suspend fun close() {
                tokenProvider?.close()
            }
        },
        logger = logger,
    )

    @Volatile private var tokenProvider: com.metrolist.innertubex.extraction.TokenProvider? = null

    /**
     * Idempotent one-time setup: player-config store (plain prefs — it holds
     * censor/config JSON, never credentials), preprocessed-player cache dir,
     * and the BotGuard PoToken provider. Safe to call on every play.
     */
    @Synchronized
    fun ensureInit(context: Context) {
        if (initialized) return
        val app = context.applicationContext
        store = YtmAuthStore(app)
        client = YtmInnerTubeClient(store!!)
        prefs = app.getSharedPreferences("innertubex_player_config", Context.MODE_PRIVATE)
        playerDir = File(app.filesDir, "innertubex_players").apply { mkdirs() }
        if (tokenProvider == null) {
            val webViewSupported by lazy { runCatching { android.webkit.CookieManager.getInstance() }.isSuccess }
            val poTokens = PoTokenGenerator(
                createMinter = { PoTokenWebView.getNewPoTokenGenerator(app) },
                available = { webViewSupported },
            )
            tokenProvider = poTokens.asTokenProvider()
        }
        initialized = true
        scope.launch {
            cipherService.setPreprocessedPlayerCache(::readPlayer, ::writePlayer)
            runCatching { extractor.prewarm() }
                .onFailure { Log.w(TAG, "InnerTubeX prewarm failed: ${it::class.simpleName}") }
        }
    }

    /** Drops remembered URLs/exclusions (call on sign-in/out or profile switch). */
    fun onSessionChanged() {
        excluded.clear()
        minted.clear()
        remembered.clear()
    }

    /**
     * Authenticated playlist mutations through the shared InnerTubeX client.
     * Runs under the same extract lock as playback so per-call cookie/locale
     * mutation never interleaves with a stream extraction. The created
     * playlist is always PRIVATE: the bundled InnerTubeX create call exposes
     * no privacy parameter.
     */
    private suspend fun playlistWrite(call: suspend () -> HttpResponse): HttpResponse {
        val activeStore = checkNotNull(store) { "YtmStreamResolver not initialized" }
        val activeClient = checkNotNull(client) { "YtmStreamResolver not initialized" }
        return extractLock.withLock {
            innerTube.cookie = activeStore.activeSession()?.cookie
                ?: throw YtmWriteException(YtmWriteException.Kind.UNAUTHORIZED)
            innerTube.visitorData = activeClient.ensureVisitorData()
            innerTube.locale = YouTubeLocale(
                gl = java.util.Locale.getDefault().country.ifBlank { "US" },
                hl = java.util.Locale.getDefault().language.ifBlank { "en" },
            )
            val response = try {
                call()
            } catch (e: java.net.SocketTimeoutException) {
                throw YtmWriteException(YtmWriteException.Kind.TIMEOUT, e.message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw YtmWriteException(YtmWriteException.Kind.OFFLINE, e.message)
            }
            when (response.status.value) {
                in 200..299 -> response
                401 -> throw YtmWriteException(YtmWriteException.Kind.UNAUTHORIZED)
                403 -> throw YtmWriteException(YtmWriteException.Kind.FORBIDDEN)
                else -> throw YtmWriteException(YtmWriteException.Kind.UNCONFIRMED, "HTTP ${response.status.value}")
            }
        }
    }

    suspend fun createYtmPlaylist(title: String): String {
        val response = playlistWrite { innerTube.createPlaylist(YouTubeClient.WEB_REMIX, title) }
        return extractCreatedPlaylistId(response.bodyAsText())
            ?: throw YtmWriteException(YtmWriteException.Kind.UNCONFIRMED, "Missing playlistId in create response")
    }

    suspend fun setYtmPlaylistDescription(playlistId: String, description: String) {
        playlistWrite { innerTube.setPlaylistDescription(YouTubeClient.WEB_REMIX, playlistId, description) }
    }

    suspend fun addYtmPlaylistTrack(playlistId: String, videoId: String) {
        playlistWrite { innerTube.addToPlaylist(YouTubeClient.WEB_REMIX, playlistId, videoId) }
    }

    suspend fun deleteYtmPlaylist(playlistId: String) {
        playlistWrite { innerTube.deletePlaylist(YouTubeClient.WEB_REMIX, playlistId) }
    }

    /**
     * EJS preprocessed players, kept across processes. Solving a player from
     * scratch is the expensive step; a preprocessed one is reused per player
     * version, so only the first launch after YouTube rotates its player pays it.
     */
    private fun readPlayer(key: String): String? =
        playerDir?.let { File(it, key) }?.takeIf { it.isFile }?.readText()

    private fun writePlayer(key: String, value: String?) {
        val dir = playerDir ?: return
        val file = File(dir, key)
        if (value == null) {
            file.delete()
            return
        }
        val tmp = File(dir, "$key.tmp")
        tmp.writeText(value)
        tmp.renameTo(file)
        dir.listFiles()?.filter { !it.name.endsWith(".tmp") }?.sortedByDescending { it.lastModified() }
            ?.drop(KEPT_PLAYERS)?.forEach { it.delete() }
    }

    /**
     * @return a stream for [videoId], or null when every client InnerTubeX
     * would try is refused or excluded.
     * @throws com.metrolist.innertubex.extraction.StreamResolveException when
     *   InnerTubeX exhausted its catalog.
     */
    suspend fun extract(context: Context, videoId: String, maxKbps: Int = Int.MAX_VALUE): Extracted? =
        resolve(context, videoId, maxKbps, videoLimit = null)

    /** Return a fresh audio/video pair. The player alone owns HTTP expiry recovery. */
    suspend fun extractVideo(context: Context, videoId: String, maxHeight: Int? = null): Extracted? =
        withContext(Dispatchers.IO) {
            resolvePlayableVideo(maxHeight, ::hardwareVideoSupported) { limit ->
                resolve(context, videoId, Int.MAX_VALUE, videoLimit = limit)
            }
        }

    private suspend fun resolve(context: Context, videoId: String, maxKbps: Int, videoLimit: Int?): Extracted? {
        ensureInit(context)
        val activeStore = checkNotNull(store) { "YtmStreamResolver not initialized" }
        val activeClient = checkNotNull(client) { "YtmStreamResolver not initialized" }
        return extractLock.withLock {
        // A stream minted moments ago is still valid: re-extracting on every
        // seek/reopen costs seconds and can fail entirely, leaving playback
        // buffering. Reuse it briefly; a refused URL is dropped below.
        val cacheKey = "$videoId:${maxKbps <= LOW_KBPS}"
        remembered[cacheKey]?.takeIf { videoLimit == null && System.currentTimeMillis() - it.atMs < REUSE_MS }?.let { cached ->
            val extracted = cached.extracted
            Log.i(TAG, "reuse stream $cacheKey age=${System.currentTimeMillis() - cached.atMs}ms client=${extracted.clientName}")
            // Re-register so headersFor(url) keeps resolving after minted was trimmed.
            if (minted.size >= MAX_REMEMBERED) minted.clear()
            minted[extracted.url] = extracted
            extracted.videoUrl?.let { minted[it] = extracted }
            return@withLock extracted
        }
        innerTube.cookie = activeStore.activeSession()?.cookie
        innerTube.visitorData = activeClient.ensureVisitorData()
        innerTube.locale = YouTubeLocale(
            gl = java.util.Locale.getDefault().country.ifBlank { "US" },
            hl = java.util.Locale.getDefault().language.ifBlank { "en" },
        )
        var refusedAttempts = 0
        while (true) {
            val stream = extractor.extract(
                videoId = videoId,
                hints = ContentHints(wantVideo = videoLimit != null, maxVideoHeight = videoLimit)
                    .withStreamCapabilities(allowHls = false, allowSabr = false, allowBoundedRange = true, allowProgressive = false),
                excludedClients = excludedFor(videoId),
                audioQuality = if (maxKbps <= LOW_KBPS) AudioQuality.LOW else AudioQuality.AUTO,
                clientPlaybackNonce = generateClientPlaybackNonce(),
            ) ?: return@withLock null
            currentCoroutineContext().ensureActive()
            check(stream.sabrBootstrap == null) { "SABR is not supported by this playback engine" }
            if (videoLimit != null && (stream.videoId != videoId || stream.videoUrl.isNullOrBlank())) return@withLock null
            val mime = stream.mimeType.orEmpty()
            val extracted = Extracted(
                videoId = videoId,
                url = stream.audioUrl,
                kbps = (stream.bitrate ?: 0) / 1000,
                mimeType = if (stream.codecs.isNullOrBlank()) mime else "$mime; codecs=\"${stream.codecs}\"",
                clientName = stream.clientName,
                profileId = stream.profileId,
                headers = stream.headers,
                videoUrl = stream.videoUrl?.takeIf { it.isNotBlank() },
                videoMimeType = stream.videoMimeType?.substringBefore(';')?.trim()?.takeIf { it.isNotEmpty() },
                videoHeight = stream.videoHeight?.takeIf { it > 0 },
                videoWidth = stream.videoWidth?.takeIf { it > 0 },
                videoCodecs = stream.videoCodecs,
                availableVideoHeights = videoHeights(stream.availableVideoHeights, stream.videoHeight),
            )
            registerMinted(extracted)
            if (videoLimit != null) return@withLock extracted
            // A URL the server refuses would only stall the engine: exclude the
            // client that minted it and mint again from another one.
            val code = probeStream(extracted)
            if (code != null && code in REFUSED_CODES) {
                if (refusedAttempts < MAX_REFUSED_RETRIES) {
                    refusedAttempts++
                    Log.w(TAG, "minted stream refused (HTTP $code, client=${stream.profileId}); retrying with it excluded")
                    onRefused(extracted.url)
                    continue
                }
                Log.w(TAG, "minted stream still refused (HTTP $code, client=${stream.profileId})")
                throw java.io.IOException("YouTube Music stream refused (HTTP $code)")
            }
            Log.i(TAG, "extract ${stream.videoId}: audio=${extracted.kbps}kbps client=${stream.profileId} probe=${code ?: "unreachable"} videoHeight=${stream.videoHeight}")
            remembered[cacheKey] = Remembered(extracted, System.currentTimeMillis())
            return@withLock extracted
        }
        @Suppress("UNREACHABLE_CODE")
        return@withLock null
        }
    }

    private fun registerMinted(extracted: Extracted) {
        if (minted.size >= MAX_REMEMBERED) minted.clear()
        minted[extracted.url] = extracted
        extracted.videoUrl?.let { minted[it] = extracted }
    }

    private val probeHttp by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    /**
     * HTTP status of a two-byte ranged GET with the stream's own headers, or
     * null when the network itself failed (then the URL is not blamed).
     */
    private suspend fun probeStream(extracted: Extracted): Int? = withContext(Dispatchers.IO) {
        try {
            val builder = okhttp3.Request.Builder()
                .url(extracted.url)
                .header("Range", "bytes=0-1")
            for ((name, value) in extracted.headers) {
                if (!name.equals("Range", ignoreCase = true) && !name.equals("Content-Length", ignoreCase = true)) {
                    builder.header(name, value)
                }
            }
            probeHttp.newCall(builder.build()).execute().use { it.code }
        } catch (e: java.io.IOException) {
            Log.w(TAG, "stream probe failed: ${e::class.simpleName}")
            null
        }
    }

    /** Headers the media fetch for [url] must carry, when InnerTubeX minted it. */
    fun headersFor(url: String): Map<String, String>? = minted[url]?.headers

    /**
     * googlevideo refused [url] mid-playback. Excludes that client profile
     * for the track for a while, so the next attempt mints from another.
     *
     * @return the videoId it was minted for, or null when not minted here.
     */
    fun onRefused(url: String): String? {
        val refused = minted.remove(url) ?: return null
        // The URL is dead: never hand it out from the reuse cache again.
        remembered.filterValues { it.extracted.url == url || it.extracted.videoUrl == url }
            .keys.forEach(remembered::remove)
        excluded.getOrPut(refused.videoId) { ConcurrentHashMap() }[refused.profileId] =
            System.currentTimeMillis() + EXCLUDE_MS
        scope.launch { runCatching { cipherService.refreshAfterStreamRejection() } }
        return refused.videoId
    }

    /**
     * Drops every remembered stream for [videoId]. Called when playback of that
     * track failed: a cached URL that just failed must never be handed to the
     * retry (it would keep failing until the reuse window expires).
     */
    fun forget(videoId: String) {
        val prefix = "$videoId:"
        remembered.keys.filter { it.startsWith(prefix) }.forEach(remembered::remove)
        minted.keys.filter { minted[it]?.videoId == videoId }.forEach(minted::remove)
    }

    private fun excludedFor(videoId: String): Set<String> {
        val entries = excluded[videoId] ?: return emptySet()
        val now = System.currentTimeMillis()
        entries.entries.removeAll { it.value <= now }
        return entries.keys.toSet()
    }

    private const val PLAYER_CONFIG_URL =
        "https://raw.githubusercontent.com/ZemerTeam/zemer-cipher/master/library/src/main/assets/player_configs.json"
    private const val LOW_KBPS = 64
    private const val EXCLUDE_MS = 10 * 60 * 1000L
    private const val MAX_REMEMBERED = 64
    private const val KEPT_PLAYERS = 3
    /** HTTP answers that mean this stream URL is dead, not unlucky. */
    private val REFUSED_CODES = setOf(401, 403, 410)
    /** Re-mints before giving up: each one excludes the refusing client. */
    private const val MAX_REFUSED_RETRIES = 2
    /** How long a minted stream may be reused before extracting again. */
    private const val REUSE_MS = 10 * 60 * 1000L
}

/** Typed failure for authenticated YTM playlist writes; mapped to UI errors by callers. */
internal class YtmWriteException(val kind: Kind, message: String? = null) : Exception(message) {
    enum class Kind { UNAUTHORIZED, FORBIDDEN, OFFLINE, TIMEOUT, UNCONFIRMED }
}

internal fun extractCreatedPlaylistId(body: String): String? =
    Regex(""""playlistId"\s*:\s*"([^"]+)"""").find(body)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
