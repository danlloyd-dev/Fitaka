package com.pitakaview.app.ui

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.domain.TransferFee
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.domain.WalletShortText
import com.pitakaview.app.domain.WalletType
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
 * No wallet goes below zero by hand (the owner, 2026-12-03: "dont allow negative on wallet i might misclick it or
 * mistake. if the wallet is less than the transaction add an info modal to choose another wallet since it has less
 * balance"), through the real app: the entry is not saved, a pop-up says what the wallet has and what the entry
 * needs, and the form stays as typed to pick another wallet.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h1500dp-xhdpi")
class WalletShortFlowTest : FlowTestBase() {
    private fun chip(text: String) = rule.onNode(hasText(text) and isSelectable())
    private fun box(label: String) = rule.onNode(hasSetTextAction() and hasContentDescription(label))
    private fun balance(wallet: String) = wallets().first { it.wallet.name == wallet }.balanceCentavos

    private fun addBank(opening: Long) = runBlocking {
        container.database.walletDao().insert(WalletEntity(name = "MariBank", type = WalletType.BANK, openingBalanceCentavos = opening, createdAt = Instant.now()))
    }

    private fun closePopUp(title: String) {
        tapButton(WalletShortText.OK)
        rule.waitUntil(5_000) { !shows(title) }
    }

    @Test
    fun spendingMoreThanAWalletHoldsIsNotSavedAndAnotherWalletIsPickedOnTheForm() {
        start()
        addBank(100_000) // MariBank holds ₱1,000.00; Cash holds nothing
        waitFor("MariBank")
        tapButton("Add transaction")
        waitFor("Food")
        field(0).performTextInput("250")
        chip("Food").performClick()
        tapButton("Save") // Cash is the wallet offered first: a tap too many

        waitFor("Not enough in Cash")
        assertTrue(shows("Cash has nothing left."))
        assertTrue(shows("This needs ₱250.00."))
        assertTrue(shows(WalletShortText.CHOOSE_ANOTHER))
        assertTrue("nothing was saved", entries().isEmpty())
        assertEquals(0L, cashBalance())

        // OK closes it; the form is as it was typed, and the wallet that holds it is picked there.
        closePopUp("Not enough in Cash")
        chip("MariBank").performClick()
        tapButton("Save")
        rule.waitUntil(10_000) { entries().size == 1 }
        assertEquals(TxPurpose.EXPENSE to "MariBank", entries().single().let { it.purpose to it.fromWalletName })
        assertEquals(75_000L, balance("MariBank"))
        assertEquals(0L, cashBalance())
    }

    @Test
    fun aTransferMustFitWithItsFeeAndSpendingThatWasEnteredCannotBeRaisedPastTheWallet() {
        start()
        fund(100_000) // Cash holds ₱1,000.00
        addBank(0)
        waitFor("MariBank")
        tapButton("Add transaction")
        waitFor("Food")
        rule.onNode(hasText("Transfer") and isSelectable()).performClick()
        waitFor(TransferFee.LABEL)
        field(0).performTextInput("1000")
        box(TransferFee.LABEL).performTextInput("15")
        tapButton("Save")

        // The amount alone fits; with the fee it does not, and neither the transfer nor the fee is saved.
        waitFor("Not enough in Cash")
        assertTrue(shows("Cash has ₱1,000.00."))
        assertTrue(shows("This needs ₱1,015.00."))
        assertTrue(entries().isEmpty())
        closePopUp("Not enough in Cash")
        field(0).performTextReplacement("985")
        tapButton("Save")
        rule.waitUntil(10_000) { entries().size == 2 }
        assertEquals("the amount and its fee took all of it, no more", 0L, cashBalance())
        assertEquals(98_500L, balance("MariBank"))

        // The fee opened again from Home and raised past what Cash holds: refused, and it stays what it was.
        waitFor("Your whole wallet")
        rule.onNode(hasText(TransferFee.CATEGORY)).performClick()
        waitFor("Edit entry")
        field(0).performTextReplacement("20")
        tapButton("Save")
        waitFor("Not enough in Cash")
        assertTrue("with the ₱15.00 it already took given back", shows("Cash has ₱15.00."))
        assertTrue(shows("This needs ₱20.00."))
        closePopUp("Not enough in Cash")
        assertEquals(1_500L, entries().single { it.purpose == TxPurpose.EXPENSE }.amountCentavos)
        assertEquals(0L, cashBalance())
    }
}
