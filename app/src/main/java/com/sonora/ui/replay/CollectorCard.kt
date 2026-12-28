package com.sonora.ui.replay

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal object CollectorMotion {
    const val aspect = 840f / 1160f
    const val roll = -4f
    const val pitch = 9f
    const val yaw = 10f
    const val flip = 48f
    const val maxProgress = 1.04f
    const val camera = 16f
    const val rise = 16f
    fun scale(progress: Float) = .72f + .28f * progress
}

/** Dimensions in dp, inside the safe pager area after measuring the heading. */
internal data class CollectorLayout(val width: Float, val stageHeight: Float, val slideLimit: Float, val rise: Float)

internal fun fitCollector(width: Float, height: Float, preferred: Float): CollectorLayout = with(CollectorMotion) {
    // Leave clearance for shadow/gesture and pixel rounding. Scale down in tiny windows.
    val margin = minOf(34f, width / 5.5f, height / 5.5f)
    val halfWidth = width / 2 - margin
    val halfHeight = height / 2 - margin
    val offset = minOf(rise, halfHeight / 2)
    val rz = Math.toRadians(roll.toDouble())
    // Exact corner projection (same math as the graphicsLayer): for a given
    // fitted width, the worst-case projected extents over the whole flip
    // spring and drag range. Depth depends on the fitted size, so iterate.
    fun extents(fitted: Float): Pair<Float, Float> {
        var maxDx = 0f
        var needHalf = 0f
        for (step in 0..104) {
            val f = step / 100f
            for (xi in -1..1) for (yi in -1..1) {
                val rx = Math.toRadians((-yi * pitch).toDouble())
                val ry = Math.toRadians((xi * yaw - flip * (1f - f)).toDouble())
                for (left in listOf(-1, 1)) for (top in listOf(-1, 1)) {
                    val u = left * fitted / 2 * scale(f)
                    val v = top * fitted / aspect / 2 * scale(f)
                    val a = u * cos(rz) - v * sin(rz)
                    val b = u * sin(rz) + v * cos(rz)
                    val dx = (a * cos(ry)).toFloat()
                    val dy = (b * cos(rx) + a * sin(ry) * sin(rx)).toFloat()
                    val depth = (b * sin(rx) - a * sin(ry) * cos(rx)).toFloat()
                    val perspective = 1f / (1f - abs(depth) / (72f * camera))
                    maxDx = maxOf(maxDx, abs(dx) * perspective)
                    needHalf = maxOf(needHalf, abs(dy) * perspective + abs(1f - f) * rise + 24f)
                }
            }
        }
        return maxDx to needHalf
    }
    var fitted = preferred
    repeat(12) {
        val (maxDx, needHalf) = extents(fitted)
        val byWidth = if (maxDx > 0f) halfWidth / (maxDx / fitted) else preferred
        // 2dp safety headroom: proportional iteration converges asymptotically
        // to the height bound, which the clamping stage must never exceed.
        val byHeight = if (needHalf > 0f) fitted * ((height / 2) - 2f).coerceAtLeast(0f) / needHalf else preferred
        fitted = minOf(preferred, byWidth, byHeight).coerceAtLeast(0f)
    }
    repeat(10) {
        val (_, nh) = extents(fitted)
        if (nh <= (height / 2 - 2f).coerceAtLeast(0f)) return@repeat
        fitted *= .99f
    }
    val (maxDx, needHalf) = extents(fitted)
    val slide = (halfWidth - maxDx).coerceAtLeast(0f)
    val stage = minOf(height, needHalf * 2 + 2f)
    return CollectorLayout(fitted, stage, slide, offset)
}

@Composable
internal fun CollectorCard(
    poster: ReplayPoster,
    artist: String,
    preferredWidth: Dp,
    motion: Boolean,
    time: () -> Float,
    progress: () -> Float,
    parallax: () -> Float,
    modifier: Modifier = Modifier,
) {
    val card by produceState<ImageBitmap?>(null, poster) {
        value = withContext(Dispatchers.Default) { poster.collector().asImageBitmap() }
    }
    val cardShape = RoundedCornerShape(18, 4, 8, 4)
    val accent = Color(poster.theme.palette[3])
    var x by remember(motion) { mutableFloatStateOf(0f) }
    var y by remember(motion) { mutableFloatStateOf(0f) }
    // Explicit safe padding inside the (non-clipping) stage container: the
    // fit below reserves the rotated bounding box, and this padding keeps
    // every corner clear of the pager viewport edge on all screen sizes.
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp), contentAlignment = Alignment.Center) {
        val layout = remember(maxWidth, maxHeight, preferredWidth) {
            fitCollector(maxWidth.value, maxHeight.value, preferredWidth.value)
        }
        if (layout.width <= 0f) return@BoxWithConstraints
        Spacer(Modifier.height(layout.stageHeight.dp))
        Box(Modifier.width(layout.width.dp).aspectRatio(CollectorMotion.aspect).graphicsLayer {
            val f = progress().coerceIn(0f, CollectorMotion.maxProgress)
            rotationZ = CollectorMotion.roll
            rotationY = x * CollectorMotion.yaw - CollectorMotion.flip * (1f - f)
            rotationX = -y * CollectorMotion.pitch
            scaleX = CollectorMotion.scale(f)
            scaleY = scaleX
            val limit = layout.slideLimit.dp.toPx()
            translationX = parallax().coerceIn(-limit, limit)
            translationY = (1f - f) * layout.rise.dp.toPx()
            cameraDistance = CollectorMotion.camera * density
            // No shadowElevation on this rotating layer: the shadow would be
            // rasterized into the unrotated layer bounds and clipped by a
            // straight horizontal edge through the bottom corners.
            clip = false
            // An outer card-sized alpha layer would crop the rotated corners during the fade.
            compositingStrategy = CompositingStrategy.ModulateAlpha
            alpha = f.coerceAtMost(1f)
        }.clip(cardShape).pointerInput(motion) {
            if (motion) awaitPointerEventScope {
                while (true) {
                    val p = awaitPointerEvent(PointerEventPass.Initial).changes.first()
                    x = if (p.pressed) (2 * p.position.x / size.width - 1).coerceIn(-1f, 1f) else 0f
                    y = if (p.pressed) (2 * p.position.y / size.height - 1).coerceIn(-1f, 1f) else 0f
                }
            }
        }) {
            card?.let { Image(it, artist, Modifier.fillMaxSize()) }
            Box(Modifier.fillMaxHeight().fillMaxWidth(.32f).graphicsLayer {
                translationX = size.width * (1.1f + 2.1f * sin(time() * 1.55f) + x)
                rotationZ = 23f
            }.background(Brush.horizontalGradient(listOf(Color.Transparent, accent.copy(.2f), Color.White.copy(.43f), Color.Transparent))))
        }
    }
}
