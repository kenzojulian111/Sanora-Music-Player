package com.sonora.data

import org.junit.Assert.*
import org.junit.Test

class LrcLimitsTest {
    @Test fun normalImport() {
        val raw = "[00:01]Hello".byteInputStream().use(LrcParser::readFile)
        assertEquals("Hello", LrcParser.parse(raw).single().text)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOversizedStream() {
        ByteArray(LrcParser.MAX_BYTES + 1).inputStream().use(LrcParser::readFile)
    }

    @Test fun oversizedInputCannotFallBackToPlainText() {
        for (raw in listOf("[00:01]hello" + "x".repeat(LrcParser.MAX_BYTES), "[00:01]hi" + "\n".repeat(25_001))) {
            assertTrue(LrcParser.parse(raw).isEmpty())
            assertTrue(lyricLines(raw).isEmpty())
        }
    }
}
