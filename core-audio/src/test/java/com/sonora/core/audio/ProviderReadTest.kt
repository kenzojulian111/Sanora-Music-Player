package com.sonora.core.audio

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ProviderReadTest {
    @Test fun cancelledProviderCannotPublishItsDescriptorAfterReplacement() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val request = async(start = CoroutineStart.UNDISPATCHED) {
            boundedProviderRead {
                entered.countDown()
                while (true) {
                    try { release.await(); break } catch (_: InterruptedException) { /* Simulate blocking IPC. */ }
                }
                Closeable { closed.countDown() }
            }
        }
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            request.cancelAndJoin()
            assertEquals(42, boundedProviderRead { 42 })
        } finally { release.countDown() }
        assertTrue(closed.await(2, TimeUnit.SECONDS))
    }

    @Test fun timeoutsReportTheProviderFailure() {
        val error = assertThrows(IOException::class.java) {
            runBlocking { boundedProviderRead(50) { Thread.sleep(5000) } }
        }
        assertTrue(error.message!!.contains("timed out"))
    }
}
