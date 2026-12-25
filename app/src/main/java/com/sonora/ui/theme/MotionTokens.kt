package com.sonora.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring

/**
 * Shared motion durations and easings (docs/SONORA-Motion-Design-Specification §3).
 * New animations should take their timing from here instead of inventing
 * per-component numbers; existing values already inside these ranges stay.
 */
object MotionTokens {
    const val INSTANT_MS = 80
    const val MICRO_MS = 120
    const val QUICK_MS = 160
    const val STANDARD_MS = 220
    const val EMPHASIZED_MS = 320
    const val SPATIAL_MS = 420
    const val CINEMATIC_MS = 560
    const val SKIP_MS = 600

    val TransportMorph = spring<Float>(dampingRatio = .68f, stiffness = 170f)
    val GlassPress = spring<Float>(dampingRatio = .65f, stiffness = 620f)
    val GlassRebound = spring<Float>(dampingRatio = .55f, stiffness = 460f)
    val PlatterStart = spring<Float>(dampingRatio = .72f, stiffness = 260f)
    val PlatterStop = spring<Float>(dampingRatio = .55f, stiffness = 260f)
    val PlatterImpulse = spring<Float>(dampingRatio = .55f, stiffness = 180f)

    /** Stronger acceleration/deceleration for hero and major layout transitions. */
    val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** Fast start, gentle stop — entering surfaces and incoming content. */
    val Decelerate = CubicBezierEasing(0f, 0f, 0.2f, 1f)

    /** Gentle start, fast finish — exiting surfaces. */
    val Accelerate = CubicBezierEasing(0.3f, 0f, 1f, 1f)
}
