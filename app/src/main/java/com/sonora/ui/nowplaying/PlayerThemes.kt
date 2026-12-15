package com.sonora.ui.nowplaying

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.pager.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sonora.ui.Glyph
import com.sonora.ui.Symbol
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.sonora.player.PlayerTheme
import com.sonora.ui.CoverBitmap
import com.sonora.ui.theme.LocalReducedEffects

@Composable
internal fun PlayerCover(cover: Bitmap?, modifier: Modifier) {
    Crossfade(cover, modifier, animationSpec = tween(if (LocalReducedEffects.current) 90 else 260), label = "album image") {
        CoverBitmap(it, Modifier.fillMaxSize(), 0.dp)
    }
}

@Composable
internal fun VinylDeck(cover: Bitmap?, playing: Boolean, modifier: Modifier, trackId: String? = null, suspended: Boolean = false) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val reduced = LocalReducedEffects.current
    var angle by rememberSaveable { mutableFloatStateOf(0f) }
    val speed = animateFloatAsState(if (playing && !reduced && !suspended) 1f else 0f,
        tween(if (reduced) 0 else if (playing) 640 else 850), label = "platter speed")
    val spinning by remember { derivedStateOf { speed.value > 0f } }
    LaunchedEffect(lifecycle, spinning, reduced, suspended) {
        if (spinning && !reduced && !suspended) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var previous = withFrameNanos { it }
            while (true) withFrameNanos { now ->
                angle = (angle + (now - previous) * speed.value / 5_000_000f) % 360f
                previous = now
            }
        }
    }
    val arm = remember { Animatable(if (playing) 14f else -5f) }
    val lift = remember { Animatable(if (playing) 0f else 1f) }
    var previousId by remember { mutableStateOf(trackId) }
    LaunchedEffect(trackId, playing, suspended, reduced) {
        if (suspended) return@LaunchedEffect
        val changed = previousId != trackId
        previousId = trackId
        val target = if (playing) 14f else -5f
        if (reduced) {
            arm.snapTo(target)
            lift.snapTo(if (playing) 0f else 1f)
        } else {
            if ((!playing || changed) && lift.value < 1f) lift.animateTo(1f, tween(95))
            if (playing && changed) arm.animateTo(9f, tween(140))
            if (arm.value != target) arm.animateTo(target, tween(if (changed) 190 else 330))
            if (playing && lift.value > 0f) lift.animateTo(0f, tween(110))
        }
    }
    BoxWithConstraints(modifier.clipToBounds()) {
        val span = minOf(maxWidth, maxHeight)
        Box(Modifier.size(span).align(Alignment.Center)) {
            Box(Modifier.align(Alignment.Center).size(span * .96f).drawWithCache {
                val r = size.width / 2
                val shine = Brush.sweepGradient(listOf(Color(0xFF0A0A0C), Color(0xFF343439), Color.Black,
                    Color(0xFF111113), Color(0xFF38383D), Color.Black, Color(0xFF0A0A0C)))
                val groove = Stroke(.45.dp.toPx())
                onDrawBehind {
                    drawCircle(shine)
                    drawCircle(Color.White.copy(.28f), r - 1.dp.toPx(), style = Stroke(1.dp.toPx()))
                    repeat(38) { drawCircle(Color.White.copy(.12f), r * (.55f + it * .0119f), style = groove) }
                }
            }, contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = angle }, contentAlignment = Alignment.Center) {
                    PlayerCover(cover, Modifier.fillMaxSize(.54f).clip(CircleShape))
                    Canvas(Modifier.fillMaxSize()) {
                        drawArc(Color.White.copy(.14f), 8f, 20f, false, Offset(size.width*.025f, size.height*.025f),
                            size * .95f, style = Stroke(1.dp.toPx()))
                        drawCircle(Color.LightGray, size.width*.022f)
                        drawCircle(Color.Black, size.width*.013f)
                    }
                }
            }
            Box(Modifier.offset(span*.84f, span*.05f).size(span*.12f, span*.2f).background(Color.Black.copy(.52f), CircleShape))
            Canvas(Modifier.fillMaxSize().graphicsLayer {
                transformOrigin = TransformOrigin(.9f, .12f)
                rotationZ = arm.value
                scaleX = 1f + .018f * lift.value
                scaleY = scaleX
            }) {
                val d = size.width
                val pivot = Offset(.9f*d, .12f*d)
                val end = Offset(.9f*d, .71f*d)
                val chrome = Brush.linearGradient(listOf(Color.DarkGray, Color.White, Color.Gray),
                    pivot - Offset(.05f*d, .04f*d), pivot + Offset(.05f*d, .04f*d))
                drawCircle(chrome, .052f*d, pivot)
                drawCircle(Color.DarkGray, .012f*d, pivot - Offset(.024f*d, 0f))
                drawLine(Color.Black.copy(.55f), pivot, end, .029f*d)
                drawLine(Color.Gray, pivot - Offset(0f,.09f*d), end, .017f*d)
                drawLine(Color.White, pivot, end, .007f*d)
                drawLine(chrome, pivot - Offset(0f,.07f*d), pivot + Offset(0f,.04f*d), .044f*d)
                drawLine(Color(0xFF18181C), end, end + Offset(-.025f*d, .08f*d), .042f*d)
                drawLine(Color.LightGray, end, end + Offset(-.025f*d, .08f*d), .006f*d)
            }
        }
    }
}

@Composable
internal fun PlayerThemeSheet(applied: PlayerTheme, cover: Bitmap?, dismiss: () -> Unit, apply: (PlayerTheme) -> Unit) {
    val choices = PlayerTheme.entries
    val pager = rememberPagerState(initialPage = applied.ordinal) { choices.size }
    val scope = rememberCoroutineScope()
    val reduced = LocalReducedEffects.current
    fun select(index: Int) {
        scope.launch { if (reduced) pager.scrollToPage(index) else pager.animateScrollToPage(index) }
    }
    Dialog(dismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(.94f).fillMaxHeight(.92f).wrapContentHeight()
            .background(Color.Black, RoundedCornerShape(26.dp)).padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Now Playing layout", style = MaterialTheme.typography.titleMedium, color = Color.White)
            BoxWithConstraints(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                val height = minOf(maxHeight, maxWidth * .87f)
                val width = height * .53f
                HorizontalPager(pager, Modifier.height(height), pageSize = PageSize.Fixed(width), pageSpacing = 8.dp,
                    contentPadding = PaddingValues(horizontal = (maxWidth - width) / 2)) { index ->
                    val theme = choices[index]
                    val shape = RoundedCornerShape(18.dp)
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        val distance = abs(pager.currentPage - index + pager.currentPageOffsetFraction).coerceAtMost(1f)
                        scaleX = if (reduced) 1f else 1f - distance * .05f
                        scaleY = scaleX
                        alpha = 1f - distance * .25f
                    }.clip(shape).background(Color(0xFF252529)).clickable { select(index) }
                        .border(2.dp, if (index == pager.currentPage) Color.White else Color.Transparent, shape)) {
                        if (theme == PlayerTheme.Vinyl) VinylDeck(cover, false, Modifier.fillMaxWidth().aspectRatio(1f))
                        else CoverBitmap(cover, Modifier.fillMaxWidth().fillMaxHeight(if (theme == PlayerTheme.Poster) 1f else .65f), 0.dp)
                        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(.78f)))))
                        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = height * .1f), horizontalArrangement = Arrangement.SpaceEvenly) {
                            for (icon in listOf(Symbol.Previous, Symbol.Play, Symbol.Next)) Glyph(icon, Modifier.size(width * .14f))
                        }
                    }
                }
            }
            Box(Modifier.padding(horizontal = 16.dp).background(Color(0xFF1C1C1E), CircleShape).padding(3.dp)) {
                Box(Modifier.fillMaxWidth(1f / choices.size).height(40.dp).graphicsLayer {
                    translationX = size.width * (pager.currentPage + pager.currentPageOffsetFraction)
                }.background(Color(0xFF636366), CircleShape))
                Row {
                    choices.forEachIndexed { index, theme ->
                        Box(Modifier.weight(1f).height(40.dp).clip(CircleShape)
                            .selectable(index == pager.currentPage, role = Role.RadioButton) { select(index) }, contentAlignment = Alignment.Center) {
                            Text(theme.name, color = Color.White, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
            Row(Modifier.align(Alignment.End).padding(end = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(dismiss) { Text("Cancel", color = Color.White) }
                Button({ apply(choices[pager.currentPage]) }, enabled = !pager.isScrollInProgress,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)) { Text("Apply") }
            }
        }
        }
    }
}
