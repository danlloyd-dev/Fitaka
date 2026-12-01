package com.pitakaview.app.ui

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Pages slide the way the bottom bar goes (owner, 2026-11-30): to a tab on the right the new page comes in from the
 * right, to one on the left from the left. Checked frame by frame on a held clock, by where the arriving page's
 * header title is; a frame part-way is kept to be looked at.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h850dp-xhdpi")
class TabSlideTest : FlowTestBase() {
    /** The left edge of the page header titled [title] (a heading; not the tab's label, nor a card on Home). */
    private fun titleLeft(title: String): Float? =
        rule.onAllNodes(hasText(title) and isHeading()).fetchSemanticsNodes().minOfOrNull { it.boundsInRoot.left }

    /** Taps [tab] and follows the arriving page's title, one frame at a time (a held clock lands a frame's work only when looked at). */
    private fun switchTo(tab: String, frame: String): List<Float> {
        rule.mainClock.autoAdvance = false
        rule.onNode(hasText(tab) and isSelectable()).performClick()
        val seen = (1..14).mapNotNull { i ->
            rule.mainClock.advanceTimeByFrame()
            titleLeft(tab).also { if (i == 6) rule.onRoot().captureRoboImage("build/outputs/roborazzi/tab_slide_$frame.png") }
        }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        return seen
    }

    @Test
    fun aTabOnTheRightComesInFromTheRightAndOneOnTheLeftFromTheLeft() {
        start()
        val width = rule.onRoot().fetchSemanticsNode().size.width

        // Home -> Ipon: to the right. The page's title starts right of the middle and moves left.
        val right = switchTo("Ipon", "home_to_ipon")
        assertTrue("seen while moving: $right", right.size >= 3)
        assertTrue("came in from the right: $right of $width", right.first() > width / 2f && right.last() < right.first())

        // Ipon -> Kita: to the left. The page's title starts off the left edge and moves right.
        val left = switchTo("Kita", "ipon_to_kita")
        assertTrue("seen while moving: $left", left.size >= 3)
        assertTrue("came in from the left: $left", left.first() < 0f && left.last() > left.first())
    }
}
