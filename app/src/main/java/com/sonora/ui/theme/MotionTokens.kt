package com.sonora.ui.theme

import androidx.compose.animation.core.spring

/**
 * Shared motion durations and easings (docs/SONORA-Motion-Design-Specification §3).
 * New animations should take their timing from here instead of inventing
 * per-component numbers; existing values already inside these ranges stay.
 */
object MotionTokens {
    const val INSTANT_MS = 80
    const val MICRO_MS = SonoraMotion.Micro
    const val QUICK_MS = 160
    const val STANDARD_MS = SonoraMotion.Tab
    const val EMPHASIZED_MS = SonoraMotion.Detail
    const val SPATIAL_MS = 420
    const val CINEMATIC_MS = SonoraMotion.Ambient
    const val SKIP_MS = 600

    val TransportMorph = SonoraMotion.GlassGlide
    val GlassPress = SonoraMotion.TactilePress
    val GlassRebound = SonoraMotion.GlassGlide
    val PlatterStart = spring<Float>(dampingRatio = .72f, stiffness = 260f)
    val PlatterStop = spring<Float>(dampingRatio = .55f, stiffness = 260f)
    val PlatterImpulse = spring<Float>(dampingRatio = .55f, stiffness = 180f)

    /** Stronger acceleration/deceleration for hero and major layout transitions. */
    val Emphasized = SonoraMotion.EmphasizedInOut

    /** Fast start, gentle stop — entering surfaces and incoming content. */
    val Decelerate = SonoraMotion.FluidDecelerate

    /** Gentle start, fast finish — exiting surfaces. */
    val Accelerate = SonoraMotion.QuickExit
}
