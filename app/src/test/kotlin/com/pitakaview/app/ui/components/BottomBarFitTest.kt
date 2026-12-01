package com.pitakaview.app.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import com.pitakaview.app.domain.DarkModePref
import com.pitakaview.app.domain.FontChoice
import com.pitakaview.app.domain.ThemeId
import com.pitakaview.app.ui.navigation.CALENDAR_TAB
import com.pitakaview.app.ui.navigation.MainTabs
import com.pitakaview.app.ui.theme.FitakaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Seven tabs share the bar since the Calendar tab came (2026-12-01). On the owner's phone (390 dp wide) every
 * label must still be whole on one line, in every font Settings offers, with any tab chosen (the chosen one's
 * label is bold, so wider): not wrapped, not cut short and not running past its own room.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h300dp-xhdpi")
class BottomBarFitTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun layoutOf(label: String): TextLayoutResult {
        val node = rule.onNode(hasText(label), useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        return results.single()
    }

    @Test
    fun everyLabelFitsOnOneLineInEveryFont() {
        assertEquals("Calendar", MainTabs[CALENDAR_TAB].label)
        assertEquals(7, MainTabs.size)
        var font by mutableStateOf(FontChoice.SYSTEM)
        var chosen by mutableIntStateOf(0)
        rule.setContent {
            FitakaTheme(ThemeId.MANGO, DarkModePref.LIGHT, font = font) {
                Box(Modifier.fillMaxSize().background(FitakaTheme.colors.background), contentAlignment = Alignment.BottomCenter) {
                    FitakaBottomBar(MainTabs, chosen, onSelect = { chosen = it })
                }
            }
        }
        val tight = mutableListOf<String>()
        for (choice in FontChoice.entries) {
            font = choice
            for (index in MainTabs.indices) {
                chosen = index
                rule.waitForIdle()
                for (item in MainTabs) {
                    val text = layoutOf(item.label)
                    val fits = text.lineCount == 1 && !text.multiParagraph.didExceedMaxLines && !text.isLineEllipsized(0) &&
                        text.getLineRight(0) <= text.size.width + 0.5f
                    if (!fits) {
                        tight += "${item.label} in ${choice.label} with ${MainTabs[index].label} chosen " +
                            "(${text.lineCount} line(s), ${text.getLineRight(0)} of ${text.size.width} px)"
                    }
                }
            }
        }
        assertTrue("labels that do not fit: $tight", tight.isEmpty())
    }
}
