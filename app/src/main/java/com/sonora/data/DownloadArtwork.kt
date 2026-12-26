package com.sonora.data

import android.graphics.BitmapFactory
import java.io.File
import java.io.InputStream
import java.util.UUID

private const val MAX_BYTES = 8L * 1024 * 1024

// Keep the original compressed bytes. Decode a small preview before retiring a public copy.
private fun imageExtension(file: File): String {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    val extension = when (options.outMimeType) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        else -> error("Unsupported download cover")
    }
    require(options.outWidth > 0 && options.outHeight > 0)
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 256) options.inSampleSize *= 2
    checkNotNull(BitmapFactory.decodeFile(file.path, options)).recycle()
    return extension
}

internal class DownloadArtwork(filesDir: File, private val inspect: (File) -> String = ::imageExtension) {
    private val directory = filesDir.resolve("download_artwork")
    private fun prefix(audioUri: String) = UUID.nameUUIDFromBytes(audioUri.toByteArray()).toString() + "-"

    fun save(audioUri: String, input: InputStream, expected: Long): File {
        require(expected <= MAX_BYTES)
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory)
        // Separate attempts, including a cancelled worker and its replacement, never share a file.
        val temp = File.createTempFile(prefix(audioUri), ".part", directory)
        try {
            var count = 0L
            temp.outputStream().use { output ->
                val buffer = ByteArray(16384)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    count += n
                    require(count <= MAX_BYTES)
                    output.write(buffer, 0, n)
                }
                output.fd.sync()
            }
            check(count > 0 && temp.length() == count && (expected < 0 || count == expected))
            val ext = inspect(temp)
            require(ext in listOf("jpg", "png", "webp"))
            val result = directory.resolve(temp.nameWithoutExtension + "." + ext)
            check(!result.exists() && temp.renameTo(result))
            return result
        } finally {
            temp.delete()
        }
    }

    fun remove(audioUri: String, file: File): Boolean {
        if (file.parentFile != directory || !file.name.startsWith(prefix(audioUri)) ||
            file.extension !in listOf("jpg", "png", "webp")) return false
        return !file.exists() || file.delete()
    }

    suspend fun migrate(record: DownloadRecord, name: String, expected: Long,
                        open: () -> InputStream, commit: suspend (File) -> Boolean, delete: () -> Boolean) {
        require(record.artworkUri?.startsWith("content://") == true && record.uri != record.artworkUri)
        require(Regex("[A-Za-z0-9_-]{11}").matches(record.videoId) && name == "cover-" + record.videoId + ".jpg")
        val copy = open().use { save(record.uri, it, expected) }
        var committed = false
        try {
            val lastReference = commit(copy)
            committed = true
            if (lastReference) check(delete())
        } finally {
            if (!committed) copy.delete()
        }
    }
}
