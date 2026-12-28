package com.sonora.data

import com.sonora.ui.library.albumKey
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class DriveImportTest {
    private val local = Track("local", "content://media/1", "Track", "Artist", "Album", 90_000, "audio/flac", null,
        albumArtist = "Various Artists")
    private fun imported(bytes: String) = local.copy(
        id = driveIdentity(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())),
        folder = DRIVE_DIRECTORY, artist = "Guest", uri = "file:///files/$DRIVE_DIRECTORY/audio.flac")

    @Test fun requireTheDriveProviderAndPersistOriginWithExistingFields() {
        assertTrue(driveAuthority("com.google.android.apps.docs.storage"))
        assertFalse(driveAuthority("com.google.android.apps.docs.storage.other"))
        assertFalse(driveAuthority("com.android.externalstorage.documents"))
        assertFalse(driveAuthority(null))
        val restored = TrackEntity.from(imported("audio")).track()
        assertTrue(restored.fromDrive())
        assertFalse(restored.copy(folder = "Local").fromDrive())
        assertFalse(local.copy(folder = DRIVE_DIRECTORY).fromDrive())
        assertTrue(local.copy(uri = "drive://file").fromDrive())
        assertEquals(restored.id, imported("audio").id)
        assertNotEquals(restored.id, imported("different").id)
    }

    @Test fun sourceDoesNotSplitAnAlbumAndOneDriveTrackIsEnough() {
        val group = listOf(local, imported("audio")).groupBy(::albumKey)
        assertEquals(1, group.size)
        assertTrue(group.values.single().driveAlbum())
        assertFalse(listOf(local).driveAlbum())
        assertFalse(emptyList<Track>().driveAlbum())
    }

    @Test fun embeddedPictureWinsThenSidecarOrDefaultAlbumArtwork() {
        assertEquals("embedded", driveCover({ "embedded" }, { error("unnecessary provider read") }))
        assertEquals("fallback", driveCover({ null }, { "fallback" }))
        assertNull(driveCover<String>({ null }, { null }))
        listOf("Cover.JPG", "folder.PNG", "front.jpeg").forEach { assertTrue(sidecar(it)) }
        listOf("cover.txt", "album.jpg", "front.png.mp3").forEach { assertFalse(sidecar(it)) }
    }
}
