package com.sonora.ui.nowplaying

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.drawText
import com.sonora.data.LyricLine
import com.sonora.data.WordTiming
import kotlin.math.abs
import kotlin.math.floor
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
internal fun rememberLyricsFrameClock(trackKey: Any?, reportedPositionMs: Long, isPlaying: Boolean): LyricsFrameClock {
    val clock = remember(trackKey) { LyricsFrameClock(reportedPositionMs) }
    val latestReported = rememberUpdatedState(reportedPositionMs)
    LaunchedEffect(clock, isPlaying, clock.seekRevision) {
        if (!isPlaying) {
            // Match the reference clock's paused path: follow explicit position
            // changes, but do not keep requesting display frames while stopped.
            val waitNanos = clock.ignoreReportsUntilNanos - System.nanoTime()
            if (clock.pendingSeek && waitNanos > 0L) kotlinx.coroutines.delay((waitNanos / 1_000_000L).coerceAtLeast(1L))
            snapshotFlow { latestReported.value }.collect { reported ->
                if (!clock.pendingSeek) {
                    clock.position.longValue = reported
                } else if (System.nanoTime() >= clock.ignoreReportsUntilNanos &&
                    abs(reported - clock.position.longValue) <= 1_200L) {
                    clock.acceptSeekReport()
                    clock.position.longValue = reported
                }
            }
            return@LaunchedEffect
        }
        var anchorPosition = clock.position.longValue
        var anchorFrame = 0L
        var lastReported = latestReported.value
        var lastOutput = anchorPosition
        while (true) {
            withFrameNanos { frameNanos ->
                if (anchorFrame == 0L) {
                    anchorPosition = clock.position.longValue
                    anchorFrame = frameNanos
                }
                val elapsed = ((frameNanos - anchorFrame) / 1_000_000L).coerceAtLeast(0L)
                val predicted = anchorPosition + elapsed
                val reported = latestReported.value
                if (frameNanos >= clock.ignoreReportsUntilNanos) {
                    val error = reported - predicted
                    val seekCaughtUp = clock.pendingSeek && abs(error) <= 1_200L
                    if (seekCaughtUp) {
                        clock.acceptSeekReport()
                        anchorPosition = reported
                        anchorFrame = frameNanos
                        lastOutput = reported
                    } else if (!clock.pendingSeek && (reported < lastReported - 180L || abs(error) > 650L)) {
                        // A seek/discontinuity reanchors immediately; ordinary 100ms
                        // engine ticks only steer the frame clock gently.
                        anchorPosition = reported
                        anchorFrame = frameNanos
                        lastOutput = reported
                    } else if (!clock.pendingSeek && reported != lastReported) {
                        anchorPosition = predicted + (error * .45f).toLong()
                        anchorFrame = frameNanos
                    }
                }
                val next = if (frameNanos < clock.ignoreReportsUntilNanos || clock.pendingSeek) predicted
                    else (anchorPosition + ((frameNanos - anchorFrame) / 1_000_000L).coerceAtLeast(0L)).coerceAtLeast(lastOutput)
                if (next != clock.position.longValue) clock.position.longValue = next
                lastOutput = next
                lastReported = reported
            }
        }
    }
    return clock
}

@Composable
internal fun SyncedLine(
    line: LyricLine, next: Long?, reading: String?, synced: Boolean, active: Boolean,
    highlighted: Boolean, position: () -> Long, frameClock: LyricsFrameClock? = null, lag: () -> Float,
    listState: LazyListState, itemIndex: Int, focused: Boolean, manuallyScrolling: Boolean,
    seek: () -> Unit,
) {
    // The adaptive performance fallback may simplify distant screen effects,
    // but it is not a reduced-motion preference. Keep lyrics rack-focus blur
    // on capable devices unless the user/system explicitly asks to reduce it.
    val reduced = com.sonora.ui.theme.LocalPersistentLyricsControls.current
    val focusMix = remember(line, itemIndex) { Animatable(if (focused) 1f else 0f) }
    LaunchedEffect(focused, reduced) {
        focusMix.animateTo(if (focused) 1f else 0f, tween(if (reduced) 130 else 300, easing = FastOutSlowInEasing))
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    Column(Modifier.fillMaxWidth().clickable(enabled=synced, onClick=seek)
        .semantics { if (synced) selected = highlighted }
        .wrapContentWidth(androidx.compose.ui.Alignment.Start).graphicsLayer {
        clip = false
        transformOrigin = TransformOrigin(0f, .5f)
        translationY = if (reduced) 0f else lag()
        val info = listState.layoutInfo
        val viewportHeight = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
        val focalY = viewportHeight * .20f
        val row = info.visibleItemsInfo.firstOrNull { it.index == itemIndex }
        val itemY = row?.let { it.offset - info.viewportStartOffset + it.size / 2f } ?: focalY
        val focus = focusMix.value.coerceIn(0f, 1f)
        var targetBlur = 0f
        var targetAlpha = 1f
        var targetScale = 1f
        if (!focused && row != null) {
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
        if (manuallyScrolling && !focused) {
            targetBlur += (.5f - targetBlur) * .72f
            targetAlpha += (.68f - targetAlpha) * .72f
        }
        val blurDp = targetBlur * (1f - focus)
        alpha = targetAlpha + (1f - targetAlpha) * focus
        scaleX = targetScale + (1.02f - targetScale) * focus
        scaleY = targetScale + (1.02f - targetScale) * focus
        renderEffect = if (!reduced && android.os.Build.VERSION.SDK_INT >= 31 && blurDp > .05f) {
            val px = with(density) { blurDp.dp.toPx() }
            BlurEffect(px, px, TileMode.Decal)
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
                .drawWithContent {
                    drawContent()
                    val result = layout ?: return@drawWithContent
                    val now = frameClock?.position?.longValue ?: position()
                    drawFeatheredWordSweep(result, line.text, line.sungOffset(now))
                    if (!reduced) {
                        line.wordTimings.firstOrNull { now in it.startMs..it.endMs }?.let { word ->
                            drawWordBloom(result, word, wordPulse(word, now))
                        }
                    }
                }
            else Modifier
            Text(line.text, Modifier.fillMaxWidth().then(sweep), style=style,
                color=if (active && line.hasTrueWordSync) Color.White.copy(alpha=.42f) else Color.White,
                onTextLayout={ layout = it })
            Crossfade(reading, animationSpec = tween(160), label = "reading mode") { text ->
                if (text != null) Text(text, Modifier.fillMaxWidth().graphicsLayer {
                    if (active && line.hasTrueWordSync) {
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
            if (next > end && next-end >= 4000L && position() >= end) {
                Interlude(((position()-end).toFloat()/(next-end)).coerceIn(0f,1f), Color.White)
            }
        }
    }
}

private fun wordPulse(word: WordTiming, nowMs: Long): Float {
    val duration = (word.endMs - word.startMs).coerceAtLeast(1L).toFloat()
    val progress = ((nowMs - word.startMs) / duration).coerceIn(0f, 1f)
    val attack = sin(progress * Math.PI).toFloat().coerceAtLeast(0f)
    val settle = if (nowMs > word.endMs) (1f - (nowMs-word.endMs)/180f).coerceIn(0f,1f) else 1f
    return attack * settle
}

private fun DrawScope.drawFeatheredWordSweep(layout: TextLayoutResult, text: String, rawOffset: Float) {
    val offset = rawOffset.coerceIn(0f, text.length.toFloat())
    val index = floor(offset).toInt().coerceIn(0, text.lastIndex.coerceAtLeast(0))
    val activeLine = if (offset >= text.length) layout.lineCount - 1 else layout.getLineForOffset(index)
    val box = if (offset >= text.length) null else layout.getBoundingBox(index)
    val rtl = if (box == null) false else layout.getBidiRunDirection(index) == ResolvedTextDirection.Rtl
    val edge = if (box == null) size.width else {
        val advance = (offset-index)*box.width
        if (rtl) box.right-advance else box.left+advance
    }
    val feather = 16.dp.toPx()
    // Draw a bright copy, then erase only its unsung portion. The dim base line
    // underneath remains legible; this avoids cutting all the way through to
    // the artwork backdrop.
    val bounds = androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height)
    drawContext.canvas.saveLayer(bounds, Paint())
    drawText(layout, color=Color.White)
    for (row in 0 until layout.lineCount) {
        val top = layout.getLineTop(row)
        val bottom = layout.getLineBottom(row)
        val rowStart = layout.getLineStart(row)
        val rowEnd = layout.getLineEnd(row, visibleEnd = true)
        if (row < activeLine || (offset >= text.length && row == activeLine)) continue
        if (row > activeLine || offset <= rowStart) {
            drawRect(Color.Black, Offset(0f,top), Size(size.width,bottom-top), blendMode=BlendMode.DstOut)
            continue
        }
        if (rowEnd <= offset) continue
        if (!rtl) {
            val fadeEnd = (edge+feather).coerceAtMost(size.width)
            if (fadeEnd > edge) drawRect(
                Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black, startX=edge, endX=fadeEnd),
                Offset(edge,top), Size(fadeEnd-edge,bottom-top), blendMode=BlendMode.DstOut)
            if (fadeEnd < size.width) drawRect(Color.Black, Offset(fadeEnd,top), Size(size.width-fadeEnd,bottom-top), blendMode=BlendMode.DstOut)
        } else {
            val fadeStart = (edge-feather).coerceAtLeast(0f)
            if (fadeStart < edge) drawRect(
                Brush.horizontalGradient(0f to Color.Black, 1f to Color.Transparent, startX=fadeStart, endX=edge),
                Offset(fadeStart,top), Size(edge-fadeStart,bottom-top), blendMode=BlendMode.DstOut)
            if (fadeStart > 0f) drawRect(Color.Black, Offset(0f,top), Size(fadeStart,bottom-top), blendMode=BlendMode.DstOut)
        }
    }
    drawContext.canvas.restore()
}

private fun DrawScope.drawWordBloom(layout: TextLayoutResult, word: WordTiming, pulse: Float) {
    if (pulse <= .02f || word.endOffset <= word.startOffset) return
    val first = layout.getBoundingBox(word.startOffset.coerceIn(0, layout.layoutInput.text.length-1))
    val last = layout.getBoundingBox((word.endOffset-1).coerceIn(0, layout.layoutInput.text.length-1))
    val left = minOf(first.left,last.left)-2.dp.toPx()
    val right = maxOf(first.right,last.right)+2.dp.toPx()
    val top = minOf(first.top,last.top)-2.dp.toPx()
    val bottom = maxOf(first.bottom,last.bottom)+2.dp.toPx()
    val pivot = Offset((left+right)*.5f,(top+bottom)*.5f)
    val liftPx = 1.5.dp.toPx()*pulse
    withTransform({
        scale(1f + .025f*pulse, 1f + .025f*pulse, pivot)
        translate(top=-liftPx)
    }) {
        clipRect(left,top,right,bottom) {
            drawText(layout, color=Color.White, shadow=androidx.compose.ui.graphics.Shadow(
                Color.White.copy(alpha=.30f*pulse), Offset.Zero, 3.dp.toPx()))
        }
    }
}
