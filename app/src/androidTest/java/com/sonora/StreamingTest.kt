package com.sonora

import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.sonora.player.PlayerTheme
import com.sonora.ui.settings.*
import com.sonora.ui.theme.SonoraTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class StreamingTest {
    @get:Rule val ui = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun pkceAndCallback() = runBlocking {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        val url = "https://sonora.invalid/spotify/callback"
        for (suffix in listOf("&code=ok", "&error=access_denied", "&code=a&code=b", "&code=a#bad", "&state=x&code=a")) {
            val login = SpotifyLogin(url)
            assertEquals(challenge(login.verifier), login.uri().getQueryParameter("code_challenge"))
            login.accept(Uri.parse("$url?state=${login.state}$suffix"))
            assertEquals(if (suffix == "&code=ok") "ok" else "", login.result.await())
        }
        for (bad in listOf("$url?state=bad&code=a", "https://wrong.invalid/?code=a")) {
            val login = SpotifyLogin(url)
            login.accept(Uri.parse(bad))
            assertEquals("", login.result.await())
        }
    }

    @Test fun profileConsentAndDisconnect() {
        val store = ProfileStore(context, "fixture")
        val profile = Profile("fixture", "sample-id", "Listener", System.currentTimeMillis()+600000, "identity", "sample-token")
        var switched = false
        var cancelled = false
        try {
            ui.setContent { SonoraTheme { ConfirmProfile("Fixture", profile, "External", { cancelled = true }, { switched = true }) { store.save(profile) } } }
            ui.onNodeWithText("Switch Account").performClick()
            ui.onNodeWithText("Cancel").performClick()
            ui.waitForIdle()
            assertTrue(switched && cancelled)
            assertNull(store.read())
            ui.onNodeWithText("Use This Profile").performClick()
            ui.waitForIdle()
            assertEquals(profile.id, store.read()?.id)
            assertFalse(context.noBackupFilesDir.resolve("sonora.profile.fixture").readText().contains("sample-token"))
        } finally { store.clear() }
        assertNull(store.read())
    }

    @Test fun sessionCapabilities() {
        val session = MediaSession(context, "fixture")
        val play = CountDownLatch(1)
        try {
            session.setCallback(object : MediaSession.Callback() {
                override fun onPlay() { play.countDown() }
            }, android.os.Handler(android.os.Looper.getMainLooper()))
            session.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY)
                .setState(PlaybackState.STATE_PAUSED, 0, 0f).build())
            ui.setContent { SonoraTheme { RemotePlayer(session.controller, "Fixture", PlayerTheme.Poster) } }
            ui.onNodeWithText("Title unavailable").assertExists()
            ui.onNodeWithContentDescription("Next in Fixture").assertIsNotEnabled()
            ui.onNodeWithContentDescription("Play Fixture").performClick()
            assertTrue(play.await(3, TimeUnit.SECONDS))
            session.release()
            ui.waitUntil(3000) { ui.onAllNodesWithText("Session ended", substring = true).fetchSemanticsNodes().isNotEmpty() }
        } finally { session.release() }
    }
}
