package com.sonora.ui.components

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize

internal enum class GlassTier { Frost, Blur, Lens }

internal const val GLASS_SCALE = .5f

/** Round outwards so the final column and row of an odd-sized crop are covered. */
internal fun glassCropSize(size: IntSize): IntSize = IntSize(
    (size.width.coerceAtLeast(1) - 1) / 2 + 1,
    (size.height.coerceAtLeast(1) - 1) / 2 + 1,
)

internal fun glassTier(sdk: Int, reduced: Boolean = false): GlassTier = when {
    reduced || sdk < 31 -> GlassTier.Frost
    sdk < 33 -> GlassTier.Blur
    else -> GlassTier.Lens
}

/** Both origins must be in the same root. Intersect rather than shifting an off-screen pill. */
internal fun glassSampleRect(
    sourceOrigin: IntOffset, sourceSize: IntSize, pillOrigin: IntOffset, pillSize: IntSize,
): IntRect? {
    if (sourceSize.width <= 0 || sourceSize.height <= 0 || pillSize.width <= 0 || pillSize.height <= 0) return null
    val x = pillOrigin.x.toLong() - sourceOrigin.x
    val y = pillOrigin.y.toLong() - sourceOrigin.y
    if (x >= sourceSize.width || y >= sourceSize.height || x + pillSize.width <= 0 || y + pillSize.height <= 0) return null
    return IntRect(
        x.coerceAtLeast(0).toInt(), y.coerceAtLeast(0).toInt(),
        (x + pillSize.width).coerceAtMost(sourceSize.width.toLong()).toInt(),
        (y + pillSize.height).coerceAtMost(sourceSize.height.toLong()).toInt(),
    )
}

internal fun miniPlayerProgress(positionMs: Long, durationMs: Long): Float =
    if (durationMs <= 0L) 0f else positionMs.coerceIn(0L, durationMs).toFloat() / durationMs

/** Offset in tab widths, measured from the physical left edge (independent of saved root IDs). */
internal fun lensOffset(position: Float, count: Int, rtl: Boolean): Float {
    val last = (count.coerceAtLeast(1) - 1).toFloat()
    val bounded = if (position.isFinite()) position.coerceIn(0f, last) else 0f
    return if (rtl) last - bounded else bounded
}
