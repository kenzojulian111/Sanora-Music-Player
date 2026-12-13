package com.sonora

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.sonora.core.audio.*
import com.sonora.data.*
import com.sonora.playback.PlaybackState
import com.sonora.ui.nowplaying.NowPlayingScreen
import com.sonora.ui.profile.ProfilePopoverSheet
import com.sonora.ui.theme.SonoraTheme
import kotlinx.coroutines.*
import org.junit.*

class PlaybackUiTest {
    @get:Rule val ui=createComposeRule()
    private val song=Track("fixture", "", "Test track", "Test artist", "Test album", 60000, "audio/flac", null)
    private fun player(close:()->Unit={}) {
        ui.setContent { SonoraTheme {
            NowPlayingScreen(PlaybackState(currentId=song.id,title=song.title,durationMs=60000),song,
                AudioSignalPathDiagnostics(source=SourceStreamInfo(96000,24,2,5760000,"audio/flac")),OutputBackend.Auto,
                false,{},{},close,{},{},{},{},{},{},{},{},emptyList())
        } }
    }
    @Test fun signalStages() {
        player()
        ui.onNodeWithText("Hi-Res Lossless").performScrollTo().performClick()
        ui.onNodeWithText("SOURCE FILE").assertIsDisplayed()
        ui.onNodeWithText("PLATFORM / HARDWARE OUTPUT").performScrollTo().assertIsDisplayed()
    }
    @Test fun providerSheet() {
        player()
        ui.onNodeWithContentDescription("Synchronized lyrics").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Lyrics provider").performClick()
        ui.onNodeWithText("LRCLIB").assertIsDisplayed()
    }
    @Test fun dragCover() {
        var closed=false
        player {closed=true}
        ui.onRoot().performTouchInput {swipe(center.copy(y=height*.18f),center.copy(y=height*.72f),300)}
        ui.waitForIdle()
        ui.runOnIdle {Assert.assertTrue(closed)}
    }
    @Test fun editProfile() {
        ui.setContent {SonoraTheme {ProfilePopoverSheet("Local Listener",null,false,"",{},{},{},{},{},{})}}
        ui.onNodeWithText("Local Listener").assertIsDisplayed()
        ui.onNodeWithText("Edit").performClick()
        ui.onNode(hasSetTextAction()).assertIsDisplayed()
    }
    @Test fun cachedJapaneseAndConcurrentProviders() = runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        Room.inMemoryDatabaseBuilder(context,LibraryDatabase::class.java).build().use { db ->
            val dao=db.library()
            val raw="[00:01.00]私はネコ"
            val local=song.copy(lyrics=raw)
            val generated=dao.loadLyrics(local,LyricsSource.Local,romaji=true)
            Assert.assertEquals("watashi wa neko",generated.romanized[0])
            Assert.assertEquals(generated,dao.loadLyrics(local,LyricsSource.Local,romaji=true))
            coroutineScope { repeat(8) {i-> LyricsSource.entries.forEach { source->launch(Dispatchers.IO) {
                val key="track-$i"
                dao.putCachedLyrics(CachedLyricsEntity(key,source.id,raw,"",i.toLong()))
                Assert.assertEquals(raw,dao.cachedLyrics(key,source.id)?.rawLyrics)
            } } } }
        }
    }
}
