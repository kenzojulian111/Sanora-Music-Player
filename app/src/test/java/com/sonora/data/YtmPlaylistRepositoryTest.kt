package com.sonora.data

import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*
import java.io.IOException

class YtmPlaylistRepositoryTest {
    @Test fun tabVisitsShareRefreshButAccountChangesAndManualRequestsBypassCooldown() {
        val gate = LibraryRefreshGate()
        assertTrue(gate.begin(1, 100, running = false, force = false))
        assertFalse(gate.begin(1, 200, running = true, force = true))
        assertFalse(gate.begin(1, 300, running = false, force = false))
        assertTrue(gate.begin(1, 400, running = false, force = true))
        assertTrue(gate.begin(2, 500, running = true, force = false))
        assertFalse(gate.begin(2, 90_499, running = false, force = false))
        assertTrue(gate.begin(2, 90_500, running = false, force = false))
    }

    private fun page(contents: String) = JsonParser.parseString("""{"contents":$contents}""").asJsonObject
    private val emptyPage get() = page("""{"gridRenderer":{"items":[]}}""")
    private val card = """{"musicTwoRowItemRenderer":{"navigationEndpoint":{"browseEndpoint":{"browseId":"VLtest"}},"title":{"runs":[{"text":"My mix"}]}}}"""
    private val song = """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"track"},"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"My song"}]}}}]}}"""
    private val more = """{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"next"}}}}"""

    @Test fun switchedAccountCannotPersistThePreviousAccountsResponse() = runTest {
        val dao = mock(AppCacheDao::class.java)
        var active = "account-A:profile"
        val repo = YtmPlaylistRepository(dao, { active }, { active = "account-B:profile"; emptyPage }, { error("Unexpected continuation") })
        val failure = runCatching { repo.refresh("account-A:profile") }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        verifyNoInteractions(dao)
    }

    @Test fun offlineAndAuthenticationFailuresNeverReplaceCachedPlaylists() = runTest {
        val dao = mock(AppCacheDao::class.java)
        val repo = YtmPlaylistRepository(dao, { "account" }, { throw IOException("HTTP 401") }, { error("Unexpected continuation") })
        assertTrue(runCatching { repo.refresh("account") }.isFailure)
        verifyNoInteractions(dao)
    }

    @Test fun cancellationDoesNotTriggerFallbackOrSavePartialResults() = runTest {
        val dao = mock(AppCacheDao::class.java)
        var requests = 0
        val repo = YtmPlaylistRepository(dao, { "account" }, { requests++; throw CancellationException() }, { error("Unexpected continuation") })
        assertTrue(runCatching { repo.refresh("account") }.exceptionOrNull() is CancellationException)
        assertEquals(1, requests)
        verifyNoInteractions(dao)
    }

    @Test fun cachedSongsAreReadOnlyForTheRequestedAccountAndPlaylist() = runTest {
        val dao = mock(AppCacheDao::class.java)
        val cached = YtmPlaylistCache("account-B", "VLtest", "My mix", null, "", 1,
            """[{"videoId":"test","title":"Saved song","artist":"Artist"}]""")
        `when`(dao.playlist("account-B", "VLtest")).thenReturn(cached)
        val repo = YtmPlaylistRepository(dao, { "account-B" }, { error("Offline cache must not fetch") }, { error("Unexpected continuation") })
        assertEquals("Saved song", repo.cachedSongs("account-B", "VLtest").single().title)
        assertTrue(repo.cachedSongs("account-A", "VLtest").isEmpty())
    }

    @Test fun malformedAndSignedOutResponsesDoNotEraseListsOrLikedSongs() = runTest {
        val dao = mock(AppCacheDao::class.java)
        for (contents in listOf(
            "{}",
            """{"messageRenderer":{"text":{"simpleText":"Please sign in"}}}""",
            """{"gridRenderer":{},"musicPlaylistShelfRenderer":{}}""",
            """{"gridRenderer":{"items":[{}]},"musicPlaylistShelfRenderer":{"contents":[{}]}}""",
            """{"musicShelfRenderer":{"contents":[]},"messageRenderer":{}}""",
            """{"musicShelfRenderer":{"contents":[]},"alertRenderer":{"type":"ERROR"}}""",
        )) {
            val repo = YtmPlaylistRepository(dao, { "account" }, { page(contents) }, { error("Unexpected continuation") })
            assertTrue(contents, runCatching { repo.refresh("account") }.isFailure)
            assertTrue(contents, runCatching { repo.loadSongs("account", "VLLM") }.isFailure)
        }
        verifyNoInteractions(dao)
    }

    @Test fun emptyOrPartialLandingPreviewNeverPrunesOldPlaylists() = runTest {
        val dao = mock(AppCacheDao::class.java)
        val saved = YtmPlaylistCache("account", "VLold", "Saved", null, "", 1)
        `when`(dao.playlists("account")).thenReturn(listOf(saved))
        for (preview in listOf(emptyPage, page("""{"gridRenderer":{"items":[$card]}}"""))) {
            val repo = YtmPlaylistRepository(dao, { "account" }, { id ->
                if (id == "FEmusic_liked_playlists") throw IOException("Unavailable")
                assertEquals("FEmusic_library_landing", id)
                preview
            }, { error("Unexpected continuation") })
            assertTrue(runCatching { repo.refresh("account") }.isFailure)
        }
        verify(dao).playlists("account")
        verifyNoMoreInteractions(dao)
    }

    @Test fun brokenContinuationNeverCommitsOnlyTheFirstPage() = runTest {
        val dao = mock(AppCacheDao::class.java)
        val library = page("""{"gridRenderer":{"items":[$card,$more]}}""")
        val playlist = page("""{"musicPlaylistShelfRenderer":{"contents":[$song,$more]}}""")
        val repo = YtmPlaylistRepository(dao, { "account" }, { if (it == "VLtest") playlist else library }, {
            assertEquals("next", it)
            JsonParser.parseString("""{"continuationContents":{}}""").asJsonObject
        })
        assertTrue(runCatching { repo.refresh("account") }.isFailure)
        assertTrue(runCatching { repo.loadSongs("account", "VLtest") }.isFailure)
        verifyNoInteractions(dao)
    }

    @Test fun explicitEmptyLibraryAndPlaylistCanReplaceSavedContent() = runTest {
        val dao = mock(AppCacheDao::class.java)
        `when`(dao.playlists("account")).thenReturn(emptyList())
        val repo = YtmPlaylistRepository(dao, { "account" }, {
            if (it == "VLtest") page("""{"musicPlaylistShelfRenderer":{"contents":[]},"musicShelfRenderer":{"contents":[$song]}}""") else emptyPage
        }, { error("Unexpected continuation") })
        assertTrue(repo.refresh("account").isEmpty())
        verify(dao).replacePlaylists("account", emptyList())
        assertTrue(repo.loadSongs("account", "VLtest").isEmpty())
        val saved = mockingDetails(dao).invocations.single { it.method.name == "putPlaylist" }.getArgument<YtmPlaylistCache>(0)
        assertEquals(0, saved.trackCount)
        assertEquals("[]", saved.songsJson)
    }
}
