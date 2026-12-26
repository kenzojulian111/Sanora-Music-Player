package com.sonora.ui

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.sonora.playback.PlaybackState
import com.sonora.ui.components.backdrop.backdrops.rememberLayerBackdrop
import com.sonora.ui.nowplaying.rememberPlayerMotion
import com.sonora.ui.theme.SonoraTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MiniPlayerLayoutTest {
    @get:Rule val ui = createComposeRule()

    @Test fun longLabelsEllipsizeWithoutOverlappingControls() {
        val title = "Orchestral Version · ".repeat(30).trim()
        val artist = "Very long artist name ".repeat(30).trim()
        ui.setContent {
            SonoraTheme {
                MiniPlayerBar(PlaybackState(currentId = "test", title = title, artist = artist), null,
                    {}, {}, {}, rememberLayerBackdrop(), rememberPlayerMotion(false) {}, {}, Modifier.width(320.dp))
            }
        }
        val play = ui.onNodeWithContentDescription("Start playback").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        for (label in listOf(title, artist)) {
            val node = ui.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertEquals(1, layouts.single().lineCount)
            assertTrue(layouts.single().isLineEllipsized(0))
            assertTrue(node.fetchSemanticsNode().boundsInRoot.right <= play.left)
        }
    }
}
