package com.sonora

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.sonora.ui.settings.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class StreamingTest {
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

    @Test fun profileStoreEncryptsAndClearsSavedCredentials() {
        val store = ProfileStore(context, "fixture")
        val profile = Profile("fixture", "sample-id", "Listener", System.currentTimeMillis()+600000, "identity", "sample-token")
        try {
            assertNull(store.read())
            store.save(profile)
            assertEquals(profile.id, store.read()?.id)
            assertFalse(context.noBackupFilesDir.resolve("sonora.profile.fixture").readText().contains("sample-token"))
        } finally { store.clear() }
        assertNull(store.read())
    }
}
