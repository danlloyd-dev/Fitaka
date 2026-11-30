package com.pitakaview.app.ui

import com.pitakaview.app.assistant.Offer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.pitakaview.app.assistant.DraftOffer
import com.pitakaview.app.assistant.EntryDraft
import com.pitakaview.app.assistant.ModelState
import com.pitakaview.app.assistant.Tip
import com.pitakaview.app.data.db.dao.WalletWithBalance
import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.domain.DarkModePref
import com.pitakaview.app.domain.ThemeId
import com.pitakaview.app.domain.WalletType
import com.pitakaview.app.ui.assistant.AssistantCard
import com.pitakaview.app.ui.assistant.AssistantContent
import com.pitakaview.app.ui.assistant.AssistantSettingsUi
import com.pitakaview.app.ui.assistant.ChatLine
import com.pitakaview.app.ui.components.LocalOpenAssistant
import com.pitakaview.app.ui.home.HomeContent
import com.pitakaview.app.ui.home.HomeState
import com.pitakaview.app.ui.onboarding.OnboardingContent
import com.pitakaview.app.ui.theme.FitakaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate

/**
 * The assistant at the size of the owner's phone (made-up amounts): the chat with tips, an answer and a filled-in
 * entry; the chat while its model downloads; its button in Home's header; the Settings card; the welcome's step.
 * The clock is stopped so the mascot's and the buttons' movement cannot keep the picture from being taken.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h850dp-hdpi")
class AssistantScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private val tips = listOf(
        Tip("₱3,000.00 to Ate Liza is due tomorrow."),
        Tip("Food is your biggest spending this month so far, at ₱1,250.50."),
    )
    private val chat = listOf(
        ChatLine.Owner("How much did I spend this month?"),
        ChatLine.Helper("You spent ₱1,400.50 this month, ₱900.50 more than October by this day."),
        ChatLine.Owner("Spent 150 on jeep from GCash"),
        ChatLine.Helper(
            "I filled in ₱150.00 for the jeep. Check it and tap Save.",
            offers = listOf(Offer.Entry(EntryDraft(amountCentavos = 15_000), "spending of ₱150.00 on Transport from GCash, today (jeep)")),
        ),
        ChatLine.Owner("Magkano laman ng wallets ko?"),
        ChatLine.Helper("You have ₱17,999.50 in all: Cash ₱3,249.50, GCash ₱14,750.00.", ownWords = true),
    )

    private fun shot(name: String, content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent(content)
        rule.mainClock.advanceTimeBy(1_000)
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/screen_assistant_$name.png")
    }

    @Composable
    private fun Chat(model: ModelState, lines: List<ChatLine>, thinking: Boolean = false) = AssistantContent(
        model = model, tips = tips, lines = lines, thinking = thinking, answeredOnce = lines.isNotEmpty(), hasRoom = true,
        input = TextFieldState(), onSend = {}, onSuggestion = {}, onDownload = {}, onOpenOffer = {}, onBack = {},
    )

    @Test fun chatMangoLight() = shot("chat_mango_light") { FitakaTheme(ThemeId.MANGO, DarkModePref.LIGHT) { Chat(ModelState.Ready, chat) } }

    @Test fun chatKapeDark() = shot("chat_kape_dark") { FitakaTheme(ThemeId.KAPE, DarkModePref.DARK) { Chat(ModelState.Ready, chat.take(4)) } }

    @Test fun readyWithSuggestions() = shot("ready_ube_light") { FitakaTheme(ThemeId.UBE, DarkModePref.LIGHT) { Chat(ModelState.Ready, emptyList()) } }

    @Test fun thinkingFirstTime() = shot("thinking_mango_light") {
        FitakaTheme(ThemeId.MANGO, DarkModePref.LIGHT) {
            AssistantContent(
                ModelState.Ready, tips, listOf(ChatLine.Owner("What is due this week?")), thinking = true, answeredOnce = false, hasRoom = true,
                input = TextFieldState(), onSend = {}, onSuggestion = {}, onDownload = {}, onOpenOffer = {}, onBack = {},
            )
        }
    }

    @Test fun downloadingUbeDark() = shot("downloading_ube_dark") {
        FitakaTheme(ThemeId.UBE, DarkModePref.DARK) { Chat(ModelState.Downloading(1_830_000_000, 3_659_530_240), emptyList()) }
    }

    @Test fun homeHeaderWithTheButton() = shot("home_header_mango_light") {
        FitakaTheme(ThemeId.MANGO, DarkModePref.LIGHT) {
            CompositionLocalProvider(LocalOpenAssistant provides {}) {
                HomeContent(
                    HomeState(wallets = listOf(WalletWithBalance(WalletEntity(id = 1, name = "Cash", type = WalletType.CASH, createdAt = Instant.EPOCH), 85_000))),
                    LocalDate.of(2026, 11, 30), "Magandang umaga!", {}, {}, {},
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h1400dp-hdpi")
    fun settingsCardStates() = shot("settings_cards_mango_light") {
        FitakaTheme(ThemeId.MANGO, DarkModePref.LIGHT) {
            Column(Modifier.fillMaxWidth().background(FitakaTheme.colors.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                AssistantCard(AssistantSettingsUi(on = false), {}, {}, {})
                AssistantCard(AssistantSettingsUi(on = true, model = ModelState.Downloading(900_000_000, 3_659_530_240)), {}, {}, {})
                AssistantCard(AssistantSettingsUi(on = true, model = ModelState.Ready), {}, {}, {})
                AssistantCard(AssistantSettingsUi(on = true, model = ModelState.Failed("The download stopped. Try again.")), {}, {}, {})
            }
        }
    }

    @Test fun welcomeStep() = shot("welcome_step_mango_light") {
        FitakaTheme(ThemeId.MANGO, DarkModePref.LIGHT) {
            OnboardingContent(
                page = 2, cash = TextFieldState(), amounts = emptyMap(), picked = emptySet(), problems = emptySet(),
                onToggle = {}, onNext = {}, onBack = {}, onFinish = {}, onSkip = {},
            )
        }
    }
}
