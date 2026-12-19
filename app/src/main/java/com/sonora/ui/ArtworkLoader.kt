package com.sonora.ui

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.graphics.scale
import androidx.core.net.toUri
import android.util.LruCache
import com.sonora.core.audio.FlacMetadataReader
import com.sonora.data.Track
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Limits concurrent compressed buffers as well as decoded pixels. Eviction must not recycle UI-owned images. */
internal object ArtworkLoader {
    private const val MAX_DISK_BYTES = 256L * 1024 * 1024
    private val permits = Semaphore(2)
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    /** Reads a stream fully, refusing anything past the same 16 MiB artwork cap. */
    private fun readCapped(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val count = input.read(chunk)
            if (count < 0) break
            require(out.size().toLong() + count <= 16 * 1024 * 1024) { "Oversized artwork" }
            out.write(chunk, 0, count)
        }
        return out.toByteArray()
    }
    private val cache = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    fun cached(key: String, size: Int): Bitmap? = cache.get("$key:$size")

    /**
     * The same artwork at a size worth displaying. YouTube Music serves
     * search thumbnails at 60–120px; Google-hosted image URLs carry that size
     * in the path (`=w60-h60`, `=s60`) and i.ytimg serves named renditions, so
     * both can simply be asked for more. Anything unrecognized is left alone.
     */
    internal fun upscaledArtworkUrl(url: String, size: Int): String {
        val target = size.coerceIn(60, 1280)
        val ytimg = Regex("""^(.*i\.ytimg\.com/vi/[^/]+/)[^/?]+\.jpg([?#].*)?$""")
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
        val wh = Regex("""=w(\d+)(?:-h(\d+))?""")
        wh.find(url)?.let { match ->
            val currentW = match.groupValues[1].toIntOrNull() ?: return url
            val currentH = match.groupValues[2].toIntOrNull() ?: currentW
            val factor = target.toFloat() / maxOf(currentW, currentH)
            if (factor <= 1f) return url
            val newW = (currentW * factor).toInt().coerceAtLeast(1)
            val newH = (currentH * factor).toInt().coerceAtLeast(1)
            return url.replaceRange(match.range, "=w$newW-h$newH")
        }
        val s = Regex("""=s(\d+)""")
        s.find(url)?.let { match ->
            val current = match.groupValues[1].toIntOrNull() ?: return url
            if (target <= current) return url
            return url.replaceRange(match.range, "=s$target")
        }
        return url
    }

    private fun fetchHttp(url: String): ByteArray? = try {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
            .build()
        http.newCall(request).execute().use { response ->
            if (response.isSuccessful) response.body?.byteStream()?.use { readCapped(it) } else null
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    suspend fun load(resolver: ContentResolver, context: Context, track: Track, key: String, size: Int = 600): Bitmap? {
        val memoryKey = "$key:$size"
        cached(key, size)?.let { return it }
        return permits.withPermit {
            cache.get(memoryKey) ?: try {
                // v2: remote covers are now fetched upscaled, so the small
                // thumbnails cached by earlier builds must not be reused.
                val diskFile = cacheFile(context, "v2:$key")
                val cachedBytes = diskFile.takeIf { it.isFile && it.length() <= 16L * 1024 * 1024 }?.let { runCatching { it.readBytes() }.getOrNull() }
                // Source order is embedded metadata, indexed artwork, then the
                // caller's generated placeholder. A corrupt embedded image
                // must not prevent the indexed image from being tried.
                val embedded = track.pictureOffset?.let { offset ->
                    runCatching {
                        resolver.openInputStream(track.uri.toUri())?.use {
                            FlacMetadataReader.artwork(it, offset, track.pictureLength)
                        }
                    }.getOrNull()
                }
                val indexed = track.artworkUri?.let { rawUri ->
                    runCatching {
                        if (rawUri.startsWith("http://") || rawUri.startsWith("https://")) {
                            val upscaled = upscaledArtworkUrl(rawUri, size)
                            (if (upscaled != rawUri) fetchHttp(upscaled) else null) ?: fetchHttp(rawUri)
                        } else resolver.openInputStream(rawUri.toUri())?.use { readCapped(it) }
                    }.getOrNull()
                }
                val bytes = cachedBytes ?: embedded ?: indexed ?: return@withPermit null
                if (cachedBytes == null) writeDisk(context, diskFile, bytes)
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                require(options.outWidth > 0 && options.outHeight > 0)
                options.inJustDecodeBounds = false
                options.inSampleSize = 1
                while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize >= size * 2) options.inSampleSize *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.let { decoded ->
                    val ratio = size.toFloat() / maxOf(decoded.width, decoded.height)
                    if (ratio >= 1f) decoded else decoded.scale((decoded.width * ratio).toInt().coerceAtLeast(1), (decoded.height * ratio).toInt().coerceAtLeast(1))
                }?.also { cache.put(memoryKey, it) }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } catch (_: OutOfMemoryError) {
                cache.evictAll()
                null
            }
        }
    }

    fun cacheSizeBytes(context: Context): Long = cacheDirectory(context).listFiles()?.filter(File::isFile)?.sumOf(File::length) ?: 0L

    fun clearCache(context: Context) {
        cache.evictAll()
        cacheDirectory(context).listFiles()?.forEach { it.delete() }
    }

    private fun cacheDirectory(context: Context) = File(context.cacheDir, "sonora-artwork").apply { mkdirs() }

    private fun cacheFile(context: Context, key: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(cacheDirectory(context), "$hash.img")
    }

    private fun writeDisk(context: Context, file: File, bytes: ByteArray) {
        runCatching {
            val temp = File(file.parentFile, "${file.name}.tmp-${Thread.currentThread().id}")
            FileOutputStream(temp).use { stream ->
                stream.write(bytes)
                stream.fd.sync()
            }
            try {
                java.nio.file.Files.move(
                    temp.toPath(), file.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
        }
        val files = cacheDirectory(context).listFiles()?.filter(File::isFile)?.sortedBy(File::lastModified) ?: return
        var total = files.sumOf(File::length)
        files.forEach { oldest ->
            if (total <= MAX_DISK_BYTES) return
            total -= oldest.length()
            oldest.delete()
        }
    }
}
