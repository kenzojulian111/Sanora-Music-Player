package com.sonora.ui.components

import com.sonora.ui.components.backdrop.backdrops.LayerBackdrop
import com.sonora.ui.components.backdrop.drawBackdrop
import com.sonora.ui.components.backdrop.effects.*
import com.sonora.ui.components.backdrop.highlight.Highlight
import com.sonora.ui.components.backdrop.shadow.Shadow
import androidx.compose.runtime.Composable
import com.sonora.ui.theme.GlassTokens
import com.sonora.ui.theme.LocalReducedEffects
import androidx.compose.foundation.shape.RoundedCornerShape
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
@Composable
fun Modifier.liquidGlass(shape: Shape, fill: Color, backdrop: HazeState? = null): Modifier {
    if (LocalReducedEffects.current) return clip(shape).background(GlassTokens.opaque)
    val frost = if (backdrop == null) Modifier.background(fill) else Modifier.hazeEffect(
        backdrop, HazeStyle(
            backgroundColor = Color(0xFF141418), tints = listOf(HazeTint(fill)),
            blurRadius = GlassTokens.blur, noiseFactor = .025f, fallbackTint = HazeTint(fill),
        ),
    ) { inputScale = HazeInputScale.Fixed(.33f) }
    return shadow(GlassTokens.elevation, shape, clip = true).then(frost).drawWithCache {
        val rim=Brush.verticalGradient(listOf(Color(0x40FFFFFF), Color(0x08FFFFFF), Color(0x26FFFFFF)))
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
): Modifier {
    if (LocalReducedEffects.current) return clip(shape).background(GlassTokens.opaque)
    val refract = android.os.Build.VERSION.SDK_INT >= 33
    val scale = if (refract) .33f else .25f
    return drawBackdrop(
        backdrop = backdrop, shape = { shape }, backdropScale = scale,
        effects = {
            // Keep bright covers below the white labels without a scrim behind the dock.
            colorControls(brightness = -.18f, contrast = .64f, saturation = 1.5f)
            blur((if (refract) 8.dp else 16.dp).toPx() * scale)
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                val depth = 24.dp.toPx() * scale
                lens(depth, depth, depthEffect = true, chromaticAberration = true)
            }
        },
        highlight = { Highlight.Default }, shadow = { Shadow.Default },
        onDrawSurface = { drawRect(Color(0x66121212)) },
        exportedBackdrop = export,
    ).clip(shape)
}
