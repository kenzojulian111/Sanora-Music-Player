package com.sonora.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DownloadArtworkTest {
    @get:Rule val temp = TemporaryFolder()
    private val record = DownloadRecord("content://tree/audio", "abcDEF_12-3", "track", "Song", "", "", 0,
        "content://tree/image", null, "content://tree", 1)
    private val bytes = byteArrayOf(1, 2, 3)
    private val name = "cover-abcDEF_12-3.jpg"

    @Test fun privateDestinationAndSafeNames() {
        val filesDir = temp.newFolder("files")
        val music = temp.newFolder("Music")
        val store = DownloadArtwork(filesDir) { "webp" }
        for (id in listOf("../escape", "C:\\bad/path", "..", "", "?".repeat(2000))) {
            val file = store.save(id, bytes.inputStream(), -1)
            assertEquals(filesDir.resolve("download_artwork").canonicalFile, file.canonicalFile.parentFile)
            assertTrue(file.name.matches(Regex("[a-f0-9-]+[.]webp")))
            assertArrayEquals(bytes, file.readBytes())
        }
        assertTrue(music.listFiles()!!.isEmpty())
        assertFalse(temp.root.walk().any { it.name == ".nomedia" })
    }

    @Test fun migrateOnlyRegisteredCoverInOrder() = runBlocking {
        val old = temp.newFile(name).apply { writeBytes(bytes) }
        val foreign = temp.newFile("cover.jpg").apply { writeBytes(bytes) }
        val events = mutableListOf<String>()
        val store = DownloadArtwork(temp.newFolder()) {
            assertArrayEquals(bytes, it.readBytes()); events.add("verify"); "jpg"
        }
        store.migrate(record, name, old.length(), { events.add("copy"); old.inputStream() }, {
            assertTrue(old.exists() && it.length() > 0); events.add("update"); true
        }, { events.add("delete"); old.delete() })
        assertEquals(listOf("copy", "verify", "update", "delete"), events)
        assertFalse(old.exists())
        assertTrue(runCatching {
            store.migrate(record, foreign.name, 3, foreign::inputStream, { true }, foreign::delete)
        }.isFailure)
        assertArrayEquals(bytes, foreign.readBytes())
    }

    @Test fun emptyTruncatedInvalidOversizedAndFailedCommitKeepOriginal() = runBlocking {
        val old = temp.newFile(name).apply { writeBytes(bytes) }
        val dir = temp.newFolder()
        for (mode in listOf("empty", "short", "invalid", "oversize", "rollback")) {
            val store = DownloadArtwork(dir) { check(mode != "invalid"); "jpg" }
            val data = when (mode) {
                "empty" -> byteArrayOf()
                "oversize" -> ByteArray(8 * 1024 * 1024 + 1)
                else -> bytes
            }
            assertTrue(runCatching {
                store.migrate(record, name, if (mode == "short") 10 else -1, { data.inputStream() }, {
                    assertEquals("rollback", mode); error("Room failed")
                }, old::delete)
            }.isFailure)
            assertTrue(old.exists())
            assertFalse(dir.walk().any(File::isFile))
        }
    }

    @Test fun deniedDeleteKeepsPrivateCopyAndRescanUsesRegistry() = runBlocking {
        val store = DownloadArtwork(temp.newFolder()) { "png" }
        lateinit var saved: File
        assertTrue(runCatching {
            store.migrate(record, name, 3, { bytes.inputStream() }, { saved = it; true }, { false })
        }.isFailure)
        assertArrayEquals(bytes, saved.readBytes())
        val migrated = record.copy(artworkUri = saved.toURI().toString())
        assertEquals(migrated.artworkUri, migrated.indexed(record.track()).artworkUri)
        assertEquals(record.artworkUri, record.indexed(record.track().copy(artworkUri = null)).artworkUri)
    }

    @Test fun deleteOnlyThisDownloadsPrivateFile() {
        val store = DownloadArtwork(temp.newFolder()) { "jpg" }
        val target = store.save(record.uri, bytes.inputStream(), 3)
        val other = store.save("another", bytes.inputStream(), 3)
        val foreign = temp.newFile(target.name)
        assertFalse(store.remove(record.uri, other))
        assertFalse(store.remove(record.uri, foreign))
        assertTrue(store.remove(record.uri, target))
        assertFalse(target.exists())
        assertTrue(other.exists() && foreign.exists())
    }
}
