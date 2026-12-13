package com.sonora.data

import org.junit.Assert.*
import org.junit.Test

class SidecarParsersTest {
 @Test fun longHighRateCueAndOverflow() {
  assertEquals(2764800000L,CueParser.frame("240:00:00",192000))
  assertEquals(1382400000L,CueParser.frame("240:00:00",96000))
  assertThrows(IllegalArgumentException::class.java) {CueParser.frame("9223372036854775807:00:00",192000)}
 }
 @Test fun missingOverlappingAndDuplicateCueEntriesRejected() {
  assertThrows(IllegalArgumentException::class.java) {CueParser.parse("TRACK 01 AUDIO\nINDEX 01 00:00:00",96000,10000000)}
  for(times in listOf("00:02:00" to "00:01:00","00:01:00" to "00:01:00")) {
   val cue="FILE \"test.flac\" WAVE\nTRACK 01 AUDIO\nINDEX 01 ${times.first}\nTRACK 02 AUDIO\nINDEX 01 ${times.second}"
   assertThrows(IllegalArgumentException::class.java) {CueParser.parse(cue,96000,10000000)}
  }
  assertThrows(IllegalArgumentException::class.java) {CueParser.parse("FILE test.flac WAVE\nTRACK 01 AUDIO\nINDEX 01 00:00:00\nINDEX 01 00:01:00",96000,10000000)}
 }
 @Test fun malformedAndOversizedLyricsAreBounded() {
  assertEquals(emptyList<LyricLine>(),LrcParser.parse("[99:99.99]bad\n[9999999999999999999999:01]bad\n[offset:9223372036854775807]\n[01:00.00]overflow"))
  assertTrue(LrcParser.parse("x".repeat(500*1024)).isEmpty())
  assertEquals(10000,LrcParser.parse("[00:00.01]line\n".repeat(20000)).size)
  val random=java.util.Random(42)
  repeat(300) { LrcParser.parse(buildString { repeat(1000) {append(random.nextInt(128).toChar())} }) }
 }
 @Test fun cueCdFramePrecision() {
  assertEquals(44100L,CueParser.frame("00:01:00",44100))
  assertEquals(588L,CueParser.frame("00:00:01",44100))
  assertEquals(1280L,CueParser.frame("00:00:01",96000))
  assertEquals(7672320L,CueParser.frame("01:19:69",96000))
 }
 @Test fun cueTrackBoundsAndInheritance() {
  val cue="""PERFORMER "Ensemble"
TITLE "Session"
FILE "image.flac" WAVE
 TRACK 01 AUDIO
  TITLE "First"
  INDEX 01 00:00:00
 TRACK 02 AUDIO
  TITLE "Second"
  PERFORMER "Solo"
  INDEX 01 00:10:01"""
  val sheet=CueParser.parse(cue,44100,1000000)
  assertEquals("image.flac",sheet.file);assertEquals("Ensemble",sheet.tracks[0].performer)
  assertEquals(441588L,sheet.tracks[0].endFrame);assertEquals(441588L,sheet.tracks[1].startFrame)
  assertEquals(1000000L,sheet.tracks[1].endFrame);assertEquals("Solo",sheet.tracks[1].performer)
 }
 @Test fun cueFileReferenceSupportsQuotedNamesWithSpacesAndRejectsMultipleFiles() {
  assertEquals("disc image.flac",CueParser.referencedFile("FILE \"disc image.flac\" WAVE"))
  assertEquals("disc image.flac",CueParser.referencedFile("FILE disc image.flac WAVE"))
  assertThrows(IllegalArgumentException::class.java) {CueParser.referencedFile("FILE \"a.flac\" WAVE\nFILE \"b.flac\" WAVE")}
 }
 @Test fun invalidCueFrameRejected() {assertThrows(IllegalArgumentException::class.java) {CueParser.frame("00:01:75",96000)}}
 @Test fun lyricsSortMultiStampAndOffset() {
  val lines=LrcParser.parse("[offset:-100]\n[00:02.50]Later\n[00:00.2][00:01.200]Again\n[ar:Name]")
  assertEquals(listOf(100L,1100L,2400L),lines.map {it.timeMs})
  assertEquals(listOf("Again","Again","Later"),lines.map {it.text})
  assertEquals(-1,LrcParser.activeIndex(lines,0));assertEquals(1,LrcParser.activeIndex(lines,1200))
 }
}
