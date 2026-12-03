package com.pitakaview.app.ui.utang

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.data.db.dao.LoanWithPaid
import com.pitakaview.app.data.db.dao.RecentTransaction
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.data.db.entity.LoanGroupEntity
import com.pitakaview.app.data.db.entity.PayScheduleEntity
import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.data.prefs.SettingsRepository
import com.pitakaview.app.domain.AheadOption
import com.pitakaview.app.domain.KinsenasPlan
import com.pitakaview.app.domain.KinsenasPlanner
import com.pitakaview.app.domain.PulledPayment
import com.pitakaview.app.ui.OneAtATime
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import com.pitakaview.app.data.repo.LedgerRepository
import com.pitakaview.app.domain.GroupColor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.pitakaview.app.di.LocalAppContainer
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.LoanMath
import com.pitakaview.app.domain.Peso
import com.pitakaview.app.domain.WalletShortException
import com.pitakaview.app.ui.components.WalletShortDialog
import com.pitakaview.app.ui.components.EmptyState
import com.pitakaview.app.ui.components.FitakaButton
import com.pitakaview.app.ui.components.FitakaButtonStyle
import com.pitakaview.app.ui.components.FitakaCard
import com.pitakaview.app.ui.components.FitakaIconButton
import com.pitakaview.app.ui.components.FitakaScreen
import com.pitakaview.app.ui.components.MainPageActions
import com.pitakaview.app.ui.components.SectionHeader
import com.pitakaview.app.ui.icons.FitakaIcons
import com.pitakaview.app.ui.ledger.MonthLedgerBuilder
import com.pitakaview.app.ui.mascot.SleepyAlkansya
import com.pitakaview.app.ui.sections.DetailAction
import com.pitakaview.app.ui.sections.ItemDetailContent
import com.pitakaview.app.ui.sections.ItemDetailUi
import com.pitakaview.app.ui.sections.SectionItemCard
import com.pitakaview.app.ui.sections.SectionTotalsCard
import com.pitakaview.app.ui.sections.dateInText
import com.pitakaview.app.ui.theme.FitakaTheme
import com.pitakaview.app.ui.theme.Section
import com.pitakaview.app.ui.theme.tagline
import java.time.LocalDate
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** One loan as the Utang tab lists it. */
data class LoanRowUi(
    val id: Long,
    val who: String,
    val leftCentavos: Long,
    val status: String,
    val fraction: Float,
)

/** Everything the Utang tab shows, from one query. */
data class UtangUi(
    val iOweCentavos: Long = 0,
    val owedToMeCentavos: Long = 0,
    val iOwe: List<LoanRowUi> = emptyList(),
    val owedToMe: List<LoanRowUi> = emptyList(),
    val settled: List<LoanRowUi> = emptyList(),
    val loaded: Boolean = false,
    /**
     * The cards the two open lists are drawn as: [iOwe] and [owedToMe] with the loans of one platform under one
     * group card (owner, 2026-12-01). Settled loans stay one by one.
     */
    val iOweItems: List<UtangItem> = iOwe.map { UtangItem.One(it) },
    val owedToMeItems: List<UtangItem> = owedToMe.map { UtangItem.One(it) },
    /** What to pay from this pay and the next (KinsenasPlanner), and whether any payday is set up in Kita. */
    val kinsenas: KinsenasPlan = KinsenasPlan(),
    val hasPaydays: Boolean = false,
    /** The wallets "Pay all" can pay from, and the one picked (at first the one the pay lands in). */
    val wallets: List<WalletEntity> = emptyList(),
    val payFromWalletId: Long? = null,
) {
    val isEmpty: Boolean get() = iOwe.isEmpty() && owedToMe.isEmpty() && settled.isEmpty()
}

object UtangUiBuilder {
    fun build(
        loans: List<LoanWithPaid>,
        today: LocalDate,
        groups: List<LoanGroupEntity> = emptyList(),
        schedules: List<PayScheduleEntity> = emptyList(),
        pulled: Set<PulledPayment> = emptySet(),
        paidByDay: Map<LocalDate, Long> = emptyMap(),
    ): UtangUi {
        val (settled, open) = loans.partition { LoanMath.isSettled(it.loan, it.paidCentavos) }
        // Soonest due first; loans with no date after those, oldest first.
        val byDue = open.sortedWith(compareBy<LoanWithPaid> { LoanMath.nextDue(it.loan, it.paidCentavos)?.date ?: LocalDate.MAX }.thenBy { it.loan.id })
        fun loans(direction: LoanDirection) = byDue.filter { it.loan.direction == direction }
        fun rows(direction: LoanDirection) = loans(direction).map { row(it, today) }
        fun left(direction: LoanDirection) = open.filter { it.loan.direction == direction }.sumOf { LoanMath.remaining(it.loan, it.paidCentavos) }
        return UtangUi(
            iOweCentavos = left(LoanDirection.I_OWE),
            owedToMeCentavos = left(LoanDirection.OWED_TO_ME),
            iOwe = rows(LoanDirection.I_OWE),
            owedToMe = rows(LoanDirection.OWED_TO_ME),
            settled = settled.sortedByDescending { it.loan.id }.map { row(it, today) },
            loaded = true,
            iOweItems = LoanGroupBuilder.items(loans(LoanDirection.I_OWE), groups, today),
            owedToMeItems = LoanGroupBuilder.items(loans(LoanDirection.OWED_TO_ME), groups, today),
            kinsenas = KinsenasPlanner.plan(today, schedules, open, pulled, paidByDay),
            hasPaydays = schedules.any { it.isActive },
        )
    }

    fun row(row: LoanWithPaid, today: LocalDate) = LoanRowUi(
        id = row.loan.id,
        who = row.loan.counterparty,
        leftCentavos = LoanMath.remaining(row.loan, row.paidCentavos).coerceAtLeast(0),
        status = status(row.loan, row.paidCentavos, today),
        fraction = LoanMath.paidFraction(row.loan, row.paidCentavos),
    )

    /** "₱2,000.00 due Dec 5", "Overdue since Nov 20", "No due date", "Paid in full", "Marked settled". */
    fun status(loan: LoanEntity, paidCentavos: Long, today: LocalDate): String {
        if (LoanMath.remaining(loan, paidCentavos) <= 0) return "Paid in full"
        if (loan.closedAt != null) return "Marked settled"
        val due = LoanMath.nextDue(loan, paidCentavos) ?: return "No due date"
        val day = dateInText(due.date, today)
        val overdue = due.date < today
        return when {
            due.isInstallment && overdue -> "${Peso.format(due.amountCentavos)} overdue since $day"
            due.isInstallment -> "${Peso.format(due.amountCentavos)} due $day"
            overdue -> "Overdue since $day"
            else -> "Due $day"
        }
    }

    /** A loan's own screen. */
    fun detail(row: LoanWithPaid, entries: List<RecentTransaction>, today: LocalDate): ItemDetailUi {
        val loan = row.loan
        val owe = loan.direction == LoanDirection.I_OWE
        return ItemDetailUi(
            title = loan.counterparty,
            subtitle = if (owe) "You owe" else "Owes you",
            section = Section.UTANG,
            amountCaption = if (owe) "Left to pay" else "Left to collect",
            amountCentavos = LoanMath.remaining(loan, row.paidCentavos).coerceAtLeast(0),
            lines = listOfNotNull(
                "${if (owe) "Paid" else "Collected"} ${Peso.format(row.paidCentavos)} of ${Peso.format(loan.totalPayableCentavos)}",
                // Counted above, but in no wallet and in none of the entries below: say where it is.
                if (loan.paidBeforeCentavos > 0) "${Peso.format(loan.paidBeforeCentavos)} of it before Fitaka" else null,
                status(loan, row.paidCentavos, today),
                loan.note,
            ),
            fraction = LoanMath.paidFraction(loan, row.paidCentavos),
            days = MonthLedgerBuilder.groupByDay(entries),
        )
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class UtangViewModel(
    db: FitakaDatabase,
    private val today: StateFlow<LocalDate>,
    private val ledger: LedgerRepository? = null,
    private val settings: SettingsRepository? = null,
    private val now: () -> Instant = Instant::now,
) : ViewModel() {
    /** What the kinsenas card needs besides the loans: paydays, wallets, payments moved in, and what each pay paid. */
    private data class Pays(
        val schedules: List<PayScheduleEntity>,
        val wallets: List<WalletEntity>,
        val pulled: Set<PulledPayment>,
        val paid: Map<LocalDate, Long>,
    )

    private val pays = today.flatMapLatest { day ->
        combine(
            db.payScheduleDao().observeActive(),
            db.walletDao().observeActiveWithBalance(),
            settings?.kinsenasAhead ?: flowOf(emptySet()),
            db.transactionDao().observeKinsenasPaid(since = day),
        ) { schedules, wallets, pulled, paid ->
            Pays(schedules, wallets.map { it.wallet }, pulled.mapNotNull(PulledPayment::parse).toSet(), paid.associate { it.day to it.centavos })
        }
    }

    /** The wallet picked to pay from; until one is, the one the pay lands in (the first payday's), else the first. */
    private val picked = MutableStateFlow<Long?>(null)

    val ui: StateFlow<UtangUi> = combine(db.loanDao().observeAllWithPaid(), db.loanGroupDao().observeAll(), today, pays, picked) { loans, groups, day, p, pick ->
        val ids = p.wallets.map { it.id }
        val payFrom = pick?.takeIf { it in ids } ?: p.schedules.firstOrNull { it.isActive && it.walletId in ids }?.walletId ?: ids.firstOrNull()
        UtangUiBuilder.build(loans, day, groups, p.schedules, p.pulled, p.paid).copy(wallets = p.wallets, payFromWalletId = payFrom)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UtangUi())

    private val paying = OneAtATime()

    /** Set when Pay all was refused because the wallet picked would go below zero: the screen says so in a pop-up. */
    private val _walletShort = MutableStateFlow<WalletShortException?>(null)
    val walletShort: StateFlow<WalletShortException?> = _walletShort

    fun dismissWalletShort() {
        _walletShort.value = null
    }

    fun payFrom(walletId: Long) {
        picked.value = walletId
    }

    /** Pays everything in this kinsenas from the wallet picked, filed under its payday; a second tap does nothing. */
    fun payAll() {
        val shown = ui.value
        val k = shown.kinsenas.kinsenas.firstOrNull() ?: return
        val wallet = shown.payFromWalletId ?: return
        if (k.items.isEmpty()) return
        paying.launch(viewModelScope) {
            try {
                ledger?.payKinsenas(k.items, wallet, today.value, k.payday, now())
            } catch (e: WalletShortException) {
                // The wallet picked does not hold them all: none was paid, and the pop-up says to choose another.
                _walletShort.value = e
                return@launch false
            }
            // What was moved in is paid now: forget it.
            val paidLoans = k.items.map { it.loanId }.toSet()
            settings?.updateKinsenasAhead { keys -> keys.filterNot { PulledPayment.parse(it)?.loanId in paidLoans }.toSet() }
            true
        }
    }

    /** Moves a later payment into this kinsenas, to be paid ahead from this pay. */
    fun payAhead(option: AheadOption) {
        viewModelScope.launch { settings?.updateKinsenasAhead { it + PulledPayment(option.loanId, option.due).key() } }
    }

    /** Moves the latest payment moved in for [loanId] back to its own pay. */
    fun moveBack(loanId: Long) {
        val item = ui.value.kinsenas.kinsenas.firstOrNull()?.items?.firstOrNull { it.loanId == loanId } ?: return
        val last = item.aheadDues.maxOrNull() ?: return
        viewModelScope.launch { settings?.updateKinsenasAhead { it - PulledPayment(loanId, last).key() } }
    }

    /** The groups unfolded on screen: closed when Utang opens, kept while the owner looks at a loan and comes back. */
    private val _open = MutableStateFlow<Set<Long>>(emptySet())
    val open: StateFlow<Set<Long>> = _open

    fun toggle(groupId: Long) = _open.update { if (groupId in it) it - groupId else it + groupId }

    fun setColor(groupId: Long, color: GroupColor) {
        viewModelScope.launch { ledger?.setGroupColor(groupId, color) }
    }
}

@Composable
fun UtangRoute(onAdd: () -> Unit, onOpen: (Long) -> Unit, onSearch: () -> Unit, onOpenSettings: () -> Unit, onAddPayday: () -> Unit = {}) {
    val container = LocalAppContainer.current
    val vm = viewModel { UtangViewModel(container.database, container.dayClock.today, container.ledger, container.settings) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val open by vm.open.collectAsStateWithLifecycle()
    val today by container.dayClock.today.collectAsStateWithLifecycle()
    val walletShort by vm.walletShort.collectAsStateWithLifecycle()
    // Pay all refused: the wallet picked holds less than this kinsenas asks for. Nothing was paid.
    WalletShortDialog(walletShort, vm::dismissWalletShort)
    UtangContent(
        ui, onAdd, onOpen, onSearch, onOpenSettings, openGroups = open, onToggleGroup = vm::toggle, onGroupColor = vm::setColor,
        today = today, onPayFrom = vm::payFrom, onPayAll = vm::payAll, onAddPayday = onAddPayday, onPayAhead = vm::payAhead, onMoveBack = vm::moveBack,
    )
}

@Composable
fun UtangContent(
    ui: UtangUi,
    onAdd: () -> Unit,
    onOpen: (Long) -> Unit,
    onSearch: () -> Unit,
    onOpenSettings: () -> Unit = {},
    openGroups: Set<Long> = emptySet(),
    onToggleGroup: (Long) -> Unit = {},
    onGroupColor: (Long, GroupColor) -> Unit = { _, _ -> },
    today: LocalDate = LocalDate.now(),
    onPayFrom: (Long) -> Unit = {},
    onPayAll: () -> Unit = {},
    onAddPayday: () -> Unit = {},
    onPayAhead: (AheadOption) -> Unit = {},
    onMoveBack: (Long) -> Unit = {},
) {
    val section = Section.UTANG
    FitakaScreen(
        title = section.label,
        subtitle = section.tagline,
        showLogo = true,
        actions = { MainPageActions(onSearch, onOpenSettings) },
    ) {
        item(key = "totals") { SectionTotalsCard(section, listOf("You owe" to ui.iOweCentavos, "Owed to you" to ui.owedToMeCentavos)) }
        // What to pay from each pay: only while there is something owed.
        if (ui.iOwe.isNotEmpty()) {
            item(key = "kinsenas") {
                KinsenasCard(
                    ui.kinsenas, ui.hasPaydays, today, ui.wallets, ui.payFromWalletId,
                    onPayFrom = onPayFrom, onPayAll = onPayAll, onAddPayday = onAddPayday, onPayAhead = onPayAhead, onMoveBack = onMoveBack,
                )
            }
        }
        item(key = "add") {
            FitakaButton("Add a loan", onClick = onAdd, modifier = Modifier.fillMaxWidth(), style = FitakaButtonStyle.Primary, icon = FitakaIcons.Add)
        }
        if (ui.loaded && ui.isEmpty) {
            item(key = "empty") {
                FitakaCard(Modifier.fillMaxWidth()) { EmptyState("No loans", "Add money you borrowed or lent, and its payments are tracked here.", mascot = SleepyAlkansya) }
            }
        }
        val lists = listOf("You owe" to ui.iOweItems, "Owed to you" to ui.owedToMeItems, "Settled" to ui.settled.map { UtangItem.One(it) })
        for ((title, cards) in lists) {
            if (cards.isEmpty()) continue
            item(key = "title-$title") { SectionHeader(title) }
            // A group can be under both "You owe" and "Owed to you" (a platform it was lent through, too): keyed per list.
            items(cards, key = { "$title-${it.key}" }) { card ->
                when (card) {
                    is UtangItem.One -> {
                        val loan = card.loan
                        SectionItemCard(
                            section, title = loan.who, amount = Peso.format(loan.leftCentavos), amountCaption = "left",
                            lines = listOf(loan.status), fraction = loan.fraction, onClick = { onOpen(loan.id) },
                        )
                    }
                    is UtangItem.Group -> LoanGroupCard(
                        card.group,
                        expanded = card.group.id in openGroups,
                        onToggle = { onToggleGroup(card.group.id) },
                        onOpen = onOpen,
                        onColor = { onGroupColor(card.group.id, it) },
                    )
                }
            }
        }
    }
}

// ---------- one loan ----------

class LoanDetailViewModel(db: FitakaDatabase, loanId: Long, today: StateFlow<LocalDate>) : ViewModel() {
    /** Null while loading; [Gone] once the loan no longer exists. */
    val state: StateFlow<LoanDetailState?> = combine(
        db.loanDao().observeWithPaid(loanId),
        db.transactionDao().observeForLoan(loanId),
        today,
    ) { row, entries, day ->
        if (row == null) {
            LoanDetailState.Gone
        } else {
            LoanDetailState.Shown(UtangUiBuilder.detail(row, entries, day), row.loan.direction, LoanMath.isSettled(row.loan, row.paidCentavos))
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

sealed interface LoanDetailState {
    data object Gone : LoanDetailState
    data class Shown(val ui: ItemDetailUi, val direction: LoanDirection, val settled: Boolean) : LoanDetailState
}

@Composable
fun LoanDetailRoute(loanId: Long, onBack: () -> Unit, onEdit: () -> Unit, onAddPayment: () -> Unit, onOpenEntry: (Long) -> Unit) {
    val container = LocalAppContainer.current
    val vm = viewModel { LoanDetailViewModel(container.database, loanId, container.dayClock.today) }
    val state by vm.state.collectAsStateWithLifecycle()
    val today by container.dayClock.today.collectAsStateWithLifecycle()
    when (val shown = state) {
        null -> Box(Modifier.fillMaxSize().background(FitakaTheme.colors.background))
        LoanDetailState.Gone -> LaunchedEffect(Unit) { onBack() }
        is LoanDetailState.Shown -> ItemDetailContent(
            ui = shown.ui,
            today = today,
            actions = listOf(
                DetailAction(
                    if (shown.direction == LoanDirection.I_OWE) "Add a payment" else "Payment received",
                    onAddPayment, primary = true, enabled = !shown.settled,
                ),
            ),
            editLabel = "Edit loan",
            onEdit = onEdit,
            onOpenEntry = onOpenEntry,
            onBack = onBack,
        )
    }
}
