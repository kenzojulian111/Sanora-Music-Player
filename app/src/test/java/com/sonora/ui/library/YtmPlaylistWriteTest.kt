package com.sonora.ui.library

import com.sonora.data.Track
import com.sonora.player.toPlaylistWriteError
import com.sonora.player.ytmVideoIdOf
import com.sonora.ytm.YtmWriteException
import com.sonora.ytm.extractCreatedPlaylistId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

class YtmPlaylistWriteTest {
    @Test fun createValidationLocal() {
        assertFalse(canCreatePlaylist(PlaylistDestination.LOCAL, null, "", false))
        assertFalse(canCreatePlaylist(PlaylistDestination.LOCAL, null, "   ", false))
        assertTrue(canCreatePlaylist(PlaylistDestination.LOCAL, null, "Mine", false))
        assertFalse(canCreatePlaylist(PlaylistDestination.LOCAL, null, "Mine", busy = true))
    }

    @Test fun createValidationRemoteNeedsLoginAndAvailability() {
        assertFalse(canCreatePlaylist(PlaylistDestination.YTM, null, "Mine", false, remoteAvailable = true))
        assertFalse(canCreatePlaylist(PlaylistDestination.YTM, "key", "Mine", false, remoteAvailable = false))
        assertTrue(canCreatePlaylist(PlaylistDestination.YTM, "key", "Mine", false, remoteAvailable = true))
        assertFalse(canCreatePlaylist(PlaylistDestination.YTM, "key", "  ", false, remoteAvailable = true))
    }

    @Test fun ytmVideoIdOnlyForYtmTracks() {
        val local = Track(id = "1", uri = "content://media/1", title = "T", artist = "A", album = "", durationMs = 1000, mimeType = null, artworkUri = null)
        val streamed = local.copy(id = "ytm:abc123", uri = "ytm://watch/abc123")
        assertEquals("abc123", ytmVideoIdOf(streamed))
        assertNull(ytmVideoIdOf(local))
    }

    @Test fun writeErrorMapping() {
        assertEquals(PlaylistWriteError.UNAUTHORIZED, YtmWriteException(YtmWriteException.Kind.UNAUTHORIZED).toPlaylistWriteError())
        assertEquals(PlaylistWriteError.FORBIDDEN, YtmWriteException(YtmWriteException.Kind.FORBIDDEN).toPlaylistWriteError())
        assertEquals(PlaylistWriteError.TIMEOUT, YtmWriteException(YtmWriteException.Kind.TIMEOUT).toPlaylistWriteError())
        assertEquals(PlaylistWriteError.OFFLINE, YtmWriteException(YtmWriteException.Kind.OFFLINE).toPlaylistWriteError())
        assertEquals(PlaylistWriteError.UNCONFIRMED, YtmWriteException(YtmWriteException.Kind.UNCONFIRMED).toPlaylistWriteError())
        assertEquals(PlaylistWriteError.TIMEOUT, SocketTimeoutException("slow").toPlaylistWriteError())
        assertEquals(PlaylistWriteError.OFFLINE, IOException("no route").toPlaylistWriteError())
        assertEquals(PlaylistWriteError.UNCONFIRMED, IllegalStateException("x").toPlaylistWriteError())
    }

    @Test fun createdPlaylistIdIsExtractedFromResponse() {
        assertEquals("PLabc123", extractCreatedPlaylistId("""{"playlistId":"PLabc123"}"""))
        assertEquals("PLnested", extractCreatedPlaylistId("""{"responseContext":{},"playlistId" : "PLnested"}"""))
        assertNull(extractCreatedPlaylistId("{}"))
        assertNull(extractCreatedPlaylistId("""{"playlistId":"  "}"""))
    }
}
