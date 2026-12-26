package com.sonora.ui.nowplaying

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy as LayerCompositingStrategy
import androidx.compose.ui.text.drawText
import com.sonora.data.LyricLine
import com.sonora.data.WordTiming
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.pow

internal class LyricsFrameClock(initialPositionMs: Long) {
    val position = mutableLongStateOf(initialPositionMs)
    var seekRevision by mutableIntStateOf(0)
        private set
    var ignoreReportsUntilNanos by mutableLongStateOf(0L)
        private set
    var pendingSeek by mutableStateOf(false)
        private set

    fun seek(positionMs: Long) {
        position.longValue = positionMs
        ignoreReportsUntilNanos = System.nanoTime() + 450_000_000L
        pendingSeek = true
        seekRevision++
    }

    fun acceptSeekReport() { pendingSeek = false }
}

@Composable
internal fun rememberLyricsFrameClock(
    trackKey: Any?, reportedPositionMs: () -> Long, isPlaying: Boolean,
): LyricsFrameClock {
    // Seed the first draw without subscribing the entire lyrics page to position ticks.
    val clock = remember(trackKey) {
        LyricsFrameClock(Snapshot.withoutReadObservation { reportedPositionMs() })
    }
    val latestReported by rememberUpdatedState(reportedPositionMs)
    // QueueCanvas mounts this only while visible and requests frames only
    // for an active word sweep inside the visible lyrics list.
    LaunchedEffect(clock, isPlaying, clock.seekRevision) {
        if (!isPlaying) {
            // Match the reference clock's paused path: follow explicit position
            // changes, but do not keep requesting display frames while stopped.
            val waitNanos = clock.ignoreReportsUntilNanos - System.nanoTime()
            if (clock.pendingSeek && waitNanos > 0L) kotlinx.coroutines.delay((waitNanos + 999_999L) / 1_000_000L)
            clock.acceptSeekReport()
            snapshotFlow { latestReported() }.collect { clock.position.longValue = it }
            return@LaunchedEffect
        }
        var anchorFrame = withFrameNanos { it }
        var lastReported = latestReported()
        var anchorPosition = if (clock.pendingSeek) clock.position.longValue else lastReported
        var lastOutput = anchorPosition
        val advance: (Long) -> Unit = { frameNanos ->
            val elapsed = ((frameNanos - anchorFrame) / 1_000_000L).coerceAtLeast(0L)
            val predicted = anchorPosition + elapsed
            val reported = latestReported()
            if (frameNanos >= clock.ignoreReportsUntilNanos) {
                val error = reported - predicted
                if (clock.pendingSeek || reported < lastReported - 180L || abs(error) > 650L) {
                    // A failed seek must not leave the optimistic clock running forever.
                    clock.acceptSeekReport()
                    anchorPosition = reported
                    anchorFrame = frameNanos
                    lastOutput = reported
                } else if (reported != lastReported) {
                    anchorPosition = predicted + (error * .45f).toLong()
                    anchorFrame = frameNanos
                }
            }
            val next = if (clock.pendingSeek) predicted else
                (anchorPosition + ((frameNanos - anchorFrame) / 1_000_000L).coerceAtLeast(0L)).coerceAtLeast(lastOutput)
            if (next != clock.position.longValue) clock.position.longValue = next
            lastOutput = next
            lastReported = reported
        }
        while (true) withFrameNanos(advance)
    }
    return clock
}

@Composable
internal fun SyncedLine(
    line: LyricLine, next: Long?, reading: String?, synced: Boolean, active: Boolean,
    highlighted: Boolean, position: () -> Long, frameClock: LyricsFrameClock? = null, lag: () -> Float,
    listState: LazyListState, itemIndex: Int, focused: Boolean, browsing: Boolean,
    visibleHeightPx: (() -> Int)? = null,
    seek: () -> Unit,
) {
    val reduced = com.sonora.ui.theme.LocalPersistentLyricsControls.current
    val density = LocalDensity.current
    val focusMix = animateFloatAsState(if (focused) 1f else 0f,
        tween(if (reduced) 0 else 400, easing = lyricGlide), label = "lyric focus")
    val browseMix = animateFloatAsState(if (browsing) 1f else 0f,
        tween(if (reduced) 0 else 240, easing = lyricGlide), label = "lyric browsing")
    // Quantized blur cache: a fresh BlurEffect per frame forces RenderEffect
    // re-allocation on the render thread (the 200ms spikes measured on device).
    val blurCache = remember { mutableMapOf<Int, BlurEffect>() }
    Column(Modifier.fillMaxWidth().clickable(enabled=synced, onClick=seek)
        .semantics { if (synced) selected = highlighted }
        .wrapContentWidth(androidx.compose.ui.Alignment.Start).graphicsLayer {
        clip = false
        // Depth cue = distance blur + alpha + scale. The compositing
        // strategy is picked below once the blur amount is known: rows with
        // no visible blur skip the offscreen buffer entirely.
        transformOrigin = TransformOrigin(0f, .5f)
        translationY = if (reduced) 0f else lag()
        val info = listState.layoutInfo
        val viewportHeight = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
        // Focal point for the depth ramp only. The list itself centres the
        // active row (see QueueCanvas padding); this must track the row's
        // actual on-screen centre, so measure it from the viewport, not the
        // content padding (which is 0 once the row is scrolled into place).
        val focalY = viewportHeight * .5f
        val row = info.visibleItemsInfo.firstOrNull { it.index == itemIndex }
        val itemY = row?.let { it.offset - info.viewportStartOffset + it.size / 2f } ?: focalY
        val focus = focusMix.value.coerceIn(0f, 1f)
        // The selected/active line itself is always solid white; the
        // 42% unsung dimming lives only inside the word sweep below.
        val selectedLine = active && highlighted
        var targetBlur = 0f
        var targetAlpha = 1f
        var targetScale = 1f
        // Keep the incoming line's depth until its focus animation has actually settled.
        if (focus < 1f && row != null) {
            if (itemY >= focalY) {
                val t = ((itemY - focalY) / (viewportHeight - focalY).coerceAtLeast(1f)).coerceIn(0f, 1f)
                targetBlur = 14f * t.pow(1.35f)
                targetAlpha = .75f + (.14f - .75f) * t.pow(.8f)
                targetScale = 1f + (.96f - 1f) * t
            } else {
                val tUp = ((focalY - itemY) / focalY.coerceAtLeast(1f)).coerceIn(0f, 1f)
                targetBlur = 6f * tUp
                targetAlpha = .42f + (.12f - .42f) * tUp
                targetScale = .99f + (.98f - .99f) * tUp
            }
        }
        val browse = browseMix.value
        targetAlpha += (.75f - targetAlpha) * browse
        if (browsing) targetBlur += (.5f - targetBlur) * .72f
        val blurDp = targetBlur * (1f - focus)
        val visibleHeight = visibleHeightPx?.invoke() ?: 0
        val fade = if (visibleHeight > 0 && !selectedLine) {
            val y = itemY + translationY - (viewportHeight - visibleHeight) / 2f
            val top = y / minOf(40.dp.toPx(), visibleHeight * .25f)
            val bottom = (visibleHeight - y) / minOf(88.dp.toPx(), visibleHeight * .4f)
            minOf(top, bottom).coerceIn(0f, 1f)
        } else 1f
        alpha = if (selectedLine) 1f else fade * (targetAlpha + (1f - targetAlpha) * focus)
        scaleX = targetScale + (1.02f - targetScale) * focus
        scaleY = targetScale + (1.02f - targetScale) * focus
        // Sub-visible blur (<0.75dp) is skipped: a RenderEffect costs the same
        // as a strong one but reads as sharp anyway. The selected line is
        // always solid and sharp, so it never pays for an offscreen buffer.
        val useBlur = !selectedLine && !reduced && android.os.Build.VERSION.SDK_INT >= 31 && blurDp > .75f
        compositingStrategy = if (useBlur) CompositingStrategy.Offscreen else CompositingStrategy.ModulateAlpha
        renderEffect = if (useBlur) {
            val px = with(density) { blurDp.dp.toPx() }
            val key = (px * 4f).toInt()
            blurCache.getOrPut(key) { BlurEffect(px, px, TileMode.Decal) }
        } else null
    }.padding(horizontal=24.dp, vertical=6.dp)) {
        if (line.text.isNotBlank()) {
            val style = com.sonora.ui.theme.SonoraTextStyles.lyricActive
            var layout by remember(line) { mutableStateOf<TextLayoutResult?>(null) }
            val sweep = if (active && line.hasTrueWordSync) Modifier
                .graphicsLayer {
                    compositingStrategy = CompositingStrategy.Offscreen
                    transformOrigin = TransformOrigin(0f, .5f)
                }
                .drawWithCache {
                    val result = layout ?: return@drawWithCache onDrawWithContent { drawContent() }
                    // Only the active row owns these display lists. Keep the clock read
                    // in the draw pass so it never invalidates the text recordings.
                    val glyphs = obtainGraphicsLayer().apply {
                        record { drawText(result, color = Color.White) }
                    }
                    val glow = if (reduced) null else obtainGraphicsLayer().apply {
                        compositingStrategy = LayerCompositingStrategy.ModulateAlpha
                        record {
                            drawText(result, color = Color.White,
                                shadow = Shadow(Color.White.copy(alpha = .30f), Offset.Zero, 3.dp.toPx()))
                        }
                    }
                    val geometry = SweepGeometry(result)
                    val feather = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, unsungMask), startX = 0f, endX = 16.dp.toPx(),
                    )
                    onDrawWithContent {
                        val now = frameClock?.position?.longValue ?: position()
                        drawLayer(glyphs)
                        drawFeatheredWordSweep(geometry, line.sungOffset(now), feather)
                        val words = line.wordTimings
                        if (glow != null) for (index in words.indices) {
                            val word = words[index]
                            if (word.startMs > now) break
                            if (now <= word.endMs) {
                                drawWordBloom(geometry, word, wordPulse(word, now), glyphs, glow)
                                break
                            }
                        }
                    }
                }
            else Modifier
            Text(line.text, Modifier.fillMaxWidth().then(sweep), style=style, color=Color.White,
                onTextLayout={ layout = it })
            Crossfade(reading, animationSpec = tween(160), label = "reading mode") { text ->
                if (text != null) Text(text, Modifier.fillMaxWidth().graphicsLayer {
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    if (active && line.hasTrueWordSync && !reduced) {
                        val now = frameClock?.position?.longValue ?: position()
                        val first = line.wordTimings.firstOrNull()?.startMs ?: line.timeMs
                        val last = line.wordTimings.lastOrNull()?.endMs ?: first
                        val progress = ((now-first).toFloat()/(last-first).coerceAtLeast(1L)).coerceIn(0f,1f)
                        alpha = .55f + .30f * progress
                    } else alpha = .55f
                }, style=com.sonora.ui.theme.SonoraTextStyles.lyricSecondary, color=Color.White)
            }
        }
        if (active && next != null) {
            val end = line.marks.lastOrNull()?.takeIf { it.offset == line.text.length }?.timeMs
                ?: if (line.text.isBlank()) line.timeMs else line.timeMs + 6000L
            if (next > end && next - end >= 4000L) {
                InterludeCountdown(position, end, next)
            }
        }
    }
}

// Isolate the countdown's ticks from the lyric text and its recorded layers.
@Composable
private fun InterludeCountdown(position: () -> Long, end: Long, next: Long) {
    val visible by remember(position, end) {
        derivedStateOf(structuralEqualityPolicy()) { position() >= end }
    }
    if (visible) Interlude(Color.White) { ((position() - end).toFloat() / (next - end)).coerceIn(0f, 1f) }
}

private fun wordPulse(word: WordTiming, nowMs: Long): Float {
    val duration = (word.endMs - word.startMs).coerceAtLeast(1L).toFloat()
    val progress = ((nowMs - word.startMs) / duration).coerceIn(0f, 1f)
    val attack = sin(progress * Math.PI).toFloat().coerceAtLeast(0f)
    val settle = if (nowMs > word.endMs) (1f - (nowMs-word.endMs)/180f).coerceIn(0f,1f) else 1f
    return attack * settle
}

// Dim unsung glyphs to 42% on the isolated text layer. A second full-size
// saveLayer and a second copy of the dim paragraph are unnecessary.
private val unsungMask = Color.Black.copy(alpha = .58f)

private class SweepGeometry(val layout: TextLayoutResult) {
    // Measuring a glyph can cross into native code. Cache only
    // characters reached on this line, including the ends of the active word.
    private val boxes = arrayOfNulls<Rect>(layout.layoutInput.text.length)
    val length get() = boxes.size

    fun box(offset: Int): Rect {
        val index = offset.coerceIn(0, boxes.lastIndex)
        return boxes[index] ?: layout.getBoundingBox(index).also { boxes[index] = it }
    }
}

private fun DrawScope.drawFeatheredWordSweep(geometry: SweepGeometry, offset: Float, feather: Brush) {
    if (offset >= geometry.length) return
    val index = offset.toInt().coerceAtLeast(0)
    val layout = geometry.layout
    val row = layout.getLineForOffset(index)
    val top = layout.getLineTop(row)
    val bottom = layout.getLineBottom(row)
    val atRowStart = offset <= layout.getLineStart(row)
    val unsungTop = if (atRowStart) top else bottom
    if (unsungTop < size.height) {
        drawRect(unsungMask, Offset(0f, unsungTop), Size(size.width, size.height - unsungTop),
            blendMode = BlendMode.DstOut)
    }
    if (atRowStart || offset >= layout.getLineEnd(row, visibleEnd = true)) return

    val box = geometry.box(index)
    val advance = (offset - index) * box.width
    val rtl = layout.getBidiRunDirection(index) == ResolvedTextDirection.Rtl
    val edge = if (rtl) box.right - advance else box.left + advance
    // Move the same clamped gradient instead of constructing a new shader
    // for every frame. The text layer clips it at the far edge of the row.
    withTransform({
        translate(left = edge)
        if (rtl) scale(-1f, 1f, Offset.Zero)
    }) {
        drawRect(feather, Offset(0f, top), Size(size.width, bottom - top), blendMode = BlendMode.DstOut)
    }
}

private fun DrawScope.drawWordBloom(
    geometry: SweepGeometry, word: WordTiming, pulse: Float, glyphs: GraphicsLayer, glow: GraphicsLayer,
) {
    if (pulse <= .02f || word.endOffset <= word.startOffset) return
    val first = geometry.box(word.startOffset)
    val last = geometry.box(word.endOffset - 1)
    val padding = 2.dp.toPx()
    val left = minOf(first.left, last.left) - padding
    val right = maxOf(first.right, last.right) + padding
    val top = minOf(first.top, last.top) - padding
    val bottom = maxOf(first.bottom, last.bottom) + padding
    val pivot = Offset((left + right) * .5f, (top + bottom) * .5f)
    val liftPx = 1.5.dp.toPx() * pulse
    withTransform({
        scale(1f + .025f * pulse, 1f + .025f * pulse, pivot)
        translate(top = -liftPx)
    }) {
        clipRect(left, top, right, bottom) {
            glow.alpha = pulse
            drawLayer(glow)
            drawLayer(glyphs)
        }
    }
}
