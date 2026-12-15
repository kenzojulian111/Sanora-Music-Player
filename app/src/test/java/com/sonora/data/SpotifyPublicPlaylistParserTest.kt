package com.sonora.data

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class SpotifyPublicPlaylistParserTest {
    private val parser = SpotifyPublicPlaylistParser
    private val url = "https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M"
    private val fixture = """
        <script type="application/json" id="__NEXT_DATA__">
        {"props":{"pageProps":{"state":{"data":{"entity":{
          "name":"Mix","coverArt":{"sources":[{"width":64,"url":"small"},{"width":640,"url":"large"}]},
          "trackList":[{"title":"Café","subtitle":"Zoë,\u00a0Sam","duration":187906,"isrc":"ignored"},
                       {"title":"Next","subtitle":"Sam","duration":123456}]
        }}}}}}
        </script>
    """

    @Test fun embedOnlyPreservesOrderAndLeavesIsrcUnset() {
        val (playlist, tracks) = parser.parse("$url?si=test") {
            assertEquals(url.replace("/playlist/", "/embed/playlist/"), it)
            fixture
        }
        assertEquals(url, playlist.sourceUrl)
        assertEquals("Mix", playlist.title)
        assertEquals("large", playlist.coverUrl)
        assertEquals(2, playlist.trackCount)
        assertEquals(listOf(0, 1), tracks.map { it.positionIndex })
        assertEquals("Zoë, Sam", tracks.first().artist)
        assertEquals("cafe|zoe", tracks.first().normalizedKey)
        assertEquals(187906L, tracks.first().durationMs)
        assertNull(tracks.first().isrc)
    }

    @Test fun missingMetadataUsesPublicPage() {
        val result = parser.parse(url) {
            if (it == url) """<meta content="A &amp; B" property="og:title"><meta property='og:image' content='cover'>"""
            else fixture.replace("name", "missing").replace("coverArt", "missingCover")
        }
        assertEquals("A & B", result.first.title)
        assertEquals("cover", result.first.coverUrl)
        assertEquals(2, result.second.size)
    }

    @Test fun blockedEmbedFailsClearly() {
        val error = runCatching { parser.parse(url) { "<html/>" } }.exceptionOrNull()
        assertTrue(error is IOException && error.message.orEmpty().contains("PLAYLIST_FETCH_BLOCKED"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsForeignHostBeforeLoading() {
        parser.parse(url.replace("open.spotify.com", "example.org")) { error("unexpected fetch") }
    }

    @Test fun musicBrainzChecksRecordingAndDuration() {
        val track = parser.parse(url) { fixture }.second.first()
        val json = """{"recordings":[
            {"title":"Cafe","artist-credit":[{"name":"Zoe"}],"length":200000,"isrcs":["USABC2300001"]},
            {"title":"Cafe","artist-credit":[{"artist":{"name":"Zoe"}}],"length":188000,"isrcs":["bad","USABC2300002"]}
        ]}"""
        assertEquals("USABC2300002", parser.selectIsrc(track, json))
        assertNull(parser.selectIsrc(track.copy(artist = "Sam"), json))
    }
}
