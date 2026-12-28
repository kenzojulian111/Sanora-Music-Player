package com.sonora.ui.nowplaying

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.sonora.ui.theme.SonoraTokens
import com.sonora.data.DownloadStage
import com.sonora.data.Track
import com.sonora.player.PlayerTheme
import com.sonora.ui.components.FloatingMenuState
import com.sonora.ui.components.GlassTier
import com.sonora.ui.components.floatingMenuOrigin
import com.sonora.ui.components.playerMenuStyle
import com.sonora.ui.nowplaying.PlayerAction.*
import org.junit.Assert.*
import org.junit.Test

class PlayerMenuTest {
    private val local = Track("local:1", "content://example/1", "Song", "Artist", "Album", 90_000, null, null)
    private val url = "ytm://watch/abcdefghijk"
    private val stream = local.copy(id = "ytm:abcdefghijk", uri = url, videoUri = url)
    private val links = PlayerMenuLinks(enqueue = {}, canAddToPlaylist = true, openAlbum = {}, openArtist = {}, openDownloads = {})

    @Test fun availableActionsKeepTheirGroupsAndOrder() {
        assertEquals(listOf(
            listOf(Style, Video), listOf(Playlist), listOf(Radio, Next, Queue, Download),
            listOf(Album, Artist, Info), listOf(Search, Timing),
        ), playerActionGroups(stream, PlayerTheme.Default, true, links, autoPlay = false))
        assertEquals(listOf(
            listOf(Style), listOf(Playlist), listOf(Next, Queue), listOf(Album, Artist, Info), listOf(Search),
        ), playerActionGroups(local, PlayerTheme.Cassette, false, links, autoPlay = false))
    }

    @Test fun noInertRowsOrEmptyDividers() {
        assertEquals(listOf(listOf(Style)), playerActionGroups(null, PlayerTheme.Default, true,
            links.copy(downloaded = true), autoPlay = false))
        assertEquals(listOf(listOf(Style), listOf(Info), listOf(Search)),
            playerActionGroups(local, PlayerTheme.Vinyl, false, PlayerMenuLinks(), autoPlay = false))
        val unnamed = local.copy(album = " ", artist = "")
        val rows = playerActionGroups(unnamed, PlayerTheme.Poster, true, links, autoPlay = false).flatten()
        assertFalse(Album in rows || Artist in rows)
    }

    @Test fun radioRequiresAStreamWithAutoPlayOffAndVideoRequiresTheExactMarker() {
        fun actions(track: Track, autoPlay: Boolean, theme: PlayerTheme = PlayerTheme.Default) =
            playerActionGroups(track, theme, true, links, autoPlay).flatten()
        assertFalse(Radio in actions(stream, true))
        assertFalse(Video in actions(stream, false, PlayerTheme.Video))
        val audioOnly = actions(stream.copy(videoUri = null), false)
        assertTrue(Radio in audioOnly && Video !in audioOnly)
        for (track in listOf(stream.copy(isDownloaded = true), stream.copy(id = "ytm:other"), local)) {
            val rows = actions(track, false)
            assertFalse(Radio in rows || Video in rows || Download in rows)
        }
        val saved = playerActionGroups(local.copy(isDownloaded = true), PlayerTheme.Default, false,
            links.copy(downloaded = true), autoPlay = false).flatten()
        assertTrue(Download in saved && Radio !in saved)
    }

    @Test fun activeAndCompletedDownloadsOpenTheirStatusInsteadOfStartingDuplicateWork() {
        for (stage in listOf(DownloadStage.Queued, DownloadStage.Downloading(45, 45, 100),
            DownloadStage.Remuxing, DownloadStage.Completed)) assertTrue(showExistingDownload(false, stage))
        for (stage in listOf(null, DownloadStage.Failed("offline"), DownloadStage.Cancelled)) {
            assertFalse(showExistingDownload(false, stage))
            assertTrue(showExistingDownload(true, stage))
        }
    }

    @Test fun shareOnlyIncludesPublicVideoLinks() {
        assertEquals("Song — Artist\nhttps://music.youtube.com/watch?v=abcdefghijk", trackShareText("Song", "Artist", stream))
        for (track in listOf(local, stream.copy(isDownloaded = true),
            stream.copy(id = "ytm:abcd?secret", uri = "ytm://watch/abcd?secret"))) {
            assertEquals("Song — Artist", trackShareText("Song", "Artist", track))
        }
    }

    @Test fun anchorUsesRootCoordinatesClampedToPanelAndHasAFiniteFallback() {
        val panel = Rect(100f, 200f, 400f, 600f)
        assertEquals(TransformOrigin(.8f, .2f), floatingMenuOrigin(Rect(320f, 260f, 360f, 300f), panel))
        assertEquals(TransformOrigin(0f, 1f), floatingMenuOrigin(Rect(0f, 650f, 40f, 690f), panel))
        val fallback = TransformOrigin(.9f, .35f)
        assertEquals(fallback, floatingMenuOrigin(panel, null))
        assertEquals(fallback, floatingMenuOrigin(null, panel))
        assertEquals(fallback, floatingMenuOrigin(Rect.Zero, panel))
        assertEquals(fallback, floatingMenuOrigin(panel, Rect(0f, 0f, Float.NaN, 1f)))
    }

    @Test fun closeDefersAndDeduplicatesActionsUntilTheMatchingExitEnds() {
        val menu = FloatingMenuState { false }
        menu.show(null)
        menu.close { fail("Stale exit") }
        val stale = menu.phase
        menu.show(null)
        var calls = 0
        menu.close { assertFalse(menu.mounted); calls++ }
        menu.close { fail("Double tap") }
        menu.finishClose(stale)
        assertTrue(menu.mounted && menu.closing && calls == 0)
        menu.finishClose()
        menu.finishClose()
        assertEquals(1, calls)
        val reduced = FloatingMenuState { true }
        reduced.show(null)
        reduced.close { calls++ }
        assertFalse(reduced.mounted)
        assertEquals(2, calls)
    }

    @Test fun whiteArtworkKeepsSmallLabelsAndGoldActionsLegible() {
        for (api in listOf(26, 31, 33)) {
            val style = playerMenuStyle(api, false)
            val white = if (api < 31) 1f - style.scrimAlpha else .64f // ArtworkFilter white point
            val tinted = style.tint.copy(style.topAlpha).compositeOver(Color(white, white, white))
            for (i in 0..10) {
                val sheen = style.sheenAlpha * i / 10f
                val shade = style.labelShade + (style.sheenAlpha + .01f) * i / 10f
                val surface = Color.Black.copy(shade).compositeOver(Color.White.copy(sheen).compositeOver(tinted))
                for (text in listOf(Color.White.copy(.92f), Color.White.copy(.65f), SonoraTokens.Accent)) {
                    val contrast = (text.compositeOver(surface).luminance() + .05f) / (surface.luminance() + .05f)
                    assertTrue("API $api contrast $contrast", contrast >= 4.5f)
                }
            }
        }
    }

    @Test fun playerGlassUsesTheAvailableTierAndHonorsReducedEffects() {
        for (api in 26..36) {
            val style = playerMenuStyle(api, false)
            val tier = when {
                api < 31 -> GlassTier.Frost
                api < 33 -> GlassTier.Blur
                else -> GlassTier.Lens
            }
            assertEquals(tier, style.tier)
            assertEquals(if (api >= 31) 28 else 0, style.blurDp)
            assertEquals(Color(0xFF1A181B), style.tint)
            assertTrue(style.topAlpha in .48f..0.62f && style.bottomAlpha in style.topAlpha..0.62f)
            assertTrue(style.scrimAlpha in .22f..0.32f)
            assertEquals(GlassTier.Frost, playerMenuStyle(api, true).tier)
        }
    }
}
