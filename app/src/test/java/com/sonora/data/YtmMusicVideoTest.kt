package com.sonora.data

import com.sonora.ytm.YtmSong
import org.junit.Assert.*
import org.junit.Test

class YtmMusicVideoTest {
    private val song = YtmSong("testvideo01", "Title", "Artist")

    @Test fun homeHintAndCatalogueTypeSurviveLibraryRoundTripWithoutChangingTrackIdentity() {
        val watchUri = "ytm://watch/testvideo01"
        for (source in listOf(song.copy(isVideo = true), song.copy(videoType = "OMV"))) {
            val track = TrackEntity.from(source.toTrack()).track()
            assertEquals("ytm:testvideo01", track.id)
            assertEquals(watchUri, track.uri)
            assertEquals(watchUri, track.videoUri)
            assertTrue(track.isYtmMusicVideo())
        }
        val audio = TrackEntity.from(song.toTrack()).track()
        assertEquals(watchUri, audio.uri)
        assertNull(audio.videoUri)
        assertFalse(audio.isYtmMusicVideo())
    }

    @Test fun staleMarkersCannotRequestVideoForLocalFlacDownloadsOrDifferentIds() {
        val video = song.copy(isVideo = true).toTrack()
        val localUri = "content://provider/track.flac?type=OMV"
        val local = video.copy(uri = localUri, mimeType = "audio/flac")
        assertFalse(local.isYtmMusicVideo())
        assertEquals(localUri, TrackEntity.from(local).track().uri)
        assertFalse(local.copy(videoUri = localUri).isYtmMusicVideo())
        assertFalse(video.copy(isDownloaded = true).isYtmMusicVideo())
        assertFalse(video.copy(id = "ytm:differentid").isYtmMusicVideo())
        assertFalse(video.copy(videoUri = "ytm://watch/differentid").isYtmMusicVideo())
    }
}
