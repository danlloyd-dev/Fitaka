package com.pitakaview.app.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.domain.GroupColor
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.ui.utang.GROUP_COLOR_TAG
import com.pitakaview.app.ui.utang.GROUP_HEADER_TAG
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/**
 * Loans grouped by platform on the owner's phone size (owner, 2026-12-01: "i have 3 GLoan utang so group it but
 * also i can see its individual status", with a colour picked on the group card).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h850dp-xhdpi")
class LoanGroupsFlowTest : FlowTestBase() {

    private fun addLoan(who: String, total: Long, dueInDays: Long, platform: String?): Long = runBlocking {
        val due = today().plusDays(dueInDays)
        container.ledger.addLoan(
            LoanEntity(
                direction = LoanDirection.I_OWE, counterparty = who, principalCentavos = total, totalPayableCentavos = total,
                startDate = today().minusMonths(1), dueDate = due, installmentCentavos = total / 4, dueDayOfMonth = due.dayOfMonth,
                createdAt = Instant.now(),
            ),
            platform = platform,
        ) { null }
    }

    private fun groups() = runBlocking { container.database.loanGroupDao().observeAll().first() }

    private fun groupHeader(id: Long) = rule.onNode(hasTestTag(GROUP_HEADER_TAG + id))

    private fun textIn(label: String): String? = rule.onNode(hasSetTextAction() and hasContentDescription(label))
        .fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text

    private fun threeLoansTwoOnGLoan(): Long {
        start()
        addLoan("GLoan", 1_800_000, dueInDays = 3, platform = "GLoan")
        addLoan("GLoan", 1_200_000, dueInDays = 10, platform = "GLoan")
        addLoan("Tita Baby", 300_000, dueInDays = 5, platform = null)
        rule.waitUntil(10_000) { loans().size == 3 }
        tapTab("Utang")
        waitFor("2 loans")
        return groups().single().id
    }

    @Test
    fun theGroupUnfoldsToEachLoanItsColourIsPickedAndALoanOpens() {
        val id = threeLoansTwoOnGLoan()
        // Folded: the group's own lines, not its loans'.
        groupHeader(id).assertIsDisplayed()
        assertFalse(shows("₱18,000.00 from"))
        rule.onNode(hasText("Tita Baby") and hasClickAction()).assertExists()

        groupHeader(id).performClick()
        waitFor("₱18,000.00 from")
        assertTrue(shows("₱12,000.00 from"))

        // The colour, picked on the card, is kept.
        assertEquals(GroupColor.RED.name, groups().single().color)
        rule.onNode(hasTestTag("$GROUP_COLOR_TAG$id-${GroupColor.TEAL.name}")).performScrollTo().performClick()
        rule.waitUntil(5_000) { groups().single().color == GroupColor.TEAL.name }
        // The card follows the database a moment later (Room tells the screen after the write): wait for the card
        // itself, then check. Asserted at once, it failed 2 runs of 4 (2026-12-01): the test raced the screen.
        val teal = hasTestTag("$GROUP_COLOR_TAG$id-${GroupColor.TEAL.name}") and isSelected()
        rule.waitUntil(5_000) { rule.onAllNodes(teal).fetchSemanticsNodes().size == 1 }
        rule.onNode(hasTestTag("$GROUP_COLOR_TAG$id-${GroupColor.RED.name}")).assertIsNotSelected()

        // Each loan opens its own screen; back on Utang the group is still open.
        rule.onNode(hasText("₱18,000.00 from", substring = true) and hasClickAction()).performScrollTo().performClick()
        waitFor("Left to pay")
        back()
        waitFor("₱12,000.00 from")
    }

    @Test
    fun aLoanIsTakenOutOfItsGroupOnItsForm() {
        val id = threeLoansTwoOnGLoan()
        groupHeader(id).performClick()
        waitFor("₱12,000.00 from")
        rule.onNode(hasText("₱12,000.00 from", substring = true) and hasClickAction()).performScrollTo().performClick()
        waitFor("Left to pay")
        tapButton("Edit loan")
        waitFor("Platform or group")
        assertEquals("the loan's group is in its box", "GLoan", textIn("Platform or group"))

        // The group's chip is picked; a second tap takes the loan out.
        val chip = rule.onNode(hasText("GLoan") and isSelectable())
        chip.assertIsSelected().performClick()
        rule.waitUntil(5_000) { textIn("Platform or group").isNullOrEmpty() }
        tapButton("Save")
        rule.waitUntil(10_000) { loans().count { it.loan.groupId != null } == 1 }
        assertNull(loans().first { it.loan.totalPayableCentavos == 1_200_000L }.loan.groupId)
        // Saved, the form goes back to the loan's own screen; from there, Utang shows the group with its one loan left
        // and the loan taken out on its own, under the name it was given.
        waitFor("Left to pay")
        back()
        waitFor("1 loan")
        assertTrue(rule.onAllNodes(hasText("GLoan") and hasClickAction()).fetchSemanticsNodes().isNotEmpty())
    }

}
