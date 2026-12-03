package com.pitakaview.app.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/** The words of the pop-up for a wallet that does not hold enough (the owner, 2026-12-03). */
class WalletShortTextTest {
    @Test
    fun anEntryThatNeedsMoreThanTheWalletHoldsSaysBothAmountsAndToChooseAnother() {
        val short = WalletShortException("Cash", hasCentavos = 50_000, needsCentavos = 62_000, shortCentavos = 12_000)
        assertEquals("Not enough in Cash", WalletShortText.title(short))
        assertEquals(listOf("Cash has ₱500.00.", "This needs ₱620.00.", "Choose another wallet."), WalletShortText.lines(short))
    }

    @Test
    fun anEmptyWalletOrOneAlreadyBelowZeroHasNothingLeft() {
        for (has in listOf(0L, -40_000L)) {
            val short = WalletShortException("GCash", hasCentavos = has, needsCentavos = 100, shortCentavos = 100 - has)
            assertEquals(listOf("GCash has nothing left.", "This needs ₱1.00.", "Choose another wallet."), WalletShortText.lines(short))
        }
    }

    @Test
    fun takingAwayMoneyInThatWasUsedSaysWhatToDoFirst() {
        val short = WalletShortException("Cash", hasCentavos = -180_000, needsCentavos = 0, shortCentavos = 180_000)
        assertEquals("Cash would go below zero", WalletShortText.title(short))
        assertEquals(
            listOf("Money that came into it has already been used: it would be left ₱1,800.00 short.", "Change or delete what was paid from it first."),
            WalletShortText.lines(short),
        )
    }
}
