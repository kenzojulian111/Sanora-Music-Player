package com.sonora.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import com.sonora.addon.AddonSong
import com.sonora.data.Track
import com.sonora.player.AddonSearchUiState
import com.sonora.player.DriveSearchUiState
import com.sonora.player.LibraryState
import com.sonora.player.YtmExploreUiState
import com.sonora.player.YtmSearchUiState
import com.sonora.ui.LocalDockClearance
import com.sonora.ui.Symbol
import com.sonora.ui.SymbolButton
import com.sonora.ui.components.SearchField
import com.sonora.ui.isHiRes
import com.sonora.ytm.YtmMoodSection
import com.sonora.ytm.YtmSong

internal sealed interface SearchContent {
    data class Browse(val sections: List<YtmMoodSection>) : SearchContent
    data class Results(val query: String) : SearchContent
}

internal fun searchContent(query: String, sections: List<YtmMoodSection>): SearchContent {
    if (query.isNotBlank()) return SearchContent.Results(query.trim())
    // Keep localized provider titles and all original endpoints intact.
    return SearchContent.Browse(sections.sortedBy {
        when (it.title.lowercase()) {
            "moods & moments" -> 0
            "genres" -> 1
            else -> 2
        }
    })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchScreen(
    query: String, onQuery: (String) -> Unit, focusRequester: FocusRequester,
    active: Boolean, onRefresh: () -> Unit,
    catalogue: YtmExploreUiState, onRetry: () -> Unit, onYtmMood: (String, String?) -> Unit,
    library: LibraryState, searchResults: List<Track>, currentId: String?,
    onOpen: (String, String?) -> Unit, onPlay: (List<Track>, String) -> Unit,
    playing: Boolean, pauseLocal: () -> Unit,
    ytmSearchState: YtmSearchUiState, onPlayYtmSong: (YtmSong) -> Unit,
    addonSearchState: AddonSearchUiState, onPlayAddonSong: (AddonSong) -> Unit,
    driveSearchState: DriveSearchUiState, onPlayDrive: (String, String?) -> Unit,
) {
    val content = remember(query, catalogue.sections) { searchContent(query, catalogue.sections) }
    // Both states belong to the root's SaveableStateProvider, outside the animated swap.
    val browseState = rememberLazyGridState()
    val resultsState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    var showDrive by rememberSaveable { mutableStateOf(false) }
    var smartHiRes by rememberSaveable { mutableStateOf(false) }
    var smartRecent by rememberSaveable { mutableStateOf(false) }
    var smartUnplayed by rememberSaveable { mutableStateOf(false) }
    var smartCue by rememberSaveable { mutableStateOf(false) }
    val playedIds = remember(library.history) { library.history.map { it.trackId }.toSet() }
    val smartDisplayed = remember(searchResults, smartHiRes, smartRecent, smartUnplayed, smartCue, playedIds) {
        var r = searchResults
        if (smartHiRes) r = r.filter { it.isHiRes }
        if (smartCue) r = r.filter { it.endFrame != null }
        if (smartUnplayed) r = r.filter { it.id !in playedIds }
        if (smartRecent) r = r.sortedByDescending { it.addedAt }
        r
    }
    var searchFilter by rememberSaveable { mutableStateOf(LocalFilter.All) }
    var searchScope by rememberSaveable { mutableStateOf(SearchScope.Local) }
    fun changeQuery(value: String) {
        if (query != value) resultsState.requestScrollToItem(0)
        onQuery(value)
    }
    BackHandler(enabled = active && !showDrive && (focused || query.isNotEmpty())) {
        changeQuery("")
        focusManager.clearFocus()
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Search", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
            SymbolButton(Symbol.Refresh, "Rescan local library", onRefresh)
            SymbolButton(Symbol.Folder, "Google Drive", { showDrive = true })
        }
        SearchField(
            onFocusChange = { focused = it },
            query = query, onQueryChange = ::changeQuery, focusRequester = focusRequester,
            placeholder = "Search music or paste a link",
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
        )
        val bottom = maxOf(LocalDockClearance.current, WindowInsets.ime.asPaddingValues().calculateBottomPadding())
        CompositionLocalProvider(LocalDockClearance provides bottom) {
            AnimatedContent(
                targetState = content,
                contentKey = { it is SearchContent.Browse },
                transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(100)) },
                label = "Search catalogue and results",
            ) { page ->
                when (page) {
                    is SearchContent.Browse -> SearchBrowse(
                        sections = page.sections, loading = catalogue.loading, state = browseState, onRetry = onRetry,
                        onYtmMood = { id, params -> focusManager.clearFocus(); onYtmMood(id, params) },
                    )
                    is SearchContent.Results -> {
                        val searchAlbumGroups = remember(library.tracks) { library.tracks.groupBy(::albumKey) }
                        LazyColumn(
                            Modifier.fillMaxSize(), state = resultsState,
                            contentPadding = PaddingValues(bottom = bottom + 16.dp),
                        ) {
                            item(key = "search-scope-toggle") {
                                SearchSources(searchScope) { searchScope = it }
                            }
                            if (searchScope == SearchScope.Local) {
                                item(key = "smart-chips") {
                                    LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        item {
                                            FilterChip(smartHiRes, { smartHiRes = !smartHiRes }, label = { Text("24-bit Hi-Res", style = MaterialTheme.typography.labelMedium) }, shape = RoundedCornerShape(50))
                                        }
                                        item {
                                            FilterChip(smartRecent, { smartRecent = !smartRecent }, label = { Text("Recently Added", style = MaterialTheme.typography.labelMedium) }, shape = RoundedCornerShape(50))
                                        }
                                        item {
                                            FilterChip(smartUnplayed, { smartUnplayed = !smartUnplayed }, label = { Text("Unplayed", style = MaterialTheme.typography.labelMedium) }, shape = RoundedCornerShape(50))
                                        }
                                        item {
                                            FilterChip(smartCue, { smartCue = !smartCue }, label = { Text("CUE", style = MaterialTheme.typography.labelMedium) }, shape = RoundedCornerShape(50))
                                        }
                                    }
                                }
                                searchResultsItems(
                                    page.query, smartDisplayed, library, searchAlbumGroups, currentId, playing, onOpen, onPlay,
                                    searchFilter, { searchFilter = it },
                                )
                            }
                            streamingSearchItems(
                                page.query, pauseLocal, ytmSearchState, onPlayYtmSong, addonSearchState, onPlayAddonSong, driveSearchState, onPlayDrive,
                                sections = when (searchScope) {
                                    SearchScope.Local -> setOf(SearchSection.Drive)
                                    SearchScope.YoutubeMusic -> setOf(SearchSection.YoutubeMusic)
                                    SearchScope.Addons -> setOf(SearchSection.Addons)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
    if (showDrive) ModalBottomSheet(onDismissRequest = { showDrive = false }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            DriveImportSection(
                onPlayDrive = { id, name -> showDrive = false; onPlayDrive(id, name) },
                onOpenFolder = { folderId ->
                    showDrive = false
                    searchScope = SearchScope.Local
                    changeQuery("https://drive.google.com/drive/folders/$folderId")
                },
            )
        }
    }
}

@Composable
private fun SearchSources(selected: SearchScope, onSelect: (SearchScope) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SearchScope.entries.forEach { option ->
            item {
                FilterChip(
                    selected = selected == option,
                    onClick = { onSelect(option) },
                    label = { Text(when (option) {
                        SearchScope.Local -> "Local"
                        SearchScope.YoutubeMusic -> "YouTube Music"
                        SearchScope.Addons -> "Addons"
                    }, style = MaterialTheme.typography.labelMedium) },
                    shape = RoundedCornerShape(50), border = null,
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant, selectedContainerColor = Color.White,
                        selectedLabelColor = Color.Black, labelColor = MaterialTheme.colorScheme.onSurface,
                    ),
                )
            }
        }
    }
}
