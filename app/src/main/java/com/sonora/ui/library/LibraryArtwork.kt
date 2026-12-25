package com.sonora.ui.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil.request.ImageRequest
import coil.size.Precision

internal enum class CoverSize(val pixels: Int) { Row(160), Card(400), Detail(512) }

@Composable
internal fun rememberLibraryArtwork(url: String?, size: CoverSize): ImageRequest {
    val context = LocalContext.current
    return remember(context, url, size) {
        val thumbnail = size == CoverSize.Row
        ImageRequest.Builder(context)
            .data(url)
            .size(size.pixels)
            .precision(Precision.INEXACT) // Avoid scaling a small source up during decode.
            // Coil 2.7 only uses RGB565 for software JPEGs. Keep alpha on other formats.
            .allowHardware(!thumbnail)
            .allowRgb565(thumbnail)
            // Share source bytes on disk, but isolate differently decoded bitmaps in memory.
            .setParameter("sonora.coverSize", size.pixels)
            .build()
    }
}
