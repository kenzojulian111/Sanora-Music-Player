package com.sonora.data

import org.junit.Assert.*
import org.junit.Test

class SidecarParsersTest {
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
 @Test fun invalidCueFrameRejected() {assertThrows(IllegalArgumentException::class.java) {CueParser.frame("00:01:75",96000)}}
 @Test fun lyricsSortMultiStampAndOffset() {
  val lines=LrcParser.parse("[offset:-100]\n[00:02.50]Later\n[00:00.2][00:01.200]Again\n[ar:Name]")
  assertEquals(listOf(100L,1100L,2400L),lines.map {it.timeMs})
  assertEquals(listOf("Again","Again","Later"),lines.map {it.text})
  assertEquals(-1,LrcParser.activeIndex(lines,0));assertEquals(1,LrcParser.activeIndex(lines,1200))
 }
}
