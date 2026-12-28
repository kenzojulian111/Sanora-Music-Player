package com.sonora.ui.nowplaying

import android.view.KeyEvent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.sonora.R
import com.sonora.data.Track
import com.sonora.player.PlayerTheme
import com.sonora.ui.components.FloatingMenuState
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PlayerOverflowMenuTest {
    @get:Rule val ui = createComposeRule()

    @Test fun shortPanelInterceptsTouchesAndBackThenScrollsToSongInfo() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val label = instrumentation.targetContext.getString(R.string.menu_song_info)
        val song = Track("local:42", "content://fixture/42", "Synthetic Song", "Artist", "Album", 90_000, "audio/flac", null)
        val menu = FloatingMenuState { false }.apply { show(null) }
        val actions = mutableListOf<PlayerAction>()
        var underneath = 0
        ui.setContent {
            MaterialTheme {
                var info by remember { mutableStateOf(false) }
                Box(Modifier.fillMaxWidth().height(276.dp).testTag("host")) {
                    Box(Modifier.matchParentSize().clickable { underneath++ })
                    if (menu.mounted) PlayerOverflowMenu(menu, null, song, PlayerTheme.Default,
                        synced = true, liked = true, autoPlay = false,
                        links = PlayerMenuLinks(enqueue = {}, canAddToPlaylist = true, openAlbum = {}, openArtist = {}),
                    ) { action, _ ->
                        assertFalse(menu.mounted)
                        actions.add(action)
                        info = action == PlayerAction.Info
                    }
                    if (info) PlayerSongInfo(song) { info = false }
                }
            }
        }
        val host = ui.onNodeWithTag("host")
        host.performTouchInput { click(Offset(5.dp.toPx(), center.y)) }
        ui.runOnIdle {
            assertFalse(menu.mounted)
            assertEquals(0, underneath)
        }
        host.performTouchInput { click(center) }
        ui.runOnIdle {
            assertEquals(1, underneath)
            menu.show(null)
        }
        ui.waitForIdle()
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        ui.runOnIdle {
            assertFalse(menu.mounted)
            assertTrue(actions.isEmpty())
            menu.show(null)
        }
        ui.onNodeWithText(label).performScrollTo().assertIsDisplayed().performClick()
        ui.onNodeWithText(song.title).assertIsDisplayed()
        ui.onNodeWithText("1:30 · FLAC").assertIsDisplayed()
        ui.runOnIdle {
            assertEquals(listOf(PlayerAction.Info), actions)
            assertEquals(1, underneath)
        }
    }
}
