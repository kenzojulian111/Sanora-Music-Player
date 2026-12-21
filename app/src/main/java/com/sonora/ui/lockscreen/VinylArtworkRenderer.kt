package com.sonora.ui.lockscreen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Bitmap.Config

/** Renders a Picture Disc Vinyl square bitmap for lockscreen / notification artwork. */
object VinylArtworkRenderer {

    private const val SIZE = 512

    private val OBSIDIAN = 0xFF08080B.toInt()
    private val RIM_DARK = 0xFF1A1A1E.toInt()
    private val RIM_LIGHT = 0xFF2A2A2E.toInt()
    private val DISC_FACE = 0xFF121214.toInt()
    private val GROOVE_EVEN = 0xFF2A2A2E.toInt()
    private val GROOVE_ODD = 0xFF1E1E22.toInt()
    private val RIM_INNER = 0xFF4A4A4A.toInt()
    private val NO_COVER = 0xFF6A6A6A.toInt()
    private val SPINDLE = 0xFF08080B.toInt()
    private val SPINDLE_GLINT = 0xFFC0C0C0.toInt()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).also {
        it.setDither(true)
        it.setFilterBitmap(true)
    }

    /** Renders cover art into a Picture Disc Vinyl: circular disc with grooves, rim bevel,
     * iridescent sheen, center spindle hole, on an Obsidian backdrop. */
    fun render(cover: Bitmap?): Bitmap {
        val output = Bitmap.createBitmap(SIZE, SIZE, Config.ARGB_8888)
        val canvas = Canvas(output)
        val center = SIZE / 2f
        val radius = SIZE / 2f

        // Obsidian backdrop.
        paint.color = OBSIDIAN
        paint.shader = null
        canvas.drawCircle(center, center, radius, paint)

        // Blurred dark album-tinted glow behind the disc (subtle, from cover average).
        cover?.let { coverBitmap ->
            val avg = averageColor(coverBitmap)
            paint.shader = android.graphics.RadialGradient(
                center, center, radius * 0.9f,
                intArrayOf(avg, OBSIDIAN),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(center, center, radius * 1.05f, paint)
            paint.shader = null
        }

        // Outer rim bevel (dark glossy ring).
        paint.setStyle(Paint.Style.FILL)
        paint.color = RIM_DARK
        canvas.drawCircle(center, center, radius * 0.985f, paint)
        paint.color = RIM_LIGHT
        canvas.drawCircle(center, center, radius * 0.965f, paint)

        // Main vinyl disc face (dark charcoal).
        paint.color = DISC_FACE
        canvas.drawCircle(center, center, radius * 0.915f, paint)

        // Concentric vinyl grooves.
        for (g in 1..24) {
            val grooveRadius = radius * (0.12f + g * 0.032f)
            if (grooveRadius > radius * 0.92f) break
            paint.color = if (g % 2 == 0) GROOVE_EVEN else GROOVE_ODD
            paint.strokeWidth = if (g % 4 == 0) 2.5f else 1.2f
            paint.setStyle(Paint.Style.STROKE)
            canvas.drawCircle(center, center, grooveRadius, paint)
        }
        paint.setStyle(Paint.Style.FILL)

        // Diagonal iridescent rainbow sheen (subtle).
        val iridescent = android.graphics.LinearGradient(
            0f, 0f, SIZE.toFloat(), SIZE.toFloat(),
            intArrayOf(
                0x1AFFFFFF.toInt(), 0x0AFFD700.toInt(), 0x1AFFFFFF.toInt(),
                0x0A00BFFF.toInt(), 0x1AFFFFFF.toInt()
            ),
            null, Shader.TileMode.CLAMP
        )
        paint.shader = iridescent
        paint.setXfermode(android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SCREEN))
        canvas.drawCircle(center, center, radius * 0.88f, paint)
        paint.setXfermode(null)
        paint.shader = null

        // Soft white specular highlight (top-left diagonal).
        val specular = android.graphics.RadialGradient(
            center - radius * 0.35f, center - radius * 0.35f, radius * 0.6f,
            intArrayOf(0x2AFFFFFF.toInt(), 0x00FFFFFF.toInt()),
            null, Shader.TileMode.CLAMP
        )
        paint.shader = specular
        paint.setXfermode(android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SCREEN))
        canvas.drawCircle(center, center, radius * 0.88f, paint)
        paint.setXfermode(null)
        paint.shader = null

        // Cover art clipped to inner circle (edge-to-edge inside disc).
        cover?.let { coverBitmap ->
            val coverRadius = radius * 0.855f
            paint.shader = android.graphics.BitmapShader(coverBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            paint.setAntiAlias(true)
            canvas.drawCircle(center, center, coverRadius, paint)
            paint.shader = null

            // Thin bright rim inside the artwork edge.
            paint.color = RIM_INNER
            paint.strokeWidth = 1.5f
            paint.setStyle(Paint.Style.STROKE)
            canvas.drawCircle(center, center, coverRadius, paint)
            paint.setStyle(Paint.Style.FILL)
        } ?: run {
            // No cover: show music note glyph instead.
            paint.color = NO_COVER
            canvas.drawCircle(center, center, radius * 0.5f, paint)
        }

        // Center spindle hole (tiny dark hole).
        paint.color = SPINDLE
        canvas.drawCircle(center, center, radius * 0.022f, paint)
        // Spindle glint (tiny light ring around hole).
        paint.color = SPINDLE_GLINT
        paint.strokeWidth = 1.0f
        paint.setStyle(Paint.Style.STROKE)
        canvas.drawCircle(center, center, radius * 0.035f, paint)
        paint.setStyle(Paint.Style.FILL)

        return output
    }

    private fun averageColor(bitmap: Bitmap): Int {
        val small = Bitmap.createScaledBitmap(bitmap, 16, 16, false)
        val pixels = IntArray(256)
        small.getPixels(pixels, 0, 16, 0, 0, 16, 16)
        var r = 0; var g = 0; var b = 0; var count = 0
        for (pixel in pixels) {
            if (pixel shr 24 < 100) continue
            r += (pixel shr 16) and 0xFF
            g += (pixel shr 8) and 0xFF
            b += pixel and 0xFF
            count++
        }
        if (count == 0) return RIM_INNER
        return (0xFF shl 24).toInt() or (((r / count) and 0xFF) shl 16).toInt() or (((g / count) and 0xFF) shl 8).toInt() or ((b / count) and 0xFF)
    }
}
