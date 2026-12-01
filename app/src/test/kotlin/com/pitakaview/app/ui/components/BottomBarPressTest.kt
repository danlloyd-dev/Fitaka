package com.pitakaview.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import com.github.takahirom.roborazzi.captureRoboImage
import com.pitakaview.app.domain.DarkModePref
import com.pitakaview.app.domain.ThemeId
import com.pitakaview.app.ui.navigation.MainTabs
import com.pitakaview.app.ui.theme.FitakaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A tab held down on the bottom bar (owner, 2026-11-30: "a disappearing dark highlight on the bottom bar, remove it"):
 * the bar looks the same as before the finger touched it, apart from nothing. The chosen tab's tile already says
 * which one was picked.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h200dp-xhdpi")
class BottomBarPressTest {
    @get:Rule
    val rule = createComposeRule()

    private fun Bitmap.pixels(): IntArray = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }

    @Test
    fun holdingATabDownDrawsNoDarkHighlight() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FitakaTheme(ThemeId.MANGO, DarkModePref.LIGHT) {
                var chosen by remember { mutableIntStateOf(0) }
                Box(Modifier.fillMaxWidth().background(FitakaTheme.colors.background)) {
                    FitakaBottomBar(MainTabs, chosen, onSelect = { chosen = it })
                }
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
        val before = rule.onRoot().captureToImage().asAndroidBitmap().pixels()

        // The finger is down on "Baon" (not chosen) and stays down: any press highlight would be drawn now.
        rule.onNodeWithText("Baon").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(300)
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/bottom_bar_held_down.png")
        val held = rule.onRoot().captureToImage().asAndroidBitmap().pixels()

        val changed = before.indices.count { before[it] != held[it] }
        assertEquals("pixels the press changed", 0, changed)
    }
}
