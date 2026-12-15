package com.sonora.ui.nowplaying

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer

@Composable
internal fun rememberPosterReveal(): State<Float> {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(reveal) { reveal.animateTo(1f, tween(320, easing = LinearEasing)) }
    return reveal.asState()
}

internal fun Modifier.posterLine(reveal: State<Float>?, artist: Boolean): Modifier {
    if (reveal == null) return this
    return clipToBounds().graphicsLayer {
        val start = if (artist) .25f else 0f
        val t = ((reveal.value - start) / .75f).coerceIn(0f, 1f)
        alpha = LinearOutSlowInEasing.transform(t)
        translationY = size.height * (if (artist) .32f else .65f) * (1f - alpha)
    }
}
