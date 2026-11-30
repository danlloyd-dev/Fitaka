package com.pitakaview.app.domain

/**
 * The sums behind the loan form's "How many months" box (the owner's request, 2026-11-30): type how many
 * months and either the total or each payment, and the other is worked out. Nothing about months is stored:
 * a loan keeps its total and each payment, and the months are worked out from them again when it is opened.
 * Twice a month makes two payments a month.
 */
object LoanInstallments {
    /** The most months the box takes (50 years): anything longer is a typing slip. */
    const val MOST_MONTHS = 600

    fun paymentsPerMonth(plan: LoanPlan): Int = if (plan == LoanPlan.TWICE_A_MONTH) 2 else 1

    /** How many payments [months] months make. */
    fun payments(months: Int, plan: LoanPlan): Int = months * paymentsPerMonth(plan)

    /**
     * Each payment for [totalCentavos] over [months]: rounded to the NEAREST centavo, the way lenders do, and the
     * last payment takes the difference (LoanMath.nextDue asks for all that is left then).
     * ₱10,000.00 over 3 months is ₱3,333.33 a month and ₱3,333.34 the last month.
     */
    fun eachPayment(totalCentavos: Long, months: Int, plan: LoanPlan): Long {
        val n = payments(months, plan).toLong()
        return (totalCentavos + n / 2) / n
    }

    /** The total of [months] months of [eachCentavos]. */
    fun total(eachCentavos: Long, months: Int, plan: LoanPlan): Long = eachCentavos * payments(months, plan)

    /** How many whole months [totalCentavos] takes at [eachCentavos] a payment (the last payment taking the rounding). */
    fun months(totalCentavos: Long, eachCentavos: Long, plan: LoanPlan): Int {
        val payments = LoanMath.installmentCount(totalCentavos, eachCentavos)
        val perMonth = paymentsPerMonth(plan)
        return ((payments + perMonth - 1) / perMonth).toInt()
    }

    /** The last payment when [totalCentavos] is paid [eachCentavos] at a time: what is left after the others. */
    fun lastPayment(totalCentavos: Long, eachCentavos: Long): Long =
        totalCentavos - (LoanMath.installmentCount(totalCentavos, eachCentavos) - 1) * eachCentavos

    /** The months typed, or null unless it is a whole number from 1 to [MOST_MONTHS]. */
    fun readMonths(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 1..MOST_MONTHS }

    /**
     * What the months box says under itself: "12 payments of ₱3,333.34, the last one ₱3,333.26." Null until the
     * total and each payment are both known.
     */
    fun describe(totalCentavos: Long?, eachCentavos: Long?, plan: LoanPlan): String? {
        if (totalCentavos == null || eachCentavos == null || eachCentavos <= 0) return null
        val count = LoanMath.installmentCount(totalCentavos, eachCentavos)
        if (count <= 1L) return "1 payment of ${Peso.format(totalCentavos)}."
        val last = lastPayment(totalCentavos, eachCentavos)
        return if (last == eachCentavos) "$count payments of ${Peso.format(eachCentavos)}."
        else "$count payments of ${Peso.format(eachCentavos)}, the last one ${Peso.format(last)}."
    }
}
