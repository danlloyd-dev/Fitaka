package com.pitakaview.app.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.pitakaview.app.data.db.dao.LoanWithPaid
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.data.db.entity.LoanGroupEntity
import com.pitakaview.app.domain.DarkModePref
import com.pitakaview.app.domain.GroupColor
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.LoanPlan
import com.pitakaview.app.domain.ThemeId
import com.pitakaview.app.ui.theme.FitakaTheme
import com.pitakaview.app.ui.utang.LoanEditorContent
import com.pitakaview.app.ui.utang.LoanEditorUi
import com.pitakaview.app.ui.utang.UtangContent
import com.pitakaview.app.ui.utang.UtangUiBuilder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate

/** Utang with loans grouped by platform (made-up loans), folded and unfolded, and the loan form's platform box. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h1800dp-xhdpi")
class LoanGroupsScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private val today = LocalDate.of(2026, 12, 1)
    private val longAgo = Instant.parse("2026-01-01T00:00:00Z")

    private fun loan(id: Long, who: String, total: Long, dueDay: Int, group: Long?, paid: Long = 0, start: Int = 10) = LoanWithPaid(
        LoanEntity(
            id = id, direction = LoanDirection.I_OWE, counterparty = who, principalCentavos = total, totalPayableCentavos = total,
            startDate = LocalDate.of(2026, 10, start), dueDate = LocalDate.of(2026, 11, dueDay), installmentCentavos = total / 4,
            dueDayOfMonth = dueDay, createdAt = longAgo, groupId = group,
        ),
        paid,
    )

    private val loans = listOf(
        loan(1, "GLoan", 1_800_000, 15, group = 1, paid = 450_000, start = 15),
        loan(2, "GLoan", 1_200_000, 20, group = 1, paid = 300_000, start = 20),
        loan(3, "GLoan", 600_000, 28, group = 1, paid = 150_000, start = 28),
        loan(4, "Tala", 500_000, 10, group = 2, paid = 125_000),
        loan(5, "Tita Baby", 300_000, 5, group = null, paid = 75_000),
    )
    private val groups = listOf(
        LoanGroupEntity(1, "GLoan", GroupColor.BLUE.name, longAgo),
        LoanGroupEntity(2, "Tala", GroupColor.PINK.name, longAgo),
    )

    private fun utang(name: String, theme: ThemeId, mode: DarkModePref, open: Set<Long>) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FitakaTheme(theme, mode) {
                UtangContent(UtangUiBuilder.build(loans, today, groups), {}, {}, {}, openGroups = open)
            }
        }
        rule.mainClock.advanceTimeBy(2_000)
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/screen_utang_groups_$name.png")
    }

    @Test fun foldedMangoLight() = utang("folded_light", ThemeId.MANGO, DarkModePref.LIGHT, emptySet())

    @Test fun openMangoLight() = utang("open_light", ThemeId.MANGO, DarkModePref.LIGHT, setOf(1L))

    @Test fun openDagatDark() = utang("open_dark", ThemeId.DAGAT, DarkModePref.DARK, setOf(1L, 2L))

    @Test
    fun theLoanFormsPlatformBox() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FitakaTheme(ThemeId.MANGO, DarkModePref.LIGHT) {
                LoanEditorContent(
                    ui = LoanEditorUi(
                        isEdit = true, direction = LoanDirection.I_OWE, startDate = today, plan = LoanPlan.MONTHLY,
                        dueDate = today.plusDays(14), wallets = emptyList(), walletId = null, moneyChosen = true, today = today,
                    ),
                    who = TextFieldState("GLoan"), amount = TextFieldState("12000"), total = TextFieldState("12000"),
                    installment = TextFieldState("3000"), note = TextFieldState(),
                    onDirection = {}, onStartDate = {}, onPlan = {}, onDueDate = {}, onMoney = {}, onSave = {},
                    onToggleSettled = {}, onDelete = {}, onBack = {},
                    platform = TextFieldState("GLoan"), groupNames = listOf("GLoan", "Tala"),
                )
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/screen_loan_platform.png")
    }
}
