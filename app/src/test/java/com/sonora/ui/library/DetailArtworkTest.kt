package com.sonora.ui.library

import com.sonora.data.Track
import com.sonora.ui.coverKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailArtworkTest {
    private fun track(id: String, art: String? = null) =
        Track(id, "content://music/$id", id, "Artist", "Album", 180_000, "audio/flac", art, modified = 29)

    @Test fun validHeaderWinsWithoutReadingTracks() {
        for (header in listOf("content://covers/1", "file:///covers/2.jpg", "https://example.org/card")) {
            val seen = mutableListOf<String>()
            val images = resolveDetailArtwork(header, listOf(track("other", "content://covers/3")), true) { source, _ ->
                seen += source.uri
                source.artworkUri
            }
            assertEquals(listOf(header), seen)
            assertEquals(listOf(header), images)
        }
    }

    @Test fun failedHeaderFallsThroughToLibraryArtworkWithoutRetryingTheSameUrl() {
        val expired = "https://example.org/expired"
        val local = track("local", "content://albumart/19")
        val seen = mutableListOf<String>()
        val images = resolveDetailArtwork(expired, listOf(track("remote", expired), local), true) { source, _ ->
            seen += source.uri
            source.coverKey().takeIf { source == local }
        }
        assertEquals(listOf(expired, local.uri), seen)
        assertEquals(listOf(local.coverKey()), images)
    }

    @Test fun albumSkipsUnreadableFileAndUsesEmbeddedBytesWithTheOriginalCacheKey() {
        val embedded = track("embedded").copy(pictureOffset = 128, pictureLength = 2048)
        val tracks = listOf(track("missing", "file:///deleted.jpg"), embedded, track("unused", "content://art/1"))
        val seen = mutableListOf<String>()
        val images = resolveDetailArtwork(" ", tracks, false) { source, pixels ->
            seen += source.id
            assertEquals(600, pixels)
            source.coverKey().takeIf { source.pictureOffset != null }
        }
        assertEquals(listOf("missing", "embedded"), seen)
        assertEquals(listOf(embedded.coverKey()), images)
    }

    @Test fun collageUsesFourSuccessfulDistinctImagesOrOnlyTheFirst() {
        val tracks = listOf(1, 2, 2, 3, 4, 5, 6).map { track("$it", "https://example.org/$it") }
        fun select(songs: List<Track>) = resolveDetailArtwork(null, songs, true) { source, _ ->
            source.id.takeUnless { it == "3" }
        }
        assertEquals(listOf("1", "2", "4", "5"), select(tracks))
        assertEquals(listOf("1"), select(tracks.take(5)))
    }

    @Test fun invalidMetadataMakesNoRequestsAndOfflineFailuresAreBounded() {
        val invalid = listOf(track("blank"), track("invalid", "https://"), track("bad", " ").copy(pictureOffset = 12))
        assertTrue(resolveDetailArtwork<String>("not a URI", invalid, true) { _, _ ->
            error("No readable artwork source")
        }.isEmpty())
        var attempts = 0
        val remote = List(100) { track("$it", "https://example.org/$it") }
        assertTrue(resolveDetailArtwork<String>(null, remote, true) { _, _ -> attempts++; null }.isEmpty())
        assertEquals(4, attempts)
    }
}
