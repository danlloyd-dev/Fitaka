package com.pitakaview.app.domain

import com.pitakaview.app.data.db.entity.LoanEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/**
 * Lenders round each payment to the centavo and the last one takes the difference (the owner's loan apps,
 * 2026-11-30: one lists ₱x.33 eleven times and ₱x.37 last, another ₱x.18 five times and ₱x.16 last). Made-up
 * amounts laid out the same way.
 */
class LoanLastPaymentTest {
    private fun monthly(total: Long, each: Long, months: Int) = LoanEntity(
        direction = LoanDirection.I_OWE, counterparty = "Lender", principalCentavos = total, totalPayableCentavos = total,
        startDate = LocalDate.of(2026, 12, 25), dueDate = LocalDate.of(2027, 1, 25), installmentCentavos = each,
        dueDayOfMonth = 25, createdAt = Instant.EPOCH,
    )

    @Test
    fun aBiggerLastPaymentIsAskedForWholeAndNothingIsLeftOver() {
        // ₱2,256.66 eleven times and ₱2,256.74 last: ₱27,080.00.
        val loan = monthly(2_708_000, 225_666, 12)
        val elevenPaid = 11 * 225_666L
        val due = LoanMath.nextDue(loan, elevenPaid)!!
        assertEquals(LocalDate.of(2027, 12, 25), due.date)
        assertEquals("the last payment is all that is left", 225_674L, due.amountCentavos)
        assertNull("and after it nothing is due", LoanMath.nextDue(loan, elevenPaid + 225_674))
    }

    @Test
    fun aSmallerLastPaymentIsAskedForAsItIs() {
        // ₱309.09 five times and ₱309.08 last: ₱1,854.53.
        val loan = monthly(185_453, 30_909, 6)
        val due = LoanMath.nextDue(loan, 5 * 30_909L)!!
        assertEquals(LocalDate.of(2027, 6, 25), due.date)
        assertEquals(30_908L, due.amountCentavos)
    }

    @Test
    fun theOtherPaymentsAndPartPaymentsAreAsBefore() {
        val loan = monthly(2_708_000, 225_666, 12)
        assertEquals(225_666L, LoanMath.nextDue(loan, 0)!!.amountCentavos)
        assertEquals(LocalDate.of(2027, 1, 25), LoanMath.nextDue(loan, 0)!!.date)
        // Half of the fourth payment paid: the rest of it, on the fourth date.
        val partly = LoanMath.nextDue(loan, 3 * 225_666L + 100_000)!!
        assertEquals(125_666L, partly.amountCentavos)
        assertEquals(LocalDate.of(2027, 4, 25), partly.date)
    }

    @Test
    fun theMonthsBoxRoundsToTheNearestCentavoAsLendersDo() {
        assertEquals(225_667L, LoanInstallments.eachPayment(2_708_000, 12, LoanPlan.MONTHLY))
        assertEquals(30_909L, LoanInstallments.eachPayment(185_453, 6, LoanPlan.MONTHLY))
        assertEquals(30_908L, LoanInstallments.lastPayment(185_453, 30_909))
        assertEquals(225_674L, LoanInstallments.lastPayment(2_708_000, 225_666))
        assertEquals(12, LoanInstallments.months(2_708_000, 225_666, LoanPlan.MONTHLY))
    }
}
