package com.sonora.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ScanWriteBatchTest {
    @Test fun publishesByCountAndTimeAndSkipsUnchangedRows() = runBlocking {
        var now = 0L
        val writes = mutableListOf<List<String>>()
        val batch = ScanWriteBatch(mapOf("old" to "old"), { it: String -> it }, { now }, { writes.add(it); Unit })
        batch.add("old")
        batch.flush()
        assertTrue(writes.isEmpty())
        repeat(100) { batch.add("new$it") }
        assertEquals(100, writes.single().size)
        now = 1000
        batch.add("later")
        assertEquals(listOf("later"), writes.last())
        batch.add("later")
        batch.flush()
        assertEquals(2, writes.size)
    }

    @Test fun failedWriteRemainsPendingForRetry() = runBlocking {
        var reject = true
        val writes = mutableListOf<List<String>>()
        val batch = ScanWriteBatch(emptyMap(), { it: String -> it }, { 0L }, {
            if (reject) error("storage unavailable")
            writes.add(it); Unit
        })
        batch.add("track")
        try { batch.flush(); fail("Expected failure") } catch (_: IllegalStateException) { }
        reject = false
        batch.flush()
        assertEquals(listOf(listOf("track")), writes)
    }
    @Test fun cancellationDoesNotPublishAnUnfinishedBatch() = runBlocking {
        var calls = 0
        val batch = ScanWriteBatch(emptyMap(), { it: String -> it }, { 0L }, {
            calls++
            throw kotlinx.coroutines.CancellationException("cancelled")
        })
        batch.add("track")
        try { batch.flush(); fail("Expected cancellation") }
        catch (_: kotlinx.coroutines.CancellationException) { }
        assertEquals(1, calls)
    }

    @Test fun replacesPendingValueAndDoesNotRewritePublishedValues() = runBlocking {
        val writes = mutableListOf<List<Pair<String, Int>>>()
        val batch = ScanWriteBatch(emptyMap(), { it: Pair<String, Int> -> it.first }, { 0L }, { writes.add(it); Unit })
        batch.add("id" to 1)
        batch.add("id" to 2)
        batch.flush()
        batch.add("id" to 2)
        batch.flush()
        assertEquals(listOf(listOf("id" to 2)), writes)
    }
}
