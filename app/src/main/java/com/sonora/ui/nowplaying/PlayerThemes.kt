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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.IntSize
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

internal fun platterAngle(angle: Float, elapsedNs: Long, speed: Float): Float =
    (angle + elapsedNs.coerceIn(0L, 50_000_000L) * 15f / 1_000_000_000f * speed) % 360f

@Composable
internal fun VinylDeck(cover: Bitmap?, playing: Boolean, modifier: Modifier, trackId: String? = null, suspended: Boolean = false, wide: Boolean = false, tint: Color = Color.Transparent) {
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
                angle = platterAngle(angle, now - previous, speed.value)
                previous = now
            }
        }
    }
    val playAngle = if (wide) 29f else 25f
    val arm = remember { Animatable(20f) }
    val lift = remember { Animatable(1f) }
    var played by remember(trackId) { mutableStateOf(false) }
    var previousId by remember { mutableStateOf(trackId) }
    LaunchedEffect(trackId, playing, suspended, reduced, playAngle) {
        if (suspended) return@LaunchedEffect
        val changed = previousId != trackId
        previousId = trackId
        val target = if (playing) playAngle else if (played) playAngle - 2f else 20f
        if (reduced) {
            arm.snapTo(target)
            lift.snapTo(if (playing) 0f else 1f)
        } else {
            if ((!playing || changed) && lift.value < 1f) lift.animateTo(1f, tween(95))
            if (playing && changed) arm.animateTo(20f, tween(140))
            if (arm.value != target) arm.animateTo(target, tween(if (played) 145 else if (changed) 190 else 330))
            if (playing && lift.value > 0f) lift.animateTo(0f, tween(110))
        }
        if (playing) played = true
    }
    BoxWithConstraints(modifier.clipToBounds()) {
        val span = minOf(maxWidth, maxHeight)
        Box(Modifier.size(span).align(Alignment.Center)) {
            Box(Modifier.align(Alignment.Center).size(span * .96f).testTag("vinyl-disc")
                .graphicsLayer { shadowElevation = 8.dp.toPx(); shape = CircleShape }, contentAlignment = Alignment.Center) {
                Spacer(Modifier.matchParentSize().drawWithCache {
                    val shine = Brush.sweepGradient(listOf(Color(0xFF0A0A0C), Color(0xFF343439), Color.Black,
                        Color(0xFF111113), Color(0xFF38383D), Color.Black, Color(0xFF0A0A0C)))
                    val edge = size.width.toInt().coerceIn(1, 1024)
                    val disc = ImageBitmap(edge, edge)
                    val bounds = IntSize(size.width.toInt(), size.height.toInt())
                    CanvasDrawScope().draw(this, layoutDirection, Canvas(disc), androidx.compose.ui.geometry.Size(edge.toFloat(), edge.toFloat())) {
                        drawCircle(shine)
                        drawCircle(tint)
                        drawCircle(Brush.linearGradient(.0f to Color.Transparent, .32f to Color.White.copy(.14f), .37f to Color.Transparent, .68f to Color.White.copy(.18f), .72f to Color.Transparent, 1f to Color.Transparent, start=Offset(0f,size.height),end=Offset(size.width,0f)))
                        for (x in listOf(.16f, .33f, .65f, .85f)) {
                            val start = Offset(size.width * (x - .10f), size.height * .53f)
                            val end = start + Offset(size.width * (.05f + x * .12f), -size.height * .08f)
                            drawCircle(Brush.linearGradient(0f to Color.Transparent, .45f to Color.Black.copy(.18f), .58f to Color.White.copy(.25f), .66f to Color.White.copy(.09f), 1f to Color.Transparent, start=start, end=end))
                        }
                        drawGrooves()
                    }
                    onDrawBehind { drawImage(disc, dstSize = bounds) }
                })
                PlayerCover(cover, Modifier.fillMaxSize(.52f).graphicsLayer {
                    rotationZ = angle
                    shape = CircleShape
                    clip = true
                })
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle(Color.LightGray, size.width * .014f)
                    drawCircle(Color.Black, size.width * .009f)
                }
            }
            Canvas(Modifier.fillMaxSize().graphicsLayer {
                transformOrigin = TransformOrigin(.88f, .15f)
                rotationZ = arm.value
            }) {
                val d = size.width
                val pivot = Offset(.88f*d, .15f*d)
                val shadow = pivot + Offset(.012f, .016f + .015f * lift.value) * d
                rotate(90f, shadow) { drawArm(shadow, d * .68f, d * .9f, Color.Black.copy(.33f)) }
                rotate(90f, pivot) { drawArm(pivot, d * .68f, d * .9f, null) }
            }
        }
    }
}

@Composable
internal fun PlayerThemeSheet(applied: PlayerTheme, cover: Bitmap?, title: String, artist: String, dismiss: () -> Unit, apply: (PlayerTheme) -> Unit) {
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
                val height = minOf(maxHeight, maxWidth * 1.03f)
                val width = height * .48f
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
                        CoverBitmap(cover, Modifier.fillMaxWidth().fillMaxHeight(if (theme == PlayerTheme.Default) .65f else 1f), 0.dp)
                        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Black.copy(if (theme == PlayerTheme.Vinyl) .55f else .06f), Color.Black.copy(.88f)))))
                        if (theme == PlayerTheme.Vinyl) VinylDeck(cover, true, Modifier.fillMaxWidth().padding(top = height * .06f).aspectRatio(1f), suspended = true)
                        if (height >= 200.dp) Column(Modifier.align(Alignment.BottomStart).padding(horizontal = width * .09f).padding(bottom = height * .23f)) {
                            Text(title, maxLines = 1, style = MaterialTheme.typography.labelMedium, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Text(artist, maxLines = 1, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(.72f), overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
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
