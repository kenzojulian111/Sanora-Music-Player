package com.sonora

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.sonora.core.audio.AudioSignalPathDiagnostics
import com.sonora.data.Track
import com.sonora.data.timedLine
import com.sonora.playback.PlaybackState
import com.sonora.player.LibraryState
import com.sonora.player.PlayerTheme
import com.sonora.player.ReplayState
import com.sonora.player.SonoraSettings
import com.sonora.ui.SonoraAppScaffold
import com.sonora.ui.theme.SonoraTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test

class PlayerHeaderDragTest {
    @get:Rule val ui = createComposeRule()

    @Test fun midSongLyricsAndQueueCollapseDirectlyToHome() {
        val song = Track("header-drag", "", "Header test track", "Artist", "Album", 60000, "audio/flac", null,
            lyrics = (0..29).joinToString("\n") { timedLine(it * 2000L, "Verse $it") })
        val playback = mutableStateOf(PlaybackState(currentId = song.id, title = song.title,
            artist = song.artist, positionMs = 30000L, durationMs = 60000L, queue = listOf(song)))
        ui.setContent { SonoraTheme {
            SonoraAppScaffold(
                LibraryState(), playback, AudioSignalPathDiagnostics(), true,
                onPermission = {}, onSettings = {}, onRefresh = {}, onAddFolder = {}, onRemoveFolder = {},
                onPlay = {}, onPlaySelection = { _, _ -> }, onPlayGroup = { _, _ -> }, onEnqueue = { _, _ -> },
                onToggle = { fail("Unexpected play/pause") }, onSeek = { fail("Unexpected seek") },
                onNext = {}, onPrevious = {}, onQueueSelect = {}, onMoveQueue = { _, _ -> },
                replay = MutableStateFlow(ReplayState()), replayYears = MutableStateFlow(emptyList()), onReplayRange = {},
                onFavorite = {}, onCreatePlaylist = {}, onAddToPlaylist = { _, _ -> }, onPinPlaylist = {},
                onRepeat = {}, onShuffle = {}, onBackend = {}, query = "", onQuery = {}, searchResults = emptyList(),
                appSettings = SonoraSettings(playerTheme = PlayerTheme.Default), backupStatus = "",
                onAppSettings = {}, onFullRescan = {}, onExportBackup = {}, onImportBackup = {},
            )
        } }
        val miniTitle = ui.onNodeWithText(song.title)
        val handle = ui.onNodeWithContentDescription("Drag player down")
        val distance = ui.onRoot().fetchSemanticsNode().boundsInRoot.height * .42f
        fun assertHome() {
            handle.assertDoesNotExist()
            ui.onNodeWithContentDescription("Close Now Playing").assertDoesNotExist()
            ui.onNodeWithText("Home").assertIsSelected()
            miniTitle.assertIsDisplayed()
        }
        miniTitle.performClick()
        ui.onNodeWithContentDescription("Synchronized lyrics").performScrollTo().performClick()
        ui.waitUntil(10000) { ui.onAllNodesWithText("Verse 15").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Verse 15").assertIsDisplayed().assertIsSelected().performTouchInput {
            swipe(center, center.copy(y = centerY + height * 2f), 400)
        }
        ui.onNodeWithText("Follow lyrics").assertIsDisplayed()
        ui.onNodeWithText("Verse 0").assertDoesNotExist()
        // A short pull returns to lyrics. A long pull skips the full player.
        val start = handle.fetchSemanticsNode().boundsInRoot.top
        handle.performTouchInput { swipe(center, center.copy(y = centerY + height), 400) }
        org.junit.Assert.assertEquals(start, handle.fetchSemanticsNode().boundsInRoot.top, 1f)
        handle.assertIsDisplayed().performTouchInput { swipe(center, center.copy(y = centerY + distance), 400) }
        assertHome()
        miniTitle.performClick()
        ui.onNodeWithContentDescription("Up Next queue").performScrollTo().performClick()
        ui.onNodeWithText(song.title).performTouchInput { swipe(center, center.copy(y = centerY + distance), 400) }
        assertHome()
    }
}
