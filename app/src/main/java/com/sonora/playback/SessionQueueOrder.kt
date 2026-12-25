package com.sonora.playback

internal object SessionQueueOrder {
    fun <T> shuffleUpcoming(items: List<T>, activeIndex: Int, random: kotlin.random.Random = kotlin.random.Random.Default): List<T> {
        val upcoming = items.drop(activeIndex + 1)
        if (upcoming.size < 2) return items
        // Kotlin's Fisher-Yates can produce the identity permutation, especially for two songs.
        val ordered = upcoming.toMutableList().apply { shuffle(random) }
        if (ordered == upcoming) {
            val different = ordered.indexOfLast { it != ordered.first() }
            if (different > 0) java.util.Collections.swap(ordered, 0, different)
        }
        return items.take(activeIndex + 1) + ordered
    }

    fun <T> shuffleUpcomingByGenre(
        items: List<T>, activeIndex: Int, genre: (T) -> String?, artist: (T) -> String?, album: (T) -> String?,
        random: kotlin.random.Random = kotlin.random.Random.Default,
    ): List<T> {
        val head = items.take(activeIndex + 1)
        val upcoming = items.drop(activeIndex + 1)
        if (upcoming.size < 2) return items
        fun valid(value: String?) = value.orEmpty().trim().takeIf { it.isNotEmpty() && !it.equals("unknown", true) }
        val activeGenre = items.getOrNull(activeIndex)?.let { valid(genre(it)) }
        val buckets = upcoming.groupBy { item ->
            valid(genre(item))?.let { "genre:${it.lowercase()}" }
                ?: valid(artist(item))?.let { "artist:${it.lowercase()}" }
                ?: valid(album(item))?.let { "album:${it.lowercase()}" }
                ?: "random:${random.nextLong()}"
        }
        val activeKey = activeGenre?.let { "genre:${it.lowercase()}" }
        val orderedKeys = buckets.keys.filter { it == activeKey } + buckets.keys.filter { it != activeKey }.shuffled(random)
        val groups = orderedKeys.map { buckets.getValue(it).shuffled(random) }.toMutableList()
        if (groups.flatten() == upcoming) {
            // Keep the genre blocks intact. Prefer a swap inside a block to moving the active genre.
            val group = groups.indexOfFirst { it.size > 1 }
            if (group >= 0) groups[group] = shuffleUpcoming(groups[group], -1, random)
            else java.util.Collections.swap(groups, groups.lastIndex - 1, groups.lastIndex)
        }
        return head + groups.flatten()
    }
}
