package com.sonora.addon

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * End-to-end protocol test against a real local HTTP server speaking the
 * addon protocol: manifest discovery, tier-mapped search, lossless stream.
 */
class AddonClientTest {

    private lateinit var server: MockWebServer
    private lateinit var base: String
    private val seenQueries = mutableListOf<Pair<String, String>>()

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl ?: return MockResponse().setResponseCode(404)
                val path = url.encodedPath
                val query = url.query ?: ""
                return when {
                    path.endsWith("/manifest.json") -> json(
                        """
                        {"id":"mock","name":"Mock Addon","version":"1.0","resources":["search","stream"],
                         "settings":[{"key":"quality","default":"high","options":[
                           {"value":"lossless","label":"Lossless FLAC"},{"value":"high","label":"High (AAC 320)"}]}]}
                        """.trimIndent()
                    )
                    path.endsWith("/search") -> {
                        seenQueries += "search" to query
                        json(
                            """
                            {"tracks":[
                              {"id":"mock:1","title":"Mock FLAC Song","artist":"Local Tester","album":"Demo",
                               "duration":213.5,"artworkURL":"https://img.example/a.jpg","format":"flac",
                               "audioQuality":"LOSSLESS","audioModes":["STEREO"]},
                              {"id":"mock:2","title":"Mock AAC Song","artist":"Local Tester","album":"Demo",
                               "duration":180,"format":"mp4","audioQuality":"320kbps","audioModes":["STEREO"]}
                            ]}
                            """.trimIndent()
                        )
                    }
                    path.contains("/stream/") -> {
                        seenQueries += "stream" to query
                        json(
                            """
                            {"url":"https://cdn.example/song.flac","format":"flac","quality":"Lossless FLAC",
                             "codec":"flac","container":"flac","sampleRate":48000,"bitDepth":24,"bitrate":1411}
                            """.trimIndent()
                        )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        base = server.url("/").toString().trimEnd('/')
    }

    @After fun tearDown() {
        server.shutdown()
    }

    private fun json(body: String): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(body)

    @Test fun manifestSearchAndStreamRoundTrip() = runBlocking {
        val client = AddonClient(base)

        val manifest = client.manifest().getOrThrow()
        assertEquals("Mock Addon", manifest.displayName)
        assertEquals(
            listOf(AddonQualityOption("lossless", "Lossless FLAC"), AddonQualityOption("high", "High (AAC 320)")),
            manifest.qualityOptions,
        )

        val tracks = client.search("mock", AddonStream.TIER_LOSSLESS).getOrThrow()
        assertEquals(2, tracks.size)
        assertEquals("Mock FLAC Song", tracks[0].title)
        assertEquals(213, tracks[0].durationSec)
        // Lossless tier maps to the addon's own first quality option, not its "high" default.
        assertTrue("search query was $seenQueries", seenQueries.any { it.first == "search" && "quality=lossless" in it.second })
        assertTrue(seenQueries.any { it.first == "search" && "q=mock" in it.second })

        val stream = client.stream("mock:1", AddonStream.TIER_LOSSLESS).getOrThrow()
        assertEquals("https://cdn.example/song.flac", stream.url)
        assertEquals("flac", stream.effectiveCodec)
        assertTrue(stream.isLossless)
        assertEquals(48000, stream.sampleRateHz)
        assertEquals(24, stream.bits)
        assertTrue(
            "stream query was $seenQueries",
            seenQueries.any { it.first == "stream" && "quality=lossless" in it.second },
        )
    }

    @Test fun missingAddonIsUnavailableNotCrash() = runBlocking {
        val client = AddonClient("http://127.0.0.1:1")
        val result = client.manifest()
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is AddonUnavailable)
    }
}
