package com.sonora.ui.theme

import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Two-level sub-navigation within a catalog destination, e.g. a settings section. */
@Composable
internal fun <T : Any> DetailPages(
    section: T?, background: Color, onBack: () -> Unit, content: @Composable ColumnScope.(T?) -> Unit,
) {
    val reduced = rememberReduceMotionEnabled()
    val forward = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val pages = updateTransition(section, label = "subpage")
    pages.AnimatedContent(transitionSpec = { detailTransition(targetState != null, forward, reduced).using(null) }) { page ->
        val gesture = if (page != null) Modifier.detailBackPreview(page == section && LocalMotionActive.current, onBack) else Modifier
        val dim by pages.animateFloat({ tween(motionDuration(SonoraMotion.Detail, reduced), easing = SonoraMotion.FluidDecelerate) }) {
            if (page == null && it != null && !reduced) .35f else 0f
        }
        Column(Modifier.fillMaxSize().then(gesture).background(background).imePadding().drawWithContent {
            drawContent()
            if (dim > 0f) drawRect(Color.Black, alpha = dim)
        }) { content(page) }
    }
}

internal fun detailTransition(push: Boolean, forward: Int, reduced: Boolean): ContentTransform {
    if (reduced) return EnterTransition.None togetherWith ExitTransition.None
    val duration = SonoraMotion.Detail
    val enter = SonoraMotion.FluidDecelerate
    val exit = SonoraMotion.QuickExit
    return if (push) {
        (fadeIn(tween(260, easing = enter)) +
            slideInHorizontally(tween(duration, easing = enter)) { forward * it * 28 / 100 }) togetherWith
            (slideOutHorizontally(tween(duration, easing = enter)) { -forward * it / 10 } +
                scaleOut(tween(duration, easing = enter), .97f))
    } else {
        ((slideInHorizontally(tween(duration, easing = enter)) { -forward * it / 10 } +
            scaleIn(tween(duration, easing = enter), .97f)) togetherWith
            (fadeOut(tween(260, easing = exit)) +
                slideOutHorizontally(tween(duration, easing = exit)) { forward * it * 28 / 100 }))
            .apply { targetContentZIndex = -1f }
    }
}

/** Only the outgoing destination follows the finger. A committed pop keeps its offset until disposal. */
@Composable
internal fun Modifier.detailBackPreview(enabled: Boolean, onBack: () -> Unit): Modifier {
    val reduced = rememberReduceMotionEnabled()
    val forward = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val preview = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val active by rememberUpdatedState(enabled)
    LaunchedEffect(enabled, reduced) {
        if (enabled || reduced) preview.snapTo(0f)
    }
    BackHandler(enabled && reduced, onBack)
    PredictiveBackHandler(enabled && !reduced) { events ->
        try {
            events.collect { if (active) preview.snapTo(it.progress.coerceIn(0f, 1f)) }
            if (active) onBack()
        } catch (cancelled: CancellationException) {
            scope.launch { preview.animateTo(0f, SonoraMotion.GlassGlide) }
            throw cancelled
        }
    }
    if (reduced) return this
    return graphicsLayer {
        val progress = preview.value
        translationX = forward * size.width * .09f * progress
        scaleX = 1f - .025f * progress
        scaleY = scaleX
    }
}
