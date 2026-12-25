package com.sonora.ui.library

import com.sonora.data.Track
import com.sonora.data.DownloadRecord
import com.sonora.data.downloadedTracks
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadsCountTest {
    private fun record(uri: String, folder: String = "Music/SONORA/Downloads") =
        DownloadRecord(uri, "video", "saved", "Downloaded", "Artist", "Album", 180000, null, "audio/ogg", folder, 1)

    @Test fun registryRejects219ExistingSafSongsEvenWithStaleFlags() {
        val tracks = (1..219).map { n -> Track("$n", "content://local/$n", "Song $n", "Artist", "Album",
            180000, "audio/flac", null, folder = "content://com.android.externalstorage.documents/tree/primary%3AMusic", isDownloaded = true) }
        assertEquals(0, downloadedTracks(tracks, emptyList()).size)
    }

    @Test fun blankAndSharedMusicRootsNeverEstablishDownloadProvenance() {
        val tracks = listOf("", "Music/", "Music/SONORA", "Music/SONORA/Downloads", "content://tree/music").mapIndexed { i, folder ->
            Track("$i", "content://local/$i", "Song", "Artist", "Album", 180000, null, null, folder = folder)
        }
        assertEquals(0, downloadedTracks(tracks, emptyList()).size)
        assertEquals(0, downloadedTracks(tracks, listOf(record(""))).size)
    }

    @Test fun exactRegistryUrisSurviveDestinationChangesAndDeduplicate() {
        val records = listOf(record("content://old/one"), record("content://new/two", "SD Card"))
        val old = records.first().track().copy(id = "scanned-again", isDownloaded = false)
        val tracks = downloadedTracks(listOf(old, old.copy(id = "duplicate")), records + records.first())
        assertEquals(2, tracks.size)
        assertEquals(setOf("content://old/one", "content://new/two"), tracks.map { it.uri }.toSet())
        assertEquals(true, tracks.all { it.isDownloaded })
    }
    @Test fun preExistingLocalTracksAreNotCountedAsDownloads() {
        val local = listOf(
            Track("1", "file:1", "A", "Artist", "Album", 1000, "audio/flac", null, folder = "Music/SONORA"),
            Track("2", "file:2", "B", "Artist", "Album", 1000, "audio/flac", null, folder = "content://media/external"),
            Track("3", "content://x", "C", "Artist", "Album", 1000, null, null, folder = ""),
        )
        assertEquals(0, local.count { it.isDownloaded })
    }

    @Test fun onlyGenuineDownloadsAreCounted() {
        val tracks = listOf(
            Track("1", "file:1", "Local", "Artist", "Album", 1000, "audio/flac", null),
            Track("2", "ytm://watch/vid", "Downloaded", "Artist", "Album", 1000, "audio/mp4", null, isDownloaded = true),
            Track("3", "file:3", "Also Local", "Artist", "Album", 1000, "audio/flac", null, folder = "Music/SONORA"),
        )
        assertEquals(1, tracks.count { it.isDownloaded })
    }

    @Test fun blankPathTracksAreNotDownloads() {
        val blank = Track("1", "", "No path", "Artist", "Album", 1000, null, null, folder = "")
        assertEquals(false, blank.isDownloaded)
        assertEquals(0, listOf(blank).count { it.isDownloaded })
    }
}
