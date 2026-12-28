package com.sonora.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BottomTabTest {
    @Test fun fourPillPositionsAndDetachedSearchKeepTheirSavedIds() {
        val pill = BottomTab.pillTabs
        assertEquals(listOf("Home", "Radio", "Library", "Albums"), pill.map { it.label })
        assertEquals(listOf(0, 5, 2, 3), pill.map { it.rootId })
        assertEquals(Symbol.Radio, compactTab(BottomTab.Radio)?.icon)
        for ((a, b) in BottomTab.entries.zipWithNext()) {
            val x = tabPosition(a.rootId)
            val y = tabPosition(b.rootId)
            assertEquals(1, com.sonora.ui.theme.tabDirection(x,y))
            assertEquals(-1, com.sonora.ui.theme.tabDirection(y,x))
        }
        assertEquals(listOf(BottomTab.Search), BottomTab.entries - pill.toSet())
        assertEquals(4, BottomTab.Search.rootId)
        for (tab in BottomTab.entries) {
            assertEquals(TabTarget(tab, clearQuery = false), resolveTab(tab.rootId))
        }
    }

    @Test fun oldExploreRootAndNamedCallbacksOpenBlankSearch() {
        val browse = TabTarget(BottomTab.Search, clearQuery = true)
        assertEquals(browse, resolveTab(1))
        assertEquals(browse, resolveTab(1, "ytm"))
        for (name in listOf("explore", "Explore")) {
            assertTrue(isSearchDestination(name))
            assertEquals(browse, resolveTab(BottomTab.Library.rootId, name))
        }
        assertFalse(isSearchDestination("ytm"))
        assertFalse(isSearchDestination("playlist"))
        assertEquals(TabTarget(BottomTab.Search, clearQuery = false), resolveTab(0, "search"))
    }
}
