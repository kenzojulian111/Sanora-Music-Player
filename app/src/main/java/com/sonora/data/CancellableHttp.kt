package com.sonora.data

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import java.io.IOException

/** Cancelling a matching/import job also closes its in-flight InnerTube request. */
internal suspend fun OkHttpClient.readCancellable(request: Request): Pair<Int, String> = suspendCancellableCoroutine { pending ->
    val call = newCall(request)
    pending.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (pending.isActive) pending.resumeWith(Result.failure(e))
        }
        override fun onResponse(call: Call, response: Response) {
            try {
                val result = response.use { it.code to it.body?.string().orEmpty() }
                if (pending.isActive) pending.resumeWith(Result.success(result))
            } catch (e: Exception) { if (pending.isActive) pending.resumeWith(Result.failure(e)) }
        }
    })
}
