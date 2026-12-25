package com.sonora

import android.content.Context
import android.view.KeyEvent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.sonora.core.audio.AudioSignalPathDiagnostics
import com.sonora.data.LibraryDatabase
import com.sonora.data.Track
import com.sonora.playback.PlaybackState
import com.sonora.ui.nowplaying.NowPlayingScreen
import com.sonora.ui.nowplaying.rememberPlayerMotion
import com.sonora.ui.theme.SonoraTheme
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LyricsMenuTest {
    @get:Rule val ui = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val track = Track(
        id = "lyrics-menu-" + UUID.randomUUID(), uri = "", title = "Coldplay - Yellow (Cover by Someone)",
        artist = "Coldplay", album = "Test Album", durationMs = 60_000, mimeType = "audio/flac", artworkUri = null,
        lyrics = "[00:00.00]<00:00.00>First <00:01.00>verse<00:02.00>\n[00:02.00]Second verse",
    )

    @After fun removeFixture() {
        val context = instrumentation.targetContext
        val prefs = context.getSharedPreferences("lyrics", Context.MODE_PRIVATE)
        val cleanup = prefs.edit()
        prefs.all.keys.filter { it == track.id || it.endsWith(":" + track.id) }.forEach { cleanup.remove(it) }
        cleanup.apply()
        LibraryDatabase.get(context).openHelper.writableDatabase.execSQL(
            "DELETE FROM cached_lyrics WHERE trackId = ?", arrayOf(track.id),
        )
    }

    @Test fun trackOptionsAdjustLyricSeekAndProviderShowsOnlyTheSongTitle() {
        val seeks = mutableListOf<Long>()
        ui.setContent {
            SonoraTheme {
                NowPlayingScreen(
                    PlaybackState(currentId = track.id, title = track.title, durationMs = track.durationMs),
                    track, AudioSignalPathDiagnostics(), false, {}, {},
                    rememberPlayerMotion(true) {}, {}, { seeks.add(it) }, {}, {}, {}, {}, {}, {}, emptyList(),
                )
            }
        }
        ui.onNodeWithContentDescription("Synchronized lyrics").performScrollTo().performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithText("Second verse").fetchSemanticsNodes().isNotEmpty() }
        fun adjustThenSeek(control: SemanticsNodeInteraction) {
            ui.onNodeWithContentDescription("Track options").performClick()
            ui.onNodeWithText("Lyrics timing").performClick()
            control.performClick()
            ui.waitForIdle()
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            ui.waitUntil(5_000) { ui.onAllNodesWithText("Reset").fetchSemanticsNodes().isEmpty() }
            ui.onNodeWithText("Second verse").performClick()
        }
        adjustThenSeek(ui.onNodeWithContentDescription("Delay %+.1f s".format(0.1)))
        adjustThenSeek(ui.onNodeWithText("Reset"))
        ui.runOnIdle { assertEquals(listOf(2_100L, 2_000L), seeks) }
        ui.onNodeWithContentDescription("Search lyrics or change provider").performClick()
        ui.onNodeWithText("Import .lrc").assertIsDisplayed()
        ui.onNodeWithText("Choose lyrics provider").performScrollTo().performClick()
        ui.onNodeWithText("Lyrics timing").assertDoesNotExist()
        ui.onNodeWithText("Song title").assertIsDisplayed()
        ui.onNode(hasSetTextAction() and hasText("Yellow")).assertIsDisplayed()
    }
}
