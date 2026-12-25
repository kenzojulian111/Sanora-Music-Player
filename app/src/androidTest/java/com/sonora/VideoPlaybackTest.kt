@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.sonora

import android.content.res.Configuration
import android.net.Uri
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.test.platform.app.InstrumentationRegistry
import com.sonora.core.audio.OutputBackend
import com.sonora.playback.PlaybackState
import com.sonora.playback.YtmVideoEngine
import com.sonora.ui.nowplaying.VideoFullscreenEffect
import com.sonora.ui.nowplaying.VideoModeSurface
import com.sonora.ui.theme.SonoraTheme
import com.sonora.ytm.YtmStreamResolver.Extracted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean

class VideoPlaybackTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    // Synthetic 30 s H.264 test patterns and a separate, silent stereo AAC track.
    // Only the network boundary is substituted; Media3, the codec and the texture are real.
    @Test fun mergedPlaybackSurvivesQualityChangeDetachAndExpiredVideo() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        fun bytes(name: String) = instrumentation.context.assets.open("phase7/$name").use { it.readBytes() }
        val audio = bytes("silence.m4a")
        val videos = mapOf(360 to bytes("360.mp4"), 720 to bytes("720.mp4"))
        fun stream(height: Int? = null) = Extracted(
            videoId = "pattern", url = "https://fixture.invalid/silence.m4a", kbps = 96,
            mimeType = "audio/mp4", clientName = "local", profileId = "local", headers = emptyMap(),
            videoUrl = height?.let { "https://fixture.invalid/$it.mp4" }, videoMimeType = "video/mp4",
            videoHeight = height, availableVideoHeights = videos.keys.toList(),
        )
        val resolutions = AtomicInteger()
        val refusals = AtomicInteger()
        val expired = AtomicBoolean(false)
        val engine = ui.runOnUiThread {
            YtmVideoEngine(instrumentation.targetContext, stream(), resolveVideo = { _, _, height ->
                Log.i("VideoQA", "resolve #${resolutions.incrementAndGet()} cap=$height")
                stream(height ?: 360)
            }, dataSourceFactory = { item, video ->
                DataSource.Factory {
                    ByteArrayDataSource { uri ->
                        when {
                            !video -> audio
                            expired.get() -> {
                                refusals.incrementAndGet()
                                throw HttpDataSource.InvalidResponseCodeException(
                                    403, "Expired", null, emptyMap(), DataSpec(uri), byteArrayOf(),
                                )
                            }
                            else -> videos.getValue(requireNotNull(item.videoHeight))
                        }
                    }
                }
            })
        }
        val visible = mutableStateOf(true)
        val fullscreen = mutableStateOf(false)
        fun head() = engine.progress.value.positionMs
        fun waitForFrame(height: Int) {
            ui.waitUntil(12_000) {
                engine.presentation.value.let { it.firstFrame && it.renderedHeight == height }
            }
            Log.i("VideoQA", "first frame ${height}p @ ${head()} ms")
        }
        try {
            runBlocking(Dispatchers.Main) {
                engine.open(Uri.EMPTY, OutputBackend.Auto).getOrThrow()
                engine.play()
            }
            val initialOrientation = instrumentation.targetContext.resources.configuration.orientation
            ui.setContent {
                SonoraTheme {
                    VideoFullscreenEffect(fullscreen.value) { fullscreen.value = false }
                    if (visible.value) VideoModeSurface(
                        engine, engine.presentation.collectAsState().value, null,
                        PlaybackState(playing = true, title = "Test pattern", durationMs = 30_000),
                        null, fullscreen.value, { fullscreen.value = it }, {}, ::head, {}, rememberScrollState(),
                    ) {}
                }
            }
            waitForFrame(360)
            assertEquals(48_000, engine.diagnostics.value.source?.sampleRate)
            runBlocking(Dispatchers.Main) { engine.seekToMs(8_000).getOrThrow() }
            ui.waitUntil(5_000) { head() > 8_200 }
            ui.onNodeWithText("SD").performClick()
            ui.onNodeWithText("720p", substring = true).performClick()
            waitForFrame(720)
            ui.onNodeWithText("HD").assertIsDisplayed()
            assertTrue(head() >= 8_000)
            val beforeResize = head()
            val beforeRotationRequests = resolutions.get()
            assertEquals(2, beforeRotationRequests)
            ui.onNodeWithContentDescription("Enter fullscreen").performClick()
            ui.waitUntil(5_000) {
                instrumentation.targetContext.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            }
            ui.onNodeWithText("Test pattern").assertIsDisplayed()
            ui.onNodeWithContentDescription("Exit fullscreen").performClick()
            ui.waitUntil(5_000) { instrumentation.targetContext.resources.configuration.orientation == initialOrientation }
            ui.waitUntil(5_000) { head() > beforeResize + 250 }
            ui.runOnIdle { visible.value = false }
            ui.waitUntil(5_000) { !engine.presentation.value.firstFrame }
            val detached = head()
            ui.waitUntil(5_000) { head() > detached + 350 }
            ui.runOnIdle { visible.value = true }
            waitForFrame(720)
            val scenario = ui.activityRule.scenario
            scenario.moveToState(Lifecycle.State.CREATED)
            val background = head()
            ui.waitUntil(5_000) { !engine.presentation.value.firstFrame && head() > background + 350 }
            scenario.moveToState(Lifecycle.State.RESUMED)
            waitForFrame(720)
            assertEquals(beforeRotationRequests, resolutions.get())
            expired.set(true)
            ui.runOnUiThread { engine.chooseQuality(360) }
            ui.waitUntil(12_000) { engine.presentation.value.failure != null }
            ui.onNodeWithText("Retry video", substring = true).assertIsDisplayed()
            val audioOnly = head()
            assertTrue(audioOnly > detached)
            ui.waitUntil(5_000) { head() > audioOnly + 350 }
            assertEquals(2, refusals.get())
            assertEquals(beforeRotationRequests + 2, resolutions.get())
            Log.i("VideoQA", "audio after 403 fallback @ ${head()} ms")
        } finally {
            ui.runOnUiThread { engine.close() }
        }
    }
}
