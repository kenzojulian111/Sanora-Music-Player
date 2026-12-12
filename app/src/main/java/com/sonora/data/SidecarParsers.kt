package com.sonora.data

data class LyricLine(val timeMs: Long, val text: String)
object LrcParser {
    fun parse(text: String): List<LyricLine> {
        val offset=Regex("\\[offset:([+-]?\\d+)]",RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0
        val stamp=Regex("\\[(\\d+):(\\d{2})(?:[.:](\\d{1,3}))?]")
        return text.lineSequence().flatMap { line ->
            val words=line.replace(stamp, "").trim()
            stamp.findAll(line).map { m ->
                val fraction=m.groupValues[3].padEnd(3,'0').take(3).toLongOrNull() ?: 0
                LyricLine((m.groupValues[1].toLong()*60000+m.groupValues[2].toLong()*1000+fraction+offset).coerceAtLeast(0),words)
            }
        }.sortedBy { it.timeMs }.toList()
    }
    fun activeIndex(lines: List<LyricLine>, positionMs: Long) = lines.indexOfLast { it.timeMs<=positionMs }
}
data class CueTrack(val number: Int,val title: String,val performer: String,val startFrame: Long,val endFrame: Long)
data class CueSheet(val file: String,val title: String,val performer: String,val tracks: List<CueTrack>)
object CueParser {
    fun frame(timestamp: String,rate: Int): Long {
        val p=timestamp.split(':').map(String::toLong);require(p.size==3 && p[1] in 0..59 && p[2] in 0..74)
        return ((p[0]*60+p[1])*75+p[2])*rate/75
    }
    fun parse(text: String,rate: Int,total: Long): CueSheet {
        data class Entry(val n: Int,var title: String="",var artist: String="",var start: Long?=null)
        var file="";var title="";var artist="";var current: Entry?=null
        val entries=mutableListOf<Entry>()
        text.lineSequence().forEach { line ->
            val s=line.trim();val key=s.substringBefore(' ').uppercase();val value=s.substringAfter(' ', "").trim().trim('"')
            when(key) {
                "FILE" -> {require(file.isEmpty()) {"Multi-file CUE is not supported"}; file=Regex("\"([^\"]+)\"").find(s)?.groupValues?.get(1) ?: s.substringAfter(' ').substringBeforeLast(' ')}
                "TRACK" -> {current=Entry(value.substringBefore(' ').toInt());entries.add(current!!)}
                "TITLE" -> if(current==null) title=value else current!!.title=value
                "PERFORMER" -> if(current==null) artist=value else current!!.artist=value
                "INDEX" -> if(value.startsWith("01 ")) current?.start=frame(value.substringAfter(' '),rate)
            }
        }
        require(file.isNotBlank() && rate>0)
        val valid=entries.filter {it.start!=null};require(valid.zipWithNext().all { (a,b) -> a.start!!<=b.start!! })
        return CueSheet(file,title,artist,valid.mapIndexed { i,e ->
            CueTrack(e.n,e.title.ifBlank {"Track ${e.n}"},e.artist.ifBlank {artist},e.start!!.coerceIn(0,total),
                (valid.getOrNull(i+1)?.start ?: total).coerceIn(0,total))
        })
    }
}
