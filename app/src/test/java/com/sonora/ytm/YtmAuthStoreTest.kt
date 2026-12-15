package com.sonora.ytm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtmAuthStoreTest {

    @Test fun `plain SAPISID is accepted`() {
        assertTrue(YtmAuthStore.hasApiSid("SID=abc; SAPISID=secret; HSID=def"))
    }

    @Test fun `secure SAPISID forms are accepted`() {
        assertTrue(YtmAuthStore.hasApiSid("SID=abc; __Secure-3PAPISID=secret"))
        assertTrue(YtmAuthStore.hasApiSid("SID=abc; __Secure-1PAPISID=secret"))
    }

    @Test fun `spacing does not matter`() {
        assertTrue(YtmAuthStore.hasApiSid("SID=abc;SAPISID=secret;HSID=def"))
        assertTrue(YtmAuthStore.hasApiSid("  SAPISID = secret  "))
    }

    @Test fun `missing or empty SAPISID is rejected`() {
        assertFalse(YtmAuthStore.hasApiSid("SID=abc; HSID=def"))
        assertFalse(YtmAuthStore.hasApiSid("SID=abc; SAPISID=; HSID=def"))
        assertFalse(YtmAuthStore.hasApiSid(""))
    }

    @Test fun `name must match exactly`() {
        // "__Secure-3PAPISID" contains "SAPISID" as a substring — the whole
        // point of matching on the cookie name.
        assertFalse(YtmAuthStore.hasApiSid("NOT-SAPISID=secret"))
        assertFalse(YtmAuthStore.hasApiSid("PREF=tz=SAPISID"))
    }

    @Test fun `dataSyncId normalization`() {
        assertEquals("abc", normalizeDataSyncId("abc"))
        assertEquals("del", normalizeDataSyncId("acc||del"))
        assertEquals("acc", normalizeDataSyncId("acc||"))
        assertEquals(null, normalizeDataSyncId("||"))
        assertEquals(null, normalizeDataSyncId(null))
        assertEquals(null, normalizeDataSyncId("  "))
    }
}
