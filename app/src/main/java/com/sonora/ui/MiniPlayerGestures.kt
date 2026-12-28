package com.sonora.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.unit.dp
import com.sonora.ui.nowplaying.PlayerSheetMotion
import com.sonora.ui.theme.LocalReducedEffects
import com.sonora.ui.theme.SonoraMotion
import com.sonora.ui.theme.rememberReduceMotionEnabled
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val TRACK_SWIPE_FRACTION = .27f

internal enum class TrackSwipe { Previous, Next, Cancel }

internal fun trackSwipe(dx: Float, vertical: Float, width: Int, finished: Boolean): TrackSwipe {
    if (!finished || width <= 0 || !dx.isFinite() || !vertical.isFinite() ||
        abs(dx) < abs(vertical) * 1.5f || abs(dx) < width * TRACK_SWIPE_FRACTION) return TrackSwipe.Cancel
    return if (dx < 0f) TrackSwipe.Next else TrackSwipe.Previous
}

interface MiniPlayerPull {
    fun drag(delta: Float)

    fun release(velocity: Float)

    fun cancel()
}

private suspend fun AwaitPointerEventScope.followPlayer(
    pull: MiniPlayerPull,
    down: PointerInputChange,
    start: PointerInputChange,
) {
    val tracker = VelocityTracker()
    tracker.addPointerInputChange(down)
    var lastMove = start.uptimeMillis
    var released = false
    try {
        if (start !== down) {
            tracker.addPointerInputChange(start)
            pull.drag(start.position.y - down.position.y)
        }
        start.consume()
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: return
            if (change.isConsumed) return
            val delta = change.positionChange().y
            tracker.addPointerInputChange(change)
            change.consume()
            if (delta != 0f) {
                pull.drag(delta)
                lastMove = change.uptimeMillis
            }
            if (!change.pressed) {
                val speed = if (change.uptimeMillis - lastMove > 80L) 0f else tracker.calculateVelocity().y
                val limit = viewConfiguration.maximumFlingVelocity
                released = true
                pull.release(speed.coerceIn(-limit, limit))
                return
            }
        }
    } finally {
        if (!released) pull.cancel()
    }
}

@Composable
internal fun Modifier.playerSheetGestures(motion: PlayerSheetMotion, canPullDown: () -> Boolean = { false }): Modifier {
    val currentCanPullDown by rememberUpdatedState(canPullDown)
    return pointerInput(motion) {
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Initial)
            if (motion.catchAnimation()) {
                followPlayer(motion, down, down)
                return@awaitEachGesture
            }
            if (!currentCanPullDown()) return@awaitEachGesture
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                    ?: return@awaitEachGesture
                if (!change.pressed || change.isConsumed) return@awaitEachGesture
                val moved = change.position - down.position
                if (moved.getDistance() < viewConfiguration.touchSlop) continue
                if (moved.y > abs(moved.x)) followPlayer(motion, down, change)
                return@awaitEachGesture
            }
        }
    }
}

@Composable
internal fun Modifier.miniPlayerGestures(
    pull: MiniPlayerPull,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
): Modifier {
    val currentOnNext by rememberUpdatedState(onNext)
    val currentOnPrevious by rememberUpdatedState(onPrevious)
    val reduced by rememberUpdatedState(LocalReducedEffects.current || rememberReduceMotionEnabled())
    val scope = rememberCoroutineScope()
    var shift by remember { mutableFloatStateOf(0f) }
    var settle by remember { mutableStateOf<Job?>(null) }
    return pointerInput(pull) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val width = size.width.coerceAtLeast(1)
            val pointer = down.id
            var start: PointerInputChange? = null
            while (start == null) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == pointer }
                    ?: return@awaitEachGesture
                if (!change.pressed || change.isConsumed) return@awaitEachGesture
                val moved = change.position - down.position
                if (moved.getDistance() < viewConfiguration.touchSlop) continue
                if (abs(moved.x) < abs(moved.y)) {
                    if (moved.y < 0f) followPlayer(pull, down, change) else change.consume()
                    return@awaitEachGesture
                }
                change.consume()
                start = change
            }
            val slopped = start

            settle?.cancel()
            var dragged = slopped.position.x - down.position.x
            var verticalTravel = abs(slopped.position.y - down.position.y)
            val threshold = width * TRACK_SWIPE_FRACTION
            shift = (dragged / threshold).coerceIn(-1f, 1f)
            // Stay on Initial after claiming touch slop. Switching to Main here would
            // observe our own consumed event and cancel the swipe before the next move.
            var finished = false
            while (!finished) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                if (change.id != pointer || change.isConsumed) break
                verticalTravel = maxOf(verticalTravel, abs(change.position.y - down.position.y))
                dragged = change.position.x - down.position.x
                shift = (dragged / threshold).coerceIn(-1f, 1f)
                finished = !change.pressed
                change.consume()
            }
            if (reduced) shift = 0f else settle = scope.launch {
                animate(shift, 0f, animationSpec = SonoraMotion.GlassGlide) { value, _ -> shift = value }
            }
            when (trackSwipe(dragged, verticalTravel, width, finished)) {
                TrackSwipe.Next -> currentOnNext()
                TrackSwipe.Previous -> currentOnPrevious()
                TrackSwipe.Cancel -> Unit
            }
        }
    }.graphicsLayer {
        val fraction = if (reduced) 0f else shift.coerceIn(-1f, 1f)
        translationX = fraction * minOf(size.width * .065f, 16.dp.toPx())
        alpha = 1f - .24f * abs(fraction)
    }
}

