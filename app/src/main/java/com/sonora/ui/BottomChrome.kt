package com.sonora.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.sonora.ui.glass.*
import com.sonora.ui.components.backdrop.backdrops.LayerBackdrop
import com.sonora.ui.components.glassIsActive
import com.sonora.ui.theme.SonoraMotion
import com.sonora.ui.theme.rememberReduceMotionEnabled
import kotlin.math.abs

internal val dockSize = 56.dp
private val dockGap = 8.dp
private val mergedWidth = 104.dp

/** Accumulate actual list travel in dp, ignoring horizontal drags and failed overscroll. */
internal class DockScroll(private val density: Float = 1f) : NestedScrollConnection {
    var compact by mutableStateOf(false)
        private set
    private var distance = 0f

    fun expand() {
        compact = false
        distance = 0f
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (abs(consumed.x) > abs(consumed.y)) return Offset.Zero
        if (available.y > 0f) expand()
        else if (source == NestedScrollSource.UserInput && consumed.y != 0f) {
            val towardChange = (if (compact) consumed.y else -consumed.y) / density
            distance = (distance + towardChange).coerceAtLeast(0f)
            if (distance >= (if (compact) 20f else 28f)) {
                compact = !compact
                distance = 0f
            }
        }
        return Offset.Zero
    }
}

internal fun compactTab(tab: BottomTab): BottomTab? = tab.takeIf { it in BottomTab.pillTabs }
internal fun compactNext(widthDp: Float) = widthDp >= 290f
internal fun dockFraction(progress: Float, start: Float = 0f, end: Float = 1f): Float =
    if (progress.isFinite()) ((progress - start) / (end - start)).coerceIn(0f, 1f) else 0f

/** Keep the expanded clearance throughout the morph so the last list item stays reachable. */
@Composable
internal fun BottomChrome(
    tab: BottomTab, backdrop: LayerBackdrop, showNavigation: Boolean, showPlayer: Boolean,
    compact: Boolean, reducedEffects: Boolean, onExpand: () -> Unit, onSelect: (BottomTab) -> Unit,
    player: @Composable (modifier: Modifier, shrink: Float, nextVisibility: Float) -> Unit,
) {
    if (!showNavigation && !showPlayer) return
    val active = compactTab(tab)
    val both = showNavigation && showPlayer
    val target = if (compact && both && active != null) 1f else 0f
    val scope = rememberCoroutineScope()
    val instant = reducedEffects || rememberReduceMotionEnabled() || !glassIsActive() ||
        scope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f
    val progress = if (instant || !both) target else animateFloatAsState(target, tween(SonoraMotion.Detail, easing = LinearEasing),
        label = "Bottom controls").value
    val height = if (both) dockSize * 2 + dockGap else dockSize
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(height)) {
        // First make room horizontally, then lower the player. No text scaling or player reparenting.
        val shrink = FastOutSlowInEasing.transform(dockFraction(progress, 0f, .68f))
        val descent = SonoraMotion.FluidDecelerate.transform(dockFraction(progress, .55f, 1f))
        val merge = dockFraction(progress, .25f, .54f)
        val wide = compactNext((maxWidth - mergedWidth - dockGap).value)
        val next = if (wide) 1f else 1f - SonoraMotion.QuickExit.transform(dockFraction(progress, 0f, .37f))
        if (showPlayer) Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.Bottom) {
            if (both) {
                Box(Modifier.width(mergedWidth * shrink).wrapContentWidth(Alignment.Start, unbounded = true)) {
                    if (active != null && merge > 0f) MergedNavigation(active, backdrop, merge, onExpand, onSelect)
                }
                Spacer(Modifier.width(dockGap * shrink))
            }
            val lift = if (both) (dockSize + dockGap) * (1f - descent) else 0.dp
            player(Modifier.weight(1f).padding(bottom = lift), shrink, next)
        }
        if (showNavigation && merge < 1f) {
            val squeeze = FastOutSlowInEasing.transform(dockFraction(progress, 0f, .56f))
            val width = maxWidth - (maxWidth - mergedWidth) * squeeze
            FloatingNavigation(tab, backdrop, reducedEffects = reducedEffects,
                modifier = Modifier.align(Alignment.BottomStart).width(width).graphicsLayer { alpha = 1f - merge }
                    .then(if (merge > .5f) Modifier.clearAndSetSemantics {} else Modifier),
                shrink = squeeze, onSelect = onSelect)
        }
    }
}

@Composable
private fun MergedNavigation(
    active: BottomTab, backdrop: LayerBackdrop, opacity: Float, onExpand: () -> Unit, onSelect: (BottomTab) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val activeName = active.localizedLabel()
    SonoraLiquidGlassSurface(Modifier.size(mergedWidth, dockSize).graphicsLayer { alpha = opacity }
        .then(if (opacity <= .5f) Modifier.clearAndSetSemantics {} else Modifier), CircleShape, backdrop = backdrop) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Surface(onClick = onExpand, shape = CircleShape, color = Color.Transparent, contentColor = ActiveChampagne,
                modifier = Modifier.weight(1f).fillMaxHeight().semantics {
                    role = Role.Tab
                    selected = true
                    contentDescription = activeName
                }) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Glyph(active.icon, Modifier.size(21.dp)) }
            }
            Spacer(Modifier.size(1.dp, 20.dp).background(Color.White.copy(alpha = .1f)))
            Surface(onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                onSelect(BottomTab.Search)
            }, shape = CircleShape, color = Color.Transparent, contentColor = InactiveTab,
                modifier = Modifier.weight(1f).fillMaxHeight().semantics {
                    role = Role.Tab
                    selected = false
                    text = AnnotatedString(BottomTab.Search.label)
                    contentDescription = BottomTab.Search.label
                }) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Glyph(Symbol.Search, Modifier.size(21.dp)) }
            }
        }
    }
}
