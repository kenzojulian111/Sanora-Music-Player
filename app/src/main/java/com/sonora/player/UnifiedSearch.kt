package com.sonora.player

import com.sonora.playback.DriveLink
import com.sonora.ytm.YtmSong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withTimeoutOrNull

internal fun String.isDriveInput() = DriveLink.parseFolderId(this) != null || DriveLink.parseId(this) != null

internal fun Flow<String>.youtubeResults(fetch: suspend (String) -> List<YtmSong>): Flow<YtmSearchUiState> =
    youtubeCatalogue { query -> YtmSearchUiState(query, songs = fetch(query)) }

@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<String>.youtubeCatalogue(fetch: suspend (String) -> YtmSearchUiState): Flow<YtmSearchUiState> =
    map { it.trim() }.distinctUntilChanged().transformLatest { query ->
        val eligible = query.length >= 2 && !query.isDriveInput()
        emit(YtmSearchUiState(query, pending = eligible))
        if (!eligible) return@transformLatest
        delay(350)
        emit(YtmSearchUiState(query, loading = true))
        val result = try {
            withTimeoutOrNull(15_000) { fetch(query) }
                ?: YtmSearchUiState(query, error = "YouTube Music timed out.")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            YtmSearchUiState(query, error = "YouTube Music unavailable. Check your connection.")
        }
        emit(result)
    }.buffer(0)
