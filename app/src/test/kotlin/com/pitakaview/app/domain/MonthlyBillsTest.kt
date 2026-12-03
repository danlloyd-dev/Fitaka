package com.pitakaview.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/**
 * Bills of a different amount each month, typed by hand (the owner, 2026-12-03: on SPayLater "the pay is not fixed
 * per month. its not divided on the total pay. each month has unique pay"). Made-up amounts.
 */
class MonthlyBillsTest {
    private val day = LocalDate.of(2026, 12, 3)
    private val now = Instant.parse("2026-12-03T04:00:00Z")
    private val form = LoanForm(
        who = " SPayLater ", startDate = day, plan = LoanPlan.EACH_MONTH, dueDate = LocalDate.of(2026, 12, 15),
        monthsText = "3", monthAmountTexts = listOf("4100", "2000", "900.50"), note = "phone and shoes",
    )

    @Test
    fun eachMonthIsItsOwnBillWithItsOwnAmountAndDueDay() {
        assertTrue(LoanFormLogic.problems(form).isEmpty())
        val bills = MonthlyBills.bills(form, now)
        assertEquals(
            listOf(
                Triple("SPayLater bill due Dec 15", 410_000L, LocalDate.of(2026, 12, 15)),
                Triple("SPayLater bill due Jan 15", 200_000L, LocalDate.of(2027, 1, 15)),
                Triple("SPayLater bill due Feb 15", 90_050L, LocalDate.of(2027, 2, 15)),
            ),
            bills.map { Triple(it.counterparty, it.totalPayableCentavos, it.dueDate) },
        )
        // Never the total divided by the months: each bill is whole, with one due date and no installment.
        assertTrue(bills.all { it.principalCentavos == it.totalPayableCentavos && it.installmentCentavos == null && it.dueDayOfMonth == null })
        assertTrue(bills.all { it.direction == LoanDirection.I_OWE && it.paidBeforeCentavos == 0L && it.note == "phone and shoes" && it.remind })
        assertEquals("3 bills, ₱7,000.50 in all.", MonthlyBills.describe(form.monthAmountTexts))
    }

    @Test
    fun aBillIsNamedAsOneReadFromAScreenshotIs() {
        assertEquals("SPayLater bill due Dec 5", MonthlyBills.name("SPayLater", LocalDate.of(2026, 12, 5)))
        assertEquals("SPayLater bill", MonthlyBills.name("SPayLater", null))
        assertEquals(MonthlyBills.name("Atome", day), com.pitakaview.app.assistant.ScreenshotPlans.billName("Atome", day))
    }

    @Test
    fun theDueDayIsKeptThroughShorterMonths() {
        assertEquals(
            listOf(LocalDate.of(2027, 1, 31), LocalDate.of(2027, 2, 28), LocalDate.of(2027, 3, 31), LocalDate.of(2027, 4, 30)),
            MonthlyBills.dueDates(LocalDate.of(2027, 1, 31), 4),
        )
        assertEquals(listOf("Month 1", "Month 2"), MonthlyBills.boxLabels(null, 2))
        assertEquals(listOf("Due Jan 31, 2027", "Due Feb 28, 2027"), MonthlyBills.boxLabels(LocalDate.of(2027, 1, 31), 2))
    }

    @Test
    fun whatIsMissingIsSaidAndTheOtherPlansRulesAreNotAsked() {
        // No amount, total or wallet is asked for: there is no one amount.
        assertEquals(emptySet<LoanProblem>(), LoanFormLogic.problems(form.copy(amountText = "", totalText = "")))
        assertEquals(setOf(LoanProblem.WHO), LoanFormLogic.problems(form.copy(who = " ")))
        assertEquals(setOf(LoanProblem.DUE_DATE), LoanFormLogic.problems(form.copy(dueDate = null)))
        for (months in listOf("", "0", "25", "two")) assertEquals(months, setOf(LoanProblem.MONTHS), LoanFormLogic.problems(form.copy(monthsText = months)))
        assertEquals(setOf(LoanProblem.MONTH_AMOUNTS), LoanFormLogic.problems(form.copy(monthAmountTexts = listOf("4100", "", "900"))))
        assertEquals(setOf(LoanProblem.MONTH_AMOUNTS), LoanFormLogic.problems(form.copy(monthAmountTexts = listOf("4100", "0", "900"))))
        assertEquals("fewer boxes than months", setOf(LoanProblem.MONTH_AMOUNTS), LoanFormLogic.problems(form.copy(monthAmountTexts = listOf("4100"))))
        assertEquals(setOf(1, 2), MonthlyBills.missing(listOf("4100", "", "x")))
        assertNull("no total until every month has its amount", MonthlyBills.describe(listOf("4100", "")))
        assertEquals("1 bill, ₱4,100.00 in all.", MonthlyBills.describe(listOf("4100")))
        assertEquals(24, MonthlyBills.months("24"))
    }

    @Test
    fun aLoanIsNeverBuiltFromThisPlan() {
        val refused = runCatching { LoanFormLogic.toEntity(form.copy(amountText = "7000"), null, now) }.exceptionOrNull()
        assertTrue("$refused", refused is IllegalArgumentException)
    }
}
