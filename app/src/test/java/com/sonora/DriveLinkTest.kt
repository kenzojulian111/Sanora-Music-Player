package com.sonora

import com.sonora.playback.DriveFolder
import com.sonora.playback.DriveLink
import com.sonora.playback.DriveStream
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

    @Test fun parsesEmbeddedFolderViewEntries() {
        val html = """<div class="flip-entry" id="entry-1AbC2dEfGhIjKlMnOpQrStUv"><div class="flip-entry-title">Track &amp; One.flac</div></div>
            <div class="flip-entry" id="entry-1FoLdErIdExample1234567890"><div class="flip-entry-title">cover.jpg</div></div>"""
        val files = DriveFolder.parse(html)
        assertEquals(1, files.size)
        assertEquals("Track & One.flac", files[0].name)
        assertEquals("1AbC2dEfGhIjKlMnOpQrStUv", files[0].id)
    }

    @Test fun folderEntriesAreNotListedAsFiles() {
        // The embedded view renders folders with the same title markup; only
        // entries with an audio extension may become playable files.
        val html = """<div class="flip-entry" id="entry-1FoLdErIdExample1234567890"><div class="flip-entry-title">Live at Budokan</div></div>"""
        org.junit.Assert.assertTrue(DriveFolder.parse(html).isEmpty())
    }

    @Test fun parsesDriveIvdBlob() {
        // The modern page ships a JS-escaped JSON array:
        // [folderName, [[id,[parents],name,mime], ...]]
        val ivd =
            """[[\"folderName\"],[[\"1AbC2dEfGhIjKlMnOpQrStUv\",[\"parent\"],\"song one.mp3\",\"audio/mpeg\"],""" +
                """[\"1FoLdErIdExample1234567890\",[\"parent\"],\"album.flac\",\"audio/flac\"],""" +
                """[\"1FoLdErIdExample1234567890\",[\"parent\"],\"note.txt\",\"text/plain\"]]]"""
        val html = """<script>window['_DRIVE_ivd'] = '$ivd';</script>"""
        val files = DriveFolder.parse(html)
        assertEquals(listOf("album.flac", "song one.mp3"), files.map { it.name })
    }

    @Test fun followsDriveConfirmPageForm() {
        val html = """<form id="download-form" action="https://drive.usercontent.google.com/download" method="get">
            <input type="hidden" name="id" value="1AbC2dEfGhIjKlMnOpQrStUv">
            <input type="hidden" name="export" value="download">
            <input type="hidden" name="confirm" value="t">
            <input type="hidden" name="uuid" value="abc-123">
            </form>"""
        val url = DriveStream.formAction(html)
        assertEquals(
            "https://drive.usercontent.google.com/download?id=1AbC2dEfGhIjKlMnOpQrStUv&export=download&confirm=t&uuid=abc-123",
            url,
        )
    }

    @Test fun downloadUrlAndTrackUri() {
        assertEquals(
            "https://drive.usercontent.google.com/download?id=1AbC2dEfGhIjKlMnOpQrStUv&export=download&confirm=t",
            DriveLink.downloadUrl("1AbC2dEfGhIjKlMnOpQrStUv"),
        )
        assertEquals("drive://1AbC2dEfGhIjKlMnOpQrStUv", DriveLink.trackUri("1AbC2dEfGhIjKlMnOpQrStUv"))
    }
}
