package com.sonora.ytm

import org.junit.Assert.assertEquals
import org.junit.Test

class YtmInnerTubeClientTest {

    @Test fun sapisidHashMatchesKnownVector() {
        // sha1("1700000000 secret https://music.youtube.com")
        assertEquals(
            "SAPISIDHASH 1700000000_d2a0deeb95ea263a68778d9e9ac8840dce59d800",
            YtmInnerTubeClient.sapisidHash("secret", timestampSeconds = 1_700_000_000),
        )
    }

    @Test fun sapisidFromPrefersPlainForm() {
        val cookie = "__Secure-3PAPISID=third; SAPISID=plain; __Secure-1PAPISID=first"
        assertEquals("plain", YtmInnerTubeClient.sapisidFrom(cookie))
        assertEquals(
            "third",
            YtmInnerTubeClient.sapisidFrom("__Secure-3PAPISID=third; __Secure-1PAPISID=first"),
        )
        assertEquals(null, YtmInnerTubeClient.sapisidFrom("SID=abc; SAPISID="))
    }
}
