package com.sonora.ui.library

import com.sonora.player.YtmSearchUiState
import com.sonora.player.youtubeResults
import com.sonora.ytm.YtmSong
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UnifiedSearchTest {
    private val order = listOf(ResultSection.YouTubeMusic, ResultSection.Local)

    @Test fun localSectionSurvivesLoadingAndOffline() = runTest {
        val states = mutableListOf<YtmSearchUiState>()
        flowOf("blue").youtubeResults { delay(50); error("offline") }.toList(states)
        assertEquals(3, states.size)
        val pages = states.map { resultSections("blue", it, hasLocal = true) }
        pages.forEach { assertEquals(order, it.sections) }
        assertEquals(listOf(false, true, false), pages.map { it.isYtmLoading })
        assertEquals(listOf(0, 1, 0), pages.map { it.skeletonRows })
        assertEquals(5, resultSections("blue", states[1], hasLocal = false).skeletonRows)
        assertNotNull(pages.last().youtube.error)
        assertTrue(resultSections("blue", YtmSearchUiState("blue"), false).sections.isEmpty())
    }

    @Test fun replacementCancelsBeforeDebounceAndNeverPublishesOldSong() = runTest {
        val query = MutableStateFlow("old")
        val calls = mutableListOf<String>()
        val states = mutableListOf<YtmSearchUiState>()
        var cancelled = false
        val job = backgroundScope.launch {
            query.youtubeResults {
                calls.add(it)
                if (it == "old") try { awaitCancellation() } finally { cancelled = true }
                listOf(YtmSong(it, it, "artist"))
            }.toList(states)
        }
        advanceTimeBy(350)
        assertTrue(calls.isEmpty())
        runCurrent()
        assertTrue(states.last().loading)
        query.value = "ne"
        runCurrent()
        assertTrue(cancelled)
        advanceTimeBy(200)
        query.value = "new"
        advanceTimeBy(351)
        assertEquals(listOf("old", "new"), calls)
        assertEquals(listOf("new"), states.flatMap { it.songs }.map { it.videoId })
        assertTrue(resultSections("other", states.last(), true).youtube.songs.isEmpty())
        job.cancelAndJoin()
    }

    @Test fun driveAndShortInputSkipNetworkAndSkeleton() = runTest {
        val file = "https://drive.google.com/file/d/1234567890abcdef/view"
        val folder = "https://drive.google.com/drive/folders/1234567890abcdef"
        for (input in listOf("", "x", file, folder)) {
            val states = flowOf(input).youtubeResults { fail("unexpected network call"); emptyList() }.toList()
            assertFalse(states.single().loading)
            if (input.startsWith("https")) assertEquals(listOf(ResultSection.Drive), resultSections(input, states.single(), true).sections)
        }
    }

    @Test fun timeoutEndsLoadingWithoutRemovingLocal() = runTest {
        val state = flowOf("blue").youtubeResults { awaitCancellation() }.last()
        assertFalse(state.loading)
        assertNotNull(state.error)
        assertEquals(order, resultSections("blue", state, true).sections)
    }

    @Test fun localSectionHiddenWhenNoLocalMatches() {
        val yt = YtmSearchUiState("blue", songs = listOf(YtmSong("v1", "Blue", "Artist")))
        assertEquals(listOf(ResultSection.YouTubeMusic), resultSections("blue", yt, false).sections)
        assertEquals(order, resultSections("blue", yt, true).sections)
    }
}
