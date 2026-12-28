package com.sonora.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toIntSize
import com.sonora.ui.components.GLASS_SCALE
import com.sonora.ui.components.GlassOptics
import com.sonora.ui.components.glassCropSize
import com.sonora.ui.components.glassFinish
import com.sonora.ui.components.glassRim
import com.sonora.ui.components.lensOffset
import com.sonora.ui.glass.LiquidGlassTier

internal val TabInset = 5.dp
internal val ActiveChampagne = Color(0xFFFFE7AE)
internal val InactiveTab = Color.White.copy(.91f)
internal val SelectionFill = Color.White.copy(.075f)
internal val SelectionShade = Color.Black.copy(.23f)

/** Keep a constant layer size during travel. The lens only samples the dock's filtered page. */
@Composable
internal fun GlassSelectionPill(
    motion: GlassPillMotion,
    dock: GraphicsLayer?,
    count: Int,
    rtl: Boolean,
    modifier: Modifier,
) {
    val spec = LiquidGlassTier.LENS.spec
    val lens = if (dock != null && Build.VERSION.SDK_INT >= 33) rememberGraphicsLayer() else null
    val optics = if (lens != null && Build.VERSION.SDK_INT >= 33) remember { GlassOptics(spec, lensOnly = true) } else null
    Box(modifier.padding(TabInset), contentAlignment = AbsoluteAlignment.CenterLeft) {
        Spacer(Modifier.fillMaxWidth(1f / count).fillMaxHeight().graphicsLayer {
            translationX = lensOffset(motion.position, count, rtl) * size.width
            scaleX = 1f + motion.stretch
            scaleY = 1f - motion.stretch * .65f
        }.glassRim(CircleShape).drawWithCache {
            val pixels = glassCropSize(size.toIntSize())
            val bevel = if (lens != null && Build.VERSION.SDK_INT >= 33) {
                optics?.filter(pixels, density * GLASS_SCALE)
            } else null
            lens?.renderEffect = bevel
            val inset = TabInset.roundToPx() * GLASS_SCALE
            val step = size.width * GLASS_SCALE
            var sampleX = Float.NaN
            val sample: DrawScope.() -> Unit = {
                translate(-sampleX, -inset) { if (dock != null) drawLayer(dock) }
            }
            onDrawBehind {
                if (lens != null && bevel != null) {
                    val x = inset + lensOffset(motion.position, count, rtl) * step
                    if (x != sampleX) {
                        sampleX = x
                        lens.record(pixels, sample)
                    }
                    scale(1f / GLASS_SCALE, pivot = Offset.Zero) { drawLayer(lens) }
                }
            }
        }.glassFinish(spec, frost = false, ambient = Color.Transparent)
            .background(SelectionShade).background(SelectionFill))
    }
}
