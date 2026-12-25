package com.sonora.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {
    @Test fun filtersTitlesSubtitlesAndDeepSettingsIgnoringCaseAndPunctuation() {
        assertEquals(listOf(SettingsPage.BitPerfect), searchSettings(" bit PERFECT mode ", false))
        assertEquals(listOf(SettingsPage.Storage), searchSettings("cover artwork", false))
        assertEquals(listOf(SettingsPage.Pipeline), searchSettings("NO Android MIXER", false))
        assertEquals(listOf(SettingsPage.Performance), searchSettings("refresh-rate", false))
        assertEquals(listOf(SettingsPage.Replay), searchSettings("@星街", false, "@星街"))
        assertEquals(SettingsPage.entries, searchSettings("   ", false))
    }

    @Test fun searchOnlyExposesAvailableServicesAndUserFacingSettings() {
        assertEquals(listOf(SettingsPage.Services), searchSettings("Spotify", true))
        assertTrue(searchSettings("Spotify", false).isEmpty())
        assertTrue(searchSettings("Google Drive", true).isEmpty())
        assertTrue(searchSettings("Discord", true).isEmpty())
        assertTrue(searchSettings("Last.fm", true).isEmpty())
        assertEquals(listOf(SettingsPage.Services), searchSettings("YouTube Music", false))
        assertEquals(listOf(SettingsPage.Backup), searchSettings("lyrics JSON", false))
    }
}
