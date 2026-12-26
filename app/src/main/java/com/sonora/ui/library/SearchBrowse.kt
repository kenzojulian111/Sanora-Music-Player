package com.sonora.ui.library

import androidx.compose.ui.res.stringResource
import com.sonora.R
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.sonora.ui.LocalDockClearance
import com.sonora.ui.theme.SonoraTokens
import com.sonora.ytm.YtmMoodItem
import com.sonora.ytm.YtmMoodSection

@Composable
internal fun SearchBrowse(
    sections: List<YtmMoodSection>,
    loading: Boolean,
    state: LazyGridState,
    onRetry: () -> Unit,
    onYtmMood: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
    recent: (@Composable () -> Unit)? = null,
) {
    val padding = PaddingValues(start = 24.dp, end = 24.dp, top = 12.dp, bottom = LocalDockClearance.current + 16.dp)
    // Measuring a placeholder with the restored grid state would reset its scroll position.
    if (sections.isEmpty()) {
        Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding)) {
            recent?.invoke()
            if (loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                Text(
                    stringResource(R.string.browse_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onRetry) { Text("Try again") }
            }
        }
        return
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = modifier.fillMaxSize(),
        state = state,
        contentPadding = padding,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (recent != null) item(key = "recent", span = { GridItemSpan(maxLineSpan) }) { recent() }
        sections.forEachIndexed { sectionIndex, section ->
            item(key = "heading:$sectionIndex", span = { GridItemSpan(maxLineSpan) }, contentType = "heading") {
                Text(
                    section.title,
                    Modifier.padding(top = if (sectionIndex == 0) 0.dp else 16.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            // Several categories share a browse ID, with the exact shelf selected by params.
            itemsIndexed(section.items, key = { index, _ -> "category:$sectionIndex:$index" }) { _, mood ->
                CategoryCard(mood) { onYtmMood(mood.browseId, mood.params) }
            }
        }
    }
}

private val cardBase = Color(0xFF141416)
private val artworkShade = Brush.verticalGradient(
    0f to cardBase.copy(alpha = .24f),
    .54f to cardBase.copy(alpha = .66f),
    1f to cardBase.copy(alpha = .96f),
)
private val cardRim = BorderStroke(
    SonoraTokens.HairlineWidth,
    Brush.verticalGradient(listOf(SonoraTokens.RimTop, SonoraTokens.RimBottom)),
)

@Composable
private fun CategoryCard(mood: YtmMoodItem, onClick: () -> Unit) {
    val tint = mood.stripeColor?.let { Color(it.toInt()) } ?: SonoraTokens.Accent
    Surface(
        onClick = onClick,
        modifier = Modifier.semantics { role = Role.Button },
        shape = RoundedCornerShape(SonoraTokens.CardRadius),
        color = cardBase,
        border = cardRim,
    ) {
        Box(Modifier.fillMaxWidth().heightIn(min = 96.dp)) {
            mood.artworkUrl?.let { url ->
                AsyncImage(
                    model = rememberLibraryArtwork(url, CoverSize.Card),
                    contentDescription = null,
                    modifier = Modifier.matchParentSize(),
                    contentScale = ContentScale.Crop,
                )
                Spacer(Modifier.matchParentSize().background(artworkShade))
            }
            Spacer(Modifier.matchParentSize().background(
                Brush.linearGradient(listOf(tint.copy(alpha = .16f), tint.copy(alpha = .02f))),
            ))
            if (mood.artworkUrl == null) {
                Spacer(Modifier.padding(14.dp).size(24.dp, 3.dp).background(tint.copy(alpha = .8f), RoundedCornerShape(50)))
            }
            Text(
                mood.label,
                Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 28.dp, bottom = 12.dp),
                style = MaterialTheme.typography.titleSmall,
                color = SonoraTokens.TextPrimary,
            )
        }
    }
}
