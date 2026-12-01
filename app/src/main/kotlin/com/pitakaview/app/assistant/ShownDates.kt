package com.pitakaview.app.assistant

import java.time.DateTimeException
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** A date read off a screen, and whether it could have been another day ("03/04/2026": March 4 or April 3). */
data class ShownDate(val date: LocalDate, val unsure: Boolean = false)

/**
 * Reads a date as a Philippine app shows it, so the model only copies the screen and never works a date out itself
 * (owner, 2026-12-01: "wrong or missing values" on loan and pay-later screens). "2026-12-15", "Dec 15, 2026",
 * "15 December 2026", "Mon, Dec 15", "12/15/2026", "15/12/26", "Dec 15" with no year. A missing year is the one that
 * puts the date nearest to [near] (today, or the row before in a schedule, so a list from December into January reads
 * right). Numbers that could be day-month or month-month (both 12 or less) are read month first, as Philippine apps
 * mostly show them, and marked unsure.
 */
object ShownDates {
    private val iso = Regex("""^\s*(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})""")
    private val numeric = Regex("""(?<!\d)(\d{1,2})[-/.](\d{1,2})(?:[-/.](\d{2}|\d{4}))?(?!\d)""")
    private val monthWord = Regex("""(?i)\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?""")
    private val number = Regex("""\d+""")
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    fun parse(text: String, near: LocalDate): ShownDate? {
        val t = text.trim()
        if (t.isEmpty()) return null
        iso.find(t)?.let { m ->
            val (y, mo, d) = m.destructured
            return make(y.toInt(), mo.toInt(), d.toInt())?.let { ShownDate(it) }
        }
        monthWord.find(t)?.let { m ->
            val month = months.indexOf(m.groupValues[1].lowercase()) + 1
            val rest = t.removeRange(m.range)
            val numbers = number.findAll(rest).map { it.value }.toList()
            val day = numbers.firstOrNull { it.length <= 2 && it.toInt() in 1..31 }?.toInt() ?: return null
            val year = numbers.firstOrNull { it.length == 4 }?.toInt()
                ?: numbers.drop(numbers.indexOf(day.toString()) + 1).firstOrNull { it.length == 2 }?.let { 2000 + it.toInt() }
            val date = if (year != null) make(year, month, day) else nearest(month, day, near)
            return date?.let { ShownDate(it) }
        }
        numeric.find(t)?.let { m ->
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toInt()
            val y = m.groupValues[3].takeIf { it.isNotEmpty() }?.toInt()?.let { if (it < 100) 2000 + it else it }
            val (month, day, unsure) = when {
                a > 12 && b <= 12 -> Triple(b, a, false)
                b > 12 && a <= 12 -> Triple(a, b, false)
                a <= 12 && b <= 12 -> Triple(a, b, a != b)
                else -> return null
            }
            val date = if (y != null) make(y, month, day) else nearest(month, day, near)
            return date?.let { ShownDate(it, unsure) }
        }
        return null
    }

    private fun make(year: Int, month: Int, day: Int): LocalDate? =
        try {
            LocalDate.of(year, month, day)
        } catch (e: DateTimeException) {
            null
        }

    /** [month]/[day] in the year that puts it nearest to [near]. */
    private fun nearest(month: Int, day: Int, near: LocalDate): LocalDate? =
        (near.year - 1..near.year + 1).mapNotNull { make(it, month, day) }.minByOrNull { abs(ChronoUnit.DAYS.between(near, it)) }
}
