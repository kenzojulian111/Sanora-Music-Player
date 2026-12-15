package com.sonora.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.*
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val TRACK_SWIPE_THRESHOLD = 72.dp

private const val PULL_BIAS = 1.5f

private val PULL_LIFT_EASE = 72.dp

private const val PULL_LIFT_RATE = 0.5f

private fun pullLift(pulled: Float, ease: Float): Float =
    if (pulled <= 0f || ease <= 0f) {
        0f
    } else {
        PULL_LIFT_RATE * 2f * ease * (sqrt(1f + pulled / ease) - 1f)
    }

interface MiniPlayerPull {
    fun drag(delta: Float)

    fun release(velocity: Float)

    fun cancel()
}

@Composable
internal fun Modifier.miniPlayerGestures(
    pull: MiniPlayerPull?,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
): Modifier {
    val currentPull by rememberUpdatedState(pull)
    val currentOnNext by rememberUpdatedState(onNext)
    val currentOnPrevious by rememberUpdatedState(onPrevious)
    val scope = rememberCoroutineScope()
    var lift by remember { mutableFloatStateOf(0f) }
    var shift by remember { mutableFloatStateOf(0f) }
    var settle by remember { mutableStateOf<Job?>(null) }
    return pointerInput(Unit) {
        val trackThreshold = TRACK_SWIPE_THRESHOLD.toPx()
        val liftEase = PULL_LIFT_EASE.toPx()
        val maxVelocity = viewConfiguration.maximumFlingVelocity
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val pointer = down.id
            var start: PointerInputChange? = null
            var vertical = false
            while (start == null) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == pointer }
                    ?: return@awaitEachGesture
                if (!change.pressed || change.isConsumed) return@awaitEachGesture
                val moved = change.position - down.position
                if (moved.getDistance() < viewConfiguration.touchSlop) continue
                vertical = moved.y < 0f && abs(moved.x) < -moved.y * PULL_BIAS
                if (!vertical && abs(moved.x) < abs(moved.y)) return@awaitEachGesture
                if (vertical && currentPull == null) return@awaitEachGesture
                change.consume()
                start = change
            }
            val slopped = start

            settle?.cancel()
            lift = 0f
            shift = 0f
            if (!vertical) {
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
                if (!finished || abs(dragged) < verticalTravel * PULL_BIAS) return@awaitEachGesture
                when {
                    dragged <= -trackThreshold -> currentOnNext()
                    dragged >= trackThreshold -> currentOnPrevious()
                }
                return@awaitEachGesture
            }

            val target = currentPull ?: return@awaitEachGesture
            val tracker = VelocityTracker()
            tracker.addPointerInputChange(down)
            tracker.addPointerInputChange(slopped)
            var lastMove = slopped.uptimeMillis
            var pulled = down.position.y - slopped.position.y
            target.drag(-pulled)
            val finished = try {
                drag(pointer) { change ->
                    val delta = change.positionChange().y
                    change.consume()
                    lastMove = change.uptimeMillis
                    tracker.addPointerInputChange(change)
                    pulled -= delta
                    target.drag(delta)
                    lift = pullLift(pulled, liftEase)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                target.cancel()
                throw cancelled
            }
            if (finished) {
                // A hold before lifting must not reuse the last fast movement as a fling.
                val held = currentEvent.changes.any { it.id == pointer && it.uptimeMillis - lastMove > 80L }
                target.release(if (held) 0f else tracker.calculateVelocity().y.coerceIn(-maxVelocity, maxVelocity))
            } else target.cancel()
            val from = lift
            settle = scope.launch {
                animate(
                    initialValue = from,
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = 0.65f,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                ) { value, _ -> lift = value }
            }
        }
    }.graphicsLayer { translationY = -lift; translationX = shift }
}