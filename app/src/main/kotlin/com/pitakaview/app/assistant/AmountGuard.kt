package com.pitakaview.app.assistant

import java.math.BigDecimal

/**
 * Keeps made-up amounts out of the chat. The model only words an answer; every amount it may show must be
 * one Fitaka worked out this turn (or one the owner typed), or the sum or difference of two of them
 * ("₱500 more than last month"). Anything else means the model did its own sums or misread a number,
 * and the answer is replaced with Fitaka's own words.
 */
object AmountGuard {
    /**
     * Peso amounts in [text]: a number after ₱, P, PHP or Php ("₱1,250.50", "P150", "PHP 2,000"), or
     * before "pesos" / "piso". Bare numbers are left alone: they are days, counts and dates.
     */
    private val AMOUNT = Regex(
        """(?:(?<![A-Za-z])(?:₱|PHP|Php|php|P)\s?(-?\d[\d,]*(?:\.\d{1,2})?))|(?:(-?\d[\d,]*(?:\.\d{1,2})?)\s?(?:pesos?|piso)\b)""",
    )

    /** The amounts in [text], in centavos (always positive: "−₱20.50" is 2050). */
    fun find(text: String): List<Long> = AMOUNT.findAll(text).mapNotNull { m ->
        val digits = (m.groups[1] ?: m.groups[2])?.value?.replace(",", "")?.removePrefix("-") ?: return@mapNotNull null
        runCatching { BigDecimal(digits).movePointRight(2).longValueExact() }.getOrNull()
    }.toList()

    /** Every amount allowed: [known] themselves and the sum and difference of any two (a few hundred at most). */
    fun allowed(known: Collection<Long>): Set<Long> {
        val base = known.map { kotlin.math.abs(it) }.toSet()
        val list = base.toList()
        return buildSet {
            addAll(base)
            for (i in list.indices) for (j in i + 1 until list.size) {
                add(list[i] + list[j])
                add(kotlin.math.abs(list[i] - list[j]))
            }
        }
    }

    /** The amounts in [text] that are not in [allowed]; empty means the answer is safe to show. */
    fun unknown(text: String, allowed: Set<Long>): List<Long> = find(text).filter { it !in allowed }
}
