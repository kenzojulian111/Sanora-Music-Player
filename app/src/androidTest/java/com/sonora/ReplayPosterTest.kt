package com.sonora

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.sonora.data.Track
import com.sonora.data.history.*
import com.sonora.ui.replay.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class ReplayPosterTest {
    @Test fun everyTemplateProducesStoryPngWithOrWithoutLocalArtwork() {
        val track = Track("a", "file:a", "Song".repeat(80), "Artist".repeat(100), "Album", 90000, "audio/flac", null)
        val events = List(4) { PlaybackHistoryEntity("$it",track.id,1,45000,23,"2027-04-01") }
        val stats = ReplayAnalytics.calculate(events,listOf(track),2027)
        val cover = Bitmap.createBitmap(130,100,Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.CYAN) }
        for (art in listOf(emptyMap(),mapOf("a" to cover))) {
            val renderer = ReplayPoster(stats, ReplayThemeSpec(2027),stats.spotlight(2027,null),art)
            for (kind in Poster.entries) {
                val bitmap = renderer.render(kind,1080)
                val buffer = ByteArrayOutputStream()
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,buffer))
                bitmap.recycle()
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(buffer.toByteArray(),0,buffer.size(),bounds)
                assertEquals("image/png",bounds.outMimeType)
                assertEquals(1080,bounds.outWidth)
                assertEquals(1920,bounds.outHeight)
            }
        }
        cover.recycle()
    }
}
