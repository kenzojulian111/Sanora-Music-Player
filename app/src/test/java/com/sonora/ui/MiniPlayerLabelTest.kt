package com.sonora.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MiniPlayerLabelTest {
    @Test fun longTitleStaysIntactOnOneLineForLayoutEllipsis() {
        val title = "長い曲名 🎶 ".repeat(1000) + "(Orchestral Version)"
        assertEquals("Artist $title", miniPlayerLabel(" Artist\n$title "))
        assertEquals("", miniPlayerLabel("\r\n"))
    }
}
