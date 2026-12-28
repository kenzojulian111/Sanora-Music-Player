package com.sonora.ui.library

import com.sonora.ui.glass.*

import androidx.compose.ui.res.stringResource
import com.sonora.R
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import com.sonora.data.*
import androidx.compose.ui.platform.LocalContext
import com.sonora.player.DriveSearchUiState
import com.sonora.player.LibraryState
import com.sonora.player.YtmExploreUiState
import com.sonora.player.YtmSearchUiState
import com.sonora.ui.LocalDockClearance
import com.sonora.ui.Symbol
import com.sonora.ui.SymbolButton
import com.sonora.ui.components.SearchField
import com.sonora.ui.theme.SonoraMotion
import com.sonora.ui.theme.motionDuration
import com.sonora.ui.theme.rememberReduceMotionEnabled
import com.sonora.player.isDriveInput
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalAnimationApi::class)
@Composable
internal fun SearchScreen(
    query: String, onQuery: (String) -> Unit, focusRequester: FocusRequester,
    active: Boolean, onRefresh: () -> Unit, catalogue: YtmExploreUiState, onRetry: () -> Unit, onYtmMood: (String, String?) -> Unit,
    library: LibraryState, searchResults: List<Track>, currentId: String?,
    onOpen: (String, String?) -> Unit, onPlay: (List<Track>, String) -> Unit,
    playing: Boolean, pauseLocal: () -> Unit,
    ytmSearchState: YtmSearchUiState, onPlayYtmSong: (YtmSong) -> Unit,
    driveSearchState: DriveSearchUiState, onPlayDrive: (String, String?) -> Unit,
    driveImport: com.sonora.data.DriveImport? = null,
) {
    val content = remember(query, catalogue.sections) { searchContent(query, catalogue.sections) }
    // Both states belong to the root's SaveableStateProvider, outside the animated swap.
    val browseState = rememberLazyGridState()
    val resultsState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current.applicationContext
    val history = remember(context) { RecentSearches.open(context) }
    val entries by history.items.collectAsState()
    var focused by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val recent = visibleRecent(entries, query, focused, expanded)
    val local = remember(library) { library.localSearchLibrary() }
    val select = rememberSearchSelection(history, local, onOpen, onPlay, onYtmMood) { song ->
        pauseLocal()
        onPlayYtmSong(song)
    }
    val recentSection: (@Composable () -> Unit)? = if (recent.isEmpty()) null else ({
        RecentSearchSection(recent, entries.size > recent.size, { expanded = true },
            { select(it, null) }, history::remove, { expanded = false; history.clear() })
    })
    var showDrive by rememberSaveable { mutableStateOf(false) }
    val matches = remember(searchResults) { searchResults.localTracks() }
    var showAll by rememberSaveable(query) { mutableStateOf(false) }
    fun changeQuery(value: String) {
        if (query != value) {
            resultsState.requestScrollToItem(0)
            if (value.isBlank() && entries.isNotEmpty()) browseState.requestScrollToItem(0)
            expanded = false
        }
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
            DriveButton { showDrive = true }
        }
        driveImport?.let { DriveStatus(it) }
        SearchField(
            onFocusChange = {
                focused = it
                expanded = false
                if (it && entries.isNotEmpty()) browseState.requestScrollToItem(0)
            },
            query = query, onQueryChange = ::changeQuery, focusRequester = focusRequester,
            placeholder = stringResource(R.string.search_music),
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
        )
        val bottom = maxOf(LocalDockClearance.current, WindowInsets.ime.asPaddingValues().calculateBottomPadding())
        CompositionLocalProvider(LocalDockClearance provides bottom) {
            val reduced = rememberReduceMotionEnabled()
            val fade = tween<Float>(motionDuration(SonoraMotion.Tab, reduced), easing = SonoraMotion.FluidDecelerate)
            // Switch pages only on entering or leaving a query. The remote section can
            // crossfade independently, keeping one live LazyColumn and local results.
            updateTransition(content, label = "Search catalogue and results").Crossfade(
                contentKey = { it is SearchContent.Browse },
                animationSpec = fade,
            ) { page ->
                when (page) {
                    is SearchContent.Browse -> SearchBrowse(
                        recent = recentSection,
                        sections = page.sections, loading = catalogue.loading, state = browseState, onRetry = onRetry,
                        onYtmMood = { id, params -> focusManager.clearFocus(); onYtmMood(id, params) },
                    )
                    is SearchContent.Results -> {
                        LazyColumn(
                            Modifier.fillMaxSize(), state = resultsState,
                            contentPadding = PaddingValues(bottom = bottom + 16.dp),
                        ) {
                            val state = resultSections(page.query, ytmSearchState, matches.isNotEmpty())
                            if (state.sections.isEmpty()) {
                                item(key = "imports") {
                                    Box(Modifier.padding(24.dp)) {
                                        ImportedPlaylists(query = page.query, emptyMessage = stringResource(R.string.no_results),
                                            onSearchSelect = { select(it, null) }) { onPlay(listOf(it), it.id) }
                                    }
                                }
                                return@LazyColumn
                            }
                            for (section in state.sections) when (section) {
                                ResultSection.Drive -> driveItems(page.query, driveSearchState, pauseLocal, onPlayDrive)
                                ResultSection.YouTubeMusic -> youtubeItems(
                                    state, active && query.isNotBlank() && !showDrive, fade.takeUnless { reduced },
                                    { select(it.searchItem(), null) }, { select(it, null) }, showAll,
                                ) { showAll = !showAll }
                                ResultSection.Local -> {
                                    item(key = "local-heading") {
                                        Text("Local", Modifier.padding(horizontal = 24.dp, vertical = 12.dp), style = MaterialTheme.typography.titleMedium)
                                    }
                                    searchResultsItems(
                                        matches, currentId, playing,
                                        { tracks, id -> select(tracks.find { it.id == id }?.searchItem(), tracks) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (showDrive) GlassModalSheet({ showDrive = false }, skipPartial = false) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            driveImport?.let { DrivePicker(it) { showDrive = false } }
            DriveImportSection(
                onPlayDrive = { id, name -> showDrive = false; onPlayDrive(id, name) },
                onOpenFolder = { folderId ->
                    showDrive = false
                    changeQuery("https://drive.google.com/drive/folders/$folderId")
                },
            )
        }
    }
}

internal enum class ResultSection { YouTubeMusic, Local, Drive }
internal data class ResultSections(val sections: List<ResultSection>, val youtube: YtmSearchUiState) {
    val isYtmLoading get() = youtube.loading
    val skeletonRows get() = when {
        !isYtmLoading -> 0
        ResultSection.Local in sections -> 1 // Leave local matches visible above the keyboard.
        else -> 5
    }
}

internal fun resultSections(query: String, yt: YtmSearchUiState, hasLocal: Boolean): ResultSections {
    if (query.isDriveInput()) return ResultSections(listOf(ResultSection.Drive), YtmSearchUiState())
    val eligible = query.length >= 2
    val current = if (eligible && yt.query == query) yt else YtmSearchUiState(query, pending = eligible)
    val empty = !hasLocal && !current.pending && !current.loading && current.error == null &&
        current.songs.isEmpty() && current.cards.isEmpty()
    return ResultSections(buildList {
        if (!empty) {
            if (eligible) add(ResultSection.YouTubeMusic)
            if (hasLocal) add(ResultSection.Local)
        }
    }, current)
}
