package com.pitakaview.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.test.performScrollTo
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.data.repo.KINSENAS_NOTE
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.domain.WalletShortText
import com.pitakaview.app.ui.sections.FROM_WHICH_PAY
import com.pitakaview.app.ui.sections.payChipLabel
import com.pitakaview.app.ui.utang.MOVE_BACK_TAG
import com.pitakaview.app.ui.utang.PAY_AHEAD_TAG
import com.pitakaview.app.ui.utang.payAllLabel
import kotlinx.coroutines.flow.first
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
 * Paying loans per kinsenas (owner, 2026-12-01): this kinsenas on Utang, a later payment moved in and back, "Pay all"
 * from one wallet filed under the payday, and the payment form's choice of pay. Date-proof: a weekly payday on today's
 * weekday (FlowTestBase.addPaydayDueToday) makes today this kinsenas' payday and a week on the next.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h1600dp-xhdpi")
class KinsenasFlowTest : FlowTestBase() {

    private fun addLoan(name: String, dueInDays: Long): Long = runBlocking {
        val due = today().plusDays(dueInDays)
        container.database.loanDao().insert(
            LoanEntity(
                direction = LoanDirection.I_OWE, counterparty = name, principalCentavos = 1_200_000, totalPayableCentavos = 1_200_000,
                startDate = today().minusMonths(1), dueDate = due, installmentCentavos = 300_000, dueDayOfMonth = due.dayOfMonth,
                createdAt = Instant.now(),
            ),
        )
    }

    private fun ahead() = runBlocking { container.settings.kinsenasAhead.first() }

    private fun payments() = runBlocking { container.database.transactionDao().observeRecent(20).first() }.filter { it.purpose == TxPurpose.LOAN_PAYMENT }

    /** [cash]: what Cash holds to pay from (no wallet goes below zero by hand, 2026-12-03). */
    private fun onUtangWithTwoLoans(cash: Long = 1_000_000): Pair<Long, Long> {
        start()
        fund(cash)
        addPaydayDueToday()
        val now = addLoan("Pag-IBIG", dueInDays = 0)
        val later = addLoan("GLoan", dueInDays = 10)
        rule.waitUntil(10_000) { loans().size == 2 && paydays().size == 1 }
        tapTab("Utang")
        waitFor(payAllLabel(300_000))
        return now to later
    }

    @Test
    fun aLaterPaymentIsMovedInAndBackThenAllIsPaidFromOneWalletUnderThePay() {
        val (now, later) = onUtangWithTwoLoans(cash = 0)
        assertTrue("due today: this kinsenas", shows("Pag-IBIG"))
        assertTrue(shows("Pay ahead from this pay"))

        // GLoan, due after the next payday, is moved into this kinsenas, then back, then in again.
        rule.onNode(hasTestTag(PAY_AHEAD_TAG + later)).performScrollTo().performClick()
        waitFor(payAllLabel(600_000))
        assertEquals(1, ahead().size)
        rule.onNode(hasTestTag(MOVE_BACK_TAG + later)).performScrollTo().performClick()
        waitFor(payAllLabel(300_000))
        assertEquals(emptySet<String>(), ahead())
        rule.onNode(hasTestTag(PAY_AHEAD_TAG + later)).performScrollTo().performClick()
        waitFor(payAllLabel(600_000))

        // Pay all, asked first, from Cash (where the pay lands), filed under today's pay.
        fun payAll() {
            rule.onNode(hasText(payAllLabel(600_000)) and hasClickAction()).performScrollTo().performClick()
            waitFor("Pay this kinsenas?")
            rule.onNode(hasText(payAllLabel(600_000)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        }
        // Cash holds nothing yet: none of it is paid, and the pop-up says what Cash has and what this needs.
        payAll()
        waitFor("Not enough in Cash")
        assertTrue(shows("Cash has nothing left."))
        assertTrue(shows("This needs ₱6,000.00."))
        assertTrue("not one of the two was paid", payments().isEmpty())
        tapButton(WalletShortText.OK)
        rule.waitUntil(5_000) { !shows("Not enough in Cash") }
        // With the pay in Cash, the same tap pays both.
        fund(600_000)
        payAll()
        rule.waitUntil(10_000) { payments().size == 2 }
        val made = runBlocking { payments().map { container.database.transactionDao().get(it.id)!! } }
        assertTrue(made.all { it.kinsenasDay == today() && it.fromWalletId == cashId() && it.note == KINSENAS_NOTE && it.amountCentavos == 300_000L })
        assertEquals(setOf(now, later), made.map { it.loanId }.toSet())
        waitFor("Already paid from this pay: ₱6,000.00")
        assertTrue(shows("Nothing left to pay from this pay."))
        rule.waitUntil(5_000) { ahead().isEmpty() }
    }

    @Test
    fun thePaymentFormFilesAPaymentUnderThisPayOrAnother() {
        onUtangWithTwoLoans()
        rule.onNode(hasText("Pag-IBIG") and hasClickAction() and !hasTestTag("kinsenas-card")).performScrollTo().performClick()
        waitFor("Left to pay")
        tapButton("Add a payment")
        waitFor(FROM_WHICH_PAY)
        rule.onNode(hasText(payChipLabel(today(), today())) and isSelectable()).assertIsSelected()
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/flow_kinsenas_payment_form.png")
        // Paid ahead from next week's pay, as the owner sometimes does.
        rule.onNode(hasText(payChipLabel(today().plusDays(7), today())) and isSelectable()).performClick()
        tapButton("Save")
        rule.waitUntil(10_000) { payments().size == 1 }
        assertEquals(today().plusDays(7), runBlocking { container.database.transactionDao().get(payments().single().id)!!.kinsenasDay })
    }
}
