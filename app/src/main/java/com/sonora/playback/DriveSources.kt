package com.sonora.playback

import android.content.Context
import org.json.JSONArray

/**
 * Drive folder links the listener imported, kept so they do not have to paste
 * them again. Only the public folder ids are stored - nothing account-bound.
 */
object DriveSources {
    private const val PREFS = "drive_sources"
    private const val KEY = "folders"

    fun all(context: Context): List<String> = entries(context)

    fun add(context: Context, folderId: String) {
        if (folderId.isBlank()) return
        val current = entries(context)
        if (folderId in current) return
        save(context, current + folderId)
    }

    fun remove(context: Context, folderId: String) {
        save(context, entries(context) - folderId)
    }

    private fun entries(context: Context): List<String> {
        val raw = prefs(context).getString(KEY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    array.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun save(context: Context, values: List<String>) {
        prefs(context).edit().putString(KEY, JSONArray(values).toString()).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
