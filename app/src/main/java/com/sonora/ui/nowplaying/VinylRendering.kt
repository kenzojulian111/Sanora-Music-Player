package com.sonora.ui.nowplaying

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.unit.dp
import kotlin.math.*

private fun polar(center: Offset, radius: Float, radians: Float): Offset =
    center + Offset(cos(radians) * radius, sin(radians) * radius)

private class GrooveOverlayCache(
    val sheen: Brush,
    val bands: Brush,
    val fine: Brush,
    val rimSheen: Brush,
)

private fun buildGrooveOverlayCache(center: Offset, radius: Float, finePeriodPx: Float, bandWidthPx: Float): GrooveOverlayCache {
    val sheen = Brush.sweepGradient(
        0.00f to Color.Transparent,
        0.10f to Color.Black.copy(alpha = 0.24f),
        0.22f to Color.Transparent,
        0.34f to Color.White.copy(alpha = 0.20f),
        0.44f to Color.Transparent,
        0.64f to Color.Black.copy(alpha = 0.18f),
        0.82f to Color.White.copy(alpha = 0.16f),
        0.92f to Color.Transparent,
        1.00f to Color.Transparent,
        center = center,
    )
    val rimSheen = Brush.sweepGradient(
        0.00f to Color.White.copy(alpha = 0.04f),
        0.32f to Color.White.copy(alpha = 0.28f),
        0.50f to Color.White.copy(alpha = 0.04f),
        0.82f to Color.White.copy(alpha = 0.22f),
        1.00f to Color.White.copy(alpha = 0.04f),
        center = center,
    )
    val from = 0.56f
    val to = 0.968f
    val count = ((to - from) * radius / bandWidthPx.coerceAtLeast(1f)).toInt().coerceIn(10, 96)
    val stops = ArrayList<Pair<Float, Color>>(count + 3)
    stops += 0f to Color.Transparent
    for (i in 0..count) {
        val slow = 0.5f + 0.5f * sin(i * 0.29f + 1.5f * sin(i * 0.07f))
        val dark = (0.04f + 0.16f * slow).coerceAtMost(0.28f)
        stops += (from + (to - from) * i / count) to Color.Black.copy(alpha = dark)
    }
    stops += 1f to Color.Transparent
    val bands = Brush.radialGradient(*stops.toTypedArray(), center = center, radius = radius)
    val fine = Brush.radialGradient(
        0f to Color.Transparent,
        0.52f to Color.Black.copy(alpha = 0.16f),
        1f to Color.Transparent,
        center = center,
        radius = finePeriodPx.coerceAtLeast(1.8f),
        tileMode = TileMode.Repeated,
    )
    return GrooveOverlayCache(sheen, bands, fine, rimSheen)
}

private fun DrawScope.drawGrooveOverlay(
    c: Offset,
    r: Float,
    pictureCover: Boolean,
    cache: GrooveOverlayCache,
    gapStrokePx: Float = 1.dp.toPx(),
    sheenStrokePx: Float = 1.3.dp.toPx(),
) {
    val grooveAlpha = if (pictureCover) 0.58f else 1f
    val band = Stroke(r * 0.415f)
    drawCircle(cache.sheen, r * 0.755f, c, alpha = grooveAlpha, style = band)
    drawCircle(cache.bands, r * 0.755f, c, alpha = grooveAlpha, style = band)
    drawCircle(cache.fine, r * 0.755f, c, alpha = grooveAlpha, style = band)
    val gapStroke = Stroke(gapStrokePx)
    val sheenStroke = Stroke(sheenStrokePx)
    for (i in 0..5) {
        val gap = 0.585f + i * 0.064f
        drawCircle(Color.Black.copy(alpha = 0.30f * grooveAlpha), r * gap, c, style = gapStroke)
        drawCircle(cache.sheen, r * (gap + 0.004f), c, alpha = grooveAlpha, style = sheenStroke)
    }
    drawCircle(Color.Black.copy(alpha = 0.42f * grooveAlpha), r * 0.534f, c, style = Stroke(r * 0.042f))
    drawCircle(Color.Black.copy(alpha = 0.72f), r * 0.992f, c, style = Stroke(r * 0.015f))
    drawCircle(cache.rimSheen, r * 0.985f, c, style = Stroke(r * 0.014f))
}

/** Record metal, cartridge and contact shadow once. The outer layer alone tracks playback. */
internal fun Modifier.tonearmDrawing(geometry: TonearmGeometry, origin: TransformOrigin) = drawWithCache {
    val pivot = Offset(origin.pivotFractionX * size.width, origin.pivotFractionY * size.height)
    val unit = geometry.unit * density
    val length = geometry.length * density
    val arm = obtainGraphicsLayer().apply {
        record {
            val shadow = pivot + Offset(.012f, .016f) * unit
            rotate(90f, shadow) { drawArm(shadow, length, unit, Color.Black.copy(.33f)) }
            rotate(90f, pivot) { drawArm(pivot, length, unit, null) }
        }
    }
    onDrawBehind { drawLayer(arm) }
}

private fun DrawScope.drawArm(pivot: Offset, length: Float, unit: Float, shadow: Color?) {
    val tip = pivot + Offset(length, 0f)
    val bend = 13f
    val radians = bend * (PI / 180).toFloat()
    val headLength = unit * 0.096f
    val socket = polar(tip, -unit * 0.128f, radians)
    val tangent = polar(socket, -unit * 0.047f, radians)
    val shaftWidth = unit * 0.020f
    val shaftAt = pivot.y - unit * 0.045f

    val stubEnd = pivot.x - unit * 0.125f
    val stubBrush = if (shadow != null) {
        Brush.linearGradient(listOf(shadow, shadow))
    } else {
        Brush.verticalGradient(
            0f to Color(0xFF9EA6B2),
            0.28f to Color(0xFFF2F6FA),
            0.55f to Color(0xFFC2CAD4),
            1f to Color(0xFF6B737E),
            startY = shaftAt - shaftWidth * 0.45f,
            endY = shaftAt + shaftWidth * 0.45f,
        )
    }
    drawLine(
        stubBrush,
        Offset(stubEnd, shaftAt),
        Offset(pivot.x, shaftAt),
        shaftWidth * 0.85f,
        StrokeCap.Round,
    )

    val cwWidth = unit * 0.068f
    val cwHeight = unit * 0.052f
    val cwPos = Offset(pivot.x - unit * 0.118f, shaftAt - cwHeight * 0.5f)
    val cwCorner = CornerRadius(unit * 0.012f)
    drawRoundRect(
        shadow?.let { Brush.linearGradient(listOf(it, it)) } ?: Brush.verticalGradient(
            0f to Color(0xFFB8C0CA),
            0.22f to Color(0xFFF3F6FA),
            0.52f to Color(0xFFB4BCC7),
            0.84f to Color(0xFF6E7682),
            1f to Color(0xFF8C94A0),
            startY = cwPos.y,
            endY = cwPos.y + cwHeight,
        ),
        cwPos,
        Size(cwWidth, cwHeight),
        cwCorner,
    )
    if (shadow == null) {
        val dialX = cwPos.x + cwWidth * 0.72f
        drawRect(
            Brush.verticalGradient(
                listOf(Color(0xFF2D3139), Color(0xFF14171D), Color(0xFF22262E)),
                startY = cwPos.y,
                endY = cwPos.y + cwHeight,
            ),
            Offset(dialX, cwPos.y + cwHeight * 0.02f),
            Size(cwWidth * 0.18f, cwHeight * 0.96f),
        )
        drawLine(
            Color.White.copy(alpha = 0.72f),
            Offset(dialX + cwWidth * 0.09f, cwPos.y + cwHeight * 0.24f),
            Offset(dialX + cwWidth * 0.09f, cwPos.y + cwHeight * 0.46f),
            unit * 0.0020f,
            StrokeCap.Round,
        )
    }

    val tube = Path().apply {
        moveTo(pivot.x, shaftAt)
        lineTo(tangent.x - unit * 0.02f, shaftAt)
        quadraticTo(tangent.x, shaftAt, socket.x, socket.y)
    }
    val tubeStroke = Stroke(shaftWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
    if (shadow != null) {
        drawPath(tube, shadow, style = tubeStroke)
    } else {
        val tubeTop = minOf(shaftAt, socket.y) - shaftWidth * 0.55f
        val tubeBottom = maxOf(shaftAt, socket.y) + shaftWidth * 0.55f
        val silverTubeBrush = Brush.verticalGradient(
            0f to Color(0xFF9AA2AE),
            0.26f to Color(0xFFF6F9FC),
            0.52f to Color(0xFFC9D1DC),
            0.84f to Color(0xFF7B8390),
            1f to Color(0xFF9AA2AE),
            startY = shaftAt - shaftWidth * 0.5f,
            endY = shaftAt + shaftWidth * 0.5f,
            tileMode = TileMode.Clamp,
        )
        drawPath(tube, silverTubeBrush, style = tubeStroke)
        if (tubeBottom > tubeTop) {
            drawPath(
                tube,
                Color.White.copy(alpha = 0.34f),
                style = Stroke(shaftWidth * 0.22f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }

    val bearing = Size(unit * 0.104f, unit * 0.084f)
    val bearingAt = pivot - Offset(bearing.width * 0.5f, bearing.height * 0.64f)
    drawRoundRect(
        shadow?.let { Brush.linearGradient(listOf(it, it)) } ?: Brush.verticalGradient(
            0f to Color(0xFFCCD4DE),
            0.26f to Color(0xFFF0F4F9),
            0.60f to Color(0xFFA2AAB6),
            1f to Color(0xFF636B77),
            startY = bearingAt.y,
            endY = bearingAt.y + bearing.height,
        ),
        bearingAt,
        bearing,
        CornerRadius(unit * 0.020f),
    )
    if (shadow == null) {
        drawCircle(Color(0xFF565E6A), unit * 0.012f, pivot - Offset(unit * 0.017f, unit * 0.009f))
        drawCircle(Color(0xFF1F232B), unit * 0.0065f, pivot - Offset(unit * 0.017f, unit * 0.009f))
        drawCircle(Color(0xFF6E7682), unit * 0.0085f, pivot + Offset(unit * 0.022f, -unit * 0.009f))
        drawCircle(Color(0xFFE4EBF3), unit * 0.0038f, pivot + Offset(unit * 0.021f, -unit * 0.010f))
    }

    rotate(bend, tip) {
        val collarAt = tip - Offset(unit * 0.138f, unit * 0.015f)
        val collarSize = Size(unit * 0.040f, unit * 0.030f)
        drawRoundRect(
            shadow?.let { Brush.linearGradient(listOf(it, it)) } ?: Brush.verticalGradient(
                0f to Color(0xFFAEB6C2),
                0.28f to Color(0xFFF0F4F9),
                0.62f to Color(0xFF9EA6B2),
                1f to Color(0xFF666E7A),
                startY = collarAt.y,
                endY = collarAt.y + collarSize.height,
            ),
            collarAt, collarSize, CornerRadius(unit * 0.005f),
        )
        if (shadow == null) {
            for (k in 0..2) {
                val rx = collarAt.x + unit * (0.009f + k * 0.009f)
                drawRect(
                    Color.Black.copy(alpha = 0.14f),
                    Offset(rx, collarAt.y + unit * 0.002f),
                    Size(unit * 0.0025f, collarSize.height - unit * 0.004f),
                )
            }
        }

        val left = tip - Offset(unit * 0.109f, unit * 0.024f)
        val height = unit * 0.048f
        val nose = left + Offset(headLength, height * 0.14f)

        val liftPath = Path().apply {
            moveTo(left.x + headLength * 0.56f, left.y + height * 0.85f)
            quadraticTo(
                left.x + headLength * 0.78f,
                left.y + height * 1.48f,
                left.x + headLength * 1.12f,
                left.y + height * 1.38f,
            )
        }
        val liftStroke = Stroke(unit * 0.0068f, cap = StrokeCap.Round)
        if (shadow != null) {
            drawPath(liftPath, shadow, style = liftStroke)
        } else {
            drawPath(
                liftPath,
                Brush.linearGradient(
                    listOf(Color(0xFF9EA6B2), Color(0xFFECF1F7), Color(0xFFB5BDC8)),
                    start = Offset(left.x + headLength * 0.56f, left.y + height * 0.85f),
                    end = Offset(left.x + headLength * 1.12f, left.y + height * 1.38f),
                ),
                style = liftStroke,
            )
        }

        val shell = Path().apply {
            moveTo(left.x + unit * 0.01f, left.y)
            lineTo(nose.x - unit * 0.012f, left.y)
            quadraticTo(nose.x, left.y, nose.x, nose.y)
            lineTo(nose.x, left.y + height * 0.78f)
            quadraticTo(nose.x, left.y + height, nose.x - unit * 0.014f, left.y + height)
            lineTo(left.x + unit * 0.01f, left.y + height * 0.83f)
            quadraticTo(left.x, left.y + height * 0.8f, left.x, left.y + height * 0.65f)
            lineTo(left.x, left.y + height * 0.24f)
            quadraticTo(left.x, left.y, left.x + unit * 0.01f, left.y)
            close()
        }
        drawLine(
            shadow ?: Color(0xFFD5DCE5), tip - Offset(unit * 0.024f, -unit * 0.005f), tip,
            unit * 0.0046f, StrokeCap.Round,
        )
        if (shadow == null) {
            drawCircle(Color(0xFFF8FAFC), unit * 0.0036f, tip)
        }
        drawRoundRect(
            shadow ?: Color(0xFF0E1014), tip - Offset(unit * 0.075f, unit * 0.014f),
            Size(unit * 0.064f, unit * 0.033f), CornerRadius(unit * 0.005f),
        )
        if (shadow != null) {
            drawPath(shell, shadow)
        } else {
            drawPath(
                shell,
                Brush.verticalGradient(
                    0f to Color(0xFF2D3139),
                    0.26f to Color(0xFF1C1F25),
                    0.72f to Color(0xFF111317),
                    1f to Color(0xFF0A0B0E),
                    startY = left.y,
                    endY = left.y + height,
                ),
            )
            for (row in listOf(0.32f, 0.64f)) {
                val fastener = left + Offset(headLength * 0.44f, height * row)
                drawCircle(Color(0xFF9EA6B2), unit * 0.0038f, fastener)
                drawCircle(Color(0xFF23272F), unit * 0.0018f, fastener)
            }
        }
    }
}

internal fun DrawScope.drawGrooves() {
    val r = size.minDimension / 2
    val cache = buildGrooveOverlayCache(center, r, 1.2.dp.toPx(), 2.2.dp.toPx())
    drawGrooveOverlay(center, r, false, cache)
}
