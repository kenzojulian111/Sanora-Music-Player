package com.sonora.data

import com.sonora.qobuz.QobuzApiClient
import org.junit.Assert.assertEquals
import org.junit.Test

class QobuzApiClientTest {
    @Test fun streamSignatureMatchesGoldenDigest() {
        assertEquals("16f15872556d937fe0ff56b4d9171cbc",
            QobuzApiClient.signature(27, 123456L, 1700000000L, "fixture"))
    }
}
