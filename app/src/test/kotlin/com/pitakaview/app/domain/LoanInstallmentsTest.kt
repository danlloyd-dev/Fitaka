package com.pitakaview.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The sums behind the loan form's months box, to the centavo. */
class LoanInstallmentsTest {
    @Test
    fun eachPaymentIsRoundedToTheNearestCentavoAndTheLastTakesTheRest() {
        assertEquals("to the nearest centavo, as lenders do", 333_333L, LoanInstallments.eachPayment(1_000_000, 3, LoanPlan.MONTHLY))
        assertEquals(333_332L, LoanInstallments.lastPayment(1_000_000, 333_334))
        assertEquals(100_000L, LoanInstallments.eachPayment(1_200_000, 12, LoanPlan.MONTHLY))
        // Twice a month: six months are twelve payments.
        assertEquals(100_000L, LoanInstallments.eachPayment(1_200_000, 6, LoanPlan.TWICE_A_MONTH))
        // A centavo short of even: every payment covers its share, the last one takes the rest.
        assertEquals(1L, LoanInstallments.eachPayment(2, 3, LoanPlan.MONTHLY))
    }

    @Test
    fun theTotalAndTheMonthsBack() {
        assertEquals(1_200_000L, LoanInstallments.total(400_000, 3, LoanPlan.MONTHLY))
        assertEquals(1_200_000L, LoanInstallments.total(100_000, 6, LoanPlan.TWICE_A_MONTH))
        assertEquals(3, LoanInstallments.months(1_000_000, 333_334, LoanPlan.MONTHLY))
        assertEquals(12, LoanInstallments.months(1_200_000, 100_000, LoanPlan.MONTHLY))
        assertEquals("13 payments twice a month take 7 months", 7, LoanInstallments.months(1_300_000, 100_000, LoanPlan.TWICE_A_MONTH))
    }

    @Test
    fun onlyAWholeNumberOfMonthsIsRead() {
        assertEquals(12, LoanInstallments.readMonths(" 12 "))
        assertNull(LoanInstallments.readMonths("0"))
        assertNull(LoanInstallments.readMonths(""))
        assertNull(LoanInstallments.readMonths("1.5"))
        assertNull(LoanInstallments.readMonths("601"))
    }

    @Test
    fun whatTheBoxSaysUnderItself() {
        assertEquals("3 payments of ₱3,333.34, the last one ₱3,333.32.", LoanInstallments.describe(1_000_000, 333_334, LoanPlan.MONTHLY))
        assertEquals("12 payments of ₱1,000.00.", LoanInstallments.describe(1_200_000, 100_000, LoanPlan.MONTHLY))
        assertEquals("1 payment of ₱500.00.", LoanInstallments.describe(50_000, 100_000, LoanPlan.MONTHLY))
        assertNull(LoanInstallments.describe(null, 100_000, LoanPlan.MONTHLY))
    }
}
