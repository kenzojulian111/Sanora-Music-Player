package com.sonora.ui

import android.graphics.Bitmap
import android.graphics.Color as Pixel
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.sonora.playback.PlaybackState
import com.sonora.ui.components.backdrop.backdrops.layerBackdrop
import com.sonora.ui.components.backdrop.backdrops.rememberLayerBackdrop
import com.sonora.ui.nowplaying.rememberPlayerMotion
import com.sonora.ui.theme.SonoraTheme
import kotlin.math.roundToInt
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FloatingGlassRenderTest {
    @get:Rule val ui = createComposeRule()

    @Test fun onlyTheRecordedPageColorsTheControlsAndBothEndsHaveACurvedRim() {
        val page = mutableStateOf(Color.Black)
        ui.setContent {
            SonoraTheme(adaptiveDowngrade = 0) {
                val backdrop = rememberLayerBackdrop()
                Box(Modifier.width(320.dp).height(120.dp).testTag("chrome")) {
                    // Only the draw pass reads page. No relayout or foreground change can refresh a stale crop.
                    Spacer(Modifier.matchParentSize().layerBackdrop(backdrop).drawBehind {
                        drawRect(page.value)
                        if (page.value == Color.Magenta) {
                            drawRect(Color.Red, size = Size(size.width / 2, size.height))
                            drawRect(Color.Blue, topLeft = Offset(size.width / 2, 0f), size = Size(size.width / 2, size.height))
                        }
                    })
                    // Plain transparency, or accidentally including the chrome in the capture, fails this test.
                    Spacer(Modifier.matchParentSize().background(Color.Black))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MiniPlayerBar(PlaybackState(currentId = "demo", title = "", artist = "", positionMs = 600, durationMs = 600),
                            null, {}, {}, {}, backdrop, rememberPlayerMotion(false) {}, {})
                        FloatingNavigation(BottomTab.Home, backdrop) {}
                    }
                }
            }
        }
        val chrome = ui.onNodeWithTag("chrome")
        val dark = chrome.captureToImage().asAndroidBitmap()
        val dp = dark.height / 120f
        fun px(value: Float) = (value * dp).roundToInt()
        // A 28dp semicircle reaches ~8.2dp further in at y=8.2dp than at mid-height.
        for (right in listOf(false, true)) {
            fun green(inset: Int, y: Float): Int {
                val x = px(14f) + inset
                return Pixel.green(dark.getPixel(if (right) dark.width - 1 - x else x, px(y)))
            }
            assertTrue((0..px(2f)).maxOf { green(it, 28f) } > green(px(4f), 28f) + 12)
            assertTrue(green(px(2f), 8.2f) < 10)
            assertTrue((px(6f)..px(11f)).maxOf { green(it, 8.2f) } > 32)
        }
        if (Build.VERSION.SDK_INT < 31) return
        fun render(color: Color): Bitmap {
            ui.runOnIdle { page.value = color }
            ui.waitForIdle()
            return chrome.captureToImage().asAndroidBitmap()
        }
        val red = render(Color.Red)
        val blue = render(Color.Blue)
        // Sample blank space in the player, Home lens, dock and Search circle.
        val tabWidth = (dark.width - px(14f * 2 + 56 + 8 + 10)) / BottomTab.pillTabs.size.toFloat()
        val samples = listOf(dark.width / 2 to px(28f), px(32f) to px(92f),
            px(19f) + tabWidth.roundToInt() to px(92f), dark.width - px(59f) to px(92f))
        for ((x, y) in samples) {
            val r = red.getPixel(x, y)
            val b = blue.getPixel(x, y)
            assertTrue("No live red at ($x, $y)", Pixel.red(r) > Pixel.blue(r) + 25)
            assertTrue("No live blue at ($x, $y)", Pixel.blue(b) > Pixel.red(b) + 25)
        }
        // A hard two-color boundary should show both colors several dp inside the red side.
        val seam = render(Color.Magenta).getPixel(dark.width / 2 - px(4f), px(28f))
        assertTrue(Pixel.red(seam) > Pixel.green(seam) + 12 && Pixel.blue(seam) > Pixel.green(seam) + 12)
    }
}
