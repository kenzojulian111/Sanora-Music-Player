package com.sonora.ui.library

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.createBitmap
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.sonora.data.Track
import com.sonora.ui.ArtworkLoader
import com.sonora.ui.coverKey
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private fun String?.artUri(): String? {
    val raw = this?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (raw.startsWith('/')) return URI("file", null, raw, null).toASCIIString()
    return when {
        raw.startsWith("https://") || raw.startsWith("http://") ->
            raw.takeIf { runCatching { URI(it).host != null }.getOrDefault(false) }
        raw.startsWith("content://") -> raw.takeIf { it.removePrefix("content://").substringBefore('/').isNotBlank() }
        raw.startsWith("file:/") -> raw.takeIf { it.removePrefix("file:").trimStart('/').isNotBlank() }
        else -> null
    }
}

private const val MAX_TRACK_MISSES = 4

/** Count decoded images, not just metadata. A long offline playlist must not queue every URL. */
internal inline fun <T : Any> resolveDetailArtwork(
    thumbnail: String?, tracks: List<Track>, collage: Boolean, load: (Track, Int) -> T?,
): List<T> {
    val seen = hashSetOf<String>()
    thumbnail.artUri()?.let { uri ->
        seen += uri
        load(Track("cover", uri, "", "", "", 0, null, uri), 600)?.let { return listOf(it) }
    }
    val covers = mutableListOf<T>()
    var misses = 0
    for (track in tracks) {
        val uri = track.artworkUri.artUri()
        val embedded = track.pictureOffset != null && track.pictureOffset >= 0 && track.pictureLength > 0 && track.uri.isNotBlank()
        if (!embedded && uri == null) continue
        val source = if (embedded) "embedded:${track.uri}:${track.pictureOffset}" else uri!!
        if (!seen.add(source)) continue
        val result = load(track.copy(artworkUri = uri), if (covers.isEmpty()) 600 else 300)
        if (result != null) {
            covers += result
            if (!collage || covers.size == 4) return covers
        } else if (++misses >= MAX_TRACK_MISSES) break
    }
    return covers.take(1)
}

internal fun detailSources(thumbnail: String?, tracks: List<Track>, collage: Boolean): List<Track> =
    resolveDetailArtwork(thumbnail, tracks, collage) { source, _ -> source }

private fun collageBitmap(covers: List<Bitmap>): Bitmap {
    val edge = 300
    val result = createBitmap(edge * 2, edge * 2)
    val canvas = Canvas(result)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    covers.forEachIndexed { i, cover ->
        val side = minOf(cover.width, cover.height)
        val x = (cover.width - side) / 2
        val y = (cover.height - side) / 2
        val left = i % 2 * edge
        val top = i / 2 * edge
        canvas.drawBitmap(cover, Rect(x, y, x + side, y + side), Rect(left, top, left + edge, top + edge), paint)
    }
    return result
}

// Reuse the grid's memory key and source bytes (including cached YTM song thumbnails).
// Only ArtworkLoader should access the network. The wash needs CPU-readable pixels.
private suspend fun ImageRequest.cachedCover(url: String): Bitmap? {
    val request = newBuilder().data(url).networkCachePolicy(CachePolicy.DISABLED).build()
    val result = context.imageLoader.execute(request) as? SuccessResult
    val bitmap = (result?.drawable as? BitmapDrawable)?.bitmap ?: return null
    return if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
}

@Composable
internal fun rememberDetailCover(thumbnail: String?, tracks: List<Track>, collage: Boolean): Bitmap? {
    val context = LocalContext.current.applicationContext
    val latestTracks by rememberUpdatedState(tracks)
    val header = remember(thumbnail) { detailSources(thumbnail, emptyList(), false).singleOrNull() }
    val card = rememberLibraryArtwork(header?.artworkUri, CoverSize.Card)
    return key(header, collage, context) {
        produceState<Bitmap?>(null) {
            withContext(Dispatchers.IO) {
                suspend fun load(source: Track, size: Int): Bitmap? = withTimeoutOrNull(3500) {
                    val key = source.coverKey()
                    val url = source.artworkUri?.takeIf { source.pictureOffset == null && it.startsWith("https://") }
                    ArtworkLoader.cached(key, size)
                        ?: url?.let { card.cachedCover(it) }
                        ?: ArtworkLoader.load(context.contentResolver, context, source, key, size)
                }
                if (header != null) {
                    value = load(header, 600)
                    if (value != null) return@withContext
                }
                // Loading the songs later must not restart a successful thumbnail request.
                snapshotFlow { latestTracks }.collectLatest { songs ->
                    val covers = resolveDetailArtwork(header?.uri, songs, collage) { source, size ->
                        if (source == header) null // Already tried before observing the list.
                        else load(source, size)?.also { if (size == 600) value = it }
                    }
                    value = if (covers.size == 4) collageBitmap(covers) else covers.firstOrNull()
                }
            }
        }.value
    }
}
