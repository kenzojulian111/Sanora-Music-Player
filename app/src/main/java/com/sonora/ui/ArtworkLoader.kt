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
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/** Limits concurrent compressed buffers as well as decoded pixels. Eviction must not recycle UI-owned images. */
internal object ArtworkLoader {
    private const val MAX_DISK_BYTES = 256L * 1024 * 1024
    private val permits = Semaphore(2)
    private val cache = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    fun cached(key: String, size: Int): Bitmap? = cache.get("$key:$size")

    suspend fun load(resolver: ContentResolver, context: Context, track: Track, key: String, size: Int = 600): Bitmap? {
        val memoryKey = "$key:$size"
        cached(key, size)?.let { return it }
        return permits.withPermit {
            cache.get(memoryKey) ?: try {
                val diskFile = cacheFile(context, key)
                val cachedBytes = diskFile.takeIf { it.isFile && it.length() <= 16L * 1024 * 1024 }?.let { runCatching { it.readBytes() }.getOrNull() }
                val bytes = cachedBytes ?: when {
                    track.pictureOffset != null -> resolver.openInputStream(track.uri.toUri())?.use {
                        FlacMetadataReader.artwork(it, track.pictureOffset, track.pictureLength)
                    }
                    track.artworkUri != null -> resolver.openInputStream(track.artworkUri.toUri())?.use { input ->
                        val out = ByteArrayOutputStream()
                        val chunk = ByteArray(8192)
                        while (true) {
                            val count = input.read(chunk)
                            if (count < 0) break
                            require(out.size().toLong() + count <= 16 * 1024 * 1024) { "Oversized artwork" }
                            out.write(chunk, 0, count)
                        }
                        out.toByteArray()
                    }
                    else -> null
                } ?: return@withPermit null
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
        runCatching { file.writeBytes(bytes) }
        val files = cacheDirectory(context).listFiles()?.filter(File::isFile)?.sortedBy(File::lastModified) ?: return
        var total = files.sumOf(File::length)
        files.forEach { oldest ->
            if (total <= MAX_DISK_BYTES) return
            total -= oldest.length()
            oldest.delete()
        }
    }
}
