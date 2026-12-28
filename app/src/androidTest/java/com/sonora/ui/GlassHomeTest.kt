package com.sonora.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.sonora.core.audio.AudioSignalPathDiagnostics
import com.sonora.data.Track
import com.sonora.playback.PlaybackState
import com.sonora.player.LibraryState
import com.sonora.player.ReplayState
import com.sonora.player.SonoraSettings
import com.sonora.player.YtmHomeUiState
import com.sonora.ui.theme.SonoraTheme
import com.sonora.ytm.YtmAuthStore
import com.sonora.ytm.YtmHomeSection
import com.sonora.ytm.YtmShelfItem
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Offline visual check on a signed-out portrait phone: -PisolatedQa=true. */
class GlassHomeTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @OptIn(ExperimentalTestApi::class)
    @Test fun songMixesBehindFloatingControls() {
        val context = ui.activity.applicationContext
        assumeTrue(context.packageName == "com.sonora.streamingqa" && !YtmAuthStore(context).isSignedIn)
        val dp = context.resources.displayMetrics.density
        fun art(name: String, start: Long, end: Long): String {
            val file = context.cacheDir.resolve("glass-$name.png")
            val bitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, 512f, 512f, start.toInt(), end.toInt(), Shader.TileMode.CLAMP)
            }
            canvas.drawPaint(paint)
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.color = 0x55FFFFFF
            paint.strokeWidth = 4f
            repeat(16) { canvas.drawCircle(340f - it * 9f, 210f + it * 8f, 58f + it * 14f, paint) }
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            return Uri.fromFile(file).toString()
        }
        val pink = art("pink", 0xFFFF3422, 0xFFD60077)
        val blue = art("blue", 0xFF00BDF7, 0xFF3725EB)
        val gold = art("gold", 0xFFF5B849, 0xFF733059)
        fun shelf(title: String, vararg cards: Pair<String, String>) = YtmHomeSection(title,
            items = cards.map { (name, image) -> YtmShelfItem(name, "Instrumental", image, browseId = name) })
        val home = MutableStateFlow(YtmHomeUiState(listOf(
            shelf("Fresh picks", "Afterglow" to gold, "Tides" to blue),
            shelf("On repeat", "Velvet" to pink, "Sundial" to gold, "Halo" to blue),
            shelf("For you", "Depths" to blue, "Reflections" to gold, "Bloom" to pink),
            shelf("Song mixes", "Rose mix" to pink, "Ocean mix" to blue, "Sky mix" to blue),
        )))
        val song = Track("demo", "", "Afterglow", "The Sound Lab", "Daylight", 180000L, "audio/flac", gold)
        val playback = mutableStateOf(PlaybackState(currentId = song.id, title = song.title, artist = song.artist,
            durationMs = song.durationMs, positionMs = 72000L, queue = listOf(song, song.copy(id = "next"))))
        ui.runOnUiThread { ui.activity.enableEdgeToEdge() }
        ui.setContent { SonoraTheme(adaptiveDowngrade = 0) {
            SonoraAppScaffold(LibraryState(tracks = listOf(song)), playback, AudioSignalPathDiagnostics(), true,
                onPermission = {}, onSettings = {}, onRefresh = {}, onAddFolder = {}, onRemoveFolder = {},
                onPlay = {}, onPlaySelection = { _, _ -> }, onPlayGroup = { _, _ -> }, onEnqueue = { _, _ -> },
                onToggle = {}, onSeek = {}, onNext = {}, onPrevious = {}, onQueueSelect = {}, onMoveQueue = { _, _ -> },
                replay = MutableStateFlow(ReplayState()), onReplayRange = {}, onFavorite = {}, onCreatePlaylist = {},
                onAddToPlaylist = { _, _ -> }, onPinPlaylist = {}, onRepeat = {}, onShuffle = {}, onBackend = {},
                query = "", onQuery = {}, searchResults = emptyList(), appSettings = SonoraSettings(), backupStatus = "",
                onAppSettings = {}, onFullRescan = {}, onExportBackup = {}, onImportBackup = {}, ytmHome = home)
        } }

        val feed = ui.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        feed.performScrollToIndex(4) // Shelf immediately before Song mixes.
        feed.performTouchInput { swipe(center, center + Offset(0f, 56f * dp), 400) }
        val play = ui.onNodeWithContentDescription("Start playback").fetchSemanticsNode().boundsInRoot
        // Adjust for the current display and insets, without flinging or collapsing the dock.
        val rose = ui.onNode(hasText("Rose mix") and hasClickAction())
        val delta = rose.fetchSemanticsNode().boundsInRoot.top - (play.center.y - 50f * dp)
        feed.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, delta) }
        ui.onNodeWithText("Song mixes").assertIsDisplayed()
        val dock = ui.onNodeWithText("Library").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        ui.onNodeWithContentDescription("Search").assertIsDisplayed()
        // A cover exposes its Image only after the production artwork loader finishes.
        // Require two distinct covers to extend behind both rows; no device-specific RGB threshold.
        val artwork = ui.onAllNodesWithContentDescription("Album artwork", useUnmergedTree = true)
        ui.waitUntil(5_000) {
            artwork.fetchSemanticsNodes().count {
                val bounds = it.boundsInRoot
                bounds.top < play.center.y && bounds.bottom > dock.center.y
            } >= 2
        }
        val image = ui.onRoot().captureToImage().asAndroidBitmap()
        context.filesDir.resolve("glass-home.png").outputStream().use {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}
