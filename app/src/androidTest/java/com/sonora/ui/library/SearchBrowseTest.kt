package com.sonora.ui.library

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import com.sonora.ytm.YtmMoodItem
import com.sonora.ytm.YtmMoodSection
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SearchBrowseTest {
    @get:Rule val ui = createComposeRule()

    @Test fun categoriesKeepTheirParamsAndPositionAcrossDetailAndRestore() {
        val id = "FEmusic_moods_and_genres_category"
        val sections = listOf(
            YtmMoodSection("Moods & moments", listOf(
                YtmMoodItem("Commuting", id, "commute"),
                YtmMoodItem("Feel good", id, "happy"),
            )),
            YtmMoodSection("Genres", List(20) { YtmMoodItem("Genre $it", id, "genre-$it") }),
        )
        val opened = mutableListOf<Pair<String, String?>>()
        val detail = mutableStateOf(false)
        val loading = mutableStateOf(false)
        val restore = StateRestorationTester(ui)
        restore.setContent {
            val holder = rememberSaveableStateHolder()
            if (!detail.value) holder.SaveableStateProvider("search") {
                SearchBrowse(
                    sections = if (loading.value) emptyList() else sections,
                    loading = loading.value,
                    state = rememberLazyGridState(),
                    onRetry = {},
                    onYtmMood = { browseId, params ->
                        opened.add(browseId to params)
                        detail.value = true
                    },
                    modifier = Modifier.height(340.dp),
                )
            }
        }
        ui.onNodeWithText("Moods & moments").assertIsDisplayed()
        for (label in listOf("Commuting", "Feel good")) {
            ui.onNodeWithText(label).assertIsDisplayed().performClick()
            ui.runOnIdle { detail.value = false }
        }
        val grid = ui.onNode(hasScrollToIndexAction())
        grid.performScrollToNode(hasText("Genres"))
        ui.onNodeWithText("Genres").assertIsDisplayed()
        grid.performScrollToNode(hasText("Genre 19"))
        val lastCard = ui.onNodeWithText("Genre 19")
        val top = lastCard.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        lastCard.performClick()
        ui.runOnIdle {
            assertEquals(listOf(id to "commute", id to "happy", id to "genre-19"), opened)
            detail.value = false
        }
        assertEquals(top, lastCard.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top, 1f)

        ui.runOnIdle { loading.value = true }
        restore.emulateSavedInstanceStateRestore()
        ui.runOnIdle { loading.value = false }
        assertEquals(top, lastCard.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top, 1f)
    }
}
