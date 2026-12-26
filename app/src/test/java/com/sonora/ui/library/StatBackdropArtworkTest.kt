package com.sonora.ui.library

import com.sonora.ui.nowplaying.PlayerArtwork
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class StatBackdropArtworkTest {
    private val hero = PlayerArtwork()
    private val art = PlayerArtwork()

    @Test fun timeListenedAndTopSongUseTopSongArtwork() {
        assertSame(hero, statBackdropArtwork(0, hero, art))
        assertSame(hero, statBackdropArtwork(1, hero, art))
        assertSame(hero, statBackdropArtwork(0, hero, null))
        assertSame(hero, statBackdropArtwork(1, hero, null))
    }

    @Test fun artistAndAlbumPreferOwnArtwork() {
        assertSame(art, statBackdropArtwork(2, hero, art))
        assertSame(art, statBackdropArtwork(3, hero, art))
    }

    @Test fun artistAndAlbumFallBackToTopSongArtwork() {
        assertSame(hero, statBackdropArtwork(2, hero, null))
        assertSame(hero, statBackdropArtwork(3, hero, null))
    }

    @Test fun allEmptyStaysNull() {
        assertNull(statBackdropArtwork(0, null, null))
        assertNull(statBackdropArtwork(2, null, null))
        assertNull(statBackdropArtwork(3, null, null))
    }
}
