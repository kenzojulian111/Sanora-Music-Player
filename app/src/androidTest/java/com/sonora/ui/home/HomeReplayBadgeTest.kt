package com.sonora.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.sonora.ui.theme.SonoraTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HomeReplayBadgeTest {
    @get:Rule val ui = createComposeRule()

    @Test fun rimStaysInsideCapsuleAndClickUsesUpdatedYear() {
        val year = mutableStateOf(2026)
        val angle = mutableStateOf(0f)
        val sweep = mutableStateOf(.35f)
        val backdrop = Color.Magenta
        var clicked = 0
        ui.setContent {
            SonoraTheme {
                Box(Modifier.fillMaxSize().background(backdrop), contentAlignment = Alignment.Center) {
                    // Measure the visible badge independently of its expanded touch target.
                    Box(Modifier.testTag("badge")) {
                        val current = year.value
                        HomeReplayBadge(current, sweep, angle, onClick = { clicked = current })
                    }
                }
            }
        }
        ui.onNodeWithText("REPLAY'26").assertIsDisplayed()
        val badge = ui.onNodeWithTag("badge").assertHeightIsEqualTo(34.dp)
        val rimColors = mutableSetOf<Int>()
        for (degrees in listOf(0f, 90f, 180f, 270f)) {
            ui.runOnIdle { angle.value = degrees }
            val image = badge.captureToImage().asAndroidBitmap()
            rimColors += image.getPixel(image.width / 2, 0)
            val inset = image.height / 12
            for (x in listOf(inset, image.width - 1 - inset)) {
                for (y in listOf(inset, image.height - 1 - inset)) {
                    assertEquals("Angle $degrees at ($x, $y)", backdrop.toArgb(), image.getPixel(x, y))
                }
                assertNotEquals(backdrop.toArgb(), image.getPixel(x, image.height / 2))
            }
        }
        assertTrue("The highlight should move along the rim", rimColors.size > 1)
        ui.runOnIdle { year.value = 2027 }
        ui.onNodeWithText("REPLAY'27").assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(2027, clicked) }
    }
}
