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
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val TRACK_SWIPE_THRESHOLD = 72.dp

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
    val scope = rememberCoroutineScope()
    var shift by remember { mutableFloatStateOf(0f) }
    var settle by remember { mutableStateOf<Job?>(null) }
    return pointerInput(pull) {
        val trackThreshold = TRACK_SWIPE_THRESHOLD.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val pointer = down.id
            var start: PointerInputChange? = null
            while (start == null) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == pointer }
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
            shift = 0f
            var dragged = slopped.position.x - down.position.x
            var verticalTravel = abs(slopped.position.y - down.position.y)
            val finished = drag(pointer) { change ->
                verticalTravel = maxOf(verticalTravel, abs(change.position.y - down.position.y))
                dragged += change.positionChange().x
                shift = (dragged / trackThreshold).coerceIn(-1f, 1f) * 10.dp.toPx()
                change.consume()
            }
            settle = scope.launch {
                animate(shift, 0f, animationSpec = sheetSpring) { value, _ -> shift = value }
            }
            if (!finished || abs(dragged) < verticalTravel * 1.5f) return@awaitEachGesture
            when {
                dragged <= -trackThreshold -> currentOnNext()
                dragged >= trackThreshold -> currentOnPrevious()
            }
        }
    }.graphicsLayer { translationX = shift }
}

