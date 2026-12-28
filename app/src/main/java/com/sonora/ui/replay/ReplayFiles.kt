package com.sonora.ui.replay

import java.io.File

internal fun replayFilename(name: String, now: Long = System.currentTimeMillis()): String {
    val slug = name.take(60).lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "card" }
    return "sonora-replay-$slug-$now.png"
}

internal fun cleanReplay(directory: File, now: Long = System.currentTimeMillis()) {
    directory.listFiles()?.filter { it.isFile && it.extension == "png" }
        ?.sortedByDescending { it.lastModified() }?.forEachIndexed { index, file ->
            if (index >= 5 || now - file.lastModified() > 86_400_000L) file.delete()
        }
}

@Synchronized internal fun writeCardFile(directory: File, filename: String, encode: (java.io.OutputStream) -> Boolean): File {
    require(filename.endsWith(".png") && '/' !in filename && '\\' !in filename)
    val file = File(directory, filename)
    if (!file.createNewFile()) throw java.io.IOException("Card file already exists")
    var complete = false
    try {
        file.outputStream().buffered().use { if (!encode(it)) throw java.io.IOException("Could not encode PNG") }
        complete = true
        cleanReplay(directory)
        return file
    } finally {
        if (!complete) file.delete()
    }
}
