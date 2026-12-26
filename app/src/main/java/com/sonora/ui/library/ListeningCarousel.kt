package com.sonora.ui.library

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.data.history.durationLabel
import com.sonora.ui.CoverBitmap
import com.sonora.ui.Glyph
import com.sonora.ui.Symbol
import com.sonora.ui.nowplaying.PlayerArtwork
import com.sonora.ui.rememberCoverBitmap
import com.sonora.ui.theme.LocalReducedEffects
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val cardTitles = listOf("TIME LISTENED", "TOP SONG", "TOP ARTIST", "TOP ALBUM")

/** TIME LISTENED and TOP SONG wash from the Top Song art (hero); ARTIST/ALBUM fall back to it. */
internal fun statBackdropArtwork(index: Int, hero: PlayerArtwork?, art: PlayerArtwork?): PlayerArtwork? =
    if (index < 2) hero else art ?: hero

private val statScrimBrush = Brush.horizontalGradient(listOf(
    Color(0xD10C0C11), Color(0x940C0C11), Color(0x6B17171F)))

@Composable
internal fun ListeningCarousel(
    insights: ListeningInsights, firstPlay: Long?, name: String, handle: String?,
    open: () -> Unit, hero: PlayerArtwork? = null,
) {
    val since = remember(firstPlay) {
        firstPlay?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("MM/yy", Locale.ROOT)) }
    }
    val shape = RoundedCornerShape(24.dp)
    val reduced = LocalReducedEffects.current
    LazyRow(Modifier.testTag("replay-carousel"), contentPadding = PaddingValues(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(4, key = { cardTitles[it] }) { index ->
            val rank = when (index) { 1 -> insights.song; 2 -> insights.artist; 3 -> insights.album; else -> null }
            val cover = rememberCoverBitmap(rank?.track, 96)
            val art by produceState<PlayerArtwork?>(null, cover, reduced, index) {
                value = if (reduced || index < 2 || cover == null) null
                    else withContext(Dispatchers.Default) { PlayerArtwork.from(cover) }
            }
            val wash = if (reduced) null else statBackdropArtwork(index, hero, art)?.wash
            Box(Modifier.fillParentMaxWidth(.89f).clip(shape).background(Color(0xFF272630))
                .border(1.dp, Color.White.copy(.12f), shape)
                .clickable(role = Role.Button, onClickLabel = "Open Replay", onClick = open)) {
                if (wash != null) Image(remember(wash) { wash.asImageBitmap() }, null,
                    Modifier.matchParentSize().graphicsLayer { scaleX = 1.14f; scaleY = 1.14f },
                    contentScale = ContentScale.Crop, alpha = .44f)
                Box(Modifier.matchParentSize().background(statScrimBrush))
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    Column(Modifier.fillMaxWidth().heightIn(min = 180.dp).padding(18.dp),
                        verticalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(cardTitles[index], Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                            if (index == 0 && since != null) Text("SINCE $since", style = MaterialTheme.typography.labelSmall)
                            Glyph(Symbol.Chevron, Modifier.padding(start = 6.dp).size(16.dp))
                        }
                        Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                val title = if (index == 0) durationLabel(insights.listenedMs) else rank?.name ?: "No plays yet"
                                val subtitle = if (index == 0) handle?.takeIf { it.isNotBlank() } ?: name else rank?.detail
                                Text(title, style = if (index == 0) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = if (index == 2 && subtitle.isNullOrBlank()) 2 else 1,
                                    overflow = TextOverflow.Ellipsis)
                                if (!subtitle.isNullOrBlank()) Text(subtitle, color = Color.White.copy(.85f),
                                    style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (cover != null) CoverBitmap(cover, Modifier.padding(start = 10.dp).size(60.dp),
                                cornerRadius = if (index == 2) 30.dp else 12.dp)
                        }
                        val plays = if (index == 0) insights.plays else rank?.plays ?: 0
                        val count = if (plays == 1L) "1 play" else "$plays plays"
                        Text(if (index == 0) "$count · All time" else "${durationLabel(rank?.listenedMs ?: 0)} · $count",
                            style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}
