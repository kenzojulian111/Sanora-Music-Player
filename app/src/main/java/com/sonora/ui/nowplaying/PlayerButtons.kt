package com.sonora.ui.nowplaying

import android.content.Context
import androidx.compose.ui.draw.blur
import com.sonora.player.PlayerTheme
import com.sonora.player.OfflineShuffleMode
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.util.lerp
import androidx.core.content.edit
import com.sonora.ui.components.topChromeInsets
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.stateDescription
import com.sonora.ui.components.liquidGlass
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import com.sonora.ui.theme.LocalReducedEffects
import com.sonora.ui.theme.MotionTokens
import com.sonora.ui.theme.LocalPersistentLyricsControls
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.zIndex
import com.sonora.core.audio.*
import com.sonora.data.*
import com.sonora.playback.PlaybackRuntime
import com.sonora.playback.PlaybackState
import com.sonora.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import kotlinx.coroutines.withContext


@Composable
internal fun RailAction(
    symbol: Symbol,
    description: String,
    onClick: () -> Unit,
    tint: Color = Color.White,
    size: Dp = 42.dp,
    iconSize: Dp = 20.dp,
    liked: Boolean = false,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val reduced = LocalReducedEffects.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current

    val pressTarget = if (pressed && !reduced) 0.88f else 1f
    val reboundTarget = if (pressed && !reduced) 1.04f else 1f
    val skip = rememberSkipMotion(symbol)
    val pressScale by animateFloatAsState(
        targetValue = pressTarget,
        animationSpec = if (reduced) tween(0) else MotionTokens.GlassPress,
        label = "rail press",
    )
    val reboundScale by animateFloatAsState(
        targetValue = reboundTarget,
        animationSpec = if (reduced) tween(0) else MotionTokens.GlassRebound,
        label = "rail rebound",
    )

    val burstAnim = remember { Animatable(1f) }
    LaunchedEffect(liked) {
        if (liked && !reduced) {
            burstAnim.animateTo(1.28f, spring(dampingRatio = 0.5f, stiffness = 500f))
            delay(150)
            burstAnim.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 500f))
        }
    }

    LaunchedEffect(pressed) {
        if (pressed && !reduced) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    Box(
        Modifier
            .size(size)
            .graphicsLayer {
                scaleX = pressScale * reboundScale * burstAnim.value
                scaleY = scaleX
            }
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.16f),
                        Color.White.copy(alpha = 0.08f),
                    ),
                    startY = 0f, endY = size.value * density.density,
                ),
                CircleShape,
            )
            .border(
                0.75.dp,
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.42f),
                        Color.White.copy(alpha = 0.12f),
                        Color.White.copy(alpha = 0.26f),
                    ),
                ),
                CircleShape,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = { skip?.tap(); onClick() },
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides tint) {
            if (symbol == Symbol.Play || symbol == Symbol.Pause || skip != null) {
                TransportGlyph(symbol, Modifier.size(iconSize), skip?.progress)
            } else AnimatedContent(
                targetState = symbol,
                modifier = Modifier.size(iconSize),
                transitionSpec = {
                    if (reduced) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    else (fadeIn(tween(140)) + scaleIn(tween(140), initialScale = 0.72f)) togetherWith
                        (fadeOut(tween(110)) + scaleOut(tween(110), targetScale = 1.04f))
                },
                label = "rail symbol",
            ) { sym ->
                Glyph(sym)
            }
        }
    }
}

@Composable
internal fun PlayerGlassCircleButton(
    onClick: () -> Unit,
    description: String,
    tint: Color,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier.size(44.dp).frostedCircle()
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides tint, content = content)
    }
}

@Composable
internal fun OutputRingGlyph() {
    Canvas(Modifier.size(24.dp)) {
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(1.8.dp.toPx())
        drawCircle(Color.White.copy(alpha = .88f), size.minDimension * .40f, style = stroke)
        drawCircle(Color.White.copy(alpha = .76f), size.minDimension * .23f, style = stroke)
        drawCircle(Color.White, size.minDimension * .075f)
    }
}

// Fade the sharp image into the sampled cover, then the sampled cover into the player backdrop.
