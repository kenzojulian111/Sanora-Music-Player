package com.sonora.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal enum class SearchSource { YTM, LOCAL }
internal enum class SearchItemType { TRACK, ARTIST, ALBUM, PLAYLIST }

internal data class RecentSearch(
    val source: SearchSource,
    val itemType: SearchItemType,
    val stableId: String,
    val title: String,
    val subtitle: String,
    val artworkUri: String?,
    val lastSelectedAt: Long = 0,
    val album: String = "",
    val durationMs: Long = 0,
    val isVideo: Boolean = false,
) {
    val key get() = Triple(source, itemType, stableId)
}

// Separate from playback history and the preferences allowlist in JSON backup v2.
internal class RecentSearches(initial: String?, private val save: (String) -> Unit) {
    companion object {
        const val FILE = "recent_searches"
        private const val LIMIT = 25

        fun open(context: Context): RecentSearches {
            val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            return RecentSearches(prefs.getString("items", null)) { json -> prefs.edit { putString("items", json) } }
        }

        private fun decode(raw: String?): List<RecentSearch> {
            val rows = runCatching { JSONArray(raw ?: "[]") }.getOrNull() ?: return emptyList()
            return (0 until rows.length()).asSequence().mapNotNull { index ->
                runCatching {
                    val row = rows.getJSONObject(index)
                    RecentSearch(
                        SearchSource.valueOf(row.getString("source")), SearchItemType.valueOf(row.getString("itemType")),
                        row.getString("stableId"), row.getString("title"), row.getString("subtitle"),
                        row.optString("artworkUri").ifBlank { null }, row.getLong("lastSelectedAt"),
                        row.optString("album"), row.optLong("durationMs"), row.optBoolean("isVideo"),
                    ).takeIf { it.stableId.isNotBlank() }
                }.getOrNull()
            }.distinctBy { it.key }.take(LIMIT).toList()
        }
    }

    private val state = MutableStateFlow(decode(initial))
    val items = state.asStateFlow()

    fun select(item: RecentSearch, now: Long = System.currentTimeMillis()) {
        if (item.stableId.isBlank()) return
        update((listOf(item.copy(lastSelectedAt = now)) + without(item)).take(LIMIT))
    }

    private fun without(item: RecentSearch) = state.value.filterNot { it.key == item.key }
    fun remove(item: RecentSearch) = update(without(item))
    fun clear() = update(emptyList())

    private fun update(next: List<RecentSearch>) {
        val rows = JSONArray()
        next.forEach { item ->
            rows.put(JSONObject().apply {
                put("source", item.source.name)
                put("itemType", item.itemType.name)
                put("stableId", item.stableId)
                put("title", item.title)
                put("subtitle", item.subtitle)
                put("artworkUri", item.artworkUri.orEmpty())
                put("lastSelectedAt", item.lastSelectedAt)
                put("album", item.album)
                put("durationMs", item.durationMs)
                put("isVideo", item.isVideo)
            })
        }
        save(rows.toString())
        state.value = next
    }
}
