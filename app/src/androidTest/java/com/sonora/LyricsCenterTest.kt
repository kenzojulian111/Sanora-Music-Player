package com.sonora

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.sonora.core.audio.AudioSignalPathDiagnostics
import com.sonora.data.Track
import com.sonora.data.timedLine
import com.sonora.playback.PlaybackState
import com.sonora.ui.nowplaying.NowPlayingScreen
import com.sonora.ui.nowplaying.rememberPlayerMotion
import com.sonora.ui.theme.SonoraTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LyricsCenterTest {
    @get:Rule val ui = createComposeRule()

    @Test fun plainLyricsAllowSelectionAndPreviewWithoutSeeking() = checkSelection(false)

    @Test fun timedLyricsSeekOnlyOutsideSelection() = checkSelection(true)

    private fun checkSelection(synced: Boolean) {
        val text = listOf("First line", "Second line", "Third line")
        val raw = if (synced) text.mapIndexed { i, line -> timedLine(i * 2000L, line) }.joinToString("\n")
            else text.joinToString("\n")
        val song = Track("selection-$synced", "", "Selection test", "Artist", "Album", 60000, "audio/flac", null,
            lyrics = raw)
        val seeks = mutableListOf<Long>()
        ui.setContent { SonoraTheme {
            NowPlayingScreen(PlaybackState(currentId = song.id, title = song.title, durationMs = 60000), song,
                AudioSignalPathDiagnostics(), false, {}, {}, rememberPlayerMotion(true) {},
                {}, { seeks.add(it) }, {}, {}, {}, {}, {}, {}, emptyList())
        } }
        ui.onNodeWithContentDescription("Synchronized lyrics").performScrollTo().performClick()
        ui.waitUntil(15000) { ui.onAllNodesWithText(text.first()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(text.first()).performTouchInput { longClick() }
        ui.onNodeWithText("Select lyrics").assertIsDisplayed()
        ui.onNodeWithText("1/6 selected").assertIsDisplayed()
        ui.onNodeWithText(text[1]).performClick()
        ui.onNodeWithText("2/6 selected").assertIsDisplayed()
        ui.onNodeWithText("Continue").assertIsEnabled().performClick()
        ui.onNodeWithText("Lyrics card preview").assertIsDisplayed()
        ui.onNodeWithContentDescription("Back to selection").performClick()
        ui.onNodeWithText(text.first()).performClick()
        ui.onNodeWithText(text[1]).performClick()
        ui.onNodeWithText("Continue").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Cancel selection").performClick()
        ui.runOnIdle { assertEquals(emptyList<Long>(), seeks) }
        if (synced) {
            ui.onNodeWithText(text[1]).performClick()
            ui.runOnIdle { assertEquals(listOf(2000L), seeks) }
        }
    }

    @Test fun anchorsTheLyricAndItsReadingInTheVisibleViewport() {
        val japanese = "私はネコ"
        val reading = "watashi wa neko"
        val song = Track("center-lyrics", "", "Centered lyrics", "Artist", "Album", 60000, "audio/flac", null,
            lyrics = (0..29).joinToString("\n") { timedLine(it * 2000L, if (it == 15) japanese else "Line $it") })
        val position = mutableStateOf(30000L)
        val reduced = mutableStateOf(false)
        ui.setContent { SonoraTheme(reducedEffects = reduced.value) {
            NowPlayingScreen(PlaybackState(currentId = song.id, title = song.title, durationMs = 60000), song,
                AudioSignalPathDiagnostics(), false, {}, {}, rememberPlayerMotion(true) {},
                {}, { position.value = it }, {}, {}, {}, {}, {}, {}, emptyList(), positionMs = { position.value })
        } }
        ui.onNodeWithContentDescription("Synchronized lyrics").performScrollTo().performClick()
        val toggle = ui.onNodeWithContentDescription("Japanese reading mode")
        fun mode() = toggle.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        fun switchTo(target: String) {
            ui.onNodeWithText(song.title).performClick()
            repeat(2) { if (mode() != target) toggle.performClick() }
        }
        fun anchored(text: String, secondary: String = text) {
            ui.waitUntil(15000) { ui.onAllNodesWithText(secondary).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText(text).assertIsSelected()
            val list = ui.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText(text)))
            val top = ui.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
            val bottom = ui.onNodeWithText(secondary, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.bottom
            val viewport = list.fetchSemanticsNode().boundsInRoot
            assertEquals(text, viewport.top + .31f * viewport.height, (top + bottom) / 2f, 3f)
        }
        val initialMode = mode()
        try {
            switchTo("Original")
            anchored(japanese)
            switchTo("Romaji")
            anchored(japanese, reading)
            ui.mainClock.advanceTimeBy(4000)
            anchored(japanese, reading)
            ui.onNodeWithText("Line 16").performClick()
            anchored("Line 16")
            ui.runOnIdle { reduced.value = true; position.value = 0L }
            anchored("Line 0")
            ui.runOnIdle { position.value = 58000L }
            anchored("Line 29")
        } finally {
            switchTo(initialMode)
        }
    }
}
