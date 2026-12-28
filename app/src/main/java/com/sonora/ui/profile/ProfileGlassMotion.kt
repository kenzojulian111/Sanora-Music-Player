package com.sonora.ui.profile

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import com.sonora.ui.components.FloatingMenuState.Phase
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Keep these values alive across reversals. A new effect continues from the last rendered frame. */
internal class ProfileGlassMotion(private val menu: ProfileMenuState) {
    val opacity = Animatable(0f)
    val scrim = Animatable(0f)
    val scale = Animatable(.76f)
    val liftDp = Animatable(-12f)

    suspend fun animate(phase: Phase, reduced: Boolean) {
        if (phase == Phase.Hidden) return
        val closing = phase is Phase.Closing
        val target = if (closing) 0f else 1f
        if (reduced) {
            opacity.snapTo(target)
            scrim.snapTo(target)
            scale.snapTo(1f)
            liftDp.snapTo(0f)
            menu.blur.snapTo(0f)
        } else coroutineScope {
            val exit = tween<Float>(180, easing = FastOutLinearInEasing)
            val enter = spring<Float>(dampingRatio = .78f, stiffness = Spring.StiffnessMediumLow)
            launch { opacity.animateTo(target, if (closing) tween(170, easing = FastOutLinearInEasing) else tween(190)) }
            launch { scrim.animateTo(target, if (closing) exit else tween(220, easing = FastOutSlowInEasing)) }
            launch { menu.blur.animateTo(target, if (closing) exit else tween(260)) }
            launch { scale.animateTo(if (closing) .78f else 1f, if (closing) exit else enter) }
            launch { liftDp.animateTo(if (closing) -10f else 0f, if (closing) exit else enter) }
        }
        if (closing) menu.finishClose(phase)
    }
}
