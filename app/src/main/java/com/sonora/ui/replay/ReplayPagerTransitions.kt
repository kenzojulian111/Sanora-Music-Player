package com.sonora.ui.replay

import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.absoluteValue

internal enum class ReplayTransitionStyle { WrappedZoom, StoryCube, CardStack }

internal fun calculatePageOffset(currentPage: Int, page: Int, currentPageOffsetFraction: Float): Float =
    (currentPage - page) + currentPageOffsetFraction

private fun PagerState.offsetFor(page: Int) = calculatePageOffset(currentPage, page, currentPageOffsetFraction)

// Inline the transform into the layer update: no per-frame tuples, boxing or snapshot writes.
internal inline fun wrappedZoom(offset: Float, apply: (scale: Float, opacity: Float, angle: Float) -> Unit) {
    val distance = offset.absoluteValue.coerceAtMost(1f)
    apply(1f - .22f * distance, 1f - .8f * distance, -4f * offset)
}

internal inline fun storyCube(offset: Float, apply: (pivotX: Float, opacity: Float, angle: Float) -> Unit) {
    // The outgoing left page and incoming right page meet at the same edge.
    apply(if (offset > 0f) 1f else 0f, (1f - offset.absoluteValue * .45f).coerceIn(0f, 1f),
        (offset * -42f).coerceIn(-45f, 45f))
}

internal inline fun cardStack(offset: Float, width: Float, apply: (scale: Float, opacity: Float, shift: Float) -> Unit) {
    val depth = offset.coerceIn(0f, 1f)
    apply(1f - .10f * depth, 1f - .65f * depth, offset.coerceAtLeast(0f) * width * .7f)
}

private fun Modifier.wrappedZoomTransition(pager: PagerState, page: Int) = graphicsLayer {
    clip = false
    compositingStrategy = CompositingStrategy.ModulateAlpha
    wrappedZoom(pager.offsetFor(page)) { scale, opacity, angle ->
        scaleX = scale
        scaleY = scale
        alpha = opacity
        rotationZ = angle
    }
}

private fun Modifier.storyCubeTransition(pager: PagerState, page: Int) = graphicsLayer {
    clip = false
    compositingStrategy = CompositingStrategy.ModulateAlpha
    storyCube(pager.offsetFor(page)) { pivotX, opacity, angle ->
        transformOrigin = TransformOrigin(pivotX, .5f)
        cameraDistance = 16f * density
        rotationY = angle
        alpha = opacity
    }
}

private fun Modifier.cardStackTransition(pager: PagerState, page: Int) = graphicsLayer {
    clip = false
    compositingStrategy = CompositingStrategy.ModulateAlpha
    val offset = pager.offsetFor(page)
    cardStack(offset, size.width) { scale, opacity, shift ->
        translationX = shift
        scaleX = scale
        scaleY = scale
        alpha = opacity
    }
    // Physical stack edge only while actually moving; full-bleed at rest.
    if (offset.absoluteValue > 0.001f) {
        shape = RoundedCornerShape(20.dp)
        shadowElevation = 12.dp.toPx()
    } else {
        shape = RectangleShape
        shadowElevation = 0f
    }
}

internal fun Modifier.replayPageTransition(
    pagerState: PagerState,
    page: Int,
    style: ReplayTransitionStyle,
    reduceMotion: Boolean,
): Modifier {
    val layer = zIndex(page.toFloat())
    if (reduceMotion) return layer
    return when (style) {
        ReplayTransitionStyle.WrappedZoom -> layer.wrappedZoomTransition(pagerState, page)
        ReplayTransitionStyle.StoryCube -> layer.storyCubeTransition(pagerState, page)
        ReplayTransitionStyle.CardStack -> layer.cardStackTransition(pagerState, page)
    }
}
