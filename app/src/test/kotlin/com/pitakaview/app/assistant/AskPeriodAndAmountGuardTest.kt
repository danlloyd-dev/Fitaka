package com.pitakaview.app.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** The two pure rules the assistant leans on: which days a period means, and which amounts an answer may show. */
class AskPeriodAndAmountGuardTest {
    private val today = LocalDate.of(2026, 11, 30) // a Monday

    private fun read(name: String?, from: String? = null, to: String? = null) = AskPeriod.read(name, from, to, today)

    @Test
    fun namedPeriodsAreWorkedOutByFitakaNotTheModel() {
        assertEquals(LocalDate.of(2026, 11, 1) to LocalDate.of(2026, 11, 30), read("this_month")!!.let { it.start to it.end })
        assertEquals(LocalDate.of(2026, 10, 1) to LocalDate.of(2026, 10, 31), read("last_month")!!.let { it.start to it.end })
        // Weeks start on Monday: today is Monday, so this week is today alone, and last week is the 23rd to the 29th.
        assertEquals(today to today, read("this_week")!!.let { it.start to it.end })
        assertEquals(LocalDate.of(2026, 11, 23) to LocalDate.of(2026, 11, 29), read("last_week")!!.let { it.start to it.end })
        assertEquals(LocalDate.of(2026, 11, 24) to today, read("last_7_days")!!.let { it.start to it.end })
        assertEquals(LocalDate.of(2025, 1, 1) to LocalDate.of(2025, 12, 31), read("last_year")!!.let { it.start to it.end })
        // Spelled loosely, as a model may.
        assertEquals(read("this_month"), read("This Month"))
        assertEquals(read("last_month"), read("last-month"))
    }

    @Test
    fun aMonthByNumberAndDatesBothWays() {
        assertEquals(LocalDate.of(2026, 2, 1) to LocalDate.of(2026, 2, 28), read("2026-02")!!.let { it.start to it.end })
        // From and to win over a name, and a reversed pair is put the right way round.
        val p = read("this_month", from = "2026-11-20", to = "2026-11-10")!!
        assertEquals(LocalDate.of(2026, 11, 10) to LocalDate.of(2026, 11, 20), p.start to p.end)
        assertNull(read("someday"))
        assertNull(read("2026-13"))
        assertNull(read(null))
        assertEquals(read("this_month"), AskPeriod.default(today))
    }

    @Test
    fun lastMonthInJanuaryIsDecemberOfTheYearBefore() {
        val p = AskPeriod.read("last_month", null, null, LocalDate.of(2027, 1, 3))!!
        assertEquals(LocalDate.of(2026, 12, 1) to LocalDate.of(2026, 12, 31), p.start to p.end)
        // A whole month compares with the whole month before it.
        val before = p.before()
        assertEquals(LocalDate.of(2026, 11, 1) to LocalDate.of(2026, 11, 30), before.start to before.end)
    }

    @Test
    fun amountsAreFoundOnlyWithAPesoMark() {
        assertEquals(listOf(125_050L), AmountGuard.find("You spent ₱1,250.50 on food."))
        assertEquals(listOf(15_000L, 200_000L), AmountGuard.find("P150 for the jeep and PHP 2,000 for rent"))
        assertEquals(listOf(30_000L), AmountGuard.find("about 300 pesos"))
        assertEquals(listOf(2_050L), AmountGuard.find("GCash shows −₱20.50"))
        // Days, counts and dates are not amounts.
        assertEquals(emptyList<Long>(), AmountGuard.find("3 entries since 2026-11-01, due in 5 days"))
        // A word that merely ends in P is not a peso mark.
        assertEquals(emptyList<Long>(), AmountGuard.find("Top 3 categories"))
    }

    @Test
    fun anAnswerMayShowFitakasAmountsAndTheirSumsAndDifferencesOnly() {
        val allowed = AmountGuard.allowed(listOf(300_000L, 250_000L))
        assertTrue(AmountGuard.unknown("₱3,000.00 this month, ₱500.00 more than last month (₱2,500.00).", allowed).isEmpty())
        assertTrue(AmountGuard.unknown("Together ₱5,500.00.", allowed).isEmpty())
        assertEquals(listOf(310_000L), AmountGuard.unknown("You spent ₱3,100.00.", allowed))
    }
}
