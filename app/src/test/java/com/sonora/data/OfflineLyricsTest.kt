package com.sonora.data

import org.junit.Assert.*
import org.junit.Test

class OfflineLyricsTest {
    @Test fun mixedJapanese() {
        assertEquals("watashi wa neko", JapaneseRomajiConverter.convert("私はネコ"))
        assertEquals("music", JapaneseRomajiConverter.convert("music"))
    }
    @Test fun japaneseReadingsLeaveLatinLinesAlone() {
        assertEquals("hello", JapaneseRomajiConverter.convert("hello"))
        assertEquals("sakura", JapaneseRomajiConverter.convert("さくら").replace(" ", ""))
    }

    @Test fun providerTimesRemainSeekableAndPlainLinesNeverSeek() {
        val timed = OfflineLyrics(LyricsSource.Plus, lyricLines(timedLine(125007, "one")))
        assertTrue(timed.synced)
        assertEquals(125007L, timed.lines.single().timeMs)
        val plain = OfflineLyrics(LyricsSource.Genius, lyricLines("one\n\ntwo"))
        assertFalse(plain.synced)
        assertEquals(listOf("one", "two"), plain.lines.map { it.text })
        assertEquals(6, LyricsSource.entries.map { it.id }.distinct().size)
    }
}
