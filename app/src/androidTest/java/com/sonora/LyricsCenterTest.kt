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

    @Test fun followsTheCenterOfTheLyricAndItsReading() {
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
        fun centered(text: String, secondary: String = text) {
            ui.waitUntil(15000) { ui.onAllNodesWithText(secondary).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText(text).assertIsSelected()
            val list = ui.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText(text)))
            val top = ui.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
            val bottom = ui.onNodeWithText(secondary, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.bottom
            assertEquals(text, list.fetchSemanticsNode().boundsInRoot.center.y, (top + bottom) / 2f, 3f)
        }
        val initialMode = mode()
        try {
            switchTo("Original")
            centered(japanese)
            switchTo("Romaji")
            centered(japanese, reading)
            ui.mainClock.advanceTimeBy(4000)
            centered(japanese, reading)
            ui.onNodeWithText("Line 16").performClick()
            centered("Line 16")
            ui.runOnIdle { reduced.value = true; position.value = 0L }
            centered("Line 0")
            ui.runOnIdle { position.value = 58000L }
            centered("Line 29")
        } finally {
            switchTo(initialMode)
        }
    }
}
