package com.sonora.ui.nowplaying

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.sonora.ui.MiniPlayerPull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
internal fun rememberPlayerMotion(initiallyOpen: Boolean, show: (Boolean) -> Unit): PlayerSheetMotion {
    val scope = rememberCoroutineScope()
    val currentShow by rememberUpdatedState(show)
    val flick = with(LocalDensity.current) { 420.dp.toPx() }
    val reduced = com.sonora.ui.theme.LocalReducedEffects.current
    return remember(scope) { PlayerSheetMotion(scope, initiallyOpen) { currentShow(it) } }
        .also { it.flickSpeed = flick; it.reduced = reduced }
}

// One progress value for the sheet, controls and artwork. Downward velocity is positive.
@Stable
internal class PlayerSheetMotion(
    private val scope: CoroutineScope,
    initiallyOpen: Boolean,
    private val show: (Boolean) -> Unit,
) : MiniPlayerPull {
    var progress by mutableFloatStateOf(if (initiallyOpen) 1f else 0f)
        private set
    var miniCover by mutableStateOf(Rect.Zero)
    var reduced = false
    var height = 1f
    var flickSpeed = 0f
    private var animation: Job? = null
    private var target = progress
    private var fromMini = false
    var dragging = false
        private set

    fun open() = settle(1f)
    fun close() = settle(0f)

    override fun drag(delta: Float) {
        if (!dragging && delta >= 0f) return
        move(delta, mini = true)
    }

    fun dragPlayer(delta: Float): Float = move(delta, mini = false)

    private fun move(delta: Float, mini: Boolean): Float {
        if (!dragging) {
            animation?.cancel()
            dragging = true
            fromMini = mini
            if (mini) show(true)
        }
        val before = progress
        progress = (before - delta / height).coerceIn(0f, 1f)
        return (before - progress) * height
    }

    override fun release(velocity: Float) {
        if (!dragging) return
        val dismiss = if (fromMini) !shouldOpenPlayer(progress, velocity, flickSpeed)
            else shouldDismissPlayer(1f - progress, velocity / height)
        settle(if (dismiss) 0f else 1f, -velocity / height)
    }

    override fun cancel() {
        if (dragging) settle(if (fromMini) 0f else 1f)
    }

    private fun settle(to: Float, velocity: Float = 0f) {
        if (!dragging && target == to && (animation?.isActive == true || progress == to)) return
        animation?.cancel()
        dragging = false
        target = to
        if (to == 1f) show(true)
        val distance = to - progress
        val omega = if (abs(distance) * height > .5f) (velocity / distance).coerceIn(0f, 42f) else 0f
        val stiffness = maxOf(if (to == 1f) Spring.StiffnessMediumLow else 620f, omega * omega)
        animation = scope.launch {
            animate(progress, to, velocity.coerceIn(-6f, 6f),
                if (reduced) androidx.compose.animation.core.tween(115) else spring(dampingRatio = .9f, stiffness = stiffness, visibilityThreshold = .5f / height)) { value, _ ->
                progress = value.coerceIn(0f, 1f)
            }
            progress = to
            if (to == 0f) show(false)
        }
    }
}

internal fun shouldOpenPlayer(progress: Float, velocity: Float, flickSpeed: Float) =
    if (abs(velocity) >= flickSpeed) velocity < 0f && progress >= .02f else progress >= .32f

internal fun shouldDismissPlayer(fraction: Float, velocity: Float) =
 fraction >= .18f && velocity > -.7f || fraction >= .025f && velocity > 1f
