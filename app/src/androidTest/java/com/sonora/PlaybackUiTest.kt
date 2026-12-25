package com.sonora

import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asAndroidBitmap
import com.sonora.player.ReplayState
import kotlinx.coroutines.flow.MutableStateFlow
import com.sonora.player.LibraryState
import com.sonora.player.PlayerTheme
import com.sonora.player.SonoraSettings
import com.sonora.ui.SonoraAppScaffold
import com.sonora.ui.library.LocalFilter
import com.sonora.ui.library.albumKey
import com.sonora.ui.library.searchResultsItems
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.sonora.core.audio.*
import com.sonora.data.*
import com.sonora.playback.PlaybackState
import com.sonora.ui.nowplaying.NowPlayingScreen
import com.sonora.ui.nowplaying.VideoOverlay
import com.sonora.ui.nowplaying.rememberPlayerMotion
import com.sonora.ui.profile.ProfilePopoverSheet
import com.sonora.ui.theme.SonoraTheme
import kotlinx.coroutines.*
import org.junit.*

class PlaybackUiTest {
    @get:Rule val ui=createComposeRule()
    private val song=Track("fixture", "", "Test track", "Test artist", "Test album", 60000, "audio/flac", null)
    private fun player(seek: (Long) -> Unit = {}, track: Track = song, close:()->Unit={}) {
        ui.setContent { SonoraTheme {
            NowPlayingScreen(PlaybackState(currentId=track.id,title=track.title,durationMs=track.durationMs),track,
                AudioSignalPathDiagnostics(source=SourceStreamInfo(96000,24,2,5760000,"audio/flac")),
                false,{},{},rememberPlayerMotion(true) { if (!it) close() },{},seek,{},{},{},{},{},{},emptyList())
        } }
    }
    @Test fun youtubeMusicAccountActionsRequireASignedInSession() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("liveMusic") == "true")
        ui.setContent { SonoraTheme { androidx.compose.foundation.layout.Column {
            com.sonora.ui.settings.ConnectedServices()
        } } }
        ui.waitUntil(12000) { ui.onAllNodesWithText("Manage").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Manage").performClick()
        ui.waitUntil(12000) { ui.onAllNodesWithText("Listen as").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Switch channel").assertHasClickAction()
        ui.onNodeWithText("My channels").assertHasClickAction()
        ui.onNodeWithText("Add account").assertHasClickAction()
        ui.onAllNodesWithText("Sign out").onFirst().assertHasClickAction()
    }

    @Test fun connectedServicesOnlyOfferConfiguredIntegrations() {
        ui.setContent { SonoraTheme { androidx.compose.foundation.layout.Column {
            com.sonora.ui.settings.ConnectedServices()
        } } }
        ui.waitUntil(12000) { ui.onAllNodesWithText("Max FLAC quality").fetchSemanticsNodes().isNotEmpty() }
        listOf("YouTube Music", "Streaming · Video & Audio", "Qobuz", "Native FLAC engine", "Max FLAC quality")
            .forEach { ui.onNodeWithText(it).assertExists() }
        listOf("SPOTIFY", "Spotify", "Apple Music", "Unavailable in this build", "Open app")
            .forEach { ui.onAllNodesWithText(it, substring = true).assertCountEquals(0) }
    }

    @Test fun localSearchExpandsAlbumsAndFindsPlaylistByName() {
        val tracks = List(4) { song.copy(id = "song$it", album = "Release $it") }
        val bonus = tracks.first().copy(id = "bonus", bitDepth = 24, sampleRate = 96000)
        val library = LibraryState(tracks = tracks + bonus, playlists = listOf(PlaylistEntity("set", "Release mix")))
        val albumGroups = library.tracks.groupBy(::albumKey)
        val filter = mutableStateOf(LocalFilter.All)
        var opened: Pair<String, String?>? = null
        ui.setContent { SonoraTheme {
            LazyColumn {
                searchResultsItems("Release", tracks, library, albumGroups, null, false,
                    { page, id -> opened = page to id }, { _, _ -> }, filter.value, { filter.value = it })
            }
        } }
        ui.onNodeWithText("Release 3").assertDoesNotExist()
        ui.onNode(hasText("Release 0") and hasText("MIX")).assertIsDisplayed()
        ui.onNode(hasText("Albums") and isNotSelected()).performClick()
        ui.onNodeWithText("Albums").assertIsSelected()
        ui.onNodeWithText("Release 3").performClick()
        Assert.assertEquals("album" to albumKey(tracks.last()), opened)
        ui.onNode(hasScrollToIndexAction() and hasAnyAncestor(hasScrollToIndexAction()))
            .performScrollToNode(hasText("Playlists"))
        ui.onNodeWithText("Playlists").performClick().assertIsSelected()
        ui.onNodeWithText("Release mix").performClick()
        Assert.assertEquals("playlist" to "set", opened)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun themePreviewAndWidePlayer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val cover = android.graphics.Bitmap.createBitmap(512,512,android.graphics.Bitmap.Config.ARGB_8888)
        context.getDrawable(R.drawable.sonora_mark)!!.apply { setBounds(0,0,512,512); draw(android.graphics.Canvas(cover)) }
        fun snapshot(name: String) {
            if (InstrumentationRegistry.getArguments().getString("screenshots") != "true") return
            val bitmap = ui.onRoot().captureToImage().asAndroidBitmap()
            context.cacheDir.resolve("$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        }
        val theme = mutableStateOf(PlayerTheme.Default)
        val fixture = song.copy(id="layout-fixture", lyrics="[00:00]Previous lyric\n[01:19]Active lyric")
        val seeks = mutableListOf<Long>()
        val wide = mutableStateOf(false)
        ui.setContent { SonoraTheme {
            val size = if (wide.value) androidx.compose.ui.unit.DpSize(760.dp, 360.dp) else androidx.compose.ui.unit.DpSize(360.dp, 760.dp)
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
                NowPlayingScreen(PlaybackState(currentId=fixture.id, title="Piano in the Dark", artist="Nina", album="Local Music", positionMs=80000,durationMs=242000), fixture,
                    AudioSignalPathDiagnostics(source=SourceStreamInfo(96000,24,2,23232000,"audio/flac")), false, {}, {}, rememberPlayerMotion(true) {},
                    {}, { seeks.add(it) }, {}, {}, {}, {}, {}, {}, emptyList(), thumbnail=cover, theme=theme.value, onTheme={theme.value=it})
            }
        } }
        val style = ui.onNodeWithContentDescription("Player layout")
        val art = ui.onNodeWithContentDescription("Now Playing artwork")
        fun bounds(description: String) = ui.onNodeWithContentDescription(description)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        fun textBounds(text: String) = ui.onNodeWithText(text).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        fun checkDisc() {
            ui.onNodeWithText("96.0 kHz", substring = true).assertIsDisplayed()
            val disc = ui.onNodeWithTag("vinyl-disc", useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val panel = art.fetchSemanticsNode().boundsInRoot
            val hub = ui.onNodeWithTag("vinyl-spindle", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
            val expected = if (wide.value) .245f else .17f
            Assert.assertEquals(expected, (hub.x - panel.left) / panel.width, .02f)
            Assert.assertTrue(disc.height > panel.height * .76f && disc.bottom <= panel.bottom)
            Assert.assertTrue(disc.right < panel.right && disc.right > panel.left + panel.width * .64f)
            Assert.assertEquals(panel.left, disc.left, 1f)
        }
        fun openPicker() {
            style.performClick()
            ui.waitUntilExactlyOneExists(hasText("Now Playing layout"), 5000)
        }
        openPicker()
        ui.onNodeWithText("Vinyl").performClick().assertIsSelected()
        ui.onNodeWithText("Cancel").performClick()
        ui.runOnIdle { Assert.assertEquals("Default", theme.value.name) }
        for (choice in PlayerTheme.entries) {
            openPicker()
            ui.onNodeWithText(choice.name).performClick().assertIsSelected()
            ui.onNodeWithText("Apply").performClick()
            art.assertIsDisplayed().assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, choice.name))
            if (choice == PlayerTheme.Video) {
                ui.onNodeWithText("No video stream for local track").assertIsDisplayed()
                ui.onNodeWithContentDescription("Music video").assertDoesNotExist()
                ui.onNodeWithContentDescription("Video quality").assertDoesNotExist()
                val frame = bounds("Now Playing artwork")
                Assert.assertEquals(16f / 9f, frame.width / frame.height, .02f)
                ui.onNodeWithContentDescription("Playback position").performScrollTo().assertIsDisplayed()
            }
            if (choice == PlayerTheme.Vinyl) {
                checkDisc()
                val buttons = listOf("Previous track", "Start playback", "Next track").map(::bounds)
                val progress = bounds("Playback position")
                Assert.assertTrue("Rail $buttons overlaps progress $progress", buttons.last().bottom <= progress.top)
                Assert.assertTrue(buttons.zipWithNext().all { (a, b) -> a.center.x == b.center.x && a.bottom <= b.top })
            }
            snapshot(choice.name)
            ui.runOnIdle { wide.value = true }
            snapshot("Wide$choice")
            if (choice == PlayerTheme.Cassette) {
                // The landscape deck is a full-screen tape with a hidden toolbar, not a split pane.
                ui.onNodeWithText("Piano in the Dark").assertIsDisplayed()
                ui.onNodeWithText("96.0 kHz", substring = true).assertIsDisplayed()
                ui.runOnIdle { wide.value = false }
                continue
            }
            val close = bounds("Close Now Playing")
            val picker = bounds("Player layout")
            Assert.assertTrue(close.top >= 0 && close.right <= picker.left)
            val artwork = art.fetchSemanticsNode().boundsInRoot
            if (choice == PlayerTheme.Poster) {
                val curve = bounds("Curved playback position")
                Assert.assertEquals(artwork.left, curve.left, 1f)
                Assert.assertEquals(artwork.right, curve.right, 1f)
                Assert.assertTrue(close.right <= artwork.right)
                val elapsed = textBounds("1:20")
                val remaining = textBounds("-2:42")
                Assert.assertTrue(elapsed.left >= curve.left && elapsed.right < curve.center.x)
                Assert.assertTrue(remaining.left > curve.center.x && remaining.right <= curve.right)
                Assert.assertTrue(remaining.bottom < elapsed.bottom && elapsed.bottom < artwork.bottom)
                val buttons = listOf("Player layout", "Track options", "Like track", "Previous track", "Start playback", "Next track").map(::bounds)
                Assert.assertTrue(buttons.first().left >= artwork.right)
                Assert.assertTrue(buttons.zipWithNext().all { (a,b) -> kotlin.math.abs(a.center.y - b.center.y) < 1f && a.right <= b.left })
                val title = textBounds("Piano in the Dark")
                val line = textBounds("Active lyric")
                Assert.assertTrue(title.left >= artwork.right && title.bottom <= line.top && line.bottom <= picker.top)
                val volume = bounds("Media volume")
                val footer = listOf("Synchronized lyrics", "Audio output", "Up Next queue").map(::bounds)
                val output = textBounds("• Output unverified")
                Assert.assertTrue(volume.left >= artwork.right && volume.top >= picker.bottom)
                Assert.assertTrue(footer.all { it.left >= artwork.right && it.top >= volume.bottom && it.bottom <= output.top })
                Assert.assertTrue(output.left >= artwork.right && output.bottom <= curve.bottom)
                val scrub = ui.onNodeWithContentDescription("Curved playback position")
                scrub.performTouchInput {
                    down(center.copy(x = width * .1f, y = height * .85f))
                    moveTo(center.copy(x = width * .6f, y = height * .85f), 150)
                }
                ui.runOnIdle { Assert.assertTrue("Expected live local scrub: $seeks", seeks.last() in 144000L..146000L) }
                scrub.performTouchInput { moveTo(center.copy(x = width * 1.1f, y = height * .85f), 120); up() }
                ui.runOnIdle { Assert.assertEquals(242000L, seeks.last()) }
            } else {
                if (choice == PlayerTheme.Vinyl) {
                    checkDisc()
                    Assert.assertTrue(close.left >= artwork.right)
                    Assert.assertTrue(textBounds("Piano in the Dark").right <= picker.left)
                    ui.onNodeWithContentDescription("Up Next queue").assertIsDisplayed()
                } else if (choice == PlayerTheme.Video) {
                    Assert.assertTrue(close.bottom <= artwork.top)
                    ui.onNodeWithText("No video stream for local track").assertIsDisplayed()
                } else {
                    Assert.assertTrue(picker.right <= artwork.right)
                }
                val seek = ui.onNodeWithContentDescription("Playback position").performScrollTo()
                Assert.assertTrue(artwork.right <= seek.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.left)
                ui.onNodeWithContentDescription("Up Next queue").performScrollTo().assertIsDisplayed()
            }
            ui.runOnIdle { wide.value = false }
        }
    }
    @Test fun audioOnlyYtmHasNoVideoSurfaceOrQualityBadge() {
        val track = song.copy(id = "ytm:art", uri = "ytm://watch/art", mimeType = "audio/opus")
        ui.setContent { SonoraTheme {
            NowPlayingScreen(PlaybackState(currentId=track.id,title=track.title,durationMs=track.durationMs),track,
                AudioSignalPathDiagnostics(source=SourceStreamInfo(48000,null,2,2880000,"audio/opus")),
                false,{},{},rememberPlayerMotion(true) {},{},{},{},{},{},{},{},{},emptyList(),theme=PlayerTheme.Video)
        } }
        ui.onNodeWithText("Audio-only track").assertIsDisplayed()
        ui.onNodeWithContentDescription("Music video").assertDoesNotExist()
        ui.onNodeWithContentDescription("Enter fullscreen").assertDoesNotExist()
        ui.onNodeWithContentDescription("Video quality").assertDoesNotExist()
    }

    @Test fun qualityChoiceIsNotAdvertisedAsDecodedAndFullscreenKeepsTransport() {
        val fullscreen = mutableStateOf(false)
        var requested: Int? = null
        var toggles = 0
        ui.setContent { SonoraTheme {
            Box(Modifier.fillMaxSize()) {
                VideoOverlay("Fixture", false, fullscreen.value, { fullscreen.value = it }, 360,
                    listOf(720, 360, 720), requested, { requested = it }, { toggles++ }) {
                    androidx.compose.material3.Text("Test seekbar")
                }
            }
        } }
        ui.onNodeWithText("SD").performClick()
        ui.onNodeWithText("1080p", substring = true).assertDoesNotExist()
        ui.onNodeWithText("720p", substring = true).performClick()
        ui.runOnIdle { Assert.assertEquals(720, requested) }
        ui.onNodeWithText("SD").assertIsDisplayed()
        ui.onNodeWithContentDescription("Enter fullscreen").performClick()
        ui.onNodeWithText("Test seekbar").assertIsDisplayed()
        ui.onNodeWithContentDescription("Start playback").performClick()
        ui.onNodeWithContentDescription("Exit fullscreen").performClick()
        ui.onNodeWithText("Test seekbar").assertDoesNotExist()
        ui.runOnIdle { Assert.assertEquals(1, toggles) }
    }

    @Test fun playingVideoHidesControlsAndTapRestoresThem() {
        ui.mainClock.autoAdvance = false
        ui.setContent { SonoraTheme {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalAccessibilityManager provides null) {
                Box(Modifier.fillMaxSize()) {
                    VideoOverlay("Fixture", true, false, {}, 720, listOf(720), null, {}, {}) {}
                }
            }
        } }
        val controls = ui.onNodeWithContentDescription("Enter fullscreen")
        ui.mainClock.advanceTimeBy(2_500)
        controls.assertIsDisplayed()
        ui.mainClock.advanceTimeBy(1_000)
        controls.assertDoesNotExist()
        ui.onRoot().performTouchInput { click(center) }
        ui.mainClock.advanceTimeBy(300)
        controls.assertIsDisplayed()
        ui.onRoot().performTouchInput { click(center) }
        ui.mainClock.advanceTimeBy(300)
        controls.assertDoesNotExist()
    }

    @Test fun miniPlayerGestures() {
        var skipped = 0
        var pulled = 0f
        var released = false
        val pull = object : com.sonora.ui.MiniPlayerPull {
            override fun drag(delta: Float) { pulled -= delta }
            override fun release(velocity: Float) { released = true }
            override fun cancel() = Assert.fail("Unexpected cancellation")
        }
        ui.setContent { SonoraTheme {
            com.sonora.ui.MiniPlayerBar(PlaybackState(currentId=song.id,title=song.title),null,
                {},{},{ skipped++ }, com.sonora.ui.components.backdrop.backdrops.rememberLayerBackdrop(),pull,{ skipped-- })
        } }
        val bar = ui.onNodeWithText(song.title)
        bar.performTouchInput { swipeLeft() }
        ui.runOnIdle { Assert.assertEquals(1,skipped) }
        bar.performTouchInput { swipeRight() }
        ui.runOnIdle { Assert.assertEquals(0,skipped) }
        bar.performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(-width * .3f, 0f), 80)
            moveBy(androidx.compose.ui.geometry.Offset(0f, -width * .5f), 120)
            up()
        }
        ui.runOnIdle { Assert.assertEquals(0, skipped) }
        bar.performTouchInput { swipe(center, center.copy(y=-400f),200) }
        ui.runOnIdle { Assert.assertTrue(released && pulled > 0); Assert.assertEquals(0,skipped) }
    }
    @Test fun regrabAndReverseTabBeforeLanding() {
        lateinit var pill: com.sonora.ui.GlassPillMotion
        ui.setContent {
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            pill = androidx.compose.runtime.remember { com.sonora.ui.GlassPillMotion(scope, 0) }
        }
        ui.mainClock.autoAdvance = false
        try {
            ui.runOnUiThread { pill.animateTo(3) }
            ui.mainClock.advanceTimeBy(80)
            ui.runOnUiThread {
                val x = pill.position
                Assert.assertTrue(x > 0f && x < 3f)
                pill.startDrag()
                pill.dragTo(x)
                Assert.assertEquals(x, pill.position, .001f)
                pill.release(1)
            }
            ui.mainClock.advanceTimeBy(1100)
            ui.runOnUiThread {
                Assert.assertTrue(pill.isFlat)
                Assert.assertEquals(1f, pill.position, .001f)
                pill.reduceMotion = true
                pill.animateTo(3)
                pill.startDrag()
                pill.dragTo(1.5f)
                Assert.assertEquals(1.5f, pill.position, .001f)
                pill.release(2)
                Assert.assertTrue(pill.isFlat)
                Assert.assertEquals(2f, pill.position, .001f)
            }
        } finally { ui.mainClock.autoAdvance = true }
    }

    @Test fun floatingDockNavigationAndPlayback() {
        val state = mutableStateOf(PlaybackState())
        var toggles = 0
        var skips = 0
        val restore = androidx.compose.ui.test.junit4.StateRestorationTester(ui)
        restore.setContent { SonoraTheme {
            SonoraAppScaffold(
                LibraryState(tracks = listOf(song, song.copy(id="hi", album="Hi album", bitDepth=24, sampleRate=96000))), state, AudioSignalPathDiagnostics(), true,
                onPermission = {}, onSettings = {}, onRefresh = {}, onAddFolder = {}, onRemoveFolder = {},
                onPlay = {}, onPlaySelection = { _, _ -> }, onPlayGroup = { _, _ -> }, onEnqueue = { _, _ -> },
                onToggle = { toggles++ }, onSeek = { Assert.fail("Unexpected seek") }, onNext = { skips++ },
                onPrevious = {}, onQueueSelect = {}, onMoveQueue = { _, _ -> },
                replay = MutableStateFlow(ReplayState()), onReplayRange = {},
                onFavorite = {}, onCreatePlaylist = {}, onAddToPlaylist = { _, _ -> }, onPinPlaylist = {},
                onRepeat = {}, onShuffle = {}, onBackend = {}, query = "", onQuery = {}, searchResults = emptyList(),
                appSettings = SonoraSettings(), backupStatus = "", onAppSettings = {}, onFullRescan = {},
                onExportBackup = {}, onImportBackup = {},
            )
        } }
        fun tab(label: String) = ui.onNode(hasText(label) and SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Tab))
        val start = ui.onNodeWithContentDescription("Start playback")
        start.assertDoesNotExist()
        tab("Home").assertIsSelected().performTouchInput { swipe(center, center.copy(x = center.x + width), 320) }
        tab("Library").assertIsSelected()
        tab("Search").performClick().assertIsSelected()
        tab("Albums").performClick().assertIsSelected()
        val filter = ui.onNodeWithText("Hi-Res \u00b7 1")
        filter.performClick()
        ui.onNodeWithText(song.album).assertDoesNotExist()
        ui.onNodeWithText("Hi album").assertIsDisplayed()
        tab("Library").performClick()
        tab("Albums").performClick()
        filter.assertIsSelected().performClick()
        ui.onNodeWithText(song.album).assertIsDisplayed()
        ui.runOnIdle {
            state.value = PlaybackState(currentId = song.id, title = song.title, artist = song.artist,
                durationMs = 60000, queue = listOf(song, song.copy(id = "second")))
        }
        start.performTouchInput { click() }
        ui.onNodeWithContentDescription("Next track").performTouchInput { click() }
        ui.runOnIdle {
            Assert.assertEquals(1, toggles)
            Assert.assertEquals(1, skips)
            state.value = state.value.copy(positionMs = 17000L)
        }
        val bar = ui.onNodeWithText(song.title)
        val close = ui.onNodeWithContentDescription("Close Now Playing")
        bar.performTouchInput { swipe(center, center.copy(y = -height.toFloat()), 440) }
        close.assertDoesNotExist()
        bar.performTouchInput {
            down(center)
            repeat(5) { moveBy(androidx.compose.ui.geometry.Offset(0f, -height * .5f), 14) }
            advanceEventTime(300)
            up()
        }
        close.assertDoesNotExist()
        bar.performTouchInput { swipe(center, center.copy(y = -height * 6f), 170) }
        close.assertIsDisplayed()
        ui.onNodeWithText("0:17").assertExists()
        close.performClick()
        close.assertDoesNotExist()
        tab("Albums").assertIsSelected()
        bar.performClick()
        close.assertIsDisplayed()
        ui.onNodeWithText("0:17").assertExists()

        restore.emulateSavedInstanceStateRestore()
        close.assertIsDisplayed()
        ui.onNodeWithText("0:17").assertExists()
        val art = ui.onNodeWithContentDescription("Now Playing artwork")
        val full = art.fetchSemanticsNode().boundsInRoot
        ui.onRoot().performTouchInput {
            down(center.copy(y = height * .20f))
            moveTo(center.copy(y = height * .55f), 240)
        }
        val held = art.fetchSemanticsNode().boundsInRoot
        Assert.assertTrue(held.width in (full.width * .35f)..(full.width * .85f))
        Assert.assertTrue(held.top > full.top && held.left > full.left)
        ui.onRoot().performTouchInput {
            moveTo(center.copy(y = height * .19f), 90)
            up()
        }
        close.assertIsDisplayed()
        Assert.assertEquals(full.width, art.fetchSemanticsNode().boundsInRoot.width, 1f)
        ui.onNodeWithText("0:17").assertExists()
    }
    @Test fun scrubbingCommitsOnceAndClampsAtTheEnd() {
        checkScrub("ytm:fixture", live = false)
    }
    @Test fun localScrubbingPreviewsAndClampsAtTheEnd() {
        checkScrub("local-fixture", live = true)
    }
    private fun checkScrub(trackId: String, live: Boolean) {
        val seeks = mutableListOf<Long>()
        player(seek = { seeks.add(it) }, track = song.copy(id=trackId, lyrics="[00:00]Test lyric"))
        ui.onNodeWithText("96.0 kHz", substring = true).assertIsDisplayed()
        ui.onNodeWithContentDescription("Media volume").assertIsDisplayed()
        val slider = ui.onNodeWithContentDescription("Playback position").performScrollTo()
        slider.performTouchInput {
            down(center.copy(x = width * .1f))
            moveTo(center.copy(x = width * .6f), 180)
            moveTo(center.copy(x = width * .8f), 100)
        }
        ui.runOnIdle {
            if (live) Assert.assertTrue("Expected a live local seek: $seeks", seeks.any { it in 1L until 60000L })
            else Assert.assertTrue("Stream reopened during preview: $seeks", seeks.isEmpty())
        }
        slider.performTouchInput { moveTo(center.copy(x = width * 1.05f), 90); up() }
        ui.runOnIdle {
            if (live) Assert.assertEquals(60000L, seeks.last())
            else Assert.assertEquals(listOf(60000L), seeks)
        }
    }
    @Test fun vinylFollowsArtwork() {
        fun art(color: Int) = android.graphics.Bitmap.createBitmap(64,64,android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val cover = mutableStateOf(art(android.graphics.Color.RED))
        ui.setContent { SonoraTheme {
            NowPlayingScreen(PlaybackState(currentId=song.id, title="Colour test", durationMs=242000), song,
                AudioSignalPathDiagnostics(), false, {}, {}, rememberPlayerMotion(true) {},
                {}, {}, {}, {}, {}, {}, {}, {}, emptyList(), thumbnail=cover.value, theme=com.sonora.player.PlayerTheme.Vinyl)
        } }
        fun background() = ui.onRoot().captureToImage().asAndroidBitmap().let { it.getPixel(it.width*3/4, it.height*3/4) }
        ui.waitUntil(5000) { val c=background(); android.graphics.Color.red(c)>android.graphics.Color.blue(c)+15 }
        ui.runOnIdle { cover.value=art(android.graphics.Color.BLUE) }
        ui.waitUntil(5000) { val c=background(); android.graphics.Color.blue(c)>android.graphics.Color.red(c)+15 }
    }
    @Test fun artworkContrastAndNeutralFallback() {
        val cover = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
        cover.eraseColor(android.graphics.Color.WHITE)
        Assert.assertNull(com.sonora.ui.nowplaying.PlayerArtwork.from(cover).wash)
        cover.eraseColor(android.graphics.Color.CYAN)
        val art = com.sonora.ui.nowplaying.PlayerArtwork.from(cover)
        Assert.assertSame(art, com.sonora.ui.nowplaying.PlayerArtwork.from(cover))
        Assert.assertNotNull(art.wash)
        val colors = art.palette
        Assert.assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(
            colors.onContainer.toArgb(), colors.container.toArgb()) >= 4.5)
    }
    @Test fun queueUsesSessionIndexAndOnlyCommitsOnRelease() {
        val after = (1..25).map { song.copy(id="next$it", title="Upcoming $it") }
        val state = mutableStateOf(PlaybackState(currentId=song.id, title=song.title, queueIndex=2,
            queue=listOf(song, song.copy(id="past", title="Already played"), song) + after))
        val moves = mutableListOf<Pair<Int, Int>>()
        ui.setContent { SonoraTheme {
            NowPlayingScreen(state.value, song, AudioSignalPathDiagnostics(), false,
                {}, {}, rememberPlayerMotion(true) {}, {}, {}, {}, {}, {}, {}, {}, {}, emptyList(),
                onMoveQueue={ from, to -> moves.add(from to to) })
        } }
        ui.onNodeWithContentDescription("Up Next queue").performScrollTo().performClick()
        ui.onNodeWithText("Already played").assertDoesNotExist()
        val handle = ui.onNodeWithContentDescription("Drag to reorder Upcoming 2", useUnmergedTree=true)
        handle.performTouchInput { swipe(center, center.copy(y=center.y+height*1.5f), 300) }
        ui.runOnIdle { Assert.assertEquals(listOf(4 to 5),moves) }
        ui.onNodeWithText("Select").performClick()
        ui.onNodeWithText("Upcoming 3").performClick()
        ui.runOnIdle { Assert.assertEquals(5 to 3,moves.last()) }
        handle.performTouchInput { down(center); moveTo(center.copy(y=center.y+height*1.5f), 200) }
        ui.runOnUiThread { state.value = state.value.copy(queueIndex=3,currentId=after.first().id) }
        ui.mainClock.advanceTimeBy(100)
        ui.onRoot().performTouchInput { up() }
        ui.runOnIdle { Assert.assertEquals(2,moves.size) }
        ui.onNodeWithText("Upcoming 3").performTouchInput { swipe(center,center.copy(y=-height*3f),250) }
        ui.onNodeWithContentDescription("Media volume").assertDoesNotExist()
        ui.onNodeWithText(song.title).performClick()
        ui.onNodeWithContentDescription("Media volume").assertIsDisplayed()
    }

    @Test fun providerWordTimesSurviveOfflineCache() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, LibraryDatabase::class.java).build()
        try {
            val plus = plusLine(org.json.JSONObject("""{"time":1000,"syllabus":[{"time":1000,"duration":500,"text":"hi "},{"time":1500,"duration":500,"text":"there"}]}"""))
            val ttml = betterLyrics("""<tt><body><p begin="1s"><span begin="1s" end="1.5s">hi</span> <span begin="1500ms" end="2s">there</span></p></body></tt>""")
            val qrc = betterLyrics("""<Lyric_1 LyricContent="[1000,1000]hi (1000,500)there(1500,500)"/>""")
            for ((provider, raw) in listOf(LyricsSource.Plus to plus, LyricsSource.Better to ttml,
                LyricsSource.Portato to qrc, LyricsSource.Unison to ttml)) {
                db.library().putCachedLyrics(CachedLyricsEntity(song.id,provider.id,raw,"",1L))
                val line = db.library().loadLyrics(song,provider).lines.single()
                Assert.assertEquals("hi there",line.text)
                Assert.assertEquals(5.5f,line.sungOffset(1750),.001f)
            }
        } finally { db.close() }
    }

    @Test fun lyricsFocusGlidesAndRestoresControls() {
        val fixture = song.copy(id="focus-fixture", lyrics=(0..24).joinToString("\n") { timedLine(it*2000L, "Verse $it") })
        val position = mutableStateOf(4000L)
        val playing = mutableStateOf(true)
        ui.setContent { SonoraTheme {
            NowPlayingScreen(PlaybackState(currentId=fixture.id,title=fixture.title,durationMs=60000,playing=playing.value),fixture,
                AudioSignalPathDiagnostics(),false,{},{},rememberPlayerMotion(true) {},
                {},{position.value=it},{},{},{},{},{},{},emptyList(),positionMs={position.value})
        } }
        ui.onNodeWithContentDescription("Synchronized lyrics").performScrollTo().performClick()
        ui.waitUntil(10000) { ui.onAllNodesWithText("Verse 2").fetchSemanticsNodes().isNotEmpty() }
        ui.mainClock.autoAdvance = false
        try {
            ui.mainClock.advanceTimeBy(2000)
            ui.onNodeWithContentDescription("Media volume").assertIsDisplayed()
            ui.onRoot().performTouchInput { click(center.copy(y = height * .1f)) }
            ui.mainClock.advanceTimeBy(2800)
            ui.onNodeWithContentDescription("Search lyrics or change provider").assertIsDisplayed()
            ui.mainClock.advanceTimeBy(1100)
            ui.onNodeWithContentDescription("Media volume").assertDoesNotExist()
            ui.onNodeWithContentDescription("Search lyrics or change provider").assertDoesNotExist()
            ui.onNodeWithContentDescription("Favorite current track").assertDoesNotExist()
            fun top() = ui.onNodeWithText("Verse 3").fetchSemanticsNode().boundsInRoot.top
            val before = top()
            ui.runOnIdle { position.value = 6000 }
            ui.mainClock.advanceTimeBy(180)
            val during = top()
            ui.mainClock.advanceTimeBy(700)
            val after = top()
            Assert.assertTrue("$before -> $during -> $after", before > during && during > after)
            ui.onNodeWithText("Verse 4").performTouchInput { click() }
            ui.mainClock.advanceTimeBy(900)
            ui.runOnIdle { Assert.assertEquals(6000L, position.value) }
            ui.onNodeWithContentDescription("Search lyrics or change provider").assertIsDisplayed()
            ui.onNodeWithText("Verse 4").performTouchInput { click() }
            ui.mainClock.advanceTimeBy(900)
            ui.runOnIdle { Assert.assertEquals(8000L, position.value) }
            ui.runOnIdle { playing.value = false }
            ui.mainClock.advanceTimeBy(6000)
            ui.onNodeWithContentDescription("Media volume").assertIsDisplayed()
        } finally { ui.mainClock.autoAdvance = true }
    }

    @Test fun syncedLyricsFollowSeekAndManualScroll() {
        val raw = "[00:00]<00:00>\u79c1\u306f<00:01>\u30cd\u30b3<00:02>\n" +
            (1..25).joinToString("\n") { timedLine(it*2000L, "Line $it") }
        val fixture = song.copy(id="lyrics-fixture", lyrics=raw)
        val seeks = mutableListOf<Long>()
        ui.setContent { SonoraTheme {
            NowPlayingScreen(PlaybackState(currentId=fixture.id,title=fixture.title,durationMs=60000),fixture,
                AudioSignalPathDiagnostics(),false,{},{},rememberPlayerMotion(true) {},
                {},{seeks.add(it)},{},{},{},{},{},{},emptyList())
        } }
        ui.onNodeWithContentDescription("Synchronized lyrics").performScrollTo().performClick()
        ui.waitUntil(10000) { ui.onAllNodesWithText("Line 1").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Line 1").assertIsNotSelected()
        ui.mainClock.autoAdvance = false
        try {
            ui.onNodeWithText("Line 1").performClick()
            ui.mainClock.advanceTimeBy(64)
            ui.onNodeWithText("Line 1").assertIsSelected()
            // The fake seek callback never advances playback.
            ui.mainClock.advanceTimeBy(800)
            ui.onNodeWithText("Line 1").assertIsNotSelected()
        } finally { ui.mainClock.autoAdvance = true }
        ui.runOnIdle { Assert.assertEquals(listOf(2000L),seeks) }
        val toggle = ui.onNodeWithContentDescription("Japanese reading mode")
        fun mode() = toggle.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription]
        val initial = mode()
        repeat(2) { if(mode() != "Romaji") toggle.performClick() }
        try {
            ui.waitUntil(15000) { ui.onAllNodesWithText("watashi wa neko").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Line 2").performTouchInput { swipe(center,center.copy(y=-height*3f),250) }
            ui.onNodeWithContentDescription("Media volume").assertIsDisplayed()
            ui.onNodeWithText("Follow lyrics").assertIsDisplayed().performClick()
            ui.onNodeWithText("Follow lyrics").assertDoesNotExist()
            ui.onNodeWithContentDescription("Media volume").assertIsDisplayed()
            ui.onNodeWithContentDescription("Search lyrics or change provider").performClick()
            ui.onNodeWithText("Choose lyrics provider").performScrollTo().performClick()
            ui.onNodeWithText("Word sync", substring=true).assertIsDisplayed()
            ui.onNodeWithText("Local .lrc / Embedded").performClick()
            ui.waitUntil(5000) { ui.onAllNodesWithText("LRCLIB").fetchSemanticsNodes().isEmpty() }
        } finally {
            repeat(2) { if(mode()!=initial) toggle.performClick() }
        }
    }
    @Test fun playlistKeepsOrderAndPinnedPlayUsesTheWholeList() {
        val tracks = List(24) { song.copy(id = "$it", title = "Track $it", trackNumber = 24-it) }
        val library = LibraryState(tracks = tracks, playlists = listOf(PlaylistEntity("list", "My playlist")),
            favorites = setOf("0"), playlistTracks = tracks.mapIndexed { i,t -> PlaylistTrackEntity("list",t.id,i) })
        val toggled = mutableListOf<String>()
        var queued = emptyList<Track>()
        ui.setContent { SonoraTheme {
            com.sonora.ui.library.CollectionDetailScreen("playlist", "list", library, null, {}, { _,_ -> },
                { group,_ -> queued = group }, { _,_ -> }, {}, { toggled += it }, {})
        } }
        ui.onNodeWithContentDescription("Add collection to favorites").performClick()
        Assert.assertEquals(tracks.drop(1).map { it.id }, toggled)
        val play = ui.onNodeWithText("Play")
        val expanded = play.fetchSemanticsNode().boundsInRoot
        ui.onNodeWithText("Track 0").performTouchInput { swipeUp(startY = centerY, endY = -1200f) }
        val pinned = play.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val search = ui.onNodeWithContentDescription("Search in My playlist").fetchSemanticsNode().boundsInRoot
        Assert.assertTrue(pinned.width < expanded.width && pinned.top < expanded.top)
        Assert.assertTrue(pinned.right <= search.left)
        Assert.assertEquals(search.center.y, pinned.center.y, 2f)
        ui.onNodeWithContentDescription("Shuffle My playlist").assertDoesNotExist()
        play.performClick()
        Assert.assertEquals(tracks, queued)
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        ui.onNodeWithContentDescription("Shuffle My playlist").assertIsDisplayed()
        Assert.assertEquals(expanded.width, play.fetchSemanticsNode().boundsInRoot.width, 2f)
    }

    @Test fun albumMarkDistinguishesFullMixedAndStandardReleases() {
        val hi = song.copy(bitDepth = 24, sampleRate = 96000)
        val standard = song.copy(id = "low", bitDepth = 24, sampleRate = 48000)
        val tracks = mutableStateOf(listOf(hi))
        ui.setContent { SonoraTheme { com.sonora.ui.library.AlbumCard(tracks.value) {} } }
        ui.onNode(hasText("Hi-Res") and hasText("AUDIO")).assertIsDisplayed()
        ui.runOnIdle { tracks.value = listOf(standard, hi) }
        ui.onNode(hasText("Hi-Res") and hasText("MIX")).assertIsDisplayed()
        ui.onNodeWithText("AUDIO").assertDoesNotExist()
        ui.runOnIdle { tracks.value = listOf(standard) }
        ui.onNodeWithText("Hi-Res").assertDoesNotExist()
    }

    @Test fun signalStages() {
        player()
        ui.onNodeWithContentDescription("Audio output").performScrollTo().performClick()
        ui.onNodeWithText("Audio Pipeline ·", substring = true).performClick()
        ui.onNodeWithText("Audio Pipeline").assertIsDisplayed()
        ui.onNodeWithText("Overview").assertIsSelected()
        ui.onNodeWithText("Active backend ·", substring = true).assertIsDisplayed()
        for (stage in listOf("TRACK INFO", "DECODER", "DSP", "OUTPUT / TRANSPORT")) {
            ui.onNodeWithText(stage).performScrollTo().assertIsDisplayed()
        }
        ui.onNodeWithText("Raw").performClick().assertIsSelected()
        ui.onNodeWithText("Active backend ·", substring = true).assertIsDisplayed()
        for (backend in listOf("Auto", "AAudio (Oboe)", "AudioTrack (PCM)")) {
            ui.onNodeWithText(backend).performScrollTo().assertIsDisplayed()
        }
        ui.onNodeWithText("Done").assertIsDisplayed().performClick()
        ui.onNodeWithText("Audio Pipeline").assertDoesNotExist()
        ui.onNodeWithText("Audio Output").assertIsDisplayed()
    }
    @Test fun providerSheet() {
        player()
        ui.onNodeWithContentDescription("Synchronized lyrics").performScrollTo().performClick()
        ui.onNodeWithText("Search manually").performClick()
        ui.onNodeWithText("Choose lyrics provider").performScrollTo().performClick()
        ui.onNodeWithText("LRCLIB").assertIsDisplayed()
        ui.onNodeWithText("BetterLyrics Portato").performScrollTo().assertIsDisplayed()
        // Unison is available only if this track already has cached Unison lyrics.
        ui.onNodeWithText("Unison").assertDoesNotExist()
    }
    @Test fun dragCover() {
        var closed=false
        player {closed=true}
        ui.onRoot().performTouchInput {swipe(center.copy(y=height*.18f),center.copy(y=height*.72f),300)}
        ui.waitForIdle()
        ui.runOnIdle {Assert.assertTrue(closed)}
    }
    @Test fun lyricsScrollDoesNotDismissPlayer() {
        var closed = false
        player { closed = true }
        ui.onNodeWithContentDescription("Synchronized lyrics").performScrollTo().performClick()
        ui.onRoot().performTouchInput { swipe(center.copy(y = height * .28f), center.copy(y = height * .65f), 220) }
        ui.onNodeWithText("Search manually").assertIsDisplayed()
        ui.runOnIdle { Assert.assertFalse(closed) }
        ui.onNodeWithContentDescription("Drag player down").performTouchInput {
            swipe(center, center.copy(y = centerY + height * 14f), 240)
        }
        ui.runOnIdle { Assert.assertTrue(closed) }
    }
    @Test fun editProfile() {
        ui.setContent {SonoraTheme {ProfilePopoverSheet("Local Listener",null,false,"",{},{},{},{},{},{})}}
        ui.onNodeWithText("Local Listener").assertIsDisplayed()
        ui.onNodeWithContentDescription("Edit local profile").performClick()
        ui.onNode(hasSetTextAction()).assertIsDisplayed()
    }
    @Test fun cachedJapaneseAndConcurrentProviders() = runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val db=Room.inMemoryDatabaseBuilder(context,LibraryDatabase::class.java).build()
        try {
            val dao=db.library()
            val raw="[00:01.00]私は猫"
            val local=song.copy(lyrics=raw)
            val generated=dao.loadLyrics(local,LyricsSource.Local,romaji=true)
            Assert.assertEquals("watashi wa neko",generated.romanized[0])
            val edit=ReadingOverride(local.id,"猫","ネコチャン")
            dao.saveReading(edit)
            Assert.assertTrue(dao.loadLyrics(local,LyricsSource.Local,furigana=true).romanized[0]!!.contains("猫「ねこちゃん」"))
            dao.deleteReading(edit)
            Assert.assertEquals(generated,dao.loadLyrics(local,LyricsSource.Local,romaji=true))
            coroutineScope { repeat(8) {i-> LyricsSource.entries.forEach { source->launch(Dispatchers.IO) {
                val key="track-$i"
                dao.putCachedLyrics(CachedLyricsEntity(key,source.id,raw,"",i.toLong()))
                Assert.assertEquals(raw,dao.cachedLyrics(key,source.id)?.rawLyrics)
            } } } }
        } finally { db.close() }
    }
}
