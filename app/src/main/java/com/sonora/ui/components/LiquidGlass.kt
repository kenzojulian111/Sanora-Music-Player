package com.sonora.ui.components

import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

@OptIn(ExperimentalHazeApi::class)
fun Modifier.liquidGlass(shape: Shape, fill: Color, backdrop: HazeState? = null): Modifier {
    val frost = if (backdrop == null) Modifier.background(fill) else Modifier.hazeEffect(
        backdrop, HazeStyle(
            backgroundColor = Color(0xFF141418), tints = listOf(HazeTint(fill)),
            blurRadius = 22.dp, noiseFactor = .025f, fallbackTint = HazeTint(fill),
        ),
    ) { inputScale = HazeInputScale.Fixed(.33f) }
    return shadow(6.dp, shape).clip(shape).then(frost).drawWithCache {
        val rim=Brush.verticalGradient(listOf(Color(0x40FFFFFF), Color(0x08FFFFFF), Color(0x26FFFFFF)))
        val outline=shape.createOutline(size,layoutDirection,this)
        val edge=Stroke(1.5.dp.toPx())
        onDrawWithContent { drawContent();drawOutline(outline,rim,style=edge) }
    }
}
