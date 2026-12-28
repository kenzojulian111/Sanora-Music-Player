package com.sonora.ui.theme

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState

object SonoraMotion {
    const val Micro = 150
    const val Tab = 220
    const val Detail = 320
    const val Player = 400
    const val Ambient = 560
    const val Skip = 280
    const val Glow = 350
    const val Stagger = 28
    val FluidDecelerate = CubicBezierEasing(.22f, 1f, .36f, 1f)
    val EmphasizedInOut = CubicBezierEasing(.2f, 0f, 0f, 1f)
    val QuickExit = CubicBezierEasing(.4f, 0f, 1f, 1f)
    val TactilePress = springMicro<Float>()
    val GlassGlide = springSpatial<Float>()
    val SheetSettle = springFluid<Float>()

    /** Tap, starburst, seekbar, sliding lens. */
    fun <T> springMicro() = spring<T>(dampingRatio = .74f, stiffness = Spring.StiffnessMediumLow)

    /** Shared element, drag, scroll-bar. */
    fun <T> springSpatial() = spring<T>(dampingRatio = .84f, stiffness = Spring.StiffnessMediumLow)

    /** Lyric cascade, artwork breath, sheet. */
    fun <T> springFluid() = spring<T>(dampingRatio = .88f, stiffness = Spring.StiffnessMedium)

    /** Platter coast-stop, gauge sweep. */
    fun <T> springVinyl(): AnimationSpec<T> = spring(dampingRatio = 0.96f, stiffness = 120f)

    fun <T> tweenFastExit(): AnimationSpec<T> = tween(MotionTokens.QUICK_MS, easing = QuickExit)

    fun <T> tweenAmbient(): AnimationSpec<T> = tween(24_000, easing = LinearEasing)
}

internal fun tabDirection(initial: Int, target: Int) = target.compareTo(initial)
internal fun reduceMotion(scale: Float) = scale == 0f
internal fun loopEnabled(playing: Boolean, resumed: Boolean, reduced: Boolean, active: Boolean = true) =
    playing && resumed && active && !reduced
internal fun motionDuration(ms: Int, reduced: Boolean) = if (reduced) 0 else ms
internal fun entranceFraction(ms: Float, delay: Int, duration: Int, reduced: Boolean) =
    if (reduced || duration <= 0) 1f else ((ms - delay) / duration).coerceIn(0f, 1f)

// MainActivity installs the live Settings.Global.ANIMATOR_DURATION_SCALE observer once.
@Composable internal fun rememberReduceMotionEnabled() = LocalReducedMotion.current || SonoraAppMotion.systemAnimationsDisabled
internal val LocalCatalogPlaying = compositionLocalOf { false }
internal val LocalMotionActive = compositionLocalOf { true }
internal val LocalActiveTrack = compositionLocalOf<String?> { null }

@Composable
internal fun rememberLoopEnabled(playing: Boolean = LocalCatalogPlaying.current): Boolean {
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    return loopEnabled(playing, state.isAtLeast(Lifecycle.State.RESUMED), rememberReduceMotionEnabled(), LocalMotionActive.current)
}

// The clickable owns all gesture arbitration, including cancellation on scroll.
@Composable
internal fun Modifier.sonoraPressScale(source: MutableInteractionSource, pressedScale: Float = .96f): Modifier {
    val pressed by source.collectIsPressedAsState()
    if (rememberReduceMotionEnabled()) return this
    val scale by animateFloatAsState(if (pressed) pressedScale else 1f, SonoraMotion.TactilePress, label = "press")
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

@Composable
internal fun MiniEqualizer(modifier: Modifier = Modifier, playing: Boolean = LocalCatalogPlaying.current) {
    val rhythm = if (rememberLoopEnabled(playing)) rememberInfiniteTransition(label = "active track") else null
    Row(modifier.background(Color.Black.copy(.56f), CircleShape).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        repeat(3) { i ->
            val level = rhythm?.animateFloat(.25f, 1f, infiniteRepeatable(
                tween(420 + i * 95, easing = FastOutSlowInEasing), RepeatMode.Reverse,
                initialStartOffset = StartOffset(i * 160, StartOffsetType.FastForward),
            ), label = "level")
            Spacer(Modifier.size(2.dp, 12.dp).graphicsLayer {
                transformOrigin = TransformOrigin(.5f, 1f)
                scaleY = level?.value ?: .25f
            }.background(SonoraTokens.Accent, CircleShape))
        }
    }
}

// One clock per destination. Recycling a row never starts a new animation.
@Composable
internal fun rememberDetailEntrance(ready: Boolean = true): DetailEntrance {
    val reduced = rememberReduceMotionEnabled()
    var started by rememberSaveable { mutableStateOf(false) }
    val end = SonoraMotion.Glow.toFloat()
    val clock = remember { Animatable(if (started || reduced) end else 0f) }
    // A refresh that briefly empties the list must not cancel a running entrance.
    val run = started || ready || reduced
    LaunchedEffect(run, reduced) {
        if (!run) return@LaunchedEffect
        started = true
        if (reduced) clock.snapTo(end)
        else if (clock.value < end) clock.animateTo(end, tween(SonoraMotion.Glow, easing = LinearEasing))
    }
    return remember(clock, reduced) { DetailEntrance(clock.asState(), reduced) }
}

internal class DetailEntrance(private val clock: State<Float>, private val reduced: Boolean) {
    private fun fraction(delay: Int, duration: Int) = SonoraMotion.FluidDecelerate.transform(
        entranceFraction(clock.value, delay, duration, reduced))
    val cover = Modifier.graphicsLayer {
        alpha = fraction(0, SonoraMotion.Detail)
        scaleX = .95f + .05f * alpha
        scaleY = scaleX
    }
    val rows = List(6) { index ->
        if (reduced) Modifier else Modifier.graphicsLayer {
            alpha = fraction(index * SonoraMotion.Stagger, 200)
            translationY = (1f - alpha) * 8.dp.toPx()
        }
    }
}
