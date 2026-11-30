package com.pitakaview.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.pitakaview.app.assistant.LoanDraft
import com.pitakaview.app.assistant.ModelState
import com.pitakaview.app.assistant.Offer
import com.pitakaview.app.assistant.ScreenshotPlans
import com.pitakaview.app.assistant.Tip
import com.pitakaview.app.domain.DarkModePref
import com.pitakaview.app.domain.ThemeId
import com.pitakaview.app.receipts.TestPictures
import com.pitakaview.app.ui.assistant.AssistantContent
import com.pitakaview.app.ui.assistant.ChatLine
import com.pitakaview.app.ui.receipts.ReceiptItem
import com.pitakaview.app.ui.receipts.ReceiptsSection
import com.pitakaview.app.ui.receipts.ScreenshotFillButton
import com.pitakaview.app.ui.theme.FitakaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The pictures on a form, "Fill in from a screenshot", and a loan screenshot answered in the chat (made-up amounts). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h850dp-hdpi")
class ReceiptsScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private fun picture(name: String, w: Int, h: Int) = File(tmp.root, name).apply { writeBytes(TestPictures.png(w, h)) }

    private fun shot(name: String, content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent(content)
        rule.mainClock.advanceTimeBy(1_000)
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/screen_receipts_$name.png")
    }

    @Test
    fun formPartsMangoLight() {
        val items = listOf(
            ReceiptItem("a", picture("a.png", 600, 1300)),
            ReceiptItem("b", picture("b.png", 1300, 600)),
            ReceiptItem("c", File(tmp.root, "gone.jpg")),
        )
        shot("form_parts_mango_light") {
            FitakaTheme(ThemeId.MANGO, DarkModePref.LIGHT) {
                Column(Modifier.fillMaxWidth().background(FitakaTheme.colors.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    ScreenshotFillButton(reading = false, note = ScreenshotPlans.CHECK, onPicked = {})
                    ScreenshotFillButton(reading = true, note = null, onPicked = {})
                    ReceiptsSection(items, problem = null, onPicked = {}, onRemove = {})
                }
            }
        }
    }

    @Test
    fun chatWithALoanScreenshotKapeDark() {
        val shotFile = picture("loan.png", 540, 1200)
        val lines = listOf(
            ChatLine.Owner("A screenshot", shotFile.path),
            ChatLine.Helper(
                ScreenshotPlans.READ,
                offers = listOf(Offer.Loan(LoanDraft(who = "Kasama Lending"), "a loan from Kasama Lending of ₱19,053.24 to pay back, 12 payments of ₱1,587.77 a month, 6 already paid")),
                notes = listOf("Type how much you borrowed: the screen does not show it.", ScreenshotPlans.CHECK),
            ),
        )
        shot("chat_loan_kape_dark") {
            FitakaTheme(ThemeId.KAPE, DarkModePref.DARK) {
                AssistantContent(
                    model = ModelState.Ready, tips = listOf(Tip("Nothing needs your attention right now.")), lines = lines, thinking = false,
                    answeredOnce = true, hasRoom = true, input = TextFieldState(), onSend = {}, onSuggestion = {}, onDownload = {},
                    onOpenOffer = {}, onBack = {},
                )
            }
        }
    }
}
