package com.sonora.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import kotlin.random.Random

class SessionQueueOrderTest {
    @Test fun shuffleKeepsTheActiveHeadAndOnlyReordersUpcomingItems() {
        val original = listOf("previous", "current", "next-a", "next-b", "next-c")
        val shuffled = SessionQueueOrder.shuffleUpcoming(original, 1, Random(8))
        assertEquals(original.take(2), shuffled.take(2))
        assertEquals(original.drop(2).toSet(), shuffled.drop(2).toSet())
        assertEquals(original.size, shuffled.size)
    }

    @Test fun twoUpcomingAlwaysSwapEvenWhenFisherYatesWouldReturnTheIdentity() {
        repeat(64) { seed ->
            assertEquals(listOf(1, 3, 2), SessionQueueOrder.shuffleUpcoming(listOf(1, 2, 3), 0, Random(seed)))
        }
    }

    @Test fun genreShuffleKeepsBlocksIntactAndAvoidsAnUnchangedOrder() {
        val items = listOf(0, 1, 2, 3, 4)
        repeat(32) { seed ->
            val result = SessionQueueOrder.shuffleUpcomingByGenre(items, 0,
                genre = { if (it < 3) "jazz" else "pop" }, artist = { null }, album = { null }, random = Random(seed))
            assertEquals(0, result.first())
            assertEquals(setOf(1, 2), result.slice(1..2).toSet())
            assertEquals(setOf(3, 4), result.takeLast(2).toSet())
            assertNotEquals(items, result)
        }
    }
}
