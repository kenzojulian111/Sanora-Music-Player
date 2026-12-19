package com.sonora.player

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map

private val Context.offlineShuffleDataStore by preferencesDataStore(name = "offline_shuffle")
private val MODE = stringPreferencesKey("offline_shuffle_mode")

internal fun Context.offlineShuffleModeFlow() = offlineShuffleDataStore.data.map { it[MODE] }

internal suspend fun Context.writeOfflineShuffleMode(mode: OfflineShuffleMode) {
    offlineShuffleDataStore.edit { it[MODE] = mode.name }
}
