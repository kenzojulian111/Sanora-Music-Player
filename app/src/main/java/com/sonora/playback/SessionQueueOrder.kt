package com.sonora.playback

internal object SessionQueueOrder {
    fun <T> shuffleUpcoming(items: List<T>, activeIndex: Int, random: kotlin.random.Random = kotlin.random.Random.Default): List<T> =
        items.take(activeIndex + 1) + items.drop(activeIndex + 1).shuffled(random)
}
