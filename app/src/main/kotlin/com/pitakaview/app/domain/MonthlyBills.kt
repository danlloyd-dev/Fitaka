package com.pitakaview.app.domain

import com.pitakaview.app.data.db.entity.LoanEntity
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Bills of a different amount each month, typed in by hand (the owner, 2026-12-03: on SPayLater "the pay is not
 * fixed per month. its not divided on the total pay. each month has unique pay"). The owner's pick: one bill per
 * month. Each month is saved as a bill of its own, with its own amount and due day, named the way a bill read from a
 * screenshot is named (so the same bill read later is known again) and grouped under one platform on Utang. The
 * calendar, the reminders and the kinsenas card already know a bill with one due date; nothing new is stored.
 */
object MonthlyBills {
    /** Two years of months: as long as a pay-later plan runs. */
    const val MOST_MONTHS = 24

    const val MONTHS_LABEL = "How many months"
    const val MONTHS_HINT = "Each month becomes its own bill, with its own amount."
    const val MONTHS_PROBLEM = "Type the months, from 1 to $MOST_MONTHS"
    const val AMOUNT_PROBLEM = "Enter this month's amount"

    private val nameDay = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)
    private val boxDay = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)

    /** "SPayLater bill due Dec 5": each month's bill has a name of its own, so the same bill is known again. */
    fun name(service: String, due: LocalDate?): String = if (due == null) "$service bill" else "$service bill due ${nameDay.format(due)}"

    /** The months typed, or null unless a whole number from 1 to [MOST_MONTHS]. */
    fun months(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 1..MOST_MONTHS }

    /** The day each bill is due: [first], then the same day of every month after (the last day of a shorter month). */
    fun dueDates(first: LocalDate, months: Int): List<LocalDate> = (0 until months).map { first.plusMonths(it.toLong()) }

    /** What each month's amount box is called: its due day once the first is picked, its place in the row before. */
    fun boxLabels(first: LocalDate?, months: Int): List<String> =
        if (first == null) (1..months).map { "Month $it" } else dueDates(first, months).map { "Due ${boxDay.format(it)}" }

    /** Each box in centavos, null for one that is empty or not an amount above zero. */
    fun amounts(texts: List<String>): List<Long?> = texts.map { text -> Peso.parse(text)?.takeIf { it > 0 } }

    /** Which boxes (counted from 0) still need an amount. */
    fun missing(texts: List<String>): Set<Int> = amounts(texts).mapIndexedNotNull { i, cents -> i.takeIf { cents == null } }.toSet()

    fun problems(form: LoanForm): Set<LoanProblem> = buildSet {
        if (form.who.isBlank()) add(LoanProblem.WHO)
        if (form.dueDate == null) add(LoanProblem.DUE_DATE)
        val months = months(form.monthsText)
        if (months == null) {
            add(LoanProblem.MONTHS)
        } else if (form.monthAmountTexts.size != months || missing(form.monthAmountTexts).isNotEmpty()) {
            add(LoanProblem.MONTH_AMOUNTS)
        }
    }

    /**
     * One bill per month, the first due on the form's date. Call only when [problems] is empty. The owner owes each
     * one; nothing was paid on it before; no money came into a wallet (it went to the purchases).
     */
    fun bills(form: LoanForm, now: Instant): List<LoanEntity> {
        val first = requireNotNull(form.dueDate) { "The first due date must be checked with problems() first" }
        val amounts = amounts(form.monthAmountTexts).map { requireNotNull(it) { "Each month's amount must be checked with problems() first" } }
        val service = form.who.trim()
        return dueDates(first, amounts.size).mapIndexed { i, due ->
            LoanEntity(
                direction = LoanDirection.I_OWE, counterparty = name(service, due),
                principalCentavos = amounts[i], totalPayableCentavos = amounts[i],
                startDate = form.startDate, dueDate = due, note = form.note.trim().ifEmpty { null }, remind = form.remind, createdAt = now,
            )
        }
    }

    /** "3 bills, ₱7,000.00 in all." once every month has its amount; null before that. */
    fun describe(texts: List<String>): String? {
        val amounts = amounts(texts)
        if (amounts.isEmpty() || amounts.any { it == null }) return null
        val count = if (amounts.size == 1) "1 bill" else "${amounts.size} bills"
        return "$count, ${Peso.format(amounts.sumOf { it ?: 0 })} in all."
    }
}
