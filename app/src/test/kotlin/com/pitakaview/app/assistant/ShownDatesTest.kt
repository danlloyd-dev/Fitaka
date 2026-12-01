package com.pitakaview.app.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** Dates as Philippine apps show them, read by Fitaka (the model only copies them). Today is 2026-12-01. */
class ShownDatesTest {
    private val today = LocalDate.of(2026, 12, 1)
    private fun read(text: String, near: LocalDate = today) = ShownDates.parse(text, near)

    @Test
    fun theWaysAppsWriteADay() {
        val dec15 = ShownDate(LocalDate.of(2026, 12, 15))
        for (text in listOf("2026-12-15", "2026/12/15", "Dec 15, 2026", "December 15 2026", "15 Dec 2026", "15-Dec-2026", "Mon, Dec 15, 2026", "Dec. 15, 2026", "12/15/2026", "15/12/2026", "15/12/26")) {
            assertEquals(text, dec15, read(text))
        }
        assertEquals("an ISO date with a time after it", dec15, read("2026-12-15T08:00:00"))
    }

    @Test
    fun aDayWithNoYearIsTheNearestOne() {
        assertEquals(LocalDate.of(2026, 12, 15), read("Dec 15")?.date)
        assertEquals("early next year, not eleven months back", LocalDate.of(2027, 1, 5), read("Jan 5")?.date)
        assertEquals("late last year", LocalDate.of(2025, 11, 30), read("Nov 30", near = LocalDate.of(2026, 1, 3))?.date)
        assertEquals(LocalDate.of(2027, 1, 15), read("01/15", near = LocalDate.of(2026, 12, 15))?.date)
    }

    @Test
    fun numbersThatCouldBeEitherWayAreReadMonthFirstAndMarkedUnsure() {
        assertEquals(ShownDate(LocalDate.of(2026, 3, 4), unsure = true), read("03/04/2026"))
        assertEquals("the same either way", ShownDate(LocalDate.of(2026, 5, 5)), read("05/05/2026"))
    }

    @Test
    fun nonsenseIsNoDate() {
        assertNull(read(""))
        assertNull(read("soon"))
        assertNull(read("Feb 30, 2026"))
        assertNull(read("13/13/2026"))
    }
}
