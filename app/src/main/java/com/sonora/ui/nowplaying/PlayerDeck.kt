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


/** True frosted circle (spec ┬º5.4): translucent fill + vertical rim gradient. */
internal fun Modifier.frostedCircle(fill: Color = Color.White.copy(alpha = .14f)): Modifier =
    background(fill, CircleShape).border(0.75.dp,
        Brush.verticalGradient(listOf(Color.White.copy(alpha = .35f), Color.White.copy(alpha = .08f))), CircleShape)

@Composable
internal fun Modifier.frostedDeck(shape: RoundedCornerShape = RoundedCornerShape(999.dp)): Modifier =
    shadow(8.dp,shape,clip=false).clip(shape).background(Color.White.copy(alpha=.14f))
        .border(.75.dp, Brush.verticalGradient(listOf(Color.White.copy(.35f),Color.White.copy(.10f),Color.White.copy(.22f))),shape)

@Composable
internal fun PlayerSectionButton(symbol: Symbol,label: String,active: Boolean,onClick: ()->Unit,tint: Color) {
    val shape=RoundedCornerShape(10.dp)
    val button = if (active) Modifier.size(44.dp).clip(shape)
        .background(Color.White.copy(.24f),shape)
        .border(.75.dp,Brush.verticalGradient(listOf(Color.White.copy(.36f),Color.White.copy(.10f),Color.White.copy(.22f))),shape)
        else Modifier.size(44.dp)
    Box(button.clickable(onClick=onClick).semantics { contentDescription=label },contentAlignment=Alignment.Center) {
        CompositionLocalProvider(LocalContentColor provides if(active) Color.White else tint.copy(alpha=.78f)) { Glyph(symbol,Modifier.size(22.dp)) }
    }
}

@Composable
internal fun PlayerDeckButton(symbol: Symbol?,label: String,active: Boolean,onClick: ()->Unit,modifier: Modifier,tint: Color) {
    val shape=RoundedCornerShape(10.dp)
    val infinity = symbol == null
    // Active fill is flush to the slot edges; the capsule's own clip shapes it.
    Box(modifier
        .background(if (active) Color(0xFFE3C57E).copy(.22f) else Color.Transparent)
        .clickable(onClick=onClick).semantics { contentDescription=label },contentAlignment=Alignment.Center) {
        CompositionLocalProvider(LocalContentColor provides if(active) Color(0xFFE3C57E) else tint) {
            if(infinity) InfinityGlyph(Modifier.size(20.dp)) else PlayerDeckGlyph(requireNotNull(symbol),Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun InfinityGlyph(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val path=androidx.compose.ui.graphics.Path().apply {
            moveTo(size.width*.08f,size.height*.5f)
            cubicTo(size.width*.22f,size.height*.12f,size.width*.36f,size.height*.12f,size.width*.5f,size.height*.5f)
            cubicTo(size.width*.64f,size.height*.88f,size.width*.78f,size.height*.88f,size.width*.92f,size.height*.5f)
            cubicTo(size.width*.78f,size.height*.12f,size.width*.64f,size.height*.12f,size.width*.5f,size.height*.5f)
            cubicTo(size.width*.36f,size.height*.88f,size.width*.22f,size.height*.88f,size.width*.08f,size.height*.5f)
        }
        drawPath(path,Color.White,style=androidx.compose.ui.graphics.drawscope.Stroke(
            width=1.8.dp.toPx(),cap=androidx.compose.ui.graphics.StrokeCap.Round,join=androidx.compose.ui.graphics.StrokeJoin.Round))
    }
}

@Composable
internal fun PlayerDeckGlyph(symbol: Symbol, modifier: Modifier = Modifier) {
    val color=LocalContentColor.current
    Canvas(modifier) {
        val w=size.width; val h=size.height
        val stroke=androidx.compose.ui.graphics.drawscope.Stroke(1.8.dp.toPx(),
            cap=androidx.compose.ui.graphics.StrokeCap.Round,join=androidx.compose.ui.graphics.StrokeJoin.Round)
        val p=androidx.compose.ui.graphics.Path()
        if(symbol==Symbol.Shuffle) {
            p.moveTo(w*.12f,h*.28f);p.cubicTo(w*.38f,h*.28f,w*.6f,h*.72f,w*.88f,h*.72f)
            p.moveTo(w*.12f,h*.72f);p.cubicTo(w*.38f,h*.72f,w*.6f,h*.28f,w*.88f,h*.28f)
            drawPath(p,color,style=stroke)
            drawLine(color,Offset(w*.72f,h*.56f),Offset(w*.88f,h*.72f),stroke.width,cap=stroke.cap)
            drawLine(color,Offset(w*.88f,h*.72f),Offset(w*.72f,h*.88f),stroke.width,cap=stroke.cap)
            drawLine(color,Offset(w*.72f,h*.12f),Offset(w*.88f,h*.28f),stroke.width,cap=stroke.cap)
            drawLine(color,Offset(w*.88f,h*.28f),Offset(w*.72f,h*.44f),stroke.width,cap=stroke.cap)
        } else {
            p.moveTo(w*.2f,h*.36f);p.lineTo(w*.78f,h*.36f);p.lineTo(w*.78f,h*.2f)
            p.moveTo(w*.78f,h*.36f);p.lineTo(w*.92f,h*.5f);p.lineTo(w*.78f,h*.64f)
            p.moveTo(w*.8f,h*.64f);p.lineTo(w*.22f,h*.64f);p.lineTo(w*.22f,h*.8f)
            p.moveTo(w*.22f,h*.64f);p.lineTo(w*.08f,h*.5f);p.lineTo(w*.22f,h*.36f)
            drawPath(p,color,style=stroke)
        }
    }
}

/** Queue list edge fade: subtle 18dp top (scrolled) + 48dp bottom DstIn mask, no solid overlays. */
