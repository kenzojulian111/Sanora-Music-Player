package com.sonora.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {
    @Test fun filtersTitlesSubtitlesAndDeepSettingsIgnoringCaseAndPunctuation() {
        assertEquals(listOf(SettingsPage.BitPerfect), searchSettings(" bit PERFECT mode "))
        assertEquals(listOf(SettingsPage.Storage), searchSettings("cover artwork"))
        assertEquals(listOf(SettingsPage.Pipeline), searchSettings("NO Android MIXER"))
        assertEquals(listOf(SettingsPage.Performance), searchSettings("refresh-rate"))
        assertEquals(listOf(SettingsPage.Replay), searchSettings("userhandle998", "userhandle998"))
        assertEquals(SettingsPage.entries, searchSettings("   "))
    }

    @Test fun searchOnlyExposesAvailableServicesAndUserFacingSettings() {
        assertTrue(searchSettings("Spotify").isEmpty())
        assertTrue(searchSettings("Google Drive").isEmpty())
        assertTrue(searchSettings("Discord").isEmpty())
        assertTrue(searchSettings("Last.fm").isEmpty())
        assertEquals(listOf(SettingsPage.Services), searchSettings("YouTube Music"))
        assertEquals(listOf(SettingsPage.Services), searchSettings("Qobuz"))
        assertEquals(listOf(SettingsPage.Backup), searchSettings("lyrics JSON"))
        listOf("EQ", "AutoEq", "ReplayGain", "dither", "preamp").forEach { term ->
            assertTrue(term, searchSettings(term).isEmpty())
        }
    }
}
