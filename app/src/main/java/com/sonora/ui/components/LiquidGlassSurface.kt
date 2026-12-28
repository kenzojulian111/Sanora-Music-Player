package com.sonora.ui.components

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.round
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.sonora.ui.components.backdrop.backdrops.LayerBackdrop
import com.sonora.ui.nowplaying.PlayerArtwork
import com.sonora.ui.glass.LiquidGlassTier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val LocalGlassAmbient = compositionLocalOf { Color.Transparent }

@Composable
internal fun glassIsActive() = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value
    .isAtLeast(Lifecycle.State.RESUMED)

/** Share a single thumbnail palette across all fallback surfaces. No artwork read per frame. */
@Composable
internal fun rememberGlassAmbient(art: Bitmap?): Color {
    if (art == null || art.isRecycled || art.config == Bitmap.Config.HARDWARE) return Color.Transparent
    return key(art) {
        produceState(Color.Transparent) {
            value = withContext(Dispatchers.Default) { PlayerArtwork.paletteFor(art).accent.copy(.13f) }
        }.value
    }
}

// Metadata for the menu scrims. Optical values come from the same material as the renderer.
internal data class GlassStyle(val tier: GlassTier, val panel: Boolean = false) {
    private val spec get() = if (panel) LiquidGlassTier.SURFACE.spec else LiquidGlassTier.CHROME.spec
    val tint get() = spec.tint
    val blurDp get() = if (tier == GlassTier.Frost) 0 else spec.blurRadiusDp
    val topAlpha get() = spec.obsidianTintTop
    val bottomAlpha get() = spec.obsidianTintBottom
    val sheenAlpha get() = spec.sheenAlpha
    val scrimAlpha get() = if (panel) .30f else 0f
    val labelShade get() = spec.labelShade
}

internal fun playerMenuStyle(sdk: Int, reduced: Boolean) = GlassStyle(glassTier(sdk, reduced), panel = true)

/** Record a reference to the catalog RenderNode. Scrolling updates its display list in place. */
@Composable
internal fun GlassPageCrop(
    source: LayerBackdrop, crop: GraphicsLayer, shape: RoundedCornerShape, tier: LiquidGlassTier, modifier: Modifier,
    // A zooming panel supplies the resting position measured outside its graphics layer.
    restingOrigin: IntOffset?,
) {
    // Coordinates can be reused after a scroll. Invalidate drawing without recomposing the control.
    var coordinates by remember(source) { mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy()) }
    val optics = if (Build.VERSION.SDK_INT >= 31) remember(tier) { GlassOptics(tier.spec) } else null
    val positioned = if (restingOrigin != null) modifier else modifier.onGloballyPositioned { pill ->
        coordinates = pill
    }
    Spacer(positioned.drawWithCache {
        val extent = IntSize(size.width.toInt(), size.height.toInt())
        val pixels = glassCropSize(extent)
        if (Build.VERSION.SDK_INT >= 31) {
            val outline = shape.createOutline(size, layoutDirection, this) as? Outline.Rounded
            crop.renderEffect = optics?.filter(pixels, density * GLASS_SCALE, outline?.roundRect)
        }
        crop.clip = true
        var lastPageSize = IntSize.Zero
        var offset = IntOffset.Zero
        var start = IntOffset.Zero
        var end = IntOffset.Zero
        val record: DrawScope.() -> Unit = {
            scale(GLASS_SCALE, pivot = Offset.Zero) {
                clipRect(start.x.toFloat(), start.y.toFloat(), end.x.toFloat(), end.y.toFloat()) {
                    translate(-offset.x.toFloat(), -offset.y.toFloat()) { drawLayer(source.graphicsLayer) }
                }
            }
        }
        onDrawBehind {
            val page = source.layerCoordinates ?: return@onDrawBehind
            if (!page.isAttached || size.isEmpty()) return@onDrawBehind
            val point = if (restingOrigin != null) {
                // The menu pivot is measured outside its animated transform.
                val root = page.findRootCoordinates()
                page.localPositionOf(root, Offset(restingOrigin.x.toFloat(), restingOrigin.y.toFloat()))
            } else {
                val pill = coordinates?.takeIf { it.isAttached } ?: return@onDrawBehind
                page.localPositionOf(pill, Offset.Zero)
            }
            if (!point.isValid()) return@onDrawBehind
            val next = point.round()
            if (lastPageSize != page.size || next != offset) {
                val rect = glassSampleRect(IntOffset.Zero, page.size, next, extent) ?: return@onDrawBehind
                offset = next
                lastPageSize = page.size
                // A partially visible control retains its local offset instead of stretching its sample.
                start = rect.topLeft - offset
                end = rect.bottomRight - offset
                crop.record(pixels, record)
            }
            scale(1f / GLASS_SCALE, pivot = Offset.Zero) { drawLayer(crop) }
        }
    })
}
