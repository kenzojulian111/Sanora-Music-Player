package com.sonora.playback

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.OsConstants
import com.sonora.core.audio.boundedProviderRead
import com.sonora.qobuz.HttpFlacInputSource
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.util.concurrent.TimeUnit

private val driveAudioHttp = OkHttpClient.Builder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .callTimeout(20, TimeUnit.SECONDS)
    .retryOnConnectionFailure(false)
    .build()

/** A public Drive FLAC is seekable through a bounded HTTP ring, never a full RAM download. */
internal suspend fun openDriveDescriptor(context: Context, uri: Uri): ParcelFileDescriptor? {
    if (uri.scheme != "drive") return null
    val id = uri.authority?.takeIf { it.isNotBlank() } ?: throw IOException("Invalid Google Drive track")
    return boundedProviderRead(timeoutMs = 30_000) {
        val storage = checkNotNull(context.getSystemService(StorageManager::class.java))
        val thread = HandlerThread("sonora-drive-proxy")
        val source = HttpFlacInputSource(
            driveAudioHttp,
            resolve = { refresh ->
                if (refresh) DriveStream.forget(id)
                runBlocking { DriveStream.resolve(id) }.toHttpUrl()
            },
            capacity = 512 * 1024,
            validateResponse = ::validateDriveFlacResponse,
        )
        // libFLAC owns a duplicate. Release the producer only when the last
        // native/provider fd closes, including failure and cancellation.
        val callback = object : ProxyFileDescriptorCallback() {
            override fun onGetSize(): Long = source.length
            override fun onRead(offset: Long, size: Int, data: ByteArray): Int = try {
                source.readAt(offset, data, size)
            } catch (failure: IOException) {
                throw ErrnoException("Google Drive read", OsConstants.EIO, failure)
            }
            override fun onRelease() {
                source.close()
                thread.quitSafely()
            }
        }
        try {
            source.prepare()
            thread.start()
            storage.openProxyFileDescriptor(
                ParcelFileDescriptor.MODE_READ_ONLY, callback, Handler(thread.looper),
            )
        } catch (failure: Throwable) {
            callback.onRelease()
            throw failure
        }
    }
}

internal fun validateDriveFlacResponse(response: Response, offset: Long) {
    // Reject quota/interstitial responses before reading them into the ring.
    // Throwing here also avoids waiting for a quota Retry-After in playback.
    if (response.code == 429) throw IOException("Google Drive answered HTTP 429; download quota or rate limit exceeded")
    if (!response.isSuccessful) throw IOException("Google Drive answered HTTP ${response.code}")
    if (response.header("Content-Type").orEmpty().contains("html", ignoreCase = true)) {
        throw IOException("Google Drive returned a web page instead of FLAC audio")
    }
    if (offset == 0L && response.isSuccessful && response.peekBody(4).string() != "fLaC") {
        throw IOException("Google Drive did not return FLAC audio")
    }
}
