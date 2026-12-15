package com.sonora

import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.descendants
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.sonora.core.audio.AudioSignalPathDiagnostics
import com.sonora.core.audio.OutputBackend
import com.sonora.data.Track
import com.sonora.playback.PlaybackState
import com.sonora.player.PlayerTheme
import com.sonora.ui.nowplaying.NowPlayingScreen
import com.sonora.ui.nowplaying.rememberPlayerMotion
import com.sonora.ui.theme.SonoraTheme
import org.junit.Test
import kotlin.math.ceil

// Run explicitly on a physical device. Compose's test clock would bypass real vsync.
class MotionTimingTest {
    @Test fun player() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("motionTiming") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val report = context.filesDir.resolve("timing.txt")
        val theme = mutableStateOf(PlayerTheme.Default)
        val position = mutableStateOf(2000L)
        val lyrics = (0..49).joinToString("\n") { "[00:%02d.00]Line number $it".format(java.util.Locale.US, it) }
        val song = Track("motion", "", "Midnight", "Artist", "Album", 60000, "audio/flac", null, lyrics=lyrics)
        val cover = Bitmap.createBitmap(512,512,Bitmap.Config.ARGB_8888)
        context.getDrawable(R.drawable.sonora_mark)!!.apply { setBounds(0,0,512,512); draw(android.graphics.Canvas(cover)) }
        val worker = HandlerThread("Motion metrics").apply { start() }
        val frames = java.util.concurrent.ConcurrentLinkedQueue<FrameMetrics>()
        val listener = Window.OnFrameMetricsAvailableListener { _, frame, _ -> frames.add(FrameMetrics(frame)) }
        fun record(name: String, action: () -> Unit) {
            frames.clear()
            action()
            val sample = frames.toList().distinctBy { it.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP) }
            check(sample.isNotEmpty()) { "No frames for $name" }
            fun p95(metric: Int): String {
                val values = sample.map { it.getMetric(metric) }.sorted()
                return "%.2f".format(java.util.Locale.US, values[ceil(.95 * values.size).toInt()-1] / 1e6)
            }
            val gaps = sample.map { it.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP) }.sorted().zipWithNext { a,b -> b-a }.sorted()
            val gap95 = gaps.getOrNull(ceil(.95 * gaps.size).toInt()-1)?.div(1e6)
            val line = "$name n=${sample.size} p95 total=${p95(FrameMetrics.TOTAL_DURATION)} gpu=${p95(FrameMetrics.GPU_DURATION)} layout=${p95(FrameMetrics.LAYOUT_MEASURE_DURATION)} draw=${p95(FrameMetrics.DRAW_DURATION)} sync=${p95(FrameMetrics.SYNC_DURATION)} commands=${p95(FrameMetrics.COMMAND_ISSUE_DURATION)} swap=${p95(FrameMetrics.SWAP_BUFFERS_DURATION)} vsyncGap=$gap95\n"
            report.appendText(line)
            instrumentation.sendStatus(0, android.os.Bundle().apply { putString("stream", line) })
        }
        try {
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { host ->
                    report.writeText("display=${host.window.decorView.display?.refreshRate}\n")
                    host.window.addOnFrameMetricsAvailableListener(listener, Handler(worker.looper))
                    host.setContent { SonoraTheme {
                        NowPlayingScreen(PlaybackState(currentId=song.id,title=song.title,artist=song.artist,durationMs=60000,playing=true),song,
                            AudioSignalPathDiagnostics(),OutputBackend.Auto,false,{},{},rememberPlayerMotion(true) {},
                            {},{},{},{},{},{},{},{},emptyList(),thumbnail=cover,theme=theme.value,positionMs={position.value})
                    } }
                }
                fun cycle() {
                    for (style in listOf(PlayerTheme.Vinyl, PlayerTheme.Poster, PlayerTheme.Default)) {
                        theme.value = style
                        SystemClock.sleep(600)
                    }
                }
                SystemClock.sleep(1800)
                cycle()
                record("layout") { repeat(3) { cycle() } }
                theme.value = PlayerTheme.Vinyl
                SystemClock.sleep(1000)
                record("vinyl") { SystemClock.sleep(2500) }
                theme.value = PlayerTheme.Default
                SystemClock.sleep(800)
                scenario.onActivity { host ->
                    val root = (host.window.decorView as android.view.ViewGroup).descendants.filterIsInstance<RootForTest>().first()
                    fun find(node: SemanticsNode): SemanticsNode? {
                        if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Synchronized lyrics") == true) return node
                        return node.children.firstNotNullOfOrNull { find(it) }
                    }
                    val button = checkNotNull(find(root.semanticsOwner.rootSemanticsNode))
                    check(button.config[SemanticsActions.OnClick].action?.invoke() == true)
                }
                SystemClock.sleep(2200)
                record("focus") { SystemClock.sleep(2000) }
                record("lyrics") { repeat(8) { position.value += 1000L; SystemClock.sleep(720) } }
                scenario.onActivity { host ->
                    val dot = android.view.View(host).apply { setBackgroundColor(android.graphics.Color.WHITE) }
                    host.setContentView(dot, android.view.ViewGroup.LayoutParams(64,64))
                    // Drive the control on the UI thread so FrameMetrics sees each update.
                    val start = SystemClock.uptimeMillis()
                    dot.postOnAnimation(object : Runnable {
                        override fun run() {
                            if (!dot.isAttachedToWindow) return
                            val progress = ((SystemClock.uptimeMillis() - start) / 3500f).coerceAtMost(1f)
                            dot.translationX = 800f * progress
                            if (progress < 1f) dot.postOnAnimation(this)
                        }
                    })
                }
                SystemClock.sleep(600)
                record("control") { SystemClock.sleep(2400) }
                scenario.onActivity { it.window.removeOnFrameMetricsAvailableListener(listener) }
            }
        } finally { worker.quitSafely() }
    }
}
