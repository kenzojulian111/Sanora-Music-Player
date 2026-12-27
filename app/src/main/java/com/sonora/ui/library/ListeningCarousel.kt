package com.sonora.ui.library

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonora.R
import com.sonora.data.history.durationLabel
import com.sonora.ui.CoverBitmap
import com.sonora.ui.Glyph
import com.sonora.ui.Symbol
import com.sonora.ui.rememberCoverBitmap
import com.sonora.ui.theme.SonoraAppMotion
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val cardTitles = listOf("TIME LISTENED", "TOP SONG", "TOP ARTIST", "TOP ALBUM")

internal fun <T> statBackdropArtwork(index: Int, hero: T?, art: T?): T? =
    if (index < 2) hero else art ?: hero

internal fun listeningMinutes(ms: Long): String =
    NumberFormat.getIntegerInstance(Locale.US).format(ms.coerceAtLeast(0) / 60_000)

internal fun memberSince(firstPlay: Long?, zone: ZoneId = ZoneId.systemDefault()): String? =
    firstPlay?.let { Instant.ofEpochMilli(it).atZone(zone).format(DateTimeFormatter.ofPattern("MM/yy", Locale.ROOT)) }

private val cardShape = RoundedCornerShape(24.dp)
private val glassRim = Brush.verticalGradient(listOf(Color.White.copy(.12f), Color.White.copy(.10f)))

@Composable
private fun Atmosphere(source: StatArtKey?, cover: Bitmap?, reduced: Boolean, modifier: Modifier) {
    val art by produceState<StatAtmosphere?>(null, source, cover) {
        value = if (cover == null || source == null) null else withContext(Dispatchers.Default) {
            StatArtworkCache.prepare(source, cover)
        }
    }
    Crossfade(art, modifier.background(ObsidianBase), tween(if (reduced) 0 else 300), label = "Card artwork") { layer ->
        val base = layer?.base ?: ObsidianBase
        Box(Modifier.fillMaxSize().background(base).drawWithCache {
            if (layer == null) return@drawWithCache onDrawWithContent { drawContent() }
            val glow = Brush.radialGradient(
                listOf(layer.accent.copy(GLOW_ALPHA), layer.accent.copy(0f)),
                Offset(size.width * .81f, size.height * .16f), size.width * .84f,
            )
            val obsidian = Color(0xFF0D0D11)
            val shade = Brush.horizontalGradient(listOf(obsidian.copy(SCRIM_DARK), obsidian.copy(SCRIM_LIGHT)))
            val vignette = Brush.verticalGradient(listOf(Color.Black.copy(.06f), Color.Transparent, Color.Black.copy(.14f)))
            onDrawWithContent {
                drawContent()
                drawRect(glow)
                drawRect(shade)
                drawRect(vignette)
            }
        }) {
            if (layer != null) Image(layer.wash, null,
                Modifier.matchParentSize().graphicsLayer { scaleX = 1.14f; scaleY = 1.14f },
                contentScale = ContentScale.Crop, alpha = WASH_ALPHA)
        }
    }
}

@Composable
internal fun ListeningCarousel(
    insights: ListeningInsights, firstPlay: Long?, name: String, handle: String?,
    open: () -> Unit, hero: Bitmap? = null,
) {
    val since = remember(firstPlay) { memberSince(firstPlay) }
    val minutes = remember(insights.listenedMs) { listeningMinutes(insights.listenedMs) }
    val reduced = SonoraAppMotion.systemAnimationsDisabled
    val height = 216.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    LazyRow(Modifier.testTag("replay-carousel"), contentPadding = PaddingValues(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(4, key = { cardTitles[it] }) { index ->
            val rank = when (index) {
                1 -> insights.song
                2 -> insights.artist
                3 -> insights.album
                else -> null
            }
            val own = if (index >= 2) rememberCoverBitmap(rank?.track, 96) else null
            val cover = statBackdropArtwork(index, hero, own)
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            val scale by animateFloatAsState(if (pressed && !reduced) .975f else 1f, tween(110), label = "Card press")
            Box(Modifier.fillParentMaxWidth(.89f).height(height)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(cardShape).border(1.dp, glassRim, cardShape)
                .clickable(interaction, indication = null, role = Role.Button, onClickLabel = "Open Replay", onClick = open)) {
                val source = if (own != null) rank?.track else insights.song?.track
                Atmosphere(remember(source) { source?.statArtKey() }, cover, reduced, Modifier.matchParentSize())
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.SpaceBetween) {
                        Row(Modifier.heightIn(min = 26.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(cardTitles[index], Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                                letterSpacing = 1.25.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (index == 0) {
                                // Remove adaptive-icon safe padding around the original monochrome mark.
                                Icon(painterResource(R.drawable.sonora_mono), null,
                                    Modifier.size(26.dp).graphicsLayer { scaleX = 2.1f; scaleY = 2.1f },
                                    tint = Color.White.copy(.88f))
                            } else Glyph(Symbol.Chevron, Modifier.size(16.dp))
                        }
                        val plays = if (index == 0) insights.plays else rank?.plays ?: 0
                        val count = if (plays == 1L) "1 play" else "$plays plays"
                        if (index == 0) {
                            Column {
                                Text(minutes, style = MaterialTheme.typography.displayLarge.copy(
                                    fontFeatureSettings = "tnum", fontWeight = FontWeight.Bold,
                                    fontSize = 50.sp, lineHeight = 54.sp), maxLines = 1)
                                Text("MINUTES LISTENED", style = MaterialTheme.typography.labelSmall, letterSpacing = 1.sp)
                            }
                            Row(verticalAlignment = Alignment.Bottom) {
                                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(handle?.takeIf { it.isNotBlank() } ?: name, style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("$count · All time", style = MaterialTheme.typography.labelMedium)
                                }
                                if (since != null) Column(horizontalAlignment = Alignment.End) {
                                    Text("MEMBER SINCE", style = MaterialTheme.typography.labelSmall)
                                    Text(since, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                }
                            }
                        } else {
                            RankSummary(rank, cover, index == 2)
                            Text("${durationLabel(rank?.listenedMs ?: 0)} · $count", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RankSummary(rank: ListeningRank?, cover: Bitmap?, artist: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(rank?.name ?: "No plays yet", style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!rank?.detail.isNullOrBlank()) Text(rank.detail, style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (cover != null && rank != null) {
            val shape = if (artist) CircleShape else RoundedCornerShape(14.dp)
            CoverBitmap(cover, Modifier.size(76.dp).shadow(6.dp, shape).border(1.dp, Color.White.copy(.21f), shape),
                cornerRadius = if (artist) 38.dp else 14.dp)
        }
    }
}
