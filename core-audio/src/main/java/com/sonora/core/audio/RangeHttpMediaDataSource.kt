package com.sonora.core.audio

import android.media.MediaDataSource
import android.util.Log
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

private const val TAG = "RangeHttpDataSource"

/** Window read ahead per connection: enough to cover container indexes and cue tables. */
private const val CACHE_BYTES = 256 * 1024

/**
 * MediaExtractor feeder with ExoPlayer-style ranged HTTP reads.
 *
 * MediaExtractor's built-in HTTP source stalls on bounded-range googlevideo
 * streams (the decode thread blocks inside readSampleData). This source
 * instead answers every readAt() with an explicit `Range: bytes=<pos>-`
 * request — the same access pattern Media3's DefaultHttpDataSource uses —
 * and re-opens at the next position whenever the server ends a bounded
 * chunk before the known total size. readAt() is fully synchronized
 * (MediaExtractor may call it from multiple threads); close() interrupts a
 * blocked read by closing the live stream/connection without the lock.
 */
class RangeHttpMediaDataSource(
    private val url: String,
    private val headers: Map<String, String> = emptyMap(),
    /** The server answered 401/403/410: this URL must not be handed out again. */
    private val onHttpRefused: (() -> Unit)? = null,
) : MediaDataSource() {
    private val lock = Any()
    private var connection: HttpURLConnection? = null
    private var input: InputStream? = null
    private var nextPosition = -1L
    @Volatile private var closed = false
    @Volatile private var knownSize = -1L
    @Volatile private var liveInput: InputStream? = null
    @Volatile private var liveConnection: HttpURLConnection? = null

    // Read-ahead cache: MediaExtractor issues many small reads (WebM header,
    // SeekHead/Cues jumps) and every position change would otherwise cost a
    // new HTTP connection. One connection fills a window that subsequent
    // reads are served from. Accessed only under [lock] (or before close).
    private val cache = ByteArray(CACHE_BYTES)
    private var cacheStart = -1L
    private var cacheLength = 0

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        require(position >= 0 && offset >= 0 && size >= 0 && offset + size <= buffer.size) {
            "Invalid readAt($position, offset=$offset, size=$size)"
        }
        if (size == 0) return 0
        // MediaExtractor may call readAt from multiple threads; the whole
        // read sequence must be atomic or chunks land in the wrong buffer.
        return synchronized(lock) {
            if (cacheStart >= 0 && position >= cacheStart && position < cacheStart + cacheLength) {
                val skip = (position - cacheStart).toInt()
                val count = minOf(size, cacheLength - skip)
                System.arraycopy(cache, skip, buffer, offset, count)
                return@synchronized count
            }
            var attempts = 0
            while (true) {
                val stream = ensureStreamAtLocked(position) ?: return@synchronized -1
                val read = try {
                    stream.read(cache, 0, cache.size)
                } catch (e: IOException) {
                    if (input === stream) resetLocked()
                    if (closed) return@synchronized -1
                    throw e
                }
                if (read > 0) {
                    if (input === stream) nextPosition = position + read
                    cacheStart = position
                    cacheLength = read
                    val count = minOf(size, read)
                    System.arraycopy(cache, 0, buffer, offset, count)
                    return@synchronized count
                }
                // This connection hit its (possibly bounded) range end. If
                // the resource continues past it, reopen at the same
                // position and read again instead of reporting EOF.
                if (input === stream) resetLocked()
                val total = knownSize
                if (closed || (total >= 0 && position >= total)) return@synchronized -1
                if (++attempts > 4) {
                    Log.w(TAG, "Range reopen exhausted at $position (size=$total)")
                    return@synchronized -1
                }
            }
            @Suppress("UNREACHABLE_CODE") -1
        }
    }

    override fun getSize(): Long {
        knownSize.takeIf { it >= 0 }?.let { return it }
        return synchronized(lock) {
            knownSize.takeIf { it >= 0 } ?: run {
                runCatching { probeSizeLocked() }
                knownSize
            }
        }
    }

    override fun close() {
        closed = true
        // Without acquiring the lock first: closing the live stream/connection
        // interrupts a read blocked while holding it, so extractor teardown
        // never waits for a socket timeout.
        runCatching { liveInput?.close() }
        runCatching { liveConnection?.disconnect() }
        synchronized(lock) { resetLocked() }
    }

    private fun ensureStreamAtLocked(position: Long): InputStream? {
        if (closed) return null
        if (knownSize >= 0 && position >= knownSize) return null
        if (input != null && nextPosition == position) return input
        resetLocked()
        openAtLocked(position)
        return input
    }

    private fun openAtLocked(position: Long) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            useCaches = false
            requestMethod = "GET"
            for ((name, value) in headers) {
                if (!name.equals("Range", ignoreCase = true) &&
                    !name.equals("Content-Length", ignoreCase = true)
                ) setRequestProperty(name, value)
            }
            setRequestProperty("Range", "bytes=$position-")
        }
        val code = conn.responseCode
        parseTotal(conn)?.let { knownSize = it }
        when (code) {
            HttpURLConnection.HTTP_PARTIAL -> {
                connection = conn
                input = conn.inputStream
                liveConnection = conn
                liveInput = input
                nextPosition = position
            }
            HttpURLConnection.HTTP_OK -> {
                // Server ignored the Range header and is sending from byte 0.
                val stream = conn.inputStream
                if (position > 0L) {
                    skipFully(stream, position)
                    if (closed) {
                        runCatching { stream.close() }
                        runCatching { conn.disconnect() }
                        return
                    }
                }
                if (knownSize < 0L) conn.contentLengthLong.takeIf { it >= 0 }?.let { knownSize = it }
                connection = conn
                input = stream
                liveConnection = conn
                liveInput = stream
                nextPosition = position
            }
            416 -> {
                // Range not satisfiable: position is at/past the end.
                if (knownSize < 0L) parseTotal(conn)?.let { knownSize = it }
                runCatching { conn.disconnect() }
            }
            else -> {
                if (code == 401 || code == 403 || code == 410) onHttpRefused?.invoke()
                Log.w(TAG, "Range request at $position failed: HTTP $code")
                runCatching { conn.inputStream?.close() }
                runCatching { conn.disconnect() }
                throw IOException("Range request failed: HTTP $code at $position")
            }
        }
    }

    private fun probeSizeLocked() {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            useCaches = false
            requestMethod = "GET"
            for ((name, value) in headers) {
                if (!name.equals("Range", ignoreCase = true)) setRequestProperty(name, value)
            }
            setRequestProperty("Range", "bytes=0-0")
        }
        try {
            conn.responseCode
            parseTotal(conn)?.let { knownSize = it }
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun parseTotal(conn: HttpURLConnection): Long? {
        val range = conn.getHeaderField("Content-Range") ?: return null
        // Form: bytes <start>-<end>/<total>
        val total = range.substringAfterLast('/', "").trim()
        return total.toLongOrNull()?.takeIf { it >= 0 }
    }

    private fun skipFully(stream: InputStream, count: Long) {
        var remaining = count
        while (remaining > 0) {
            val skipped = stream.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
                continue
            }
            val buf = ByteArray(minOf(remaining, 8192L).toInt())
            val read = stream.read(buf)
            if (read < 0) {
                if (knownSize < 0L) knownSize = count - remaining
                break
            }
            remaining -= read
        }
    }

    private fun resetLocked() {
        cacheStart = -1L
        cacheLength = 0
        val stream = input
        val conn = connection
        input = null
        connection = null
        liveInput = null
        liveConnection = null
        nextPosition = -1L
        // Called with the lock held from read paths; closing here only
        // happens when this thread owns the read, so it cannot block a
        // concurrent reader. close() additionally closes outside the lock.
        runCatching { stream?.close() }
        runCatching { conn?.disconnect() }
    }
}
