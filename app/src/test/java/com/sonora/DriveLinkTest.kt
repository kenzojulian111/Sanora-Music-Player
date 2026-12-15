package com.sonora

import com.sonora.playback.DriveFolder
import com.sonora.playback.DriveLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DriveLinkTest {
    @Test fun parsesCommonDriveShapes() {
        assertEquals("1AbC2dEfGhIjKlMnOpQrStUv", DriveLink.parseId("https://drive.google.com/file/d/1AbC2dEfGhIjKlMnOpQrStUv/view?usp=sharing"))
        assertEquals("1AbC2dEfGhIjKlMnOpQrStUv", DriveLink.parseId("https://drive.google.com/open?id=1AbC2dEfGhIjKlMnOpQrStUv"))
        assertEquals("1AbC2dEfGhIjKlMnOpQrStUv", DriveLink.parseId("https://drive.google.com/uc?id=1AbC2dEfGhIjKlMnOpQrStUv&export=download"))
        assertEquals("1AbC2dEfGhIjKlMnOpQrStUv", DriveLink.parseId("https://drive.usercontent.google.com/download?id=1AbC2dEfGhIjKlMnOpQrStUv&export=download"))
        assertEquals("1AbC2dEfGhIjKlMnOpQrStUv", DriveLink.parseId("  https://drive.google.com/file/d/1AbC2dEfGhIjKlMnOpQrStUv/view  "))
    }

    @Test fun ignoresOrdinarySearchText() {
        assertNull(DriveLink.parseId("kazama iroha"))
        assertNull(DriveLink.parseId("https://music.youtube.com/watch?v=abcdefghijk"))
        assertNull(DriveLink.parseId(""))
        assertNull(DriveLink.parseId("short"))
    }

    @Test fun parsesFolderLinks() {
        assertEquals("1FoLdErIdExample1234567890", DriveLink.parseFolderId("https://drive.google.com/drive/folders/1FoLdErIdExample1234567890?usp=sharing"))
        assertEquals("1FoLdErIdExample1234567890", DriveLink.parseFolderId("https://drive.google.com/drive/folders/1FoLdErIdExample1234567890"))
        assertNull(DriveLink.parseFolderId("https://drive.google.com/file/d/1AbC2dEfGhIjKlMnOpQrStUv/view"))
        assertNull(DriveLink.parseId("https://drive.google.com/drive/folders/1FoLdErIdExample1234567890"))
    }

    @Test fun parsesFolderPageAudioEntries() {
        val html = """junk ["1AbC2dEfGhIjKlMnOpQrStUv","song one.mp3","x"] tail ["1FoLdErIdExample1234567890","album.flac"] ["1AbC2dEfGhIjKlMnOpQrStUv","song one.mp3"] ["short","tiny.mp3"]"""
        val files = DriveFolder.parse(html)
        assertEquals(2, files.size)
        assertEquals("album.flac", files[0].name)
        assertEquals("song one.mp3", files[1].name)
        assertEquals("1AbC2dEfGhIjKlMnOpQrStUv", files[1].id)
    }

    @Test fun downloadUrlAndTrackUri() {
        assertEquals(
            "https://drive.usercontent.google.com/download?id=1AbC2dEfGhIjKlMnOpQrStUv&export=download&confirm=t",
            DriveLink.downloadUrl("1AbC2dEfGhIjKlMnOpQrStUv"),
        )
        assertEquals("drive://1AbC2dEfGhIjKlMnOpQrStUv", DriveLink.trackUri("1AbC2dEfGhIjKlMnOpQrStUv"))
    }
}
