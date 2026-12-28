package com.sonora.ytm

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sonora.data.PlayHistoryEntity
import com.sonora.data.Track
import com.sonora.player.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class RadioMixesTest {
    // Reduced fields only. Categories from nick42d/youtui get_mood_categories_20240723.json.
    // Playlist shape and New Release Mix from zS1L3NT/ts-npm-ytmusic-api youtube-music.json, homeMore and playlistRD.
    private fun fixture(name: String): JsonObject = requireNotNull(javaClass.getResourceAsStream("/ytm/radio-$name.json"))
        .bufferedReader().use { JsonParser.parseReader(it).asJsonObject }

    // The public playlist is not personalized. Exercise account titles as explicit test variations.
    private fun playlist(title: String): JsonObject = fixture("playlist").apply {
        getAsJsonObject("musicTwoRowItemRenderer").getAsJsonObject("title").getAsJsonArray("runs")[0]
            .asJsonObject.addProperty("text", title)
    }

    @Test fun actualCategoryParamsAndPartialResponse() {
        val root = fixture("moods")
        val endpoints = YtmParser.radio(root).endpoints
        assertEquals(Mood.entries.toSet(), endpoints.keys)
        assertEquals(9, endpoints.values.distinct().size)
        assertTrue(endpoints.values.all { it.id == "FEmusic_moods_and_genres_category" && !it.params.isNullOrBlank() })
        assertEquals(setOf(Mood.Chill), YtmParser.radio(root.getAsJsonArray("items")[0]).endpoints.keys)
        listOf("Romance", "Romantic").forEach { assertEquals(Mood.Romantic, Mood.from(it)) }
        listOf("Energize", "Energy").forEach { assertEquals(Mood.Energy, Mood.from(it)) }
        listOf("Relax", "Chill").forEach { assertEquals(Mood.Chill, Mood.from(it)) }
        assertEquals(Mood.FeelGood, Mood.from(" Feel-Good "))
        assertNull(Mood.from("Commute"))
    }

    @Test fun requireAnActionAndPreserveProviderMetadata() {
        assertTrue(YtmParser.radio(fixture("playlist")).mixes.isEmpty())
        listOf("My Supermix", "Discover Mix", "New Release Mix", "Replay Mix", "Archive Mix").forEachIndexed { i, name ->
            val mix = YtmParser.radio(playlist(name)).mixes.single()
            assertEquals(MixSlot.entries[i], mix.slot)
            assertEquals("ggMEgAKPAw%3D%3D", mix.browse?.params)
            assertTrue(mix.subtitle.contains("Ed Sheeran"))
            assertTrue(mix.image.orEmpty().startsWith("https://"))
        }
        val root = playlist("Liked Music")
        val row = root.getAsJsonObject("musicTwoRowItemRenderer")
        val nav = row.getAsJsonObject("navigationEndpoint")
        nav.getAsJsonObject("browseEndpoint").addProperty("browseId", "VLLM")
        assertEquals(MixSlot.Liked, YtmParser.radio(root).mixes.single().slot)
        nav.remove("browseEndpoint")
        assertTrue(YtmParser.radio(root).mixes.isEmpty())
        nav.add("watchPlaylistEndpoint", JsonObject().apply { addProperty("playlistId", "LM") })
        assertEquals(MixSlot.Liked, YtmParser.radio(root).mixes.single().slot)
        val blank = playlist("My Mix 03")
        blank.getAsJsonObject("musicTwoRowItemRenderer").remove("thumbnailRenderer")
        val mix = YtmParser.radio(blank).mixes.single()
        assertEquals(3, mix.number)
        assertNull(mix.image)
        val mood = playlist("Workout Supermix")
        mood.getAsJsonObject("musicTwoRowItemRenderer").getAsJsonObject("thumbnailRenderer")
            .getAsJsonObject("musicThumbnailRenderer").getAsJsonObject("thumbnail").getAsJsonArray("thumbnails")
            .last().asJsonObject.addProperty("url", "   ")
        assertNull(YtmParser.radio(mood).mixes.single().image)
    }

    @Test fun realReleaseMixFallsBackToTheAdvertisedPlaylistWhenNextFailsAndCacheResets() = runBlocking {
        val root = fixture("release")
        val release = YtmParser.radio(root).mixes.single()
        assertEquals(MixSlot.Release, release.slot)
        val seed = requireNotNull(release.seed)
        val id = requireNotNull(release.playlistId)
        val client = org.mockito.Mockito.mock(YtmInnerTubeClient::class.java)
        org.mockito.Mockito.doThrow(IllegalStateException()).`when`(client).next(seed, id)
        org.mockito.Mockito.doReturn(root).`when`(client).browse("VL$id", null)
        var account = "A"
        val repo = RadioRepository(client) { account }
        val feed = RadioFeed(listOf(release), YtmParser.radio(fixture("moods")).endpoints)
        repo.seed(account, feed)
        repo.open(account, false)
        val loadedAt = repo.page.value.loadedAt
        repo.open(account, false)
        assertEquals(loadedAt, repo.page.value.loadedAt)
        val songs = repo.tracks(account, release)
        assertEquals("Dragon", songs.single().title)
        assertEquals("RESCENE", songs.single().artist)
        repo.markPlayed(release, songs)
        assertEquals(songs, repo.tracks(account, release))
        org.mockito.Mockito.verify(client).browse("VL$id", null)
        account = "B"
        repo.reset()
        assertNull(repo.lastMix.value)
        assertTrue(repo.page.value.feed.mixes.isEmpty())
        assertTrue(repo.tracks("A", release).isEmpty())
        assertTrue(repo.tracks(null, release).isEmpty())
    }

    @Test fun supermixFirstThenNumericOrderEvenWithDuplicates() {
        val mixes = listOf("Romantic Mix 10", "Romance Mix 2", "Romantic Supermix", "Mix 01")
            .mapIndexed { i, title -> requireNotNull(matchMix(Mix(title, playlistId = "test-$i"), Mood.Romantic)) }
        val duplicate = mixes[0].copy(playlistId = null, browse = RadioBrowse("VLtest-0"))
        assertEquals(listOf(0,1,2,10), orderedMixes(mixes + duplicate, Mood.Romantic).map { it.number })
        assertTrue(orderedMixes(mixes, null).isEmpty())
        assertNull(matchMix(Mix("My Mix 0", playlistId = "test")))
        assertNull(matchMix(Mix("My Mix 1", browse = RadioBrowse("UCchannel"))))
    }

    @Test fun accountAndLocalCardsShareOneSlotWithoutInventingMissingPlaylists() {
        val local = Track("a", "file:///music/song.flac", "Song", "Artist", "Album", 90_000, null, null)
        val stream = local.copy(id = "b", uri = "https://example.org/b")
        val library = LibraryState(tracks = listOf(local, stream), favorites = setOf("a", "b"),
            history = listOf(PlayHistoryEntity("a", 3), PlayHistoryEntity("b", 8)))
        val fallback = localRadio(library)
        val remote = listOf(MixSlot.Replay, MixSlot.Liked).map { Mix(it.name, playlistId = it.name, slot = it) }
        assertEquals(remote, radioGrid(true, remote + remote, fallback).values.toList())
        for (grid in listOf(radioGrid(false, remote, fallback), radioGrid(true, emptyList(), fallback))) {
            assertEquals(2, grid.size)
            assertTrue(grid.values.all { it.local == listOf(local) && it.playlistId == null && it.browse == null })
        }
        assertTrue(radioGrid(false, remote, localRadio(LibraryState())).isEmpty())
    }

    @Test fun requestsArePagedAndBoundedAndFailureReleasesPermit() = runTest {
        val pending = Mood.entries.toList()
        assertEquals(2, nextMoods(pending, true, false).size)
        assertTrue(nextMoods(pending, false, false).isEmpty())
        assertEquals(pending.slice(2..3), nextMoods(pending.drop(2), false, true))
        var running = 0
        var maximum = 0
        val gate = RadioGate()
        val results = pending.map { mood -> async {
            gate.request {
                running++
                maximum = maxOf(running, maximum)
                try { delay(50); check(mood != Mood.Party); mood } finally { running-- }
            }
        } }.awaitAll()
        assertEquals(2, maximum)
        assertEquals(8, results.filterNotNull().size)
        assertNull(gate.request { delay(15_000); Mood.Focus })
        assertEquals(Mood.Focus, gate.request { Mood.Focus })
    }
}
