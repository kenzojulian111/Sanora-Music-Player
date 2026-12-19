package com.sonora.playback

internal object SessionQueueOrder {
    fun <T> shuffleUpcoming(items: List<T>, activeIndex: Int, random: kotlin.random.Random = kotlin.random.Random.Default): List<T> =
        items.take(activeIndex + 1) + items.drop(activeIndex + 1).shuffled(random)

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
        val ordered = orderedKeys.flatMap { buckets.getValue(it).shuffled(random) }
        return head + ordered
    }
}
