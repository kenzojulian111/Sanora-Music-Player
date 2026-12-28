package com.sonora.ui.profile

import android.content.SharedPreferences
import com.sonora.ytm.YtmProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify

class ProfileNameTest {
    private val channel = "Kenzo Julian (kenjo)"
    private val saved = mutableMapOf<String, String>()
    private val editor = mock(SharedPreferences.Editor::class.java) { call ->
        val args = call.arguments
        when (call.method.name) {
            "remove" -> saved.remove(args[0] as String)
            "putString" -> saved[args[0] as String] = args[1] as String
        }
        if (call.method.name == "apply") null else call.mock
    }
    private val prefs = mock(SharedPreferences::class.java) { call ->
        when (call.method.name) {
            "getString" -> saved[call.arguments[0] as String] ?: call.arguments[1]
            "edit" -> editor
            else -> error("Unexpected preferences call: " + call.method.name)
        }
    }

    private fun active(name: String? = channel, session: String? = "Personal") =
        resolveActiveProfileDisplayName(prefs.readCustomProfileName(), name, session)

    @Test fun activeChannelWinsOverSessionAndLegacyDefaults() {
        for (value in listOf(null, "", "  ", "Personal", " personal ", "Local Listener", "null")) {
            if (value != null) saved["displayName"] = value
            assertEquals(channel, active().displayName)
            assertTrue(active().synced)
            assertNull(active().customName)
        }
        assertEquals(channel, active(session = "Other session name").displayName)
        assertEquals(channel, active("Channel", channel).displayName)
    }

    @Test fun doneWithoutAnEditDoesNotPinTheChannelName() {
        assertNull(prefs.saveProfileNameEdit(active(), channel))
        assertNull(prefs.saveProfileNameEdit(active(), "  $channel  "))
        assertNull(prefs.saveProfileNameEdit(active(null, null), "Personal"))
        verify(prefs, never()).edit()
        assertEquals("New name", active("New name").displayName)
    }

    @Test fun localOverrideSurvivesRefreshSwitchAndLogoutWithoutRenamingTheAccount() {
        assertEquals("Kenzo", prefs.saveProfileNameEdit(active(), "  Kenzo  "))
        assertEquals(mapOf("customProfileName" to "Kenzo"), saved)
        assertFalse(active().synced)
        assertEquals("Kenzo", active("Renamed channel").displayName)
        assertEquals("Kenzo", active("Another account").displayName)
        assertEquals("Kenzo", active(null, null).displayName)
        assertEquals(channel, active().ytmName)
        assertEquals(channel, YtmProfile("a", channel).accountTitle("Personal", "YouTube Music"))
    }

    @Test fun resetBlankOrRetypingTheChannelClearsBothPreferenceKeys() {
        for (input in listOf("", "   ", channel)) {
            saved["displayName"] = "Old alias"
            assertEquals("Old alias", active().displayName)
            prefs.saveProfileNameEdit(active(), "Kenzo")
            assertEquals(mapOf("customProfileName" to "Kenzo"), saved)
            assertNull(prefs.saveProfileNameEdit(active(), input))
            assertTrue(saved.isEmpty())
            assertEquals(channel, active().displayName)
            assertTrue(active().synced)
        }
    }

    @Test fun explicitDefaultDoesNotResurrectAnOlderAlias() {
        saved["displayName"] = "Old alias"
        for (value in listOf("Personal", "")) {
            saved["customProfileName"] = value
            assertEquals(channel, active().displayName)
        }
    }

    @Test fun switchingAndSigningOutFollowTheActiveIdentityWithoutSavingIt() {
        assertEquals(channel, active().displayName)
        assertEquals("Account B", active("Account B").displayName)
        val signedOut = active(null, null)
        assertEquals("Personal", signedOut.displayName)
        assertFalse(signedOut.synced)
        assertNull(signedOut.ytmName)
        assertTrue(saved.isEmpty())
    }

    @Test fun switchAccountUsesPublicHandleOrServiceUntilTheChannelIsNamed() {
        val pending = YtmProfile("a", "Personal", handle = "kenzojulian4423")
        assertEquals("@kenzojulian4423", pending.accountTitle("Personal", "YouTube Music"))
        assertEquals("YouTube Music", pending.copy(handle = "private@example.invalid")
            .accountTitle("Personal", "YouTube Music"))
    }
}
