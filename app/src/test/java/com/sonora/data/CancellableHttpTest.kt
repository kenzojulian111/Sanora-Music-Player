package com.sonora.data

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import okhttp3.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test

class CancellableHttpTest {
    @Test fun forwardsStatusAndBody() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(201).setBody("saved"))
            val result = OkHttpClient().readCancellable(Request.Builder().url(server.url("/test")).build())
            assertEquals(201 to "saved", result)
        }
    }

    @Test fun cancellingImportCancelsItsInflightHttpCall() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val started = CompletableDeferred<Call>()
            val client = OkHttpClient.Builder().eventListener(object : EventListener() {
                override fun callStart(call: Call) { started.complete(call) }
            }).build()
            val job = launch { client.readCancellable(Request.Builder().url(server.url("/slow")).build()) }
            val call = started.await()
            job.cancelAndJoin()
            assertTrue(call.isCanceled())
        }
    }
}
