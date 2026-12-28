package com.sonora.ui.nowplaying

import com.sonora.ui.nowplaying.LyricCardLayout as Grid
import com.sonora.ui.replay.ReplayIdentity
import com.sonora.ui.replay.replayIdentity
import com.sonora.ui.replay.writeCardFile
import java.io.File
import java.io.IOException
import kotlin.math.pow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LyricCardTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun localAliasWinsWithoutLeakingLinkedAccountOrPhoto() {
        val listener = replayIdentity("Alias", "content://fixture/avatar", "Channel name",
            handle = "@shared", avatar = "https://fixture.invalid/photo")
        val shown = lyricCardIdentity(listener, true)
        assertEquals(ReplayIdentity("Alias", null, "content://fixture/avatar"), shown)
        assertEquals("A", shown?.initial)
        assertNull(lyricCardIdentity(listener, false))
    }

    @Test fun activePublicHandlePrecedesDisplayNameAndOnlyOneLabelIsShown() {
        val profile = replayIdentity(null, null, "Display", handle = "listener", avatar = "https://fixture.invalid/avatar")
        val visible = lyricCardIdentity(profile, true)
        assertEquals(ReplayIdentity("@listener", null, "https://fixture.invalid/avatar"), visible)
        assertEquals("L", visible?.initial)
        assertEquals(visible, lyricCardIdentity(visible, true))
        val display = replayIdentity(null, null, "空色", handle = "person@example.invalid")
        assertEquals("空色", lyricCardIdentity(display, true)?.name)
        assertEquals("空", lyricCardIdentity(display, true)?.initial)
        assertEquals("Display", lyricCardIdentity(ReplayIdentity("Display", "@unknown", null), true)?.name)
        assertNull(lyricCardIdentity(profile, false))
    }

    @Test fun anonymousOrInvalidNamesNeverShowOrLoadAnAvatar() {
        assertNull(lyricCardIdentity(null, true))
        for (name in listOf("", " ", "Personal", "@Unknown", "unknown", "Channel", "null", "a@b.invalid", "Local Listener")) {
            assertNull(name, lyricCardIdentity(ReplayIdentity(name, null, "content://fixture/photo"), true))
        }
    }

    @Test fun nameAndAvatarStayInTheirOwnColumnOnThePortraitCard() {
        assertEquals(1080, Grid.WIDTH)
        assertEquals(1920, Grid.HEIGHT)
        assertEquals(Grid.MAX_HEIGHT, Grid.panelHeight(Grid.TEXT_HEIGHT))
        assertTrue(Grid.MAX_HEIGHT < Grid.HEIGHT)
        val long = "Long name ".repeat(90)
        val listener = lyricCardIdentity(ReplayIdentity(long, null, null), true)!!
        for (brandEnd in listOf(350f, 416f, 530f)) {
            val shownWidth = minOf(Grid.nameWidth(brandEnd), listener.name.length * 24f)
            val avatarLeft = Grid.CONTENT_RIGHT - shownWidth - Grid.LABEL_GAP - Grid.AVATAR
            assertTrue(avatarLeft >= brandEnd + 40f)
        }
    }

    @Test fun editorialTypeAdaptsToMeasuredWrappingAndKeepsAllSixLines() {
        val short = Grid.textSize(1) { it }
        val six = Grid.textSize(6) { it * 6 }
        val wrapped = Grid.textSize(6) { it * 18 }
        assertTrue(short > six && six > wrapped)
        assertTrue(wrapped * 18 <= Grid.TEXT_HEIGHT)
        assertTrue((wrapped + 1) * 18 > Grid.TEXT_HEIGHT)
        for (count in listOf(0, 7)) assertTrue(runCatching { Grid.textSize(count) { it } }.isFailure)
    }

    @Test fun onlyPixelsBehindTheMeasuredPanelDriveItsTint() {
        val width = 144
        val height = 256
        val pixels = IntArray(width * height) { if (it / width < 70 || it % width < 9) -1 else 0xFF000000.toInt() }
        fun sample(textHeight: Int) = LyricCardLight.fromPanel(pixels, width, height,
            (Grid.HEIGHT - Grid.panelHeight(textHeight)) / 2f)
        val short = sample(80)
        val tall = sample(Grid.TEXT_HEIGHT)
        assertEquals(0f, short.meanLuminance, .0001f)
        assertEquals(.24f, short.scrim, .0001f)
        assertTrue(tall.topTint > short.topTint)

        pixels[width * height / 2 + width / 2] = -1
        val spot = sample(80)
        assertTrue(spot.meanLuminance in 0f..0.001f)
        assertTrue(spot.scrim > .5f)
        pixels.fill(-1)
        assertTrue(sample(80).topTint > spot.topTint)
        pixels.fill(0xFF808080.toInt())
        assertEquals(.21586f, sample(80).meanLuminance, .0001f)
        pixels.fill(0xFFFF0000.toInt())
        assertEquals(.2126f, sample(80).meanLuminance, .0001f)
    }

    @Test fun evenTheMutedLabelHasFourPointFiveContrastThroughTheBrightestSheen() {
        fun linear(value: Double) = ((value / 255 + .055) / 1.055).pow(2.4)
        for (mean in listOf(0f, .01f, .3f, .8f, 1f)) for (peak in 0..255) {
            val light = LyricCardLight(mean, peak)
            assertTrue(light.topTint >= .28f && light.bottomTint <= .441f)
            // The largest channel of the dark tint is 23. Include a conservative two levels of rounding.
            val under = peak * (1.0 - light.scrim)
            val glass = under * (1 - light.topTint) + 23 * light.topTint
            val background = glass * (1 - light.sheen) + 255 * light.sheen + 2
            val muted = 219 + background * (1.0 - 219.0 / 255)
            assertTrue("peak $peak", (linear(muted) + .05) / (linear(background) + .05) >= 4.5)
        }
    }

    @Test fun filenameRetainsCjkWithoutPathSeparatorsAndUsesAFreshNonce() {
        val title = "../空 色 / 가을 • SONORA!?"
        val filename = lyricCardFilename(title)
        assertTrue(filename.startsWith("sonora-lyrics-空-色-가을-sonora-"))
        assertTrue(filename.endsWith(".png"))
        assertNotEquals(filename, lyricCardFilename(title))
        assertTrue(lyricCardFilename("../../").startsWith("sonora-lyrics-song-"))
        assertTrue(lyricCardFilename("字".repeat(1000)).toByteArray().size < 255)
    }

    @Test fun encoderFailureLeavesNoPartialFileAndNeverOverwritesASharedCard() {
        val directory = temp.newFolder("lyrics")
        val file = File(directory, lyricCardFilename("Track"))
        val failed = runCatching { writeCardFile(directory, file.name) { it.write(1); false } }
        assertTrue(failed.exceptionOrNull() is IOException)
        assertFalse(file.exists())
        writeCardFile(directory, file.name) { it.write(42); true }
        assertTrue(runCatching { writeCardFile(directory, file.name) { true } }.isFailure)
        assertArrayEquals(byteArrayOf(42), file.readBytes())
        assertTrue(runCatching { writeCardFile(directory, "../unsafe.png") { true } }.isFailure)
    }
}
