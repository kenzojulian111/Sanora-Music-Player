package com.sonora.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.core.graphics.createBitmap
import androidx.test.platform.app.InstrumentationRegistry
import com.sonora.data.PlaylistEntity
import com.sonora.data.PlaylistTrackEntity
import com.sonora.data.Track
import com.sonora.data.YtmPlaylistCache
import com.sonora.player.LibraryState
import com.sonora.player.YtmBrowseUiState
import com.sonora.ui.library.CollectionDetailScreen
import com.sonora.ui.library.YtmPlaylistDetailScreen
import com.sonora.ui.library.albumKey
import com.sonora.ui.theme.SonoraTheme
import com.sonora.ytm.YtmSong
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class DetailBackdropTest {
    @get:Rule val ui = createComposeRule()

    @Test fun reducedEffectsKeepsTheGlowAndFadesToBlackOnAllThreeScreens() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("detail-cover", ".png", context.cacheDir)
        try {
            val image = createBitmap(96, 96).apply { eraseColor(Color.RED) }
            file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val url = file.toURI().toASCIIString()
            val track = Track("1", "content://test/1", "Song", "LONGMAN", "spiral", 180000, "audio/flac", url)
            val library = LibraryState(tracks = listOf(track), playlists = listOf(PlaylistEntity("list", "Local")),
                playlistTracks = listOf(PlaylistTrackEntity("list", track.id, 0)))
            val playlist = YtmPlaylistCache("test", "VL1", "LOVE", url, "YouTube Music", 1)
            // Only the playlist thumbnail is present. The first song has no artwork.
            val browse = YtmBrowseUiState(browseId = "VL1", songs = listOf(YtmSong("1", "Song", "Artist")))
            val route = mutableStateOf("album")
            ui.setContent {
                SonoraTheme(reducedEffects = true) {
                    Box(Modifier.fillMaxSize().testTag("detail")) {
                        key(route.value) {
                            if (route.value == "ytm") {
                                YtmPlaylistDetailScreen(browse, playlist, {}, {}, { _, _ -> }, { _, _ -> }, { _, _ -> })
                            } else {
                                val selection = if (route.value == "album") albumKey(track) else "list"
                                CollectionDetailScreen(route.value, selection, library, null, {}, { _, _ -> },
                                    { _, _ -> }, { _, _ -> }, {}, {}, { _, _ -> }, {})
                            }
                        }
                    }
                }
            }
            val screen = ui.onNodeWithTag("detail")
            for (destination in listOf("album", "playlist", "ytm")) {
                ui.runOnIdle { route.value = destination }
                // Read the outer gutter, clear of text and controls, after asynchronous decode.
                ui.waitUntil(5_000) {
                    val pixels = screen.captureToImage().asAndroidBitmap()
                    val top = pixels.getPixel(2, pixels.height / 5)
                    Color.red(top) > Color.green(top) + 20
                }
                val pixels = screen.captureToImage().asAndroidBitmap()
                for (y in pixels.height * 88 / 100 until pixels.height - 1) {
                    assertEquals("$destination at y=$y", Color.BLACK, pixels.getPixel(2, y))
                }
            }
        } finally {
            file.delete()
        }
    }
}
