package com.sonora.ui.theme

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween

/**
 * Canonical motion factories (DESIGN.md §8). Springs are generic so call
 * sites stay typed; durations/easings reuse [MotionTokens] ranges.
 */
object SonoraMotion {
    /** Tap, starburst, seekbar, sliding lens. */
    fun <T> springMicro(): AnimationSpec<T> = spring(dampingRatio = 0.72f, stiffness = 600f)

    /** Shared element, drag, scroll-bar. */
    fun <T> springSpatial(): AnimationSpec<T> = spring(dampingRatio = 0.80f, stiffness = 380f)

    /** Lyric cascade, artwork breath, sheet. */
    fun <T> springFluid(): AnimationSpec<T> = spring(dampingRatio = 0.88f, stiffness = 240f)

    /** Platter coast-stop, gauge sweep. */
    fun <T> springVinyl(): AnimationSpec<T> = spring(dampingRatio = 0.96f, stiffness = 120f)

    fun <T> tweenFastExit(): AnimationSpec<T> = tween(MotionTokens.QUICK_MS, easing = FastOutLinearInEasing)

    fun <T> tweenAmbient(): AnimationSpec<T> = tween(24_000, easing = LinearEasing)
}
