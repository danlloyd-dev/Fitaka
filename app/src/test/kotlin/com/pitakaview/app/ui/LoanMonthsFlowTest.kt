package com.pitakaview.app.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasClickAction
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.ui.utang.MONTHS_LABEL
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/**
 * The loan form's months box through the real app (the owner's ask, 2026-11-30): months and the total give each
 * payment, months and each payment give the total, and an existing loan keeps its total when its months change.
 * A tall screen keeps the whole form in view.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h1500dp-xhdpi")
class LoanMonthsFlowTest : FlowTestBase() {
    private fun chip(text: String) = rule.onNode(hasText(text) and isSelectable())
    private fun box(label: String) = rule.onNode(hasSetTextAction() and hasContentDescription(label))
    private fun textIn(label: String): String? = box(label).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text

    private fun waitForText(label: String, text: String) = rule.waitUntil(5_000) { textIn(label) == text }

    @Test
    fun monthsAndTheTotalGiveEachPaymentAndEachPaymentGivesTheTotal() {
        start()
        tapTab("Utang")
        tapButton("Add a loan")
        waitFor("How it is paid back")
        field(0).performTextInput("Pag-IBIG")
        loanAmountBox().performTextInput("10000")
        chip("Every month").performClick()
        waitFor(MONTHS_LABEL)
        box(MONTHS_LABEL).performTextInput("3")
        // The total is empty, so the amount borrowed is the total: ₱10,000.00 over 3 months.
        waitForText("How much each month", "3333.33")
        waitFor("3 payments of ₱3,333.33, the last one ₱3,333.34.")

        // Each payment typed: the total follows, and the months keep it.
        box("How much each month").performTextReplacement("4000")
        waitForText("Total to pay back, with interest", "12000")
        waitFor("3 payments of ₱4,000.00.")
        box(MONTHS_LABEL).performTextReplacement("6")
        waitForText("Total to pay back, with interest", "24000")
        assertEquals("each payment, typed last, stays", "4000", textIn("How much each month"))

        // The total typed again: each payment follows.
        box("Total to pay back, with interest").performTextReplacement("30000")
        waitForText("How much each month", "5000")
    }

    @Test
    fun anExistingLoanShowsItsMonthsAndKeepsItsTotalWhenTheyChange() {
        runBlocking {
            container.database.loanDao().insert(
                LoanEntity(
                    direction = LoanDirection.I_OWE, counterparty = "SSS loan", principalCentavos = 1_200_000, totalPayableCentavos = 1_200_000,
                    startDate = today().minusMonths(1), dueDate = today().plusDays(10), installmentCentavos = 100_000,
                    dueDayOfMonth = today().plusDays(10).dayOfMonth, createdAt = Instant.now(),
                ),
            )
        }
        start()
        tapTab("Utang")
        waitFor("SSS loan")
        rule.onNode(hasText("SSS loan") and hasClickAction()).performClick()
        waitFor("Left to pay")
        tapButton("Edit loan")
        waitFor(MONTHS_LABEL)
        assertEquals("₱12,000.00 at ₱1,000.00 a month", "12", textIn(MONTHS_LABEL))
        assertTrue(shows("12 payments of ₱1,000.00."))

        box(MONTHS_LABEL).performTextReplacement("24")
        waitForText("How much each month", "500")
        tapButton("Save")
        rule.waitUntil(10_000) { loans().single().loan.installmentCentavos == 50_000L }
        assertEquals("the total stays what it was", 1_200_000L, loans().single().loan.totalPayableCentavos)
    }
}
