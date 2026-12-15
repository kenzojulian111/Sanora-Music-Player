package com.sonora.data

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
import com.sonora.qobuz.QobuzApiClient
import com.sonora.qobuz.transport
import java.io.IOException

internal suspend fun openQobuzDescriptor(context: Context, uri: Uri): ParcelFileDescriptor? {
    if (uri.scheme != "qobuz") return null
    val id = uri.pathSegments.singleOrNull()?.toLongOrNull()
    require(uri.authority == "track" && id != null && id > 0) { "Invalid Qobuz track" }
    return boundedProviderRead(timeoutMs = 30_000) {
        val storage = checkNotNull(context.getSystemService(StorageManager::class.java))
        val api = QobuzApiClient.get(context)
        val quality = api.account.quality
        val thread = HandlerThread("qobuz-proxy")
        val source = HttpFlacInputSource(transport, resolve = { refresh ->
            api.resolve(id, quality, refresh).url
        })
        // Native playback duplicates the fd. Release only after the last duplicate closes.
        val callback = object : ProxyFileDescriptorCallback() {
            override fun onGetSize(): Long = source.length

            override fun onRead(offset: Long, size: Int, data: ByteArray): Int = try {
                source.readAt(offset, data, size)
            } catch (e: IOException) {
                throw ErrnoException("read", OsConstants.EIO, e)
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
