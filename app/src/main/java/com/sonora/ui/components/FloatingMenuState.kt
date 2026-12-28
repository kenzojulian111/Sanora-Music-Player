package com.sonora.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import com.sonora.ui.theme.SonoraAppMotion

internal fun floatingMenuOrigin(anchor: Rect?, panel: Rect?, fallback: TransformOrigin = TransformOrigin(.9f, .35f)): TransformOrigin {
    if (anchor == null || panel == null || anchor.isEmpty || panel.isEmpty ||
        !anchor.isFinite || !panel.isFinite) return fallback
    val x = (anchor.center.x - panel.left) / panel.width
    val y = (anchor.center.y - panel.top) / panel.height
    if (!x.isFinite() || !y.isFinite()) return fallback
    return TransformOrigin(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
}

internal class FloatingMenuState(val reduced: () -> Boolean = { SonoraAppMotion.systemAnimationsDisabled }) {
    sealed interface Phase {
        data object Hidden : Phase
        data object Open : Phase
        // Each exit has its own identity, even when two exits target the same action.
        class Closing(val action: (() -> Unit)?) : Phase
    }
    var phase by mutableStateOf<Phase>(Phase.Hidden)
        private set
    var anchor by mutableStateOf<Rect?>(null)
        private set
    val mounted get() = phase != Phase.Hidden
    val closing get() = phase is Phase.Closing
    val blur = Animatable(0f)

    fun show(bounds: Rect?) {
        anchor = bounds
        phase = Phase.Open
    }

    fun close(action: (() -> Unit)? = null) {
        if (phase != Phase.Open) return
        phase = Phase.Closing(action)
        if (reduced()) finishClose()
    }

    fun finishClose(request: Phase = phase) {
        if (request !is Phase.Closing || request !== phase) return
        phase = Phase.Hidden
        request.action?.invoke()
    }
}
