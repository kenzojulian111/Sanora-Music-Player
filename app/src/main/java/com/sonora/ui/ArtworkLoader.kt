package com.sonora.ui

import android.content.ComponentCallbacks2
import android.content.ContentResolver
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.core.graphics.scale
import androidx.core.net.toUri
import com.sonora.core.audio.FlacMetadataReader
import com.sonora.data.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.buffer
import okio.source
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/** Limits concurrent compressed buffers as well as decoded pixels. Eviction must not recycle UI-owned images. */
internal object ArtworkLoader {
    private const val MAX_DISK_BYTES = 256L * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 16L * 1024 * 1024
    private val permits = Semaphore(2)
    // The service, mini-player and player often request one source simultaneously.
    // Queue by source before taking a decode slot; a cancelled waiter owns no work.
    private val sourceLocks = Array(64) { Mutex() }
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private fun readCapped(input: InputStream): ByteArray = input.source().buffer().use { source ->
        require(!source.request(MAX_IMAGE_BYTES + 1)) { "Oversized artwork" }
        source.readByteArray()
    }

    private val memoryBudget = (Runtime.getRuntime().maxMemory() / 10)
        .coerceIn(8L * 1024 * 1024, 32L * 1024 * 1024).toInt()
    // Keep at most one row thumbnail and one larger cover per source. An
    // undersized original may already be the largest local image available.
    private data class Cover(val bitmap: Bitmap, val requested: Int)
    private fun memoryKey(key: String, size: Int) = if (size <= 192) "row:$key" else "cover:$key"
    private val cache = object : LruCache<String, Cover>(memoryBudget) {
        override fun sizeOf(key: String, value: Cover) = value.bitmap.allocationByteCount
    }
    private val observingMemory = AtomicBoolean()
    private val memoryCallbacks = object : ComponentCallbacks2 {
        override fun onConfigurationChanged(newConfig: Configuration) = Unit
        override fun onLowMemory() = cache.evictAll()
        override fun onTrimMemory(level: Int) {
            when {
                level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> cache.evictAll()
                level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> cache.trimToSize(memoryBudget / 4)
            }
        }
    }

    fun cached(key: String, size: Int): Bitmap? = cache.get(memoryKey(key, size))
        ?.takeIf { it.requested >= size }?.bitmap

    private val Bitmap.edge get() = maxOf(width, height)
    private val ytimg = Regex("""^(.*i\.ytimg\.com/vi/[^/]+/)[^/?]+\.jpg([?#].*)?$""")
    private val widthHeight = Regex("""=w(\d+)(?:-h(\d+))?""")
    private val squareSize = Regex("""=s(\d+)""")

    /**
     * The same artwork at a size worth displaying. YouTube Music serves
     * search thumbnails at 60–120px; Google-hosted image URLs carry that size
     * in the path (`=w60-h60`, `=s60`) and i.ytimg serves named renditions, so
     * both can simply be asked for more. Anything unrecognized is left alone.
     */
    internal fun upscaledArtworkUrl(url: String, size: Int): String {
        val target = size.coerceIn(60, 1280)
        ytimg.matchEntire(url)?.let { match ->
            val rendition = when {
                target >= 720 -> "maxresdefault"
                target >= 480 -> "sddefault"
                target >= 320 -> "hqdefault"
                target >= 180 -> "mqdefault"
                else -> return url
            }
            return match.groupValues[1] + rendition + ".jpg" + match.groupValues[2]
        }
        widthHeight.find(url)?.let { match ->
            val currentW = match.groupValues[1].toIntOrNull() ?: return url
            val currentH = match.groupValues[2].toIntOrNull() ?: currentW
            val factor = target.toFloat() / maxOf(currentW, currentH)
            if (factor <= 1f) return url
            val newW = (currentW * factor).roundToInt().coerceAtLeast(1)
            val newH = (currentH * factor).roundToInt().coerceAtLeast(1)
            return url.replaceRange(match.range, "=w$newW-h$newH")
        }
        squareSize.find(url)?.let { match ->
            val current = match.groupValues[1].toIntOrNull() ?: return url
            if (target <= current) return url
            return url.replaceRange(match.range, "=s$target")
        }
        return url
    }

    private suspend fun fetchHttp(url: String): ByteArray? = suspendCancellableCoroutine { pending ->
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
            .build()
        val call = http.newCall(request)
        pending.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = pending.resumeWith(Result.failure(e))
            override fun onResponse(call: Call, response: Response) {
                pending.resumeWith(runCatching {
                    response.use { if (it.isSuccessful) readCapped(it.body.byteStream()) else null }
                })
            }
        })
    }

    suspend fun load(resolver: ContentResolver, context: Context, track: Track, key: String, size: Int = 600): Bitmap? {
        if (size <= 0) return null
        val memoryKey = memoryKey(key, size)
        cached(key, size)?.takeIf { it.edge <= size }?.let { return it }
        if (observingMemory.compareAndSet(false, true)) {
            context.applicationContext.registerComponentCallbacks(memoryCallbacks)
        }
        return sourceLocks[key.hashCode() and (sourceLocks.size - 1)].withLock {
            permits.withPermit {
                try {
                    currentCoroutineContext().ensureActive()
                    // Respect exact output bounds for the service's JPEG encoder.
                    cached(key, size)?.let { return@withPermit scaled(it, size) }
                    if (size <= 192) cache.get("cover:$key")?.bitmap?.let {
                        if (it.edge > size) {
                            val thumb = scaled(it, size)
                            cache.put(memoryKey, Cover(thumb, size))
                            return@withPermit thumb
                        }
                    }
                    val file = cacheFile(context, "v2:$key")
                    val disk = decodeCached(file, size)
                    val raw = track.artworkUri
                    // v2 stores one compressed rendition per source. Replace it only
                    // with a larger rendition, and keep the old one usable offline.
                    val remote = raw?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                    val rendition = remote?.let { upscaledArtworkUrl(it, size) }
                    val canUpgrade = track.pictureOffset == null && remote != null &&
                        (rendition != remote || (size >= 180 && ytimg.matches(remote)))
                    val bitmap = if (disk == null || (disk.edge < size && canUpgrade)) {
                        loadOriginal(context, resolver, track, file, size, disk, rendition) ?: return@withPermit disk
                    } else disk
                    currentCoroutineContext().ensureActive()
                    // A failed high-resolution request must not pin the fallback
                    // as the final artwork on subsequent player opens.
                    if (!canUpgrade || bitmap.edge >= size) cache.put(memoryKey, Cover(bitmap, size))
                    bitmap
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                } catch (_: OutOfMemoryError) {
                    cache.evictAll()
                    null
                }
            }
        }
    }

    // A cache hit shouldn't allocate another copy of the entire compressed cover
    // on the managed heap. Both passes use the same seekable file descriptor.
    private fun decodeCached(file: File, size: Int): Bitmap? = try {
        if (file.length() !in 1..MAX_IMAGE_BYTES) null else file.inputStream().use { input ->
            decode(size) { options -> BitmapFactory.decodeFileDescriptor(input.fd, null, options) }
        }
    } catch (_: Exception) {
        null
    }

    private suspend fun loadOriginal(context: Context, resolver: ContentResolver, track: Track, file: File,
                                     size: Int, previous: Bitmap?, rendition: String?): Bitmap? {
        suspend fun trySource(read: suspend () -> ByteArray?): Bitmap? {
            return try {
                currentCoroutineContext().ensureActive()
                val bytes = read() ?: return null
                currentCoroutineContext().ensureActive()
                val bitmap = decode(size) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) } ?: return null
                currentCoroutineContext().ensureActive()
                if (previous != null && bitmap.edge <= previous.edge) return null
                writeDisk(file, bytes)
                bitmap
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }

        track.pictureOffset?.let { offset ->
            trySource {
                resolver.openInputStream(track.uri.toUri())?.use {
                    FlacMetadataReader.artwork(it, offset, track.pictureLength)
                }
            }?.let { return it }
        }
        val rawUri = track.artworkUri ?: return null
        if (rendition != null) {
            if (rendition != rawUri) {
                trySource { fetchHttp(rendition) }?.let { return it }
                if (previous != null) return null
            }
            return trySource { fetchHttp(rawUri) }
        }
        val original = trySource { resolver.openInputStream(rawUri.toUri())?.let(::readCapped) }
        if (original != null || !rawUri.startsWith("content://")) return original
        // An existing queue or lockscreen snapshot may still hold a retired public URI.
        return trySource {
            val db = com.sonora.data.LibraryDatabase.get(context)
            val current = db.cache().download(track.uri)?.artworkUri
                ?: db.library().trackById(track.id)?.artworkUri
            current?.takeIf { it.startsWith("file://") }?.let { resolver.openInputStream(it.toUri())?.let(::readCapped) }
        }
    }

    private inline fun decode(size: Int, read: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        read(options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        val edge = maxOf(options.outWidth, options.outHeight)
        while (edge / options.inSampleSize >= size * 2L) options.inSampleSize *= 2
        val decoded = read(options) ?: return null
        val result = scaled(decoded, size)
        // The transient decode has never been shared with a caller or the cache.
        if (result !== decoded) decoded.recycle()
        return result
    }

    private fun scaled(decoded: Bitmap, size: Int): Bitmap {
        val ratio = size.toFloat() / decoded.edge
        if (ratio >= 1f) return decoded
        return decoded.scale((decoded.width * ratio).roundToInt().coerceAtLeast(1), (decoded.height * ratio).roundToInt().coerceAtLeast(1))
    }

    // Only writes/clear need this lock. Reconcile once after process start and
    // when approaching the limit, not by sorting the directory for every track.
    private var diskBytes: Long? = null

    @Synchronized
    fun cacheSizeBytes(context: Context): Long {
        val bytes = cacheDirectory(context).listFiles()?.sumOf(File::length) ?: return 0L
        diskBytes = bytes
        return bytes
    }

    @Synchronized
    fun clearCache(context: Context) {
        cache.evictAll()
        cacheDirectory(context).listFiles()?.forEach { it.delete() }
        diskBytes = null
    }

    private fun cacheDirectory(context: Context) = File(context.cacheDir, "sonora-artwork").apply {
        if (!isDirectory) mkdirs()
    }

    private fun cacheFile(context: Context, key: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).toHexString()
        return File(cacheDirectory(context), "$hash.img")
    }

    @Synchronized
    private fun writeDisk(file: File, bytes: ByteArray) {
        val directory = file.parentFile ?: return
        val temp = File(directory, "cover.img.tmp")
        try {
            val previous = file.length()
            // A disposable image only needs an atomic rename, not an fsync per row.
            temp.writeBytes(bytes)
            if (!temp.renameTo(file)) return
            diskBytes = diskBytes?.let { it - previous + bytes.size }
            if ((diskBytes ?: Long.MAX_VALUE) <= MAX_DISK_BYTES) return
            val files = directory.listFiles() ?: return
            var total = files.sumOf(File::length)
            if (total > MAX_DISK_BYTES) {
                // Leave headroom so the next additions don't trigger more scans.
                for ((oldest, _) in files.map { it to it.lastModified() }.sortedBy { it.second }) {
                    if (total <= MAX_DISK_BYTES * 9 / 10) break
                    val length = oldest.length()
                    if (oldest.delete()) total -= length
                }
            }
            diskBytes = total
        } catch (_: IOException) {
            // Cache failures must not prevent display of an already decoded cover.
        } finally {
            temp.delete()
        }
    }
}
