package com.sonora.ui.nowplaying

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.sonora.ui.MiniPlayerPull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal fun playerFade(progress: Float, start: Float, end: Float): Float {
    val fraction = ((progress - start) / (end - start)).coerceIn(0f, 1f)
    return fraction * fraction * (3f - 2f * fraction)
}

@Composable
internal fun rememberPlayerMotion(initiallyOpen: Boolean, show: (Boolean) -> Unit): PlayerSheetMotion {
    val scope = rememberCoroutineScope()
    val currentShow by rememberUpdatedState(show)
    val reduced = com.sonora.ui.theme.LocalReducedEffects.current
    val density = LocalDensity.current
    return remember(scope) { PlayerSheetMotion(scope, initiallyOpen) { currentShow(it) } }.also {
        it.reduced = reduced
        it.miniInset = with(density) { 8.dp.toPx() }
        it.flingThreshold = with(density) { 400.dp.toPx() }
    }
}

@Stable
internal class PlayerSheetMotion(
    private val scope: CoroutineScope,
    initiallyOpen: Boolean,
    private val show: (Boolean) -> Unit,
) : MiniPlayerPull {
    var miniCover by mutableStateOf(Rect.Zero)
    var reduced = false
    var height by mutableFloatStateOf(1f)
    var miniInset by mutableFloatStateOf(0f)
    var flingThreshold = 1200f
    val travel: Float get() = (miniCover.top - miniInset).takeIf { it > 0f && it <= height } ?: height
    var progress by mutableFloatStateOf(if (initiallyOpen) 1f else 0f)
        private set
    var dragging by mutableStateOf(false)
        private set
    private var animation: Job? = null
    private var startProgress = progress
    private var target = progress

    fun open() = settle(1f)
    fun close() = settle(0f)

    private fun hold() {
        animation?.cancel()
        startProgress = progress
        dragging = true
    }

    fun catchAnimation(): Boolean {
        if (animation?.isActive != true) return false
        hold()
        return true
    }

    override fun drag(delta: Float) { dragPlayer(delta) }

    fun dragPlayer(delta: Float): Float {
        val before = progress
        val span = travel
        val next = (before - delta / span).coerceIn(0f, 1f)
        if (next == before) return 0f
        if (!dragging) {
            hold()
            if (before == 0f) show(true)
        }
        progress = next
        return (before - next) * span
    }

    override fun release(velocity: Float) {
        if (!dragging) return
        val destination = if (progress == startProgress) target else {
            playerReleaseDestination(progress, velocity, startProgress, flingThreshold)
        }
        settle(destination, initialVelocity = -velocity / travel)
    }

    override fun cancel() {
        if (dragging) settle(target)
    }

    private fun settle(to: Float, initialVelocity: Float = 0f) {
        if (!dragging && target == to && (animation?.isActive == true || progress == to)) return
        val start = progress
        val opening = !dragging && start == 0f && to == 1f
        animation?.cancel()
        dragging = false
        target = to
        if (start == to) {
            show(to == 1f)
            return
        }
        if (opening) show(true)
        animation = scope.launch {
            if (opening && !reduced) withFrameNanos { }
            AnimationState(start, initialVelocity.coerceIn(-8f, 8f)).animateTo(
                targetValue = to,
                animationSpec = if (reduced) tween(115) else spring(
                    dampingRatio = 1f, stiffness = 320f, visibilityThreshold = .5f / travel,
                ),
            ) {
                progress = value.coerceIn(0f, 1f)
                if (progress == to) cancelAnimation()
            }
            progress = to
            if (to == 0f) show(false)
        }
    }
}

/**
 * Release destination for a drag of the player sheet: strong flings win over
 * distance; otherwise the drag must cross the settle threshold for its
 * starting side. Pure so the decision is unit-testable.
 */
internal fun playerReleaseDestination(
    progress: Float,
    velocity: Float,
    startProgress: Float,
    flingThreshold: Float = 1200f,
): Float = when {
    velocity > flingThreshold -> 0f
    velocity < -flingThreshold -> 1f
    startProgress == 1f -> if (progress < .72f) 0f else 1f
    startProgress == 0f -> if (progress > .25f) 1f else 0f
    else -> if (progress >= .5f) 1f else 0f
}
