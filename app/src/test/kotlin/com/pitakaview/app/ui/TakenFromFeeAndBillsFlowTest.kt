package com.pitakaview.app.ui

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.pitakaview.app.data.db.entity.BaonEntity
import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.domain.BaonDirection
import com.pitakaview.app.domain.BaonPeriod
import com.pitakaview.app.domain.MonthlyBills
import com.pitakaview.app.domain.TransferFee
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.domain.WalletType
import com.pitakaview.app.ui.sections.MoveText
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.YearMonth

/**
 * The owner's asks of 2026-12-03 through the real app: baon taken from a wallet (or no wallet, only added), a fee on a
 * move between wallets, and SPayLater's bills typed with a different amount each month. A tall screen keeps each form
 * in view.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h1500dp-xhdpi")
class TakenFromFeeAndBillsFlowTest : FlowTestBase() {
    private fun chips(text: String) = rule.onAllNodes(hasText(text) and isSelectable())
    private fun box(label: String) = rule.onNode(hasSetTextAction() and hasContentDescription(label))
    private fun hasBox(label: String) = rule.onAllNodes(hasSetTextAction() and hasContentDescription(label)).fetchSemanticsNodes().isNotEmpty()
    private fun balance(wallet: String) = wallets().first { it.wallet.name == wallet }.balanceCentavos

    private fun addBank(opening: Long) = runBlocking {
        container.database.walletDao().insert(WalletEntity(name = "MariBank", type = WalletType.BANK, openingBalanceCentavos = opening, createdAt = Instant.now()))
    }

    private fun monthTotals() = runBlocking {
        container.database.transactionDao().observeMonthlyTotals(today().withDayOfMonth(1), YearMonth.from(today()).atEndOfMonth()).first()
    }

    @Test
    fun baonTakenFromTheSalaryWalletMovesItWithItsFeeAndIsNotNewMoney() {
        start()
        addBank(2_000_000)
        runBlocking {
            container.database.baonDao().insert(
                BaonEntity(name = "My baon", direction = BaonDirection.RECEIVE, amountCentavos = 50_000, period = BaonPeriod.WEEKLY, startDate = today(), createdAt = Instant.now()),
            )
        }
        tapTab("Baon")
        waitFor("Received ₱0.00, spent ₱0.00")
        tapButton("Received")
        waitFor(MoveText.TAKEN_FROM)
        assertTrue("it starts as new money, as it always was", shows("No wallet: it is new money"))
        assertFalse("nothing moves between two wallets yet: no fee is asked for", hasBox(TransferFee.LABEL))

        chips("MariBank")[0].performClick() // the first MariBank is under "Taken from"
        waitFor("It moves from MariBank into Cash")
        box(TransferFee.LABEL).performTextInput("15")
        tapButton("Save")
        waitFor("Received ₱500.00, spent ₱0.00")
        assertEquals(50_000L, cashBalance())
        assertEquals("the baon and its fee left the salary wallet", 2_000_000L - 50_000 - 1_500, balance("MariBank"))
        val fee = entries().single { it.purpose == TxPurpose.EXPENSE }
        assertEquals(
            listOf(1_500L, TransferFee.CATEGORY, "MariBank", "Transfer fee, MariBank to Cash"),
            listOf(fee.amountCentavos, fee.categoryName, fee.fromWalletName, fee.note),
        )
        assertTrue("the owner's own money: the month does not count it as money in", monthTotals().none { it.purpose == TxPurpose.BAON_RECEIVED })

        // The next time the form starts from the wallet it came from before. Kept in that same wallet, nothing moves.
        tapButton("Received")
        waitFor("It moves from MariBank into Cash")
        chips("Cash")[0].performClick()
        waitFor("It stays in Cash, only set aside as baon")
        assertFalse("money that stays where it is has no fee", hasBox(TransferFee.LABEL))
        tapButton("Save")
        waitFor("Received ₱1,000.00, spent ₱0.00")
        assertEquals("only set aside: no balance moved", 50_000L, cashBalance())
        assertEquals(2_000_000L - 50_000 - 1_500, balance("MariBank"))
    }

    @Test
    fun aTransferCanCarryAFeeThatIsItsOwnSpendingEntry() {
        start()
        fund(200_000) // Cash holds ₱2,000.00 to move from
        addBank(1_000_000)
        waitFor("MariBank")
        tapButton("Add transaction")
        waitFor("Food")
        rule.onNode(hasText("Transfer") and isSelectable()).performClick()
        waitFor(TransferFee.LABEL)
        field(0).performTextInput("1000")
        box(TransferFee.LABEL).performTextInput("15")
        tapButton("Save")
        rule.waitUntil(10_000) { entries().size == 2 }

        val moved = entries().single { it.purpose == TxPurpose.TRANSFER }
        assertEquals(Triple(100_000L, "Cash", "MariBank"), Triple(moved.amountCentavos, moved.fromWalletName, moved.toWalletName))
        val fee = entries().single { it.purpose == TxPurpose.EXPENSE }
        assertEquals(
            listOf(1_500L, TransferFee.CATEGORY, "Cash", "Transfer fee, Cash to MariBank"),
            listOf(fee.amountCentavos, fee.categoryName, fee.fromWalletName, fee.note),
        )
        assertEquals("the amount and the fee left the From wallet", 200_000L - 101_500, cashBalance())
        assertEquals("the amount arrived whole", 1_100_000L, balance("MariBank"))
        assertEquals("only the fee is money out", 1_500L, monthTotals().single { it.purpose == TxPurpose.EXPENSE }.totalCentavos)
    }

    @Test
    fun billsOfADifferentAmountEachMonthAreTypedOnceAndSavedOnePerMonth() {
        start()
        tapTab("Utang")
        waitFor("No loans")
        tapButton("Add a loan")
        waitFor("How it is paid back")
        field(0).performTextInput("SPayLater")
        chips("Different each month")[0].performClick()
        waitFor(MonthlyBills.MONTHS_LABEL)
        assertFalse("there is no one amount to divide by the months", hasBox("How much you borrowed"))
        assertFalse("no money comes into a wallet", shows("Where the money went"))
        box(MonthlyBills.MONTHS_LABEL).performTextInput("3")
        waitFor("Month 3")

        // Nothing typed yet: Save is refused and says what is missing.
        tapButton("Save")
        waitFor("Pick the date")
        assertTrue(shows(MonthlyBills.AMOUNT_PROBLEM))
        assertTrue(loans().isEmpty())

        tapButton("Pick a date")
        tapButton("OK") // the calendar opens on today
        val boxes = MonthlyBills.boxLabels(today(), 3)
        waitFor(boxes[2])
        box(boxes[0]).performTextInput("4100")
        box(boxes[1]).performTextInput("2000")
        box(boxes[2]).performTextInput("900")
        waitFor("3 bills, ₱7,000.00 in all.")
        tapButton("Save")
        rule.waitUntil(10_000) { loans().size == 3 }

        val bills = loans().map { it.loan }.sortedBy { it.dueDate }
        val due = MonthlyBills.dueDates(today(), 3)
        assertEquals("each month its own amount, never the total divided", listOf(410_000L, 200_000L, 90_000L), bills.map { it.totalPayableCentavos })
        assertEquals(due, bills.map { it.dueDate })
        assertEquals(due.map { MonthlyBills.name("SPayLater", it) }, bills.map { it.counterparty })
        assertTrue(bills.all { it.installmentCentavos == null })
        assertNotNull(bills.first().groupId)
        assertEquals("together on one card", 1, bills.map { it.groupId }.distinct().size)
        assertEquals("no wallet changes until a bill is paid", 0L, cashBalance())
        assertTrue(entries().isEmpty())
        waitFor("SPayLater") // back on Utang, the bills under their platform
    }
}
