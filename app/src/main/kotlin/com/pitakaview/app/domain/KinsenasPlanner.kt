package com.pitakaview.app.domain

import com.pitakaview.app.data.db.dao.LoanWithPaid
import com.pitakaview.app.data.db.entity.PayScheduleEntity
import java.time.LocalDate

/** What one loan asks for by a payday: [payments] installments (or one due date) adding up to [centavos]. */
data class KinsenasItem(
    val loanId: Long,
    val name: String,
    val centavos: Long,
    /** The earliest of them; before today means some of it is overdue. */
    val firstDue: LocalDate,
    val payments: Int,
    /** The days of the payments in it that were moved in from a later pay (paid ahead), oldest first. */
    val aheadDues: List<LocalDate> = emptyList(),
)

/** One payday: what is still to be paid from it, and [paidCentavos] already paid from it (payments filed under it). */
data class Kinsenas(val payday: LocalDate, val items: List<KinsenasItem>, val paidCentavos: Long = 0) {
    /** What is left to pay from this pay. */
    val totalCentavos: Long get() = items.sumOf { it.centavos }
}

/** A loan's next payment that is not in this kinsenas: it can be moved in and paid ahead, from this pay. */
data class AheadOption(val loanId: Long, val name: String, val due: LocalDate, val centavos: Long)

/** This kinsenas and the next, and what could be paid ahead from this one. */
data class KinsenasPlan(val kinsenas: List<Kinsenas> = emptyList(), val ahead: List<AheadOption> = emptyList())

/** A payment moved into this kinsenas: loan [loanId]'s payment due on [due]. Kept as "id:epochDay". */
data class PulledPayment(val loanId: Long, val due: LocalDate) {
    fun key(): String = "$loanId:${due.toEpochDay()}"

    companion object {
        fun parse(key: String): PulledPayment? {
            val (id, day) = key.split(':').takeIf { it.size == 2 } ?: return null
            return PulledPayment(id.toLongOrNull() ?: return null, LocalDate.ofEpochDay(day.toLongOrNull() ?: return null))
        }
    }
}

/**
 * The owner pays every loan from each pay (owner, 2026-12-01: "add a per kinsenas pay since im paying it all per
 * kinsenas"). Their picks: the paydays are the ones set up in Kita; a kinsenas is everything due on or before its
 * payday, so this one also takes what is overdue, and the next one what falls due after this payday up to and on its
 * own. Then (same day: "some times that i pay 1 month advance or days advance") any later payment can be moved into
 * this kinsenas and paid ahead from it. Only loans the owner owes; a loan with no due date asks for nothing. Pure.
 */
object KinsenasPlanner {
    /** No loan is followed further than this many payments (a guard, never reached by a real one). */
    private const val MOST_PAYMENTS = 600

    /** The next [count] paydays on or after [today], of every active pay schedule together, each day once. */
    fun paydays(schedules: List<PayScheduleEntity>, today: LocalDate, count: Int = 2): List<LocalDate> =
        schedules.filter { it.isActive }
            .flatMap { PayCalendar.upcoming(it.rule(), from = today, count = count) }
            .distinct().sorted().take(count)

    /**
     * The pays a payment made on [day] can be filed under: the one before this kinsenas, this kinsenas (the first payday
     * on or after [day]) and the next. Empty without paydays.
     */
    fun paysAround(schedules: List<PayScheduleEntity>, day: LocalDate): List<LocalDate> {
        val days = schedules.filter { it.isActive }
            .flatMap { PayCalendar.upcoming(it.rule(), from = day.minusDays(45), count = 16) }
            .distinct().sorted()
        val now = days.indexOfFirst { it >= day }.takeIf { it >= 0 } ?: return days.takeLast(1)
        return days.subList((now - 1).coerceAtLeast(0), (now + 2).coerceAtMost(days.size))
    }

    /** The pay a payment made on [day] is filed under unless the owner picks another: this kinsenas. */
    fun payFor(schedules: List<PayScheduleEntity>, day: LocalDate): LocalDate? = paysAround(schedules, day).firstOrNull { it >= day }

    fun plan(
        today: LocalDate,
        schedules: List<PayScheduleEntity>,
        loans: List<LoanWithPaid>,
        pulled: Set<PulledPayment> = emptySet(),
        paidByDay: Map<LocalDate, Long> = emptyMap(),
    ): KinsenasPlan {
        val days = paydays(schedules, today)
        if (days.isEmpty()) return KinsenasPlan()
        val owed = loans.filter { it.loan.direction == LoanDirection.I_OWE && !LoanMath.isSettled(it.loan, it.paidCentavos) }
        val perDay = days.map { mutableListOf<KinsenasItem>() }
        val ahead = ArrayList<AheadOption>()
        // Walk each loan's payments in order, as if each were paid on time: what falls by the first payday, or was moved
        // in, is this kinsenas'; the first one after that could be paid ahead; what falls by the second payday is the next's.
        for (row in owed) {
            var paid = row.paidCentavos
            val dues = days.map { mutableListOf<LoanDue>() }
            val movedIn = ArrayList<LocalDate>()
            var option: LoanDue? = null
            var steps = 0
            while (steps++ < MOST_PAYMENTS) {
                val due = LoanMath.nextDue(row.loan, paid) ?: break
                val pulledIn = option == null && PulledPayment(row.loan.id, due.date) in pulled
                if (due.date <= days[0] || pulledIn) {
                    dues[0] += due
                    if (due.date > days[0]) movedIn += due.date
                } else {
                    if (option == null) option = due
                    val slot = days.indexOfFirst { due.date <= it }
                    if (slot < 0) break
                    dues[slot] += due
                }
                if (!due.isInstallment) break
                paid += due.amountCentavos
            }
            option?.let { ahead += AheadOption(row.loan.id, row.loan.counterparty, it.date, it.amountCentavos) }
            dues.forEachIndexed { i, list ->
                if (list.isNotEmpty()) {
                    perDay[i] += KinsenasItem(
                        row.loan.id, row.loan.counterparty, list.sumOf { it.amountCentavos }, list.first().date, list.size,
                        aheadDues = if (i == 0) movedIn else emptyList(),
                    )
                }
            }
        }
        val order = compareBy<KinsenasItem> { it.firstDue }.thenBy { it.name }
        return KinsenasPlan(
            kinsenas = days.mapIndexed { i, day -> Kinsenas(day, perDay[i].sortedWith(order), paidByDay[day] ?: 0) },
            ahead = ahead.sortedWith(compareBy<AheadOption> { it.due }.thenBy { it.name }),
        )
    }
}
