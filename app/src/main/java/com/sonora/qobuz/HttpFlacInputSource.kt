package com.sonora.qobuz

import okhttp3.*
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.locks.LockSupport
import kotlin.concurrent.thread

/** Single writer and one serial proxy reader. Absolute byte offsets are publication fences. */
internal class HttpFlacInputSource(
    private val client: Call.Factory,
    private val resolve: (Boolean) -> HttpUrl,
    private val capacity: Int = 4 shl 20,
    private val validateResponse: (Response, Long) -> Unit = { _, _ -> },
    private val sleep: (Long) -> Unit = Thread::sleep,
) : Closeable {
    init { require(capacity >= 2) }
    private val ring = ByteArray(capacity)
    @Volatile private var consumed = 0L
    @Volatile private var published = 0L
    @Volatile private var generation = 0L
    @Volatile private var closed = false
    @Volatile private var call: Call? = null
    @Volatile private var error: IOException? = null
    @Volatile private var reader: Thread? = null
    @Volatile var length = -1L
        private set
    private val worker = thread(name="sonora-http-flac") {
        try { produce() } catch (failure: Exception) {
            if (!closed) error = failure as? IOException ?: IOException("HTTP stream failed", failure)
        } finally { LockSupport.unpark(reader) }
    }

    @Synchronized fun reconnect() {
        generation++
        call?.cancel()
        LockSupport.unpark(worker)
    }
    override fun close() {
        closed = true
        call?.cancel()
        worker.interrupt()
        LockSupport.unpark(reader)
    }
    private fun awaitBytes(count: Int) {
        reader = Thread.currentThread()
        try {
            while (true) {
                if (closed || Thread.currentThread().isInterrupted) throw IOException("Stream closed")
                error?.let { throw it }
                if (length >= 0 && (published-consumed >= count || published == length)) return
                LockSupport.parkNanos(20_000_000)
            }
        } finally { reader = null }
    }
    fun prepare() = awaitBytes(capacity/2)

    fun readAt(offset: Long, data: ByteArray, size: Int): Int {
        require(offset >= 0 && size in 0..data.size)
        if (size == 0 || (length >= 0 && offset >= length)) return 0
        if (offset != consumed) {
            synchronized(this) {
                if (offset !in consumed..published) {
                    published = offset
                    reconnect()
                }
                consumed = offset
            }
            LockSupport.unpark(worker)
            prepare()
        }
        var copied = 0
        while (copied < size && consumed != length) {
            awaitBytes(1)
            val index = (consumed % capacity).toInt()
            val n = minOf(size-copied, capacity-index, (published-consumed).toInt())
            ring.copyInto(data,copied,index,index+n)
            consumed += n
            copied += n
            if (published-consumed <= capacity/4) LockSupport.unpark(worker)
        }
        return copied
    }

    private fun produce() {
        val scratch = ByteArray(32768)
        var failures = 0
        var refresh = false
        var renewed = false
        while (!closed) {
            if (published == length) { LockSupport.parkNanos(100_000_000); continue }
            val epoch = generation
            // Bytes before published are already committed to the bounded
            // ring. Resume there after a bounded response or a reconnect.
            val start = synchronized(this) { published }
            var retryAfter = 0L
            try {
                val url = resolve(refresh)
                refresh = false
                val request = Request.Builder().url(url).header("Range","bytes=$start-")
                    .header("Accept-Encoding","identity").build()
                val pending = client.newCall(request)
                call = pending
                if (closed || epoch != generation) { pending.cancel(); continue }
                pending.execute().use { response ->
                    if (response.code in listOf(403,410) && !renewed) {
                        refresh = true
                        renewed = true
                        return@use
                    }
                    validateResponse(response, start)
                    if (response.code == 429 || response.code in 500..599) {
                        retryAfter = (response.header("Retry-After")?.toLongOrNull() ?: 0).coerceIn(0,60)*1000
                        throw IOException("HTTP ${response.code}; retry later")
                    }
                    val range = response.header("Content-Range")?.let { RANGE.matchEntire(it)?.groupValues }
                    val total = when {
                        response.code == 206 && range != null && range[1].toLongOrNull() == start &&
                            (range[2].toLongOrNull() ?: -1) in start until (range[3].toLongOrNull() ?: -1) -> range[3].toLong()
                        response.code == 200 && start == 0L -> response.body.contentLength()
                        else -> throw IOException("HTTP ${response.code}: server did not honor byte range at $start")
                    }
                    if (total <= 0 || (length >= 0 && total != length)) throw IOException("HTTP resource size changed or is unknown")
                    length = total
                    val responseEnd = if (response.code == 206) requireNotNull(range)[2].toLong() + 1 else total
                    val input = response.body.byteStream()
                    var cursor = start
                    while (!closed && generation == epoch && cursor < responseEnd) {
                        // A seek replaces both offsets. Never combine offsets from two generations.
                        val free = synchronized(this) {
                            if (closed || generation != epoch) return@use
                            capacity - (published - consumed).toInt()
                        }
                        if (free == 0) {
                            while (!closed && generation == epoch && published-consumed > capacity/4)
                                LockSupport.parkNanos(100_000_000)
                            continue
                        }
                        val n = input.read(scratch, 0, minOf(scratch.size, free, (responseEnd-cursor).coerceAtMost(32768).toInt()))
                        if (n <= 0) throw IOException("Unexpected EOF")
                        synchronized(this) {
                            if (closed || generation != epoch) return@use
                            // A retired response must never overwrite a newer
                            // generation's committed bytes.
                            val skip = minOf(n.toLong(),published-cursor).toInt()
                            val count = n-skip
                            val index = (published%capacity).toInt()
                            val first = minOf(capacity-index,count)
                            scratch.copyInto(ring,index,skip,skip+first)
                            scratch.copyInto(ring,0,skip+first,n)
                            published += count
                            cursor += n
                            if (count>0) { failures=0; renewed=false }
                        }
                        LockSupport.unpark(reader)
                    }
                }
            } catch (e: IOException) {
                if (closed || epoch != generation) continue
                if (failures >= 3) throw e
                sleep(maxOf(retryAfter,250L shl failures++))
            } finally { call=null }
        }
    }
    private companion object { val RANGE = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)") }
}
