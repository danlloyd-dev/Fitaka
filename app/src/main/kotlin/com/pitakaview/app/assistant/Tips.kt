package com.pitakaview.app.assistant

import com.pitakaview.app.data.db.dao.GoalProgress
import com.pitakaview.app.data.db.dao.LoanWithPaid
import com.pitakaview.app.data.db.dao.WalletWithBalance
import com.pitakaview.app.data.db.entity.BaonEntity
import com.pitakaview.app.domain.BaonDirection
import com.pitakaview.app.domain.BaonSummary
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.LoanMath
import com.pitakaview.app.domain.Peso
import com.pitakaview.app.ui.kita.PaydayRow
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** One thing worth pointing out. [amounts] are the centavo amounts its words show, so the answer check knows them. */
data class Tip(val text: String, val amounts: List<Long> = emptyList())

/** What the tips are worked out from, read once from the database by [FinanceTools]. */
data class FinanceSnapshot(
    val today: LocalDate,
    /** Spending from the 1st of this month up to today. */
    val spentThisMonth: Long,
    /** Spending in the same days of last month (1st up to the same day, or its last day). */
    val spentLastMonthSameDays: Long,
    /** This month's biggest spending category so far, with its total. */
    val topCategory: Pair<String, Long>?,
    val wallets: List<WalletWithBalance>,
    val loans: List<LoanWithPaid>,
    val paydays: List<PaydayRow>,
    val baons: List<Pair<BaonEntity, BaonSummary>>,
    val goals: List<GoalProgress>,
)

/**
 * Finds what is worth pointing out, by fixed rules: no model is needed, so the tips show even before
 * the model is downloaded, and every amount in them is Fitaka's own sum. Most pressing first.
 */
object TipFinder {
    /** Spending this far above last month's same days is worth a word: a fifth more, and at least ₱500. */
    private const val MORE_SHARE = 1.2
    private const val MORE_AT_LEAST = 50_000L

    /** How soon a due payment or a payday is mentioned. */
    private const val SOON_DAYS = 3L

    /** A savings goal is mentioned when its date is this close and it is not reached. */
    private const val GOAL_DAYS = 30L

    private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

    fun find(s: FinanceSnapshot): List<Tip> = buildList {
        val today = s.today
        fun whenText(date: LocalDate): String = when (ChronoUnit.DAYS.between(today, date)) {
            0L -> "today"
            1L -> "tomorrow"
            else -> if (date < today) "on ${date.format(DAY)} (already passed)" else "on ${date.format(DAY)}"
        }

        // Payments owed by the owner that are due soon or late.
        for (row in s.loans) {
            if (row.loan.direction != LoanDirection.I_OWE) continue
            val due = LoanMath.nextDue(row.loan, row.paidCentavos) ?: continue
            if (ChronoUnit.DAYS.between(today, due.date) > SOON_DAYS) continue
            add(Tip("${Peso.format(due.amountCentavos)} to ${row.loan.counterparty} is due ${whenText(due.date)}.", listOf(due.amountCentavos)))
        }
        // Wallets below zero: almost always an entry left out.
        for (w in s.wallets) {
            if (w.balanceCentavos >= 0) continue
            add(Tip("${w.wallet.name} shows ${Peso.format(w.balanceCentavos)}. An entry may be missing, or its starting balance may need setting.", listOf(w.balanceCentavos)))
        }
        // Baon nearly used up, or over.
        for ((baon, summary) in s.baons) {
            if (baon.direction != BaonDirection.RECEIVE || summary.budgetCentavos <= 0) continue
            val left = summary.leftCentavos
            if (left < 0) {
                add(Tip("${baon.name} is ${Peso.format(-left)} over for this period.", listOf(-left)))
            } else if (left * 5 < summary.budgetCentavos && summary.periodEnd > today) {
                add(Tip("Only ${Peso.format(left)} of ${baon.name} is left until ${summary.periodEnd.format(DAY)}.", listOf(left)))
            }
        }
        // Spending well above the same days of last month.
        if (s.spentLastMonthSameDays > 0 && s.spentThisMonth >= s.spentLastMonthSameDays * MORE_SHARE &&
            s.spentThisMonth - s.spentLastMonthSameDays >= MORE_AT_LEAST
        ) {
            val more = s.spentThisMonth - s.spentLastMonthSameDays
            add(
                Tip(
                    "You have spent ${Peso.format(s.spentThisMonth)} so far this month, ${Peso.format(more)} more than by this day last month.",
                    listOf(s.spentThisMonth, more, s.spentLastMonthSameDays),
                ),
            )
        }
        // Paydays coming up.
        for (row in s.paydays) {
            val next = row.next ?: continue
            val days = ChronoUnit.DAYS.between(today, next.date)
            if (days < 0 || days > SOON_DAYS) continue
            add(Tip("${row.name} is ${whenText(next.date)}: ${Peso.format(row.expectedCentavos)} expected.", listOf(row.expectedCentavos)))
        }
        // Savings goals with a date close by and money still to go.
        for (g in s.goals) {
            val target = g.targetCentavos ?: continue
            val date = g.targetDate ?: continue
            val left = target - g.savedCentavos
            val days = ChronoUnit.DAYS.between(today, date)
            if (left <= 0 || days < 0 || days > GOAL_DAYS) continue
            add(Tip("${Peso.format(left)} more is needed for ${g.name} by ${date.format(DAY)}.", listOf(left)))
        }
        // Where most of this month's money went.
        s.topCategory?.takeIf { it.second > 0 }?.let { (name, total) ->
            add(Tip("$name is your biggest spending this month so far, at ${Peso.format(total)}.", listOf(total)))
        }
    }
}
