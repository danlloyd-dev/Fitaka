package com.pitakaview.app.assistant

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * A stretch of days the assistant asks about, worked out by Fitaka, not by the model. A small model is
 * poor at calendar sums ("last month" on 1 March), so the tools take a name for the period and this
 * turns it into dates. Weeks start on Monday.
 */
data class AskPeriod(val start: LocalDate, val end: LocalDate, val label: String) {

    /** The stretch of the same length just before this one, for "more or less than before". */
    fun before(): AskPeriod {
        // A whole month compares with the whole month before it, whatever their lengths.
        if (start.dayOfMonth == 1 && end == YearMonth.from(start).atEndOfMonth()) {
            val month = YearMonth.from(start).minusMonths(1)
            return AskPeriod(month.atDay(1), month.atEndOfMonth(), monthLabel(month))
        }
        val days = end.toEpochDay() - start.toEpochDay() + 1
        val newEnd = start.minusDays(1)
        return AskPeriod(newEnd.minusDays(days - 1), newEnd, "the $days days before")
    }

    companion object {
        /** The names the tools offer, in the order the model is shown them. */
        val NAMES = listOf(
            "today", "yesterday", "this_week", "last_week", "this_month", "last_month",
            "last_7_days", "last_30_days", "this_year", "last_year", "all_time",
        )

        /** Fitaka's first day of anything: no entry can be older than this. */
        private val EARLIEST: LocalDate = LocalDate.of(2000, 1, 1)

        /**
         * Reads [name] (one of [NAMES], or a month as "2026-10"). [from] and [to] (ISO dates) win when
         * both are given. Null when nothing readable was given; the caller then uses [default].
         */
        fun read(name: String?, from: String?, to: String?, today: LocalDate): AskPeriod? {
            val start = from?.let(::isoDate)
            val end = to?.let(::isoDate)
            if (start != null && end != null) {
                val (a, b) = if (start <= end) start to end else end to start
                return AskPeriod(a, b, "${day(a)} to ${day(b)}")
            }
            val key = name?.trim()?.lowercase(Locale.ROOT)?.replace(' ', '_')?.replace('-', '_') ?: return null
            Regex("""(\d{4})_(\d{1,2})""").matchEntire(key)?.let { m ->
                val month = runCatching { YearMonth.of(m.groupValues[1].toInt(), m.groupValues[2].toInt()) }.getOrNull() ?: return null
                return AskPeriod(month.atDay(1), month.atEndOfMonth(), monthLabel(month))
            }
            val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            val thisMonth = YearMonth.from(today)
            return when (key) {
                "today" -> AskPeriod(today, today, "today")
                "yesterday" -> today.minusDays(1).let { AskPeriod(it, it, "yesterday") }
                "this_week" -> AskPeriod(monday, today, "this week")
                "last_week" -> AskPeriod(monday.minusDays(7), monday.minusDays(1), "last week")
                "this_month" -> AskPeriod(thisMonth.atDay(1), thisMonth.atEndOfMonth(), "this month (${monthLabel(thisMonth)})")
                "last_month" -> thisMonth.minusMonths(1).let { AskPeriod(it.atDay(1), it.atEndOfMonth(), "last month (${monthLabel(it)})") }
                "last_7_days" -> AskPeriod(today.minusDays(6), today, "the last 7 days")
                "last_30_days" -> AskPeriod(today.minusDays(29), today, "the last 30 days")
                "this_year" -> AskPeriod(today.withDayOfYear(1), today, "this year")
                "last_year" -> today.minusYears(1).let { AskPeriod(it.withDayOfYear(1), it.withDayOfYear(it.lengthOfYear()), "last year (${it.year})") }
                "all_time" -> AskPeriod(EARLIEST, today, "since you started")
                else -> null
            }
        }

        /** What a tool uses when the model named no period: this month, the usual meaning of "how much did I spend". */
        fun default(today: LocalDate): AskPeriod = requireNotNull(read("this_month", null, null, today))

        private fun isoDate(text: String): LocalDate? = runCatching { LocalDate.parse(text.trim()) }.getOrNull()

        private val MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
        private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
        fun monthLabel(month: YearMonth): String = month.format(MONTH)
        fun day(date: LocalDate): String = date.format(DAY)
    }
}
