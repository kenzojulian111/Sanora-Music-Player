package com.sonora.ui

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableStateOf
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

    @Test fun compactPillAndMiniPlayerShareARowAndRetainTheirActions() {
        val compact = mutableStateOf(false)
        val title = "her (boy version)"
        var opened = 0
        var toggles = 0
        var selected: BottomTab? = null
        var skips = 0
        ui.setContent {
            SonoraTheme {
                val backdrop = rememberLayerBackdrop()
                val pull = rememberPlayerMotion(false) {}
                Box(Modifier.width(360.dp)) {
                    BottomChrome(BottomTab.Library, backdrop, showNavigation = true, showPlayer = true,
                        compact = compact.value, reducedEffects = true, onExpand = { compact.value = false },
                        onSelect = { selected = it }) { placement, shrink, next ->
                        MiniPlayerBar(PlaybackState(currentId = "demo", title = title, artist = "JVKE"), null,
                            { opened++ }, { toggles++ }, { skips++ }, backdrop, pull, { skips-- },
                            modifier = placement, shrink = shrink, nextVisibility = next)
                    }
                }
            }
        }
        val player = ui.onNodeWithText(title)
        val search = ui.onNodeWithContentDescription("Search")
        val play = ui.onNodeWithContentDescription("Start playback")
        val next = ui.onNodeWithContentDescription("Next track")
        next.assertIsDisplayed()
        assertTrue(player.fetchSemanticsNode().boundsInRoot.bottom < search.fetchSemanticsNode().boundsInRoot.top)
        ui.runOnIdle { compact.value = true }
        next.assertDoesNotExist()
        val tab = ui.onNodeWithContentDescription("Library").assertIsDisplayed()
        val tabBox = tab.fetchSemanticsNode().boundsInRoot
        val searchBox = search.fetchSemanticsNode().boundsInRoot
        val barBox = player.fetchSemanticsNode().boundsInRoot
        assertEquals(tabBox.center.y, searchBox.center.y, 1f)
        assertEquals(searchBox.center.y, barBox.center.y, 1f)
        assertEquals(tabBox.right, searchBox.left, with(ui.density) { 2.dp.toPx() })
        assertEquals(with(ui.density) { 8.dp.toPx() }, barBox.left - searchBox.right, 2f)
        play.performClick()
        player.performClick().performTouchInput { swipeLeft() }
        ui.runOnIdle { assertEquals(1, skips) }
        player.performTouchInput { swipeRight() }
        player.performTouchInput { swipe(center, center.copy(x = center.x - width * .19f)) }
        search.performClick()
        ui.runOnIdle {
            assertEquals(1, opened)
            assertEquals(1, toggles)
            assertEquals(0, skips)
            assertEquals(BottomTab.Search, selected)
        }
        tab.performClick()
        next.assertIsDisplayed()
        ui.onNodeWithText("Albums").assertIsDisplayed()
    }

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
