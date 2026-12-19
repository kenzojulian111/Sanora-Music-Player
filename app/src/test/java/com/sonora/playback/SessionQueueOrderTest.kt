package com.sonora.playback

import org.junit.Assert.assertEquals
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

}
