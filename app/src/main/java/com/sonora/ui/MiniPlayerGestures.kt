package com.sonora.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val TRACK_SWIPE_THRESHOLD = 72.dp

interface MiniPlayerPull {
    fun drag(delta: Float)

    fun release(velocity: Float)

    fun cancel()
}

@Composable
internal fun Modifier.miniPlayerGestures(
    onNext: () -> Unit,
    onPrevious: () -> Unit,
): Modifier {
    val currentOnNext by rememberUpdatedState(onNext)
    val currentOnPrevious by rememberUpdatedState(onPrevious)
    val scope = rememberCoroutineScope()
    var shift by remember { mutableFloatStateOf(0f) }
    var settle by remember { mutableStateOf<Job?>(null) }
    return pointerInput(Unit) {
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
                // The vertical axis belongs to Modifier.draggable on MiniPlayerBar.
                if (abs(moved.x) < abs(moved.y)) return@awaitEachGesture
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

