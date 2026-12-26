package com.sonora.data

data class LyricMark(val timeMs: Long, val offset: Int)
data class WordTiming(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val startOffset: Int,
    val endOffset: Int,
)
data class LyricLine(
    val timeMs: Long,
    val text: String,
    val marks: List<LyricMark> = emptyList(),
    val wordTimings: List<WordTiming> = emptyList(),
    val hasTrueWordSync: Boolean = wordTimings.isNotEmpty(),
) {
    fun sungOffset(position: Long): Float {
        val index = marks.indexOfLast { it.timeMs <= position }
        if (index < 0) return 0f
        val mark = marks[index]
        val next = marks.getOrNull(index + 1) ?: return text.length.toFloat()
        val progress = (position - mark.timeMs).toFloat() / (next.timeMs - mark.timeMs)
        return mark.offset + progress * (next.offset - mark.offset)
    }
}

private fun timedWords(text: String, marks: List<LyricMark>): List<WordTiming> = marks.zipWithNext().mapNotNull { (from, until) ->
    val segmentStart = from.offset.coerceIn(0, text.length)
    val segmentEnd = until.offset.coerceIn(segmentStart, text.length)
    val segment = text.substring(segmentStart, segmentEnd)
    val leading = segment.indexOfFirst { !it.isWhitespace() }.takeIf { it >= 0 } ?: return@mapNotNull null
    val trailing = segment.indexOfLast { !it.isWhitespace() } + 1
    val startOffset = segmentStart + leading
    val endOffset = segmentStart + trailing
    if (until.timeMs <= from.timeMs || endOffset <= startOffset) null
    else WordTiming(text.substring(startOffset, endOffset), from.timeMs, until.timeMs, startOffset, endOffset)
}

// A single interval can be only the lyric line's start/end. Require at least
// two independently timed tokens before presenting the data as word karaoke.
private fun isTrueWordSync(words: List<WordTiming>): Boolean = words.size >= 2

object LrcParser {
    // Bound both UTF-8 file size and decoded input before regex work or plain-text fallback.
    const val MAX_BYTES = 1024 * 1024
    private const val MAX_LINES = 25_000

    internal fun accepts(text: String): Boolean = text.length <= MAX_BYTES &&
        text.lineSequence().take(MAX_LINES + 1).count() <= MAX_LINES

    internal fun readFile(input: java.io.InputStream): String {
        val bytes = ByteArray(MAX_BYTES + 1)
        var size = 0
        while (size < bytes.size) {
            val count = input.read(bytes, size, bytes.size - size)
            if (count < 0) break
            require(count > 0)
            size += count
        }
        require(size in 1..MAX_BYTES)
        return bytes.decodeToString(0, size, throwOnInvalidSequence = true)
            .removePrefix("\uFEFF").also { require(accepts(it)) }
    }

    private val timestamp = Regex("\\[(\\d+):(\\d{2})(?:[.:](\\d{1,3}))?]")
    private val offsetTag = Regex("\\[offset:([+-]?\\d+)]", RegexOption.IGNORE_CASE)

    private val word = Regex("<(\\d+):(\\d{2})(?:[.:](\\d{1,3}))?>")

    private fun timestampMs(match: MatchResult, offset: Long): Long? {
        val minutes = match.groupValues[1].toLongOrNull() ?: return null
        val seconds = match.groupValues[2].toInt().takeIf { it < 60 } ?: return null
        val fraction = match.groupValues[3].padEnd(3, '0').toLong()
        return try {
            Math.addExact(Math.addExact(Math.multiplyExact(minutes, 60_000L), seconds * 1000L + fraction), offset).coerceAtLeast(0)
        } catch (_: ArithmeticException) { null }
    }

    private fun timedBody(body: String, offset: Long, start: Long): LyricLine {
        if ('<' !in body) return LyricLine(start, body)
        val marks = mutableListOf<LyricMark>()
        val text = buildString {
            var cursor = 0
            for (match in word.findAll(body)) {
                append(body, cursor, match.range.first)
                cursor = match.range.last + 1
                val time = timestampMs(match, offset) ?: continue
                if (time < (marks.lastOrNull()?.timeMs ?: start)) continue
                marks.add(LyricMark(time, length))
            }
            append(body, cursor, body.length)
        }
        val words = timedWords(text, marks)
        return LyricLine(start, text, marks, words, isTrueWordSync(words))
    }

    fun parse(text: String): List<LyricLine> {
        if (!accepts(text)) return emptyList()
        val offset = offsetTag.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        return text.lineSequence().filter { it.length <= 16 * 1024 }.flatMap { line ->
            val body = line.replace(timestamp, "").trim()
            val times = timestamp.findAll(line).mapNotNull { timestampMs(it, offset) }.toList()
            val first = times.firstOrNull() ?: return@flatMap emptySequence()
            val parsed = timedBody(body, offset, first)
            if (times.size.toLong() * parsed.marks.size > 16384) return@flatMap emptySequence()
            times.asSequence().map { time ->
                if (time == first) parsed else parsed.copy(timeMs = time, marks = parsed.marks.mapNotNull { mark ->
                    val delta = mark.timeMs - first
                    if (Long.MAX_VALUE - time < delta) null else mark.copy(timeMs = time + delta)
                }, wordTimings = parsed.wordTimings.mapNotNull { word ->
                    val startDelta = word.startMs - first
                    val endDelta = word.endMs - first
                    if (Long.MAX_VALUE - time < endDelta) null else word.copy(startMs = time + startDelta, endMs = time + endDelta)
                })
            }
        }.take(10_000).sortedBy { it.timeMs }.toList().let { parsed ->
            // Walk backwards so simultaneous lines share the next strictly later cue.
            // Avoid copying the entire remaining list once per line.
            val result = parsed.toMutableList()
            var nextStart: Long? = null
            for (index in parsed.indices.reversed()) {
                val line = parsed[index]
                val following = parsed.getOrNull(index + 1)
                if (following != null && following.timeMs > line.timeMs) nextStart = following.timeMs
                val last = line.marks.lastOrNull()
                if (last == null || last.offset >= line.text.length || nextStart == null || nextStart <= last.timeMs) continue
                val closedMarks = line.marks + LyricMark(nextStart, line.text.length)
                val words = timedWords(line.text, closedMarks)
                result[index] = line.copy(marks=closedMarks, wordTimings=words, hasTrueWordSync=isTrueWordSync(words))
            }
            result
        }
    }

    fun activeIndex(lines: List<LyricLine>, positionMs: Long): Int {
        var low = 0
        var high = lines.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timeMs <= positionMs) low = mid + 1 else high = mid
        }
        return low - 1
    }
}

data class CueTrack(val number: Int, val title: String, val performer: String, val startFrame: Long, val endFrame: Long)
data class CueSheet(val file: String, val title: String, val performer: String, val tracks: List<CueTrack>)

/** Parser for single-image CUE sheets. CUE time is measured in CD sectors (75 per second). */
object CueParser {
    private val fileLine = Regex("^FILE\\s+(.+)$", RegexOption.IGNORE_CASE)

    fun frame(timestamp: String, rate: Int): Long {
        require(rate > 0) { "Invalid source sample rate" }
        val parts = timestamp.split(':').map(String::toLong)
        require(parts.size == 3 && parts[0] >= 0 && parts[1] in 0..59 && parts[2] in 0..74) {
            "Invalid CUE index time: $timestamp"
        }
        try {
            val seconds = Math.addExact(Math.multiplyExact(parts[0], 60L), parts[1])
            return Math.addExact(Math.multiplyExact(seconds, rate.toLong()), parts[2] * rate / 75)
        } catch (_: ArithmeticException) {
            throw IllegalArgumentException("CUE index exceeds supported duration")
        }
    }

    fun referencedFile(text: String): String {
        val lines = text.lineSequence().map(String::trim).mapNotNull(fileLine::find).toList()
        require(lines.size == 1) { "CUE must reference exactly one source file" }
        val rest = lines.single().groupValues[1].trim()
        val quoted = Regex("^\"([^\"]+)\"\\s+\\S+\\s*$").find(rest)?.groupValues?.get(1)
            ?: Regex("^'([^']+)'\\s+\\S+\\s*$").find(rest)?.groupValues?.get(1)
        if (quoted != null) return quoted
        val tokens = rest.split(Regex("\\s+")).filter(String::isNotBlank)
        require(tokens.size >= 2) { "CUE FILE must include a filename and file type" }
        return tokens.dropLast(1).joinToString(" ")
    }

    fun parse(text: String, rate: Int, total: Long): CueSheet {
        require(text.length <= 1024 * 1024) { "Oversized CUE sheet" }
        data class Entry(val number: Int, var title: String = "", var performer: String = "", var start: Long? = null)
        require(rate > 0 && total >= 0) { "Invalid source stream bounds" }
        val file = referencedFile(text)
        var title = ""
        var performer = ""
        var current: Entry? = null
        val entries = mutableListOf<Entry>()

        text.lineSequence().forEach { line ->
            val match = Regex("^(\\S+)(?:\\s+(.*))?$").find(line.trim()) ?: return@forEach
            val key = match.groupValues[1].uppercase()
            val value = match.groupValues[2].trim().trim('\"', '\'')
            when (key) {
                "TRACK" -> {
                    val number = value.trim().substringBefore(' ').toInt()
                    require(number > 0) { "Invalid CUE track number" }
                    require(entries.none { it.number == number } && entries.size < 1000) { "Duplicate or excessive CUE tracks" }
                    current = Entry(number).also(entries::add)
                }
                "TITLE" -> if (current == null) title = value else current.title = value
                "PERFORMER" -> if (current == null) performer = value else current.performer = value
                "INDEX" -> {
                    val fields = value.split(Regex("\\s+"))
                    if (fields.size == 2 && fields[0] == "01") {
                        val entry = requireNotNull(current) { "CUE index without a track" }
                        require(entry.start == null) { "Duplicate CUE INDEX 01" }
                        entry.start = frame(fields[1], rate)
                    }
                }
            }
        }

        val valid = entries.filter { it.start != null }
        require(valid.zipWithNext().all { (a, b) -> a.start!! < b.start!! }) { "CUE indexes must increase" }
        require(valid.all { it.start!! <= total }) { "CUE index falls beyond FLAC duration" }
        val tracks = valid.mapIndexed { index, entry ->
            CueTrack(
                entry.number, entry.title.ifBlank { "Track ${entry.number}" }, entry.performer.ifBlank { performer },
                entry.start!!, valid.getOrNull(index + 1)?.start ?: total,
            )
        }
        return CueSheet(file, title, performer, tracks)
    }
}
