package com.sonora.player

import com.sonora.data.Track
import com.sonora.ytm.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.TimeUnit

internal const val RADIO_BATCH = 2
internal fun nextMoods(pending: List<Mood>, initial: Boolean, nearEnd: Boolean) =
    if (initial || nearEnd) pending.take(RADIO_BATCH) else emptyList()

internal data class RadioPage(
    val account: String? = null,
    val feed: RadioFeed = RadioFeed(),
    val pending: List<Mood> = emptyList(),
    val fetching: Set<Mood> = emptySet(),
    val errors: Set<Mood> = emptySet(),
    val offline: Boolean = false,
    val loading: Boolean = false,
    val loadedAt: Long = 0,
)

internal class RadioGate {
    private val limit = Semaphore(RADIO_BATCH)
    suspend fun <T> request(block: suspend () -> T): T? = limit.withPermit {
        try { withTimeoutOrNull(14_000) { block() } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
    }
}

/** One active identity. Screens own requests, the ViewModel retains successful results. */
class RadioRepository internal constructor(private val client: YtmInnerTubeClient, private val currentKey: () -> String?) {
    private val mutable = MutableStateFlow(RadioPage())
    internal val page = mutable.asStateFlow()
    private val gate = RadioGate()
    private val started = MutableStateFlow<Pair<String, Set<String>>?>(null)
    internal val lastMix = started.asStateFlow()
    internal fun markPlayed(mix: Mix, tracks: List<Track>) {
        if (tracks.isNotEmpty()) started.value = mix.key to tracks.mapTo(hashSetOf()) { it.id }
    }
    private val ttl = TimeUnit.MINUTES.toNanos(8)
    private val cache = linkedMapOf<String, Pair<Long, List<Track>>>()
    @Volatile private var home: RadioPage? = null

    internal fun seed(account: String, feed: RadioFeed) {
        home = RadioPage(account, feed, loadedAt = System.nanoTime())
    }
    internal fun reset() {
        home = null
        started.value = null
        mutable.value = RadioPage()
        synchronized(cache) { cache.clear() }
    }
    private suspend fun <T> request(key: String, block: suspend () -> T) = withContext(Dispatchers.IO) {
        gate.request { check(currentKey() == key); block().also { check(currentKey() == key) } }
    }
    private suspend fun fetch(key: String, target: RadioBrowse, mood: Mood? = null) = request(key) {
        YtmParser.radio(client.browse(target.id, target.params), mood)
    }
    internal suspend fun open(key: String?, force: Boolean) {
        if (key == null) return
        val before = mutable.value.takeIf { it.account == key } ?: RadioPage(key)
        if (!force && !before.loading && before.loadedAt != 0L && System.nanoTime() - before.loadedAt < ttl) return
        if (force) synchronized(cache) { cache.clear() }
        mutable.value = before.copy(loading = true, fetching = emptySet(), loadedAt = 0)
        val cached = home?.takeIf { !force && it.account == key && System.nanoTime() - it.loadedAt < ttl }
        val base = cached?.feed ?: fetch(key, RadioBrowse("FEmusic_home"))
        if (mutable.value.account != key) return
        if (base == null) {
            mutable.value = RadioPage(key, offline = true)
            return
        }
        // Show the real Home results before fetching optional category navigation.
        home = RadioPage(key, base, loadedAt = System.nanoTime())
        mutable.value = RadioPage(key, base, loading = true)
        val feed = coroutineScope {
            val more = async { base.more?.let { fetch(key, it) } }
            val categories = if (base.endpoints.size < Mood.entries.size) fetch(key, RadioBrowse("FEmusic_moods_and_genres")) else null
            val extra = more.await()
            RadioFeed((base.mixes + extra?.mixes.orEmpty() + categories?.mixes.orEmpty()).distinctBy { it.key },
                categories?.endpoints.orEmpty() + extra?.endpoints.orEmpty() + base.endpoints)
        }
        val pending = Mood.entries.filter { it in feed.endpoints }.distinctBy { feed.endpoints[it] }
        if (mutable.value.account != key) return
        mutable.value = RadioPage(key, feed, pending, loadedAt = System.nanoTime())
    }

    internal suspend fun load(key: String, batch: List<Mood>) = coroutineScope {
        val page = mutable.value.takeIf { it.account == key } ?: return@coroutineScope
        batch.distinct().take(RADIO_BATCH).forEach { mood ->
            val target = page.feed.endpoints[mood] ?: return@forEach
            launch {
                while (true) {
                    val old = mutable.value
                    if (old.account != key || old.loading || old.loadedAt != page.loadedAt || mood in old.fetching ||
                        mood !in old.pending && mood !in old.errors) return@launch
                    if (mutable.compareAndSet(old, old.copy(fetching = old.fetching + mood))) break
                }
                val response = try { fetch(key, target, mood) } catch (e: CancellationException) {
                    mutable.update { old -> if (old.loadedAt == page.loadedAt) old.copy(fetching = old.fetching - mood) else old }
                    throw e
                }
                mutable.update { old ->
                    if (old.account != key || old.loadedAt != page.loadedAt) old else old.copy(
                        fetching = old.fetching - mood,
                        feed = old.feed.copy(mixes = (old.feed.mixes + response?.mixes.orEmpty().filter { it.mood == mood }).distinctBy { it.key }),
                        pending = old.pending - mood,
                        errors = if (response == null) old.errors + mood else old.errors - mood)
                }
            }
        }
    }

    internal suspend fun tracks(key: String?, mix: Mix, force: Boolean = false): List<Track> {
        if (mix.local.isNotEmpty()) return mix.local
        if (key == null) return emptyList()
        val id = key + "/" + mix.key
        if (!force) synchronized(cache) { cache[id] }?.let {
            if (System.nanoTime() - it.first < ttl) return if (withContext(Dispatchers.IO) { currentKey() == key }) it.second else emptyList()
        }
        val result = request(key) {
            val list = mix.playlistId ?: mix.browse?.id?.takeIf { it.startsWith("VL") }?.removePrefix("VL")
            val songs = linkedMapOf<String, YtmSong>()
            if (mix.seed != null && list != null) {
                try {
                    val queue = withTimeoutOrNull(6_000) { client.next(mix.seed, list) }
                    if (queue != null) YtmParser.parseWatchQueue(queue).forEach { songs[it.videoId] = it }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* Browse the advertised playlist below. */ }
            }
            if (songs.isEmpty()) {
                check(currentKey() == key)
                val target = mix.browse?.takeIf { it.id.startsWith("VL") } ?: RadioBrowse("VL" + requireNotNull(list).removePrefix("VL"))
                var response = client.browse(target.id, target.params)
                val seen = hashSetOf<String>()
                while (true) {
                    val page = YtmParser.parsePlaylistPage(response)
                    page.songs.forEach { songs[it.videoId] = it }
                    val token = page.continuation ?: break
                    if (seen.size >= 8 || !seen.add(token) || currentKey() != key) break
                    response = try { client.browseContinuation(token) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { break }
                }
            }
            songs.values.map { it.toTrack() }
        }.orEmpty()
        if (result.isNotEmpty()) synchronized(cache) {
            cache[id] = System.nanoTime() to result
            if (cache.size > 20) cache.remove(cache.keys.first())
        }
        return result
    }
}
