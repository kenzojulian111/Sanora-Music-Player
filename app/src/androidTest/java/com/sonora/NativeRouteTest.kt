package com.sonora

import android.net.Uri
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.sonora.core.audio.NativeFlacPlaybackEngine
import com.sonora.core.audio.OutputBackend
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class NativeRouteTest {
    @Test fun rateMatrixAndRapidSeeks() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val rates = listOf(44100, 48000, 192000, 96000)
        fun fixture(rate: Int) = File(context.cacheDir, "test-qa$rate.flac")
        assumeTrue("Supply the four QA FLAC files", rates.all { fixture(it).isFile })
        for (rate in rates) {
            val engine = NativeFlacPlaybackEngine(context)
            try {
                val info = engine.open(Uri.fromFile(fixture(rate)), OutputBackend.Auto).getOrThrow()
                check(info.sampleRate == rate && info.bitsPerSample == (if (rate == 44100) 16 else 24))
                engine.play()
                withTimeout(6000) { engine.progress.first { it.positionMs >= 500 } }
                val opened = engine.diagnostics.value.clientStream
                Log.i("RouteQA", "source=$rate session=${opened.sessionId} device=${opened.routedDeviceId} wiredProfile=${opened.wiredDirectProfile}")
                if (rate == 96000 && InstrumentationRegistry.getArguments().getString("inspectWired") == "true") {
                    delay(8000)
                }
                engine.pause()
                engine.seekToMs(1500).getOrThrow()
                engine.play()
                withTimeout(6000) { engine.progress.first { it.positionMs >= 2000 } }
                if (rate == 96000) {
                    val duration = engine.progress.value.durationMs
                    check(duration > 60000)
                    val random = kotlin.random.Random(13)
                    repeat(99) {
                        engine.seekToMs(random.nextLong(duration * 98 / 100)).getOrThrow()
                        delay(30)
                    }
                    val generation = engine.progress.value.seekGeneration
                    engine.seekToMs(30000).getOrThrow()
                    withTimeout(6000) { engine.progress.first {
                        it.seekGeneration > generation && it.actualPlaybackFrame in (rate * 31L)..(rate * 33L)
                    } }
                }
                val d = engine.diagnostics.value
                val c = d.clientStream
                Log.i("RouteQA", "source=$rate backend=${c.backend} requested=${c.requestedRate} actual=${c.actualRate} " +
                    "${c.actualEncoding} ${c.sharingMode} hardware=${d.platformRoute.reportedHardwareRate} " +
                    "xruns=${d.xrunCount} starvation=${d.starvationCount}")
                check((c.actualRate ?: 0) > 0)
            } finally {
                engine.close()
            }
        }
    }
}
