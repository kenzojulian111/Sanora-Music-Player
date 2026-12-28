package com.sonora.ui.nowplaying

import androidx.compose.ui.res.stringResource
import com.sonora.R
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
import com.sonora.ui.glass.LiquidGlassTier
import com.sonora.ui.glass.SonoraLiquidGlassSurface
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


internal fun Modifier.queueEdgeFade(showTop: Boolean) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
  val top = androidx.compose.ui.geometry.Size(size.width, 18.dp.toPx())
  val bottom = androidx.compose.ui.geometry.Size(size.width, 48.dp.toPx())
  val start = Offset(0f, size.height - bottom.height)
  val fadeIn = Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = 0f, endY = top.height)
  val fadeOut = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = start.y, endY = size.height)
  onDrawWithContent {
   drawContent()
    if (showTop) drawRect(fadeIn, size = top, blendMode = BlendMode.DstIn)
   drawRect(fadeOut, topLeft = start, size = bottom, blendMode = BlendMode.DstIn)
  }
}

internal fun Modifier.fadeEdges(fadeTop: Boolean = true, fadeBottom: Boolean = true) =
 graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
  val top = androidx.compose.ui.geometry.Size(size.width, size.height * .035f)
  val bottom = androidx.compose.ui.geometry.Size(size.width, size.height * .04f)
  val start = Offset(0f, size.height - bottom.height)
  val fadeIn = Brush.verticalGradient(listOf(Color.Transparent, Color.Black))
  val fadeOut = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY=start.y, endY=size.height)
  onDrawWithContent {
   drawContent()
   if (fadeTop) drawRect(fadeIn, size=top, blendMode=BlendMode.DstIn)
   if (fadeBottom) drawRect(fadeOut, topLeft=start, size=bottom, blendMode=BlendMode.DstIn)
  }
}

@Composable
internal fun LyricsTimingControls(timing: LyricsTiming, spanMs: Long, update: (LyricsTiming) -> Unit) {
 Column(Modifier.fillMaxWidth().background(Color.White.copy(alpha=.07f), RoundedCornerShape(18.dp)).padding(12.dp)) {
  Row(verticalAlignment=Alignment.CenterVertically) {
   Text("Lyrics timing", Modifier.weight(1f), color=Color.White, style=MaterialTheme.typography.titleMedium)
   TextButton(onClick={ update(LyricsTiming()) }) { Text("Reset", color=Color.White) }
  }
  TimingSteps("Delay", timing.delayMs.toLong(), timing, update, timing::stepDelay)
  if (spanMs > 0) TimingSteps("Duration", timing.durationChangeMs(spanMs), timing, update) {
   timing.stepDuration(it, spanMs)
  }
  Text(stringResource(R.string.timing_help),style=MaterialTheme.typography.bodySmall,color=Color.White.copy(alpha=.72f))
 }
}

@Composable
internal fun TimingSteps(label: String, valueMs: Long, timing: LyricsTiming, update: (LyricsTiming) -> Unit, step: (Int) -> LyricsTiming) {
 Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
  Column(Modifier.weight(1f)) {
   Text(label, color=Color.White, style=MaterialTheme.typography.labelLarge)
   Text("%+.1f s".format(valueMs / 1000.0), color=Color.White, style=MaterialTheme.typography.bodyMedium)
  }
  SonoraLiquidGlassSurface(tier = LiquidGlassTier.LENS) {
   Row {
    for (direction in listOf(-1, 1)) {
     val delta = "%+.1f s".format(direction * LyricsTiming.STEP_MS / 1000.0)
     TextButton(onClick={ update(step(direction)) }, enabled=step(direction) != timing,
      modifier=Modifier.semantics { contentDescription = label + " " + delta },
      colors=ButtonDefaults.textButtonColors(contentColor=Color.White)) {
      Text(delta)
     }
    }
   }
  }
 }
}
