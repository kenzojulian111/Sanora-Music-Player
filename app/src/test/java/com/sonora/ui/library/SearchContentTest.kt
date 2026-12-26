package com.sonora.ui.library

import com.sonora.ytm.YtmMoodItem
import com.sonora.ytm.YtmMoodSection
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchContentTest {
    private val id = "FEmusic_moods_and_genres_category"
    private val moods = YtmMoodSection("Moods & moments", listOf(YtmMoodItem("Commuting", id, "commute")))
    private val genres = YtmMoodSection("Genres", listOf(YtmMoodItem("Hip-Hop", id, "hiphop")))
    private val sections = listOf(genres, moods)

    @Test fun blankQueriesShowMoodsThenGenresWithOriginalEndpoints() {
        val browse = SearchContent.Browse(listOf(moods, genres))
        assertEquals(browse, searchContent("", sections))
        assertEquals(browse, searchContent("   ", sections))
    }

    @Test fun typingReplacesCategoriesAndClearingReturnsToBrowse() {
        val states = listOf("", " j ", "JVKE", "").map { searchContent(it, sections) }
        val browse = SearchContent.Browse(listOf(moods, genres))
        assertEquals(listOf(browse, SearchContent.Results("j"), SearchContent.Results("JVKE"), browse), states)
    }

    @Test fun catalogueAvailabilityDoesNotBlockSearchOrInventCategories() {
        assertEquals(SearchContent.Results("songs"), searchContent("songs", emptyList()))
        assertEquals(SearchContent.Browse(emptyList()), searchContent("", emptyList()))
        val localized = listOf(moods.copy(title = "Suasana hati"), genres.copy(title = "Genre"))
        assertEquals(SearchContent.Browse(localized), searchContent("", localized))
    }
}
