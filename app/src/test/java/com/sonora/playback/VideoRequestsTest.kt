package com.sonora.playback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VideoRequestsTest {
    @Test fun expiredUrlIsRefreshedOnlyOnceEvenAcrossReattachment() = runTest {
        for (status in listOf(403, 410)) {
            val requests = VideoRequests<String>(this)
            val view = Any()
            requests.attach("song", view)
            assertFalse(requests.retryExpired(404))
            assertFalse(requests.retryExpired(null))
            assertTrue(requests.retryExpired(status))
            requests.detach(view)
            requests.attach("song", Any())
            assertFalse(requests.retryExpired(410))
            assertFalse(requests.retryExpired(403))
            requests.attach("next", Any())
            assertTrue(requests.retryExpired(status))
        }
    }

    @Test fun tabExitAndBackgroundStopVideoOnlyAndRejectFurtherFetches() = runTest {
        val requests = VideoRequests<String>(this)
        val view = Any()
        repeat(2) {
            val cancelled = CompletableDeferred<Unit>()
            requests.attach("omv", view)
            requests.resolve({ try { awaitCancellation() } finally { cancelled.complete(Unit) } }) { _, _ -> fail() }
            runCurrent()
            assertTrue(requests.detach(view))
            assertFalse(requests.enabled)
            assertFalse(requests.retryExpired(410))
            requests.resolve({ error("no fetch without a visible surface") }) { _, _ -> fail() }
            runCurrent()
            assertTrue(cancelled.isCompleted)
        }
    }

    @Test fun lateResultAndOutgoingViewCannotReplaceNewVideo() = runTest {
        val requests = VideoRequests<String>(this)
        val old = Any()
        val pending = CompletableDeferred<String>()
        val applied = mutableListOf<String?>()
        requests.attach("first", old)
        requests.resolve({ withContext(NonCancellable) { pending.await() } }) { url, _ -> applied += url }
        runCurrent()
        requests.attach("next", Any())
        assertFalse(requests.detach(old))
        assertTrue(requests.enabled)
        requests.resolve({ "new" }) { url, _ -> applied += url }
        pending.complete("stale")
        advanceUntilIdle()
        assertEquals(listOf("new"), applied)
    }

    @Test fun nestedNetworkTimeoutReturnsAnErrorToTheVisibleOwner() = runTest {
        val requests = VideoRequests<String>(this)
        requests.attach("song", Any())
        var failed = false
        requests.resolve({ withTimeout(100) { awaitCancellation() } }) { url, error ->
            failed = url == null && error != null
        }
        advanceUntilIdle()
        assertTrue(failed)
    }

    @Test fun changingQualityCancelsTheOldFetchAndTimeoutFallsBack() = runTest {
        val requests = VideoRequests<String>(this)
        val results = mutableListOf<String?>()
        requests.attach("omv", Any())
        requests.resolve({ awaitCancellation() }) { _, _ -> fail() }
        runCurrent()
        requests.resolve({ "720p" }) { url, _ -> results += url }
        runCurrent()
        requests.resolve({ awaitCancellation() }) { url, _ -> results += url }
        advanceUntilIdle()
        assertEquals(listOf("720p", null), results)
    }
}
