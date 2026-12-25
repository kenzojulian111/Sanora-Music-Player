package com.sonora.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Main-thread ownership. A stale view (including outgoing AnimatedContent) cannot
 * detach the new view, and a late resolver result cannot change the playing item. */
internal class VideoRequests<T>(private val scope: CoroutineScope) {
    private var owner: Any? = null
    private var id: String? = null
    private var request: Job? = null
    private var refreshed = false
    val enabled get() = owner != null

    fun attach(videoId: String, view: Any) {
        if (id != videoId) refreshed = false
        cancelPending()
        owner = view
        id = videoId
    }

    fun detach(view: Any): Boolean {
        if (owner !== view) return false
        owner = null
        cancelPending()
        return true
    }

    fun cancelPending() {
        request?.cancel()
        request = null
    }

    fun retryExpired(httpStatus: Int?): Boolean {
        if (!enabled || refreshed || (httpStatus != 403 && httpStatus != 410)) return false
        refreshed = true
        return true
    }

    fun resolve(fetch: suspend () -> T?, complete: (T?, Exception?) -> Unit) {
        if (!enabled) return
        cancelPending()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var failure: Exception? = null
            val result = try {
                withTimeoutOrNull(20_000) { fetch() }
            } catch (e: CancellationException) {
                // A nested network timeout is a failure; a detached owner must not publish it.
                currentCoroutineContext().ensureActive()
                failure = e
                null
            } catch (e: Exception) {
                failure = e
                null
            }
            currentCoroutineContext().ensureActive()
            request = null
            complete(result, failure)
        }
        request = job
        job.start()
    }
}
