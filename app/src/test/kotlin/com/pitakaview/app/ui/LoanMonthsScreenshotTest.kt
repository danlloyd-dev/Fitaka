package com.pitakaview.app.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.pitakaview.app.domain.DarkModePref
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.LoanPlan
import com.pitakaview.app.domain.ThemeId
import com.pitakaview.app.ui.theme.FitakaTheme
import com.pitakaview.app.ui.utang.LoanEditorContent
import com.pitakaview.app.ui.utang.LoanEditorUi
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** The loan form with the months box filled in (made-up amounts), on a tall screen so all of it shows. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h1700dp-hdpi")
class LoanMonthsScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private fun shot(name: String, theme: ThemeId, mode: DarkModePref) {
        val today = LocalDate.of(2026, 11, 30)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FitakaTheme(theme, mode) {
                LoanEditorContent(
                    ui = LoanEditorUi(
                        isEdit = false, direction = LoanDirection.I_OWE, startDate = today, plan = LoanPlan.MONTHLY,
                        dueDate = today.plusDays(15), wallets = emptyList(), walletId = null, moneyChosen = true, today = today,
                        monthsNote = "3 payments of ₱3,333.33, the last one ₱3,333.34.",
                    ),
                    who = TextFieldState("Pag-IBIG"), amount = TextFieldState("10000"), total = TextFieldState(),
                    installment = TextFieldState("3333.33"), note = TextFieldState(), months = TextFieldState("3"),
                    onDirection = {}, onStartDate = {}, onPlan = {}, onDueDate = {}, onMoney = {}, onSave = {},
                    onToggleSettled = {}, onDelete = {}, onBack = {},
                )
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/screen_loan_months_$name.png")
    }

    @Test fun mangoLight() = shot("mango_light", ThemeId.MANGO, DarkModePref.LIGHT)

    @Test fun dagatDark() = shot("dagat_dark", ThemeId.DAGAT, DarkModePref.DARK)
}
