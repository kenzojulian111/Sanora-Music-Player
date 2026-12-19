package com.sonora.ui.components

import com.sonora.ui.components.backdrop.backdrops.LayerBackdrop
import com.sonora.ui.components.backdrop.drawBackdrop
import com.sonora.ui.components.backdrop.effects.*
import com.sonora.ui.components.backdrop.highlight.Highlight
import com.sonora.ui.components.backdrop.shadow.Shadow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import com.sonora.ui.theme.GlassTokens
import com.sonora.ui.theme.LocalReducedEffects
import com.sonora.ui.theme.LocalRenderingProfile
import com.sonora.ui.theme.SonoraRenderProfile
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawBehind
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

@Composable
fun Modifier.liquidPress(interactionSource: InteractionSource): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val reduced = LocalReducedEffects.current
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduced) 0.97f else 1f,
        animationSpec = spring(dampingRatio = .62f, stiffness = 700f),
        label = "liquid press",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
@OptIn(ExperimentalHazeApi::class)
@Composable
fun Modifier.liquidGlass(shape: Shape, fill: Color, backdrop: HazeState? = null): Modifier {
    if (LocalReducedEffects.current) return clip(shape).background(com.sonora.ui.theme.SonoraTokens.SurfaceGlassLightFallback)
    val frost = if (backdrop == null) Modifier.background(fill) else Modifier.hazeEffect(
        backdrop, HazeStyle(
            backgroundColor = Color(0xFF141418), tints = listOf(HazeTint(fill)),
            blurRadius = if (LocalRenderingProfile.current == SonoraRenderProfile.Ultra) 28.dp else 20.dp,
            noiseFactor = .025f, fallbackTint = HazeTint(fill),
        ),
    ) { inputScale = HazeInputScale.Fixed(.33f) }
    return shadow(GlassTokens.elevation, shape, clip = true).then(frost).drawWithCache {
        val rim=Brush.verticalGradient(listOf(com.sonora.ui.theme.SonoraTokens.RimTop, com.sonora.ui.theme.SonoraTokens.RimBottom))
        val outline=shape.createOutline(size,layoutDirection,this)
        val edge=Stroke(GlassTokens.rim.toPx() * 2)
        onDrawWithContent { drawContent();drawOutline(outline,rim,style=edge) }
    }
}

@Composable
internal fun Modifier.dockGlass(
    shape: RoundedCornerShape,
    backdrop: LayerBackdrop,
    export: LayerBackdrop? = null,
    allowRefraction: Boolean = true,
): Modifier {
    if (LocalReducedEffects.current || android.os.Build.VERSION.SDK_INT < 31) {
        return shadow(8.dp, shape, clip = false).clip(shape).background(Color(0xFF141418).copy(alpha = .88f))
            .border(.75.dp, Brush.verticalGradient(listOf(Color.White.copy(.38f),Color.White.copy(.10f),Color.White.copy(.22f))),shape)
    }
    val refract = allowRefraction && android.os.Build.VERSION.SDK_INT >= 33 &&
        LocalRenderingProfile.current != SonoraRenderProfile.Performance
    val scale = .5f
    val rim = Brush.verticalGradient(listOf(Color.White.copy(.38f),Color.White.copy(.10f),Color.White.copy(.22f)))
    return shadow(8.dp, shape, clip = false).then(drawBackdrop(
        backdrop = backdrop, shape = { shape }, backdropScale = scale,
        effects = {
            colorControls(brightness = -.04f, contrast = .90f, saturation = 1.25f)
            blur(56.dp.toPx() * scale)
            if (refract) {
                val depth = 24.dp.toPx() * scale
                lens(depth, depth, depthEffect = true, chromaticAberration = true)
            }
        },
        highlight = { Highlight.Default }, shadow = { Shadow.Default },
        onDrawSurface = { drawRect(Color(0xFF121216).copy(alpha = .42f)) },
        exportedBackdrop = export,
    ).clip(shape)).drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        onDrawWithContent { drawContent(); drawOutline(outline,rim,style=Stroke(.75.dp.toPx())) }
    }
}

