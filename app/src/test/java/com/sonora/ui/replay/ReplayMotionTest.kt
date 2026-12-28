package com.sonora.ui.replay

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import com.sonora.ui.theme.ArtworkPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class ReplayMotionTest {
    @Test fun counterClampsBadInputAndLandsOnTheExactLong() {
        assertEquals(0L, counterValue(0L, .4f))
        assertEquals(0L, counterValue(-5L, 1f))
        assertEquals(0L, counterValue(256L, Float.NaN))
        assertEquals(0L, counterValue(256L, -.01f))
        assertEquals(128L, counterValue(256L, .5f))
        assertEquals(256L, counterValue(256L, 1.05f))
        val large = Long.MAX_VALUE - 123L
        assertEquals(large, counterValue(large, 1f))
    }

    @Test fun counterGroupsDigitsByLocaleAndUsesTabularNumerals() {
        val english = replayNumberFormat(Locale.US)
        assertEquals("0", english.format(0L))
        assertEquals("1,234", english.format(1234L))
        assertEquals("1.234.567", replayNumberFormat(Locale.forLanguageTag("id-ID")).format(1234567L))
        assertEquals("tnum", TextStyle.Default.counterStyle().fontFeatureSettings)
    }

    @Test fun inactiveOrReducedMotionPagesSkipTheHiddenStartingState() {
        assertTrue(shouldReveal(isActive = true, reduceMotion = false))
        assertFalse(shouldReveal(isActive = false, reduceMotion = false))
        assertFalse(shouldReveal(isActive = true, reduceMotion = true))
        assertFalse(shouldReveal(isActive = false, reduceMotion = true))
    }

    @Test fun pauseDoesNotConsumeStaggerDelay() = runTest {
        val timeline = ReplayTimeline(reveal = true)
        val reveal = launch(timeline.frames) { timeline.awaitStart(120L) }
        testScheduler.runCurrent()
        timeline.advance(119_000_000L)
        delay(5_000L) // Other coroutines advance while the deck is on hold.
        assertFalse(reveal.isCompleted)
        assertEquals(.119f, timeline.seconds.floatValue, .00001f)
        timeline.advance(1_000_000L)
        testScheduler.runCurrent()
        assertTrue(reveal.isCompleted)
    }

    @Test fun missingAndNeutralArtworkUseYearAndGenreInsteadOfWhite() {
        for (year in listOf(2026, 2027, 2031)) {
            val theme = ReplayThemeSpec(year)
            assertEquals(Color(theme.palette.first()), meshAccent(theme, null))
            val genre = meshAccent(theme, null, "Rock")
            assertNotEquals(meshAccent(theme, null), genre)
            assertTrue(theme.palette.any { Color(it) == genre })
            assertEquals(genre, meshAccent(theme, ArtworkPalette.Neutral, "Rock"))
        }
    }

    @Test fun realCoverAddsItsColourWithoutReplacingTheYearPalette() {
        val theme = ReplayThemeSpec(2026)
        val art = ArtworkPalette.Neutral.copy(accent = Color.Red)
        val blended = meshAccent(theme, art)
        assertTrue(blended.red > meshAccent(theme, null).red)
        assertNotEquals(art.accent, blended)
        assertNotEquals(blended, meshAccent(ReplayThemeSpec(2027), art))
    }
}
