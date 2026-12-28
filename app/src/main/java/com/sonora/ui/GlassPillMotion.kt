package com.sonora.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

private val travel = spring<Float>(.78f, Spring.StiffnessMediumLow, visibilityThreshold = .001f)

/** Position is in logical tab widths. Drawing handles RTL, resizing and the physical edge clamp. */
@Stable
internal class GlassPillMotion(private val scope: CoroutineScope, initialIndex: Int) {
    var position by mutableFloatStateOf(initialIndex.toFloat())
        private set
    var stretch by mutableFloatStateOf(0f)
        private set
    var isFlat by mutableStateOf(true)
        private set
    var index = initialIndex
        private set
    var reduceMotion = false
    private var dragging = false
    private var velocity = 0f
    private var flight: Job? = null

    fun animateTo(next: Int) {
        if (reduceMotion) snapTo(next)
        else if (next != index || dragging) settle(next)
    }

    fun snapTo(target: Int) {
        flight?.cancel()
        dragging = false
        index = target
        position = target.toFloat()
        land()
    }

    private fun land() {
        velocity = 0f
        stretch = 0f
        isFlat = true
    }

    fun startDrag() {
        flight?.cancel()
        dragging = true
        velocity = 0f
        isFlat = reduceMotion
        stretch = if (reduceMotion) 0f else .025f
    }

    fun dragTo(position: Float) {
        if (dragging && position.isFinite()) this.position = position
    }

    fun release(next: Int) {
        if (!dragging) return
        if (reduceMotion) snapTo(next) else settle(next)
    }

    private fun settle(next: Int) {
        flight?.cancel()
        dragging = false
        index = next
        isFlat = false
        // Interruptions retain the rendered position and speed. No history or per-frame lists.
        flight = scope.launch {
            animate(position, next.toFloat(), initialVelocity = velocity, animationSpec = travel) { x, speed ->
                position = x
                velocity = speed
                stretch = (abs(speed) * .004f).coerceAtMost(.055f)
            }
            position = next.toFloat()
            land()
        }
    }
}

