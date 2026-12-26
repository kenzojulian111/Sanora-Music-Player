package com.sonora.data

import com.sonora.R
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.sonora.BuildConfig
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

internal class UpdateFailure(val label: Int, val status: Int = 0) : IOException()

internal fun checkStatus(code: Int) {
    when (code) {
        200, 304 -> Unit
        403, 429 -> throw UpdateFailure(R.string.upd_limited)
        else -> throw UpdateFailure(R.string.upd_http, code)
    }
}

private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

internal class UpdateRequest(private val client: OkHttpClient = http) {
    @Volatile private var active: Call? = null
    @Volatile var cancelled = false
        private set
    fun cancel() {
        cancelled = true
        active?.cancel()
    }
    private fun ensureActive() {
        if (cancelled) throw CancellationException()
    }

    private fun <T> get(url: String, etag: String? = null, stream: Boolean = false, read: (Response) -> T): T {
        var target = url
        repeat(6) { hop ->
            val api = target == UpdateChecker.API
            if (!api && !UpdateChecker.safeUrl(target, redirect = hop > 0)) throw UpdateFailure(R.string.upd_unsafe)
            val request = Request.Builder().url(target).header("User-Agent", "SONORA/" + BuildConfig.VERSION_NAME)
            if (api) {
                request.header("Accept", "application/vnd.github+json")
                if (etag != null) request.header("If-None-Match", etag)
            }
            val call = client.newCall(request.build())
            call.timeout().timeout(if (stream) 900L else 30L, TimeUnit.SECONDS)
            active = call
            ensureActive()
            call.execute().use { response ->
                if (!api && response.isRedirect) {
                    target = response.header("Location") ?: throw UpdateFailure(R.string.upd_link)
                } else {
                    checkStatus(response.code)
                    if (response.code == 304 && etag == null) throw UpdateFailure(R.string.upd_cache)
                    return read(response)
                }
            }
        }
        throw UpdateFailure(R.string.upd_redirect)
    }

    private fun Response.bounded(limit: Long): ByteArray {
        val source = body.source()
        if (source.request(limit + 1)) throw UpdateFailure(R.string.upd_large)
        return source.readByteArray()
    }

    fun latest(etag: String?, cached: String?): Pair<String, String?> = get(UpdateChecker.API, etag) {
        if (it.code == 304) requireNotNull(cached) to etag
        else it.bounded(2_000_000).decodeToString() to it.header("ETag")
    }
    fun banner(url: String) = get(url) { it.bounded(4_000_000) }

    private fun checksum(release: Release, apk: Asset): String {
        apk.digest?.let { return Checksums.digest(it) ?: throw UpdateFailure(R.string.upd_digest) }
        val sums = release.sums ?: throw UpdateFailure(R.string.upd_no_sum)
        return get(sums.url) {
            Checksums.entry(it.bounded(256_000).decodeToString(), apk.name, sums.name.endsWith(".sha256", true))
                ?: throw UpdateFailure(R.string.upd_entry)
        }
    }

    fun download(context: Context, release: Release, progress: (Long) -> Unit, verifying: () -> Unit): File {
        val apk = requireNotNull(release.apk)
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        if (apk.size <= 0 || apk.size > dir.usableSpace - 4_194_304) throw UpdateFailure(R.string.upd_space)
        val expected = checksum(release, apk)
        val part = File.createTempFile("sonora-", ".part", dir)
        try {
            val sha = MessageDigest.getInstance("SHA-256")
            var count = 0L
            get(apk.url, stream = true) { response ->
                response.body.byteStream().use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(65536)
                        while (true) {
                            ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            count += n
                            if (count > apk.size) throw UpdateFailure(R.string.upd_bad_sum)
                            output.write(buffer, 0, n)
                            sha.update(buffer, 0, n)
                            progress(count)
                        }
                    }
                }
            }
            ensureActive()
            verifying()
            if (count != apk.size || !Checksums.matches(expected, sha.digest())) throw UpdateFailure(R.string.upd_bad_sum)
            val file = File(dir, "SONORA-$expected.apk")
            Files.move(part.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            try {
                ensureActive()
                verifyArchive(context, file)
                ensureActive()
                return file
            } catch (e: Exception) {
                file.delete()
                throw e
            }
        } finally {
            part.delete()
        }
    }
}

@Suppress("DEPRECATION")
private fun PackageInfo.signers() = if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners?.toSet()
    else signatures?.toSet()

@Suppress("DEPRECATION")
private fun verifyArchive(context: Context, file: File) {
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val pm = context.packageManager
    val current = pm.getPackageInfo(context.packageName, flags)
    val candidate = pm.getPackageArchiveInfo(file.path, flags) ?: throw UpdateFailure(R.string.upd_invalid)
    if (candidate.packageName != context.packageName) throw UpdateFailure(R.string.upd_package)
    if (PackageInfoCompat.getLongVersionCode(candidate) < PackageInfoCompat.getLongVersionCode(current))
        throw UpdateFailure(R.string.upd_older)
    val signers = current.signers()
    if (signers.isNullOrEmpty() || signers != candidate.signers())
        throw UpdateFailure(R.string.upd_signature)
}

@Suppress("DEPRECATION")
internal fun cleanUpdates(context: Context) {
    File(context.cacheDir, "updates").listFiles()?.forEach { file ->
        if (file.extension == "part") file.delete()
        if (file.extension == "apk") {
            val info = context.packageManager.getPackageArchiveInfo(file.path, 0)
            if (info == null || PackageInfoCompat.getLongVersionCode(info) <= BuildConfig.VERSION_CODE) file.delete()
        }
    }
}
