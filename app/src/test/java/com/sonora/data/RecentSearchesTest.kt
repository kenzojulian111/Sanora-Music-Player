package com.sonora.data

import com.sonora.ui.library.*
import com.sonora.player.LibraryState
import com.sonora.ytm.YtmShelfItem
import com.sonora.ytm.YtmSong
import org.junit.Assert.*
import org.junit.Test

class RecentSearchesTest {
    private var persisted: String? = null
    private fun open() = RecentSearches(persisted) { persisted = it }
    private val song = RecentSearch(SearchSource.YTM, SearchItemType.TRACK, "id", "Theme", "Composer", null)

    @Test fun bothSourcesAndAllTypesRoundTripEvenWithSameIdAndTitle() {
        val store = open()
        val rows = SearchSource.entries.flatMap { source -> SearchItemType.entries.map { type ->
            song.copy(source = source, itemType = type, artworkUri = "content://art/1", lastSelectedAt = 1234)
        } }
        rows.forEach { store.select(it, it.lastSelectedAt) }
        assertEquals(rows.reversed(), open().items.value)
        assertFalse(RecentSearches.FILE in BackupPreferences.files)
    }

    @Test fun reselectionReplacesMetadataAndPreservesVersions() {
        val store = open()
        val orchestra = song.copy(stableId = "2", title = "Theme (Orchestral Version)")
        val instrumental = song.copy(stableId = "3", title = "Theme (Instrumental)")
        listOf(song, orchestra, instrumental).forEach { store.select(it, 1) }
        store.select(orchestra.copy(subtitle = "Updated"), 2)
        val rows = open().items.value
        assertEquals(listOf("2", "3", "id"), rows.map { it.stableId })
        assertEquals(orchestra.copy(subtitle = "Updated", lastSelectedAt = 2), rows.first())
    }

    @Test fun oldestEvictedThenRemoveAndClearPersist() {
        val store = open()
        repeat(26) { store.select(song.copy(stableId = it.toString())) }
        assertEquals((25 downTo 1).map { it.toString() }, open().items.value.map { it.stableId })
        store.remove(song.copy(stableId = "7"))
        assertEquals(24, open().items.value.size)
        assertFalse(open().items.value.any { it.stableId == "7" })
        store.clear()
        assertTrue(open().items.value.isEmpty())
    }

    @Test fun browseFocusExpansionAndTyping() {
        val rows = List(8) { song.copy(stableId = it.toString()) }
        assertTrue(visibleRecent(emptyList(), "", false, false).isEmpty())
        assertEquals(rows.take(5), visibleRecent(rows, "", false, false))
        assertEquals(rows, visibleRecent(rows, "", true, false))
        assertEquals(rows, visibleRecent(rows, "", false, true))
        assertTrue(visibleRecent(rows, "a", true, true).isEmpty())
        assertTrue(visibleRecent(rows, "a", false, false).isEmpty())
        assertEquals(rows.take(5), visibleRecent(rows, "   ", false, false))
    }

    @Test fun localDownloadsAndStreamsWithSameIdKeepTheirOwnActions() {
        val ytm = YtmSong("video", "Song", "Singer", "Release", 42_000, "https://cover", isVideo = true)
        val file = ytm.toTrack().copy(uri = "file:///saved/song.m4a", isDownloaded = true)
        val local = requireNotNull(file.searchItem())
        assertEquals(SearchSource.LOCAL, local.source)
        assertNull(local.artworkUri)
        val store = open()
        store.select(ytm.searchItem(), 1)
        store.select(local, 2)
        store.select(requireNotNull(ytm.toTrack().searchItem()), 3)
        assertEquals(listOf(ytm.searchItem().copy(lastSelectedAt = 3), local.copy(lastSelectedAt = 2)), open().items.value)
        assertNull(file.copy(uri = "https://stream").searchItem())
    }

    @Test fun importedPlaylistIdsAreSeparateAndAlbumKeysSurvivePersistence() {
        val imported = ImportedPlaylistEntity("123", "https://source", "Mix", "https://art", 3, 1).searchItem()
        val playlist = LibraryState(playlists = listOf(PlaylistEntity("123", "Mix")))
            .localItem(SearchItemType.PLAYLIST, "123")!!
        assertNotEquals(imported.key, playlist.key)
        assertNull(imported.artworkUri)
        val track = Track("1", "content://audio/1", "Name", "Singer", "Album", 1, null, null)
        val album = LibraryState(tracks = listOf(track)).localItem(SearchItemType.ALBUM, albumKey(track))!!
        val store = open()
        listOf(imported, playlist, album).forEach { store.select(it, 0) }
        assertEquals(listOf(album, playlist, imported), open().items.value)
        assertFalse(persisted!!.contains("https://"))
    }

    @Test fun corruptPreferencesDoNotBlockNewSelections() {
        persisted = "not json"
        assertTrue(open().items.value.isEmpty())
        open().select(song, 1)
        persisted = persisted!!.replaceFirst("[", "[{},")
        assertEquals(song.copy(lastSelectedAt = 1), open().items.value.single())
    }

    @Test fun cardsUseBrowseIdsAndLocalLookupRejectsStreamsAndMissingTracks() {
        fun card(id: String) = YtmShelfItem("Name", browseId = id).searchItem()?.itemType
        assertEquals(SearchItemType.ARTIST, card("UC1"))
        assertEquals(SearchItemType.ALBUM, card("MPRE1"))
        assertEquals(SearchItemType.PLAYLIST, card("VL1"))
        val track = Track("1", "content://audio/1", "Name", "Singer", "Album", 1, null, "https://remote")
        val library = LibraryState(tracks = listOf(track, track.copy(id = "2", uri = "ytm://watch/2")),
            playlists = listOf(PlaylistEntity("p", "Mix"))).localSearchLibrary()
        assertNull(library.localItem(SearchItemType.TRACK, "2"))
        assertNull(library.localItem(SearchItemType.TRACK, "missing"))
        listOf("1", "Singer", albumKey(track), "p").zip(SearchItemType.entries).forEach { (id, type) ->
            val row = requireNotNull(library.localItem(type, id))
            assertEquals(SearchSource.LOCAL, row.source)
            assertNull(row.artworkUri)
        }
    }
}
