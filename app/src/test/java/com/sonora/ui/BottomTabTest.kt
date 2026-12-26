package com.sonora.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BottomTabTest {
    @Test fun threePillPositionsAndDetachedSearchKeepTheirSavedIds() {
        val pill = BottomTab.pillTabs
        assertEquals(listOf("Home", "Library", "Albums"), pill.map { it.label })
        assertEquals(listOf(0, 2, 3), pill.map { it.rootId })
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
