package com.pitakaview.app.ui.utang

import com.pitakaview.app.assistant.LoanDraft
import com.pitakaview.app.ui.receipts.screenshotItem
import com.pitakaview.app.ui.receipts.picturesItem
import com.pitakaview.app.ui.receipts.FormPicturesUi
import com.pitakaview.app.ui.receipts.FormPicturesActions
import com.pitakaview.app.ui.receipts.FormPictures
import com.pitakaview.app.receipts.Receipts
import com.pitakaview.app.receipts.ReceiptOwner
import com.pitakaview.app.assistant.ScreenshotReader
import com.pitakaview.app.assistant.Offer
import com.pitakaview.app.domain.LoanInstallments
import com.pitakaview.app.domain.EntryFormLogic
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.data.repo.LedgerRepository
import com.pitakaview.app.di.LocalAppContainer
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.LoanForm
import com.pitakaview.app.domain.LoanFormLogic
import com.pitakaview.app.domain.LoanMath
import com.pitakaview.app.domain.LoanPlan
import com.pitakaview.app.domain.LoanProblem
import com.pitakaview.app.domain.MonthlyBills
import com.pitakaview.app.domain.Peso
import com.pitakaview.app.domain.WalletShortException
import com.pitakaview.app.ui.components.WalletShortDialog
import com.pitakaview.app.ui.OneAtATime
import com.pitakaview.app.ui.components.DateChoice
import com.pitakaview.app.ui.components.FitakaButton
import com.pitakaview.app.ui.components.FitakaButtonStyle
import com.pitakaview.app.ui.components.FitakaChip
import com.pitakaview.app.ui.components.FitakaConfirmDialog
import com.pitakaview.app.ui.components.FitakaScreen
import com.pitakaview.app.ui.components.FitakaTextField
import com.pitakaview.app.ui.components.FitakaToggleRow
import com.pitakaview.app.ui.components.MoneyInput
import com.pitakaview.app.ui.components.OptionalDateChoice
import com.pitakaview.app.ui.components.ProblemText
import com.pitakaview.app.ui.components.RevealRequest
import com.pitakaview.app.ui.components.SectionHeader
import com.pitakaview.app.ui.icons.FitakaIcons
import com.pitakaview.app.ui.kita.DayField
import com.pitakaview.app.ui.kita.LAST_DAY_HINT
import com.pitakaview.app.ui.sections.WalletChoice
import com.pitakaview.app.ui.settings.REMINDERS_OFF_HINT
import com.pitakaview.app.ui.theme.FitakaTheme
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

val LoanDirection.label: String
    get() = if (this == LoanDirection.I_OWE) "I borrowed" else "I lent"

val LoanPlan.label: String
    get() = when (this) {
        LoanPlan.NO_DATE -> "No due date"
        LoanPlan.ONE_DATE -> "One due date"
        LoanPlan.MONTHLY -> "Every month"
        LoanPlan.TWICE_A_MONTH -> "Twice a month"
        LoanPlan.EACH_MONTH -> "Different each month"
    }

/** The words of the "already paid" field, here so tests can hold them. */
object PaidBeforeText {
    const val MONTHS = "Months already paid"
    const val PAYMENTS = "Payments already paid"
    const val AMOUNT = "Already paid"
    const val HINT = "Paid before you used Fitaka. No wallet changes."
    const val TOO_MUCH = "That is more than the whole loan"
    const val NOT_A_COUNT = "Type a whole number, like 4"
    const val NOT_AN_AMOUNT = "Type an amount, like 1500"

    fun label(plan: LoanPlan) = when (plan) {
        LoanPlan.MONTHLY -> MONTHS
        LoanPlan.TWICE_A_MONTH -> PAYMENTS
        // A different amount each month has no such field: the form does not ask.
        LoanPlan.NO_DATE, LoanPlan.ONE_DATE, LoanPlan.EACH_MONTH -> AMOUNT
    }
}

/** The words of the "Different each month" choice (bills of a pay-later account, typed by hand), here so tests can hold them. */
object EachMonthText {
    const val FIRST_DUE = "First bill due on"
    const val WHO_PLACEHOLDER = "e.g. SPayLater"
    const val GROUP_HINT = "Leave empty to keep these bills together under the name above."
}

/** At most three digits: a number of payments (twice a month for four years is 96). */
private val CountInput = androidx.compose.foundation.text.input.InputTransformation {
    if (!Regex("""^\d{0,3}$""").matches(asCharSequence())) revertAllChanges()
}

const val MONTHS_LABEL = "How many months to pay"
const val MONTHS_HINT = "Type the months and the total, or the months and each payment: the other is worked out."

/** Whole months: up to three digits. */
private val MonthsInput = InputTransformation { if (!Regex("[0-9]{0,3}").matches(asCharSequence())) revertAllChanges() }

/** Add or change a loan. Checks what was typed with [LoanFormLogic]. */
class LoanEditorViewModel(
    private val db: FitakaDatabase,
    private val ledger: LedgerRepository,
    today: LocalDate,
    loanId: Long?,
    draft: LoanDraft? = null,
    private val receiptStore: Receipts? = null,
    screenshots: (() -> ScreenshotReader)? = null,
    private val now: () -> Instant = Instant::now,
    /** Told the chat card's id once the loan it offered is saved. */
    private val onOfferSaved: (String) -> Unit = {},
) : ViewModel() {
    private val offerId = draft?.offerId
    val isEdit = loanId != null
    val who = TextFieldState()
    val amount = TextFieldState()
    val total = TextFieldState()
    val installment = TextFieldState()

    /**
     * How many months, for a loan paid in installments. Not stored: with it and either the total or each payment,
     * the other amount is worked out (whichever of the two the owner typed last is kept).
     */
    val months = TextFieldState()

    /**
     * A different amount each month (owner, 2026-12-03: SPayLater's pay is not the total divided by the months): one
     * amount box per month, as many as the months typed. All of them are made once, so an amount typed is kept while
     * the months are being retyped; only the ones shown are checked and saved.
     */
    private val monthBoxes = List(MonthlyBills.MOST_MONTHS) { TextFieldState() }
    val monthAmounts: List<TextFieldState> by derivedStateOf {
        if (plan == LoanPlan.EACH_MONTH) monthBoxes.take(MonthlyBills.months(months.text.toString()) ?: 0) else emptyList()
    }

    /** "3 bills, ₱7,000.00 in all.", once every month has its amount. */
    val billsNote: String? by derivedStateOf { MonthlyBills.describe(monthAmounts.map { it.text.toString() }) }

    /** After a refused Save: the first month still without an amount, for the screen to bring into view. */
    val firstMissingMonth: Int? by derivedStateOf {
        if (LoanProblem.MONTH_AMOUNTS in problems) MonthlyBills.missing(monthAmounts.map { it.text.toString() }).minOrNull() else null
    }

    /** Twice a month: the two days of the month (the 15th and the last day unless changed). */
    val firstDay = TextFieldState("15")
    val secondDay = TextFieldState("31")
    /** Paid before the app: a count for a loan paid in installments, an amount for any other. */
    val paidCount = TextFieldState()
    val paidAmount = TextFieldState()
    val note = TextFieldState()

    /** The platform or lender the loan is grouped under on Utang ("GLoan"); blank for none. */
    val platform = TextFieldState()

    /** The groups there are, to pick from under the platform box. */
    val groupNames: StateFlow<List<String>> = db.loanGroupDao().observeAll()
        .map { groups -> groups.map { it.name } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The loan's pictures (a contract, a schedule), and "Fill in from a screenshot". */
    val pictures = FormPictures(receiptStore, screenshots)

    /** Set while a screenshot is put into the form: the months box takes what it says as typed, and works nothing out. */
    private var takeAsIs = false

    var direction by mutableStateOf(LoanDirection.I_OWE)
        private set
    var startDate by mutableStateOf(today)
        private set
    var plan by mutableStateOf(LoanPlan.NO_DATE)
        private set
    var dueDate by mutableStateOf<LocalDate?>(null)
        private set
    var remind by mutableStateOf(true)
        private set

    /** Only for a new loan: the wallet the money moved through, or null with [moneyChosen] for "no wallet". */
    var walletId by mutableStateOf<Long?>(null)
        private set
    var moneyChosen by mutableStateOf(false)
        private set

    /** Shown only after a Save attempt. */
    // Worked out again as the owner types and picks, once Save has been tried: a mistake put right
    // stops being shown at once (until 2026-11-27 it stayed until the next Save).
    private var tried by mutableStateOf(false)
    val problems: Set<LoanProblem> by derivedStateOf { if (tried) LoanFormLogic.problems(form()) else emptySet() }

    /** Goes up at each Save refused for a problem: the screen then brings the first one into view. */
    var refusedSaves by mutableIntStateOf(0)
        private set
    /** A new loan must say where the money went, so a wallet is never left wrong by a default. Bills move no money. */
    val moneyProblem: Boolean by derivedStateOf { tried && !isEdit && !moneyChosen && plan != LoanPlan.EACH_MONTH }
    var loaded by mutableStateOf(false)
        private set
    var done by mutableStateOf(false)
        private set
    private val saving = OneAtATime()

    /** "12 payments of ₱3,333.34, the last one ₱3,333.26.", once the total and each payment are known. */
    val monthsNote: String? by derivedStateOf {
        val f = form()
        if (!f.plan.inInstallments) null else LoanInstallments.describe(LoanFormLogic.totalCentavos(f), LoanFormLogic.installmentCentavos(f), f.plan)
    }

    /** What the amounts and the months read the last time they were looked at, to tell which one the owner changed. */
    private data class Seen(val amount: String, val total: String, val each: String, val months: String, val plan: LoanPlan)

    private fun seen() = Seen(amount.text.toString(), total.text.toString(), installment.text.toString(), months.text.toString(), plan)

    /** Whether, of the total and each payment, the owner typed each payment last. */
    private var typedEach = false

    /**
     * Works out the amount the owner did not type. Each payment typed (with the months): the total. The total
     * (or, with no total, the amount) typed: each payment. The months or the plan changed: whichever of the two
     * was not typed last. What this writes is not taken for the owner's typing (see the caller).
     */
    private fun workOut(before: Seen, now: Seen) {
        if (!now.plan.inInstallments) return
        val eachTyped = now.each != before.each
        val totalTyped = now.total != before.total || (now.total.isBlank() && now.amount != before.amount)
        if (eachTyped && !totalTyped) typedEach = true
        if (totalTyped && !eachTyped) typedEach = false
        val months = LoanInstallments.readMonths(now.months) ?: return
        val f = form()
        val fromEach = when {
            eachTyped && !totalTyped -> true
            totalTyped && !eachTyped -> false
            now.months != before.months || now.plan != before.plan -> typedEach
            else -> return
        }
        if (fromEach) {
            LoanFormLogic.installmentCentavos(f)?.let { total.setTextAndPlaceCursorAtEnd(EntryFormLogic.plainAmount(LoanInstallments.total(it, months, f.plan))) }
        } else {
            LoanFormLogic.totalCentavos(f)?.let { installment.setTextAndPlaceCursorAtEnd(EntryFormLogic.plainAmount(LoanInstallments.eachPayment(it, months, f.plan))) }
        }
    }

    /** The loan being changed, with whether it is settled and whether anything is logged for it. */
    var existing by mutableStateOf<LoanEntity?>(null)
        private set
    var paidInFull by mutableStateOf(false)
        private set
    var hasEntries by mutableStateOf(false)
        private set

    val wallets: StateFlow<List<WalletEntity>> = db.walletDao().observeActiveWithBalance()
        .map { rows -> rows.map { it.wallet } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch {
            val row = loanId?.let { db.loanDao().observeWithPaid(it).first() }
            if (row != null) {
                existing = row.loan
                paidInFull = LoanMath.remaining(row.loan, row.paidCentavos) <= 0
                hasEntries = db.transactionDao().countForLoan(row.loan.id) > 0
                val form = LoanFormLogic.fromEntity(row.loan)
                who.setTextAndPlaceCursorAtEnd(form.who)
                amount.setTextAndPlaceCursorAtEnd(form.amountText)
                total.setTextAndPlaceCursorAtEnd(form.totalText)
                installment.setTextAndPlaceCursorAtEnd(form.installmentText)
                firstDay.setTextAndPlaceCursorAtEnd(form.firstDayText)
                secondDay.setTextAndPlaceCursorAtEnd(form.secondDayText)
                paidCount.setTextAndPlaceCursorAtEnd(form.paidBeforeCountText)
                paidAmount.setTextAndPlaceCursorAtEnd(form.paidBeforeAmountText)
                note.setTextAndPlaceCursorAtEnd(form.note)
                row.loan.groupId?.let { db.loanGroupDao().get(it) }?.let { platform.setTextAndPlaceCursorAtEnd(it.name) }
                direction = form.direction
                startDate = form.startDate
                plan = form.plan
                dueDate = form.dueDate
                remind = form.remind
                // An existing loan in installments shows how many months its total and each payment make.
                val t = LoanFormLogic.totalCentavos(form)
                val e = LoanFormLogic.installmentCentavos(form)
                if (form.plan.inInstallments && t != null && e != null) {
                    // A loan already set up keeps its total when the months change: the payments spread it.
                    months.setTextAndPlaceCursorAtEnd(LoanInstallments.months(t, e, form.plan).toString())
                }
                pictures.draft.load(ReceiptOwner.Loan(row.loan.id))
            }
            // A new loan read from a screenshot, or (with a loan already there) what a screenshot says about it now: a
            // pay-later bill read again with another amount (ScreenshotPlans.bill). Put over the loan as it was loaded.
            if (draft != null) {
                apply(draft)
                // Before the months box starts watching: nothing to hold back.
                takeAsIs = false
            }
            loaded = true
            // Every change to the amounts, the months or the plan. What workOut writes is read back into
            // [last] at once, so it is never taken for the owner's own typing.
            var last = seen()
            snapshotFlow { seen() }.collect { now ->
                if (now != last) {
                    if (takeAsIs) takeAsIs = false else workOut(last, now)
                    last = seen()
                }
            }
        }
    }

    private fun form() = LoanForm(
        direction = direction, who = who.text.toString(), amountText = amount.text.toString(), totalText = total.text.toString(),
        startDate = startDate, plan = plan, dueDate = dueDate, installmentText = installment.text.toString(),
        firstDayText = firstDay.text.toString(), secondDayText = secondDay.text.toString(),
        paidBeforeCountText = paidCount.text.toString(), paidBeforeAmountText = paidAmount.text.toString(),
        note = note.text.toString(), walletId = walletId, remind = remind,
        monthsText = months.text.toString(), monthAmountTexts = monthAmounts.map { it.text.toString() },
    )

    fun selectDirection(value: LoanDirection) {
        direction = value
        // Bills of a different amount each month are only ever owed by the owner.
        if (value != LoanDirection.I_OWE && plan == LoanPlan.EACH_MONTH) plan = LoanPlan.NO_DATE
    }

    fun selectStartDate(value: LocalDate) {
        startDate = value
    }

    fun selectPlan(value: LoanPlan) {
        // Only a new loan the owner owes can be bills of a different amount each month (see LoanPlan.EACH_MONTH).
        if (value == LoanPlan.EACH_MONTH && (isEdit || direction != LoanDirection.I_OWE)) return
        plan = value
    }

    fun selectDueDate(value: LocalDate?) {
        dueDate = value
    }

    fun selectRemind(value: Boolean) {
        remind = value
    }

    /** [id] null means "the money did not go through a wallet": a loan from before the app. */
    fun selectMoney(id: Long?) {
        walletId = id
        moneyChosen = true
    }

    fun save() {
        val form = form()
        tried = true
        if (problems.isNotEmpty() || moneyProblem) {
            refusedSaves++
            return
        }
        saving.launch(viewModelScope) {
            val current = existing
            val group = platform.text.toString()
            val id = try {
                if (current == null && form.plan == LoanPlan.EACH_MONTH) {
                    // One bill per month, in one step, together under the platform typed or, with none, under who they are from.
                    // The form's pictures go with the first bill.
                    ledger.addBills(MonthlyBills.bills(form, now()), platform = group.ifBlank { form.who }, now = now()).first()
                } else {
                    val loan = LoanFormLogic.toEntity(form, current, now())
                    if (current == null) {
                        ledger.addLoan(loan, platform = group, now = now()) { id -> LoanFormLogic.startRow(form, id, now()) }
                    } else {
                        ledger.updateLoan(loan, platform = group, now = now())
                        loan.id
                    }
                }
            } catch (e: WalletShortException) {
                // Money lent comes out of a wallet that holds less: nothing was saved, and the pop-up says to choose another.
                walletShort = e
                return@launch false
            }
            pictures.draft.commit(ReceiptOwner.Loan(id))
            offerId?.let(onOfferSaved)
            done = true
            true
        }
    }

    /** Set when a Save was refused because the money lent would take its wallet below zero: the screen says so in a pop-up. */
    var walletShort by mutableStateOf<WalletShortException?>(null)
        private set

    fun dismissWalletShort() {
        walletShort = null
    }

    /** Marks the loan settled although money is left on it (forgiven, written off), or undoes that. */
    fun toggleSettled() {
        val loan = existing ?: return
        viewModelScope.launch {
            db.loanDao().update(loan.copy(closedAt = if (loan.closedAt == null) now() else null))
            done = true
        }
    }

    /** Only offered when nothing is logged for the loan; the database refuses otherwise. */
    fun delete() {
        val loan = existing ?: return
        viewModelScope.launch {
            receiptStore?.deleteFiles(ledger.deleteLoan(loan))
            done = true
        }
    }

    /** Puts a loan read from a loan app's screen into the form; what the screen did not show stays as it was. */
    private fun apply(d: LoanDraft) {
        takeAsIs = true
        if (!isEdit) direction = d.direction
        if (d.who.isNotBlank()) who.setTextAndPlaceCursorAtEnd(d.who)
        d.amountCentavos?.let { amount.setTextAndPlaceCursorAtEnd(EntryFormLogic.plainAmount(it)) }
        d.totalCentavos?.let { total.setTextAndPlaceCursorAtEnd(EntryFormLogic.plainAmount(it)) }
        plan = d.plan
        d.installmentCentavos?.let { installment.setTextAndPlaceCursorAtEnd(EntryFormLogic.plainAmount(it)) }
        d.firstDay?.let { firstDay.setTextAndPlaceCursorAtEnd(it.toString()) }
        d.secondDay?.let { secondDay.setTextAndPlaceCursorAtEnd(it.toString()) }
        d.firstDueEpochDay?.let { dueDate = LocalDate.ofEpochDay(it) }
        d.startEpochDay?.let { startDate = LocalDate.ofEpochDay(it) }
        d.paidCount?.let { paidCount.setTextAndPlaceCursorAtEnd(it.toString()) }
        d.walletId?.let { walletId = it }
        // A pay-later bill: no money came into a wallet, which is said for the owner (a new loan must say where it went).
        if (d.noWallet && !isEdit) selectMoney(null)
        d.platform?.let { platform.setTextAndPlaceCursorAtEnd(it) }
        val t = d.totalCentavos
        val e = d.installmentCentavos
        if (d.plan.inInstallments && t != null && e != null) months.setTextAndPlaceCursorAtEnd(LoanInstallments.months(t, e, d.plan).toString())
        pictures.draft.addStaged(d.receiptFile)
    }

    /** "Fill in from a screenshot" on the loan form. */
    fun fillFromScreenshot(bytes: ByteArray) {
        viewModelScope.launch {
            pictures.readScreenshot(bytes) { result ->
                val d = result.offers.filterIsInstance<Offer.Loan>().firstOrNull()?.draft ?: return@readScreenshot false
                apply(d.copy(receiptFile = null))
                true
            }
        }
    }
}

/** Everything the loan screen draws, apart from its text fields. */
data class LoanEditorUi(
    val isEdit: Boolean,
    val direction: LoanDirection,
    val startDate: LocalDate,
    val plan: LoanPlan,
    val dueDate: LocalDate?,
    val wallets: List<WalletEntity>,
    val walletId: Long?,
    val moneyChosen: Boolean,
    val today: LocalDate,
    val problems: Set<LoanProblem> = emptySet(),
    val moneyProblem: Boolean = false,
    /** For an existing loan: marked settled by the owner, paid in full, and whether it can be deleted. */
    val markedSettled: Boolean = false,
    val paidInFull: Boolean = false,
    val canDelete: Boolean = false,
    val remind: Boolean = true,
    /** Whether reminders as a whole are switched on in Settings. */
    val remindersOn: Boolean = true,
    /** Goes up at each Save refused for a problem (see FitakaScreen's reveal). */
    val refusedSaves: Int = 0,
    /** Under the months box: how many payments of how much. */
    val monthsNote: String? = null,
    /** A different amount each month: under its months box, how many bills of how much in all, once each has its amount. */
    val billsNote: String? = null,
    /** What each month's amount box is called: the day its bill is due. */
    val monthLabels: List<String> = emptyList(),
    /** After a refused Save: the first month still without an amount. */
    val firstMissingMonth: Int? = null,
)

@Composable
fun LoanEditorRoute(loanId: Long?, onDone: () -> Unit, draft: LoanDraft? = null) {
    val container = LocalAppContainer.current
    val today by container.dayClock.today.collectAsStateWithLifecycle()
    val vm = viewModel {
        LoanEditorViewModel(
            container.database, container.ledger, container.dayClock.today.value, loanId,
            draft = draft, receiptStore = container.receipts, screenshots = { container.assistant.screenshotReader() },
            onOfferSaved = container.offerResults::saved,
        )
    }
    val canRead by container.assistant.ready.collectAsStateWithLifecycle(initialValue = false)
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val groupNames by vm.groupNames.collectAsStateWithLifecycle()
    val remindersOn by container.settings.remindersOn.collectAsStateWithLifecycle(initialValue = true)
    LaunchedEffect(vm.done) { if (vm.done) onDone() }
    if (!vm.loaded) {
        Box(Modifier.fillMaxSize().background(FitakaTheme.colors.background))
        return
    }
    // Not saved: the wallet the money lent comes out of holds less. Said over the form, which stays as it was typed.
    WalletShortDialog(vm.walletShort, vm::dismissWalletShort)
    LoanEditorContent(
        ui = LoanEditorUi(
            refusedSaves = vm.refusedSaves,
            isEdit = vm.isEdit, direction = vm.direction, startDate = vm.startDate, plan = vm.plan, dueDate = vm.dueDate,
            wallets = wallets, walletId = vm.walletId, moneyChosen = vm.moneyChosen, today = today,
            problems = vm.problems, moneyProblem = vm.moneyProblem,
            markedSettled = vm.existing?.closedAt != null, paidInFull = vm.paidInFull, canDelete = vm.isEdit && !vm.hasEntries,
            remind = vm.remind, remindersOn = remindersOn, monthsNote = vm.monthsNote,
            billsNote = vm.billsNote, monthLabels = MonthlyBills.boxLabels(vm.dueDate, vm.monthAmounts.size), firstMissingMonth = vm.firstMissingMonth,
        ),
        monthAmounts = vm.monthAmounts,
        who = vm.who, amount = vm.amount, total = vm.total, installment = vm.installment, note = vm.note, months = vm.months,
        firstDay = vm.firstDay, secondDay = vm.secondDay, paidCount = vm.paidCount, paidAmount = vm.paidAmount,
        onDirection = vm::selectDirection, onStartDate = vm::selectStartDate, onPlan = vm::selectPlan, onDueDate = vm::selectDueDate,
        onMoney = vm::selectMoney, onSave = vm::save, onToggleSettled = vm::toggleSettled, onDelete = vm::delete, onBack = onDone,
        onRemind = vm::selectRemind,
        pictures = vm.pictures.ui(canRead),
        pictureActions = FormPicturesActions(onPicture = { vm.pictures.draft.add(it) }, onRemove = vm.pictures.draft::remove, onScreenshot = { vm.fillFromScreenshot(it) }),
        platform = vm.platform,
        groupNames = groupNames,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoanEditorContent(
    ui: LoanEditorUi,
    who: TextFieldState,
    amount: TextFieldState,
    total: TextFieldState,
    installment: TextFieldState,
    note: TextFieldState,
    onDirection: (LoanDirection) -> Unit,
    onStartDate: (LocalDate) -> Unit,
    onPlan: (LoanPlan) -> Unit,
    onDueDate: (LocalDate?) -> Unit,
    onMoney: (Long?) -> Unit,
    onSave: () -> Unit,
    onToggleSettled: () -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
    onRemind: (Boolean) -> Unit = {},
    firstDay: TextFieldState = remember { TextFieldState("15") },
    secondDay: TextFieldState = remember { TextFieldState("31") },
    paidCount: TextFieldState = remember { TextFieldState() },
    paidAmount: TextFieldState = remember { TextFieldState() },
    months: TextFieldState = remember { TextFieldState() },
    pictures: FormPicturesUi = FormPicturesUi(),
    pictureActions: FormPicturesActions = FormPicturesActions.None,
    /** The platform or lender the loan is grouped under ("GLoan"); blank for none. */
    platform: TextFieldState = remember { TextFieldState() },
    /** The groups there are, offered under the platform box. */
    groupNames: List<String> = emptyList(),
    /** A different amount each month: one amount box per month. */
    monthAmounts: List<TextFieldState> = emptyList(),
) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val chips = Arrangement.spacedBy(8.dp)
    val borrowed = ui.direction == LoanDirection.I_OWE
    // Bills of a different amount each month: no one amount, total, loan date or wallet, and nothing paid before.
    val eachMonth = ui.plan == LoanPlan.EACH_MONTH
    val money = KeyboardOptions(keyboardType = KeyboardType.Decimal)

    // A question about something that cannot be undone is asked over the whole screen, not in the footer.
    if (confirmDelete) {
        FitakaConfirmDialog(
            title = "Delete this loan?",
            lines = listOf("Nothing is logged for it, so no totals change. This cannot be undone."),
            confirmLabel = "Yes, delete",
            dismissLabel = "Keep",
            onConfirm = onDelete,
            onDismiss = { confirmDelete = false },
        )
    }

    FitakaScreen(
        title = if (ui.isEdit) "Edit loan" else "Add a loan",
        reveal = RevealRequest.firstOf(
            ui.refusedSaves,
            "who".takeIf { LoanProblem.WHO in ui.problems },
            "amount".takeIf { LoanProblem.AMOUNT in ui.problems },
            "total".takeIf { LoanProblem.TOTAL in ui.problems },
            "money".takeIf { ui.moneyProblem },
            "months".takeIf { LoanProblem.MONTHS in ui.problems },
            "installment".takeIf { LoanProblem.INSTALLMENT in ui.problems },
            "days".takeIf { LoanProblem.DAYS in ui.problems },
            "due".takeIf { LoanProblem.DUE_DATE in ui.problems },
            ui.firstMissingMonth?.let { "month-$it" },
            "paid-before".takeIf { LoanProblem.PAID_BEFORE in ui.problems },
        ),
        onBack = onBack,
        pinnedAction = {
            FitakaButton("Save", onClick = onSave, modifier = Modifier.fillMaxWidth(), style = FitakaButtonStyle.Primary, icon = FitakaIcons.Check)
        },
    ) {
        // Which way the money went cannot change later: the payments already logged depend on it.
        if (!ui.isEdit) {
            screenshotItem(pictures, pictureActions)
            item(key = "direction") {
                FlowRow(horizontalArrangement = chips, verticalArrangement = chips) {
                    LoanDirection.entries.forEach { FitakaChip(it.label, selected = it == ui.direction, onClick = { onDirection(it) }) }
                }
            }
        }
        item(key = "who") {
            FitakaTextField(
                state = who, label = if (borrowed) "From whom" else "To whom", placeholder = if (eachMonth) EachMonthText.WHO_PLACEHOLDER else "e.g. Tita Baby",
                isError = LoanProblem.WHO in ui.problems,
                supportingText = if (LoanProblem.WHO in ui.problems) "Say who the loan is with" else null,
            )
        }
        // Owner, 2026-12-01: "group the same platform utang", picked on each loan. A name typed again in other
        // capitals is the same group; the groups there are can be picked with one tap.
        item(key = "platform") {
            Column {
                FitakaTextField(
                    state = platform, label = "Platform or group", placeholder = "e.g. GLoan (optional)",
                    supportingText = if (eachMonth) EachMonthText.GROUP_HINT else "Loans with the same platform share one card on Utang.",
                )
                if (groupNames.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    val typed = platform.text.toString().trim()
                    FlowRow(horizontalArrangement = chips, verticalArrangement = chips) {
                        groupNames.forEach { name ->
                            val picked = typed.equals(name, ignoreCase = true)
                            // A second tap on the one picked takes the loan out of the group.
                            FitakaChip(name, selected = picked, onClick = { platform.setTextAndPlaceCursorAtEnd(if (picked) "" else name) })
                        }
                    }
                }
            }
        }
        if (!eachMonth) item(key = "amount") {
            FitakaTextField(
                state = amount, label = if (borrowed) "How much you borrowed" else "How much you lent", placeholder = "0.00", prefix = Peso.SIGN,
                isError = LoanProblem.AMOUNT in ui.problems,
                supportingText = if (LoanProblem.AMOUNT in ui.problems) "Enter an amount above ₱0.00" else null,
                inputTransformation = MoneyInput, keyboardOptions = money,
            )
        }
        if (!eachMonth) item(key = "total") {
            FitakaTextField(
                state = total, label = "Total to pay back, with interest", placeholder = "Same as the amount", prefix = Peso.SIGN,
                isError = LoanProblem.TOTAL in ui.problems,
                supportingText = if (LoanProblem.TOTAL in ui.problems) "The total cannot be less than the amount" else "Leave empty if there is no interest.",
                inputTransformation = MoneyInput, keyboardOptions = money,
            )
        }
        if (!eachMonth) item(key = "start") { DateChoice(ui.startDate, ui.today, onStartDate, title = "Date of the loan") }

        if (!ui.isEdit && !eachMonth) {
            item(key = "money") {
                WalletChoice(
                    title = if (borrowed) "Where the money went" else "Where the money came from",
                    wallets = ui.wallets, selectedId = ui.walletId, onSelect = onMoney,
                    noneLabel = "No wallet", noneSelected = ui.moneyChosen,
                    problem = if (ui.moneyProblem) "Pick a wallet, or No wallet" else null,
                    hint = "Pick No wallet for a loan from before you used this app.",
                )
            }
        }

        item(key = "plan") {
            Column {
                SectionHeader("How it is paid back")
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = chips, verticalArrangement = chips) {
                    // A different amount each month: only for a new loan the owner owes (each month becomes its own bill).
                    LoanPlan.entries.filter { it != LoanPlan.EACH_MONTH || (!ui.isEdit && borrowed) }
                        .forEach { FitakaChip(it.label, selected = it == ui.plan, onClick = { onPlan(it) }) }
                }
            }
        }
        if (eachMonth) {
            item(key = "months") {
                val bad = LoanProblem.MONTHS in ui.problems
                FitakaTextField(
                    state = months, label = MonthlyBills.MONTHS_LABEL, placeholder = "e.g. 3", isError = bad,
                    supportingText = if (bad) MonthlyBills.MONTHS_PROBLEM else ui.billsNote ?: MonthlyBills.MONTHS_HINT,
                    inputTransformation = MonthsInput,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
        }
        if (ui.plan.inInstallments) {
            val monthly = ui.plan == LoanPlan.MONTHLY
            item(key = "months") {
                FitakaTextField(
                    state = months, label = MONTHS_LABEL, placeholder = "e.g. 12",
                    supportingText = ui.monthsNote ?: MONTHS_HINT,
                    inputTransformation = MonthsInput,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
            item(key = "installment") {
                FitakaTextField(
                    state = installment, label = if (monthly) "How much each month" else "How much each time", placeholder = "0.00", prefix = Peso.SIGN,
                    isError = LoanProblem.INSTALLMENT in ui.problems,
                    supportingText = if (LoanProblem.INSTALLMENT in ui.problems) (if (monthly) "Enter the monthly amount" else "Enter the amount paid each time") else null,
                    inputTransformation = MoneyInput, keyboardOptions = money,
                )
            }
        }
        if (ui.plan == LoanPlan.TWICE_A_MONTH) {
            // The same two days as a payday twice a month: the 15th and the last day unless changed.
            item(key = "days") {
                Column {
                    DayField(firstDay, "First payment day (day of the month)", LoanProblem.DAYS in ui.problems, hint = null)
                    Spacer(Modifier.height(8.dp))
                    DayField(secondDay, "Second payment day (day of the month)", LoanProblem.DAYS in ui.problems, hint = LAST_DAY_HINT)
                    if (LoanProblem.DAYS in ui.problems) ProblemText("Two different days from 1 to 31")
                }
            }
        }
        if (ui.plan != LoanPlan.NO_DATE) {
            item(key = "due") {
                Column {
                    OptionalDateChoice(
                        title = if (eachMonth) EachMonthText.FIRST_DUE else if (ui.plan.inInstallments) "First payment on" else "Due on",
                        date = ui.dueDate, today = ui.today, onDate = onDueDate, noneLabel = "Not set",
                    )
                    if (LoanProblem.DUE_DATE in ui.problems) ProblemText("Pick the date")
                }
            }
            // A different amount each month: one box per month, called by the day its bill is due.
            monthAmounts.forEachIndexed { i, box ->
                item(key = "month-$i") {
                    val bad = LoanProblem.MONTH_AMOUNTS in ui.problems && (Peso.parse(box.text.toString()) ?: 0) <= 0
                    FitakaTextField(
                        state = box, label = ui.monthLabels.getOrElse(i) { "Month ${i + 1}" }, placeholder = "0.00", prefix = Peso.SIGN,
                        isError = bad, supportingText = if (bad) MonthlyBills.AMOUNT_PROBLEM else null,
                        inputTransformation = MoneyInput, keyboardOptions = money,
                    )
                }
            }
            // Only a loan with a date has anything to be reminded of.
            item(key = "remind") {
                FitakaToggleRow(
                    title = "Remind me when it is due",
                    checked = ui.remind,
                    onCheckedChange = onRemind,
                    subtitle = if (ui.remindersOn) "The day before and on the day." else REMINDERS_OFF_HINT,
                )
            }
        }
        // A loan the owner already had before Fitaka: what was paid then counts as paid, from no wallet.
        if (!eachMonth) item(key = "paid-before") {
            val problem = LoanProblem.PAID_BEFORE in ui.problems
            if (ui.plan.inInstallments) {
                FitakaTextField(
                    state = paidCount, label = PaidBeforeText.label(ui.plan), placeholder = "0",
                    isError = problem,
                    supportingText = when {
                        !problem -> PaidBeforeText.HINT
                        paidCount.text.isNotBlank() && paidCount.text.toString().toIntOrNull() == null -> PaidBeforeText.NOT_A_COUNT
                        else -> PaidBeforeText.TOO_MUCH
                    },
                    inputTransformation = CountInput, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            } else {
                FitakaTextField(
                    state = paidAmount, label = PaidBeforeText.label(ui.plan), placeholder = "0.00", prefix = Peso.SIGN,
                    isError = problem,
                    supportingText = when {
                        !problem -> PaidBeforeText.HINT
                        Peso.parse(paidAmount.text.toString()) == null -> PaidBeforeText.NOT_AN_AMOUNT
                        else -> PaidBeforeText.TOO_MUCH
                    },
                    inputTransformation = MoneyInput, keyboardOptions = money,
                )
            }
        }
        picturesItem(pictures, pictureActions)
        item(key = "note") { FitakaTextField(state = note, label = "Note", placeholder = "Optional") }

        if (ui.isEdit) {
            // Paid in full needs no marking; the button is for a loan forgiven or written off.
            if (!ui.paidInFull) {
                item(key = "settle") {
                    FitakaButton(
                        if (ui.markedSettled) "Open this loan again" else "Mark as settled",
                        onClick = onToggleSettled, modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (ui.canDelete) {
                item(key = "delete") {
                    FitakaButton("Delete loan", onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}
