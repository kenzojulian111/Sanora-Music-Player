package com.sonora.ui.nowplaying

import android.graphics.Bitmap
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

import com.sonora.ui.HiResMark
import com.sonora.ui.theme.LocalReducedEffects
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Pure, testable area-preserving tape-pack radius math. */
internal fun supplyTapeRadius(p: Float, rMin: Float, rMax: Float): Float =
    sqrt(rMax * rMax - p * (rMax * rMax - rMin * rMin)).coerceIn(rMin, rMax)

internal fun takeupTapeRadius(p: Float, rMin: Float, rMax: Float): Float =
    sqrt(rMin * rMin + p * (rMax * rMax - rMin * rMin)).coerceIn(rMin, rMax)

internal fun tapeProgress(positionMs: Long, durationMs: Long): Float =
    if (durationMs > 0) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

/**
 * True 3-spoke brushed-aluminum NAB reel flange rendered once per size to an offscreen
 * ImageBitmap using PathFillType.EvenOdd so the wound brown oxide tape pack underneath
 * shows cleanly through the 3 curved annular-sector cutout windows.
 * Uses a seamless cyclic sweep gradient (stop 0f == stop 1f) to prevent any Pac-Man seam.
 */
private fun renderReelFlange(diameterPx: Int, density: Float): ImageBitmap {
    val sizePx = diameterPx.coerceIn(1, 1024)
    val bitmap = ImageBitmap(sizePx, sizePx)
    val scope = CanvasDrawScope()
    val canvas = Canvas(bitmap)
    scope.draw(Density(density), LayoutDirection.Ltr, canvas, Size(sizePx.toFloat(), sizePx.toFloat())) {
        val c = center
        val outerR = size.minDimension * 0.5f - 2f * density
        val innerWinR = outerR * 0.42f
        val outerWinR = outerR * 0.91f
        val outerRect = Rect(c.x - outerWinR, c.y - outerWinR, c.x + outerWinR, c.y + outerWinR)
        val innerRect = Rect(c.x - innerWinR, c.y - innerWinR, c.x + innerWinR, c.y + innerWinR)

        val flangePath = Path().apply {
            fillType = PathFillType.EvenOdd
            addOval(Rect(c.x - outerR, c.y - outerR, c.x + outerR, c.y + outerR))
            // 3 wide curved annular-sector windows: 68 deg sweep every 120 deg, leaving 52 deg spokes.
            for (i in 0 until 3) {
                val startDeg = i * 120f - 90f + 26f
                val sweepDeg = 68f
                val startRad = (startDeg * PI / 180.0).toFloat()
                moveTo(c.x + cos(startRad) * outerWinR, c.y + sin(startRad) * outerWinR)
                arcTo(outerRect, startDeg, sweepDeg, forceMoveTo = false)
                val endRad = ((startDeg + sweepDeg) * PI / 180.0).toFloat()
                lineTo(c.x + cos(endRad) * innerWinR, c.y + sin(endRad) * innerWinR)
                arcTo(innerRect, startDeg + sweepDeg, -sweepDeg, forceMoveTo = false)
                close()
            }
        }

        // Seamless cyclic brushed aluminum sweep (start == end color: zero seam).
        val brushedMetal = Brush.sweepGradient(
            0.00f to Color(0xFF8C9096),
            0.22f to Color(0xFFE6E9ED),
            0.50f to Color(0xFF7B7F86),
            0.78f to Color(0xFFD9DCE0),
            1.00f to Color(0xFF8C9096),
            center = c
        )
        drawPath(flangePath, brushedMetal)
        // Outer dark recess & crisp machined top-edge highlight.
        drawCircle(Color.Black.copy(alpha = 0.55f), outerR, c, style = Stroke(1.5f * density))
        drawCircle(Color.White.copy(alpha = 0.28f), outerR - 1f * density, c, style = Stroke(0.9f * density))
        drawCircle(Color.Black.copy(alpha = 0.35f), innerWinR, c, style = Stroke(1f * density))
    }
    bitmap.prepareToDraw()
    return bitmap
}

/**
 * Full-screen Portrait Open Reel-to-Reel tape deck (inside unified Cassette mode).
 * Drawn completely edge-to-edge on a matte charcoal chassis with zero live blur.
 */
@Composable
internal fun ReelDeck(
    cover: Bitmap?,
    playing: Boolean,
    positionMsProvider: () -> Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Color.Transparent,
    hiRes: Boolean = false,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val reduced = LocalReducedEffects.current
    val currentPosition = rememberUpdatedState(positionMsProvider)
    val currentOnSeek = rememberUpdatedState(onSeek)

    var takeupAngle by rememberSaveable { mutableFloatStateOf(0f) }
    var supplyAngle by rememberSaveable { mutableFloatStateOf(0f) }
    var rollerAngle by rememberSaveable { mutableFloatStateOf(0f) }

    val visible = rememberPlaybackVisible()
    val speed = animateFloatAsState(
        targetValue = if (playing) 1f else 0f,
        animationSpec = tween(if (playing || reduced) 0 else 820, easing = LinearOutSlowInEasing),
        label = "reel coast",
    )
    val spinning by remember { derivedStateOf { speed.value > 0f } }
    LaunchedEffect(visible, spinning, durationMs) {
        if (visible && spinning) {
            var last = withFrameNanos { it }
            while (true) withFrameNanos { now ->
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                last = now
                val motion = speed.value * dt
                val p = tapeProgress(currentPosition.value(), durationMs)
                takeupAngle = (takeupAngle + (34f - 12f * p) * motion) % 360f
                supplyAngle = (supplyAngle + (22f + 12f * p) * motion) % 360f
                rollerAngle = (rollerAngle + 58f * motion) % 360f
            }
        }
    }

    BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) {
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val d = density.density

        // Scaled slightly up & tighter so bottom-left reel clears the title/spec zone cleanly.
        val outerR = 0.39f * wPx
        val reelDPx = outerR * 2f
        val rMin = 0.39f * outerR
        val rMax = 0.90f * outerR

        val takeupCenter = Offset(0.79f * wPx, 0.165f * hPx)
        val supplyCenter = Offset(0.14f * wPx, 0.435f * hPx)

        val progress = remember(durationMs) {
            derivedStateOf { tapeProgress(currentPosition.value(), durationMs) }
        }

        // Reuse the bounded player artwork. DrawScope scales it directly into the hub.
        val hubCover = remember(cover) { cover?.asImageBitmap() }

        val flangePx = reelDPx.roundToInt().coerceIn(1, 1024)
        val flangeBitmap by produceState<ImageBitmap?>(null, flangePx, d) {
            value = withContext(Dispatchers.Default) { renderReelFlange(flangePx, d) }
        }

        var scrubFraction by remember { mutableFloatStateOf(-1f) }
        var draggingReel by remember { mutableStateOf(false) }
        LaunchedEffect(draggingReel) {
            if (!draggingReel && scrubFraction >= 0f) {
                kotlinx.coroutines.delay(1500L)
                scrubFraction = -1f
            }
        }

        // Use the same hardware anchors for the drawing and the badge's clearance.
        val roller1 = Offset(0.36f * wPx, 0.105f * hPx)
        val r1 = 0.032f * wPx
        val roller2 = Offset(0.245f * wPx, 0.245f * hPx)
        val r2 = 0.026f * wPx
        val roller3 = Offset(0.055f * wPx, 0.295f * hPx)
        val r3 = 0.030f * wPx
        val ledPos = Offset(0.22f * wPx, 0.14f * hPx)
        val segDx = (roller2.x + r2 * 0.75f) - roller1.x
        val segDy = (roller2.y - r2 * 0.3f) - (roller1.y - r1)
        val segAngleDeg = (atan2(segDy, segDx) * 180.0 / PI).toFloat()
        val headCenter = Offset(
            (roller1.x + roller2.x + r2 * 0.75f) * 0.5f - 12f * d,
            (roller1.y - r1 + roller2.y - r2 * 0.3f) * 0.5f - 4f * d
        )

        Box(Modifier.fillMaxSize().drawWithCache {
            val chassis = Brush.verticalGradient(
                0.0f to Color(0xFF18181C), 0.5f to Color(0xFF111114), 1.0f to Color(0xFF0B0B0E),
            )
            val reelSizeInt = IntSize(reelDPx.roundToInt().coerceAtLeast(1), reelDPx.roundToInt().coerceAtLeast(1))
            val ribbonPath = Path()
            val ribbon = Stroke(2.5f * d, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val glint = Stroke(0.7f * d, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val rollerEdge = Stroke(0.8f * d)
            val tapeRing = Stroke(0.6f * d)
            val capHighlight = Stroke(1f * d)
            val capEdge = Stroke(1.2f * d)
            val bezelRing = Stroke(3f * d)
            val hw = 26f * d
            val hh = 15f * d
            val headMetal = Brush.linearGradient(
                listOf(Color(0xFFB9C2CC), Color(0xFF7D8590), Color(0xFFD6DCE2)),
                start = Offset(headCenter.x - hw / 2f, headCenter.y - hh / 2f),
                end = Offset(headCenter.x + hw / 2f, headCenter.y + hh / 2f)
            )
            fun rollerMetal(pos: Offset, radius: Float) = Brush.radialGradient(
                listOf(Color(0xFFE5E8EC), Color(0xFF8C929C), Color(0xFF42474F)),
                center = pos, radius = radius.coerceAtLeast(1f),
            )
            val metal1 = rollerMetal(roller1, r1)
            val metal2 = rollerMetal(roller2, r2)
            val metal3 = rollerMetal(roller3, r3)
            fun tapeBrush(pos: Offset) = Brush.radialGradient(
                0.0f to Color(0xFF2B1C11),
                0.55f to Color(0xFF4E341E),
                1.0f to Color(0xFF24170D),
                center = pos, radius = rMax.coerceAtLeast(1f),
            )
            val supplyBrush = tapeBrush(supplyCenter)
            val takeupBrush = tapeBrush(takeupCenter)
            val hubR = 0.30f * outerR
            val capSweep = Brush.sweepGradient(
                0.00f to Color(0xFF8C9096),
                0.25f to Color(0xFFE8ECEF),
                0.50f to Color(0xFF6F747C),
                0.75f to Color(0xFFD5D9DE),
                1.00f to Color(0xFF8C9096),
                center = supplyCenter
            )
            val artR = 0.29f * outerR
            val bezelOuterR = 0.41f * outerR
            val bezelMetal = Brush.sweepGradient(
                0.00f to Color(0xFF9A9FA6),
                0.25f to Color(0xFFE6E9ED),
                0.50f to Color(0xFF6C7179),
                0.75f to Color(0xFFD6DADF),
                1.00f to Color(0xFF9A9FA6),
                center = takeupCenter
            )
            val circleClip = Path().apply {
                addOval(Rect(takeupCenter.x - artR, takeupCenter.y - artR, takeupCenter.x + artR, takeupCenter.y + artR))
            }
            val artSizePx = (artR * 2f).roundToInt().coerceAtLeast(1)

            onDrawBehind {
                drawRect(chassis)
                val p = progress.value
                val supplyR = supplyTapeRadius(p, rMin, rMax)
                val takeupR = takeupTapeRadius(p, rMin, rMax)
                val takeupTop = Offset(takeupCenter.x, takeupCenter.y - takeupR)
                val supplyExit = Offset(supplyCenter.x - supplyR * 0.72f, supplyCenter.y - supplyR * 0.69f)

                ribbonPath.apply {
                    reset()
                    moveTo(takeupTop.x, takeupTop.y)
                    lineTo(roller1.x, roller1.y - r1)
                    lineTo(roller2.x + r2 * 0.75f, roller2.y - r2 * 0.3f)
                    lineTo(roller3.x, roller3.y - r3)
                    lineTo(supplyExit.x, supplyExit.y)
                }
                drawPath(ribbonPath, Color(0xFF9A6838), style = ribbon)
                drawPath(ribbonPath, Color(0xFFCFA06A).copy(alpha = 0.55f), style = glint)

                // Green status LED positioned separately to the left/above the head block.
                val ledGlow = if (playing) 1f else 0.22f
                drawRoundRect(
                    Color(0xFF0A0A0D),
                    topLeft = Offset(ledPos.x - 5.5f * d, ledPos.y - 5.5f * d),
                    size = Size(11f * d, 11f * d),
                    cornerRadius = CornerRadius(2.5f * d, 2.5f * d)
                )
                drawCircle(Color(0xFF00E676).copy(alpha = 0.38f * ledGlow), 10f * d, ledPos)
                drawCircle(if (playing) Color(0xFF39FF88) else Color(0xFF28593A), 3.2f * d, ledPos)

                // Angled tape-head block pressing directly against the roller1->roller2 tape segment.
                rotate(segAngleDeg, pivot = headCenter) {
                    drawRoundRect(
                        headMetal,
                        topLeft = Offset(headCenter.x - hw / 2f, headCenter.y - hh / 2f),
                        size = Size(hw, hh),
                        cornerRadius = CornerRadius(2.5f * d, 2.5f * d)
                    )
                    // Copper/brass contact face pressed against ribbon side.
                    drawRect(
                        Color(0xFFB87B43),
                        topLeft = Offset(headCenter.x - hw * 0.38f, headCenter.y + hh * 0.32f),
                        size = Size(hw * 0.76f, hh * 0.20f)
                    )
                    // Dark head slit + mounting rivets.
                    drawRect(
                        Color(0xFF1A1A1E),
                        topLeft = Offset(headCenter.x - 1f * d, headCenter.y - hh * 0.3f),
                        size = Size(2f * d, hh * 0.6f)
                    )
                    drawCircle(Color(0xFF202226), 1.8f * d, Offset(headCenter.x - hw * 0.34f, headCenter.y))
                    drawCircle(Color(0xFF202226), 1.8f * d, Offset(headCenter.x + hw * 0.34f, headCenter.y))
                }

                // Machined silver guide rollers.
                fun drawRoller(pos: Offset, rad: Float, metal: Brush) {
                    rotate(rollerAngle, pivot = pos) {
                        drawCircle(metal, rad, pos)
                        drawCircle(Color.White.copy(alpha = 0.28f), rad * 0.92f, pos, style = rollerEdge)
                        drawCircle(Color(0xFF1C1E22), rad * 0.28f, pos)
                        drawLine(Color(0xFF707680), Offset(pos.x - rad * 0.18f, pos.y), Offset(pos.x + rad * 0.18f, pos.y), strokeWidth = 1f * d)
                    }
                }
                drawRoller(roller1, r1, metal1)
                drawRoller(roller2, r2, metal2)
                drawRoller(roller3, r3, metal3)

                // Scale the cached shader with the pack to preserve its edge shading.
                fun drawTapePack(center: Offset, radius: Float, oxide: Brush) {
                    drawCircle(Color.Black.copy(alpha = 0.48f), outerR * 1.05f, Offset(center.x, center.y + 8f * d))
                    scale(radius / rMax.coerceAtLeast(1f), pivot = center) {
                        drawCircle(oxide, rMax.coerceAtLeast(1f), center)
                    }
                    val rings = 20
                    for (i in 1..rings) {
                        val rr = rMin + (radius - rMin) * (i.toFloat() / rings)
                        if (rr > rMin + 1f) {
                            drawCircle(Color(0xFF6A482B).copy(alpha = 0.30f), rr, center, style = tapeRing)
                        }
                    }
                }

                // Bottom-Left Supply Reel: tape pack -> 3-spoke EvenOdd flange -> seamless conical cap.
                drawTapePack(supplyCenter, supplyR, supplyBrush)
                rotate(supplyAngle, pivot = supplyCenter) {
                    flangeBitmap?.let { bm ->
                        drawImage(
                            bm,
                            dstOffset = IntOffset((supplyCenter.x - outerR).roundToInt(), (supplyCenter.y - outerR).roundToInt()),
                            dstSize = reelSizeInt
                        )
                    }
                    drawCircle(capSweep, hubR, supplyCenter)
                    drawCircle(Color.White.copy(alpha = 0.25f), hubR * 0.96f, supplyCenter, style = capHighlight)
                    drawCircle(Color.Black.copy(alpha = 0.35f), hubR * 1.02f, supplyCenter, style = capEdge)
                    drawCircle(Color(0xFF141518), 0.045f * outerR, supplyCenter)
                }

                // Top-Right Take-up Reel: tape pack -> 3-spoke EvenOdd flange -> circular-clipped hub art + bezel.
                drawTapePack(takeupCenter, takeupR, takeupBrush)
                rotate(takeupAngle, pivot = takeupCenter) {
                    flangeBitmap?.let { bm ->
                        drawImage(
                            bm,
                            dstOffset = IntOffset((takeupCenter.x - outerR).roundToInt(), (takeupCenter.y - outerR).roundToInt()),
                            dstSize = reelSizeInt
                        )
                    }
                    drawCircle(bezelMetal, bezelOuterR, takeupCenter)
                    drawCircle(Color(0xFF8A6542).copy(alpha = 0.45f), 0.34f * outerR, takeupCenter, style = bezelRing)
                    hubCover?.let { bm ->
                        clipPath(circleClip) {
                            drawImage(
                                bm,
                                dstOffset = IntOffset((takeupCenter.x - artR).roundToInt(), (takeupCenter.y - artR).roundToInt()),
                                dstSize = IntSize(artSizePx, artSizePx)
                            )
                        }
                    } ?: drawCircle(Color(0xFF202226), artR, takeupCenter)
                    drawCircle(Color.Black.copy(alpha = 0.45f), artR, takeupCenter, style = capEdge)
                    drawCircle(Color(0xFF141518), 0.045f * outerR, takeupCenter)
                }

                if (tint.alpha > 0f) {
                    drawCircle(tint.copy(alpha = tint.alpha * 0.08f), outerR, takeupCenter)
                    drawCircle(tint.copy(alpha = tint.alpha * 0.08f), outerR, supplyCenter)
                }
            }
        })

        if (hiRes) {
            // 21 dp close glyph, centred 52 dp below the status bar.
            val closeBottom = WindowInsets.statusBars.getTop(density) + 67f * d
            HiResMark(Modifier.layout { measurable, constraints ->
                val mark = measurable.measure(constraints)
                val bottom = minOf(roller2.y - r2, supplyCenter.y - outerR) - 3f * d
                val belowLed = ledPos.y + 11f * d
                // Squarer windows can bring the lower rim up to the LED. In that case
                // move the badge left of the glow and lift it only enough to clear the rim.
                val y = minOf(maxOf(belowLed, closeBottom), bottom - mark.height * .74f)
                // The rotated 26 x 15 dp head fits a 15.1 dp radius; allow another 3 dp.
                val right = minOf(headCenter.x - 18f * d, if (y < belowLed) ledPos.x - 13f * d else roller2.x)
                val left = if (y < closeBottom) 54f * d else 4f * d
                val factor = minOf(.74f, (right - left) / mark.width)
                layout(mark.width, mark.height) {
                    if (factor > 0f && y >= 0f) {
                        val width = mark.width * factor
                        val x = (ledPos.x - .04f * wPx - width / 2).coerceAtMost(right - width).coerceAtLeast(left)
                        mark.placeWithLayer(x.roundToInt(), y.roundToInt()) {
                            transformOrigin = TransformOrigin(0f, 0f)
                            scaleX = factor
                            scaleY = factor
                        }
                    }
                }
            })
        }

        // Horizontal drag-to-scrub on either reel.
        Box(
            Modifier.fillMaxSize().pointerInput(durationMs, wPx) {
                detectDragGestures(
                    onDragStart = { startOffset ->
                        val hitTakeup = (startOffset.x - takeupCenter.x).absoluteValue < outerR * 1.1f &&
                            (startOffset.y - takeupCenter.y).absoluteValue < outerR * 1.1f
                        val hitSupply = (startOffset.x - supplyCenter.x).absoluteValue < outerR * 1.1f &&
                            (startOffset.y - supplyCenter.y).absoluteValue < outerR * 1.1f
                        if (hitTakeup || hitSupply) {
                            draggingReel = true
                            scrubFraction = tapeProgress(currentPosition.value(), durationMs)
                            if (!reduced) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    },
                    onDrag = { _, dragAmount ->
                        if (!draggingReel || durationMs <= 0L) return@detectDragGestures
                        val delta = dragAmount.x / wPx.coerceAtLeast(1f) * 0.45f
                        val newFrac = (scrubFraction + delta).coerceIn(0f, 1f)
                        scrubFraction = newFrac
                        currentOnSeek.value((newFrac * durationMs).toLong())
                    },
                    onDragCancel = { draggingReel = false },
                    onDragEnd = { draggingReel = false }
                )
            }
        )

        // Ephemeral translucent scrub time pill.
        if (scrubFraction >= 0f) {
            val elapsedMs = (scrubFraction * durationMs).toLong()
            val remainMs = (durationMs - elapsedMs).coerceAtLeast(0L)
            Box(
                Modifier.align(Alignment.TopCenter)
                    .padding(top = 56.dp)
                    .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "${fmtTapeTime(elapsedMs)} / -${fmtTapeTime(remainMs)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White
                )
            }
        }
    }
}

private fun fmtTapeTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%02d:%02d".format(min, sec)
}

@Composable
internal fun ReelDeckDisposalEffect(active: Boolean, onDispose: () -> Unit) {
    DisposableEffect(active) {
        onDispose { onDispose() }
    }
}
