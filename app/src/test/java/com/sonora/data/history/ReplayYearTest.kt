package com.sonora.data.history

import com.sonora.data.Track
import com.sonora.ui.replay.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ReplayYearTest {
    @get:Rule val temp = TemporaryFolder()
    private val track = Track("a","file:a","A","Band","Album",180000,"audio/flac",null,year="2000")
    private fun row(i: Int, id: String = "a", hour: Int = 12, ms: Long = 30000L) =
        PlaybackHistoryEntity("$i",id,i.toLong(),ms,hour,"2027-01-01",title=id)
    private fun summary(vararg rows: PlaybackHistoryEntity) = ReplayAnalytics.calculate(rows.toList(),listOf(track),2027)

    @Test fun themesAndPillFollowAvailableYears() {
        val themes = listOf(2025,2026,2027,2030).map(::ReplayThemeSpec)
        themes.forEach { assertEquals(it.palette,ReplayThemeSpec(it.year).palette) }
        assertEquals(4,themes.distinctBy { it.palette }.size)
        assertEquals(4,themes.distinctBy { it.waveSeed }.size)
        assertEquals("REPLAY'26",ReplayYear.latest(listOf(2026),2027).pill)
        assertEquals("REPLAY'27",ReplayYear.latest(listOf(2026,2027),2027).pill)
        assertEquals("REPLAY'03",ReplayYear.latest(emptyList(),2103).pill)
    }

    @Test fun skipsAndLowData() {
        assertFalse(summary().unlocked)
        assertFalse(summary(row(1),row(2),row(3,ms=29999)).unlocked)
        assertFalse(summary(row(1,"b",ms=10000),row(2,"b",ms=10000),row(3,"b",ms=10000)).unlocked)
        assertTrue(summary(row(1),row(2),row(3)).unlocked)
    }

    @Test fun statusUsesQualifiedPlaysAndLibraryMembership() {
        val repeat = summary(row(1),row(2),row(3)).profile
        assertEquals(Sound.Repeat,repeat.sound)
        assertTrue(repeat.caption.contains("67%"))
        assertTrue(repeat.caption.contains("100%"))
        val open = summary(row(1,"x"),row(2,"x"),row(3,"x")).profile
        assertEquals(Sound.Open,open.sound)
        assertTrue(open.caption.contains("0%"))
        assertEquals(Sound.Night,summary(row(1,hour=22),row(2,hour=3),row(3,hour=4)).profile.sound)
        assertEquals(Sound.Explore,summary(row(1),row(2,"b"),row(3,"c")).profile.sound)
        assertEquals(Sound.Blend,summary(row(1),row(2),row(3,"c")).profile.sound)
    }

    @Test fun medianUsesDurationAndComparesLikeWithLike() {
        val tracks = listOf(track,track.copy(id="b",year="2012-02-03"),track.copy(id="c",year="2040"))
        val result = ReplayAnalytics.calculate(listOf(row(1),row(2),row(3,"b",ms=90000),row(4,"c")),tracks,2027)
        assertEquals(2012,result.profile.median)
        assertEquals(15,result.spotlight(2027,null).number)
        assertEquals(-11,result.spotlight(2027,summary(row(1))).delta)
        assertNull(result.spotlight(2027,summary(row(1,"missing"))).delta)
        val sparse = summary(row(1),row(2,"x",1),row(3,"y",1),row(4,"z",1))
        assertNull(sparse.profile.median)
        assertEquals(1,sparse.spotlight(2027,null).number)
        assertNull(sparse.spotlight(2027,ReplaySummary()).delta)
        assertEquals(2,sparse.spotlight(2027,summary(row(1,hour=23))).delta)
    }

    @Test fun noInventedRankings() {
        val sources = File("src/main/java/com/sonora/ui/replay").listFiles()!! + File("src/main/java/com/sonora/data/history/ReplayProfile.kt")
        sources.forEach { file ->
            val text = file.readText()
            listOf("Global Fan","Podcast","Top 0.5%","Spotify").forEach { assertFalse(file.name,text.contains(it,true)) }
        }
    }

    @Test fun filenameAndCacheAreBounded() {
        assertEquals("sonora-replay-iris-17.png",replayFilename("../ IRIS?",17))
        val dir=temp.newFolder("replay")
        val now=System.currentTimeMillis()
        fun create(name: String, age: Long) = File(dir,name).apply { writeText("test"); setLastModified(now-age) }
        val other=create("keep.txt",90000000)
        val stale=create("old.png",90000000)
        cleanReplay(dir,now)
        assertFalse(stale.exists())
        repeat(8) { create("$it.png",it*2000L) }
        cleanReplay(dir,now)
        assertTrue(other.exists())
        assertEquals(5,dir.listFiles()!!.count { it.extension=="png" })
        assertTrue(File(dir,"0.png").exists())
    }
}
