package com.sonora.ui.nowplaying

import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot

/** All distances are local deck dp; the arm points down at zero degrees. */
internal class TonearmGeometry(val width: Float, val height: Float, val wide: Boolean) {
    val discX = width * if (wide) .245f else .17f
    val discY = height * .5f
    val radius = minOf(height * .997f, width * if (wide) 1.02f else 1.22f) * .5f
    val unit = minOf(width, height) * .86f

    // Right rail: 14dp inset + 42dp button + 8dp clearance. On short decks
    // the badge can reach the counterweight, so reserve its entire swept width.
    private val shortDeck = ((300f - height) / 30f).coerceIn(0f, 1f)
    val pivotX = when {
        wide -> width * .83f
        width < 300f -> width * .80f // no portrait rail
        else -> minOf(width * .80f, width - 64f - unit * (.072f + .094f * shortDeck))
    }
    val pivotY = height * .16f
    private val distance = hypot(pivotX - discX, discY - pivotY)
    private val bearing = atan2(pivotX - discX, discY - pivotY)
    // Keep both grooves reachable on unusually wide and tall decks.
    val length = (height * .73f).coerceIn(distance - .18f * radius, distance + .35f * radius)

    // Intersection of the fixed-length arm's arc with a concentric record groove.
    private fun angleAt(radialFraction: Float): Float {
        val r = radius * radialFraction
        val cosine = (distance * distance + length * length - r * r) / (2f * distance * length)
        return Math.toDegrees((bearing - acos(cosine.coerceIn(-1f, 1f))).toDouble()).toFloat()
    }

    private val parked = angleAt(1.18f).coerceAtLeast(0f)
    private val outer = angleAt(.95f)
    private val inner = angleAt(.565f)

    /** Called only by the layer transform. No trigonometry on playback ticks. */
    fun angle(cue: Float, progress: Float): Float {
        val groove = outer + (inner - outer) * progress.coerceIn(0f, 1f)
        return parked + (groove - parked) * cue.coerceIn(0f, 1f)
    }
}
