package com.sonora.playback
import org.junit.Assert.*
import org.junit.Test
class QueueRulesTest {
 @Test fun selectedTrackStartsAtItsQueueIndex() { assertEquals(1, QueueRules.selectedIndex(listOf("a", "b", "c"), "b")) }
 @Test fun missingTrackDoesNotStartAnUnrelatedSong() { assertNull(QueueRules.selectedIndex(listOf("a"), "missing")); assertNull(QueueRules.selectedIndex(emptyList(), "a")) }
 @Test fun seekClampsToTrackBounds() { assertEquals(0L, QueueRules.seekPosition(-10, 100)); assertEquals(100L, QueueRules.seekPosition(200, 100)); assertEquals(50L, QueueRules.seekPosition(50, 100)) }
 @Test fun unknownDurationCannotProduceNegativeSeek() { assertEquals(0L, QueueRules.seekPosition(20, -1)) }
}
