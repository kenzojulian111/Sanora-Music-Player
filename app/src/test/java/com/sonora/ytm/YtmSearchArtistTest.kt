package com.sonora.ytm

import com.google.gson.JsonParser
import com.sonora.player.YtmSearchUiState
import com.sonora.ui.library.ResultSection
import com.sonora.ui.library.resultSections
import com.sonora.ui.library.searchItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YtmSearchArtistTest {
    // Reduced WEB_REMIX responses, hl=en. Keep the card hierarchy and the actual text runs.
    private fun fixture(name: String) = requireNotNull(javaClass.getResource("/ytm/$name.json"))
        .openStream().bufferedReader().use { JsonParser.parseReader(it) }

    @Test fun artistCardSuppliesMissingCreditsOnlyInsideItsContents() {
        val iroha = fixture("irohaMY")
        val harutya = fixture("harutyaID")
        val sibling = row("Song • 1:23")
        val songs = YtmParser.songsDeep(JsonParser.parseString("[$iroha,$harutya,$sibling]"))
        assertEquals(listOf("iroha(sasaki)", "iroha(sasaki)", "iroha(sasaki)", "Harutya", "Harutya", "Harutya", "Unknown artist"),
            songs.map { it.toTrack().artist })
        assertEquals(listOf(270L, 301L, 331L, 225L, 160L, 179L, 83L), songs.map { it.durationMs / 1000 })
        assertTrue(songs[0].title.startsWith("影見 - Kagemi (feat. HATS"))
        assertTrue(songs[1].title.startsWith("はなゆりかご"))
        assertEquals("炉心融解 (feat. MAYU)", songs[2].title)
        assertEquals("Q&A - Q and A", songs[5].title)
    }

    @Test fun filteredDuplicateRepairsOnlyMissingArtistAndKeepsMixedOrder() {
        val mixed = YtmParser.songsDeep(fixture("harutyaID"))
        val filtered = YtmParser.songsDeep(fixture("harutyaSong")).single()
        assertEquals(mixed.first().videoId, filtered.videoId)
        assertEquals("Harutya", filtered.artist)
        val missing = mixed.first().copy(artist = "Unknown artist")
        assertEquals(mixed, YtmParser.mergeSongs(listOf(missing) + mixed.drop(1) + filtered))
        assertEquals(mixed, YtmParser.mergeSongs(mixed + filtered.copy(artist = "Other")))
    }

    @Test fun searchSelectionAndDownloadKeepTheSameCreditsAsPlaylist() {
        val mixed = YtmParser.songsDeep(fixture("harutyaID"))
        val filtered = fixture("harutyaSong")
        val playlist = YtmParser.parsePlaylistPage(JsonParser.parseString("""{
            "continuationContents":{"musicPlaylistShelfContinuation":{"contents":[$filtered]}}
        }""")).songs.single()
        val songs = YtmParser.mergeSongs(mixed + YtmParser.songsDeep(filtered))
        val page = resultSections("harutya", YtmSearchUiState("harutya", songs = songs), hasLocal = true)
        assertEquals(listOf(ResultSection.YouTubeMusic, ResultSection.Local), page.sections)
        assertEquals(mixed.map { it.videoId }, page.youtube.songs.map { it.videoId })
        assertEquals("Harutya", playlist.artist)
        for (song in page.youtube.songs) {
            assertEquals(playlist.artist, song.searchItem().subtitle)
            assertEquals(playlist.artist, song.toTrack().artist)
            assertEquals(song.durationMs, song.searchItem().durationMs)
        }
    }

    @Test fun filteredCollaboratorsEnrichTheSameArtistWithoutReplacingTheMixedRow() {
        val mixed = YtmParser.songsDeep(fixture("harutyaID"))
        val filtered = fixture("harutyaSong")
        val runs = filtered.asJsonObject.getAsJsonObject("musicResponsiveListItemRenderer")
            .getAsJsonArray("flexColumns")[1].asJsonObject.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
            .getAsJsonObject("text").getAsJsonArray("runs")
        val collaborator = runs[0].deepCopy().asJsonObject.apply { addProperty("text", "Guest") }
        runs.set(1, JsonParser.parseString("""{"text":" & "}"""))
        runs.set(2, collaborator)
        val complete = YtmParser.songsDeep(filtered).single()
        assertEquals("Harutya, Guest", complete.artist)
        val merged = YtmParser.mergeSongs(mixed + complete + mixed)
        assertEquals(listOf(mixed.first().copy(artist = "Harutya, Guest")) + mixed.drop(1), merged)
        val plain = complete.copy(artist = "Harutya & Guest")
        assertEquals(plain.artist, YtmParser.mergeSongs(mixed + plain).first().artist)
    }

    @Test fun blankOrPlaceholderCannotMaskAValidCredit() {
        val full = YtmParser.songsDeep(fixture("harutyaSong")).single()
        val empty = full.copy(artist = "   ")
        val placeholder = full.copy(artist = "Unknown Artist")
        assertEquals(full, YtmParser.mergeSongs(listOf(empty, placeholder, full, empty)).single())
        assertEquals("Harutya", song("Song • Unknown artist • 3:45",
            ""","shortBylineText":{"runs":[{"text":"Harutya"}]}""").artist)
    }

    @Test fun albumCardNeverSuppliesArtistAndChildCreditBeatsCardTitle() {
        val card = fixture("harutyaID").toString()
        val album = JsonParser.parseString(card.replace("MUSIC_PAGE_TYPE_ARTIST", "MUSIC_PAGE_TYPE_ALBUM"))
        assertTrue(YtmParser.songsDeep(album).all { it.artist == "Unknown artist" })
        val differentOwner = JsonParser.parseString(card.replace("Harutya", "Different artist"))
        differentOwner.asJsonObject.getAsJsonObject("musicCardShelfRenderer").getAsJsonArray("contents")
            .set(0, fixture("harutyaSong"))
        assertEquals(listOf("Harutya", "Different artist", "Different artist"),
            YtmParser.songsDeep(differentOwner).map { it.artist })
    }

    private fun row(text: String, extra: String = "", runs: String = """{"text":"$text"}""") = """
        {"musicResponsiveListItemRenderer":{
          "playlistItemData":{"videoId":"v"},
          "flexColumns":[
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Title"}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[$runs]}}}
          ]$extra
        }}
    """

    private fun song(text: String, extra: String = "") =
        YtmParser.songsDeep(JsonParser.parseString(row(text, extra))).single()

    @Test fun explicitCreditWinsWithoutUcPrefix() {
        for (type in listOf("ARTIST", "USER_CHANNEL")) {
            val runs = """{"text":"Song • "},{"text":"iroha(sasaki)","navigationEndpoint":{"browseEndpoint":{
                "browseId":"other","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{
                "pageType":"MUSIC_PAGE_TYPE_$type"}}}}},{"text":" • Album • 4:30"}"""
            val result = YtmParser.songsDeep(JsonParser.parseString(row("", runs = runs))).single()
            assertEquals("iroha(sasaki)", result.artist)
            assertEquals(270000L, result.durationMs)
        }
    }

    @Test fun plainTextAndLocalizedMetadata() {
        for (type in listOf("Song", "Lagu", "動画", "曲", "Single", "EP", "Album", "Episode")) {
            assertEquals("Artist", song("$type • Artist • 5:31").artist)
        }
        assertEquals("Channel Name", song("Video • Channel Name • 1.2M views • 5:01").artist)
        assertEquals("21 Savage", song("21 Savage · 300K plays · 2025 · 1:02:03").artist)
        assertEquals("Unknown artist", song("Video • 300K plays • 2025 • 1:02:03").artist)
        assertEquals(179000L, song("Lagu • Harucha • 2.59").durationMs)
        val fixed = song("Song • Artist", ""","fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{
            "text":{"runs":[{"text":"5:31"}]}}}]""")
        assertEquals(331000L, fixed.durationMs)
        assertEquals("Artist", fixed.artist)
    }

    @Test fun collaboratorsAndAlternateBylines() {
        assertEquals("Artist A & Artist B", song("Song • Artist A & Artist B • 3:20").artist)
        for (separator in listOf(", ", " & ", "")) {
            val runs = """{"text":"Artist A"},{"text":"$separator"},{"text":"Artist B"},{"text":", "}"""
            assertEquals("Artist A, Artist B", YtmParser.songsDeep(JsonParser.parseString(row("", runs = runs))).single().artist)
        }
        for (field in listOf("subtitle", "shortBylineText", "longBylineText")) {
            assertEquals("Harutya", song("Song • 3:45", ""","$field":{"runs":[{"text":"Harutya"}]}""").artist)
        }
    }

    @Test fun linkedArtistNamesAreNotTypeWordsYearsOrDelimiters() {
        val filtered = fixture("harutyaSong").toString()
        for (name in listOf("1975", "EP", "&TEAM", "A·B")) {
            val song = YtmParser.songsDeep(JsonParser.parseString(filtered.replace("Harutya", name))).single()
            assertEquals(name, song.artist)
            assertEquals("Omoi (Acoustic Ver.)", song.album)
        }
        assertEquals("&TEAM", song("Song • &TEAM • 5:01").artist)
    }

    @Test fun translatedVideoMetricsNeverBecomeArtistNames() {
        for ((type, views) in listOf("動画" to "120万 回視聴", "동영상" to "조회수 30만회",
            "视频" to "120万次观看", "Video" to "1,2 jt x ditonton")) {
            val video = song("$type · Channel Name · $views · 5:01")
            assertEquals("Channel Name", video.artist)
            assertTrue(video.isVideo)
            assertEquals(301000L, video.durationMs)
            assertEquals("Unknown artist", song("$type · $views · 5:01").artist)
        }
    }

    @Test fun missingEndpointStillAllowsPlainTextArtist() {
        val runs = """{"text":"曲 • "},{"text":"Artist A","navigationEndpoint":null},{"text":" & "},
            {"text":"Artist B"},{"text":" • 5:31"}"""
        val song = YtmParser.songsDeep(JsonParser.parseString(row("", runs = runs))).single()
        assertEquals("Artist A, Artist B", song.artist)
        assertEquals(331000L, song.durationMs)
    }

    @Test fun browseCardsKeepOriginalAudienceText() {
        for ((name, audience) in listOf("Kazama Iroha" to "13.1K subscribers", "ILLIT" to "388M monthly audience")) {
            val json = row("Artist • $audience", ""","navigationEndpoint":{"browseEndpoint":{"browseId":"UC1"}}""")
                .replace("Title", name).replace(""""playlistItemData":{"videoId":"v"},""", "")
            val card = YtmParser.libraryCards(JsonParser.parseString(json)).single()
            assertEquals(name, card.title)
            assertEquals("Artist • $audience", card.subtitle)
        }
    }
}
