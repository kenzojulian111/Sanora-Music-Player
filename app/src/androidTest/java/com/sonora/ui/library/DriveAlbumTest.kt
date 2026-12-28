package com.sonora.ui.library

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.sonora.R
import com.sonora.data.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class DriveAlbumTest {
    @get:Rule val ui = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val song = Track(driveIdentity(ByteArray(32)), "file:///files/$DRIVE_DIRECTORY/song.flac", "Track", "Artist", "Album",
        90_000, "audio/flac", null, sampleRate = 96_000, bitDepth = 24, folder = DRIVE_DIRECTORY)

    @Test fun roomPublishesImportedAlbumWithoutRescanAndRepeatIsAnUpsert() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, LibraryDatabase::class.java).build()
        try {
            val dao = db.library()
            val rows = listOf(TrackEntity.from(song))
            val tracks = withTimeout(5_000) {
                dao.observeTracks().onEach { if (it.isEmpty()) dao.put(rows) }.first { it.isNotEmpty() }
            }
            assertTrue(tracks.map { it.track() }.groupBy(::albumKey).values.single().driveAlbum())
            dao.put(rows)
            assertEquals(1, dao.observeTracks().first().size)
        } finally { db.close() }
    }

    @Test fun driveHiResAndFormatOccupySeparateCornersOnNarrowGrid() {
        ui.setContent { AlbumCard(listOf(song), Modifier.width(148.dp)) {} }
        val drive = ui.onNodeWithContentDescription(context.getString(R.string.drive_origin), useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val hiRes = ui.onNodeWithText("Hi-Res", useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val format = ui.onNodeWithText("FLAC · 24-bit", useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(drive.right < hiRes.left)
        assertTrue(drive.bottom < format.top && hiRes.bottom < format.top)
    }
}
