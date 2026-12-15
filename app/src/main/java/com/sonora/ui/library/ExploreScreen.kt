package com.sonora.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonora.data.Track
import com.sonora.player.YtmExploreUiState
import com.sonora.ui.CoverArt
import com.sonora.ui.LocalDockClearance
import com.sonora.ytm.YtmMoodItem

/**
 * The Explore page: YouTube Music moods & genres as colour-stripe tiles.
 * This is a destination of its own (the dock's second tab), separate from
 * the Library page's listening stats and playlists.
 */
@Composable
internal fun ExploreScreen(
    ytmExplore: YtmExploreUiState = YtmExploreUiState(),
    onYtmMood: (String, String?) -> Unit = { _, _ -> },
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = LocalDockClearance.current),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        item {
            Text(
                "Explore",
                Modifier.padding(start = 24.dp, top = 20.dp),
                style = MaterialTheme.typography.headlineLarge,
            )
        }
        if (ytmExplore.loading) item(key = "ytm-explore-loading") {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 24.dp))
        }
        if (ytmExplore.sections.isEmpty() && !ytmExplore.loading) {
            item(key = "ytm-explore-empty") {
                Text(
                    "Moods and genres are unavailable right now. Check your connection and reopen Explore.",
                    Modifier.padding(horizontal = 24.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        ytmExplore.sections.forEach { section ->
            item(key = "ytm-explore:" + section.title) {
                Column(Modifier.padding(horizontal = 24.dp)) {
                    Text(section.title, style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(12.dp))
                    section.items.chunked(2).forEach { rowItems ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            rowItems.forEach { mood ->
                                YtmMoodTile(mood, Modifier.weight(1f)) { onYtmMood(mood.browseId, mood.params) }
                            }
                            if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }
    }
}

/** One mood/genre tile: colour stripe at the left, category artwork at the right. */
@Composable
private fun YtmMoodTile(mood: YtmMoodItem, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val stripe = mood.stripeColor?.let { Color(it.toInt()) } ?: MaterialTheme.colorScheme.surfaceVariant
    val onStripe = if ((0.299f * stripe.red + 0.587f * stripe.green + 0.114f * stripe.blue) > .6f) Color.Black else Color.White
    Surface(onClick = onClick, modifier = modifier.height(92.dp), shape = RoundedCornerShape(16.dp), color = stripe.copy(alpha = .85f)) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(.42f).fillMaxHeight().background(stripe)) {
                Text(
                    mood.label,
                    Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                    color = onStripe,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = if (mood.label.length > 6) 11.sp else 14.sp,
                        lineHeight = 14.sp,
                    ),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(Modifier.weight(.58f).fillMaxHeight()) {
                if (mood.artworkUrl != null) {
                    CoverArt(
                        Track("", "", mood.label, "", "", 0, null, mood.artworkUrl),
                        Modifier.fillMaxSize(),
                        cornerRadius = 0.dp,
                        pixels = 400,
                    )
                } else {
                    Box(Modifier.fillMaxSize().background(stripe.copy(alpha = .55f)))
                }
                Box(Modifier.fillMaxSize().background(stripe.copy(alpha = .18f)))
            }
        }
    }
}
