package com.sonora

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.sonora.core.audio.AudioSignalPathDiagnostics
import com.sonora.data.PlayHistoryEntity
import com.sonora.data.Track
import com.sonora.data.history.*
import com.sonora.player.LibraryState
import com.sonora.player.SonoraSettings
import com.sonora.ui.library.ListeningCarousel
import com.sonora.ui.library.listeningInsights
import com.sonora.ui.replay.ReplayScreen
import com.sonora.ui.settings.SettingsScreen
import com.sonora.ui.theme.SonoraTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ReplayDeviceTest {
    @get:Rule val ui = createComposeRule()
    private val song = Track("local", "file:test", "A song", "A singer", "An album", 90_000, "audio/flac", null)

    @Test fun everyListeningCardOpensReplay() {
        val stats = listeningInsights(listOf(song), listOf(PlayHistoryEntity(song.id, 2, 160_000, 1)))
        var opens = 0
        ui.setContent { SonoraTheme { ListeningCarousel(stats, 1_000_000_000_000L, "Listener", null, { opens++ }) } }
        ui.onNodeWithText("MEMBER SINCE").assertIsDisplayed()
        ui.onNodeWithText("09/01").assertIsDisplayed()
        ui.onNodeWithText("MINUTES LISTENED").assertIsDisplayed()
        listOf("2", song.title, song.artist, song.album).forEachIndexed { index, title ->
            ui.onNodeWithTag("replay-carousel").performScrollToIndex(index)
            val heading = listOf("TIME LISTENED", "TOP SONG", "TOP ARTIST", "TOP ALBUM")[index]
            ui.onNode(hasText(heading) and hasText(title)).assertIsDisplayed().performClick()
        }
        ui.runOnIdle { assertEquals(4, opens) }
    }

    @Test fun periodSelectorAndQueueUsePlayableSongs() {
        val range = mutableStateOf(ReplayRange.Yearly)
        val events = listOf(PlaybackHistoryEntity("one",song.id,1,60_000,0,"2026-01-01"),
            PlaybackHistoryEntity("two","missing",2,60_000,0,"2026-01-01",title="Unavailable"))
        val stats = ReplayAnalytics.calculate(events, listOf(song))
        var queue = emptyList<Track>()
        ui.setContent { SonoraTheme { ReplayScreen(stats, range.value, { range.value = it }, {}, { queue = it }, {}) } }
        for (period in ReplayRange.Period.entries) {
            ui.onNodeWithText(period.name).performScrollTo().performClick().assertIsSelected()
        }
        ui.onNodeWithText("Play your Replay").performClick()
        ui.runOnIdle { assertEquals(listOf(song), queue) }
    }

    @Test fun settingsSearchOpensTheBackupActions() {
        var exports = 0
        var imports = 0
        ui.setContent { SonoraTheme {
            SettingsScreen(LibraryState(), AudioSignalPathDiagnostics(), SonoraSettings(), "",
                {}, {}, {}, {}, {}, {}, {}, { exports++ }, { imports++ }, "Listener", null, {}, {}, null)
        } }
        ui.onNode(hasSetTextAction()).performTextInput("json")
        ui.onNodeWithText("Audio Output").assertDoesNotExist()
        ui.onNodeWithText("Backup & Restore").performClick()
        ui.onNodeWithText("Export data").performClick()
        ui.onNodeWithText("Import data").performClick()
        ui.runOnIdle { assertEquals(1, exports); assertEquals(1, imports) }
    }
}
