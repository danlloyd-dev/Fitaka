package com.pitakaview.app.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.domain.DarkModePref
import com.pitakaview.app.domain.EntryKind
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.LoanPlan
import com.pitakaview.app.domain.MonthlyBills
import com.pitakaview.app.domain.ThemeId
import com.pitakaview.app.domain.TransferFee
import com.pitakaview.app.domain.WalletType
import com.pitakaview.app.ui.entry.EntryEditorContent
import com.pitakaview.app.ui.entry.EntryEditorUi
import com.pitakaview.app.ui.sections.MoveEditorContent
import com.pitakaview.app.ui.sections.MoveEditorUi
import com.pitakaview.app.ui.sections.MoveText
import com.pitakaview.app.ui.theme.FitakaTheme
import com.pitakaview.app.ui.utang.LoanEditorContent
import com.pitakaview.app.ui.utang.LoanEditorUi
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate

/**
 * The three forms changed on 2026-12-03 (made-up amounts), on a tall screen so all of each shows: baon received with
 * "Taken from" and a fee, a transfer with a fee, and a loan as bills of a different amount each month.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h1500dp-hdpi")
class TakenFromFeeAndBillsScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private val today = LocalDate.of(2026, 12, 3)
    private val t0 = Instant.parse("2026-12-01T00:00:00Z")
    private val wallets = listOf(
        WalletEntity(id = 1, name = "Cash", type = WalletType.CASH, createdAt = t0),
        WalletEntity(id = 2, name = "MariBank", type = WalletType.BANK, createdAt = t0),
        WalletEntity(id = 3, name = "GCash", type = WalletType.E_WALLET, createdAt = t0),
    )

    private fun shot(name: String, theme: ThemeId, mode: DarkModePref, content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent { FitakaTheme(theme, mode) { content() } }
        rule.mainClock.advanceTimeBy(1_000)
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/screen_$name.png")
    }

    @Composable
    private fun BaonReceived(sourceId: Long?) {
        val source = wallets.firstOrNull { it.id == sourceId }?.name
        MoveEditorContent(
            ui = MoveEditorUi(
                title = "Baon received", subtitle = "My baon", walletLabel = "Received in", wallets = wallets, walletId = 1,
                date = today, today = today, isEdit = false,
                showSource = true, sourceWalletId = sourceId, sourceHint = MoveText.baonSource(source, "Cash"),
                feeHint = if (source != null && source != "Cash") TransferFee.hint(source) else null,
            ),
            amount = TextFieldState("3000"), note = TextFieldState(), fee = TextFieldState("15"),
            onWallet = {}, onDate = {}, onSave = {}, onDelete = {}, onBack = {},
        )
    }

    @Test fun baonTakenFromAWalletMangoLight() = shot("baon_taken_from_mango_light", ThemeId.MANGO, DarkModePref.LIGHT) { BaonReceived(2) }

    @Test fun baonFromNoWalletDagatDark() = shot("baon_no_wallet_dagat_dark", ThemeId.DAGAT, DarkModePref.DARK) { BaonReceived(null) }

    @Test
    fun transferWithAFeeMangoLight() = shot("transfer_fee_mango_light", ThemeId.MANGO, DarkModePref.LIGHT) {
        EntryEditorContent(
            ui = EntryEditorUi(
                isEdit = false, kind = EntryKind.TRANSFER, categories = emptyList(), wallets = wallets, categoryId = null,
                fromWalletId = 2, toWalletId = 3, date = today, today = today,
            ),
            amount = TextFieldState("1000"), note = TextFieldState(), fee = TextFieldState("15"),
            onKind = {}, onCategory = {}, onFromWallet = {}, onToWallet = {}, onDate = {}, onSave = {}, onDelete = {}, onBack = {}, onOpenWallets = {},
        )
    }

    @Composable
    private fun Bills() {
        val amounts = listOf("4100", "2000", "900")
        val first = LocalDate.of(2026, 12, 15)
        LoanEditorContent(
            ui = LoanEditorUi(
                isEdit = false, direction = LoanDirection.I_OWE, startDate = today, plan = LoanPlan.EACH_MONTH,
                dueDate = first, wallets = wallets, walletId = null, moneyChosen = false, today = today,
                billsNote = MonthlyBills.describe(amounts), monthLabels = MonthlyBills.boxLabels(first, amounts.size),
            ),
            who = TextFieldState("SPayLater"), amount = TextFieldState(), total = TextFieldState(), installment = TextFieldState(),
            note = TextFieldState(), months = TextFieldState("3"), monthAmounts = amounts.map { TextFieldState(it) },
            onDirection = {}, onStartDate = {}, onPlan = {}, onDueDate = {}, onMoney = {}, onSave = {},
            onToggleSettled = {}, onDelete = {}, onBack = {},
        )
    }

    @Test fun billsDifferentEachMonthMangoLight() = shot("bills_each_month_mango_light", ThemeId.MANGO, DarkModePref.LIGHT) { Bills() }

    @Test fun billsDifferentEachMonthKapeDark() = shot("bills_each_month_kape_dark", ThemeId.KAPE, DarkModePref.DARK) { Bills() }
}
