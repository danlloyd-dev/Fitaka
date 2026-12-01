package com.pitakaview.app.ui.calendar

import com.pitakaview.app.data.db.dao.BaonActivityRow
import com.pitakaview.app.data.db.dao.LoanWithPaid
import com.pitakaview.app.data.db.dao.PayReceipt
import com.pitakaview.app.data.db.dao.RecentTransaction
import com.pitakaview.app.data.db.entity.BaonEntity
import com.pitakaview.app.data.db.entity.PayScheduleEntity
import com.pitakaview.app.domain.BaonDirection
import com.pitakaview.app.domain.BaonMath
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.LoanMath
import com.pitakaview.app.domain.PaydayTracker
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.ui.theme.Section
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * What the Calendar tab's filter picks from (owner, 2026-12-01: "Type only"): the five sections, plus moves
 * between wallets, which belong to none of them. In the order the bottom bar has the sections.
 */
enum class CalendarKind(val label: String, val section: Section?) {
    KITA("Kita", Section.KITA),
    BAON("Baon", Section.BAON),
    IPON("Ipon", Section.IPON),
    GASTOS("Gastos", Section.GASTOS),
    UTANG("Utang", Section.UTANG),
    TRANSFER("Transfer", null),
}

/** Which filter a logged row answers to. A half of a move between the owner's own wallets is a move. */
val TxPurpose.calendarKind: CalendarKind
    get() = when (this) {
        TxPurpose.INCOME -> CalendarKind.KITA
        TxPurpose.EXPENSE -> CalendarKind.GASTOS
        TxPurpose.TRANSFER, TxPurpose.OWN_MOVE_OUT, TxPurpose.OWN_MOVE_IN -> CalendarKind.TRANSFER
        TxPurpose.BAON_RECEIVED, TxPurpose.BAON_GIVEN -> CalendarKind.BAON
        TxPurpose.SAVINGS_DEPOSIT, TxPurpose.SAVINGS_WITHDRAWAL -> CalendarKind.IPON
        TxPurpose.LOAN_START, TxPurpose.LOAN_PAYMENT -> CalendarKind.UTANG
    }

/** Where a coming-up item leads when tapped. */
sealed interface CalendarLink {
    data class Payday(val scheduleId: Long) : CalendarLink
    data class Loan(val loanId: Long) : CalendarLink
    data class Baon(val baonId: Long) : CalendarLink
}

/**
 * Something expected on [date] that is not logged yet: a payday, a loan payment either way, or a baon day.
 * [signedCentavos] is positive for money coming in and negative for money going out. [late] is true when its
 * day has passed and it is still waited for (the payday not marked received, the payment not made).
 */
data class ComingUp(
    val date: LocalDate,
    val kind: CalendarKind,
    val title: String,
    val detail: String,
    val signedCentavos: Long,
    val link: CalendarLink,
    val late: Boolean = false,
)

/** One day of the month: what was logged on it (newest first) and what is expected on it. */
data class CalendarDay(val date: LocalDate, val logged: List<RecentTransaction>, val comingUp: List<ComingUp>) {
    val isEmpty: Boolean get() = logged.isEmpty() && comingUp.isEmpty()

    /** The kinds logged that day and the kinds expected, each once, in [CalendarKind] order: the day's dots and rings. */
    val loggedKinds: List<CalendarKind> get() = logged.map { it.purpose.calendarKind }.distinct().sorted()
    val comingKinds: List<CalendarKind> get() = comingUp.map { it.kind }.distinct().sorted()
}

/** One month of the calendar. Only days with something on them are in [days]. */
data class CalendarMonth(
    val month: YearMonth,
    val isThisMonth: Boolean,
    val days: Map<LocalDate, CalendarDay> = emptyMap(),
    /** False until the database has answered, so an empty month is not announced too early. */
    val loaded: Boolean = false,
) {
    fun day(date: LocalDate): CalendarDay = days[date] ?: CalendarDay(date, emptyList(), emptyList())
}

/** The rows the coming-up items are worked out from: what the Kita, Utang and Baon tabs read too. */
data class CalendarPlans(
    val schedules: List<PayScheduleEntity> = emptyList(),
    val payReceipts: List<PayReceipt> = emptyList(),
    val openLoans: List<LoanWithPaid> = emptyList(),
    val baons: List<BaonEntity> = emptyList(),
    val baonActivity: List<BaonActivityRow> = emptyList(),
)

object CalendarBuilder {
    /** A baon's current period starts at most a month back: rows from this far back cover it (BaonMath). */
    const val BAON_LOOK_BACK_DAYS = 32L

    /** No loan or baon is followed further than this many dates, whatever it says (a guard, never reached by a real one). */
    private const val MOST_DATES = 1_000

    /** The month with [entries] (that month's rows, newest first) and everything expected in it. */
    fun build(month: YearMonth, today: LocalDate, entries: List<RecentTransaction>, comingUp: List<ComingUp>): CalendarMonth {
        val logged = entries.filter { YearMonth.from(it.occurredOn) == month }.groupBy { it.occurredOn }
        val expected = comingUp.filter { YearMonth.from(it.date) == month }
            .sortedWith(compareBy<ComingUp> { it.kind }.thenBy { it.title })
            .groupBy { it.date }
        val days = (logged.keys + expected.keys).associateWith { CalendarDay(it, logged[it].orEmpty(), expected[it].orEmpty()) }
        return CalendarMonth(month, month == YearMonth.from(today), days, loaded = true)
    }

    /** Keeps only the [kinds] picked; none picked means all of them. */
    fun filter(month: CalendarMonth, kinds: Set<CalendarKind>): CalendarMonth {
        if (kinds.isEmpty()) return month
        val days = month.days.values
            .map { day -> CalendarDay(day.date, day.logged.filter { it.purpose.calendarKind in kinds }, day.comingUp.filter { it.kind in kinds }) }
            .filterNot { it.isEmpty }
            .associateBy { it.date }
        return month.copy(days = days)
    }

    /**
     * Everything expected in [month]: the paydays not received yet, every payment still to come on an open loan
     * (owed by the owner or to the owner), and baon days. Each starts from the one being waited for now, so a
     * payday or payment whose day has passed without it stays on its day, marked late, until it is logged.
     */
    fun comingUp(month: YearMonth, today: LocalDate, zone: ZoneId, plans: CalendarPlans): List<ComingUp> =
        paydays(month, today, zone, plans) + loanPayments(month, today, plans.openLoans) + baonDays(month, today, plans)

    fun paydays(month: YearMonth, today: LocalDate, zone: ZoneId, plans: CalendarPlans): List<ComingUp> {
        val end = month.atEndOfMonth()
        // Enough paydays to reach the end of the month: weekly pay is the most often, one every 7 days.
        val count = (ChronoUnit.DAYS.between(today, end) / 7 + 3).coerceIn(1, MOST_DATES.toLong()).toInt()
        val receivedOn = plans.payReceipts.groupBy({ it.payScheduleId }, { it.occurredOn })
        return plans.schedules.filter { it.isActive }.flatMap { schedule ->
            val setUpOn = schedule.createdAt.atZone(zone).toLocalDate()
            PaydayTracker.waiting(schedule.rule(), receivedOn[schedule.id].orEmpty(), today, setUpOn, count)
                .filter { YearMonth.from(it.date) == month }
                .map { payday ->
                    val late = payday.date < today
                    ComingUp(
                        date = payday.date,
                        kind = CalendarKind.KITA,
                        title = schedule.name,
                        detail = if (late) "Payday, not marked received yet" else "Payday",
                        signedCentavos = schedule.expectedAmountCentavos,
                        link = CalendarLink.Payday(schedule.id),
                        late = late,
                    )
                }
        }
    }

    /**
     * Each payment still due on each open loan up to the end of [month]: the next one as LoanMath works it out,
     * then the one after it as if that one were paid, and so on, so the amounts are the ones Utang will ask for
     * (a part-paid installment asks for the rest; the last payment takes the rounding).
     */
    fun loanPayments(month: YearMonth, today: LocalDate, loans: List<LoanWithPaid>): List<ComingUp> {
        val end = month.atEndOfMonth()
        val result = ArrayList<ComingUp>()
        for ((loan, paidCentavos) in loans) {
            var paid = paidCentavos
            var steps = 0
            while (steps++ < MOST_DATES) {
                val due = LoanMath.nextDue(loan, paid) ?: break
                if (due.date > end) break
                if (YearMonth.from(due.date) == month) {
                    val late = due.date < today
                    val iOwe = loan.direction == LoanDirection.I_OWE
                    result += ComingUp(
                        date = due.date,
                        kind = CalendarKind.UTANG,
                        title = loan.counterparty,
                        detail = when {
                            iOwe && late -> "Payment overdue"
                            iOwe -> "Payment due"
                            late -> "Late paying you"
                            else -> "Pays you"
                        },
                        signedCentavos = if (iOwe) -due.amountCentavos else due.amountCentavos,
                        link = CalendarLink.Loan(loan.id),
                        late = late,
                    )
                }
                if (!due.isInstallment) break
                paid += due.amountCentavos
            }
        }
        return result
    }

    /**
     * The first day of each baon period in [month] (every day for a daily baon, the same weekday each week,
     * the same day each month), from the period running today. That one is left out once its baon is in
     * (received or given in full); a later one cannot have been yet.
     */
    fun baonDays(month: YearMonth, today: LocalDate, plans: CalendarPlans): List<ComingUp> {
        val start = month.atDay(1)
        val end = month.atEndOfMonth()
        val result = ArrayList<ComingUp>()
        for (baon in plans.baons.filter { it.isActive }) {
            val current = BaonMath.currentPeriod(baon.period, baon.startDate, today).start
            val summary = BaonMath.summarize(baon, plans.baonActivity, today)
            val receive = baon.direction == BaonDirection.RECEIVE
            val currentDone = baon.amountCentavos > 0 &&
                (if (receive) summary.budgetCentavos else summary.usedCentavos) >= baon.amountCentavos
            // Start at the period running at the start of the month when that is later: a daily baon three months
            // ahead is not walked to day by day.
            var day = if (start > current) BaonMath.currentPeriod(baon.period, baon.startDate, start).start else current
            var steps = 0
            while (steps++ < MOST_DATES) {
                if (day > end) break
                if (day >= start && !(day == current && currentDone)) {
                    val late = day < today
                    result += ComingUp(
                        date = day,
                        kind = CalendarKind.BAON,
                        title = baon.name,
                        detail = when {
                            receive && late -> "Baon not logged yet"
                            receive -> "Baon comes in"
                            late -> "Baon not given yet"
                            else -> "Baon to give"
                        },
                        signedCentavos = if (receive) baon.amountCentavos else -baon.amountCentavos,
                        link = CalendarLink.Baon(baon.id),
                        late = late,
                    )
                }
                day = BaonMath.currentPeriod(baon.period, baon.startDate, day).endInclusive.plusDays(1)
            }
        }
        return result
    }

    /**
     * The month as rows of seven days, starting on [firstDayOfWeek]; null fills the places before the 1st and
     * after the last day, so every row is a whole week.
     */
    fun weeks(month: YearMonth, firstDayOfWeek: DayOfWeek): List<List<LocalDate?>> {
        val lead = Math.floorMod(month.atDay(1).dayOfWeek.value - firstDayOfWeek.value, 7)
        val cells: List<LocalDate?> = List(lead) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
        return cells.chunked(7).map { week -> week + List(7 - week.size) { null } }
    }
}
