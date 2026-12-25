package com.sonora.data

import org.junit.Assert.*
import org.junit.Test

class YtmPlaylistMetadataTest {
    @Test fun countIsHonestWhenMissingOrAbbreviated() {
        assertEquals(18, playlistTrackCount("My account · 18 tracks"))
        assertEquals(1234, playlistTrackCount("1,234 songs"))
        assertEquals(21, playlistTrackCount("21 lagu"))
        assertNull(playlistTrackCount("Playlist · My account"))
        assertNull(playlistTrackCount("1.2K songs"))
    }
}
