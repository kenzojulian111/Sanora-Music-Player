package com.sonora.ui.nowplaying

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.res.stringResource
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
import com.sonora.R
import com.sonora.ui.theme.SonoraMotion
import com.sonora.ui.theme.SonoraTokens
import com.sonora.ui.theme.rememberReduceMotionEnabled
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.roundToInt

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

/** A maximum of 21 render effects per list, shared by all visible rows. */
internal class LyricBlurCache(private val density: Float) {
    private val effects = mutableMapOf<Int, BlurEffect>()

    fun effect(dp: Float): BlurEffect? {
        val step = (dp * 5).roundToInt().coerceIn(0, 21)
        if (step == 0) return null
        return effects.getOrPut(step) {
            val px = step * density / 5f
            BlurEffect(px, px, TileMode.Decal)
        }
    }
}

@Composable
internal fun rememberLyricBlur(visible: Boolean): LyricBlurCache? {
    // Distance blur is core lyric identity, not an optional effect: a
    // Performance-profile downgrade must not strip it. Only true reduced
    // motion (accessibility/system) disables lyric blur.
    if (!visible || android.os.Build.VERSION.SDK_INT < 31 || rememberReduceMotionEnabled()) return null
    val density = LocalDensity.current.density
    return remember(density) { LyricBlurCache(density) }
}

/** Reduce the pinned list to the rows actually exposed between header and dock. */
@Composable
internal fun rememberVisibleLyrics(state: LazyListState, clippedHeight: State<Int>? = null) =
    remember(state, clippedHeight) {
        derivedStateOf(structuralEqualityPolicy()) {
            val info = state.layoutInfo
            val height = clippedHeight?.value ?: info.viewportSize.height
            val top = info.viewportStartOffset + (info.viewportSize.height - height) * LYRIC_ANCHOR
            val rows = info.visibleItemsInfo
            val first = rows.firstOrNull { it.offset + it.size > top }
            val last = rows.lastOrNull { it.offset < top + height }
            if (height <= 0 || first == null || last == null) IntRange.EMPTY else first.index..last.index
        }
    }

@Composable
internal fun SyncedLine(
    line: LyricLine, next: Long?, reading: String?, synced: Boolean, active: Boolean,
    focusIndex: Int, position: () -> Long, frameClock: LyricsFrameClock?, itemIndex: Int,
    browsing: Boolean, visible: Boolean, blurCache: LyricBlurCache?, visibleItems: () -> IntRange,
    selection: LyricSelectionState? = null, toggle: (() -> Unit)? = null, seek: () -> Unit,
) {
    val reduced = rememberReduceMotionEnabled() || !visible
    val selecting = selection?.selecting == true
    val chosen = selection != null && itemIndex in selection
    val highlighted = if (selecting) chosen else itemIndex == focusIndex
    val depth = lyricDepth(itemIndex, focusIndex, browsing, selecting, chosen, blurCache != null && !reduced)
    val duration = if (reduced) 0 else LYRIC_DEPTH_MS
    val opacity = animateFloatAsState(depth.alpha, tween(duration, easing = SonoraMotion.FluidDecelerate), label = "lyric alpha")
    val scale = animateFloatAsState(depth.scale, tween(duration, easing = SonoraMotion.FluidDecelerate), label = "lyric scale")
    val blur = animateDpAsState(depth.blurDp.dp, tween(duration, easing = SonoraMotion.FluidDecelerate), label = "lyric blur")
    val shape = RoundedCornerShape(14.dp)
    val decoration = if (chosen) Modifier.background(SonoraTokens.AccentContainer, shape)
        .border(SonoraTokens.AccentBorderWidth, SonoraTokens.AccentBorder, shape) else Modifier
    // combinedClickable provides the platform LongPress haptic on a successful hold.
    val actions = if ((synced || toggle != null) && remember(line.text) { selectableLyric(line.text) }) Modifier
        .clip(shape)
        .combinedClickable(
            onLongClickLabel = if (toggle != null) stringResource(R.string.lyric_select) else null,
            onLongClick = toggle,
            onClick = { if (selection?.selecting == true) toggle?.invoke() else if (synced) seek() },
        ).semantics { if (selecting || synced) selected = highlighted } else Modifier
    Column(Modifier.fillMaxWidth().graphicsLayer {
        transformOrigin = TransformOrigin(0f, .5f)
        alpha = opacity.value
        scaleX = scale.value
        scaleY = scale.value
        // Keep the effect attached until its animated radius reaches zero, including on focus.
        val shouldBlur = !reduced && blurCache != null && itemIndex in visibleItems()
        renderEffect = if (shouldBlur) blurCache.effect(blur.value.value) else null
        compositingStrategy = if (renderEffect == null) CompositingStrategy.ModulateAlpha else CompositingStrategy.Offscreen
    }.then(decoration).then(actions).padding(horizontal = 24.dp, vertical = 6.dp)) {
        if (line.text.isNotBlank()) {
            val style = com.sonora.ui.theme.SonoraTextStyles.lyricActive
            var layout by remember(line) { mutableStateOf<TextLayoutResult?>(null) }
            val sweep = if (active && visible && !selecting && line.hasTrueWordSync) Modifier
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
            if (!reading.isNullOrBlank()) {
                Text(reading, Modifier.fillMaxWidth(), style = com.sonora.ui.theme.SonoraTextStyles.lyricSecondary,
                    color = Color.White.copy(alpha = .82f))
            }
        }
        if (next != null) {
            val end = line.marks.lastOrNull()?.takeIf { it.offset == line.text.length }?.timeMs
                ?: if (line.text.isBlank()) line.timeMs else line.timeMs + 6000L
            if (next > end && next - end >= 4000L) {
                // Reserve the dots for this gap so the countdown cannot move the line's anchor.
                Box(Modifier.height(38.dp)) {
                    if (active && visible && !selecting) InterludeCountdown(position, end, next)
                }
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
