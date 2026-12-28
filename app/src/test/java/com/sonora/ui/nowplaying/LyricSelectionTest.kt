package com.sonora.ui.nowplaying

import com.sonora.data.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricSelectionTest {
    private val lines = listOf("Verse A", "君と", "Refrain", "Bridge", "Verse B", "Refrain", "Outro")
        .mapIndexed { index, text -> LyricLine(index * 1000L, text) }

    @Test fun firstHoldSelectsTheOriginalLineAndTapsPreserveSongOrderAndRepetitions() {
        val state = LyricSelectionState()
        assertFalse(state.selecting)
        assertEquals(LyricToggle.Selected, state.toggle(5, lines))
        assertTrue(state.selecting)
        assertEquals(1, state.count)
        assertTrue(5 in state)
        state.toggle(2, lines)
        state.toggle(1, lines)
        assertEquals(listOf("君と", "Refrain", "Refrain"), state.selectedText(lines))
        assertEquals(LyricToggle.Removed, state.toggle(2, lines))
        assertFalse(2 in state)
        assertEquals(listOf("君と", "Refrain"), state.selectedText(lines))
    }

    @Test fun seventhLineIsRejectedUntilOneOfSixIsRemoved() {
        val state = LyricSelectionState()
        for (i in 5 downTo 0) assertEquals(LyricToggle.Selected, state.toggle(i, lines))
        assertEquals(LyricToggle.Limit, state.toggle(6, lines))
        assertEquals(6, state.count)
        assertEquals(lines.take(6).map { it.text }, state.selectedText(lines))
        state.toggle(0, lines)
        assertEquals(LyricToggle.Selected, state.toggle(6, lines))
        assertEquals(lines.drop(1).map { it.text }, state.selectedText(lines))
    }

    @Test fun spacersAndMusicMarkersCannotStartSelectionOrConsumeASlot() {
        val state = LyricSelectionState()
        val plain = listOf("", "  ", "…", "♪", " ♫ ♬ ", "🎶", "♪ La la ♪").map { LyricLine(-1, it) }
        for (i in -1 until plain.lastIndex) assertEquals(LyricToggle.Ignored, state.toggle(i, plain))
        assertFalse(state.selecting)
        assertEquals(LyricToggle.Selected, state.toggle(plain.lastIndex, plain))
        assertEquals(LyricToggle.Ignored, state.toggle(plain.size, plain))
        assertEquals(LyricToggle.Ignored, state.toggle(3, plain))
        assertEquals(listOf("♪ La la ♪"), state.selectedText(plain))
    }

    @Test fun zeroCheckedKeepsSelectionOpenAndCancelClearsPreviewAndLines() {
        val state = LyricSelectionState()
        state.toggle(0, lines)
        state.toggle(0, lines)
        assertTrue(state.selecting)
        assertEquals(0, state.count)
        state.preview = true
        assertFalse(state.preview)
        state.toggle(1, lines)
        state.preview = true
        assertTrue(state.preview)
        assertEquals(LyricToggle.Ignored, state.toggle(1, lines))
        state.preview = false
        assertTrue(state.selecting)
        assertEquals(listOf("君と"), state.selectedText(lines))
        state.preview = true
        state.cancel()
        assertFalse(state.preview)
        assertFalse(state.selecting)
        assertEquals(0, state.count)
        assertTrue(state.selectedText(lines).isEmpty())
    }
}
