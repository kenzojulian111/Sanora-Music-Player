package com.sonora.ui.nowplaying

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import com.sonora.ui.nowplaying.LyricCardLayout as Grid
import com.sonora.ui.replay.ReplayIdentity
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LyricCardRendererTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun Bitmap.region(left: Int, top: Int, width: Int, height: Int) =
        IntArray(width * height).also { getPixels(it, 0, width, left, top, width, height) }

    @Test fun softwarePngMatchesPreviewAndHidingLongNameLeavesBrandIntact() = runBlocking {
        val art = Bitmap.createBitmap(240, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val listener = ReplayIdentity("Synthetic ".repeat(70), null, null)
        suspend fun render(show: Boolean) = renderLyricCard(context, null, art, "Song", "Artist", listOf("Text"),
            lyricCardIdentity(listener, show)) { scene ->
            assertEquals(9 * scene.height, 16 * scene.width)
            assertNotEquals(Bitmap.Config.HARDWARE, scene.config)
        }
        val preview = render(true)
        assertEquals(Bitmap.Config.ARGB_8888, preview.config)
        assertEquals(1080, preview.width)
        assertEquals(1920, preview.height)
        val top = (Grid.HEIGHT - Grid.panelHeight(0)) / 2
        val coverY = top + Grid.INSET + Grid.COVER / 2
        assertEquals(Color.WHITE, preview.getPixel(Grid.CONTENT_LEFT + Grid.COVER / 2, coverY))
        val y = Grid.HEIGHT - top - Grid.INSET - Grid.LOGO
        val brand = preview.region(Grid.CONTENT_LEFT, y, 282, Grid.LOGO)
        assertTrue(brand.any { it == Color.WHITE })
        val user = preview.region(430, y, 520, Grid.LOGO)
        val png = ByteArrayOutputStream().use {
            assertTrue(preview.compress(Bitmap.CompressFormat.PNG, 100, it))
            it.toByteArray()
        }
        val decoded = checkNotNull(BitmapFactory.decodeByteArray(png, 0, png.size))
        assertTrue(preview.sameAs(decoded))
        preview.recycle()
        decoded.recycle()
        val hidden = render(false)
        assertArrayEquals(brand, hidden.region(Grid.CONTENT_LEFT, y, 282, Grid.LOGO))
        assertFalse(user.contentEquals(hidden.region(430, y, 520, Grid.LOGO)))
        hidden.recycle()
        art.recycle()
    }

    @Test fun sixLongCjkLinesWrapInsideFallbackGlass() = runBlocking {
        val text = List(6) { "夜空の星と月".repeat(10) }
        val card = renderLyricCard(context, null, null, "Title ".repeat(40), "Artist ".repeat(40), text, null)
        assertTrue(card.region(Grid.CONTENT_LEFT, 860, Grid.CONTENT_WIDTH, 360).any { it == Color.WHITE })
        assertNotEquals(card.getPixel(30, 30), card.getPixel(30, card.height - 30))
        card.recycle()
    }
}
