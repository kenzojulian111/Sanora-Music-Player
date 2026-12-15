package com.sonora.core.audio

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

// A provider can ignore interruption. Never let abandoned reads exhaust the shared IO pool.
private val providerPool = ThreadPoolExecutor(0, 4, 30, TimeUnit.SECONDS, SynchronousQueue()) { task ->
    Thread(task, "SonoraProviderRead").apply { isDaemon = true }
}

suspend fun <T : Any> boundedProviderRead(timeoutMs: Long = 5_000, block: () -> T): T {
    // The timeout can also win after the continuation resumes but before the result is returned.
    var received: T? = null
    try {
        return withTimeoutOrNull(timeoutMs) {
            runProviderRead(block).also { received = it }
        } ?: throw IOException("Provider read timed out after $timeoutMs ms")
    } catch (e: Exception) {
        (received as? Closeable)?.close()
        throw e
    }
}

private suspend fun <T : Any> runProviderRead(block: () -> T): T =
    suspendCancellableCoroutine { continuation ->
        val task = try {
            providerPool.submit {
                val value = try { block() } catch (e: Exception) {
                    continuation.resumeWithException(e)
                    return@submit
                }
                continuation.resume(value) { _, late, _ -> (late as? Closeable)?.close() }
            }
        } catch (e: RejectedExecutionException) {
            throw IOException("Provider worker limit reached", e)
        }
        continuation.invokeOnCancellation { task.cancel(true) }
    }
