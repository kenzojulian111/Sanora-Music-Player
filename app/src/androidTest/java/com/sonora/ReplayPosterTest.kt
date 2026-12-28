package com.sonora

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import com.sonora.data.Track
import com.sonora.data.history.*
import com.sonora.ui.replay.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class ReplayPosterTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val listener = ReplayIdentity("Long name ".repeat(20), "@listener", null)

    private fun Bitmap.strip(y: Int, left: Int = 0, right: Int = width): IntArray =
        IntArray((right - left) * 112).also { getPixels(it, 0, right - left, left, y - 56, right - left, 112) }

    // Derive the photo's position from the rendered result rather than assuming a particular font width.
    private fun assertRoundAvatar(bitmap: Bitmap, y: Int): Int {
        val photo = (480 until bitmap.width).filter { x -> bitmap.getPixel(x, y) == Color.CYAN }
        assertTrue("Missing profile photo", photo.size > 40)
        val cx = (photo.first() + photo.last()) / 2
        val offset = photo.size * 2 / 5
        for (dx in listOf(-offset, offset)) {
            assertEquals(Color.CYAN, bitmap.getPixel(cx + dx, y))
            assertEquals(Color.CYAN, bitmap.getPixel(cx, y + dx))
            for (dy in listOf(-offset, offset)) assertNotEquals(Color.CYAN, bitmap.getPixel(cx + dx, y + dy))
        }
        return cx
    }

    @Test fun everyTemplateProducesStoryPngWithOrWithoutLocalArtwork() {
        val track = Track("a", "file:a", "Song".repeat(80), "Artist".repeat(100), "Album", 90000, "audio/flac", null)
        val events = List(4) { PlaybackHistoryEntity("$it",track.id,1,45000,23,"2027-04-01") }
        val stats = ReplayAnalytics.calculate(events,listOf(track),2027)
        val cover = Bitmap.createBitmap(130,100,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
        val key = stats.songs.first().artworkCandidates
        for (art in listOf(emptyMap(),mapOf(key to cover))) {
            fun renderer(show: Boolean) = ReplayPoster(stats, ReplayThemeSpec(2027), stats.spotlight(2027,null), art,
                context, listener, showName = show, avatar = art[key])
            val shown = renderer(true)
            val hidden = renderer(false)
            for (kind in Poster.entries) {
                val bitmap = shown.render(kind,1080)
                val preview = bitmap.strip(1816)
                val buffer = ByteArrayOutputStream()
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,buffer))
                bitmap.recycle()
                val png = buffer.toByteArray()
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(png,0,png.size,bounds)
                assertEquals("image/png",bounds.outMimeType)
                assertEquals(1080,bounds.outWidth)
                assertEquals(1920,bounds.outHeight)
                val decoded = checkNotNull(BitmapFactory.decodeByteArray(png, 0, png.size))
                try {
                    assertArrayEquals(kind.name, preview, decoded.strip(1816))
                    if (kind == Poster.Artist) {
                        // The unrotated card occupies x=120..960 and y=340..1500.
                        assertNotEquals(INK, decoded.getPixel(540, 1490))
                        assertEquals(INK, decoded.getPixel(540, 1510))
                    }
                    if (art.isNotEmpty()) assertRoundAvatar(decoded, 1816)
                    val brand = decoded.strip(1816, 0, 480)
                    assertTrue(brand.any { it != INK })
                    assertTrue(decoded.strip(1816, 680).any { it != INK })
                    val privatePoster = hidden.render(kind, 1080)
                    try {
                        assertArrayEquals(kind.name, brand, privatePoster.strip(1816, 0, 480))
                        assertTrue(kind.name, privatePoster.strip(1816, 680).all { it == INK })
                    } finally { privatePoster.recycle() }
                } finally {
                    decoded.recycle()
                }
            }
        }
        cover.recycle()
    }

    @Test fun avatarDecodeIsSoftwareAndMissingFilesUseTheInitial() = runBlocking {
        val file = File.createTempFile("replay-avatar-", ".png", context.cacheDir)
        val source = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        try {
            source.eraseColor(Color.CYAN)
            file.outputStream().use { assertTrue(source.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val user = checkNotNull(replayIdentity("Kenzo", file.absolutePath))
            val photo = checkNotNull(user.loadAvatar(context))
            assertNotEquals(Bitmap.Config.HARDWARE, photo.config)
            assertEquals(Color.CYAN, photo.getPixel(32, 32))
            val missing = user.copy(avatar = file.absolutePath + ".missing")
            assertEquals("K", missing.fallbackInitial(missing.loadAvatar(context) != null))
        } finally {
            source.recycle()
            file.delete()
        }
    }

    @Test fun leaderboardUsesTheSameGlyphSizeForEveryRankEvenWhenTheFourthOverflows() {
        val songs = List(5) { i ->
            ReplayRank(if (i == 3) "Daisy Crown / Empty old City 【".repeat(10) else "Daisy", "", 60000, 1, null)
        }
        val summary = ReplaySummary(songs = songs)
        val poster = ReplayPoster(summary, ReplayThemeSpec(2027), summary.spotlight(2027, null), emptyMap(), context)
        val bitmap = poster.render(Poster.Board, 1080)
        try {
            // Compare the leading glyph of each title, excluding the rank and ellipsis.
            fun firstLetter(i: Int) = IntArray(26 * 48).also {
                bitmap.getPixels(it, 0, 26, 618, rankLine(i, songs[i].name).baseline - 36, 26, 48)
            }
            val first = firstLetter(0)
            assertTrue(first.any { it == Color.WHITE })
            for (i in 1..4) assertArrayEquals(first, firstLetter(i))
        } finally { bitmap.recycle() }
    }

    @Test fun softwareFooterFallsBackToInitialAndHidesAllProfilePixelsAtBothShareRatios() {
        val avatar = Bitmap.createBitmap(140, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
        val signature = ReplayYear(2027).signature
        val logo = appLogoBitmap(context, 112)
        for (height in listOf(1350, 1920)) {
            val target = Bitmap.createBitmap(1080, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(target)
            assertFalse(canvas.isHardwareAccelerated)
            val y = height - 68
            fun render(user: ReplayIdentity?, show: Boolean, photo: Bitmap?) {
                target.eraseColor(INK)
                canvas.drawReplayFooter(replayFooter(signature, user, show), logo, photo, y.toFloat(), accent = Color.MAGENTA)
            }
            try {
                render(listener, true, avatar)
                val x = assertRoundAvatar(target, y)
                val brand = target.strip(y, 0, 440)
                render(listener, true, null)
                val initial = target.strip(y, x - 16, x + 16)
                assertFalse(initial.contains(Color.CYAN))
                assertTrue("Missing fallback initial", initial.contains(Color.MAGENTA))
                render(listener, false, avatar)
                val hidden = target.strip(y)
                assertArrayEquals(brand, target.strip(y, 0, 440))
                render(null, true, null)
                assertArrayEquals(hidden, target.strip(y))
            } finally { target.recycle() }
        }
        logo?.recycle()
        avatar.recycle()
    }
}
