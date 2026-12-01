package com.pitakaview.app.ui

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.pitakaview.app.data.db.dao.LoanWithPaid
import com.pitakaview.app.data.db.dao.RecentTransaction
import com.pitakaview.app.data.db.entity.BaonEntity
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.data.db.entity.PayScheduleEntity
import com.pitakaview.app.domain.BaonDirection
import com.pitakaview.app.domain.BaonPeriod
import com.pitakaview.app.domain.DarkModePref
import com.pitakaview.app.domain.FontChoice
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.PayFrequency
import com.pitakaview.app.domain.ThemeId
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.ui.calendar.CALENDAR_GRID_TAG
import com.pitakaview.app.ui.calendar.CalendarBuilder
import com.pitakaview.app.ui.calendar.CalendarContent
import com.pitakaview.app.ui.calendar.CalendarKind
import com.pitakaview.app.ui.calendar.CalendarPlans
import com.pitakaview.app.ui.calendar.CalendarUi
import com.pitakaview.app.ui.theme.FitakaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

/** The Calendar tab with a made-up December, through the real builder, on a tall phone-wide screen so all of it shows. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h1900dp-xhdpi")
class CalendarScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private val today = LocalDate.of(2026, 12, 15)
    private val month = YearMonth.of(2026, 12)
    private val longAgo = Instant.parse("2026-01-01T00:00:00Z")

    private fun row(id: Long, purpose: TxPurpose, day: Int, centavos: Long, category: String?, note: String? = null, to: String? = null) =
        RecentTransaction(id, purpose, centavos, LocalDate.of(2026, 12, day), note, category, if (purpose == TxPurpose.INCOME) null else "Cash", to)

    private fun ui(kinds: Set<CalendarKind> = emptySet()): CalendarUi {
        val rows = listOf(
            row(9, TxPurpose.EXPENSE, 15, 15_000, "Food", "Lugaw"),
            row(8, TxPurpose.EXPENSE, 15, 4_500, "Transport", "Jeep"),
            row(7, TxPurpose.TRANSFER, 14, 200_000, null, to = "GCash"),
            row(6, TxPurpose.SAVINGS_DEPOSIT, 12, 100_000, null, to = "MariBank"),
            row(5, TxPurpose.INCOME, 1, 2_000_000, "Salary"),
            row(4, TxPurpose.LOAN_PAYMENT, 10, 450_000, null),
            row(3, TxPurpose.EXPENSE, 3, 89_900, "Groceries"),
        )
        val plans = CalendarPlans(
            schedules = listOf(
                PayScheduleEntity(id = 1, name = "Sahod", expectedAmountCentavos = 2_000_000, walletId = 1, categoryId = 1, frequency = PayFrequency.SEMI_MONTHLY, createdAt = longAgo),
            ),
            openLoans = listOf(
                LoanWithPaid(
                    LoanEntity(
                        id = 2, direction = LoanDirection.I_OWE, counterparty = "GLoan", principalCentavos = 1_800_000, totalPayableCentavos = 1_800_000,
                        startDate = LocalDate.of(2026, 10, 15), dueDate = LocalDate.of(2026, 11, 15), installmentCentavos = 450_000, dueDayOfMonth = 15, createdAt = longAgo,
                    ),
                    paidCentavos = 450_000,
                ),
                LoanWithPaid(
                    LoanEntity(
                        id = 3, direction = LoanDirection.OWED_TO_ME, counterparty = "Ben", principalCentavos = 300_000, totalPayableCentavos = 300_000,
                        startDate = LocalDate.of(2026, 12, 1), dueDate = LocalDate.of(2026, 12, 24), createdAt = longAgo,
                    ),
                    paidCentavos = 0,
                ),
            ),
            baons = listOf(BaonEntity(id = 4, name = "Baon ni Ana", direction = BaonDirection.GIVE, amountCentavos = 50_000, period = BaonPeriod.WEEKLY, startDate = LocalDate.of(2026, 11, 2), createdAt = longAgo)),
        )
        val whole = CalendarBuilder.build(month, today, rows, CalendarBuilder.comingUp(month, today, ZoneOffset.UTC, plans))
        return CalendarUi(CalendarBuilder.filter(whole, kinds), today, kinds)
    }

    private fun shot(name: String, theme: ThemeId, mode: DarkModePref, font: FontChoice = FontChoice.SYSTEM, kinds: Set<CalendarKind> = emptySet()) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FitakaTheme(theme, mode, font = font) {
                CalendarContent(
                    ui(kinds), today, {}, {}, {}, onPick = {}, onToggle = {}, onShowAll = {}, onOpenEntry = {}, onOpenLink = {},
                    firstDayOfWeek = DayOfWeek.SUNDAY,
                )
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/screen_calendar_$name.png")
    }

    @Test fun mangoLight() = shot("mango_light", ThemeId.MANGO, DarkModePref.LIGHT)

    @Test fun dagatDark() = shot("dagat_dark", ThemeId.DAGAT, DarkModePref.DARK)

    @Test fun filteredToGastosInShantell() = shot("gastos_shantell", ThemeId.UBE, DarkModePref.LIGHT, FontChoice.SHANTELL, setOf(CalendarKind.GASTOS))

    /** The month alone, on the densest screen, to look at the marks under each day up close. */
    private fun grid(name: String, theme: ThemeId, mode: DarkModePref) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FitakaTheme(theme, mode) {
                CalendarContent(
                    ui(), today, {}, {}, {}, onPick = {}, onToggle = {}, onShowAll = {}, onOpenEntry = {}, onOpenLink = {},
                    firstDayOfWeek = DayOfWeek.SUNDAY,
                )
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNode(hasTestTag(CALENDAR_GRID_TAG)).captureRoboImage("build/outputs/roborazzi/screen_calendar_marks_$name.png")
    }

    @Test @Config(qualifiers = "w390dp-h1900dp-xxxhdpi")
    fun marksUpCloseLight() = grid("light", ThemeId.MANGO, DarkModePref.LIGHT)

    @Test @Config(qualifiers = "w390dp-h1900dp-xxxhdpi")
    fun marksUpCloseDark() = grid("dark", ThemeId.DAGAT, DarkModePref.DARK)
}
