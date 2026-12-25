package com.sonora.data

import android.content.SharedPreferences
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify

class LyricsCacheTest {
    @get:Rule val temp = TemporaryFolder()
    private val track = Track("ytm:example", "", "Song", "Artist", "Album", 160_000, null, null,
        lyrics = "[00:01.00]embedded")
    private val data = mutableMapOf<String, Any?>()
    private val edit = mock(SharedPreferences.Editor::class.java) { call ->
        val args = call.arguments
        when (call.method.name) {
            "remove" -> data.remove(args[0] as String)
            "putInt", "putLong", "putBoolean", "putString", "putStringSet" -> data[args[0] as String] = args[1]
        }
        if (call.method.name == "apply") null else call.mock
    }
    private val prefs = mock(SharedPreferences::class.java) { call ->
        val args = call.arguments
        when (call.method.name) {
            "edit" -> edit
            "contains" -> data.containsKey(args[0] as String)
            "getAll" -> data.toMap()
            else -> data[args[0] as String] ?: args[1]
        }
    }
    private val store = LyricsOverrideStore(prefs) { temp.root.resolve("overrides") }
    private val cache = mutableMapOf<String, CachedLyricsEntity>()
    private val dao = mock(LibraryDao::class.java) { call ->
        when (call.method.name) {
            "invalidateLyrics" -> { cache.values.removeAll { it.trackId == call.arguments[0] }; Unit }
            "cachedLyrics" -> cache[call.arguments[1] as String]
            "putCachedLyrics" -> {
                val row = call.arguments[0] as CachedLyricsEntity
                cache[row.providerId] = row
                Unit
            }
            else -> error("Unexpected DAO method: " + call.method.name)
        }
    }

    @Test fun newMatcherInvalidatesAllOldAutomaticSourcesOnlyOnce() = runTest {
        cache["lrclib"] = CachedLyricsEntity(track.id, "lrclib", "wrong", "old romaji", 1)
        cache["bini"] = CachedLyricsEntity(track.id, "bini", "also wrong", "old romaji", 2)
        store.markAutoMatched(track.id, LYRICS_MATCHER_VERSION - 1)
        assertNull(dao.prepareLyrics(store, track))
        assertTrue(cache.isEmpty())
        assertEquals(LYRICS_MATCHER_VERSION, store.meta(track.id).matcherVersion)
        assertNull(dao.prepareLyrics(store, track))
        verify(dao, times(1)).invalidateLyrics(track.id)
    }

    @Test fun manualReplacementDropsStaleRomanizationAndSurvivesMatcherUpgrade() = runTest {
        val first = "[00:01.50]manual lyric"
        val second = "[00:02.00]imported lyric"
        dao.replaceLyrics(store, track.id, first, "manual:lrclib")
        assertFalse(data.containsValue(first))
        assertEquals(first, temp.root.resolve("overrides").listFiles()!!.single().readText())
        store.markAutoMatched(track.id, LYRICS_MATCHER_VERSION - 1)
        assertEquals("manual lyric", dao.prepareLyrics(store, track)!!.lines.single().text)
        verify(dao, times(1)).invalidateLyrics(track.id) // only the explicit replacement
        cache["local"] = cache.getValue("local").copy(romajiJson = "old romaji")
        dao.replaceLyrics(store, track.id, second, "local:file")
        assertTrue(cache.isEmpty())
        val loaded = dao.prepareLyrics(store, track)!!
        assertEquals("imported lyric", loaded.lines.single().text)
        assertEquals(LyricsSource.Local, loaded.source)
        assertTrue(loaded.romanized.isEmpty())
        assertEquals("", cache.getValue("local").romajiJson)
        assertEquals(second, store.readManualLyrics(track.id))
    }

    @Test fun noneBlocksEmbeddedLyricsUntilResetAndZeroOverridesLegacyDelay() = runTest {
        assertEquals(500L, store.offsetMs(track.id, 500L))
        store.setOffsetMs(track.id, 0L)
        dao.replaceLyrics(store, track.id, null, "none")
        assertTrue(dao.prepareLyrics(store, track)!!.lines.isEmpty())
        assertTrue(store.meta(track.id).isNone)
        dao.replaceLyrics(store, track.id, null, null)
        assertNull(dao.prepareLyrics(store, track))
        assertEquals(0L, store.offsetMs(track.id, 500L))
        assertEquals(setOf(track.id), store.overrideTrackIds())
    }
}
