package com.sonora.data

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.sonora.ytm.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class LibraryRefreshGate {
    private var lastRevision: Long? = null
    private var nextVisitMs = 0L

    fun begin(revision: Long, nowMs: Long, running: Boolean, force: Boolean): Boolean {
        if (revision == lastRevision && (running || (!force && nowMs < nextVisitMs))) return false
        lastRevision = revision
        nextVisitMs = nowMs + 90_000L
        return true
    }
}

internal class YtmPlaylistRepository(
    private val dao: AppCacheDao, private val activeAccount: () -> String?,
    private val browse: suspend (String) -> JsonObject,
    private val continuation: suspend (String) -> JsonObject,
) {
    constructor(dao: AppCacheDao, store: YtmAuthStore, client: YtmInnerTubeClient) : this(dao,
        { store.activeSession()?.takeIf { YtmAuthStore.hasApiSid(it.cookie) }
            ?.let { it.accountId + ":" + (it.activeProfileId ?: it.activeProfile?.profileId.orEmpty()) } },
        { client.browse(it) }, { client.browseContinuation(it) })

    fun accountKey(): String? = activeAccount()

    private fun requireAccount(key: String) {
        check(accountKey() == key) { "YouTube Music account changed." }
    }

    private fun JsonElement.hasRenderer(names: Set<String>): Boolean = when (this) {
        is JsonObject -> entrySet().any { (key, child) -> key in names || child.hasRenderer(names) }
        is JsonArray -> any { it.hasRenderer(names) }
        else -> false
    }

    private fun requirePage(response: JsonObject) {
        val loggedOut = response.getAsJsonObject("responseContext")?.getAsJsonObject("mainAppWebResponseContext")
            ?.get("loggedOut")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
        check(!loggedOut && !response.has("error") && (response.getAsJsonArray("alerts")?.size() ?: 0) == 0 &&
            !response.hasRenderer(setOf("messageRenderer", "alertRenderer", "signInPromoRenderer", "backgroundPromoRenderer")) &&
            (response.has("contents") || response.has("continuationContents") ||
            response.has("onResponseReceivedActions") || response.has("onResponseReceivedCommands"))) {
            "YouTube Music did not return your library. Check your connection or sign in again."
        }
    }

    // A parser returning zero rows is not evidence that the user emptied a playlist.
    // Only accept a real empty array in the expected shelf, including a final page.
    private fun requireCompletePage(response: JsonObject, library: Boolean, nextPage: Boolean,
                                    hasRows: Boolean, token: String?) {
        val error = "YouTube Music returned an incomplete list. Saved data kept. Try refreshing again."
        if (token == null) {
            check(!response.hasRenderer(setOf("continuationItemRenderer", "nextContinuationData"))) { error }
        } else check(token.isNotBlank()) { error }
        if (hasRows) return
        val shelves = when {
            nextPage && library -> listOf("gridContinuation", "musicGridContinuation", "musicShelfContinuation", "appendContinuationItemsAction")
            nextPage -> listOf("musicPlaylistShelfContinuation", "musicShelfContinuation", "appendContinuationItemsAction")
            library -> listOf("gridRenderer", "musicGridRenderer", "musicShelfRenderer")
            else -> listOf("musicPlaylistShelfRenderer", "musicShelfRenderer")
        }
        val lists = shelves.flatMap { name ->
            val key = when (name) {
                "appendContinuationItemsAction" -> "continuationItems"
                "gridRenderer", "musicGridRenderer", "gridContinuation", "musicGridContinuation" -> "items"
                else -> "contents"
            }
            YtmParser.collectRenderers(response, name).map { it.get(key) as? JsonArray }
        }
        check(token == null && lists.isNotEmpty() && lists.all { it?.size() == 0 }) { error }
    }

    suspend fun cached(key: String) = dao.playlists(key)
    suspend fun cachedSongs(key: String, id: String): List<YtmSong> =
        dao.playlist(key, id)?.songsJson?.let(::decode).orEmpty()

    suspend fun refresh(key: String): List<YtmPlaylistCache> {
        requireAccount(key)
        var landing = false
        var response = try { browse("FEmusic_liked_playlists") }
        catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (_: Exception) {
            requireAccount(key)
            landing = true
            browse("FEmusic_library_landing")
        }
        val cards = linkedMapOf<String, YtmShelfItem>()
        val seen = mutableSetOf<String>()
        while (true) {
            currentCoroutineContext().ensureActive(); requireAccount(key)
            requirePage(response)
            val page = YtmParser.libraryCards(response).filter { it.browseId?.startsWith("VL") == true }
            val token = YtmParser.continuationToken(response)
            requireCompletePage(response, true, seen.isNotEmpty(), page.isNotEmpty(), token)
            page.forEach { cards[it.browseId!!] = it }
            if (token == null) break
            check(seen.add(token) && seen.size <= 200) { "YouTube Music playlist refresh was incomplete. Cached playlists kept." }
            response = continuation(token)
        }
        val rows = cards.values.filter { it.browseId != "VLLM" }.map {
            YtmPlaylistCache(key, it.browseId!!, it.title, it.artworkUrl, it.subtitle,
                playlistTrackCount(it.subtitle), updatedAt = System.currentTimeMillis())
        }
        requireAccount(key)
        // The general landing page can show just a preview. Never let it prune saved playlists.
        if (landing) {
            check(rows.isNotEmpty() && dao.playlists(key).all { it.browseId == "VLLM" || it.browseId in cards }) {
                "YouTube Music returned only a library preview. Saved playlists kept."
            }
            requireAccount(key)
        }
        dao.replacePlaylists(key, rows)
        return dao.playlists(key)
    }

    suspend fun loadSongs(key: String, id: String): List<YtmSong> {
        requireAccount(key)
        var response = if (id == "VLLM") {
            try { browse("VLLM") }
            catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: Exception) { requireAccount(key); browse("FEmusic_liked_songs") }
        } else browse(id)
        val title = YtmParser.browseTitle(response)
        val songs = linkedMapOf<String, YtmSong>()
        val seen = mutableSetOf<String>()
        while (true) {
            currentCoroutineContext().ensureActive(); requireAccount(key)
            requirePage(response)
            // Ignore adjacent Suggestions shelves, even when the user's own shelf is empty.
            val shelf = if (seen.isEmpty()) "musicPlaylistShelfRenderer" else "musicPlaylistShelfContinuation"
            val scope = YtmParser.collectRenderers(response, shelf).firstOrNull()?.let { JsonObject().apply { add(shelf, it) } } ?: response
            val page = YtmParser.parsePlaylistPage(scope)
            requireCompletePage(scope, false, seen.isNotEmpty(), page.songs.isNotEmpty(), page.continuation)
            page.songs.forEach { songs[it.videoId] = it }
            val token = page.continuation ?: break
            check(seen.add(token) && seen.size <= 200) { "Playlist loading was incomplete. Cached tracks kept." }
            response = continuation(token)
        }
        val previous = dao.playlist(key, id)
        val row = previous ?: YtmPlaylistCache(key, id, title.ifBlank { if (id == "VLLM") "Liked Music" else "YouTube Music playlist" },
            songs.values.firstOrNull()?.artworkUrl, "YouTube Music", null)
        requireAccount(key)
        dao.putPlaylist(row.copy(songsJson = Gson().toJson(songs.values.toList()), trackCount = songs.size, updatedAt = System.currentTimeMillis()))
        return songs.values.toList()
    }

    internal fun decode(json: String): List<YtmSong> = runCatching {
        Gson().fromJson(json, Array<YtmSong>::class.java).toList()
    }.getOrDefault(emptyList())
}

/** Unknown / abbreviated counts stay unknown instead of becoming an invented zero. */
internal fun playlistTrackCount(subtitle: String): Int? =
    Regex("""(?i)(?:^|[^0-9A-Za-z.,])([0-9]+(?:[, ][0-9]{3})*) +(?:songs?|tracks?|lagu)(?:$|[^A-Za-z])""")
        .find(subtitle)?.groupValues?.get(1)?.filter { it.isDigit() }?.toIntOrNull()
