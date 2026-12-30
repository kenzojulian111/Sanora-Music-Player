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
import androidx.compose.runtime.snapshots.Snapshot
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
import com.sonora.ui.theme.LocalReducedEffects
import com.sonora.ui.theme.SonoraMotion
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun PlayerProgress(
    id: String?, duration: Long, position: () -> Long, seek: (Long) -> Unit,
    tint: Color = Color.White, compact: Boolean = false,
) = key(id, duration) {
    val end = duration.coerceAtLeast(1)
    var preview by remember { mutableStateOf<Long?>(null) }
    var pending by remember { mutableStateOf<Long?>(null) }
    val currentPosition by rememberUpdatedState(position)
    val shown = remember { derivedStateOf { preview ?: pending ?: currentPosition().coerceIn(0, end) } }
    val elapsed by remember { derivedStateOf(structuralEqualityPolicy()) { shown.value / 1000L } }
    val remaining by remember { derivedStateOf(structuralEqualityPolicy()) { (end - shown.value) / 1000L } }
    val atEnd by remember { derivedStateOf(structuralEqualityPolicy()) { shown.value == end } }
    // Live scrubbing reopens the source for streamed tracks (each Opus/WebM
    // seek decodes from the beginning), so those only seek on release.
    val liveSeek = id?.startsWith("ytm:") != true && id?.startsWith("addon:") != true
    // Live scrubbing: while dragging, seek the engine (throttled) so the
    // audio and lyrics follow the thumb in near-real time instead of only
    // jumping when the finger lifts.
    var lastLiveSeekMs by remember { mutableLongStateOf(0L) }
    // Hold the release point until the first matching engine update or a failed seek times out.
    pending?.let { target ->
        LaunchedEffect(target) {
            withTimeoutOrNull(if (liveSeek) 4000L else 10_000L) {
                snapshotFlow { currentPosition() }.first { abs(target - it) < 500 }
            }
            pending = null
        }
    }
    Column {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val control = preview ?: pending ?: if (atEnd) end else elapsed * 1000L
            ElasticSlider("Playback position", control.toFloat() / end, duration > 0, modifier = if (compact) Modifier.height(32.dp) else Modifier, tint = tint,
                playhead = { shown.value.toFloat() / end }, scrubbing = preview != null,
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
            preview?.let { target ->
                val fraction = (target.toFloat() / end).coerceIn(0f, 1f)
                val bubbleX = (maxWidth * fraction - 24.dp).coerceIn(0.dp, (maxWidth - 48.dp).coerceAtLeast(0.dp))
                Box(
                    Modifier.align(Alignment.TopStart).offset(x = bubbleX, y = (-20).dp)
                        .background(Color.White.copy(alpha = .92f), androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(time(target), style = MaterialTheme.typography.labelSmall, color = Color.Black)
                }
            }
        }
        if (!compact) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val style = MaterialTheme.typography.labelMedium
            val color = Color.White.copy(alpha = .8f)
            Text(remember(elapsed) { time(elapsed * 1000L) }, Modifier, style = style, color = color)
            Spacer(Modifier.weight(1f))
            Text(remember(remaining) { "-" + time(remaining * 1000L) }, Modifier, style = style, color = color)
        }
    }
}

@Composable
internal fun HardwareVolume(compact: Boolean = false) {
    val manager = checkNotNull(LocalContext.current.getSystemService(AudioManager::class.java))
    val stream = AudioManager.STREAM_MUSIC
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val fixed = remember(manager) { manager.isVolumeFixed }
    val direct by com.sonora.core.audio.usb.UsbAudioRuntime.directActive.collectAsState()
    val hardware by com.sonora.core.audio.usb.UsbAudioRuntime.hardwareVolumePercent.collectAsState()
    var max by remember { mutableIntStateOf(manager.getStreamMaxVolume(stream).coerceAtLeast(1)) }
    var current by remember { mutableIntStateOf(manager.getStreamVolume(stream)) }
    val generation = com.sonora.core.audio.usb.UsbAudioRuntime.outputGeneration
    var preview by remember(direct, generation) { mutableStateOf<Float?>(null) }
    LaunchedEffect(manager, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                max = manager.getStreamMaxVolume(stream).coerceAtLeast(1)
                current = manager.getStreamVolume(stream)
                delay(500)
            }
        }
    }
    val value = if (direct) (hardware ?: 0f) / 100f else current.toFloat() / max
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Glyph(Symbol.SpeakerLow, Modifier.size(18.dp))
            ElasticSlider(if (direct) "DAC hardware volume" else "Media volume", preview ?: value.coerceIn(0f, 1f),
                if (direct) hardware != null else !fixed,
                modifier = Modifier.weight(1f).then(if (compact) Modifier.height(32.dp) else Modifier),
                idleThickness = 6.dp, activeThickness = 6.dp, onChange = { next ->
                    preview = next
                    if (!direct) {
                        manager.setStreamVolume(stream, (next * max).roundToInt(), 0)
                        current = manager.getStreamVolume(stream)
                    }
                }, onFinish = {
                    preview?.let { next ->
                        if (direct) com.sonora.playback.HardwareVolumeRuntime.commands?.setPercent(next * 100f, generation)
                        else {
                            manager.setStreamVolume(stream, (next * max).roundToInt(), 0)
                            current = manager.getStreamVolume(stream)
                        }
                    }
                    preview = null
                })
            Glyph(Symbol.SpeakerHigh, Modifier.size(18.dp))
        }
        if (direct) {
            Text(if (hardware == null) "USB direct ? Fixed volume" else "DAC hardware volume", style = MaterialTheme.typography.labelSmall)
            if (hardware == null) Text(androidx.compose.ui.res.stringResource(com.sonora.R.string.safe_gain),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
internal fun rememberScrubPressure(active: Boolean) = animateFloatAsState(
    if (active) 1f else 0f,
    if (com.sonora.ui.theme.rememberReduceMotionEnabled()) snap() else SonoraMotion.GlassGlide,
    label = "seek track and thumb",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ElasticSlider(
    label: String, value: Float, enabled: Boolean, modifier: Modifier = Modifier,
    playhead: (() -> Float)? = null, tint: Color = Color.White, scrubbing: Boolean = false,
    idleThickness: androidx.compose.ui.unit.Dp = 6.dp, activeThickness: androidx.compose.ui.unit.Dp = 10.dp,
    onChange: (Float) -> Unit, onFinish: () -> Unit,
) {
    val touch = remember { MutableInteractionSource() }
    val dragged by touch.collectIsDraggedAsState()
    val pressed by touch.collectIsPressedAsState()
    val reduced = LocalReducedEffects.current
    val tracking = scrubbing || pressed || dragged
    val pressure by rememberScrubPressure(tracking)
    var pull by remember { mutableFloatStateOf(0f) }
    val stretch by animateFloatAsState(if (reduced) 0f else pull,
        if (tracking || reduced) snap() else SonoraMotion.GlassGlide, label = "slider stretch")
    val currentValue by rememberUpdatedState(value)
    val currentPlayhead by rememberUpdatedState(playhead)
    val fill = remember { Animatable(Snapshot.withoutReadObservation { playhead?.invoke() ?: value }) }
    LaunchedEffect(tracking, reduced) {
        snapshotFlow { currentPlayhead?.invoke() ?: currentValue }.collectLatest { target ->
            if (tracking || reduced || (abs(target - fill.value) > .05f && currentPlayhead != null)) fill.snapTo(target)
            else fill.animateTo(target, tween(120, easing = LinearEasing))
        }
    }
    val currentOnChange by rememberUpdatedState(onChange)
    val currentOnFinish by rememberUpdatedState(onFinish)
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl
    Slider(value, onChange, enabled = enabled, interactionSource = touch, onValueChangeFinished = onFinish,
        modifier = modifier.semantics { contentDescription = label }.pointerInput(enabled) {
            if (!enabled) return@pointerInput
            val reach = 20.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(pass = PointerEventPass.Initial)
                val width = size.width.toFloat().coerceAtLeast(1f)
                var lastFraction = -1f
                while (true) {
                    val pointer = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    if (!pointer.pressed || pointer.isConsumed) break
                    if (lastFraction < 0f) {
                        val moved = pointer.position - down.position
                        if (moved.getDistance() < viewConfiguration.touchSlop) continue
                        if (abs(moved.y) > abs(moved.x)) break
                    }
                    val x = pointer.position.x
                    val over = x - x.coerceIn(0f, size.width.toFloat())
                    pull = if (dragged) over * .55f / (1f + abs(over) * .55f / reach) else 0f
                    // The Material slider only starts a drag on its thumb, and
                    // SONORA draws its own thumb: scrub from anywhere on the track.
                    val fraction = (x / width).coerceIn(0f, 1f).let { if (rtl) 1f - it else it }
                    if (fraction != lastFraction) { lastFraction = fraction; currentOnChange(fraction) }
                }
                pull = 0f
                if (lastFraction >= 0f) currentOnFinish()
            }
        },
        thumb = {},
        track = {
            Canvas(Modifier.fillMaxWidth().height(12.dp).graphicsLayer {
                transformOrigin = TransformOrigin(if (stretch > 0f) 0f else 1f, .5f)
                scaleX = 1f + abs(stretch) / size.width.coerceAtLeast(1f)
                scaleY = 1f - .18f * abs(stretch) / 20.dp.toPx()
            }) {
                val thickness = lerp(idleThickness.toPx(), activeThickness.toPx(), pressure)
                val fraction = if (tracking) currentPlayhead?.invoke() ?: value else fill.value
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
                if (playhead != null) drawCircle(tint, lerp(3.dp.toPx(), 7.dp.toPx(), pressure), thumb)
            }
        })
}
