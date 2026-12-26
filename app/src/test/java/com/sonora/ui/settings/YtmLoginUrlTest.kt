package com.sonora.ui.settings

import org.junit.Assert.*
import org.junit.Test

class YtmLoginUrlTest {
    @Test fun allowsLoginAndOnlyMusicForConfirmation() {
        assertTrue(isYtmLoginUrl("https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com%2F"))
        assertTrue(isYtmLoginUrl("https://accounts.youtube.com/"))
        assertTrue(isYtmLoginUrl("https://music.youtube.com/"))
        assertTrue(isYtmMusicUrl("https://MUSIC.youtube.com:443/"))
        assertFalse(isYtmMusicUrl("https://accounts.google.com/"))
    }

    @Test fun rejectsUntrustedNavigation() {
        listOf(null, "", "http://accounts.google.com", "javascript:void(0)", "file:///a", "content://a",
            "https://accounts.google.com.evil.com", "https://music.youtube.com.evil.com",
            "https://evil.com@music.youtube.com", "https://music.youtube.com@evil.com",
            "https://music.youtube.com:8443", "https://music.youtube.com%2Fevil.com", "https://evil.com"
        ).forEach { assertFalse(it, isYtmLoginUrl(it)) }
    }
}
