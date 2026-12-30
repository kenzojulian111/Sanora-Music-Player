package com.sonora.data

import android.content.SharedPreferences
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.mock

class BackupPreferenceTransactionTest {
    private val original = mapOf(
        "sonora_playback_settings" to mapOf("playerTheme" to "Cassette", "animationSpeed" to .75f,
            "showReplayGainInfo" to "legacy", "cookie" to "private"),
        "sonora_display" to mapOf("requested_hz" to 60, "display_private" to "private"),
        "audio_devices" to mapOf("USB_DAC/unit/lock" to true, "USB_DAC/unit/gain" to "legacy",
            "USB_DAC/unit/dither" to true, "device_private" to "private"),
        "lyrics" to mapOf("readingMode" to "Original", "lyrics_private" to "private"),
    )
    private val replacement = mapOf(
        "sonora_playback_settings" to mapOf("playerTheme" to "Vinyl", "lockscreenOnWake" to true),
        "sonora_display" to mapOf("requested_hz" to 120, "high_performance" to true),
        "audio_devices" to mapOf("USB_DAC/unit/backend" to "AAudio"),
        "lyrics" to mapOf("readingMode" to "Romaji", "delay:song" to -500),
    )
    private val retired = mapOf("opaque" to "retained payload")
    private fun stores() = (original + (LEGACY_EQ_SETTINGS to retired)).mapValues { MemoryPreferences(it.value) }

    @Test fun successfulInstallReplacesOnlyActiveSettings() {
        val stores = stores()
        val transaction = BackupPreferenceTransaction { stores.getValue(it).prefs }
        transaction.install(replacement)
        original.forEach { (name, values) ->
            val retained = values.filterKeys { !BackupPreferences.included(name, it) }
            assertEquals(retained + replacement.getValue(name), stores.getValue(name).values)
        }
        assertEquals(retired, stores.getValue(LEGACY_EQ_SETTINGS).values)
        assertEquals(0, stores.getValue(LEGACY_EQ_SETTINGS).commits)
    }

    @Test fun commitFailureAfterMutationRollsBackEveryAttemptedGroupAndRetainsPrivateAndLegacyValues() {
        BackupPreferences.files.forEach { failingGroup ->
            val stores = stores()
            stores.getValue(failingGroup).failCommits.add(1)
            val transaction = BackupPreferenceTransaction { stores.getValue(it).prefs }
            assertThrows(failingGroup, IllegalStateException::class.java) { transaction.install(replacement) }
            assertTrue(stores.getValue(failingGroup).commits == 1)
            assertNotEquals(original.getValue(failingGroup), stores.getValue(failingGroup).values)
            transaction.rollback()
            original.forEach { (name, values) ->
                assertEquals("Failed in $failingGroup; restored $name", values, stores.getValue(name).values)
            }
            assertEquals(retired, stores.getValue(LEGACY_EQ_SETTINGS).values)
            assertEquals(0, stores.getValue(LEGACY_EQ_SETTINGS).commits)
        }
    }

    @Test fun rollbackContinuesWhenAnotherCommitReportsFailure() {
        val stores = stores()
        stores.getValue("lyrics").failCommits.add(1)
        stores.getValue("audio_devices").failCommits.add(2)
        val transaction = BackupPreferenceTransaction { stores.getValue(it).prefs }
        assertThrows(IllegalStateException::class.java) { transaction.install(replacement) }
        assertThrows(IllegalStateException::class.java) { transaction.rollback() }
        original.forEach { (name, values) ->
            assertEquals(name, values, stores.getValue(name).values)
            assertEquals(name, 2, stores.getValue(name).commits)
        }
    }

    /** Like Android preferences, commit updates memory before reporting whether persistence succeeded. */
    private class MemoryPreferences(initial: Map<String, Any>) {
        val values = initial.toMutableMap()
        val failCommits = mutableSetOf<Int>()
        var commits = 0
        val prefs: SharedPreferences = mock(SharedPreferences::class.java) { call ->
            when (call.method.name) {
                "getAll" -> values.toMap()
                "edit" -> editor()
                else -> error("Unexpected preferences method: ${call.method.name}")
            }
        }

        private fun editor(): SharedPreferences.Editor {
            val pending = linkedMapOf<String, Any?>()
            return mock(SharedPreferences.Editor::class.java) { call ->
                val args = call.arguments
                when (call.method.name) {
                    "remove" -> call.mock.also { pending[args[0] as String] = null }
                    "putString", "putBoolean", "putFloat", "putInt", "putLong", "putStringSet" ->
                        call.mock.also { pending[args[0] as String] = args[1] }
                    "commit" -> {
                        pending.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
                        commits++
                        commits !in failCommits
                    }
                    else -> error("Unexpected editor method: ${call.method.name}")
                }
            }
        }
    }
}
