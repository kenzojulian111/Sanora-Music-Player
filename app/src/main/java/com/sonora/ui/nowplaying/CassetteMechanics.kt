package com.sonora.ui.nowplaying

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

// Fractions of the shell dimensions, shared by the layout and the tape tangents.
internal const val SPOOL_X = .28f
internal const val SPOOL_Y = .38f
internal const val HUB_FRACTION = .39f

/** Radius relative to a full pack. Tape thickness is proportional to area, not radius. */
internal fun cassettePack(progress: Float, supply: Boolean): Float {
    val p = progress.coerceIn(0f, 1f)
    return if (supply) supplyTapeRadius(p, HUB_FRACTION, 1f) else takeupTapeRadius(p, HUB_FRACTION, 1f)
}

/** Outward normal of the shared tangent from the left pack to its lower guide, in radians. */
internal fun cassetteTangent(dx: Float, dy: Float, pack: Float, guide: Float): Float =
    atan2(dy, dx) + acos(((pack - guide) / hypot(dx, dy).coerceAtLeast(1f)).coerceIn(-1f, 1f))

/** The only moving part of the tape is the two tangents as the packs change size. */
internal fun Modifier.cassetteTape(packRadius: Float, progress: () -> Float) = drawWithCache {
    val w = size.width
    val h = size.height
    val reel = Offset(w * SPOOL_X, h * SPOOL_Y)
    val guide = Offset(w * .077f, h * .835f)
    val radius = minOf(w * .022f, h * .046f)
    val left = Rect(guide, radius)
    val right = Rect(Offset(w - guide.x, guide.y), radius)
    val ribbon = Path()
    val tape = Stroke(3.6.dp.toPx(), cap = StrokeCap.Round)
    val edge = Stroke(1.1.dp.toPx())
    val dx = guide.x - reel.x
    val dy = guide.y - reel.y
    onDrawBehind {
        val p = progress()
        val supply = packRadius * cassettePack(p, true)
        val takeup = packRadius * cassettePack(p, false)
        val a = cassetteTangent(dx, dy, supply, radius)
        val b = cassetteTangent(dx, dy, takeup, radius)
        val degrees = 180f / PI.toFloat()
        ribbon.reset()
        ribbon.moveTo(reel.x + supply * cos(a), reel.y + supply * sin(a))
        ribbon.arcTo(left, a * degrees, 90f - a * degrees, false)
        ribbon.lineTo(right.center.x, right.bottom)
        ribbon.arcTo(right, 90f, 90f - b * degrees, false)
        ribbon.lineTo(w - reel.x - takeup * cos(b), reel.y + takeup * sin(b))
        drawPath(ribbon, Color(0xFF301A11), style = tape)
        drawPath(ribbon, Color(0xFF986043), style = edge)
    }
}

/** Moulded ribs, machined guides and raised acrylic bridge. No playback state in this layer. */
internal fun Modifier.cassetteShell() = drawWithCache {
    val w = size.width
    val h = size.height
    val d = 1.dp.toPx()
    val fine = Stroke(.8f * d)
    val bevel = Stroke(1.4f * d)
    val top = h * .745f
    val guideY = h * .835f
    val guideR = minOf(w * .022f, h * .046f)
    val tapeY = guideY + guideR
    val bridge = Path().apply {
        moveTo(w * .125f, h)
        lineTo(w * .19f, top)
        lineTo(w * .81f, top)
        lineTo(w * .875f, h)
        close()
    }
    val bridgeShading = Brush.verticalGradient(
        0f to Color.White.copy(.49f), .08f to Color.White.copy(.14f),
        .75f to Color.White.copy(.10f), 1f to Color.White.copy(.28f), startY = top, endY = h,
    )
    val lipShadow = Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(.32f)), top - 8f * d, top)
    val grid = Path().apply {
        val step = 4f * d
        var x = w * .5f % step
        while (x < w) { moveTo(x, top); lineTo(x, h); x += step }
        var y = top + step
        while (y < h) { moveTo(0f, y); lineTo(w, y); y += step }
    }
    val ribs = Path().apply {
        for (side in 0..1) {
            val sign = if (side == 0) 1f else -1f
            val origin = if (side == 0) 0f else w
            for (i in 0..3) {
                val x = origin + sign * (w * .022f + i * 5f * d)
                moveTo(x, h * .15f)
                lineTo(x, h * .67f)
                lineTo(x + sign * w * .036f, h * .743f)
                moveTo(x + sign * w * .042f, h * .946f)
                lineTo(x + sign * w * .055f, h * .992f)
            }
        }
    }
    val warm = Brush.verticalGradient(
        listOf(Color(0xFFFFB55E), Color(0xFFF37A2D), Color(0xFFC44C16)),
        guideY - guideR, guideY + guideR,
    )
    val holes = Path().apply {
        val pin = minOf(8f * d, h * .026f)
        for (side in 0..1) {
            val sign = if (side == 0) 1f else -1f
            addOval(Rect(Offset(w * (.5f - sign * .21f), h * .922f), pin))
            addRect(Rect(Offset(w * (.5f - sign * .11f), h * .918f), pin * .91f))
        }
    }
    val screwSize = minOf(7f * d, h * .027f)
    val pad = minOf(18f * d, h * .055f)
    fun DrawScope.screw(x: Float, y: Float) {
        val c = Offset(x, y)
        drawCircle(Color(0xFFBFC1C4), screwSize, c)
        drawCircle(Color.Black.copy(.56f), screwSize, c, style = bevel)
        for (i in 0..1) {
            val delta = Offset(screwSize * .49f, screwSize * (.49f - i * .98f))
            drawLine(Color(0xFF24242B), c - delta, c + delta, 1.5f * d)
        }
    }
    val highlight = Color.White.copy(.26f)
    val recess = Color.Black.copy(.22f)
    val halfTick = Offset(.6f * d, .6f * d)
    val bridgeShadowTop = Offset(w * .19f, top - 8f * d)
    val shadowSize = Size(w * .62f, 8f * d)
    onDrawBehind {
        drawPath(ribs, recess, style = bevel)
        translate(halfTick.x, halfTick.y) { drawPath(ribs, highlight, style = fine) }
        for (side in 0..1) {
            val c = Offset(if (side == 0) w * .077f else w * .923f, guideY)
            drawCircle(recess, guideR * 1.34f, c)
            drawCircle(highlight, guideR * 1.21f, c, style = fine)
            drawCircle(warm, guideR * .91f, c)
            drawCircle(Color(0xFFFFD1A3), guideR * .74f, c, style = fine)
            drawCircle(Color(0xFF242129), guideR * .43f, c)
            drawCircle(Color(0xFFACADB0), guideR * .26f, c)
            drawCircle(Color.White.copy(.8f), guideR * .1f, c - Offset(.065f, .065f) * guideR)
            val x = if (side == 0) pad else w - pad
            screw(x, pad)
            screw(x, h - pad)
        }
        // Pressure pad aligns exactly with the horizontal tape, under the clear bridge.
        drawRoundRect(Color(0xFF29231D), Offset(w * .465f, tapeY - 2f * d), Size(w * .07f, 7f * d), CornerRadius(d))
        drawRect(Color(0xFFA98453), Offset(w * .47f, tapeY + d), Size(w * .06f, 3f * d))
        drawRect(lipShadow, bridgeShadowTop, shadowSize)
        drawPath(bridge, bridgeShading)
        clipPath(bridge) {
            drawPath(grid, Color.Black.copy(.14f), style = fine)
            translate(halfTick.x, halfTick.y) { drawPath(grid, Color.White.copy(.16f), style = fine) }
        }
        drawPath(bridge, Color.White.copy(.52f), style = bevel)
        drawPath(holes, Color(0xFF15171E))
        drawPath(holes, Color.White.copy(.62f), style = bevel)
        screw(w * .5f, top + 1.65f * screwSize)
    }
}
