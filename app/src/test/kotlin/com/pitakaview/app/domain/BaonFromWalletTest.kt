package com.pitakaview.app.domain

import com.pitakaview.app.data.db.entity.TransactionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/**
 * Baon received with the wallet it was taken from (the owner, 2026-12-03: "when baon is receive it must have option on
 * what wallet to deduct or no wallet just add. because my baon is comes from my salary"), and the fee for moving it.
 */
class BaonFromWalletTest {
    private val day = LocalDate.of(2026, 12, 3)
    private val now = Instant.parse("2026-12-03T04:00:00Z")
    private val received = MoveTarget(TxPurpose.BAON_RECEIVED, baonId = 7)

    private fun row(form: MoveForm, target: MoveTarget = received) = MoveFormLogic.toTransaction(form, target, null, now)

    @Test
    fun noWalletIsNewMoneyOnlyAddedToTheWalletItIsReceivedIn() {
        val tx = row(MoveForm("500", walletId = 2, date = day))
        assertEquals(null to 2L, tx.fromWalletId to tx.toWalletId)
        assertTrue(LedgerRules.validate(tx, null).isEmpty())
        assertNull(MoveFormLogic.fromTransaction(tx).sourceWalletId)
    }

    @Test
    fun takenFromAWalletItLeavesThatWalletAndLandsInTheOther() {
        val tx = row(MoveForm("500", walletId = 2, date = day, sourceWalletId = 1))
        assertEquals(1L to 2L, tx.fromWalletId to tx.toWalletId)
        assertEquals(7L, tx.baonId)
        assertTrue("the ledger takes it", LedgerRules.validate(tx, null).isEmpty())
        // Opened again, the form shows both picks, and saving it again changes nothing.
        val again = MoveFormLogic.fromTransaction(tx)
        assertEquals(1L to 2L, again.sourceWalletId to again.walletId)
        assertEquals(tx, MoveFormLogic.toTransaction(again, received, tx, now))
    }

    @Test
    fun theSameWalletOnBothSidesOnlySetsItAside() {
        val tx = row(MoveForm("500", walletId = 2, date = day, sourceWalletId = 2))
        assertEquals(2L to 2L, tx.fromWalletId to tx.toWalletId)
        assertTrue(LedgerRules.validate(tx, null).isEmpty())
    }

    @Test
    fun onlyBaonReceivedMayNameTheWalletItWasTakenFrom() {
        val income = TransactionEntity(purpose = TxPurpose.INCOME, amountCentavos = 100, occurredOn = day, fromWalletId = 1, toWalletId = 2, categoryId = 3, createdAt = now)
        assertTrue(LedgerProblem.WALLETS_DONT_MATCH_PURPOSE in LedgerRules.validate(income, null))
        val nowhere = TransactionEntity(purpose = TxPurpose.BAON_RECEIVED, amountCentavos = 100, occurredOn = day, fromWalletId = 1, baonId = 7, createdAt = now)
        assertTrue("baon must still land in a wallet", LedgerProblem.WALLETS_DONT_MATCH_PURPOSE in LedgerRules.validate(nowhere, null))
        // The other section entries ignore the pick: a payment's one wallet is the one it was paid from.
        val payment = row(MoveForm("500", walletId = 2, date = day, sourceWalletId = 1), MoveTarget(TxPurpose.LOAN_PAYMENT, loanId = 4, loanDirection = LoanDirection.I_OWE))
        assertEquals(2L to null, payment.fromWalletId to payment.toWalletId)
        assertNull(MoveFormLogic.fromTransaction(payment).sourceWalletId)
    }

    @Test
    fun aFeeIsOnlyForBaonMovedBetweenTwoWallets() {
        val moved = MoveForm("500", walletId = 2, date = day, sourceWalletId = 1, feeText = "15")
        assertTrue(MoveFormLogic.feeApplies(moved, TxPurpose.BAON_RECEIVED))
        assertEquals(1_500L, MoveFormLogic.feeCentavos(moved, TxPurpose.BAON_RECEIVED))
        assertEquals("an empty box is no fee", 0L, MoveFormLogic.feeCentavos(moved.copy(feeText = ""), TxPurpose.BAON_RECEIVED))

        // Set aside in the same wallet, or new money: no one moved it, so what is in the box counts for nothing.
        for (still in listOf(moved.copy(sourceWalletId = 2), moved.copy(sourceWalletId = null))) {
            assertFalse(MoveFormLogic.feeApplies(still, TxPurpose.BAON_RECEIVED))
            assertEquals(0L, MoveFormLogic.feeCentavos(still.copy(feeText = "1.2.3"), TxPurpose.BAON_RECEIVED))
        }
        assertFalse("no other section entry carries one", MoveFormLogic.feeApplies(moved, TxPurpose.BAON_GIVEN))

        assertTrue(MoveProblem.FEE in MoveFormLogic.problems(moved.copy(feeText = "1.2.3"), TxPurpose.BAON_RECEIVED))
        assertTrue(MoveFormLogic.problems(moved, TxPurpose.BAON_RECEIVED).isEmpty())
    }

    @Test
    fun aTransfersFeeIsReadTheSameWayAndSpendingHasNone() {
        val transfer = EntryForm(kind = EntryKind.TRANSFER, amountText = "1000", fromWalletId = 1, toWalletId = 2, date = day, feeText = "15.50")
        assertEquals(1_550L, EntryFormLogic.feeCentavos(transfer))
        assertTrue(EntryFormLogic.problems(transfer).isEmpty())
        assertEquals(setOf(EntryProblem.FEE), EntryFormLogic.problems(transfer.copy(feeText = "abc")))
        val spending = EntryForm(kind = EntryKind.EXPENSE, amountText = "1000", categoryId = 5, fromWalletId = 1, date = day, feeText = "abc")
        assertEquals(0L, EntryFormLogic.feeCentavos(spending))
        assertTrue(EntryFormLogic.problems(spending).isEmpty())
        assertEquals("Transfer fee, MariBank to GCash", TransferFee.note("MariBank", "GCash"))
    }
}
