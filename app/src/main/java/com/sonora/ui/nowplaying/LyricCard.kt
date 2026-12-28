package com.sonora.ui.nowplaying

import android.content.Context
import android.graphics.Bitmap
import androidx.annotation.RequiresApi
import com.sonora.ui.profile.publicProfileHandle
import com.sonora.ui.replay.ReplayIdentity
import com.sonora.ui.replay.saveCardPng
import com.sonora.ui.replay.shareCardPng
import java.io.File
import java.util.UUID
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The scaffold's ReplayIdentity already excludes account metadata when a local alias wins.
private val placeholders = setOf("personal", "channel", "null", "unknown", "local listener", "local-audiophile")

internal fun lyricCardIdentity(identity: ReplayIdentity?, show: Boolean): ReplayIdentity? {
    if (!show || identity == null) return null
    fun valid(label: String): Boolean {
        val value = label.removePrefix("@").trim()
        return value.isNotEmpty() && value.lowercase() !in placeholders && '@' !in value && value.none(Char::isISOControl)
    }
    val name = identity.handle.publicProfileHandle()?.takeIf(::valid)
        ?: identity.name.trim().takeIf(::valid) ?: return null
    return identity.copy(name = name, handle = null)
}

internal fun lyricCardFilename(title: String): String {
    // Bound UTF-8 bytes even for multi-byte scripts and avoid splitting a surrogate pair.
    val slug = title.take(48).lowercase().replace(Regex("""[^\p{L}\p{N}]+"""), "-").trim('-').ifEmpty { "song" }
    return "sonora-lyrics-$slug-${System.currentTimeMillis()}-${UUID.randomUUID()}.png"
}

@RequiresApi(29)
internal suspend fun saveLyricCard(context: Context, image: Bitmap, filename: String) = withContext(Dispatchers.IO) {
    saveCardPng(context, image, filename)
}

internal suspend fun shareLyricCard(context: Context, image: Bitmap, filename: String, chooserTitle: String) =
    shareCardPng(context, image, filename, chooserTitle, File(context.cacheDir, "replay/lyrics"))

internal object LyricCardLayout {
    const val WIDTH = 1080
    const val HEIGHT = 1920
    const val LEFT = 72
    const val RIGHT = WIDTH - LEFT
    const val INSET = 64
    const val CONTENT_LEFT = LEFT + INSET
    const val CONTENT_RIGHT = RIGHT - INSET
    const val CONTENT_WIDTH = CONTENT_RIGHT - CONTENT_LEFT
    const val COVER = 176
    const val LOGO = 64
    const val AVATAR = 60
    const val LABEL_GAP = 16
    const val HEADER_TO_TEXT = 64
    const val TEXT_TO_RULE = 68
    const val RULE_TO_FOOTER = 36
    const val MAX_HEIGHT = 1592
    private const val FIXED = INSET * 2 + COVER + HEADER_TO_TEXT + TEXT_TO_RULE + RULE_TO_FOOTER + LOGO
    const val TEXT_HEIGHT = MAX_HEIGHT - FIXED

    fun panelHeight(textHeight: Int) = (FIXED + textHeight).coerceIn(740, MAX_HEIGHT)
    fun nameWidth(brandEnd: Float) = (CONTENT_RIGHT - brandEnd - 40f - AVATAR - LABEL_GAP).coerceAtLeast(0f)

    /** Measure real hard breaks and wraps, including scripts without word spaces. Never crop a chosen line. */
    fun textSize(lines: Int, measureHeight: (Int) -> Int): Int {
        require(lines in 1..MAX_LYRIC_SELECTION)
        var low = 1
        var high = when (lines) {
            1, 2 -> 104
            3, 4 -> 94
            else -> 84
        }
        while (low < high) {
            val size = (low + high + 1) / 2
            if (measureHeight(size) <= TEXT_HEIGHT) low = size else high = size - 1
        }
        return low
    }
}

internal class LyricCardLight(val meanLuminance: Float, peak: Int) {
    private val bright = sqrt(meanLuminance.coerceIn(0f, 1f))
    val topTint = .28f + .12f * bright
    val bottomTint = topTint + .04f
    val sheen = .10f

    // Cap the brightest channel at 82 before the 10% white sheen. Even 86% white text
    // keeps 4.5:1 contrast over a highlight. The darkest tint's largest channel is 23.
    private val minScrim = 1f - (82f - 23f * topTint) / ((1f - topTint) * peak.coerceAtLeast(1))
    val scrim = maxOf(.24f + .29f * bright, minScrim)

    companion object {
        private val linear = DoubleArray(256) {
            val v = it / 255.0
            if (v <= .04045) v / 12.92 else ((v + .055) / 1.055).pow(2.4)
        }

        /** Sample the centered panel on the final blurred lens, before applying the scrim. */
        fun fromPanel(pixels: IntArray, width: Int, height: Int, panelTop: Float): LyricCardLight {
            val left = (LyricCardLayout.LEFT.toFloat() * width / LyricCardLayout.WIDTH).roundToInt()
            val top = (panelTop * height / LyricCardLayout.HEIGHT).roundToInt()
            var sum = 0.0
            var peak = 0
            var count = 0
            for (y in top until height - top) for (x in left until width - left) {
                val pixel = pixels[y * width + x]
                val r = pixel ushr 16 and 255
                val g = pixel ushr 8 and 255
                val b = pixel and 255
                sum += .2126 * linear[r] + .7152 * linear[g] + .0722 * linear[b]
                peak = maxOf(peak, maxOf(r, g, b))
                count++
            }
            return LyricCardLight((sum / count).toFloat(), peak)
        }
    }
}
