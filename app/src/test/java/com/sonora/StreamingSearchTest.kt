package com.sonora

import com.sonora.ui.library.StreamingSite
import org.junit.Assert.*
import org.junit.Test

class StreamingSearchTest {
    @Test fun accountSearchUsesThePlayerAndFixedLoginHosts() {
        val track = "https://open.spotify.com/track/1234567890123456789012"
        assertEquals(track, StreamingSite.Spotify.accountPage(track + "?si=x"))
        assertEquals("accounts.google.com", java.net.URI(StreamingSite.Youtube.signInPage()).host)
        assertEquals("accounts.spotify.com", java.net.URI(StreamingSite.Spotify.signInPage()).host)
        assertEquals("https://music.youtube.com/", StreamingSite.Youtube.accountPage(" "))
        assertEquals("https://open.spotify.com/search/A%20%26%20B", StreamingSite.Spotify.accountPage("A & B"))
    }

    @Test fun linksAndTermsStayOnProvider() {
        assertEquals("https://widget.qobuz.com/album/abc123", StreamingSite.Qobuz.destination("https://open.qobuz.com/album/abc123"))
        assertThrows(IllegalArgumentException::class.java) { StreamingSite.Qobuz.destination("https://example.com/track/id") }
        for (site in listOf(StreamingSite.Youtube, StreamingSite.Spotify)) {
            assertTrue(site.destination("A & B/#").endsWith("A%20%26%20B%2F%23"))
            assertTrue(site.destination("https://example.com").startsWith("https://" + site.host + "/"))
        }
        assertEquals("https://music.youtube.com/watch?v=abcdefghijk", StreamingSite.Youtube.destination("https://youtu.be/abcdefghijk?si=1"))
        assertEquals("https://open.spotify.com/embed/track/1234567890123456789012", StreamingSite.Spotify.destination("https://open.spotify.com/track/1234567890123456789012?si=x"))
    }
}
