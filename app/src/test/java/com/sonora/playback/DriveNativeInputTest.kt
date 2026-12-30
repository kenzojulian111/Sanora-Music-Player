package com.sonora.playback

import com.sonora.qobuz.HttpFlacInputSource
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

class DriveNativeInputTest {
    private val fixture = "fLaC".toByteArray() + ByteArray(997) { it.toByte() }

    @Test fun resolverSniffsFourBytesWithoutRequiringAFullDownload() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(fixture)))
            val resolved = DriveStream.checkAudioUrl(server.url("/audio").toString())
            assertTrue(resolved.isFlac)
            assertEquals(server.url("/audio").toString(), resolved.url)
            assertEquals("bytes=0-3", server.takeRequest().getHeader("Range"))
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun resolverFollowsOneConfirmationFormAndSniffsTheAudioAnswer() {
        MockWebServer().use { server ->
            server.start()
            val action = server.url("/confirmed")
            server.enqueue(MockResponse().addHeader("Content-Type", "text/html")
                .setBody("<html><form action=\"$action\"><input name=\"id\" value=\"public-file\"></form></html>"))
            server.enqueue(MockResponse().setResponseCode(206).addHeader("Content-Range", "bytes 0-3/${fixture.size}")
                .addHeader("Content-Type", "audio/flac").setBody("fLaC"))
            val resolved = DriveStream.checkAudioUrl(server.url("/download").toString())
            assertTrue(resolved.isFlac)
            assertEquals("$action?id=public-file", resolved.url)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun resolverRejects429AndUnusableInterstitialWithoutAdditionalDownloads() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setResponseCode(429).setBody("quota"))
            val quota = assertThrows(IOException::class.java) { DriveStream.checkAudioUrl(server.url("/quota").toString()) }
            assertTrue(quota.message!!.contains("HTTP 429"))
            server.enqueue(MockResponse().addHeader("Content-Type", "text/html").setBody("<html>Share permission required</html>"))
            val html = assertThrows(IOException::class.java) { DriveStream.checkAudioUrl(server.url("/html").toString()) }
            assertTrue(html.message!!.contains("web page"))
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun htmlPastTheConfirmationCapIsNotParsedOrDownloadedAsAudio() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().addHeader("Content-Type", "text/html")
                .setBody("<html>" + "x".repeat(256 * 1024) + "<form action=\"${server.url("/must-not-open")}\"><input name=\"id\" value=\"x\"></form>"))
            assertThrows(IOException::class.java) { DriveStream.checkAudioUrl(server.url("/html").toString()) }
            assertEquals(1, server.requestCount)
        }
    }

    private fun MockWebServer.serveRanges(offsets: MutableList<Long>) {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val start = request.getHeader("Range")!!.removePrefix("bytes=").removeSuffix("-").toLong()
                offsets += start
                val end = minOf(start + 31, fixture.lastIndex.toLong())
                return MockResponse().setResponseCode(206).addHeader("Content-Type", "audio/flac")
                    .addHeader("Content-Range", "bytes $start-$end/${fixture.size}")
                    .setBody(Buffer().write(fixture.copyOfRange(start.toInt(), end.toInt() + 1)))
            }
        }
    }

    @Test(timeout = 10_000) fun boundedRangeResponsesAreJoinedWithoutLosingOrDuplicatingBytes() {
        MockWebServer().use { server ->
            server.start()
            val offsets = CopyOnWriteArrayList<Long>()
            server.serveRanges(offsets)
            HttpFlacInputSource(OkHttpClient(), { server.url("/flac") }, capacity = 64,
                validateResponse = ::validateDriveFlacResponse).use { source ->
                source.prepare()
                val result = ByteArray(fixture.size)
                var cursor = 0
                while (cursor < result.size) {
                    val chunk = ByteArray(minOf(13, result.size - cursor))
                    val count = source.readAt(cursor.toLong(), chunk, chunk.size)
                    assertTrue(count > 0)
                    chunk.copyInto(result, cursor, 0, count)
                    cursor += count
                }
                assertArrayEquals(fixture, result)
                assertEquals(0, source.readAt(cursor.toLong(), ByteArray(8), 8))
                assertEquals(fixture.size.toLong(), source.length)
                assertEquals((0L until fixture.size.toLong() step 32).toList(), offsets.toList())
            }
        }
    }

    @Test(timeout = 10_000) fun nativeStyleRandomReadsReopenAtTheRequestedByteOffset() {
        MockWebServer().use { server ->
            server.start()
            val offsets = CopyOnWriteArrayList<Long>()
            server.serveRanges(offsets)
            HttpFlacInputSource(OkHttpClient(), { server.url("/flac") }, capacity = 64,
                validateResponse = ::validateDriveFlacResponse).use { source ->
                source.prepare()
                for (offset in listOf(257L, 4L)) {
                    val data = ByteArray(17)
                    assertEquals(data.size, source.readAt(offset, data, data.size))
                    assertArrayEquals(fixture.copyOfRange(offset.toInt(), offset.toInt() + data.size), data)
                    assertTrue(offset in offsets)
                }
            }
        }
    }

    @Test(timeout = 10_000) fun nativeSourceRejectsQuotaWithBoundedRetriesAndPreservesTheHttpReason() {
        MockWebServer().use { server ->
            server.start()
            repeat(4) { server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "60").setBody("quota")) }
            val delays = CopyOnWriteArrayList<Long>()
            HttpFlacInputSource(OkHttpClient(), { server.url("/quota") }, capacity = 64,
                validateResponse = ::validateDriveFlacResponse, sleep = { delays += it }).use { source ->
                val failure = assertThrows(IOException::class.java) { source.prepare() }
                assertTrue(failure.message!!.contains("Google Drive answered HTTP 429"))
                assertEquals(listOf(250L, 500L, 1000L), delays.toList())
                assertEquals(4, server.requestCount)
            }
        }
    }

    @Test(timeout = 10_000) fun nativeSourceRejectsHtmlAndMislabelledNonFlacBeforePublishingPcmInput() {
        for (contentType in listOf("text/html", "application/octet-stream")) {
            MockWebServer().use { server ->
                server.start()
                repeat(4) { server.enqueue(MockResponse().addHeader("Content-Type", contentType).setBody("<html>not audio</html>")) }
                HttpFlacInputSource(OkHttpClient(), { server.url("/html") }, capacity = 64,
                    validateResponse = ::validateDriveFlacResponse, sleep = {}).use { source ->
                    assertThrows(IOException::class.java) { source.prepare() }
                    assertEquals(-1L, source.length)
                }
            }
        }
    }
}
