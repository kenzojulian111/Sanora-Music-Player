package com.sonora.data

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class PublicPlaylistLiveTest {
    @Test fun importAndResolve() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(context.packageName == "com.sonora.streamingqa")
        val imports = PlaylistImports(context)
        val id = imports.importPlaylist("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M", false) {}
        val rows = LibraryDatabase.get(context).imports().observeTracks(id).first()
        assertTrue(rows.isNotEmpty())
        val first = rows.first()
        val local = Track("fixture", "file:///fixture.flac", first.title, first.artist, "", first.durationMs, "audio/flac", null)
        val resolver = WaterfallTrackResolver()
        val match = resolver.resolve(first, listOf(local))
        assertEquals("LOCAL_FLAC", match.resolvedOrigin)
        val miss = resolver.resolve(match, emptyList())
        assertNull(miss.resolvedTargetId)
        android.util.Log.i("SonoraImportQA", "rows=" + rows.size + " " + match.resolutionTrace + " " + miss.resolutionTrace)
        Unit
    }
}
