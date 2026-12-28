package com.sonora.ytm

import com.google.gson.JsonParser
import com.sonora.data.isYtmMusicVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtmParserTest {

    private fun songRowJson(videoType: String?, square: Boolean = true, durationInFixed: Boolean = false) = """
        {
          "musicResponsiveListItemRenderer": {
            "playlistItemData": {"videoId": "dQw4w9WgXcQ"},
            "flexColumns": [
              {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [
                {"text": "Never Gonna Give You Up"}
              ]}}},
              {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [
                {"text": "Rick Astley", "navigationEndpoint": {"browseEndpoint": {"browseId": "UCuAXFkgDxqFKxF38iLSTBqQ"}}},
                {"text": " • "},
                {"text": "Whenever You Need Somebody", "navigationEndpoint": {"browseEndpoint": {"browseId": "MPRE123"}}},
                {"text": " • "},
                {"text": "3:33"}
              ]}}}
            ],
            "fixedColumns": [
              {"musicResponsiveListItemFixedColumnRenderer": {"text": {"runs": [{"text": "3:33"}]}}}
            ],
            "navigationEndpoint": {"watchEndpoint": {"videoId": "dQw4w9WgXcQ"${if (videoType != null) """,
              "watchEndpointMusicSupportedConfigs": {"watchEndpointMusicConfig": {"musicVideoType": "$videoType"}}""" else ""}}},
            "thumbnail": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [
              {"url": "https://img.example/60.jpg", "width": ${if (square) 60 else 320}, "height": ${if (square) 60 else 180}}
            ]}}}
          }
        }
    """.trimIndent()

    @Test fun catalogueSongParsesAsAtv() {
        val songs = YtmParser.songsDeep(JsonParser.parseString(songRowJson("MUSIC_VIDEO_TYPE_ATV")))
        assertEquals(1, songs.size)
        val song = songs.single()
        assertEquals("dQw4w9WgXcQ", song.videoId)
        assertEquals("Never Gonna Give You Up", song.title)
        assertEquals("Rick Astley", song.artist)
        assertEquals("Whenever You Need Somebody", song.album)
        assertEquals(213_000, song.durationMs)
        assertEquals("ATV", song.videoType)
        assertFalse(song.isVideo)
        assertFalse(song.toTrack().isYtmMusicVideo())
        assertEquals("ytm:dQw4w9WgXcQ", song.toTrack().id)
        assertEquals("ytm://watch/dQw4w9WgXcQ", song.toTrack().uri)
    }

    @Test fun musicVideoParsesAsOmv() {
        val songs = YtmParser.songsDeep(JsonParser.parseString(songRowJson("MUSIC_VIDEO_TYPE_OMV", square = false)))
        val song = songs.single()
        assertEquals("OMV", song.videoType)
        assertTrue(song.isVideo)
        assertTrue(song.toTrack().isYtmMusicVideo())
    }

    @Test fun playlistUsesOverlayTypeEvenWhenThumbnailSuggestsOtherwise() {
        for (type in listOf("OMV", "ATV")) {
            val row = JsonParser.parseString(songRowJson("MUSIC_VIDEO_TYPE_$type", square = type == "OMV"))
                .asJsonObject.getAsJsonObject("musicResponsiveListItemRenderer")
            val endpoint = row.remove("navigationEndpoint")
            row.add("overlay", JsonParser.parseString("""{
                "musicItemThumbnailOverlayRenderer":{"content":{"musicPlayButtonRenderer":{"playNavigationEndpoint":$endpoint}}}
            }"""))
            val page = YtmParser.parsePlaylistPage(JsonParser.parseString("""{
                "musicPlaylistShelfRenderer":{"contents":[{"musicResponsiveListItemRenderer":$row}]}
            }"""))
            val track = page.songs.single().toTrack()
            assertEquals(type == "OMV", track.isYtmMusicVideo())
        }
    }

    @Test fun homeCardPrefersExplicitTypeOverAspectRatio() {
        val root = JsonParser.parseString("""{
            "musicCarouselShelfRenderer":{"contents":[
              {"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Audio"}]},"aspectRatio":"16_9",
                 "navigationEndpoint":{"watchEndpoint":{"videoId":"testaudio01","watchEndpointMusicSupportedConfigs":{
                     "watchEndpointMusicConfig":{"musicVideoType":"MUSIC_VIDEO_TYPE_ATV"}}}}}},
              {"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Video"}]},
                 "navigationEndpoint":{"watchEndpoint":{"videoId":"testvideo01","watchEndpointMusicSupportedConfigs":{
                     "watchEndpointMusicConfig":{"musicVideoType":"MUSIC_VIDEO_TYPE_OMV"}}}}}}
            ]}
        }""")
        val cards = YtmParser.homeSections(root).single().items
        assertFalse(requireNotNull(cards[0].toTrack()).isYtmMusicVideo())
        assertTrue(requireNotNull(cards[1].toTrack()).isYtmMusicVideo())
    }

    @Test fun playlistPageScopesToShelfAndReadsContinuation() {
        val json = """
        {"contents": {"twoColumnBrowseResultsRenderer": {"secondaryContents": {"sectionListRenderer": {"contents": [
          {"musicPlaylistShelfRenderer": {"contents": [
            ${songRowJson("MUSIC_VIDEO_TYPE_ATV")},
            {"continuationItemRenderer": {"continuationEndpoint": {"continuationCommand": {"token": "TOKEN123"}}}}
          ]}}
        ]}}}}}
        """.trimIndent()
        val page = YtmParser.parsePlaylistPage(JsonParser.parseString(json))
        assertEquals(1, page.songs.size)
        assertEquals("TOKEN123", page.continuation)
    }

    @Test fun homeSectionsParseCarousel() {
        val json = """
        {"contents": {"singleColumnBrowseResultsRenderer": {"tabs": [{"tabRenderer": {"content": {"sectionListRenderer": {"contents": [
          {"musicCarouselShelfRenderer": {
            "header": {"musicCarouselShelfBasicHeaderRenderer": {"title": {"runs": [{"text": "Listen again"}]}}},
            "contents": [
              {"musicTwoRowItemRenderer": {
                "title": {"runs": [{"text": "Yesterday"}]},
                "subtitle": {"runs": [{"text": "The Beatles"}]},
                "navigationEndpoint": {"watchEndpoint": {"videoId": "abc12345678"}},
                "thumbnailRenderer": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "https://img.example/x.jpg", "width": 60, "height": 60}]}}}
              }}
            ]
          }}
        ]}}}}]}}}
        """.trimIndent()
        val sections = YtmParser.homeSections(JsonParser.parseString(json))
        assertEquals(1, sections.size)
        assertEquals("Listen again", sections[0].title)
        assertEquals("abc12345678", sections[0].items.single().videoId)
    }

    @Test fun accountMenuKeepsThePublicHandleSeparateFromTheEmail() {
        val account = YtmParser.parseAccount(JsonParser.parseString("""{
            "activeAccountHeaderRenderer": {
                "accountName": {"simpleText": " Listener "},
                "channelHandle": {"runs": [{"text":"@"}, {"text":"music"}]},
                "email": {"simpleText":"private@example.invalid"},
                "accountPhoto": {"thumbnails":[{"url":"https://img.example/avatar.jpg"}]}
            }
        }"""))
        assertEquals(YtmAccount("Listener", "private@example.invalid", "https://img.example/avatar.jpg", "@music"), account)
    }

    @Test fun accountMenuReadsSimpleHandleAndHonoursItOverALegacyAlias() {
        val account = YtmParser.parseAccount(JsonParser.parseString("""{
            "activeAccountHeaderRenderer": {
                "accountName": {"runs":[{"text":"Active "}, {"text":"Channel"}]},
                "channelHandle": {"runs":[], "simpleText":" @channel_now "},
                "email": {"runs":[{"text":"@legacy"}]}
            }
        }"""))
        assertEquals(YtmAccount("Active Channel", handle = "@channel_now"), account)
    }

    @Test fun onlyAnExplicitLegacyHandleCanStandInForAMissingChannelHandle() {
        fun account(email: String) = YtmParser.parseAccount(JsonParser.parseString("""{
            "activeAccountHeaderRenderer": {
                "accountName": {"simpleText":"Listener"},
                "email": {"runs":[{"text":"$email"}]}
            }
        }"""))
        assertEquals(YtmAccount("Listener", handle = "@legacy"), account("@legacy"))
        assertEquals(YtmAccount("Listener", email = "private@example.invalid"), account("private@example.invalid"))
        for (invalid in listOf("", "name", "@", "@bad tag", "@private@example.invalid")) {
            assertEquals("", account(invalid)?.handle)
        }
    }

    @Test fun switchingChannelsKeepsEachPhotoAndHandleWithItsOwner() {
        val channels = YtmParser.parseAccountChannels(JsonParser.parseString("""[
            {"accountItem":{"accountName":{"simpleText":"One"},"pageId":"one",
                "channelHandle":{"simpleText":"@one"},
                "accountPhoto":{"thumbnails":[{"url":"https://example.invalid/one"}]}}},
            {"accountItem":{"accountName":{"simpleText":"Two"},"pageId":"two",
                "accountByline":{"simpleText":"private@example.invalid"}}},
            {"accountItem":{"accountName":{"simpleText":"Three"},"pageId":"three",
                "accountByline":{"simpleText":"@three"}}}
        ]"""))
        assertEquals(listOf("@one", "", "@three"), channels.map { it.handle })
        assertEquals(listOf("https://example.invalid/one", null, null), channels.map { it.artworkUrl })
    }

    @Test fun accountChannelsNormalizeTokens() {
        val json = """
        {"accountItem": {
          "accountName": {"runs": [{"text": "My Brand"}]},
          "channelHandle": {"runs": [{"text": "@mybrand"}]},
          "pageId": "PAGE42",
          "datasyncIdToken": "acc||del",
          "isSelected": true
        }}
        """.trimIndent()
        val channels = YtmParser.parseAccountChannels(JsonParser.parseString(json))
        assertEquals(1, channels.size)
        assertEquals("PAGE42", channels[0].pageId)
        assertEquals("del", channels[0].dataSyncId)
        assertTrue(channels[0].activeOnWeb)
    }

    @Test fun moodAndGenresParseAndDropShortcutGrid() {
        fun button(label: String, params: String, stripe: Long) = """
          {"musicNavigationButtonRenderer": {
            "buttonText": {"runs": [{"text": "$label"}]},
            "solid": {"leftStripeColor": $stripe},
            "clickCommand": {"browseEndpoint": {"browseId": "FEmusic_moods_and_genres_category", "params": "$params"}}
          }}"""
        val json = """
        {"contents": {"singleColumnBrowseResultsRenderer": {"tabs": [{"tabRenderer": {"content": {"sectionListRenderer": {"contents": [
          {"gridRenderer": {"header": {"gridHeaderRenderer": {"title": {"runs": [{"text": "For you"}]}}},
            "items": [${button("Chill", "p1", 4288988671)}]}},
          {"gridRenderer": {"header": {"gridHeaderRenderer": {"title": {"runs": [{"text": "Moods & moments"}]}}},
            "items": [${button("Chill", "p1", 4288988671)}, ${button("Energize", "p2", 4294950912)}]}},
          {"gridRenderer": {"header": {"gridHeaderRenderer": {"title": {"runs": [{"text": "Genres"}]}}},
            "items": [${button("Arabic", "p9", 4278190335)}]}}
        ]}}}}]}}}
        """.trimIndent()
        val sections = YtmParser.parseMoodAndGenres(JsonParser.parseString(json))
        assertEquals(listOf("Moods & moments", "Genres"), sections.map { it.title })
        val chill = sections[0].items[0]
        assertEquals("Chill", chill.label)
        assertEquals("FEmusic_moods_and_genres_category", chill.browseId)
        assertEquals("p1", chill.params)
        assertEquals(4288988671L, chill.stripeColor)
        assertEquals("Arabic", sections[1].items.single().label)
    }

    @Test fun durationTextParses() {
        assertEquals(213_000, YtmParser.parseDurationText("3:33"))
        assertEquals(3_723_000, YtmParser.parseDurationText("1:02:03"))
        assertEquals(0, YtmParser.parseDurationText("n/a"))
        assertEquals(0, YtmParser.parseDurationText(null))
    }
}
