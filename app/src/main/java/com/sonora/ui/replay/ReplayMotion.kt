package com.sonora.ui.replay

import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToLong

// Only the deck advances this clock. Holds and lifecycle pauses freeze the
// stagger delays and springs in place without accumulating wall-clock time.
internal class ReplayTimeline(val reveal: Boolean) {
    val frames = BroadcastFrameClock()
    val seconds = mutableFloatStateOf(0f)
    private var elapsed = 0L

    fun advance(deltaNanos: Long) {
        elapsed += deltaNanos
        seconds.floatValue = elapsed / 1e9f
        if (frames.hasAwaiters) frames.sendFrame(elapsed)
    }

    suspend fun awaitStart(delayMs: Long) {
        while (elapsed < delayMs * 1_000_000L) withFrameNanos { }
    }
}

internal fun shouldReveal(isActive: Boolean, reduceMotion: Boolean) = isActive && !reduceMotion

@Composable
internal fun KineticRevealText(
    lines: List<String>, triggerKey: Any, isActive: Boolean,
    baseDelayMs: Long = 0L, staggerMs: Long = 120L, textStyle: TextStyle,
    reduceMotion: Boolean, timeline: ReplayTimeline, modifier: Modifier = Modifier,
    firstTilt: Float = -6f,
) {
    val rise = with(LocalDensity.current) { 28.dp.toPx() }
    val reveal = shouldReveal(isActive, reduceMotion) && timeline.reveal
    val style = LocalTextStyle.current.merge(textStyle).copy(textAlign = TextAlign.Center)
    val fit = remember(style.fontSize) {
        TextAutoSize.StepBased(minFontSize = style.fontSize * .45f, maxFontSize = style.fontSize, stepSize = .5.sp)
    }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        lines.forEachIndexed { index, line ->
            val tilt = if (index % 2 == 0) firstTilt else -firstTilt
            val layer = if (!reveal) Modifier else key(timeline, triggerKey, index) {
                val scale = remember { Animatable(.4f) }
                val opacity = remember { Animatable(0f) }
                val y = remember { Animatable(rise) }
                val rotation = remember { Animatable(tilt) }
                LaunchedEffect(Unit) {
                    withContext(timeline.frames) {
                        timeline.awaitStart(baseDelayMs + index * staggerMs)
                        launch { scale.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessLow)) }
                        launch { opacity.animateTo(1f, tween(300)) }
                        launch { y.animateTo(0f, tween(400, easing = FastOutSlowInEasing)) }
                        rotation.animateTo(0f, spring(dampingRatio = .6f))
                    }
                }
                Modifier.graphicsLayer {
                    clip = false
                    scaleX = scale.value
                    scaleY = scaleX
                    alpha = opacity.value
                    translationY = y.value
                    rotationZ = rotation.value
                }
            }
            BasicText(line, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp).then(layer),
                style = style, maxLines = 1, softWrap = false, autoSize = fit)
        }
    }
}

internal fun replayNumberFormat(locale: Locale): NumberFormat =
    NumberFormat.getIntegerInstance(locale).apply { isGroupingUsed = true }

internal fun counterValue(target: Long, fraction: Float): Long {
    val end = target.coerceAtLeast(0L)
    if (fraction.isNaN() || fraction <= 0f) return 0L
    if (fraction >= 1f) return end
    return (end.toDouble() * fraction).roundToLong().coerceIn(0L, end)
}

internal fun TextStyle.counterStyle() = copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Black,
    textAlign = TextAlign.Center, color = Color.White)

private val RollEasing = CubicBezierEasing(.16f, 1f, .3f, 1f)

@Composable
internal fun AnimatedStatCounter(
    targetValue: Long?, isActive: Boolean, reduceMotion: Boolean, timeline: ReplayTimeline,
    accent: Color, modifier: Modifier = Modifier, delayMs: Long = 340L, textColor: Color = Color.White,
) {
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) { replayNumberFormat(locale) }
    val finalText = remember(format, targetValue) { targetValue?.let { format.format(it.coerceAtLeast(0L)) } ?: "—" }
    val reveal = shouldReveal(isActive, reduceMotion) && timeline.reveal && targetValue != null
    val progress = remember(timeline, targetValue, reveal) { Animatable(if (reveal) 0f else 1f) }
    val pop = remember(progress) { Animatable(if (reveal) .97f else 1f) }
    LaunchedEffect(progress) {
        if (!reveal) return@LaunchedEffect
        withContext(timeline.frames) {
            timeline.awaitStart(delayMs)
            progress.animateTo(1f, tween(1450, easing = RollEasing))
            pop.animateTo(1.03f, tween(100))
            pop.animateTo(1f, spring(.65f, Spring.StiffnessMediumLow))
        }
    }
    BoxWithConstraints(modifier.graphicsLayer { scaleX = pop.value; scaleY = scaleX }.drawWithCache {
        val bloom = Brush.radialGradient(listOf(accent.copy(.48f), Color.Transparent), radius = size.width * .5f)
        onDrawBehind { drawRect(bloom, alpha = .6f + .35f * progress.value) }
    }, contentAlignment = Alignment.Center) {
        // Fit the final localized width once, never refit as digits roll.
        val measure = rememberTextMeasurer()
        val base = LocalTextStyle.current.counterStyle().copy(fontSize = 100.sp, lineHeight = 110.sp, letterSpacing = (-3).sp)
        val style = remember(measure, base, finalText, constraints) {
            val size = measure.measure(finalText, style = base, softWrap = false).size
            val scale = minOf(constraints.maxWidth * .95f / size.width, constraints.maxHeight * .92f / size.height)
            base.copy(fontSize = base.fontSize * scale, lineHeight = base.lineHeight * scale, letterSpacing = base.letterSpacing * scale)
        }
        val number by remember(progress, targetValue) { derivedStateOf { counterValue(targetValue ?: 0L, progress.value) } }
        Text(if (reveal) format.format(number) else finalText, Modifier.fillMaxWidth(), style = style, color = textColor, maxLines = 1, softWrap = false)
    }
}
