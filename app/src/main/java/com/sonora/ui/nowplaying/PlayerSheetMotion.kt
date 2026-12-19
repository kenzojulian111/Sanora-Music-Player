package com.sonora.ui.nowplaying

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect
import com.sonora.ui.MiniPlayerPull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

@Composable
internal fun rememberPlayerMotion(initiallyOpen: Boolean, show: (Boolean) -> Unit): PlayerSheetMotion {
    val scope = rememberCoroutineScope()
    val currentShow by rememberUpdatedState(show)
    val reduced = com.sonora.ui.theme.LocalReducedEffects.current
    val expandProgress = remember { Animatable(if (initiallyOpen) 1f else 0f) }
    return remember(scope, expandProgress) { PlayerSheetMotion(scope, expandProgress, initiallyOpen) { currentShow(it) } }
        .also { it.reduced = reduced }
}

/** One normalized sheet position. `expandProgress.value` is read by render layers and gestures. */
@Stable
internal class PlayerSheetMotion(
    private val scope: CoroutineScope,
    val expandProgress: Animatable<Float, *>,
    initiallyOpen: Boolean,
    private val show: (Boolean) -> Unit,
) : MiniPlayerPull {
    var miniCover by mutableStateOf(Rect.Zero)
    var reduced = false
    var height = 1f
    var dragging by mutableStateOf(false)
        private set
    private var animation: Job? = null
    private val dragValues = Channel<Float>(Channel.CONFLATED)
    private var dragWorker: Job? = null
    private var dragValue = if (initiallyOpen) 1f else 0f
    private var dragFromExpanded = initiallyOpen
    private var target = dragValue

    val isSettledExpanded: Boolean get() = target == 1f && !dragging

    fun open() = settle(1f)
    fun close() = settle(0f)

    override fun drag(delta: Float) { move(delta, fromMini = true) }

    fun dragPlayer(delta: Float): Float = move(delta, fromMini = false)

    private fun move(delta: Float, fromMini: Boolean): Float {
        if (!dragging) {
            animation?.cancel()
            dragWorker?.cancel()
            dragWorker = scope.launch { for (value in dragValues) expandProgress.snapTo(value) }
            dragValue = expandProgress.value
            dragFromExpanded = dragValue >= .5f
            dragging = true
            if (fromMini) show(true)
        }
        val before = dragValue
        dragValue = (before - delta / height.coerceAtLeast(1f)).coerceIn(0f, 1f)
        dragValues.trySend(dragValue)
        return (before - dragValue) * height
    }

    override fun release(velocity: Float) {
        if (!dragging) return
        val destination = playerReleaseDestination(dragValue, velocity, dragFromExpanded)
        settle(destination, initialVelocity = -velocity / height.coerceAtLeast(1f))
    }

    override fun cancel() {
        if (dragging) settle(if (dragFromExpanded) 1f else 0f)
    }

    private fun settle(to: Float, initialVelocity: Float = 0f) {
        if (!dragging && target == to && (animation?.isActive == true || dragValue == to)) return
        val start = if (dragging) dragValue else expandProgress.value
        animation?.cancel()
        dragWorker?.cancel()
        dragWorker = null
        dragging = false
        target = to
        dragValue = start
        if (to == 1f) show(true)
        animation = scope.launch {
            expandProgress.snapTo(start)
            if (reduced) expandProgress.animateTo(to, animationSpec = tween(115))
            else expandProgress.animateTo(
                to,
                animationSpec = spring(dampingRatio = .80f, stiffness = 380f),
                initialVelocity = initialVelocity.coerceIn(-8f, 8f),
            )
            if (to == 0f) show(false)
        }
    }
}

/**
 * Release destination for a drag of the player sheet: strong flings win over
 * distance; otherwise the drag must cross the settle threshold for its
 * starting side. Pure so the decision is unit-testable.
 */
internal fun playerReleaseDestination(progress: Float, velocity: Float, fromExpanded: Boolean): Float = when {
    velocity > 1200f -> 0f
    velocity < -1200f -> 1f
    fromExpanded -> if (progress < .72f) 0f else 1f
    else -> if (progress > .25f) 1f else 0f
}
