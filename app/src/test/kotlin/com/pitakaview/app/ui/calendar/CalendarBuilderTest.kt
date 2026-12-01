package com.pitakaview.app.ui.calendar

import com.pitakaview.app.data.db.dao.BaonActivityRow
import com.pitakaview.app.data.db.dao.LoanWithPaid
import com.pitakaview.app.data.db.dao.PayReceipt
import com.pitakaview.app.data.db.dao.RecentTransaction
import com.pitakaview.app.data.db.entity.BaonEntity
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.data.db.entity.PayScheduleEntity
import com.pitakaview.app.domain.BaonDirection
import com.pitakaview.app.domain.BaonPeriod
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.PayFrequency
import com.pitakaview.app.domain.PayRule
import com.pitakaview.app.domain.TxPurpose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

/** The Calendar tab's sums of days, on fixed dates. 2026-12-01 is a Tuesday. */
class CalendarBuilderTest {
    private val today = LocalDate.of(2026, 12, 1)
    private val december = YearMonth.of(2026, 12)
    private val november = YearMonth.of(2026, 11)
    private val longAgo = Instant.parse("2026-01-01T00:00:00Z")
    private val zone = ZoneOffset.UTC

    private fun row(id: Long, purpose: TxPurpose, on: LocalDate, centavos: Long = 10_000) =
        RecentTransaction(id, purpose, centavos, on, note = null, categoryName = null, fromWalletName = "Cash", toWalletName = null)

    private fun kinsenasKatapusan(name: String = "Sahod", centavos: Long = 2_000_000, id: Long = 1) = PayScheduleEntity(
        id = id, name = name, expectedAmountCentavos = centavos, walletId = 1, categoryId = 1,
        frequency = PayFrequency.SEMI_MONTHLY, firstDay = 15, secondDay = PayRule.LAST_DAY, createdAt = longAgo,
    )

    private fun loan(
        direction: LoanDirection = LoanDirection.I_OWE,
        who: String = "GLoan",
        total: Long = 3_000_000,
        installment: Long? = 1_000_000,
        firstDue: LocalDate? = LocalDate.of(2026, 12, 10),
        id: Long = 7,
    ) = LoanEntity(
        id = id, direction = direction, counterparty = who, principalCentavos = total, totalPayableCentavos = total,
        startDate = LocalDate.of(2026, 11, 10), dueDate = firstDue, installmentCentavos = installment,
        dueDayOfMonth = firstDue?.dayOfMonth, createdAt = longAgo,
    )

    private fun baon(direction: BaonDirection, period: BaonPeriod, start: LocalDate, centavos: Long = 50_000, id: Long = 3) =
        BaonEntity(id = id, name = "Baon ni Ana", direction = direction, amountCentavos = centavos, period = period, startDate = start, createdAt = longAgo)

    @Test
    fun aMonthIsWholeWeeksStartingOnTheGivenDay() {
        val sundayFirst = CalendarBuilder.weeks(december, DayOfWeek.SUNDAY)
        assertEquals(5, sundayFirst.size)
        assertTrue(sundayFirst.all { it.size == 7 })
        // Sunday and Monday are blank; the 1st is a Tuesday.
        assertEquals(listOf(null, null, LocalDate.of(2026, 12, 1)), sundayFirst[0].take(3))
        assertEquals(LocalDate.of(2026, 12, 31), sundayFirst[4][4])
        assertEquals(listOf(null, null), sundayFirst[4].drop(5))
        val mondayFirst = CalendarBuilder.weeks(december, DayOfWeek.MONDAY)
        assertEquals(listOf(null, LocalDate.of(2026, 12, 1)), mondayFirst[0].take(2))
        assertEquals(31, mondayFirst.flatten().filterNotNull().size)
    }

    @Test
    fun loggedRowsLandOnTheirDaysAndRowsOfOtherMonthsAreLeftOut() {
        val rows = listOf(
            row(3, TxPurpose.EXPENSE, LocalDate.of(2026, 12, 5)),
            row(2, TxPurpose.INCOME, LocalDate.of(2026, 12, 5)),
            row(1, TxPurpose.EXPENSE, LocalDate.of(2026, 11, 30)),
        )
        val month = CalendarBuilder.build(december, today, rows, emptyList())
        assertTrue(month.loaded && month.isThisMonth)
        assertEquals(setOf(LocalDate.of(2026, 12, 5)), month.days.keys)
        assertEquals(listOf(3L, 2L), month.day(LocalDate.of(2026, 12, 5)).logged.map { it.id })
        assertEquals(listOf(CalendarKind.KITA, CalendarKind.GASTOS), month.day(LocalDate.of(2026, 12, 5)).loggedKinds)
        assertTrue(month.day(LocalDate.of(2026, 12, 6)).isEmpty)
    }

    @Test
    fun theFilterKeepsOnlyThePickedKindsAndNoneMeansAll() {
        val payday = ComingUp(LocalDate.of(2026, 12, 15), CalendarKind.KITA, "Sahod", "Payday", 2_000_000, CalendarLink.Payday(1))
        val rows = listOf(
            row(1, TxPurpose.EXPENSE, LocalDate.of(2026, 12, 5)),
            row(2, TxPurpose.OWN_MOVE_OUT, LocalDate.of(2026, 12, 6)),
            row(3, TxPurpose.LOAN_PAYMENT, LocalDate.of(2026, 12, 6)),
        )
        val month = CalendarBuilder.build(december, today, rows, listOf(payday))
        assertEquals(month, CalendarBuilder.filter(month, emptySet()))

        val kita = CalendarBuilder.filter(month, setOf(CalendarKind.KITA))
        assertEquals("only the payday's day is left", setOf(LocalDate.of(2026, 12, 15)), kita.days.keys)

        val moves = CalendarBuilder.filter(month, setOf(CalendarKind.TRANSFER, CalendarKind.UTANG))
        assertEquals(setOf(LocalDate.of(2026, 12, 6)), moves.days.keys)
        assertEquals(listOf(2L, 3L), moves.day(LocalDate.of(2026, 12, 6)).logged.map { it.id })
    }

    @Test
    fun paydaysToComeAreShownAndOneReceivedIsNot() {
        val plans = CalendarPlans(schedules = listOf(kinsenasKatapusan()))
        val december = CalendarBuilder.paydays(december, today, zone, plans)
        assertEquals(listOf(LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 31)), december.map { it.date })
        assertTrue(december.all { it.signedCentavos == 2_000_000L && it.detail == "Payday" && !it.late && it.link == CalendarLink.Payday(1) })

        // November 30 was a payday. Not received: it stays on its day, late. Received: it is no longer expected.
        val waited = CalendarBuilder.paydays(november, today, zone, plans).single()
        assertEquals(LocalDate.of(2026, 11, 30), waited.date)
        assertTrue(waited.late)
        assertEquals("Payday, not marked received yet", waited.detail)
        val received = plans.copy(payReceipts = listOf(PayReceipt(1, LocalDate.of(2026, 11, 30))))
        assertEquals(emptyList<ComingUp>(), CalendarBuilder.paydays(november, today, zone, received))
        // A payday from before the schedule was set up is never asked about.
        val newSchedule = plans.copy(schedules = listOf(kinsenasKatapusan().copy(createdAt = Instant.parse("2026-12-01T00:00:00Z"))))
        assertEquals(emptyList<ComingUp>(), CalendarBuilder.paydays(november, today, zone, newSchedule))
    }

    @Test
    fun weeklyPayAYearAheadIsStillCountedToTheEndOfThatMonth() {
        val weekly = kinsenasKatapusan().copy(frequency = PayFrequency.WEEKLY, dayOfWeek = DayOfWeek.FRIDAY)
        val nextDecember = CalendarBuilder.paydays(YearMonth.of(2027, 12), today, zone, CalendarPlans(schedules = listOf(weekly)))
        assertEquals((3..31 step 7).map { LocalDate.of(2027, 12, it) }, nextDecember.map { it.date })
    }

    @Test
    fun everyLoanPaymentStillToComeIsOnItsDayWithTheAmountUtangWillAskFor() {
        val fresh = listOf(LoanWithPaid(loan(), paidCentavos = 0))
        assertEquals(
            listOf(LocalDate.of(2026, 12, 10) to -1_000_000L),
            CalendarBuilder.loanPayments(december, today, fresh).map { it.date to it.signedCentavos },
        )
        assertEquals(LocalDate.of(2027, 2, 10), CalendarBuilder.loanPayments(YearMonth.of(2027, 2), today, fresh).single().date)
        assertEquals("paid in three", emptyList<ComingUp>(), CalendarBuilder.loanPayments(YearMonth.of(2027, 3), today, fresh))

        // One and a half payments made: January asks for the other half, February for the last whole one.
        val halfway = listOf(LoanWithPaid(loan(), paidCentavos = 1_500_000))
        assertEquals(emptyList<ComingUp>(), CalendarBuilder.loanPayments(december, today, halfway))
        assertEquals(-500_000L, CalendarBuilder.loanPayments(YearMonth.of(2027, 1), today, halfway).single().signedCentavos)
        assertEquals(-1_000_000L, CalendarBuilder.loanPayments(YearMonth.of(2027, 2), today, halfway).single().signedCentavos)
    }

    @Test
    fun loansBothWaysOverdueOnesAndLoansWithoutPlans() {
        val owedToMe = LoanWithPaid(loan(LoanDirection.OWED_TO_ME, who = "Ben", installment = null, total = 500_000, firstDue = LocalDate.of(2026, 12, 20), id = 8), 100_000)
        val item = CalendarBuilder.loanPayments(december, today, listOf(owedToMe)).single()
        assertEquals(LocalDate.of(2026, 12, 20), item.date)
        assertEquals("what is left, coming in", 400_000L, item.signedCentavos)
        assertEquals("Pays you", item.detail)
        assertEquals(CalendarLink.Loan(8), item.link)

        val overdue = LoanWithPaid(loan(installment = null, total = 200_000, firstDue = LocalDate.of(2026, 11, 20)), 0)
        val late = CalendarBuilder.loanPayments(november, today, listOf(overdue)).single()
        assertTrue(late.late)
        assertEquals("Payment overdue", late.detail)
        assertEquals("not repeated in the next month", emptyList<ComingUp>(), CalendarBuilder.loanPayments(december, today, listOf(overdue)))

        val noDate = LoanWithPaid(loan(installment = null, firstDue = null), 0)
        val paidOff = LoanWithPaid(loan(), 3_000_000)
        assertEquals(emptyList<ComingUp>(), CalendarBuilder.loanPayments(december, today, listOf(noDate, paidOff)))
    }

    @Test
    fun baonDaysFollowTheirPeriodAndOneAlreadyInIsLeftOut() {
        // Weekly from Monday, Nov 2: the period running today began Monday, Nov 30; then Dec 7, 14, 21, 28.
        val weekly = baon(BaonDirection.RECEIVE, BaonPeriod.WEEKLY, LocalDate.of(2026, 11, 2))
        val plans = CalendarPlans(baons = listOf(weekly))
        assertEquals(listOf(7, 14, 21, 28), CalendarBuilder.baonDays(december, today, plans).map { it.date.dayOfMonth })
        val nov30 = CalendarBuilder.baonDays(november, today, plans).single()
        assertEquals(LocalDate.of(2026, 11, 30), nov30.date)
        assertTrue(nov30.late)
        assertEquals("Baon not logged yet", nov30.detail)
        assertEquals(50_000L, nov30.signedCentavos)

        val got = plans.copy(baonActivity = listOf(BaonActivityRow(3, TxPurpose.BAON_RECEIVED, LocalDate.of(2026, 11, 30), 50_000)))
        assertEquals("received in full: no longer waited for", emptyList<ComingUp>(), CalendarBuilder.baonDays(november, today, got))

        val giveMonthly = baon(BaonDirection.GIVE, BaonPeriod.MONTHLY, LocalDate.of(2026, 1, 31))
        val given = CalendarBuilder.baonDays(YearMonth.of(2027, 2), today, CalendarPlans(baons = listOf(giveMonthly))).single()
        assertEquals("the 31st falls on February's last day", LocalDate.of(2027, 2, 28), given.date)
        assertEquals(-50_000L, given.signedCentavos)
        assertEquals("Baon to give", given.detail)
    }

    @Test
    fun aDailyBaonMonthsAheadFillsEveryDayOfThatMonth() {
        val daily = baon(BaonDirection.RECEIVE, BaonPeriod.DAILY, LocalDate.of(2026, 6, 1))
        val march = CalendarBuilder.baonDays(YearMonth.of(2027, 3), today, CalendarPlans(baons = listOf(daily)))
        assertEquals((1..31).map { LocalDate.of(2027, 3, it) }, march.map { it.date })
        val notYetStarted = baon(BaonDirection.RECEIVE, BaonPeriod.DAILY, LocalDate.of(2027, 1, 10))
        assertEquals(
            "nothing before the baon starts",
            (10..31).map { LocalDate.of(2027, 1, it) },
            CalendarBuilder.baonDays(YearMonth.of(2027, 1), today, CalendarPlans(baons = listOf(notYetStarted))).map { it.date },
        )
    }

    @Test
    fun comingUpItemsOfADaySortByKind() {
        val plans = CalendarPlans(
            schedules = listOf(kinsenasKatapusan()),
            openLoans = listOf(LoanWithPaid(loan(firstDue = LocalDate.of(2026, 12, 15)), 0)),
        )
        val month = CalendarBuilder.build(december, today, emptyList(), CalendarBuilder.comingUp(december, today, zone, plans))
        val fifteenth = month.day(LocalDate.of(2026, 12, 15))
        assertEquals(listOf(CalendarKind.KITA, CalendarKind.UTANG), fifteenth.comingKinds)
        assertEquals(listOf("Sahod", "GLoan"), fifteenth.comingUp.map { it.title })
    }

    @Test
    fun whatAScreenReaderHearsForADay() {
        val day = CalendarDay(
            today,
            listOf(row(1, TxPurpose.EXPENSE, today)),
            listOf(ComingUp(today, CalendarKind.KITA, "Sahod", "Payday", 1, CalendarLink.Payday(1))),
        )
        assertEquals("Tuesday, December 1, today, 1 entry, 1 coming up", dayDescription(today, day, today))
        assertEquals("Wednesday, December 2, nothing", dayDescription(today.plusDays(1), CalendarDay(today.plusDays(1), emptyList(), emptyList()), today))
        assertEquals("Today · Tuesday, Dec 1", dayTitle(today, today))
        assertEquals("Friday, Jan 1, 2027", dayTitle(LocalDate.of(2027, 1, 1), today))
    }
}
