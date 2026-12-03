package com.pitakaview.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.pitakaview.app.FitakaApp
import com.pitakaview.app.data.db.entity.PayScheduleEntity
import com.pitakaview.app.data.db.entity.TransactionEntity
import com.pitakaview.app.di.AppContainer
import com.pitakaview.app.di.LocalAppContainer
import com.pitakaview.app.domain.AppearanceSettings
import com.pitakaview.app.domain.CategoryKind
import com.pitakaview.app.domain.DarkModePref
import com.pitakaview.app.domain.PayFrequency
import com.pitakaview.app.domain.ThemeId
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.reminders.ReminderOpen
import com.pitakaview.app.ui.navigation.FitakaRoot
import com.pitakaview.app.ui.theme.FitakaTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import java.time.Instant
import java.time.LocalDate

/**
 * Shared set-up for tests that drive the real app shell with simulated taps and typing (Robolectric):
 * real navigation, real database, real frosted bars. Subclasses choose the screen size with @Config.
 */
abstract class FlowTestBase {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    protected val container: AppContainer get() = (rule.activity.application as FitakaApp).container

    /** What a tapped reminder asks the app to open. A test sets it the way MainActivity does from the intent. */
    protected var reminderToOpen by mutableStateOf<ReminderOpen?>(null)

    /** A tapped "new version" notification, set the way MainActivity does from the intent. */
    protected var openUpdates by mutableStateOf(false)

    /** The look chosen in Settings, kept and handed back the way MainActivity does, so a test can change it by tapping. */
    protected var appearance by mutableStateOf(AppearanceSettings(ThemeId.MANGO, DarkModePref.LIGHT))

    /** Lets a subclass put something around the app, such as a stand-in for Android's file picker. */
    @Composable
    protected open fun Surroundings(content: @Composable () -> Unit) = content()

    @Composable
    private fun App() {
        val appContainer = (LocalContext.current.applicationContext as FitakaApp).container
        Surroundings {
            CompositionLocalProvider(LocalAppContainer provides appContainer) {
                FitakaTheme(appearance.theme, appearance.darkMode, appearance.font, appearance.style, appearance.size) {
                    FitakaRoot(
                        appearance,
                        onThemeChange = { appearance = appearance.copy(theme = it) },
                        onDarkModeChange = { appearance = appearance.copy(darkMode = it) },
                        onSizeChange = { appearance = appearance.copy(size = it) },
                        onStyleChange = { appearance = appearance.copy(style = it) },
                        onFontChange = { appearance = appearance.copy(font = it) },
                        reminderToOpen = reminderToOpen, onReminderOpened = { reminderToOpen = null },
                        openUpdates = openUpdates, onUpdatesOpened = { openUpdates = false },
                    )
                }
            }
        }
    }

    /** Opens the app and waits for the first-run data (Cash wallet, starter categories). */
    protected fun start() {
        rule.setContent { App() }
        waitFor("Cash")
    }

    protected fun shows(text: String): Boolean =
        rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    protected fun waitFor(text: String) = rule.waitUntil(10_000) { shows(text) }

    /**
     * Waits for exactly one tappable thing carrying [text] (a card in a list), not for words that may already be on
     * screen before the database has answered: a tab's totals are drawn first, its list a moment later.
     */
    protected fun waitForCard(text: String) =
        rule.waitUntil(10_000) { rule.onAllNodes(hasText(text) and hasClickAction()).fetchSemanticsNodes().size == 1 }

    /** Taps the one clickable thing carrying exactly this text. */
    protected fun tapButton(text: String): SemanticsNodeInteraction = rule.onNode(hasText(text) and hasClickAction()).performClick()

    /** The Nth text box on screen, top to bottom. */
    protected fun field(index: Int): SemanticsNodeInteraction = rule.onAllNodes(hasSetTextAction())[index]

    protected fun back(): SemanticsNodeInteraction = rule.onNodeWithContentDescription("Back").performClick()

    /** The loan form's amount box ("How much you borrowed"), found by its label: it is not the second box since the platform box came. */
    protected fun loanAmountBox(): SemanticsNodeInteraction =
        rule.onNode(hasSetTextAction() and hasContentDescription("How much you borrowed"))

    protected fun entries() = runBlocking { container.database.transactionDao().observeRecent(10).first() }

    protected fun wallets() = runBlocking { container.database.walletDao().observeAllWithBalance().first() }

    protected fun today(): LocalDate = container.dayClock.today.value

    /** A bottom-bar tab (the Home tiles carry the same words but are buttons, not tabs). */
    protected fun tapTab(name: String): SemanticsNodeInteraction = rule.onNode(hasText(name) and isSelectable()).performClick()

    /** An icon button, by what a screen reader calls it. */
    protected fun tapDescribed(description: String): SemanticsNodeInteraction = rule.onNodeWithContentDescription(description).performClick()

    /**
     * Puts an expense from Cash straight into the ledger's table, for tests that are not about typing it in. Not
     * through the ledger's own door: since 2026-12-03 that refuses an entry made by hand that takes a wallet below
     * zero, and these tests' Cash starts with nothing (it is left below zero here, as a statement brought in may).
     */
    protected fun addExpense(centavos: Long, category: String = "Food", note: String? = null, on: LocalDate = today()) = runBlocking {
        // Some tests call this before start(), while the app is still putting its first-run data in (the Cash wallet
        // and the starter categories, in the background). It waits for them: taking them as there already made a
        // fresh-copy run fail with "no element matching" (2026-12-03).
        val cash = withTimeout(10_000) {
            container.database.walletDao().observeAllWithBalance().first { rows -> rows.any { it.wallet.name == "Cash" } }
        }.first { it.wallet.name == "Cash" }.wallet.id
        val categoryId = withTimeout(10_000) {
            container.database.categoryDao().observeActive(CategoryKind.EXPENSE).first { rows -> rows.any { it.name == category } }
        }.first { it.name == category }.id
        container.database.transactionDao().insert(
            TransactionEntity(
                purpose = TxPurpose.EXPENSE, amountCentavos = centavos, occurredOn = on,
                fromWalletId = cash, categoryId = categoryId, note = note, createdAt = Instant.now(),
            ),
        )
    }

    /**
     * Gives a wallet [centavos] as its starting balance (no entry), for a test that then pays out of it by hand: no
     * wallet goes below zero that way (owner, 2026-12-03).
     */
    protected fun fund(centavos: Long, wallet: String = "Cash") = runBlocking {
        val dao = container.database.walletDao()
        dao.update(dao.all().first { it.name == wallet }.copy(openingBalanceCentavos = centavos))
    }

    protected fun paydays() = runBlocking { container.database.payScheduleDao().observeActive().first() }

    protected fun loans() = runBlocking { container.database.loanDao().observeAllWithPaid().first() }

    protected fun goals() = runBlocking { container.database.savingsGoalDao().observeAllProgress().first() }

    protected fun allBaon() = runBlocking { container.database.baonDao().observeAll().first() }

    protected fun cashId(): Long = wallets().first { it.wallet.name == "Cash" }.wallet.id

    protected fun cashBalance(): Long = wallets().first { it.wallet.name == "Cash" }.balanceCentavos

    /** A weekly payday on today's weekday, set up today: it is due today whatever day the tests run. */
    protected fun addPaydayDueToday(name: String = "Sahod", centavos: Long = 1_500_000): Long = runBlocking {
        val cash = wallets().first { it.wallet.name == "Cash" }.wallet.id
        val salary = container.database.categoryDao().observeActive(CategoryKind.INCOME).first().first { it.name == "Salary" }.id
        container.database.payScheduleDao().insert(
            PayScheduleEntity(
                name = name, expectedAmountCentavos = centavos, walletId = cash, categoryId = salary,
                frequency = PayFrequency.WEEKLY, dayOfWeek = today().dayOfWeek, createdAt = Instant.now(),
            ),
        )
    }
}
