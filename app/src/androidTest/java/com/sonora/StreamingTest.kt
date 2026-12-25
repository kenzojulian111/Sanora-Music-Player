package com.sonora

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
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
        val playing = mutableStateOf(false)
        var connected = true
        ui.setContent { SonoraTheme { Column {
            ExternalNowPlaying("Fixture", PlayerTheme.Poster, title = null, artist = null, art = null,
                playing = playing.value, duration = 0L, position = 0L, previous = null, next = null, seek = null,
                toggle = {
                    check(connected) { "Session ended" }
                    playing.value = !playing.value
                })
        } } }
        ui.onNodeWithText("Title unavailable").assertExists()
        ui.onNodeWithContentDescription("Next in Fixture").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Previous in Fixture").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Play Fixture").performClick()
        ui.onNodeWithContentDescription("Pause Fixture").assertIsEnabled()
        ui.runOnIdle { connected = false }
        ui.onNodeWithContentDescription("Pause Fixture").performClick()
        ui.onNodeWithText("Control unavailable. Open Fixture to reconnect.").assertExists()
        ui.onNodeWithContentDescription("Pause Fixture").assertIsEnabled()
    }
}
