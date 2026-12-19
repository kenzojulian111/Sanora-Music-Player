package com.sonora.ui.theme

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale

/**
 * Global animation speed for SONORA, adopted from the reference apps'
 * approach: a [MotionDurationScale] handed to the window recomposer, so the
 * user's speed choice (and the system animator scale) reaches every Compose
 * animation without threading a parameter through call sites.
 *
 * [speed] is the listener's multiplier (1 = system default); the effective
 * scale is `system / speed`, so 2x plays animations twice as fast.
 */
object SonoraAppMotion {
    /** How much faster than the system default animations move; 1 is the default. */
    var speed by mutableFloatStateOf(1f)

    private var systemScale by mutableFloatStateOf(1f)

    /** True when Android asks apps to disable motion; effects must also be removed. */
    val systemAnimationsDisabled: Boolean
        get() = systemScale == 0f

    val durationScale: MotionDurationScale = object : MotionDurationScale {
        override val scaleFactor: Float
            // The system zero-scale setting selects SONORA's reduced-effects
            // path. Keep the recomposer alive for its short opacity fades;
            // individual motion-heavy effects are disabled by that path.
            get() = (if (systemScale == 0f) 1f else systemScale) / speed.coerceAtLeast(0.1f)
    }

    /** Keeps [systemScale] in step with Android's animator duration setting. */
    fun followSystemScale(context: Context): ContentObserver {
        val resolver = context.contentResolver
        fun read() {
            systemScale = runCatching {
                Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            }.getOrDefault(1f)
        }
        read()
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                read()
            }
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer,
        )
        return observer
    }
}

/** The speed stops the animation-speed setting offers, slowest to fastest. */
val SonoraAnimationSpeeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

fun sonoraAnimationSpeedLabel(speed: Float): String =
    if (speed % 1f == 0f) "${speed.toInt()}x" else "${speed}x"
