package com.sonora

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.sonora.core.audio.*
import com.sonora.ui.nowplaying.SquigEqualizerSheet
import com.sonora.ui.theme.SonoraTheme
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import java.io.File

class EqualizerDeviceTest {
    @get:Rule val ui=createComposeRule()

    @Test fun editor() {
        ui.setContent { SonoraTheme { SquigEqualizerSheet(AudioSignalPathDiagnostics()) {} } }
        ui.onNodeWithText("Brands").performClick()
        ui.onNodeWithText("Search brands").assertExists()
        ui.onNodeWithText("Models").performClick()
        ui.onNodeWithText("All models").assertExists()
        ui.onNodeWithText("Equalizer").performClick()
        ui.onNodeWithText("Add filter").performScrollTo().performClick()
        ui.onNodeWithText("LSC").performScrollTo().performClick().assertIsSelected()
        ui.onNodeWithText("dB").performScrollTo().performTextReplacement("-3")
        ui.onNodeWithText("Apply band").performScrollTo().performClick()
        ui.onNodeWithText("-3.0").assertExists()
    }

    @Test fun liveProfile() = runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val file=File(context.cacheDir,"eq-fixture.flac")
        Assume.assumeTrue("Supply the 96 kHz fixture in app cache",file.isFile)
        val store=EqProfiles(context)
        for(backend in listOf(OutputBackend.DirectPcm,OutputBackend.AAudio)) {
            val engine=NativeFlacPlaybackEngine(context)
            try {
                val info=engine.open(Uri.fromFile(file),backend).getOrThrow()
                check(info.sampleRate==96000 && info.bitsPerSample==24)
                engine.play()
                val start=withTimeout(5000) { engine.diagnostics.first { it.platformRoute.profile?.eqRoute!=null } }
                val route=checkNotNull(start.platformRoute.profile?.eqRoute)
                check(start.platformRoute.settings?.locked==false)
                val saved=store.load(route)
                val test=EqSelection(saved.slot,true,Equalizer(listOf(Filter(db=3.0),Filter(Shape.LSC,200.0,-2.0))))
                try {
                    check(store.save(route,test))
                    check(EqProfiles(context).load(route)==test)
                    val on=withTimeout(4000) { engine.diagnostics.first { it.pipeline?.filters==2 } }
                    val pos=engine.progress.value
                    repeat(6) { EqProfiles.compare(it%2==0); delay(100) }
                    val end=engine.diagnostics.value
                    val after=engine.progress.value
                    android.util.Log.i("EqTest","$backend "+end.clientStream.actualRate+" Hz frames "+pos.actualPlaybackFrame+" to "+after.actualPlaybackFrame+" xruns="+end.xrunCount+" starvation="+end.starvationCount)
                    check(after.actualPlaybackFrame>pos.actualPlaybackFrame && pos.seekGeneration==after.seekGeneration)
                    check(on.clientStream.sessionId==end.clientStream.sessionId && end.pipeline?.filters==2)
                } finally {
                    EqProfiles.compare(false)
                    check(store.save(route,saved))
                }
            } finally { engine.close() }
        }
    }
}
