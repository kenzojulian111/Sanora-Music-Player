package com.sonora.ui

// Saved root IDs are independent of the tab's position in the capsule.
internal enum class BottomTab(val rootId: Int, val label: String, val icon: Symbol) {
    Home(0, "Home", Symbol.Home),
    Library(2, "Library", Symbol.Library),
    Albums(3, "Albums", Symbol.Album),
    Search(4, "Search", Symbol.Search);

    companion object {
        val pillTabs = listOf(Home, Library, Albums)
        const val LEGACY_EXPLORE = 1
    }
}

internal fun isSearchDestination(page: String?) =
    page.equals("explore", ignoreCase = true) || page.equals("search", ignoreCase = true)

internal data class TabTarget(val tab: BottomTab, val clearQuery: Boolean)

/** The old Explore tab and named route both open a blank Search, including after restore. */
internal fun resolveTab(rootId: Int, page: String? = null): TabTarget {
    val explore = rootId == BottomTab.LEGACY_EXPLORE || page.equals("explore", ignoreCase = true)
    val tab = when {
        explore || isSearchDestination(page) -> BottomTab.Search
        else -> BottomTab.entries.firstOrNull { it.rootId == rootId } ?: BottomTab.Home
    }
    return TabTarget(tab, clearQuery = explore)
}
