package com.sonora.ui.library

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.data.Track
import com.sonora.ui.*
import com.sonora.ui.glass.LiquidGlassTier
import com.sonora.ui.glass.SonoraGlassBackdrop
import com.sonora.ui.glass.SonoraLiquidGlassSurface
import com.sonora.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val detailBase = SonoraTokens.CanvasAmoled

// Both the wash and radial glow end on the same black as the list, with 15% to spare.
internal val detailScrimStops = arrayOf(
    0f to detailBase.copy(alpha = .24f),
    .25f to detailBase.copy(alpha = .12f),
    .52f to detailBase.copy(alpha = .49f),
    .72f to detailBase.copy(alpha = .88f),
    .85f to detailBase,
    1f to detailBase,
)

internal fun detailScrollProgress(firstIndex: Int, offset: Int, heroHeight: Int): Float = when {
    firstIndex > 0 -> 1f
    heroHeight <= 0 -> 0f
    else -> (offset.toFloat() / heroHeight).coerceIn(0f, 1f)
}

@Composable
internal fun LibraryGlassActions(content: @Composable RowScope.() -> Unit) {
    SonoraLiquidGlassSurface(tier = LiquidGlassTier.LENS) {
        Row(verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

@Composable
internal fun LibraryShuffleButton(modifier: Modifier, enabled: Boolean, onShuffle: () -> Unit) {
    val presses = remember { MutableInteractionSource() }
    SonoraLiquidGlassSurface(modifier.height(48.dp).sonoraPressScale(presses), tier = LiquidGlassTier.CHROME) {
        TextButton(onShuffle, Modifier.fillMaxSize(), enabled, interactionSource = presses, shape = CircleShape,
            contentPadding = PaddingValues(0.dp), colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) {
            Glyph(Symbol.Shuffle, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Shuffle", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun DetailBackdrop(atmosphere: StatAtmosphere?, progress: State<Float>) {
    val reduced = rememberReduceMotionEnabled()
    val parallax = !reduced && !LocalReducedEffects.current
    // Start the glow when preparation finishes, even if the header has already settled.
    Crossfade(atmosphere, Modifier.fillMaxWidth().height(640.dp).graphicsLayer {
        clip = true
        translationY = if (parallax) -64.dp.toPx() * progress.value else 0f
        alpha = 1f - progress.value
    }, tween(motionDuration(SonoraMotion.Glow, reduced), easing = SonoraMotion.FluidDecelerate), label = "Detail artwork") { art ->
        if (art != null) Box(Modifier.fillMaxSize().background(art.base).drawWithCache {
            val glow = Brush.radialGradient(listOf(art.accent.copy(.28f), art.accent.copy(0f)),
                Offset(size.width * .5f, size.height * .22f), size.width * .85f)
            val fade = Brush.verticalGradient(*detailScrimStops)
            onDrawWithContent {
                drawContent()
                drawRect(glow)
                drawRect(fade)
            }
        }) {
            Image(art.wash, null, Modifier.fillMaxSize().scale(1.3f), contentScale = ContentScale.Crop, alpha = .50f)
        }
    }
}

@Composable
internal fun DetailScreen(
    title: String, cover: Bitmap?, lines: List<String>, enabled: Boolean,
    onBack: () -> Unit, onPlay: () -> Unit, onShuffle: () -> Unit,
    toolbar: @Composable RowScope.() -> Unit,
    albumId: String? = null, badge: @Composable BoxScope.() -> Unit = {},
    extraAction: @Composable () -> Unit = {}, status: @Composable () -> Unit = {},
    tracks: LazyListScope.() -> Unit,
) {
    val entrance = rememberDetailEntrance()
    val list = rememberLazyListState()
    val progress = remember(list) {
        derivedStateOf {
            detailScrollProgress(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset,
                list.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 0)
        }
    }
    // Reuse the same pre-blurred 96 px wash and accent for both the header and fallback glass.
    val atmosphere by produceState<StatAtmosphere?>(null, cover) {
        value = if (cover == null) null else withContext(Dispatchers.Default) {
            StatArtworkCache.prepare(StatArtKey("detail", cover.generationId.toLong()), cover)
        }
    }
    SonoraGlassBackdrop(atmosphere?.accent, wash = {
        Box(Modifier.fillMaxSize().background(detailBase)) { DetailBackdrop(atmosphere, progress) }
    }) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                LibraryGlassActions { SymbolButton(Symbol.Back, "Back", onBack) }
                Text(title, Modifier.weight(1f).padding(horizontal = 12.dp).graphicsLayer {
                    alpha = ((progress.value - .65f) / .25f).coerceIn(0f, 1f)
                },
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
                LibraryGlassActions(toolbar)
            }
            status()
            LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(bottom = LocalDockClearance.current)) {
                item(key = "detail-hero") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
                        val shape = RoundedCornerShape(20.dp)
                        Box(Modifier.align(Alignment.CenterHorizontally).size(210.dp).albumMotion(albumId).then(entrance.cover)
                            .shadow(12.dp, shape).clip(shape).border(1.dp, Color.White.copy(.10f), shape)) {
                            Crossfade(cover, Modifier.fillMaxSize(),
                                tween(motionDuration(SonoraMotion.Tab, rememberReduceMotionEnabled()), easing = SonoraMotion.FluidDecelerate),
                                label = "Detail cover") { bitmap ->
                                CoverBitmap(bitmap, Modifier.fillMaxSize(), 20.dp)
                            }
                            badge()
                        }
                        Text(title, Modifier.fillMaxWidth().padding(top = 18.dp), textAlign = TextAlign.Start,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        lines.forEach { line ->
                            Text(line, Modifier.fillMaxWidth().padding(top = 4.dp), textAlign = TextAlign.Start,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(.78f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                stickyHeader(key = "detail-actions") {
                    // Only mask rows sliding behind pinned controls, never darken a strip of the glow.
                    Row(Modifier.fillMaxWidth().drawBehind { if (progress.value >= 1f) drawRect(detailBase) }
                        .padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val pill = Modifier.weight(1f).height(48.dp)
                        val playPress = remember { MutableInteractionSource() }
                        Button(onPlay, pill.sonoraPressScale(playPress), enabled, interactionSource = playPress, shape = CircleShape, contentPadding = PaddingValues(0.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = SonoraTokens.Accent, contentColor = Color.Black)) {
                            Glyph(Symbol.Play, Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Play", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        LibraryShuffleButton(Modifier.weight(1f), enabled, onShuffle)
                        extraAction()
                    }
                }
                if (enabled) item(key = "detail-tracks") {
                    Text("Tracks", Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 2.dp, bottom = 10.dp),
                        style = MaterialTheme.typography.titleLarge)
                }
                tracks()
            }
        }
    }
}

@Composable
internal fun DetailTrackRow(
    modifier: Modifier, track: Track, active: Boolean, onClick: () -> Unit,
    artwork: @Composable () -> Unit, actions: @Composable BoxScope.() -> Unit,
) {
    Row(modifier.fillMaxWidth().clickable(onClick = onClick)
        .padding(start = 24.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(46.dp).clip(RoundedCornerShape(11.dp)).background(SonoraTokens.SurfaceFlat)) {
            artwork()
            if (active) MiniEqualizer(Modifier.align(Alignment.Center))
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(track.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium,
                color = if (active) MaterialTheme.colorScheme.primary else Color.White)
            Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (track.durationMs > 0) Text(time(track.durationMs), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(content = actions)
    }
}
