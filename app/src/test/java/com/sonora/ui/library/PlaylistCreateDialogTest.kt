package com.sonora.ui.library

import com.sonora.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistCreateDialogTest {
    @Test
    fun `sheet completes only the first requested action after dismissal`() {
        val sheet = PlaylistSheetState()
        val started = mutableListOf<String>()
        sheet.close { started.add("create") }
        sheet.close { started.add("import") }
        assertTrue(sheet.closing)
        assertTrue(started.isEmpty())
        sheet.afterClose?.invoke()
        assertEquals(listOf("create"), started)
    }

    @Test
    fun `sheet release respects swipe direction before distance`() {
        assertFalse(shouldDismissPlaylistSheet(.72f, 0f))
        assertTrue(shouldDismissPlaylistSheet(.62f, 0f))
        assertFalse(shouldDismissPlaylistSheet(.20f, -950f))
        assertTrue(shouldDismissPlaylistSheet(.90f, 950f))
    }

    @Test
    fun `local rejects blank and whitespace titles`() {
        assertFalse(canCreatePlaylist(PlaylistDestination.LOCAL, null, "", false))
        assertFalse(canCreatePlaylist(PlaylistDestination.LOCAL, null, "   ", false))
        assertFalse(canCreatePlaylist(PlaylistDestination.LOCAL, null, "\t\n", false))
        assertTrue(canCreatePlaylist(PlaylistDestination.LOCAL, null, "  My list  ", false))
    }

    @Test
    fun `ytm requires an account, available writes and a non-blank title`() {
        assertFalse(canCreatePlaylist(PlaylistDestination.YTM, null, "My list", false, remoteAvailable = true))
        assertFalse(canCreatePlaylist(PlaylistDestination.YTM, "account", "   ", false, remoteAvailable = true))
        assertFalse(canCreatePlaylist(PlaylistDestination.YTM, "account", "My list", false, remoteAvailable = false))
        assertFalse(canCreatePlaylist(PlaylistDestination.YTM, "account", "My list", true, remoteAvailable = true))
        assertTrue(canCreatePlaylist(PlaylistDestination.YTM, "account", "  My list  ", false, remoteAvailable = true))
    }

    @Test
    fun `local creation stays available when remote writes are unavailable`() {
        assertTrue(canCreatePlaylist(PlaylistDestination.LOCAL, null, "  Local list  ", false, remoteAvailable = false))
    }

    @Test
    fun `write errors map to specific copy without a local fallback`() {
        assertEquals(R.string.playlist_error_offline, PlaylistWriteError.OFFLINE.messageRes())
        assertEquals(R.string.playlist_error_timeout, PlaylistWriteError.TIMEOUT.messageRes())
        assertEquals(R.string.playlist_error_unauthorized, PlaylistWriteError.UNAUTHORIZED.messageRes())
        assertEquals(R.string.playlist_error_forbidden, PlaylistWriteError.FORBIDDEN.messageRes())
        assertEquals(R.string.playlist_error_unconfirmed, PlaylistWriteError.UNCONFIRMED.messageRes())
        assertEquals(R.string.playlist_error_account_changed, PlaylistWriteError.ACCOUNT_CHANGED.messageRes())
        assertEquals(R.string.playlist_error_local_track, PlaylistWriteError.LOCAL_TRACK.messageRes())
        assertEquals(R.string.playlist_error_partial, PlaylistWriteError.PARTIAL.messageRes())
        assertEquals(R.string.playlist_error_cache, PlaylistWriteError.CACHE.messageRes())
        assertEquals(R.string.playlist_unavailable, PlaylistWriteError.UNAVAILABLE.messageRes())
    }
}
