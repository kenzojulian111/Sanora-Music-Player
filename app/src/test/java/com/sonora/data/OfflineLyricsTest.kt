package com.sonora.data

import org.junit.Assert.*
import org.junit.Test

class OfflineLyricsTest {
    @Test fun enhancedLyricsPreserveWordsAndRepeatWithOffset() {
        val lines = LrcParser.parse("[offset:-100]\n[00:01][00:11]<00:01>hello <00:02>world<00:03>")
        assertEquals(listOf(900L,10900L), lines.map { it.timeMs })
        assertEquals("hello world", lines.first().text)
        assertEquals(3f, lines.first().sungOffset(1400), .001f)
        assertEquals(8.5f, lines.last().sungOffset(12400), .001f)
        assertEquals(11f, lines.last().sungOffset(12900), .001f)
    }

    @Test fun heldNotesAndInvalidTimesDoNotBreakLineSync() {
        val line = LrcParser.parse("[00:03]<00:03>hi<00:04><00:05>!<00:04><00:06>").single()
        assertEquals("hi!", line.text)
        assertEquals(2f, line.sungOffset(4500), .001f)
        assertEquals(2.5f, line.sungOffset(5500), .001f)
        assertTrue(LrcParser.parse("[00:03]hello").single().marks.isEmpty())
        val rows = LrcParser.parse("[00:01]one\n[00:01]two\n[00:09]three")
        assertEquals(1, LrcParser.activeIndex(rows, 1000))
        assertEquals(2, LrcParser.activeIndex(rows, 9999))
        assertEquals(-1, LrcParser.activeIndex(emptyList(), 12))
    }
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
        assertEquals(LyricsSource.entries.size, LyricsSource.entries.map { it.id }.distinct().size)
    }

    @Test fun lrcRedBestMatchesCoreTitleVersionArtistAndLength() {
        val hits = org.json.JSONArray("""
            [{"isrc":"GBAHT2400001","title":"Bohemian Rhapsody (2011 A Cappella Mix)","artist":"Queen","duration":356.5},
             {"isrc":"GBAHT2400002","title":"Bohemian Rhapsody","artist":"Queen","duration":352.0}]
        """.trimIndent())
        val best = lrcRedBest(hits, "Bohemian Rhapsody", "Queen", 352_000)
        assertEquals("GBAHT2400002", best?.getString("isrc"))
        // A live cut must not match the studio recording.
        assertNull(lrcRedBest(hits, "Bohemian Rhapsody (Live)", "Queen", 352_000))
    }

    @Test fun musixmatchSubtitleAndRichSyncConvertToEnhancedLrc() {
        val subtitle = mxmSubtitleToLrc("""[{"text":"hello there","time":{"total":12.5}}]""")
        assertEquals("[00:12.500]hello there", subtitle)
        val rich = mxmRichSyncToLrc(
            """[{"ts":1.0,"te":3.0,"text":"hi world","l":[{"c":"hi ","o":0.0},{"c":"world","o":1.0}]}]"""
        )
        assertTrue(rich.startsWith("[00:01.000]"))
        assertTrue("<00:01.000>hi" in rich)
        assertTrue("world" in rich)
        val parsed = LrcParser.parse(rich)
        assertEquals("hi world", parsed.single().text)
    }

    @Test fun appleTimedPayloadConvertsToEnhancedLrc() {
        val raw = """{"content":[{"timestamp":1000,"text":[{"text":"hel","timestamp":1000,"endtime":1300,"part":true},{"text":"lo","timestamp":1300,"endtime":1600}]},{"timestamp":5000,"text":[{"text":"next","timestamp":5000,"endtime":5400}]}]}"""
        val lrc = appleTimedLyrics(raw)
        assertTrue(lrc != null)
        val lines = LrcParser.parse(lrc!!)
        assertEquals(listOf("hello", "next"), lines.map { it.text })
        assertEquals(1000L, lines.first().timeMs)
        assertTrue(lines.first().marks.isNotEmpty())
    }

    @Test fun portatoKaraokePreservesWordTimesLineBreaksAndSpaces() {
        val qrc = """<QrcInfos><Lyric_1 LyricContent="[ti:Sample]
            |[1000,1000]hi (1000,500)there(1500,500)
            |[3200,500]you &amp; me(3200,500)"/></QrcInfos>""".trimMargin()
        val lyrics = OfflineLyrics(LyricsSource.Portato, lyricLines(betterLyrics(qrc)))
        assertTrue(lyrics.synced)
        assertEquals(listOf("hi there", "you & me"), lyrics.lines.map { it.text })
        assertEquals(5.5f, lyrics.lines.first().sungOffset(1750), .001f)
        assertEquals(3200L, lyrics.lines.last().timeMs)
    }
}
