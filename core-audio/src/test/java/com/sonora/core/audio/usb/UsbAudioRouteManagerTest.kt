package com.sonora.core.audio.usb

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbAudioRouteManagerTest {
    @Test fun cachedProbeCannotInvalidateOrQueueBehindAnOpeningOrStreamingLease() = runBlocking {
        val lock = Mutex(locked = true)
        val events = mutableListOf<String>()
        val read = async(start = CoroutineStart.UNDISPATCHED) {
            lock.withDescriptorLease(refreshing = true) {
                events += listOf("reading", "open", "close")
                "new snapshot"
            }
        }
        assertTrue(read.isCompleted)
        assertTrue(lock.isLocked)
        lock.unlock()
        assertNull(read.await())
        assertTrue(events.isEmpty())
        assertEquals("fresh", lock.withDescriptorLease(refreshing = true) {
            assertFalse(lock.tryLock())
            "fresh"
        })
        assertFalse(lock.isLocked)
    }

    @Test fun permissionGrantWaitsForCloseAndRechecksCurrentAttachment() = runBlocking {
        val lock = Mutex(locked = true)
        var current = true
        var opened = false
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            lock.withDescriptorLease(refreshing = false) {
                if (!current) return@withDescriptorLease null
                opened = true
                "new snapshot"
            }
        }
        assertFalse(pending.isCompleted)
        current = false
        lock.unlock()
        assertNull(pending.await())
        assertFalse(opened)
        assertFalse(lock.isLocked)
    }

    @Test fun cancellationClosesBorrowedConnectionBeforeAllowingPlayback() = runBlocking {
        for (refreshing in listOf(false, true)) {
            val lock = Mutex()
            val events = mutableListOf<String>()
            val read = launch(start = CoroutineStart.UNDISPATCHED) {
                lock.withDescriptorLease<Unit>(refreshing) {
                    events += "open"
                    try { awaitCancellation() } finally {
                        assertFalse(lock.tryLock())
                        events += "close"
                    }
                }
            }
            assertFalse(lock.tryLock())
            read.cancelAndJoin()
            assertEquals(listOf("open", "close"), events)
            assertTrue(lock.tryLock())
            lock.unlock()
        }
    }
}
