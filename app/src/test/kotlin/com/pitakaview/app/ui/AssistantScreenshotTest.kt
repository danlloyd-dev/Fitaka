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
import com.pitakaview.app.assistant.AssistantText
import com.pitakaview.app.data.prefs.AssistantEngine
import com.pitakaview.app.ui.assistant.AssistantCard
import com.pitakaview.app.ui.assistant.ChatHistoryContent
import com.pitakaview.app.ui.assistant.ChatSummary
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
    private fun Chat(model: ModelState, lines: List<ChatLine>, thinking: Boolean = false, ownerTitle: String? = null) = AssistantContent(
        model = model, tips = tips, lines = lines, thinking = thinking, answeredOnce = lines.isNotEmpty(), hasRoom = true,
        input = TextFieldState(), onSend = {}, onSuggestion = {}, onDownload = {}, onOpenOffer = {}, onBack = {},
        subtitle = AssistantText.SUBTITLE_ONLINE, onHistory = {}, onNewChat = if (lines.isEmpty()) null else ({}),
        ownerTitle = ownerTitle,
    )

    @Test fun chatMangoLight() = shot("chat_mango_light") { FitakaTheme(ThemeId.MANGO, DarkModePref.LIGHT) { Chat(ModelState.Ready, chat) } }

    @Test fun chatKapeDark() = shot("chat_kape_dark") { FitakaTheme(ThemeId.KAPE, DarkModePref.DARK) { Chat(ModelState.Ready, chat.take(4)) } }

    @Test fun readyWithSuggestions() = shot("ready_ube_light") { FitakaTheme(ThemeId.UBE, DarkModePref.LIGHT) { Chat(ModelState.Ready, emptyList()) } }

    /** Pennington greets the owner by title once their gender is set (owner, 2026-11-30). */
    @Test fun readyGreetsMadam() = shot("ready_madam_ube_light") {
        FitakaTheme(ThemeId.UBE, DarkModePref.LIGHT) { Chat(ModelState.Ready, emptyList(), ownerTitle = "Madam") }
    }

    /** A card whose form was checked and saved says so where its button was (owner, 2026-11-30). */
    @Test
    @Config(qualifiers = "w390dp-h1100dp-hdpi")
    fun savedCard() = shot("saved_card_mango_light") {
        FitakaTheme(ThemeId.MANGO, DarkModePref.LIGHT) {
            Chat(
                ModelState.Ready,
                listOf(
                    ChatLine.Owner(AssistantText.SCREENSHOT),
                    ChatLine.Helper(
                        com.pitakaview.app.assistant.ScreenshotPlans.READ,
                        offers = listOf(
                            Offer.Loan(com.pitakaview.app.assistant.LoanDraft(who = "Kasama Lending"), "a loan from Kasama Lending: 12 monthly payments of ₱1,587.77", saved = true),
                        ),
                        notes = listOf(com.pitakaview.app.assistant.ScreenshotPlans.CHECK),
                    ),
                    ChatLine.Owner(AssistantText.SCREENSHOT),
                    ChatLine.Helper(
                        com.pitakaview.app.assistant.ScreenshotPlans.READ,
                        offers = listOf(Offer.Entry(EntryDraft(amountCentavos = 100_000), "spending of ₱1,000.00 on Transfers from GCash, today")),
                    ),
                ),
                ownerTitle = "Bossing",
            )
        }
    }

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
                    LocalDate.of(2026, 11, 30), com.pitakaview.app.ui.home.greetingFor(java.time.LocalTime.of(8, 0), "Bossing"), {}, {}, {},
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h2400dp-hdpi")
    fun settingsCardOnline() = shot("settings_cards_online_mango_light") {
        FitakaTheme(ThemeId.MANGO, DarkModePref.LIGHT) {
            Column(Modifier.fillMaxWidth().background(FitakaTheme.colors.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                AssistantCard(AssistantSettingsUi(on = false), {}, {}, {})
                // Online without a key: how to get one, and the two boxes.
                AssistantCard(AssistantSettingsUi(on = true, engine = AssistantEngine.ONLINE), {}, {}, {})
                // Online with a key saved and checked; the phone model from before is still there to remove.
                AssistantCard(
                    AssistantSettingsUi(on = true, engine = AssistantEngine.ONLINE, phoneModel = ModelState.Ready, keyAccountEnd = "9f3c", keyNote = AssistantText.KEY_WORKS),
                    {}, {}, {},
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h2600dp-hdpi")
    fun settingsCardPhone() = shot("settings_cards_phone_mango_light") {
        FitakaTheme(ThemeId.MANGO, DarkModePref.LIGHT) {
            Column(Modifier.fillMaxWidth().background(FitakaTheme.colors.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                AssistantCard(AssistantSettingsUi(on = true, engine = AssistantEngine.PHONE, phoneModel = ModelState.Downloading(900_000_000, 3_659_530_240)), {}, {}, {})
                AssistantCard(AssistantSettingsUi(on = true, engine = AssistantEngine.PHONE, phoneModel = ModelState.Ready), {}, {}, {})
                AssistantCard(AssistantSettingsUi(on = true, engine = AssistantEngine.PHONE, phoneModel = ModelState.Failed("The download stopped. Try again.")), {}, {}, {})
            }
        }
    }

    /** The answer cards as the model really writes (Markdown, as on the owner's phone; made-up amounts). */
    @Test
    @Config(qualifiers = "w390dp-h1500dp-hdpi")
    fun answerCards() = shot("answer_cards_kape_dark") {
        FitakaTheme(ThemeId.KAPE, DarkModePref.DARK) {
            Chat(
                ModelState.Ready,
                listOf(
                    ChatLine.Owner("Magkano laman ng wallets ko?"),
                    ChatLine.Helper("Ang total ng lahat ng wallets mo ay ₱2,450.00. Heto ang breakdown:\n\n* **Cash:** ₱1,200.00\n* **MariBank:** ₱1,000.00\n* **GCash:** ₱250.00"),
                    ChatLine.Owner("pwede ba akong umutang ulit?"),
                    ChatLine.Helper(
                        "Kaya pa, pero maliit lang: hanggang **₱1,800.00** a month ang kasya.\n1. Unahin ang bayad sa Kasama Lending.\n2. Bawasan ang Food, ₱3,100.00 a month.",
                    ),
                    ChatLine.Owner(AssistantText.SCREENSHOT),
                    ChatLine.Helper(
                        com.pitakaview.app.assistant.ScreenshotPlans.READ,
                        offers = listOf(Offer.Entry(EntryDraft(amountCentavos = 100_000), "spending of ₱1,000.00 on Transfers from GCash, today (Send money Juan, Ref. 5012 345)")),
                        notes = listOf(com.pitakaview.app.assistant.ScreenshotPlans.CHECK),
                    ),
                    ChatLine.Helper("You have ₱2,450.00 in all: Cash ₱1,200.00, MariBank ₱1,000.00, GCash ₱250.00.", ownWords = true),
                ),
            )
        }
    }

    @Test fun pastChats() = shot("past_chats_mango_light") {
        FitakaTheme(ThemeId.MANGO, DarkModePref.LIGHT) {
            val zone = java.time.ZoneId.of("Asia/Manila")
            ChatHistoryContent(
                chats = listOf(
                    ChatSummary(3, "Magkano laman ng wallets ko?", Instant.parse("2026-11-30T13:41:00Z"), "You have ₱17,999.50 in all: Cash ₱3,249.50, GCash ₱14,750.00."),
                    ChatSummary(2, "Screenshot", Instant.parse("2026-11-29T00:02:00Z"), "Here is what I read from your screenshot."),
                    ChatSummary(1, "How much did I spend this month?", Instant.parse("2026-11-28T07:15:00Z"), "You spent ₱1,400.50 this month, ₱900.50 more than October by this day."),
                ),
                onBack = {}, onOpen = {}, onDelete = {}, onDeleteAll = {},
                today = LocalDate.of(2026, 11, 30), zone = zone,
            )
        }
    }

    @Test fun noPastChats() = shot("past_chats_empty_mango_light") {
        FitakaTheme(ThemeId.MANGO, DarkModePref.LIGHT) {
            ChatHistoryContent(chats = emptyList(), onBack = {}, onOpen = {}, onDelete = {}, onDeleteAll = {})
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
