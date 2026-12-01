package com.pitakaview.app.assistant

import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.data.db.dao.CategoryTotal
import com.pitakaview.app.data.db.dao.RecentTransaction
import com.pitakaview.app.data.db.dao.remainingCentavos
import com.pitakaview.app.data.db.entity.CategoryEntity
import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.domain.BaonDirection
import com.pitakaview.app.domain.BaonMath
import com.pitakaview.app.domain.CategoryKind
import com.pitakaview.app.domain.EntryKind
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.LoanMath
import com.pitakaview.app.domain.PaydayTracker
import com.pitakaview.app.domain.Peso
import com.pitakaview.app.domain.SearchQuery
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.ui.kita.PaydayRows
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.flow.first

/**
 * What one tool found: [response] goes back to the model; [amounts] (centavos) are every amount it
 * shows, so the answer check knows which amounts are Fitaka's own; [plain] is the same finding in
 * Fitaka's words, used when the model's answer cannot be trusted; [offer] is an entry to offer.
 */
data class ToolOutcome(
    val name: String,
    val response: Map<String, Any?>,
    val amounts: List<Long> = emptyList(),
    val plain: String = "",
    val offer: DraftOffer? = null,
)

/** An entry the assistant filled in, with how it reads in the chat. */
data class DraftOffer(val draft: EntryDraft, val summary: String)

/**
 * The tools the model may call. Every amount is summed here, in whole centavos, from the same queries the
 * screens use; the model only chooses which tool to run and puts the result into words. Reads only:
 * nothing here writes to the ledger (a drafted entry is saved by the owner, in the entry form).
 */
class FinanceTools(
    private val db: FitakaDatabase,
    private val today: () -> LocalDate,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val periodParams = listOf(
        ToolParamSpec("period", "Which days. Default this_month.", choices = AskPeriod.NAMES),
        ToolParamSpec("month", "A month instead of period, as YYYY-MM, e.g. 2026-10."),
        ToolParamSpec("from", "Start date YYYY-MM-DD, with to, for any other days."),
        ToolParamSpec("to", "End date YYYY-MM-DD, with from."),
    )

    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            SPENDING, "Total spending (Gastos) for some days, by category, compared with the days before.",
            periodParams + ToolParamSpec("category", "Only this spending category, e.g. Food."),
        ),
        ToolSpec(
            INCOME, "Total income (Kita) for some days, by category, compared with the days before.",
            periodParams + ToolParamSpec("category", "Only this income category, e.g. Salary."),
        ),
        ToolSpec(BALANCES, "How much is in each wallet now (Cash, GCash, banks) and in all of them."),
        ToolSpec(LOANS, "Open loans (Utang): what the owner owes, what others owe the owner, and the next payment due."),
        ToolSpec(SAVINGS, "Savings goals (Ipon): saved so far, target, and what is left to save."),
        ToolSpec(BAON, "Allowances (Baon) received or given: the amount for this period, used and left."),
        ToolSpec(PAYDAYS, "Paydays: the next pay date and expected amount for each."),
        ToolSpec(
            FIND, "Find single entries, newest first, by words in the note, category or wallet, or by days.",
            listOf(
                ToolParamSpec("text", "Words or an amount to look for, e.g. jollibee or 250."),
                ToolParamSpec("kind", "Which entries. Default any.", choices = listOf("spending", "income", "any")),
                ToolParamSpec("category", "Only this category."),
                ToolParamSpec("wallet", "Only this wallet."),
            ) + periodParams,
        ),
        ToolSpec(
            DRAFT, "Fill in a NEW entry for the owner to check and save. Use when the owner says they spent, received or moved money.",
            listOf(
                ToolParamSpec("kind", "spending, income or transfer between own wallets.", choices = listOf("spending", "income", "transfer"), required = true),
                ToolParamSpec("amount", "Pesos, e.g. 150 or 1250.50.", type = "number", required = true),
                ToolParamSpec("category", "Category name, e.g. Transport. Leave out if unsure."),
                ToolParamSpec("wallet", "Wallet the money came out of (spending, transfer) or went into (income)."),
                ToolParamSpec("to_wallet", "For a transfer: the wallet the money went into."),
                ToolParamSpec("note", "A few words, e.g. jeep to work."),
                ToolParamSpec("date", "today, yesterday or YYYY-MM-DD. Default today."),
            ),
        ),
        ToolSpec(TIPS, "Things worth pointing out now: bills due, overspending, low baon, paydays, savings deadlines."),
        ToolSpec(
            BUDGET, "For budgeting advice: the owner's usual month (income, spending, loan payments, what is left), the biggest " +
                "spending categories, the one that grew most, and saving targets of 10% and 20% of income.",
        ),
        ToolSpec(
            LOAN_CHECK, "Whether the owner can take a NEW loan: their usual month, what their loans already take, how much more a month " +
                "would still fit, and, when they say the new loan's payment, whether it fits.",
            listOf(
                ToolParamSpec("payment", "The new loan's payment in pesos, each time it is paid, if the owner said it.", type = "number"),
                ToolParamSpec("payments_per_month", "1 (monthly, the default) or 2 (twice a month).", type = "integer"),
                ToolParamSpec("total", "The new loan's total to pay back in pesos, if said instead of a payment.", type = "number"),
                ToolParamSpec("months", "How many months to pay, with total.", type = "integer"),
            ),
        ),
    )

    /** Runs [call]. A tool that fails or is unknown answers with an error the model can read, never a crash. */
    suspend fun run(call: ToolCallRequest): ToolOutcome {
        val args = call.arguments
        return try {
            when (call.name) {
                SPENDING -> totals(args, TxPurpose.EXPENSE, CategoryKind.EXPENSE)
                INCOME -> totals(args, TxPurpose.INCOME, CategoryKind.INCOME)
                BALANCES -> balances()
                LOANS -> loans()
                SAVINGS -> savings()
                BAON -> baon()
                PAYDAYS -> paydays()
                FIND -> find(args)
                DRAFT -> draft(args)
                TIPS -> tips()
                BUDGET -> budget()
                LOAN_CHECK -> loanCheck(args)
                else -> ToolOutcome(call.name, mapOf("error" to "There is no tool called ${call.name}."))
            }
        } catch (e: IllegalArgumentException) {
            ToolOutcome(call.name, mapOf("error" to (e.message ?: "That could not be worked out.")))
        }
    }

    // --- Periods ---------------------------------------------------------------------------------

    private fun period(args: Map<String, Any?>): AskPeriod {
        val day = today()
        return AskPeriod.read(args.text("month") ?: args.text("period"), args.text("from"), args.text("to"), day) ?: AskPeriod.default(day)
    }

    /**
     * What a period is compared with. A month still under way is compared with the same days of the month
     * before (1 to 30 November so far against 1 to 30 October), not with a whole month; anything else with
     * the stretch of the same length before it.
     */
    private fun comparison(p: AskPeriod): AskPeriod {
        val day = today()
        val month = YearMonth.from(p.start)
        if (p.start.dayOfMonth == 1 && p.end == month.atEndOfMonth() && day in p.start..p.end) {
            val before = month.minusMonths(1)
            val end = before.atDay(minOf(day.dayOfMonth, before.lengthOfMonth()))
            return AskPeriod(before.atDay(1), end, "${AskPeriod.monthLabel(before)} up to the same day")
        }
        return p.before()
    }

    // --- Tools -----------------------------------------------------------------------------------

    private suspend fun totals(args: Map<String, Any?>, purpose: TxPurpose, kind: CategoryKind): ToolOutcome {
        val name = if (purpose == TxPurpose.EXPENSE) SPENDING else INCOME
        val word = if (purpose == TxPurpose.EXPENSE) "spent" else "received"
        val p = period(args)
        val wanted = args.text("category")
        val categories = if (wanted == null) null else matchingCategories(wanted, kind)
        if (categories != null && categories.isEmpty()) {
            val known = db.categoryDao().observeActive(kind).first().joinToString { it.name }
            return ToolOutcome(name, mapOf("error" to "No ${kind.word()} category is called \"$wanted\". The categories are: $known."))
        }
        fun List<CategoryTotal>.only() = if (categories == null) this else filter { row -> categories.any { it.id == row.categoryId } }
        val rows = db.transactionDao().observeCategoryTotals(purpose, p.start, p.end).first().only()
        val before = comparison(p)
        val beforeRows = db.transactionDao().observeCategoryTotals(purpose, before.start, before.end).first().only()
        val total = rows.sumOf { it.totalCentavos }
        val beforeTotal = beforeRows.sumOf { it.totalCentavos }
        val difference = total - beforeTotal
        val shown = rows.take(TOP)
        val what = categories?.joinToString(" and ") { it.name }?.let { " on $it" }.orEmpty()
        val plain = buildString {
            append("You $word ${Peso.format(total)}$what ${p.label}")
            append(", against ${Peso.format(beforeTotal)} ${before.label}.")
            if (categories == null && shown.isNotEmpty()) {
                append(" Most of it: ")
                append(shown.take(3).joinToString { "${it.name} ${Peso.format(it.totalCentavos)}" })
                append('.')
            }
        }
        return ToolOutcome(
            name,
            response = mapOf(
                "period" to p.label, "from" to p.start.toString(), "to" to p.end.toString(),
                "category" to categories?.joinToString { it.name },
                "total" to Peso.format(total),
                "by_category" to shown.map { mapOf("category" to it.name, "amount" to Peso.format(it.totalCentavos)) },
                "compared_with" to before.label,
                "compared_total" to Peso.format(beforeTotal),
                "change" to when {
                    difference > 0 -> "${Peso.format(difference)} more"
                    difference < 0 -> "${Peso.format(-difference)} less"
                    else -> "the same"
                },
            ),
            amounts = listOf(total, beforeTotal, kotlin.math.abs(difference)) + shown.map { it.totalCentavos },
            plain = plain,
        )
    }

    // --- Advice: budgeting and new loans (owner, 2026-11-30: "budget advice, and loan advice if I get a new loan") ---

    /**
     * The owner's usual month: the last three whole months, leaving out months with nothing in them (a new owner is
     * not averaged down with empty months), or this month so far when there is no whole month yet. Loan payments a
     * month are the open loans' own installments.
     */
    private class UsualMonth(val label: String, val months: Int, val income: Long, val spending: Long, val loans: Long) {
        val left get() = income - spending - loans
    }

    private suspend fun usualMonth(): UsualMonth {
        val day = today()
        val dao = db.transactionDao()
        suspend fun total(purpose: TxPurpose, from: LocalDate, to: LocalDate) = dao.observeCategoryTotals(purpose, from, to).first().sumOf { it.totalCentavos }
        val whole = (1..3).map { YearMonth.from(day).minusMonths(it.toLong()) }.reversed()
            .map { m -> Triple(m, total(TxPurpose.INCOME, m.atDay(1), m.atEndOfMonth()), total(TxPurpose.EXPENSE, m.atDay(1), m.atEndOfMonth())) }
            .filter { (_, income, spending) -> income > 0 || spending > 0 }
        val loans = db.loanDao().observeOpen().first().filter { it.loan.direction == LoanDirection.I_OWE }
            .sumOf { row -> (row.loan.installmentCentavos ?: 0L) * (if (row.loan.secondDueDay != null) 2 else 1) }
        if (whole.isEmpty()) {
            val start = YearMonth.from(day).atDay(1)
            return UsualMonth("this month so far", 1, total(TxPurpose.INCOME, start, day), total(TxPurpose.EXPENSE, start, day), loans)
        }
        fun avg(sum: Long) = (sum + whole.size / 2) / whole.size
        val label = if (whole.size == 1) AskPeriod.monthLabel(whole.single().first)
        else "${AskPeriod.monthLabel(whole.first().first)} to ${AskPeriod.monthLabel(whole.last().first)}, a month on average"
        return UsualMonth(label, whole.size, avg(whole.sumOf { it.second }), avg(whole.sumOf { it.third }), loans)
    }

    private fun percentOf(part: Long, whole: Long): String = if (whole <= 0) "unknown (no income recorded)" else "${(part * 100 + whole / 2) / whole}% of income"

    private suspend fun budget(): ToolOutcome {
        val usual = usualMonth()
        val day = today()
        val last = YearMonth.from(day).minusMonths(1)
        val dao = db.transactionDao()
        val lastRows = dao.observeCategoryTotals(TxPurpose.EXPENSE, last.atDay(1), last.atEndOfMonth()).first()
        val beforeRows = dao.observeCategoryTotals(TxPurpose.EXPENSE, last.minusMonths(1).atDay(1), last.minusMonths(1).atEndOfMonth()).first()
        val threeMonths = dao.observeCategoryTotals(TxPurpose.EXPENSE, last.minusMonths(2).atDay(1), last.atEndOfMonth()).first()
        val biggest = threeMonths.take(3).map { it.name to (it.totalCentavos + usual.months / 2) / maxOf(usual.months, 1) }
        val grew = lastRows.mapNotNull { row ->
            val before = beforeRows.firstOrNull { it.categoryId == row.categoryId }?.totalCentavos ?: 0L
            (row.totalCentavos - before).takeIf { it > 0 && before > 0 }?.let { Triple(row.name, it, row.totalCentavos) }
        }.maxByOrNull { it.second }
        val soFar = dao.observeCategoryTotals(TxPurpose.EXPENSE, YearMonth.from(day).atDay(1), day).first().sumOf { it.totalCentavos }
        val wallets = db.walletDao().observeActiveWithBalance().first().sumOf { it.balanceCentavos }
        val save10 = (usual.income + 5) / 10
        val save20 = (usual.income + 2) / 5
        val covered = if (usual.spending > 0) String.format(java.util.Locale.ENGLISH, "%.1f months of spending", wallets.toDouble() / usual.spending) else null
        val amounts = mutableListOf(usual.income, usual.spending, usual.loans, kotlin.math.abs(usual.left), soFar, wallets, save10, save20)
        biggest.forEach { amounts += it.second }
        grew?.let { amounts += it.second; amounts += it.third }
        return ToolOutcome(
            BUDGET,
            response = mapOf(
                "based_on" to usual.label,
                "income_a_month" to Peso.format(usual.income),
                "spending_a_month" to Peso.format(usual.spending),
                "loan_payments_a_month" to Peso.format(usual.loans),
                (if (usual.left >= 0) "left_a_month" else "short_a_month") to Peso.format(kotlin.math.abs(usual.left)),
                "biggest_spending_a_month" to biggest.map { mapOf("category" to it.first, "amount" to Peso.format(it.second)) },
                "grew_most_last_month" to grew?.let { mapOf("category" to it.first, "more_than_the_month_before" to Peso.format(it.second), "last_month" to Peso.format(it.third)) },
                "spent_this_month_so_far" to Peso.format(soFar),
                "saving_10_percent_of_income" to Peso.format(save10),
                "saving_20_percent_of_income" to Peso.format(save20),
                "in_all_wallets_now" to Peso.format(wallets),
                "wallets_cover" to covered,
            ),
            amounts = amounts,
            plain = "In a usual month (${usual.label}) ${Peso.format(usual.income)} comes in, ${Peso.format(usual.spending)} is spent and loans take " +
                "${Peso.format(usual.loans)}, so " + (if (usual.left >= 0) "${Peso.format(usual.left)} is left." else "you are short ${Peso.format(-usual.left)}.") +
                (biggest.firstOrNull()?.let { " Most goes to ${it.first}, ${Peso.format(it.second)} a month." } ?: ""),
        )
    }

    private suspend fun loanCheck(args: Map<String, Any?>): ToolOutcome {
        val usual = usualMonth()
        val perMonth = (args["payments_per_month"] as? Number)?.toInt()?.takeIf { it in 1..2 } ?: 1
        val months = (args["months"] as? Number)?.toInt()?.takeIf { it in 1..600 }
        val payment = args.amountCentavos("payment")
        val total = args.amountCentavos("total")
        val newMonthly = when {
            payment != null -> payment * perMonth
            total != null && months != null -> (total + months - 1) / months
            else -> null
        }
        val limit = usual.income * LOAN_SHARE_PERCENT / 100
        // The most a new loan can take a month: within the share of income, and without spending more than comes in.
        val room = minOf(limit - usual.loans, usual.left).coerceAtLeast(0)
        val open = db.loanDao().observeOpen().first().filter { it.loan.direction == LoanDirection.I_OWE }
        val soon = open.mapNotNull { LoanMath.nextDue(it.loan, it.paidCentavos) }.filter { !it.date.isAfter(today().plusDays(30)) }.sumOf { it.amountCentavos }
        val amounts = mutableListOf(usual.income, usual.spending, usual.loans, kotlin.math.abs(usual.left), limit, room, soon)
        val response = mutableMapOf<String, Any?>(
            "based_on" to usual.label,
            "income_a_month" to Peso.format(usual.income),
            "spending_a_month" to Peso.format(usual.spending),
            "loans_now_a_month" to Peso.format(usual.loans),
            "loans_now_take" to percentOf(usual.loans, usual.income),
            (if (usual.left >= 0) "left_a_month_now" else "short_a_month_now") to Peso.format(kotlin.math.abs(usual.left)),
            "open_loans" to open.size,
            "due_in_the_next_30_days" to Peso.format(soon),
            "rule" to "Fitaka's rule: all loan payments together at most $LOAN_SHARE_PERCENT% of income (${Peso.format(limit)} a month), and never more going out than comes in.",
            "room_for_a_new_loan_a_month" to Peso.format(room),
        )
        val verdict: String
        if (usual.income <= 0) {
            verdict = "cannot tell: no income is recorded"
        } else if (newMonthly == null) {
            verdict = if (room > 0) "a new loan fits if it takes at most ${Peso.format(room)} a month" else "no new loan fits now"
        } else {
            val leftAfter = usual.left - newMonthly
            amounts += newMonthly
            amounts += kotlin.math.abs(leftAfter)
            response["new_loan_a_month"] = Peso.format(newMonthly)
            response[if (leftAfter >= 0) "left_a_month_after" else "short_a_month_after"] = Peso.format(kotlin.math.abs(leftAfter))
            response["loans_after_take"] = percentOf(usual.loans + newMonthly, usual.income)
            verdict = when {
                leftAfter < 0 -> "does not fit: more would go out than comes in"
                usual.loans + newMonthly > limit -> "tight: it fits the money but loans would take more than $LOAN_SHARE_PERCENT% of income"
                else -> "fits"
            }
        }
        response["verdict"] = verdict
        return ToolOutcome(
            LOAN_CHECK, response = response, amounts = amounts,
            plain = when {
                usual.income <= 0 -> "Fitaka has no income recorded, so it cannot tell whether a new loan fits."
                newMonthly == null -> "In a usual month (${usual.label}) ${Peso.format(usual.income)} comes in and your loans take ${Peso.format(usual.loans)}. " +
                    (if (room > 0) "A new loan fits if it takes at most ${Peso.format(room)} a month." else "No new loan fits now.")
                else -> "A new loan of ${Peso.format(newMonthly)} a month: $verdict."
            },
        )
    }

    private suspend fun balances(): ToolOutcome {
        val wallets = db.walletDao().observeActiveWithBalance().first()
        val total = wallets.sumOf { it.balanceCentavos }
        return ToolOutcome(
            BALANCES,
            response = mapOf(
                "wallets" to wallets.map { mapOf("wallet" to it.wallet.name, "balance" to Peso.format(it.balanceCentavos)) },
                "total" to Peso.format(total),
            ),
            amounts = wallets.map { it.balanceCentavos } + total,
            plain = if (wallets.isEmpty()) "You have no wallets yet." else
                "You have ${Peso.format(total)} in all: " + wallets.joinToString { "${it.wallet.name} ${Peso.format(it.balanceCentavos)}" } + ".",
        )
    }

    private suspend fun loans(): ToolOutcome {
        val open = db.loanDao().observeOpen().first()
        val owe = open.filter { it.loan.direction == LoanDirection.I_OWE }
        val owed = open.filter { it.loan.direction == LoanDirection.OWED_TO_ME }
        val amounts = mutableListOf<Long>()
        val list = open.map { row ->
            val due = LoanMath.nextDue(row.loan, row.paidCentavos)
            amounts += row.remainingCentavos
            due?.let { amounts += it.amountCentavos }
            mapOf(
                "who" to row.loan.counterparty,
                "direction" to if (row.loan.direction == LoanDirection.I_OWE) "you owe them" else "they owe you",
                "left_to_pay" to Peso.format(row.remainingCentavos),
                "next_due_date" to due?.date?.toString(),
                "next_due_amount" to due?.amountCentavos?.let(Peso::format),
            )
        }
        val youOwe = owe.sumOf { it.remainingCentavos }
        val owedToYou = owed.sumOf { it.remainingCentavos }
        amounts += youOwe
        amounts += owedToYou
        return ToolOutcome(
            LOANS,
            response = mapOf("loans" to list, "you_owe_in_all" to Peso.format(youOwe), "owed_to_you_in_all" to Peso.format(owedToYou)),
            amounts = amounts,
            plain = if (open.isEmpty()) "You have no open loans." else
                "You owe ${Peso.format(youOwe)} in all, and you are owed ${Peso.format(owedToYou)}.",
        )
    }

    private suspend fun savings(): ToolOutcome {
        val goals = db.savingsGoalDao().observeProgress().first()
        val amounts = mutableListOf<Long>()
        val list = goals.map { g ->
            amounts += g.savedCentavos
            val left = g.targetCentavos?.let { (it - g.savedCentavos).coerceAtLeast(0) }
            g.targetCentavos?.let { amounts += it }
            left?.let { amounts += it }
            mapOf(
                "goal" to g.name, "saved" to Peso.format(g.savedCentavos),
                "target" to g.targetCentavos?.let(Peso::format), "left_to_save" to left?.let(Peso::format),
                "target_date" to g.targetDate?.toString(),
            )
        }
        val total = goals.sumOf { it.savedCentavos }
        amounts += total
        return ToolOutcome(
            SAVINGS,
            response = mapOf("goals" to list, "saved_in_all" to Peso.format(total)),
            amounts = amounts,
            plain = if (goals.isEmpty()) "You have no savings goals yet." else
                "You have saved ${Peso.format(total)} in all: " + goals.joinToString { "${it.name} ${Peso.format(it.savedCentavos)}" } + ".",
        )
    }

    private suspend fun baonSummaries(): List<Pair<com.pitakaview.app.data.db.entity.BaonEntity, com.pitakaview.app.domain.BaonSummary>> {
        val day = today()
        val baons = db.baonDao().observeActive().first()
        if (baons.isEmpty()) return emptyList()
        val activity = db.transactionDao().observeBaonActivity(since = day.minusDays(BAON_LOOK_BACK_DAYS)).first()
        return baons.map { it to BaonMath.summarize(it, activity, day) }
    }

    private suspend fun baon(): ToolOutcome {
        val rows = baonSummaries()
        val amounts = mutableListOf<Long>()
        val list = rows.map { (baon, s) ->
            amounts += listOf(s.budgetCentavos, s.usedCentavos, s.leftCentavos)
            mapOf(
                "baon" to baon.name,
                "direction" to if (baon.direction == BaonDirection.RECEIVE) "received by you" else "given by you",
                "this_period" to "${s.periodStart} to ${s.periodEnd}",
                "amount" to Peso.format(s.budgetCentavos), "used" to Peso.format(s.usedCentavos), "left" to Peso.format(s.leftCentavos),
            )
        }
        return ToolOutcome(
            BAON, mapOf("baon" to list), amounts,
            plain = if (rows.isEmpty()) "You have no baon set up." else
                rows.joinToString(" ") { (b, s) -> "${b.name}: ${Peso.format(s.leftCentavos)} left of ${Peso.format(s.budgetCentavos)}." },
        )
    }

    private suspend fun paydayRows(): List<com.pitakaview.app.ui.kita.PaydayRow> {
        val day = today()
        val schedules = db.payScheduleDao().observeActive().first()
        if (schedules.isEmpty()) return emptyList()
        val receipts = db.transactionDao().observePayReceipts(since = day.minusDays(PaydayTracker.LOOK_BACK_DAYS)).first()
        return PaydayRows.build(schedules, receipts, day, zone())
    }

    private suspend fun paydays(): ToolOutcome {
        val rows = paydayRows()
        return ToolOutcome(
            PAYDAYS,
            response = mapOf(
                "paydays" to rows.map {
                    mapOf("payday" to it.name, "expected" to Peso.format(it.expectedCentavos), "next_date" to it.next?.date?.toString())
                },
            ),
            amounts = rows.map { it.expectedCentavos },
            plain = if (rows.isEmpty()) "You have no paydays set up." else
                rows.joinToString(" ") { "${it.name}: ${Peso.format(it.expectedCentavos)}${it.next?.let { n -> " on ${n.date}" }.orEmpty()}." },
        )
    }

    private suspend fun find(args: Map<String, Any?>): ToolOutcome {
        val dao = db.transactionDao()
        val text = args.text("text")
        val hasDays = args.text("period") != null || args.text("month") != null || (args.text("from") != null && args.text("to") != null)
        val p = period(args)
        val kind = args.text("kind")?.lowercase(Locale.ROOT)
        val purposes = when (kind) {
            "spending" -> setOf(TxPurpose.EXPENSE)
            "income" -> setOf(TxPurpose.INCOME)
            else -> null
        }
        val rows: List<RecentTransaction> = if (text != null) {
            val pattern = SearchQuery.pattern(text) ?: return ToolOutcome(FIND, mapOf("error" to "Nothing to look for."))
            dao.search(pattern, SearchQuery.amountCentavos(text), SEARCH_LIMIT).first()
                .filter { !SearchQuery.needsOwnMatching(text) || SearchQuery.matches(text, it.note, it.categoryName, it.fromWalletName, it.toWalletName) || it.amountCentavos == SearchQuery.amountCentavos(text) }
                .filter { !hasDays || it.occurredOn in p.start..p.end }
        } else {
            (purposes ?: setOf(TxPurpose.EXPENSE, TxPurpose.INCOME)).flatMap { dao.observeEntries(it, p.start, p.end).first() }
                .sortedWith(compareByDescending<RecentTransaction> { it.occurredOn }.thenByDescending { it.id })
        }
        val category = args.text("category")
        val wallet = args.text("wallet")
        val matches = rows
            .filter { purposes == null || it.purpose in purposes }
            .filter { category == null || it.categoryName?.contains(category, ignoreCase = true) == true }
            .filter { wallet == null || listOfNotNull(it.fromWalletName, it.toWalletName).any { w -> w.contains(wallet, ignoreCase = true) } }
        val shown = matches.take(FIND_SHOWN)
        val spent = matches.filter { it.purpose == TxPurpose.EXPENSE }.sumOf { it.amountCentavos }
        val received = matches.filter { it.purpose == TxPurpose.INCOME }.sumOf { it.amountCentavos }
        return ToolOutcome(
            FIND,
            response = mapOf(
                "found" to matches.size,
                "shown" to shown.map { row ->
                    mapOf(
                        "date" to row.occurredOn.toString(), "kind" to row.purpose.word(), "amount" to Peso.format(row.amountCentavos),
                        "category" to row.categoryName, "wallet" to listOfNotNull(row.fromWalletName, row.toWalletName).joinToString(" to "),
                        "note" to row.note,
                    )
                },
                "spent_in_all" to Peso.format(spent), "received_in_all" to Peso.format(received),
            ),
            amounts = shown.map { it.amountCentavos } + spent + received,
            plain = when {
                matches.isEmpty() -> "No entries matched."
                else -> "${matches.size} ${if (matches.size == 1) "entry matches" else "entries match"}" +
                    (if (spent > 0) ", ${Peso.format(spent)} spent" else "") +
                    (if (received > 0) ", ${Peso.format(received)} received" else "") + ". The latest: " +
                    shown.take(3).joinToString { "${it.occurredOn} ${Peso.format(it.amountCentavos)}${it.note?.let { n -> " $n" }.orEmpty()}" } + "."
            },
        )
    }

    private suspend fun draft(args: Map<String, Any?>): ToolOutcome {
        val kind = when (args.text("kind")?.lowercase(Locale.ROOT)) {
            "income" -> EntryKind.INCOME
            "transfer" -> EntryKind.TRANSFER
            else -> EntryKind.EXPENSE
        }
        val amount = args.amountCentavos("amount")
        val wallets = db.walletDao().observeActiveWithBalance().first().map { it.wallet }
        val wallet = args.text("wallet")?.let { bestWallet(it, wallets) }
        val toWallet = args.text("to_wallet")?.let { bestWallet(it, wallets) }
        val category = if (kind == EntryKind.TRANSFER) null else args.text("category")?.let { name ->
            matchingCategories(name, if (kind == EntryKind.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE).firstOrNull()
        }
        val day = today()
        val date = when (val d = args.text("date")?.lowercase(Locale.ROOT)) {
            null, "today" -> day
            "yesterday" -> day.minusDays(1)
            else -> runCatching { LocalDate.parse(d) }.getOrNull()?.takeIf { it <= day } ?: day
        }
        val draft = EntryDraft(
            kind = kind,
            amountCentavos = amount,
            categoryId = category?.id,
            fromWalletId = if (kind == EntryKind.INCOME) null else wallet?.id,
            toWalletId = if (kind == EntryKind.INCOME) wallet?.id else toWallet?.id,
            note = args.text("note")?.take(NOTE_MAX).orEmpty(),
            dateEpochDay = date.takeIf { it != day }?.toEpochDay(),
        )
        val missing = buildList {
            if (amount == null) add("amount")
            if (kind != EntryKind.TRANSFER && category == null) add("category")
            if (kind == EntryKind.TRANSFER && (wallet == null || toWallet == null)) add("wallets")
        }
        val summary = EntryDraftText.describe(draft, category?.name, wallet?.name, toWallet?.name, day)
        return ToolOutcome(
            DRAFT,
            response = mapOf(
                "status" to "Filled in, NOT saved. The owner taps Check and save to open it in the entry form.",
                "entry" to summary,
                "still_to_choose_in_the_form" to missing,
            ),
            amounts = listOfNotNull(amount),
            plain = "I filled in $summary. Nothing is saved until you check it and tap Save.",
            offer = DraftOffer(draft, summary),
        )
    }

    private suspend fun tips(): ToolOutcome {
        val found = TipFinder.find(snapshot())
        return ToolOutcome(
            TIPS,
            response = mapOf("tips" to found.map { it.text }.ifEmpty { listOf("Nothing needs attention right now.") }),
            amounts = found.flatMap { it.amounts },
            plain = if (found.isEmpty()) "Nothing needs attention right now." else found.joinToString(" ") { it.text },
        )
    }

    /** Everything the tips look at, read in one go. Eight queries, each one the screens already run. */
    suspend fun snapshot(): FinanceSnapshot {
        val day = today()
        val dao = db.transactionDao()
        val month = YearMonth.from(day)
        val before = month.minusMonths(1)
        val thisMonth = dao.observeCategoryTotals(TxPurpose.EXPENSE, month.atDay(1), day).first()
        val lastMonth = dao.observeCategoryTotals(TxPurpose.EXPENSE, before.atDay(1), before.atDay(minOf(day.dayOfMonth, before.lengthOfMonth()))).first()
        return FinanceSnapshot(
            today = day,
            spentThisMonth = thisMonth.sumOf { it.totalCentavos },
            spentLastMonthSameDays = lastMonth.sumOf { it.totalCentavos },
            topCategory = thisMonth.firstOrNull()?.let { it.name to it.totalCentavos },
            wallets = db.walletDao().observeActiveWithBalance().first(),
            loans = db.loanDao().observeOpen().first(),
            paydays = paydayRows(),
            baons = baonSummaries(),
            goals = db.savingsGoalDao().observeProgress().first(),
        )
    }

    // --- Matching names --------------------------------------------------------------------------

    /** Categories of [kind] named [wanted]: the same name first, else names that contain it or are contained in it. */
    private suspend fun matchingCategories(wanted: String, kind: CategoryKind): List<CategoryEntity> {
        val all = db.categoryDao().observeActive(kind).first()
        val w = wanted.trim()
        all.filter { it.name.equals(w, ignoreCase = true) }.takeIf { it.isNotEmpty() }?.let { return it }
        return all.filter { it.name.contains(w, ignoreCase = true) || w.contains(it.name, ignoreCase = true) }
    }

    private fun bestWallet(wanted: String, wallets: List<WalletEntity>): WalletEntity? = WalletNames.best(wanted, wallets)

    companion object {
        const val SPENDING = "spending"
        const val INCOME = "income"
        const val BALANCES = "balances"
        const val LOANS = "loans"
        const val SAVINGS = "savings"
        const val BAON = "baon"
        const val PAYDAYS = "paydays"
        const val FIND = "find_entries"
        const val DRAFT = "draft_entry"
        const val TIPS = "tips"
        const val BUDGET = "budget_check"
        const val LOAN_CHECK = "loan_check"

        /** Fitaka's rule for a new loan: all loan payments together at most this share of what comes in each month. */
        const val LOAN_SHARE_PERCENT = 30

        /** Categories listed per answer; the total covers all of them. */
        private const val TOP = 8
        private const val FIND_SHOWN = 10
        private const val SEARCH_LIMIT = 300
        private const val NOTE_MAX = 120

        /** A baon's period is at most a month: two months of activity cover it. */
        private const val BAON_LOOK_BACK_DAYS = 62L

        private fun CategoryKind.word() = if (this == CategoryKind.EXPENSE) "spending" else "income"

        private fun TxPurpose.word() = when (this) {
            TxPurpose.EXPENSE -> "spending"
            TxPurpose.INCOME -> "income"
            TxPurpose.TRANSFER -> "transfer"
            else -> name.lowercase(Locale.ROOT).replace('_', ' ')
        }

        private fun Map<String, Any?>.text(key: String): String? = (this[key] as? CharSequence)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            ?: (this[key] as? Number)?.toString()

        /** An amount the model gave as a number (150, 1250.5) or as words ("₱1,250.50"), in centavos. */
        internal fun Map<String, Any?>.amountCentavos(key: String): Long? = when (val v = this[key]) {
            is Number -> runCatching { BigDecimal(v.toString()).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact() }.getOrNull()
            is CharSequence -> Peso.parse(v.toString().replace("PHP", "", ignoreCase = true).replace("P", ""))
            else -> null
        }?.takeIf { it > 0 }
    }
}

/** How a drafted entry reads in the chat: "spending of ₱150.00 on Transport from GCash, today (jeep)". */
object EntryDraftText {
    fun describe(draft: EntryDraft, category: String?, wallet: String?, toWallet: String?, today: LocalDate): String {
        val amount = draft.amountCentavos?.let(Peso::format) ?: "an amount still to fill in"
        val day = draft.dateEpochDay?.let(LocalDate::ofEpochDay) ?: today
        val dayText = when (day) {
            today -> "today"
            today.minusDays(1) -> "yesterday"
            else -> day.toString()
        }
        return buildString {
            when (draft.kind) {
                EntryKind.EXPENSE -> {
                    append("spending of $amount")
                    category?.let { append(" on $it") }
                    wallet?.let { append(" from $it") }
                }
                EntryKind.INCOME -> {
                    append("income of $amount")
                    category?.let { append(" ($it)") }
                    wallet?.let { append(" into $it") }
                }
                EntryKind.TRANSFER -> {
                    append("a move of $amount")
                    wallet?.let { append(" from $it") }
                    toWallet?.let { append(" to $it") }
                }
            }
            append(", $dayText")
            if (draft.note.isNotBlank()) append(" (${draft.note})")
        }
    }
}
