package com.sonora.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class SessionQueueTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val queue = SessionQueue<String>(scope, entryKey = { it })
    private val now get() = queue.state.value

    @After fun close() = scope.cancel()

    @Test fun toggleChangesBothFlowAndUpcomingWithoutChangingTheActiveEntry() {
        val original = listOf("past", "current", "a", "b", "c", "d")
        queue.replace(original, 1)
        queue.setShuffle(true)
        assertTrue(queue.shuffleEnabled.value)
        assertTrue(now.shuffleEnabled)
        assertEquals(1, now.index)
        assertEquals(original.take(2), now.items.take(2))
        assertNotEquals(original.drop(2), now.items.drop(2))
        assertEquals(original.sorted(), now.items.sorted())
        val shuffled = now
        queue.setShuffle(true)
        assertSame(shuffled, now)
        queue.setShuffle(false)
        assertFalse(queue.shuffleEnabled.value)
        assertEquals(original, now.items)
        assertEquals(1, now.index)
    }

    @Test fun emptySingletonAndTwoItemQueuesKeepTheirValidHead() {
        for (count in 0..2) {
            val items = listOf("one", "two").take(count)
            queue.replace(items, 0)
            queue.setShuffle(true)
            assertEquals(items, now.items)
            assertEquals(if (count == 2) 1 else null, now.adjacent(1, wrap = false))
            assertNull(now.adjacent(-1, wrap = false))
            assertEquals(items.indices.lastOrNull(), now.adjacent(-1, wrap = true))
            queue.setShuffle(false)
            assertEquals(items, now.items)
        }
    }

    @Test fun nextAndPreviousUseTheSameTimelineAsUpNextBeforeAndAfterRestore() {
        queue.replace(listOf("a", "b", "c"), 0)
        queue.setShuffle(true)
        queue.select(requireNotNull(now.adjacent(1, wrap = false)))
        assertEquals("c", now.items[now.index])
        assertEquals("a", now.items[requireNotNull(now.adjacent(-1, wrap = false))])
        queue.setShuffle(false)
        assertEquals(2, now.index)
        assertEquals("c", now.items[now.index])
        assertNull(now.adjacent(1, wrap = false))
        assertEquals(0, now.adjacent(1, wrap = true))
        queue.select(requireNotNull(now.adjacent(-1, wrap = false)))
        assertEquals("b", now.items[now.index])
    }

    @Test fun duplicateMediaIdsRemainSeparateAndRetainThePlayingOccurrence() {
        queue.replace(listOf("x", "y", "x"), 0)
        val original = now.entryKeys
        assertEquals(3, original.distinct().size)
        queue.setShuffle(true)
        queue.select(1)
        assertEquals(original[2], now.entryKeys[now.index])
        queue.setShuffle(false)
        assertEquals(original, now.entryKeys)
        assertEquals(2, now.index)
    }

    @Test fun playNextAndBatchAppendUpdateBothOrdersWhenCurrentIsLastOnlyInShuffle() {
        queue.replace(listOf("a", "b", "c"), 0)
        queue.setShuffle(true)
        queue.select(2)
        queue.insert(now.index + 1, listOf("next"), playNext = true)
        queue.insert(now.items.size, listOf("end1", "end2"), playNext = false)
        assertEquals(listOf("a", "c", "b", "next", "end1", "end2"), now.items)
        queue.move(5, 6, 4)
        assertEquals(listOf("a", "c", "b", "next", "end2", "end1"), now.items)
        queue.setShuffle(false)
        assertEquals(listOf("a", "b", "next", "c", "end1", "end2"), now.items)
        assertEquals(1, now.index)
        repeat(20) { queue.toggle(); queue.toggle() }
        assertEquals(listOf("a", "b", "next", "c", "end1", "end2"), now.items)
        queue.toggle()
        assertTrue(queue.shuffleEnabled.value)
        assertEquals(6, now.entryKeys.distinct().size)
        assertEquals("b", now.items[now.index])
    }

    @Test fun replacingAnEnabledQueueNeverResurrectsOldEntries() {
        queue.replace(listOf("a", "b", "c"), 0, startShuffled = true)
        assertTrue(queue.shuffleEnabled.value)
        val current = now.items.first()
        queue.setShuffle(false)
        assertEquals(listOf("a", "b", "c"), now.items)
        assertEquals(current, now.items[now.index])
        queue.setShuffle(true)
        queue.replace(listOf("d", "e", "f"), 0)
        assertEquals(listOf("d", "f", "e"), now.items)
        queue.setShuffle(false)
        assertEquals(listOf("d", "e", "f"), now.items)
    }
}
