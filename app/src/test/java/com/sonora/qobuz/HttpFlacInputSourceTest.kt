package com.sonora.qobuz

import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.*

class HttpFlacInputSourceTest {
    private val fixture = ByteArray(287) { it.toByte() }
    private val offsets = CopyOnWriteArrayList<Int>()
    private val delays = CopyOnWriteArrayList<Long>()

    @Test(timeout = 5000) fun fullRingPausesProducerUntilLowWatermark() {
        val refill = CountDownLatch(1)
        val body = object : ResponseBody() {
            private val bytes = object : ForwardingSource(Buffer().write(fixture)) {
                var reads = 0
                override fun read(sink: Buffer, byteCount: Long): Long {
                    if (++reads == 2) refill.countDown()
                    return super.read(sink, minOf(32L, byteCount))
                }
            }.buffer()
            override fun contentType(): MediaType? = null
            override fun contentLength() = fixture.size.toLong()
            override fun source() = bytes
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("fixture").body(body).build()
        }.build()
        HttpFlacInputSource(client, { "https://fixture.invalid/audio".toHttpUrl() }, 32).use { input ->
            input.prepare()
            assertFalse(refill.await(150, TimeUnit.MILLISECONDS))
            assertEquals(24, input.readAt(0, ByteArray(24), 24))
            assertTrue(refill.await(2, TimeUnit.SECONDS))
        }
    }

    private fun source(status: (Int) -> Int = { 206 }): HttpFlacInputSource {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val offset = request.header("Range")!!.removePrefix("bytes=").removeSuffix("-").toInt()
            offsets.add(offset)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(status(offsets.size)).message("fixture")
                .header("Content-Range", "bytes $offset-" + fixture.lastIndex + "/" + fixture.size)
                .body(fixture.copyOfRange(offset, fixture.size).toResponseBody()).build()
        }.build()
        return HttpFlacInputSource(client, { "https://fixture.invalid/audio".toHttpUrl() }, 32) { delays.add(it) }
    }

    @Test(timeout = 5000) fun wrapsRingAndPreservesMd5() {
        source().use { input ->
            input.prepare()
            val digest = MessageDigest.getInstance("MD5")
            val chunk = ByteArray(13)
            var offset = 0L
            while (true) {
                val count = input.readAt(offset, chunk, chunk.size)
                if (count == 0) break
                digest.update(chunk, 0, count)
                offset += count
            }
            assertEquals(fixture.size.toLong(), offset)
            assertArrayEquals(MessageDigest.getInstance("MD5").digest(fixture), digest.digest())
            assertEquals(listOf(0), offsets)
        }
    }

    @Test(timeout = 5000) fun seekOutsideFullRingAndReconnect() {
        source().use { input ->
            input.prepare()
            val data = ByteArray(17)
            for (start in listOf(105, 4)) {
                assertEquals(data.size, input.readAt(start.toLong(), data, data.size))
                assertArrayEquals(fixture.copyOfRange(start, start + data.size), data)
                if (start == 4) input.reconnect()
            }
            val tail = ByteArray(50)
            assertEquals(50, input.readAt(21, tail, 50))
            assertArrayEquals(fixture.copyOfRange(21, 71), tail)
            assertEquals(listOf(0, 105, 4), offsets.take(3))
            assertTrue(offsets.last() in 21..53)
        }
    }

    @Test(timeout = 5000) fun virtualRetryClock() {
        source { if (it <= 3) 503 else 206 }.use { it.prepare() }
        assertEquals(listOf(250L, 500L, 1000L), delays)
        assertEquals(4, offsets.size)
    }

    @Test(timeout = 5000) fun stopsAfterThreeRetries() {
        source { throw IOException("offline") }.use { input ->
            assertThrows(IOException::class.java) { input.prepare() }
            assertEquals(4, offsets.size)
        }
    }

    @Test(timeout = 5000) fun closeUnblocksReader() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val input = source { started.countDown(); release.await(); 206 }
        try {
            val reader = CompletableFuture.runAsync { input.prepare() }
            assertTrue(started.await(2, TimeUnit.SECONDS))
            input.close()
            val error = assertThrows(ExecutionException::class.java) { reader.get(2, TimeUnit.SECONDS) }
            assertTrue(error.cause is IOException)
        } finally {
            release.countDown()
            input.close()
        }
    }
}
