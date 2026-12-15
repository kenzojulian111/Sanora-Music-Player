package com.sonora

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

    @Test fun downloadUrlAndTrackUri() {
        assertEquals(
            "https://drive.usercontent.google.com/download?id=1AbC2dEfGhIjKlMnOpQrStUv&export=download&confirm=t",
            DriveLink.downloadUrl("1AbC2dEfGhIjKlMnOpQrStUv"),
        )
        assertEquals("drive://1AbC2dEfGhIjKlMnOpQrStUv", DriveLink.trackUri("1AbC2dEfGhIjKlMnOpQrStUv"))
    }
}
