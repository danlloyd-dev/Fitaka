package com.pitakaview.app.ui.entry

import com.pitakaview.app.ui.receipts.screenshotItem
import com.pitakaview.app.ui.receipts.picturesItem
import com.pitakaview.app.ui.receipts.FormPicturesUi
import com.pitakaview.app.ui.receipts.FormPicturesActions
import com.pitakaview.app.ui.receipts.FormPictures
import com.pitakaview.app.receipts.Receipts
import com.pitakaview.app.receipts.ReceiptOwner
import com.pitakaview.app.assistant.ScreenshotReader
import com.pitakaview.app.assistant.Offer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pitakaview.app.assistant.EntryDraft
import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.data.db.entity.BaonEntity
import com.pitakaview.app.data.db.entity.CategoryEntity
import com.pitakaview.app.data.db.entity.TransactionEntity
import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.data.prefs.SettingsRepository
import com.pitakaview.app.data.repo.LedgerRepository
import com.pitakaview.app.domain.BaonDirection
import com.pitakaview.app.domain.CategoryKind
import com.pitakaview.app.domain.EntryForm
import com.pitakaview.app.domain.EntryFormLogic
import com.pitakaview.app.domain.EntryKind
import com.pitakaview.app.domain.EntryProblem
import com.pitakaview.app.domain.TransferFee
import com.pitakaview.app.domain.WalletShortException
import com.pitakaview.app.domain.isOwnMove
import com.pitakaview.app.ui.OneAtATime
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Quick entry: holds what is being typed, checks it with [EntryFormLogic], and saves through the
 * ledger. [transactionId] null means a new entry; otherwise that row is loaded for editing.
 */
class EntryEditorViewModel(
    private val db: FitakaDatabase,
    private val ledger: LedgerRepository,
    private val settings: SettingsRepository,
    today: LocalDate,
    transactionId: Long?,
    startKind: EntryKind,
    payScheduleId: Long? = null,
    startBaonId: Long? = null,
    /** An entry the assistant filled in from a sentence: the form starts from it, and only Save stores it. */
    draft: EntryDraft? = null,
    private val receiptStore: Receipts? = null,
    screenshots: (() -> ScreenshotReader)? = null,
    private val now: () -> Instant = Instant::now,
    /** Told the chat card's id once the entry it offered is saved. */
    private val onOfferSaved: (String) -> Unit = {},
) : ViewModel() {
    private val offerId = draft?.offerId

    val isEdit = transactionId != null
    val amount = TextFieldState()
    val note = TextFieldState()

    /** The entry's pictures, and "Fill in from a screenshot". */
    val pictures = FormPictures(receiptStore, screenshots)

    var kind by mutableStateOf(startKind)
        private set
    var categoryId by mutableStateOf<Long?>(null)
        private set
    var fromWalletId by mutableStateOf<Long?>(null)
        private set
    var toWalletId by mutableStateOf<Long?>(null)
        private set
    var date by mutableStateOf(today)
        private set

    /** Shown only after a Save attempt, so the form does not nag while you are still typing. */
    // Worked out again as the owner types and picks, once Save has been tried: a mistake put right
    // stops being shown at once (until 2026-11-27 it stayed until the next Save).
    private var tried by mutableStateOf(false)
    val problems: Set<EntryProblem> by derivedStateOf { if (tried) EntryFormLogic.problems(form()) else emptySet() }

    /** Goes up at each Save refused for a problem: the screen then brings the first one into view. */
    var refusedSaves by mutableIntStateOf(0)
        private set
    var saveError by mutableStateOf<String?>(null)
        private set

    /** False when the row belongs to another section (loan, baon, savings) and is edited there. */
    var editable by mutableStateOf(true)
        private set
    var loaded by mutableStateOf(false)
        private set
    var done by mutableStateOf(false)
        private set
    private val saving = OneAtATime()

    private var existing: TransactionEntity? = null

    /** The pay schedule this entry is the pay received for, if any. Saved with an income entry. */
    private var linkedScheduleId: Long? = null

    /** That schedule's name, for the line under the title. */
    var paydayName by mutableStateOf<String?>(null)
        private set

    /** Opened from a payday's "Received" button: it is income, so the kind is not offered. */
    val kindLocked = payScheduleId != null && transactionId == null

    /** Null unless the entry opened is half of a move between the owner's own wallets; then whether it stays one. */
    var ownMove by mutableStateOf<Boolean?>(null)
        private set

    fun selectOwnMove(stays: Boolean) {
        if (ownMove != null) ownMove = stays
    }

    /** The baon this spending is paid out of, if any. It then counts against what is left of that baon. */
    var baonId by mutableStateOf<Long?>(null)
        private set

    /** The baon the owner receives and has not stopped: the ones spending can be charged to. */
    val baons: StateFlow<List<BaonEntity>> = db.baonDao().observeActive()
        .map { rows -> rows.filter { it.direction == BaonDirection.RECEIVE } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val wallets: StateFlow<List<WalletEntity>> = db.walletDao().observeActiveWithBalance()
        .map { rows -> rows.map { it.wallet } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val expenseCategories: StateFlow<List<CategoryEntity>> = db.categoryDao().observeActive(CategoryKind.EXPENSE)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val incomeCategories: StateFlow<List<CategoryEntity>> = db.categoryDao().observeActive(CategoryKind.INCOME)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch {
            val tx = transactionId?.let { db.transactionDao().get(it) }
            if (tx != null) {
                existing = tx
                val form = EntryFormLogic.fromTransaction(tx)
                if (form == null) {
                    editable = false
                } else {
                    kind = form.kind
                    amount.setTextAndPlaceCursorAtEnd(form.amountText)
                    note.setTextAndPlaceCursorAtEnd(form.note)
                    categoryId = form.categoryId
                    fromWalletId = form.fromWalletId
                    toWalletId = form.toWalletId
                    date = form.date
                    linkedScheduleId = form.payScheduleId
                    baonId = form.baonId
                    if (form.ownMove) ownMove = true
                    paydayName = form.payScheduleId?.let { db.payScheduleDao().get(it) }?.name
                    pictures.draft.load(ReceiptOwner.Entry(tx.id))
                }
            } else {
                // Offer the wallet used last time; fall back to the first wallet.
                val active = db.walletDao().observeActiveWithBalance().first().map { it.wallet.id }
                val preferred = settings.lastWalletId.first()?.takeIf { it in active } ?: active.firstOrNull()
                fromWalletId = preferred
                toWalletId = if (startKind == EntryKind.TRANSFER) active.firstOrNull { it != preferred } else preferred
                // Pay received for a payday: start from what the schedule expects. Every part can still be changed.
                payScheduleId?.let { db.payScheduleDao().get(it) }?.let { schedule ->
                    kind = EntryKind.INCOME
                    amount.setTextAndPlaceCursorAtEnd(EntryFormLogic.plainAmount(schedule.expectedAmountCentavos))
                    categoryId = schedule.categoryId
                    if (schedule.walletId in active) toWalletId = schedule.walletId
                    linkedScheduleId = schedule.id
                    paydayName = schedule.name
                }
                // Opened from a baon's "Spend" button: charge it to that baon and offer its usual wallet.
                startBaonId?.let { db.baonDao().observe(it).first() }?.let { baon ->
                    baonId = baon.id
                    baon.walletId?.takeIf { it in active }?.let { fromWalletId = it }
                }
                // Filled in by the assistant. A wallet or category that is gone since is left to the owner to pick.
                draft?.let { d ->
                    kind = d.kind
                    d.amountCentavos?.let { amount.setTextAndPlaceCursorAtEnd(EntryFormLogic.plainAmount(it)) }
                    note.setTextAndPlaceCursorAtEnd(d.note)
                    val kindOfCategory = if (d.kind == EntryKind.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                    categoryId = d.categoryId?.let { db.categoryDao().get(it) }?.takeIf { !it.isArchived && it.kind == kindOfCategory }?.id
                    d.fromWalletId?.takeIf { it in active }?.let { fromWalletId = it }
                    d.toWalletId?.takeIf { it in active }?.let { toWalletId = it }
                    if (d.kind == EntryKind.TRANSFER && toWalletId == fromWalletId) toWalletId = active.firstOrNull { it != fromWalletId }
                    d.dateEpochDay?.let { date = LocalDate.ofEpochDay(it) }
                    pictures.draft.addStaged(d.receiptFile)
                }
            }
            loaded = true
        }
    }

    fun selectKind(newKind: EntryKind) {
        if (newKind == kind) return
        val current = if (kind == EntryKind.INCOME) toWalletId else fromWalletId
        kind = newKind
        categoryId = null // Gastos and Kita have different categories
        when (newKind) {
            EntryKind.EXPENSE -> fromWalletId = current
            EntryKind.INCOME -> toWalletId = current
            EntryKind.TRANSFER -> {
                fromWalletId = current
                toWalletId = wallets.value.firstOrNull { it.id != current }?.id
            }
        }
        // Another kind of entry starts fresh: its problems are shown after its own Save.
        tried = false
    }

    fun selectCategory(id: Long) {
        categoryId = id
    }

    fun selectFromWallet(id: Long) {
        fromWalletId = id
    }

    fun selectToWallet(id: Long) {
        toWalletId = id
    }

    fun selectDate(newDate: LocalDate) {
        date = newDate
    }

    /** [id] null means the spending is not paid out of a baon. */
    fun selectBaon(id: Long?) {
        baonId = id
    }

    /**
     * A new transfer: the fee charged for it (owner, 2026-12-03). It comes out of the From wallet and is saved as its
     * own spending entry under Fees (TransferFee), so it is only offered when the transfer is added.
     */
    val fee = TextFieldState()

    /** What is on the form right now. */
    private fun form() = EntryForm(
        kind = kind, amountText = amount.text.toString(), categoryId = categoryId,
        fromWalletId = fromWalletId, toWalletId = toWalletId, date = date, note = note.text.toString(),
        payScheduleId = linkedScheduleId,
        baonId = if (kind == EntryKind.EXPENSE) baonId else null,
        ownMove = ownMove == true,
        feeText = if (isEdit) "" else fee.text.toString(),
    )

    private suspend fun walletName(id: Long?): String = id?.let { db.walletDao().get(it)?.name } ?: "a wallet"

    fun save() {
        val form = form()
        tried = true
        if (problems.isNotEmpty()) {
            refusedSaves++
            return
        }
        saving.launch(viewModelScope) {
            val tx = EntryFormLogic.toTransaction(form, existing, now())
            val feeCentavos = EntryFormLogic.feeCentavos(form) ?: 0
            val id: Long
            try {
                val was = existing
                id = when {
                    // A transfer and its fee are stored together or not at all. The two names are read only here.
                    was == null && feeCentavos > 0 ->
                        ledger.addWithFee(tx, feeCentavos, TransferFee.note(walletName(tx.fromWalletId), walletName(tx.toWalletId)), now())
                    was == null -> ledger.add(tx)
                    // A half that is no longer one takes its other half back with it, in one step.
                    was.purpose.isOwnMove -> ledger.updateHalf(was, tx).let { tx.id }
                    else -> ledger.update(tx).let { tx.id }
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
            (tx.fromWalletId ?: tx.toWalletId)?.let { settings.setLastWalletId(it) }
            pictures.draft.commit(ReceiptOwner.Entry(id))
            offerId?.let(onOfferSaved)
            done = true
            true
        }
    }

    /** Set when a Save or a Delete was refused because it would take a wallet below zero: the screen says so in a pop-up. */
    var walletShort by mutableStateOf<WalletShortException?>(null)
        private set

    fun dismissWalletShort() {
        walletShort = null
    }

    fun delete() {
        val tx = existing ?: return
        viewModelScope.launch {
            // Its pictures' rows go with it; their files are deleted once the entry is gone.
            val pictures = try {
                ledger.delete(tx)
            } catch (e: WalletShortException) {
                // Money in that has since been used: taking it away would leave its wallet below zero. Nothing was removed.
                walletShort = e
                return@launch
            }
            receiptStore?.deleteFiles(pictures)
            done = true
        }
    }

    /** Puts an entry read from a screenshot into the form; any part it could not read stays as it was. */
    fun fillFromScreenshot(bytes: ByteArray) {
        viewModelScope.launch {
            pictures.readScreenshot(bytes) { result ->
                val d = result.offers.filterIsInstance<Offer.Entry>().firstOrNull()?.draft ?: return@readScreenshot false
                if (!kindLocked && ownMove == null) selectKind(d.kind)
                d.amountCentavos?.let { amount.setTextAndPlaceCursorAtEnd(EntryFormLogic.plainAmount(it)) }
                if (d.note.isNotBlank() && note.text.isBlank()) note.setTextAndPlaceCursorAtEnd(d.note)
                val categories = if (kind == EntryKind.INCOME) incomeCategories.value else expenseCategories.value
                d.categoryId?.takeIf { id -> categories.any { it.id == id } }?.let { categoryId = it }
                val ids = wallets.value.map { it.id }
                d.fromWalletId?.takeIf { it in ids }?.let { fromWalletId = it }
                d.toWalletId?.takeIf { it in ids }?.let { toWalletId = it }
                d.dateEpochDay?.let { date = LocalDate.ofEpochDay(it) }
                true
            }
        }
    }
}
