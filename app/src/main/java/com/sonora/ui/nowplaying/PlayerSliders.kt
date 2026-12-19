package com.sonora.ui.nowplaying

import android.media.AudioManager
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.sonora.ui.Glyph
import com.sonora.ui.Symbol
import com.sonora.ui.time
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun PlayerProgress(
    id: String?, duration: Long, position: () -> Long, seek: (Long) -> Unit,
    curved: Boolean = false, tint: Color = Color.White, compact: Boolean = false,
) = key(id, duration) {
    val end = duration.coerceAtLeast(1)
    var preview by remember { mutableStateOf<Long?>(null) }
    var pending by remember { mutableStateOf<Long?>(null) }
    val now = position().coerceIn(0, end)
    val shown = preview ?: pending ?: now
    // Live scrubbing reopens the source for streamed tracks (each Opus/WebM
    // seek decodes from the beginning), so those only seek on release.
    val liveSeek = id?.startsWith("ytm:") != true && id?.startsWith("addon:") != true
    // Live scrubbing: while dragging, seek the engine (throttled) so the
    // audio and lyrics follow the thumb in near-real time instead of only
    // jumping when the finger lifts.
    var lastLiveSeekMs by remember { mutableLongStateOf(0L) }
    // Hold the release point until the first matching engine update or a failed seek times out.
    pending?.let { target ->
        val landed = abs(target - now) < 500
        LaunchedEffect(target, landed) {
            if (!landed) delay(if (liveSeek) 4000 else 10_000)
            pending = null
        }
    }
    Column {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            ElasticSlider("Playback position", shown.toFloat() / end, duration > 0, modifier = if (compact) Modifier.height(32.dp) else Modifier, curved = curved, tint = tint,
                idleThickness = 6.dp, activeThickness = 10.dp,
                onChange = { value ->
                    val target = (value.toDouble() * end).toLong()
                    preview = target
                    if (liveSeek) {
                        val t = android.os.SystemClock.uptimeMillis()
                        if (t - lastLiveSeekMs >= 500) {
                            lastLiveSeekMs = t
                            seek(target)
                        }
                    }
                },
                onFinish = { preview?.let { pending = it; seek(it) }; preview = null })
            // While dragging, the target time floats above the thumb (spec §6.5).
            if (preview != null) {
                val fraction = (shown.toFloat() / end).coerceIn(0f, 1f)
                val bubbleX = (maxWidth * fraction - 24.dp).coerceIn(0.dp, (maxWidth - 48.dp).coerceAtLeast(0.dp))
                Box(
                    Modifier.align(Alignment.TopStart).offset(x = bubbleX, y = (-20).dp)
                        .background(Color.White.copy(alpha = .92f), androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(time(shown), style = MaterialTheme.typography.labelSmall, color = Color.Black)
                }
            }
        }
        if (!compact) Row(if (curved) Modifier.fillMaxWidth().height(20.dp).padding(horizontal=10.dp) else Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val style = MaterialTheme.typography.labelMedium
            val color = Color.White.copy(alpha = .8f)
            Text(remember(shown / 1000) { time(shown) }, Modifier, style = style, color = color)
            Spacer(Modifier.weight(1f))
            Text(remember((end - shown) / 1000) { "-" + time(end - shown) }, Modifier, style = style, color = color)
        }
    }
}

@Composable
internal fun HardwareVolume(compact: Boolean = false) {
    val manager = checkNotNull(LocalContext.current.getSystemService(AudioManager::class.java))
    val stream = AudioManager.STREAM_MUSIC
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val fixed = remember(manager) { manager.isVolumeFixed }
    var max by remember { mutableIntStateOf(manager.getStreamMaxVolume(stream).coerceAtLeast(1)) }
    var current by remember { mutableIntStateOf(manager.getStreamVolume(stream)) }
    var preview by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(manager, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                max = manager.getStreamMaxVolume(stream).coerceAtLeast(1)
                current = manager.getStreamVolume(stream)
                delay(500)
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Glyph(Symbol.SpeakerLow, Modifier.size(18.dp))
        ElasticSlider("Media volume", preview ?: (current.toFloat() / max).coerceIn(0f, 1f), !fixed,
            modifier = Modifier.weight(1f).then(if (compact) Modifier.height(32.dp) else Modifier),
            idleThickness = 6.dp, activeThickness = 6.dp, onChange = { value ->
                preview = value
                // Live volume: the level follows the thumb while dragging,
                // not only when the finger lifts.
                manager.setStreamVolume(stream, (value * max).roundToInt(), 0)
                current = manager.getStreamVolume(stream)
            }, onFinish = {
                preview?.let {
                    manager.setStreamVolume(stream, (it * max).roundToInt(), 0)
                    current = manager.getStreamVolume(stream)
                }
                preview = null
            })
        Glyph(Symbol.SpeakerHigh, Modifier.size(18.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ElasticSlider(
    label: String, value: Float, enabled: Boolean, modifier: Modifier = Modifier,
    curved: Boolean = false, tint: Color = Color.White,
    idleThickness: androidx.compose.ui.unit.Dp = 6.dp, activeThickness: androidx.compose.ui.unit.Dp = 10.dp,
    onChange: (Float) -> Unit, onFinish: () -> Unit,
) {
    val touch = remember { MutableInteractionSource() }
    val dragged by touch.collectIsDraggedAsState()
    val pressed by touch.collectIsPressedAsState()
    val expand by animateFloatAsState(if (dragged || pressed) 1f else 0f, tween(120), label = "slider thickness")
    var pull by remember { mutableFloatStateOf(0f) }
    val stretch by animateFloatAsState(pull, if (dragged) snap() else spring(.94f, 640f), label = "slider stretch")
    val fill by animateFloatAsState(value, if (pressed || dragged) snap() else tween(120, easing = LinearEasing), label = "slider fill")
    val currentOnChange by rememberUpdatedState(onChange)
    val currentOnFinish by rememberUpdatedState(onFinish)
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl
    Slider(value, onChange, enabled = enabled, interactionSource = touch, onValueChangeFinished = onFinish,
        modifier = modifier.semantics { contentDescription = label }.pointerInput(enabled) {
            if (!enabled) return@pointerInput
            val reach = 20.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val width = size.width.toFloat().coerceAtLeast(1f)
                var lastFraction = -1f
                while (true) {
                    val pointer = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    if (!pointer.pressed) break
                    val x = pointer.position.x
                    val over = x - x.coerceIn(0f, size.width.toFloat())
                    pull = if (dragged) over * .55f / (1f + abs(over) * .55f / reach) else 0f
                    // The Material slider only starts a drag on its thumb, and
                    // SONORA draws no thumb: scrub from anywhere on the track.
                    val fraction = (x / width).coerceIn(0f, 1f).let { if (rtl) 1f - it else it }
                    if (fraction != lastFraction) { lastFraction = fraction; currentOnChange(fraction) }
                }
                pull = 0f
                if (lastFraction >= 0f) currentOnFinish()
            }
        },
        thumb = {},
        track = {
            Canvas(Modifier.fillMaxWidth().height(if (curved) 64.dp else 12.dp).graphicsLayer {
                transformOrigin = TransformOrigin(if (stretch > 0f) 0f else 1f, .5f)
                scaleX = 1f + abs(stretch) / size.width.coerceAtLeast(1f)
                scaleY = 1f - .18f * abs(stretch) / 20.dp.toPx()
            }) {
                val thickness = if (curved) 2.dp.toPx() else
                    (idleThickness + (activeThickness - idleThickness) * expand).toPx()
                val fraction = if (pressed || dragged) value else fill
                if (curved) {
                    fun arc(t: Float, color: Color) {
                        val path = androidx.compose.ui.graphics.Path()
                        path.moveTo(0f, size.height * .9f)
                        path.quadraticTo(size.width * t / 2, size.height * .9f, size.width * t, size.height * (.9f - .8f * t * t))
                        drawPath(path, color, style = androidx.compose.ui.graphics.drawscope.Stroke(thickness))
                    }
                    arc(1f, Color.White.copy(.35f))
                    arc(fraction, Color.White)
                    return@Canvas
                }
                val start = thickness / 2
                val end = size.width - start
                val rtl = layoutDirection == LayoutDirection.Rtl
                val from = Offset(if (rtl) end else start, center.y)
                val to = Offset(if (rtl) start else end, center.y)
                drawLine(tint.copy(alpha = .26f), from, to, thickness, StrokeCap.Round)
                val thumb = from + (to - from) * fraction
                // A round cap becomes a literal dot when the filled segment is
                // shorter than its thickness. Start rendering only once it is
                // long enough to read as a small pill.
                if ((to - from).getDistance() * fraction >= thickness * 1.5f) {
                    drawLine(tint, from, thumb, thickness, StrokeCap.Round)
                }
            }
        })
}
