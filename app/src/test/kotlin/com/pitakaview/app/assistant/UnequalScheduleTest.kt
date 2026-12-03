package com.pitakaview.app.assistant

import com.pitakaview.app.domain.LoanPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * A pay-later schedule the model calls a loan, whose months are each a different amount (the owner, 2026-12-03: on
 * SPayLater "the pay is not fixed per month. its not divided on the total pay. each month has unique pay"). It was
 * read as one loan of three payments of the commonest amount, which the total did not add up to. Made-up amounts in
 * that shape; the model only copies.
 */
class UnequalScheduleTest {
    private val today = LocalDate.of(2026, 12, 1)

    private val unequal = """{"kind":"loan","lender":"SPayLater","total_to_pay":7000,"installments":3,
        "schedule":[{"date":"15 Dec 2026","amount":4100},{"date":"15 Jan 2027","amount":2000},{"date":"15 Feb 2027","amount":900}]}"""

    private fun plan(json: String) = ScreenshotPlans.plan(json, today, emptyList(), emptyList(), emptyList(), emptyList(), receiptFile = "/tmp/shot.jpg")

    @Test
    fun eachMonthIsOfferedAsItsOwnBillAtItsOwnAmount() {
        val result = plan(unequal)
        val bills = result.offers.map { (it as Offer.Loan).draft }
        assertEquals(
            listOf("SPayLater bill due Dec 15" to 410_000L, "SPayLater bill due Jan 15" to 200_000L, "SPayLater bill due Feb 15" to 90_000L),
            bills.map { it.who to it.totalCentavos },
        )
        assertTrue("no equal payment is made up", bills.all { it.plan == LoanPlan.ONE_DATE && it.installmentCentavos == null && it.platform == "SPayLater" && it.noWallet })
        assertEquals(LocalDate.of(2027, 1, 15), LocalDate.ofEpochDay(bills[1].firstDueEpochDay!!))
        assertTrue(result.notes.contains(ScreenshotPlans.EACH_ITS_OWN_BILL))
        assertTrue("each month is listed as read", result.read.contains(ReadValue("Due Jan 15, 2027", "₱2,000.00")))
        // Nothing is asked for again: every bill has its amount and day.
        assertEquals(emptyList<String>(), ScreenshotPlans.missing(unequal, today))
    }

    @Test
    fun aMonthAlreadyPaidIsNotOffered() {
        val paidFirst = unequal.replace("""{"date":"15 Dec 2026","amount":4100}""", """{"date":"15 Dec 2026","amount":4100,"paid":true}""")
        assertEquals(listOf("SPayLater bill due Jan 15", "SPayLater bill due Feb 15"), plan(paidFirst).offers.map { (it as Offer.Loan).draft.who })
    }

    @Test
    fun anOrdinaryLoanWithAnOddLastPaymentStaysOneLoan() {
        val equal = """{"kind":"loan","lender":"GLoan","borrowed":9000,"installments":3,
            "schedule":[{"date":"15 Dec 2026","amount":3333.34},{"date":"15 Jan 2027","amount":3333.34},{"date":"15 Feb 2027","amount":3333.32}]}"""
        val d = (plan(equal).offers.single() as Offer.Loan).draft
        assertEquals(LoanPlan.MONTHLY, d.plan)
        assertEquals(333_334L, d.installmentCentavos)
        assertEquals(1_000_000L, d.totalCentavos)
        // A last payment much smaller than the rest is still the one odd payment of an ordinary loan.
        val shortLast = equal.replace("3333.32", "500")
        assertEquals(LoanPlan.MONTHLY, (plan(shortLast).offers.single() as Offer.Loan).draft.plan)
    }

    @Test
    fun whatCountsAsADifferentAmountEachMonth() {
        fun rows(vararg pesos: Long) = pesos.mapIndexed { i, p -> ScreenshotPlans.Row(today.plusMonths(i.toLong()), p * 100, null) }
        assertTrue(ScreenshotPlans.differsEachMonth(rows(4100, 2000, 900)))
        assertTrue("two payments that differ", ScreenshotPlans.differsEachMonth(rows(4100, 2000)))
        assertTrue("pairs of months", ScreenshotPlans.differsEachMonth(rows(4100, 4100, 2000, 2000)))
        assertFalse("one odd payment", ScreenshotPlans.differsEachMonth(rows(3000, 3000, 3000, 1200)))
        assertFalse(ScreenshotPlans.differsEachMonth(rows(3000, 3000)))
        assertFalse(ScreenshotPlans.differsEachMonth(rows(3000)))
        // A peso of rounding is the same payment.
        assertFalse(ScreenshotPlans.differsEachMonth(listOf(ScreenshotPlans.Row(today, 333_334, null), ScreenshotPlans.Row(today.plusMonths(1), 333_332, null))))
    }
}
