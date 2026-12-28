package com.sonora.ui

import com.sonora.ui.theme.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.sonora.ui.theme.rememberReduceMotionEnabled
import com.sonora.ui.theme.MotionTokens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

internal fun skipTarget(current: Float, target: Float): Float =
    current.toInt() + if (current < target) 2f else 1f

internal class SkipMotion(private val scope: CoroutineScope) {
    private val cycles = Animatable(0f)
    private var target = 0f
    private var animation: Job? = null
    val progress = cycles.asState()

    fun tap() {
        val next = skipTarget(cycles.value, target)
        if (target == next) return
        target = next
        animation?.cancel()
        animation = scope.launch {
            cycles.animateTo(next, tween(MotionTokens.SKIP_MS, easing = LinearEasing))
        }
    }
}

@Composable
internal fun rememberSkipMotion(symbol: Symbol): SkipMotion? {
    if (symbol != Symbol.Next && symbol != Symbol.Previous) return null
    if (rememberReduceMotionEnabled() || !LocalLifecycleOwner.current.lifecycle.currentStateAsState().value
            .isAtLeast(Lifecycle.State.RESUMED)) return null
    val scope = rememberCoroutineScope()
    return remember(symbol, scope) { SkipMotion(scope) }
}

@Composable
internal fun SkipButton(
    symbol: Symbol, onClick: () -> Unit, iconSize: Dp, modifier: Modifier = Modifier,
    label: String = if (symbol == Symbol.Next) "Next track" else "Previous track",
    enabled: Boolean = true, colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
) {
    val motion = rememberSkipMotion(symbol)
    val press = remember { MutableInteractionSource() }
    IconButton({ motion?.tap(); onClick() }, modifier.sonoraPressScale(press).semantics { contentDescription = label }, enabled, colors, interactionSource = press) {
        TransportGlyph(symbol, Modifier.size(iconSize), motion?.progress)
    }
}

@Composable
internal fun TransportGlyph(symbol: Symbol, modifier: Modifier, cycles: State<Float>? = null) {
    val color = LocalContentColor.current
    val path = remember { Path() }
    val morph = if (symbol == Symbol.Play || symbol == Symbol.Pause) animateFloatAsState(
        if (symbol == Symbol.Pause) 1f else 0f,
        if (rememberReduceMotionEnabled()) snap() else MotionTokens.TransportMorph,
        label = "transport morph",
    ) else null
    Canvas(modifier.size(24.dp)) {
        val width = size.width
        val height = size.height
        path.rewind()
        if (morph != null) {
            val phase = morph.value
            val mix = phase.coerceIn(0f, 1f)
            fun panel(left: Float, right: Float, topLeft: Float, topRight: Float) {
                path.moveTo(left * width, topLeft * height)
                path.lineTo(right * width, topRight * height)
                path.lineTo(right * width, (1f - topRight) * height)
                path.lineTo(left * width, (1f - topLeft) * height)
                path.close()
            }
            if (mix == 0f) panel(.30f, .80f, .20f, .50f) else {
                val join = lerp(.35f, .20f, mix)
                panel(lerp(.30f, .24f, mix), lerp(.55f, .41f, mix), .20f, join)
                panel(lerp(.55f, .59f, mix), lerp(.80f, .76f, mix), join, lerp(.50f, .20f, mix))
            }
            scale(1f + abs(phase - mix)) { drawPath(path, color) }
        } else {
            val phase = (cycles?.value ?: 0f) % 1f
            val exit = playerSkipEase(phase / .35f)
            val enter = playerSkipEase((phase - .28f) / .62f)
            fun arrow(left: Float, amount: Float) {
                if (amount <= 0f) return
                path.moveTo(left * width, (.5f - .3f * amount) * height)
                path.lineTo((left + .5f * amount) * width, height * .5f)
                path.lineTo(left * width, (.5f + .3f * amount) * height)
                path.close()
            }
            arrow(.22f + .54f * exit, 1f - exit)
            arrow(.04f + .18f * enter, enter)
            scale(if (symbol == Symbol.Previous) -1f else 1f, 1f) {
                drawPath(path, color)
                drawLine(color, Offset(.78f * width, .2f * height), Offset(.78f * width, .8f * height), 2.dp.toPx())
            }
        }
    }
}

internal fun playerSkipEase(progress: Float): Float {
    val amount = progress.coerceIn(0f, 1f)
    return amount * amount * (3f - 2f * amount)
}

@Composable
internal fun PlayPauseGlyph(playing: Boolean, modifier: Modifier = Modifier) {
    if (rememberReduceMotionEnabled()) {
        Glyph(if (playing) Symbol.Pause else Symbol.Play, modifier.size(24.dp))
        return
    }
    AnimatedContent(playing, modifier.size(24.dp), transitionSpec = {
        val spec = tween<Float>(SonoraMotion.Micro, easing = SonoraMotion.EmphasizedInOut)
        ((scaleIn(spec, .8f) + fadeIn(spec)) togetherWith (scaleOut(spec, .8f) + fadeOut(spec))).using(null)
    }, label = "play pause") { isPlaying ->
        Glyph(if (isPlaying) Symbol.Pause else Symbol.Play, Modifier.fillMaxSize())
    }
}

@Composable
internal fun PlayPauseButton(playing: Boolean, onToggle: () -> Unit, modifier: Modifier, icon: Dp) {
    val press = remember { MutableInteractionSource() }
    IconButton(onToggle, modifier.sonoraPressScale(press).semantics {
        contentDescription = if (playing) "Pause playback" else "Start playback"
    }, interactionSource = press) { PlayPauseGlyph(playing, Modifier.size(icon)) }
}
