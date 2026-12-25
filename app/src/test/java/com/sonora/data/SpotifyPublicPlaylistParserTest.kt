package com.sonora.data

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import kotlinx.coroutines.test.runTest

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

    @Test fun missingMetadataUsesOembedWithoutReplacingTrackList() {
        val result = parser.parse(url) {
            if (it.contains("/oembed?")) """{"title":"A & B","thumbnail_url":"cover"}"""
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

    @Test fun acceptsPlaylistUrlsAndUris() {
        val id = "37i9dQZF1DXcBWIGoYBM5M"
        listOf(url, "$url?si=abc", "https://open.spotify.com/intl-id/playlist/$id?si=123",
            "spotify:playlist:$id", "  $url  ").forEach { assertEquals(url, parser.normalize(it)) }
        assertEquals("https://spotify.link/abc123", parser.normalize("https://spotify.link/abc123"))
    }

    @Test fun rejectsWrongKindsAndMalformedOrSpoofedHosts() {
        listOf("", "http://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M",
            url.replace("playlist", "track"), url.replace("playlist", "album"),
            url.replace("open.spotify.com", "open.spotify.com.evil.test"),
            url.replace("open.spotify.com", "open.spotify.com@evil.test"),
            "spotify:track:37i9dQZF1DXcBWIGoYBM5M", "spotify:playlist:short",
            "https://spotify.link/", "https://spotify.link:8443/test").forEach {
            assertTrue(it, runCatching { parser.normalize(it) }.isFailure)
        }
    }

    @Test fun missingPrivateOrEmptyTrackListNeverCreatesEmptyPlaylist() {
        for (html in listOf(fixture.replace("trackList", "privateList"),
            """<script id="__NEXT_DATA__">{"props":{"pageProps":{"state":{"data":{"entity":{"name":"Private","trackList":[]}}}}}}</script>""")) {
            val error = runCatching { parser.parse(url) { html } }.exceptionOrNull()
            assertEquals(SpotifyPublicPlaylistParser.PRIVATE, error?.message)
        }
    }

    @Test fun readsArtistArraysAndDurationMs() {
        val html = """<script id="__NEXT_DATA__">{"props":{"pageProps":{"state":{"data":{"entity":{
            "name":"Test","trackList":[{"title":"Song","artists":[{"name":"One"},{"name":"Two"}],"durationMs":180001}]
        }}}}}}</script>"""
        val row = parser.parse(url) { if (it.contains("oembed")) "{}" else html }.second.single()
        assertEquals("One, Two", row.artist)
        assertEquals(180001L, row.durationMs)
    }

    @Test fun shortLinksResolveOnlyThroughApprovedHttpsDestinations() = runTest {
        val result = parser.fetchPreview("https://spotify.link/abc") { target ->
            if (target.contains("spotify.link")) SpotifyPublicPlaylistParser.Reply(302, url + "?si=abc", "")
            else SpotifyPublicPlaylistParser.Reply(200, null, fixture)
        }
        assertEquals("Mix", result.playlist.title)
        for (redirect in listOf("https://evil.test/playlist", "http://open.spotify.com/playlist/test",
            "https://open.spotify.com:8443/playlist/test", "file:///etc/passwd")) {
            val failure = runCatching { parser.fetchPreview("https://spotify.link/abc") {
                SpotifyPublicPlaylistParser.Reply(302, redirect, "")
            } }.exceptionOrNull()
            assertTrue(redirect, failure is IllegalArgumentException)
        }
    }

    @Test fun unavailablePlaylistShowsPrivateMessageAndNeverReturnsEmptySuccess() = runTest {
        for (status in listOf(403, 404)) {
            val failure = runCatching { parser.fetchPreview(url) { SpotifyPublicPlaylistParser.Reply(status, null, "") } }.exceptionOrNull()
            assertEquals(SpotifyPublicPlaylistParser.PRIVATE, failure?.message)
        }
    }

    @Test fun knownTruncationHasAnExplicitPreviewNotice() = runTest {
        val result = parser.fetchPreview(url) {
            SpotifyPublicPlaylistParser.Reply(200, null, fixture.replace("\"name\":\"Mix\"", "\"totalCount\":220,\"name\":\"Mix\""))
        }
        assertEquals(2, result.tracks.size)
        assertEquals("Spotify public preview returned the first 2 tracks (private or larger playlists may be limited).", result.notice)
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
