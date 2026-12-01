package com.pitakaview.app.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import com.pitakaview.app.ui.calendar.CALENDAR_DAY_TAG
import com.pitakaview.app.ui.calendar.CALENDAR_FILTER_TAG
import com.pitakaview.app.ui.calendar.CALENDAR_TAGLINE
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Calendar tab on the owner's phone size (about 390 x 850 dp): today's entry and today's payday are on
 * today, the filter by type hides and brings them back, and each one opens where it belongs. Date-proof: the
 * entry and the payday are made for whatever day the tests run (FlowTestBase.addPaydayDueToday).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h850dp-xhdpi")
class CalendarFlowTest : FlowTestBase() {

    /** A filter chip: the tabs carry the same words ("Kita"), so look inside the filter only. */
    private fun chip(label: String) = rule.onNode(hasText(label) and isSelectable() and hasAnyAncestor(hasTestTag(CALENDAR_FILTER_TAG)))

    private fun calendarTab() = rule.onNode(hasText("Calendar") and isSelectable())

    private fun openCalendar() {
        calendarTab().performClick()
        waitFor(CALENDAR_TAGLINE)
    }

    /** The day's list is under the month: scroll on to the end, as a person would (see the UI test lessons). */
    private fun scrollToEnd() {
        rule.onNode(hasScrollToNodeAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        rule.waitForIdle()
    }

    private fun assertShows(text: String) = assertTrue("\"$text\" is not on screen", shows(text))

    private fun todayWithAnEntryAndAPayday() {
        start()
        addExpense(12_345, note = "Calendar lunch")
        addPaydayDueToday(name = "Sahod")
        rule.waitUntil(10_000) { entries().size == 1 && paydays().size == 1 }
        openCalendar()
    }

    @Test
    fun todaysEntryAndPaydayAreOnTodayAndTheFilterPicksBetweenThem() {
        todayWithAnEntryAndAPayday()
        calendarTab().assertIsSelected()

        // Today is picked, and what a screen reader hears for it counts both.
        rule.onNode(hasTestTag(CALENDAR_DAY_TAG + today())).assertIsSelected()
        rule.waitUntil(10_000) {
            rule.onAllNodes(hasContentDescription("today, 1 entry, 1 coming up", substring = true)).fetchSemanticsNodes().size == 1
        }
        scrollToEnd()
        waitFor("Calendar lunch")
        assertShows("Sahod")
        assertShows("Coming up")
        chip("All").assertIsSelected()

        // Gastos only: the payday goes, the spending stays.
        chip("Gastos").performClick()
        rule.waitUntil(5_000) { !shows("Sahod") }
        assertShows("Calendar lunch")
        chip("All").assertIsNotSelected()
        chip("Gastos").assertIsSelected()

        // Kita as well: both again. Gastos off: only the payday. All: everything.
        chip("Kita").performClick()
        waitFor("Sahod")
        assertShows("Calendar lunch")
        chip("Gastos").performClick()
        rule.waitUntil(5_000) { !shows("Calendar lunch") }
        assertShows("Sahod")
        chip("All").performClick()
        waitFor("Calendar lunch")
        assertShows("Sahod")
        chip("All").assertIsSelected()
        chip("Kita").assertIsNotSelected()
    }

    @Test
    fun aComingUpPaydayAndALoggedEntryOpenWhereTheyBelong() {
        todayWithAnEntryAndAPayday()
        scrollToEnd()
        waitFor("Sahod")
        rule.onNode(hasText("Sahod") and hasClickAction()).assertIsDisplayed().performClick()
        waitFor("Edit payday")
        back()
        waitFor(CALENDAR_TAGLINE)

        scrollToEnd()
        waitFor("Calendar lunch")
        rule.onNode(hasText("Calendar lunch", substring = true) and hasClickAction()).assertIsDisplayed().performClick()
        waitFor("Edit entry")
    }

    @Test
    fun anotherDayCanBePickedAndSaysWhenNothingIsOnIt() {
        start()
        openCalendar()
        val other = if (today().dayOfMonth == 1) today().plusDays(1) else today().withDayOfMonth(1)
        rule.onNode(hasTestTag(CALENDAR_DAY_TAG + other)).performClick()
        rule.onNode(hasTestTag(CALENDAR_DAY_TAG + other)).assertIsSelected()
        rule.onNode(hasTestTag(CALENDAR_DAY_TAG + today())).assertIsNotSelected()
        scrollToEnd()
        waitFor("Nothing on this day")
    }
}
