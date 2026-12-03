package com.pitakaview.app.ui.sections

import com.pitakaview.app.assistant.MoveDraft
import com.pitakaview.app.ui.receipts.screenshotItem
import com.pitakaview.app.ui.receipts.picturesItem
import com.pitakaview.app.ui.receipts.FormPicturesUi
import com.pitakaview.app.ui.receipts.FormPicturesActions
import com.pitakaview.app.ui.receipts.FormPictures
import com.pitakaview.app.receipts.Receipts
import com.pitakaview.app.receipts.ReceiptOwner
import com.pitakaview.app.assistant.ScreenshotReader
import com.pitakaview.app.assistant.Offer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.data.db.entity.PayScheduleEntity
import com.pitakaview.app.data.db.entity.TransactionEntity
import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.data.prefs.SettingsRepository
import com.pitakaview.app.data.repo.LedgerRepository
import com.pitakaview.app.di.LocalAppContainer
import com.pitakaview.app.domain.EntryFormLogic
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.KinsenasPlanner
import com.pitakaview.app.domain.LoanMath
import com.pitakaview.app.domain.MoveForm
import com.pitakaview.app.domain.MoveFormLogic
import com.pitakaview.app.domain.MoveProblem
import com.pitakaview.app.domain.MoveTarget
import com.pitakaview.app.domain.Peso
import com.pitakaview.app.domain.TransferFee
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.domain.WalletShortException
import com.pitakaview.app.ui.OneAtATime
import com.pitakaview.app.ui.components.WalletShortDialog
import com.pitakaview.app.ui.components.DateChoice
import com.pitakaview.app.ui.components.FitakaButton
import com.pitakaview.app.ui.components.FitakaButtonStyle
import com.pitakaview.app.ui.components.FitakaConfirmDialog
import com.pitakaview.app.ui.components.FitakaScreen
import com.pitakaview.app.ui.components.FitakaTextField
import com.pitakaview.app.ui.components.MoneyInput
import com.pitakaview.app.ui.components.ProblemText
import com.pitakaview.app.ui.components.RevealRequest
import com.pitakaview.app.ui.icons.FitakaIcons
import com.pitakaview.app.ui.theme.FitakaTheme
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The words on the screen for each kind of section entry. */
object MoveText {
    const val DEPOSIT_TAKEN_OUT =
        "This cannot be deleted: some of it has already been taken out of this goal. Lower or delete what was taken out first."

    fun title(purpose: TxPurpose, direction: LoanDirection?, isEdit: Boolean): String = when (purpose) {
        TxPurpose.LOAN_PAYMENT -> when {
            isEdit -> "Edit payment"
            direction == LoanDirection.OWED_TO_ME -> "Payment received"
            else -> "Add a payment"
        }
        TxPurpose.LOAN_START -> "Loan money"
        TxPurpose.SAVINGS_DEPOSIT -> if (isEdit) "Edit savings entry" else "Add to savings"
        TxPurpose.SAVINGS_WITHDRAWAL -> if (isEdit) "Edit savings entry" else "Take out of savings"
        TxPurpose.BAON_RECEIVED -> "Baon received"
        TxPurpose.BAON_GIVEN -> "Baon given"
        else -> "Entry"
    }

    /** What the one wallet on the form means for this kind of entry. */
    fun walletLabel(purpose: TxPurpose, direction: LoanDirection?): String = when (purpose) {
        TxPurpose.LOAN_PAYMENT -> if (direction == LoanDirection.OWED_TO_ME) "Received in" else "Paid from"
        TxPurpose.LOAN_START -> if (direction == LoanDirection.OWED_TO_ME) "Taken from" else "Received in"
        TxPurpose.SAVINGS_DEPOSIT -> "Taken from"
        TxPurpose.SAVINGS_WITHDRAWAL -> "Put into"
        TxPurpose.BAON_RECEIVED -> "Received in"
        else -> "Paid from"
    }

    /** Baon received: the choice of the owner's own wallet it came out of (owner, 2026-12-03: "my baon comes from my salary"). */
    const val TAKEN_FROM = "Taken from"
    const val NO_WALLET = "No wallet"

    /**
     * Under "Taken from": what the pick does to the wallets. [source] is the name of the wallet it is taken from
     * (null: "No wallet"), [into] the one it is received in (null: none picked yet).
     */
    fun baonSource(source: String?, into: String?): String = when {
        source == null -> "No wallet: it is new money, only added to the wallet below."
        source == into -> "It stays in $source, only set aside as baon: no balance changes."
        into == null -> "It comes out of $source. It is your own money, so it is not counted as money in."
        else -> "It moves from $source into $into. It is your own money, so it is not counted as money in."
    }
}

/**
 * Adds or changes one entry that belongs to a loan, a savings goal or a baon. A new entry is given its
 * [purpose] and the id it belongs to ([linkId]); an existing one is found by [transactionId] and brings both.
 */
class MoveEditorViewModel(
    private val db: FitakaDatabase,
    private val ledger: LedgerRepository,
    private val settings: SettingsRepository,
    today: LocalDate,
    transactionId: Long?,
    purpose: TxPurpose?,
    linkId: Long?,
    draft: MoveDraft? = null,
    private val receiptStore: Receipts? = null,
    screenshots: (() -> ScreenshotReader)? = null,
    private val now: () -> Instant = Instant::now,
    /** Told the chat card's id once the payment it offered is saved. */
    private val onOfferSaved: (String) -> Unit = {},
) : ViewModel() {
    private val offerId = draft?.offerId

    val isEdit = transactionId != null
    val amount = TextFieldState()
    val note = TextFieldState()

    /** The entry's pictures, and "Fill in from a screenshot". */
    val pictures = FormPictures(receiptStore, screenshots)

    var walletId by mutableStateOf<Long?>(null)
        private set
    var date by mutableStateOf(today)
        private set
    // Worked out again as the owner types and picks, once Save has been tried: a mistake put right
    // stops being shown at once (until 2026-11-27 it stayed until the next Save).
    private var tried by mutableStateOf(false)
    val problems: Set<MoveProblem> by derivedStateOf { if (tried) target?.let { MoveFormLogic.problems(form(), it.purpose, mostCentavos, leastCentavos) }.orEmpty() else emptySet() }

    /**
     * Baon received: the owner's own wallet it was taken from, or null for "No wallet" (new money, as before this
     * choice came). A new entry starts from where this baon came from the last time.
     */
    var sourceWalletId by mutableStateOf<Long?>(null)
        private set

    /** Baon moved from one wallet into another: the fee charged for the move (TransferFee). Its own entry once saved, so only offered when adding. */
    val fee = TextFieldState()
    val feeOffered: Boolean by derivedStateOf { !isEdit && target?.let { MoveFormLogic.feeApplies(form(), it.purpose) } == true }

    /** What is on the form right now. */
    private fun form() = MoveForm(
        amount.text.toString(), walletId, date, note.text.toString(), kinsenasDay = kinsenasDay,
        sourceWalletId = sourceWalletId, feeText = if (isEdit) "" else fee.text.toString(),
    )

    /** [id] null means "No wallet": the baon is new money. */
    fun selectSource(id: Long?) {
        sourceWalletId = id
    }

    /** Goes up at each Save refused for a problem: the screen then brings the first one into view. */
    var refusedSaves by mutableIntStateOf(0)
        private set
    var saveError by mutableStateOf<String?>(null)
        private set
    var loaded by mutableStateOf(false)
        private set
    var done by mutableStateOf(false)
        private set
    private val saving = OneAtATime()

    /** What the entry belongs to; null until loaded. */
    var target by mutableStateOf<MoveTarget?>(null)
        private set

    /** The loan's other side, the goal's name or the baon's name. */
    var targetName by mutableStateOf("")
        private set

    /** One line of help under the wallet, e.g. where a deposit ends up. */
    var info by mutableStateOf<String?>(null)
        private set

    /** The most that can be taken out of a goal: what is saved in it. */
    var mostCentavos by mutableStateOf<Long?>(null)
        private set

    /** The least an old deposit can be lowered to: what has not been taken out of its goal since. */
    var leastCentavos by mutableStateOf<Long?>(null)
        private set

    /** False for an old deposit whose money has since been taken out of its goal. */
    var canDelete by mutableStateOf(true)
        private set

    private var existing: TransactionEntity? = null

    /**
     * For a payment toward a loan the owner owes: the pays it can be filed under (the one before this kinsenas, this one
     * and the next; KinsenasPlanner.paysAround), and the one picked (owner, 2026-12-01: "Pick the kinsenas when
     * logging"). Empty without paydays in Kita. Until the owner picks, the pick follows the payment's date.
     */
    var pays by mutableStateOf<List<LocalDate>>(emptyList())
        private set
    var kinsenasDay by mutableStateOf<LocalDate?>(null)
        private set
    private var kinsenasPicked = false
    private var schedules: List<PayScheduleEntity> = emptyList()

    private fun refreshPays() {
        if (schedules.isEmpty()) return
        if (!kinsenasPicked) kinsenasDay = KinsenasPlanner.payFor(schedules, date)
        pays = (KinsenasPlanner.paysAround(schedules, date) + listOfNotNull(kinsenasDay)).distinct().sorted()
    }

    fun selectKinsenas(day: LocalDate?) {
        kinsenasDay = day
        kinsenasPicked = true
        refreshPays()
    }

    val wallets: StateFlow<List<WalletEntity>> = db.walletDao().observeActiveWithBalance()
        .map { rows -> rows.map { it.wallet } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch {
            val tx = transactionId?.let { db.transactionDao().get(it) }
            val kind = tx?.purpose ?: purpose
            if (kind == null || kind !in MoveFormLogic.PURPOSES || (transactionId != null && tx == null)) {
                done = true // nothing this screen can show
                return@launch
            }
            existing = tx
            val active = db.walletDao().observeActiveWithBalance().first().map { it.wallet }
            var suggested: Long? = null
            var usualWallet: Long? = null
            var usualSource: Long? = null
            when (kind) {
                TxPurpose.LOAN_START, TxPurpose.LOAN_PAYMENT -> {
                    val row = (tx?.loanId ?: linkId)?.let { db.loanDao().observeWithPaid(it).first() }
                    if (row == null) {
                        done = true
                        return@launch
                    }
                    target = MoveTarget(kind, loanId = row.loan.id, loanDirection = row.loan.direction)
                    targetName = row.loan.counterparty
                    // A new payment starts at what is due next, or at all that is left.
                    suggested = LoanMath.nextDue(row.loan, row.paidCentavos)?.amountCentavos
                        ?: LoanMath.remaining(row.loan, row.paidCentavos).takeIf { it > 0 }
                }
                TxPurpose.SAVINGS_DEPOSIT, TxPurpose.SAVINGS_WITHDRAWAL -> {
                    val goal = (tx?.goalId ?: linkId)?.let { db.savingsGoalDao().observeProgressOf(it).first() }
                    if (goal == null) {
                        done = true
                        return@launch
                    }
                    target = MoveTarget(kind, goalId = goal.goalId, goalWalletId = goal.walletId)
                    targetName = goal.name
                    val kept = goal.walletId?.let { id -> db.walletDao().get(id)?.name }
                    // A goal below zero (made so before the ledger refused it) counts as nothing saved.
                    val saved = maxOf(goal.savedCentavos, 0)
                    if (kind == TxPurpose.SAVINGS_DEPOSIT) {
                        info = if (kept != null) "It moves into $kept, where this goal is kept." else "It stays in that wallet, set aside for this goal."
                        if (tx != null) {
                            // Lowering or removing an old deposit gives back money that may have been taken out since.
                            leastCentavos = (tx.amountCentavos - saved).takeIf { it > 0 }
                            canDelete = saved >= tx.amountCentavos
                        }
                    } else {
                        // Changing an old withdrawal may use the money it already took out.
                        mostCentavos = saved + (tx?.amountCentavos ?: 0)
                        info = "Saved in this goal: ${Peso.format(goal.savedCentavos)}"
                    }
                }
                else -> {
                    val baon = (tx?.baonId ?: linkId)?.let { db.baonDao().observe(it).first() }
                    if (baon == null) {
                        done = true
                        return@launch
                    }
                    target = MoveTarget(kind, baonId = baon.id)
                    targetName = baon.name
                    suggested = baon.amountCentavos
                    usualWallet = baon.walletId
                    // New baon received: taken from where this baon came from the last time (one row read).
                    if (tx == null && kind == TxPurpose.BAON_RECEIVED) {
                        usualSource = db.transactionDao().lastForBaon(baon.id, TxPurpose.BAON_RECEIVED)?.fromWalletId
                    }
                }
            }
            if (tx != null) {
                val form = MoveFormLogic.fromTransaction(tx)
                amount.setTextAndPlaceCursorAtEnd(form.amountText)
                note.setTextAndPlaceCursorAtEnd(form.note)
                walletId = form.walletId
                sourceWalletId = form.sourceWalletId
                date = form.date
                pictures.draft.load(ReceiptOwner.Entry(tx.id))
            } else {
                suggested?.let { amount.setTextAndPlaceCursorAtEnd(EntryFormLogic.plainAmount(it)) }
                val ids = active.map { it.id }
                walletId = usualWallet?.takeIf { it in ids } ?: settings.lastWalletId.first()?.takeIf { it in ids } ?: ids.firstOrNull()
                sourceWalletId = usualSource?.takeIf { it in ids }
                // Read from a screenshot (a payment toward a loan): its amount, day and words, and the screenshot.
                draft?.let { d ->
                    d.amountCentavos?.let { amount.setTextAndPlaceCursorAtEnd(EntryFormLogic.plainAmount(it)) }
                    d.dateEpochDay?.let { date = LocalDate.ofEpochDay(it) }
                    if (d.note.isNotBlank()) note.setTextAndPlaceCursorAtEnd(d.note)
                    d.fromWalletId?.let { walletId = it }
                    pictures.draft.addStaged(d.receiptFile)
                }
            }
            // Which pay a payment on a loan the owner owes came from: as filed, or this kinsenas for a new one.
            if (kind == TxPurpose.LOAN_PAYMENT && target?.loanDirection == LoanDirection.I_OWE) {
                schedules = db.payScheduleDao().observeActive().first()
                if (tx != null) {
                    kinsenasDay = tx.kinsenasDay
                    kinsenasPicked = true
                }
                refreshPays()
            }
            loaded = true
        }
    }

    fun selectWallet(id: Long?) {
        walletId = id
    }

    fun selectDate(value: LocalDate) {
        date = value
        refreshPays()
    }

    fun save() {
        val to = target ?: return
        val form = form()
        tried = true
        if (problems.isNotEmpty()) {
            refusedSaves++
            return
        }
        saving.launch(viewModelScope) {
            val tx = MoveFormLogic.toTransaction(form, to, existing, now())
            val feeCentavos = MoveFormLogic.feeCentavos(form, to.purpose) ?: 0
            val id: Long
            try {
                id = when {
                    existing != null -> ledger.update(tx).let { tx.id }
                    // The move and its fee are stored together or not at all. The two names are read only here.
                    feeCentavos > 0 -> ledger.addWithFee(tx, feeCentavos, TransferFee.note(walletName(tx.fromWalletId), walletName(tx.toWalletId)), now())
                    else -> ledger.add(tx)
                }
            } catch (e: WalletShortException) {
                // The wallet does not hold enough: nothing was saved, and the pop-up says to choose another.
                walletShort = e
                return@launch false
            } catch (e: IllegalArgumentException) {
                // The ledger refused the row. Say so instead of closing as if it had been saved.
                saveError = "This entry could not be saved: ${e.message}"
                return@launch false
            }
            form.walletId?.let { settings.setLastWalletId(it) }
            pictures.draft.commit(ReceiptOwner.Entry(id))
            offerId?.let(onOfferSaved)
            done = true
            true
        }
    }

    private suspend fun walletName(id: Long?): String = id?.let { db.walletDao().get(it)?.name } ?: "a wallet"

    /** Set when a Save or a Delete was refused because it would take a wallet below zero: the screen says so in a pop-up. */
    var walletShort by mutableStateOf<WalletShortException?>(null)
        private set

    fun dismissWalletShort() {
        walletShort = null
    }

    fun delete() {
        val tx = existing ?: return
        if (!canDelete) return
        viewModelScope.launch {
            try {
                receiptStore?.deleteFiles(ledger.delete(tx))
            } catch (e: WalletShortException) {
                // Money in that has since been used: taking it away would leave its wallet below zero. Nothing was removed.
                walletShort = e
                return@launch
            } catch (e: IllegalArgumentException) {
                // The ledger refused (the goal changed since this screen opened). Say so; nothing was removed.
                saveError = "This entry could not be deleted: ${e.message}"
                return@launch
            }
            done = true
        }
    }

    /** Puts the amount, day and words read from a screenshot into the form. */
    fun fillFromScreenshot(bytes: ByteArray) {
        viewModelScope.launch {
            pictures.readScreenshot(bytes) { result ->
                val (cents, day, words) = when (val o = result.offers.firstOrNull()) {
                    is Offer.Payment -> Triple(o.draft.amountCentavos, o.draft.dateEpochDay, o.draft.note)
                    is Offer.Entry -> Triple(o.draft.amountCentavos, o.draft.dateEpochDay, o.draft.note)
                    else -> return@readScreenshot false
                }
                cents?.let { amount.setTextAndPlaceCursorAtEnd(EntryFormLogic.plainAmount(it)) }
                day?.let { date = LocalDate.ofEpochDay(it) }
                if (words.isNotBlank() && note.text.isBlank()) note.setTextAndPlaceCursorAtEnd(words)
                true
            }
        }
    }
}

/** Everything the section-entry screen draws, apart from its two text fields. */
data class MoveEditorUi(
    val title: String,
    val subtitle: String,
    val walletLabel: String,
    val wallets: List<WalletEntity>,
    val walletId: Long?,
    val date: LocalDate,
    val today: LocalDate,
    val isEdit: Boolean,
    val info: String? = null,
    val mostCentavos: Long? = null,
    val leastCentavos: Long? = null,
    val canDelete: Boolean = true,
    val problems: Set<MoveProblem> = emptySet(),
    val saveError: String? = null,
    /** Goes up at each Save refused for a problem (see FitakaScreen's reveal). */
    val refusedSaves: Int = 0,
    /** A loan payment: the pays it can be filed under, and the one picked (null: none). Empty: no choice shown. */
    val pays: List<LocalDate> = emptyList(),
    val kinsenasDay: LocalDate? = null,
    /** Baon received: whether "Taken from" is offered, the wallet picked there (null: "No wallet"), and what that pick does. */
    val showSource: Boolean = false,
    val sourceWalletId: Long? = null,
    val sourceHint: String? = null,
    /** The words under the fee box; null when no fee is offered (nothing moves between two wallets, or an entry being changed). */
    val feeHint: String? = null,
)

@Composable
fun MoveEditorRoute(transactionId: Long?, purpose: TxPurpose?, linkId: Long?, onDone: () -> Unit, draft: MoveDraft? = null) {
    val container = LocalAppContainer.current
    val today by container.dayClock.today.collectAsStateWithLifecycle()
    val vm = viewModel {
        MoveEditorViewModel(
            container.database, container.ledger, container.settings, container.dayClock.today.value, transactionId, purpose, linkId,
            draft = draft, receiptStore = container.receipts, screenshots = { container.assistant.screenshotReader() },
            onOfferSaved = container.offerResults::saved,
        )
    }
    val canRead by container.assistant.ready.collectAsStateWithLifecycle(initialValue = false)
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    LaunchedEffect(vm.done) { if (vm.done) onDone() }
    val target = vm.target
    if (!vm.loaded || target == null) {
        Box(Modifier.fillMaxSize().background(FitakaTheme.colors.background))
        return
    }
    // Not saved: the wallet it takes money out of holds less. Said over the form, which stays as it was typed.
    WalletShortDialog(vm.walletShort, vm::dismissWalletShort)
    val isBaonReceived = target.purpose == TxPurpose.BAON_RECEIVED
    fun nameOf(id: Long?) = id?.let { picked -> wallets.firstOrNull { it.id == picked }?.name ?: "that wallet" }
    MoveEditorContent(
        ui = MoveEditorUi(
            showSource = isBaonReceived, sourceWalletId = vm.sourceWalletId,
            sourceHint = if (isBaonReceived) MoveText.baonSource(nameOf(vm.sourceWalletId), nameOf(vm.walletId)) else null,
            feeHint = if (vm.feeOffered) TransferFee.hint(nameOf(vm.sourceWalletId)) else null,
            refusedSaves = vm.refusedSaves,
            title = MoveText.title(target.purpose, target.loanDirection, vm.isEdit),
            subtitle = vm.targetName,
            walletLabel = MoveText.walletLabel(target.purpose, target.loanDirection),
            wallets = wallets, walletId = vm.walletId, date = vm.date, today = today, isEdit = vm.isEdit,
            info = vm.info, mostCentavos = vm.mostCentavos, leastCentavos = vm.leastCentavos, canDelete = vm.canDelete,
            problems = vm.problems, saveError = vm.saveError, pays = vm.pays, kinsenasDay = vm.kinsenasDay,
        ),
        amount = vm.amount, note = vm.note,
        onWallet = vm::selectWallet, onDate = vm::selectDate, onSave = vm::save, onDelete = vm::delete, onBack = onDone,
        onKinsenas = vm::selectKinsenas,
        fee = vm.fee, onSource = vm::selectSource,
        pictures = vm.pictures.ui(canRead),
        pictureActions = FormPicturesActions(onPicture = { vm.pictures.draft.add(it) }, onRemove = vm.pictures.draft::remove, onScreenshot = { vm.fillFromScreenshot(it) }),
    )
}

@Composable
fun MoveEditorContent(
    ui: MoveEditorUi,
    amount: TextFieldState,
    note: TextFieldState,
    onWallet: (Long?) -> Unit,
    onDate: (LocalDate) -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
    pictures: FormPicturesUi = FormPicturesUi(),
    pictureActions: FormPicturesActions = FormPicturesActions.None,
    onKinsenas: (LocalDate?) -> Unit = {},
    fee: TextFieldState = remember { TextFieldState() },
    onSource: (Long?) -> Unit = {},
) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val amountFocus = remember { FocusRequester() }

    // A question about something that cannot be undone is asked over the whole screen, not in the footer.
    if (confirmDelete) {
        FitakaConfirmDialog(
            title = "Delete this entry?",
            lines = listOf("It is removed from your totals. This cannot be undone."),
            confirmLabel = "Yes, delete",
            dismissLabel = "Keep",
            onConfirm = onDelete,
            onDismiss = { confirmDelete = false },
        )
    }

    FitakaScreen(
        title = ui.title,
        subtitle = ui.subtitle,
        reveal = RevealRequest.firstOf(
            ui.refusedSaves,
            "amount".takeIf { ui.problems.any { it != MoveProblem.WALLET && it != MoveProblem.FEE } },
            "wallet".takeIf { MoveProblem.WALLET in ui.problems },
            "fee".takeIf { MoveProblem.FEE in ui.problems },
        ),
        onBack = onBack,
        pinnedAction = {
            Column {
                if (ui.saveError != null) ProblemText(ui.saveError)
                FitakaButton("Save", onClick = onSave, modifier = Modifier.fillMaxWidth(), style = FitakaButtonStyle.Primary, icon = FitakaIcons.Check)
            }
        },
    ) {
        screenshotItem(pictures, pictureActions)
        item(key = "amount") {
            val tooMuch = MoveProblem.MORE_THAN_SAVED in ui.problems
            val tooLittle = MoveProblem.LESS_THAN_TAKEN_OUT in ui.problems
            FitakaTextField(
                state = amount, label = "Amount", modifier = Modifier.focusRequester(amountFocus), placeholder = "0.00", prefix = Peso.SIGN,
                isError = MoveProblem.AMOUNT in ui.problems || tooMuch || tooLittle,
                supportingText = when {
                    MoveProblem.AMOUNT in ui.problems -> "Enter an amount above ₱0.00"
                    tooMuch -> "Only ${Peso.format(ui.mostCentavos ?: 0)} is saved in this goal"
                    tooLittle -> "At least ${Peso.format(ui.leastCentavos ?: 0)}: the rest has already been taken out of this goal"
                    else -> null
                },
                inputTransformation = MoneyInput,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            // A new entry starts with the keyboard on the amount.
            if (!ui.isEdit) LaunchedEffect(Unit) { amountFocus.requestFocus() }
        }
        // Baon received: the owner's own wallet it came out of, before the one it lands in. "No wallet" is new money.
        if (ui.showSource) {
            item(key = "source") {
                WalletChoice(
                    MoveText.TAKEN_FROM, ui.wallets, ui.sourceWalletId, onSource,
                    noneLabel = MoveText.NO_WALLET, noneSelected = true, hint = ui.sourceHint,
                )
            }
        }
        item(key = "wallet") {
            WalletChoice(
                ui.walletLabel, ui.wallets, ui.walletId, onWallet,
                problem = if (MoveProblem.WALLET in ui.problems) "Pick a wallet" else null,
                hint = ui.info,
            )
        }
        if (ui.feeHint != null) {
            item(key = "fee") {
                val bad = MoveProblem.FEE in ui.problems
                FitakaTextField(
                    state = fee, label = TransferFee.LABEL, placeholder = "0.00", prefix = Peso.SIGN, isError = bad,
                    supportingText = if (bad) TransferFee.NOT_AN_AMOUNT else ui.feeHint,
                    inputTransformation = MoneyInput,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
        }
        item(key = "date") { DateChoice(ui.date, ui.today, onDate) }
        if (ui.pays.isNotEmpty()) {
            item(key = "kinsenas") { KinsenasChoice(ui.pays, ui.kinsenasDay, ui.date, onKinsenas) }
        }
        picturesItem(pictures, pictureActions)
        item(key = "note") { FitakaTextField(state = note, label = "Note", placeholder = "Optional") }
        if (ui.isEdit) {
            item(key = "delete") {
                if (ui.canDelete) {
                    FitakaButton("Delete entry", onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth())
                } else {
                    Text(MoveText.DEPOSIT_TAKEN_OUT, style = type.bodySmall, color = c.inkMuted)
                }
            }
        }
    }
}
