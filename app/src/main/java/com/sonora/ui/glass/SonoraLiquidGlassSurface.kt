package com.sonora.ui.glass

import android.os.Build
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.sonora.ui.components.GlassPageCrop
import com.sonora.ui.components.GlassTier
import com.sonora.ui.components.LocalGlassAmbient
import com.sonora.ui.components.backdrop.backdrops.LayerBackdrop
import com.sonora.ui.components.backdrop.backdrops.layerBackdrop
import com.sonora.ui.components.backdrop.backdrops.rememberLayerBackdrop
import com.sonora.ui.components.glassFinish
import com.sonora.ui.components.glassIsActive
import com.sonora.ui.components.glassRim
import com.sonora.ui.theme.LocalReducedEffects

/** Provide only a sibling layer. A layer must never sample its own descendants. */
internal val LocalSonoraBackdropLayer = compositionLocalOf<LayerBackdrop?> { null }

@Composable
internal fun rememberGlassCapture(enabled: Boolean = true): LayerBackdrop? =
    // Performance-profile downgrade must not kill capture: buttons would go
    // flat black. Only true reduced motion (accessibility/system) disables it.
    if (enabled && Build.VERSION.SDK_INT >= 31 && !com.sonora.ui.theme.LocalReducedMotion.current && glassIsActive()) rememberLayerBackdrop() else null

/** Only the sibling wash is recorded. Scrolling content and controls never sample themselves. */
@Composable
internal fun SonoraGlassBackdrop(
    ambient: Color?, modifier: Modifier = Modifier, wash: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val source = rememberGlassCapture(ambient != null)
    Box(modifier) {
        Box(Modifier.matchParentSize().then(if (source != null) Modifier.layerBackdrop(source) else Modifier)) { wash() }
        CompositionLocalProvider(
            LocalSonoraBackdropLayer provides source,
            LocalGlassAmbient provides (ambient?.copy(alpha = .13f) ?: LocalGlassAmbient.current),
            content = content,
        )
    }
}

private class GlassParent(val view: View, val tier: LiquidGlassTier)
private val LocalGlassParent = compositionLocalOf<GlassParent?> { null }

@Composable
internal fun SonoraLiquidGlassSurface(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = CircleShape,
    tier: LiquidGlassTier = LiquidGlassTier.CHROME,
    backdrop: LayerBackdrop? = LocalSonoraBackdropLayer.current,
    restingOrigin: IntOffset? = null,
    cropAlpha: State<Float>? = null,
    content: @Composable BoxScope.(GraphicsLayer?) -> Unit,
) {
    // A dialog launched from a glass toolbar inherits its composition, but draws in another window.
    val view = LocalView.current
    val parent = LocalGlassParent.current?.takeIf { it.view === view }?.tier
    val here = remember(view, tier) { GlassParent(view, tier) }
    val backend = glassBackend(Build.VERSION.SDK_INT, com.sonora.ui.theme.LocalReducedMotion.current,
        backdrop != null && parent == null && glassIsActive(), backdrop != null, parent)
    val crop = if (backend != GlassTier.Frost) rememberGraphicsLayer() else null
    val spec = tier.spec
    val fallback = crop == null && parent == null
    val ambient = if (fallback) LocalGlassAmbient.current else Color.Transparent
    val elevation = if (parent == null) spec.elevationDp.dp else 0.dp
    Box(modifier.shadow(elevation, shape, clip = false,
        ambientColor = Color.Black.copy(.30f), spotColor = Color.Black.copy(.42f)).glassRim(shape)) {
        // Only the sampled artwork receives the render effect. Text and touch ripples stay sharp.
        if (crop != null && backdrop != null) {
            val frame = if (cropAlpha == null) Modifier.matchParentSize()
                else Modifier.matchParentSize().graphicsLayer { alpha = cropAlpha.value.coerceIn(0f, 1f) }
            GlassPageCrop(backdrop, crop, shape, tier, frame, restingOrigin)
        }
        Spacer(Modifier.matchParentSize().glassFinish(spec, fallback, ambient))
        CompositionLocalProvider(LocalGlassParent provides here, LocalSonoraBackdropLayer provides null) {
            content(crop)
        }
    }
}
