package com.pitakaview.app.ui.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.di.LocalAppContainer
import com.pitakaview.app.domain.PaydayTracker
import com.pitakaview.app.ui.components.AmountText
import com.pitakaview.app.ui.components.EmptyState
import com.pitakaview.app.ui.components.FitakaCard
import com.pitakaview.app.ui.components.FitakaChip
import com.pitakaview.app.ui.components.FitakaDivider
import com.pitakaview.app.ui.components.FitakaListItem
import com.pitakaview.app.ui.components.FitakaScreen
import com.pitakaview.app.ui.components.Gloss
import com.pitakaview.app.ui.components.MainPageActions
import com.pitakaview.app.ui.components.SectionBadge
import com.pitakaview.app.ui.components.SectionHeader
import com.pitakaview.app.ui.components.sketchBox
import com.pitakaview.app.ui.home.friendlyDate
import com.pitakaview.app.ui.icons.icon
import com.pitakaview.app.ui.ledger.EntryListItem
import com.pitakaview.app.ui.ledger.MonthOffset
import com.pitakaview.app.ui.ledger.MonthSwitcher
import com.pitakaview.app.ui.ledger.TransferBadge
import com.pitakaview.app.ui.ledger.entriesText
import com.pitakaview.app.ui.ledger.ledgerSubtitle
import com.pitakaview.app.ui.theme.FitakaColors
import com.pitakaview.app.ui.theme.FitakaDimens
import com.pitakaview.app.ui.theme.FitakaTheme
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/** The words under the Calendar tab's title. */
const val CALENDAR_TAGLINE = "Every entry, and what is coming"

/** What the Calendar tab shows: the month (after the filter), the day picked in it, and the kinds picked. */
data class CalendarUi(val month: CalendarMonth, val selected: LocalDate, val kinds: Set<CalendarKind>)

/**
 * The Calendar tab (owner, 2026-12-01: "a global calendar viewer that will see all my activities and upcoming
 * pays", with a filter by type). One query for the month's rows, plus the five small tables the Kita, Utang
 * and Baon tabs read for paydays, loans and baon; the coming-up dates are worked out from those, not stored.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CalendarViewModel(private val db: FitakaDatabase, today: StateFlow<LocalDate>, private val zone: ZoneId = ZoneId.systemDefault()) : ViewModel() {
    private val month = MonthOffset()
    private val picked = MutableStateFlow<LocalDate?>(null)
    private val kinds = MutableStateFlow<Set<CalendarKind>>(emptySet())

    private fun plans(day: LocalDate): Flow<CalendarPlans> = combine(
        db.payScheduleDao().observeActive(),
        db.transactionDao().observePayReceipts(since = day.minusDays(PaydayTracker.LOOK_BACK_DAYS)),
        db.loanDao().observeOpen(),
        db.baonDao().observeActive(),
        db.transactionDao().observeBaonActivity(since = day.minusDays(CalendarBuilder.BAON_LOOK_BACK_DAYS)),
    ) { schedules, receipts, loans, baons, activity -> CalendarPlans(schedules, receipts, loans, baons, activity) }

    private val wholeMonth: Flow<CalendarMonth> =
        combine(today, month.flow) { day, offset -> day to YearMonth.from(day).plusMonths(offset.toLong()) }
            .distinctUntilChanged()
            .flatMapLatest { (day, shown) ->
                combine(db.transactionDao().observeEntriesBetween(shown.atDay(1), shown.atEndOfMonth()), plans(day)) { rows, plans ->
                    CalendarBuilder.build(shown, day, rows, CalendarBuilder.comingUp(shown, day, zone, plans))
                }
                    // The month's name changes at once; its days follow when the database answers.
                    .onStart { emit(CalendarMonth(shown, shown == YearMonth.from(day))) }
            }

    val ui: StateFlow<CalendarUi> = combine(wholeMonth, kinds, picked, today) { whole, chosen, pick, day ->
        // A day picked in this month stays picked; otherwise today in this month, the 1st in any other.
        val selected = pick?.takeIf { YearMonth.from(it) == whole.month } ?: if (whole.isThisMonth) day else whole.month.atDay(1)
        CalendarUi(CalendarBuilder.filter(whole, chosen), selected, chosen)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        CalendarUi(CalendarMonth(YearMonth.from(today.value), isThisMonth = true), today.value, emptySet()),
    )

    fun pick(date: LocalDate) {
        picked.value = date
    }

    /** All, then a kind tapped: only that kind; more kinds tapped add to it; the last one tapped off is All again. */
    fun toggle(kind: CalendarKind) = kinds.update { if (kind in it) it - kind else it + kind }

    fun showAll() {
        kinds.value = emptySet()
    }

    fun previousMonth() {
        picked.value = null
        month.previous()
    }

    fun nextMonth() {
        picked.value = null
        month.next()
    }

    fun thisMonth() {
        picked.value = null
        month.reset()
    }
}

@Composable
fun CalendarRoute(
    onOpenEntry: (Long) -> Unit,
    onOpenLink: (CalendarLink) -> Unit,
    onSearch: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val container = LocalAppContainer.current
    val vm = viewModel { CalendarViewModel(container.database, container.dayClock.today) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val today by container.dayClock.today.collectAsStateWithLifecycle()
    CalendarContent(
        ui, today,
        onPreviousMonth = vm::previousMonth, onNextMonth = vm::nextMonth, onThisMonth = vm::thisMonth,
        onPick = vm::pick, onToggle = vm::toggle, onShowAll = vm::showAll,
        onOpenEntry = onOpenEntry, onOpenLink = onOpenLink, onSearch = onSearch, onOpenSettings = onOpenSettings,
    )
}

/** The weekday the phone's language starts its weeks on (Sunday in the Philippines and the US). */
fun phoneFirstDayOfWeek(): DayOfWeek = WeekFields.of(Locale.getDefault()).firstDayOfWeek

/** Stateless, so screenshot tests can draw any month. */
@Composable
fun CalendarContent(
    ui: CalendarUi,
    today: LocalDate,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onThisMonth: () -> Unit,
    onPick: (LocalDate) -> Unit,
    onToggle: (CalendarKind) -> Unit,
    onShowAll: () -> Unit,
    onOpenEntry: (Long) -> Unit,
    onOpenLink: (CalendarLink) -> Unit,
    onSearch: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    firstDayOfWeek: DayOfWeek = phoneFirstDayOfWeek(),
) {
    val month = ui.month
    val day = month.day(ui.selected)
    FitakaScreen(
        title = "Calendar",
        subtitle = CALENDAR_TAGLINE,
        showLogo = true,
        actions = { MainPageActions(onSearch, onOpenSettings) },
    ) {
        item(key = "filter") { KindFilter(ui.kinds, onToggle, onShowAll) }
        item(key = "month") { MonthSwitcher(month.month, month.isThisMonth, onPreviousMonth, onNextMonth, onThisMonth) }
        item(key = "grid") { MonthGrid(month, ui.selected, today, firstDayOfWeek, onPick) }
        item(key = "day-title") { SectionHeader(dayTitle(ui.selected, today)) }
        if (month.loaded && day.isEmpty) {
            item(key = "day-empty") {
                FitakaCard(Modifier.fillMaxWidth()) {
                    EmptyState(
                        "Nothing on this day",
                        when {
                            ui.kinds.isNotEmpty() -> "Nothing of the kinds picked. Tap All to see everything."
                            ui.selected < today -> "Nothing was logged."
                            else -> "Nothing logged, and nothing is due."
                        },
                    )
                }
            }
        }
        if (day.comingUp.isNotEmpty()) {
            item(key = "coming-title") { DayPartTitle("Coming up") }
            item(key = "coming") {
                FitakaCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                    day.comingUp.forEachIndexed { i, item ->
                        // Two payments of one loan can fall on one day (twice a month, in a short month): the place tells them apart.
                        key(item.link, i) {
                            if (i > 0) FitakaDivider()
                            ComingUpItem(item, onClick = { onOpenLink(item.link) })
                        }
                    }
                }
            }
        }
        if (day.logged.isNotEmpty()) {
            item(key = "logged-title") { DayPartTitle("Logged · ${entriesText(day.logged.size)}") }
            item(key = "logged") {
                FitakaCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                    day.logged.forEachIndexed { i, row ->
                        key(row.id) {
                            if (i > 0) FitakaDivider()
                            EntryListItem(row, subtitle = row.ledgerSubtitle(), onClick = { onOpenEntry(row.id) })
                        }
                    }
                }
            }
        }
    }
}

private val dayWithWeekday = DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.ENGLISH)
private val dayWithWeekdayAndYear = DateTimeFormatter.ofPattern("EEEE, MMM d, yyyy", Locale.ENGLISH)

/** "Today · Monday, Dec 1", "Friday, Dec 12", "Thursday, Jan 1, 2027". */
fun dayTitle(date: LocalDate, today: LocalDate): String {
    val full = (if (date.year == today.year) dayWithWeekday else dayWithWeekdayAndYear).format(date)
    val near = friendlyDate(date, today)
    return if (near == "Today" || near == "Yesterday" || near == "Tomorrow") "$near · $full" else full
}

/** What a screen reader says for a day: "Monday, December 15, today, 2 entries, 1 coming up". */
fun dayDescription(date: LocalDate, day: CalendarDay, today: LocalDate): String = buildList {
    add("${date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}, ${date.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)} ${date.dayOfMonth}")
    if (date == today) add("today")
    if (day.logged.isNotEmpty()) add(entriesText(day.logged.size))
    if (day.comingUp.isNotEmpty()) add("${day.comingUp.size} coming up")
    if (day.isEmpty) add("nothing")
}.joinToString(", ")

const val CALENDAR_FILTER_TAG = "calendar-filter"

/** All, then one chip per kind; more than one kind can be on (owner: "Type only"). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KindFilter(kinds: Set<CalendarKind>, onToggle: (CalendarKind) -> Unit, onShowAll: () -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().testTag(CALENDAR_FILTER_TAG),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FitakaChip("All", selected = kinds.isEmpty(), onClick = onShowAll, role = Role.Checkbox)
        CalendarKind.entries.forEach { kind ->
            FitakaChip(kind.label, selected = kind in kinds, onClick = { onToggle(kind) }, role = Role.Checkbox)
        }
    }
}

/** The colour that stands for [kind] on the calendar: its section's, and ink for moves between wallets. */
private fun FitakaColors.dot(kind: CalendarKind): Color = kind.section?.let(::fill) ?: ink

/** Big enough that a ring's hole (half the mark) still shows on the phone: at 6 dp it was 2 dp and a ring passed for a dot. */
private val DotSize = 8.dp

/** Never more marks under a day than fit under the narrowest day on a phone (5 × 8 + 4 × 2 = 48 dp); the day's list shows them all. */
private const val MOST_MARKS = 5

@Composable
private fun MonthGrid(month: CalendarMonth, selected: LocalDate, today: LocalDate, firstDayOfWeek: DayOfWeek, onPick: (LocalDate) -> Unit) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    FitakaCard(Modifier.fillMaxWidth().testTag(CALENDAR_GRID_TAG), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 12.dp)) {
        // The weekdays' first letters; a screen reader hears each day's full name instead.
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
            for (i in 0 until 7) {
                Text(
                    firstDayOfWeek.plus(i.toLong()).getDisplayName(TextStyle.NARROW, Locale.ENGLISH),
                    style = type.labelMedium, color = c.ink, textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            CalendarBuilder.weeks(month.month, firstDayOfWeek).forEach { week ->
                Row(Modifier.fillMaxWidth()) {
                    week.forEach { date ->
                        Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                            if (date != null) DayCell(date, month.day(date), date == selected, date == today, today, onPick)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        // What the marks mean, in words.
        Row(
            Modifier.fillMaxWidth().clearAndSetSemantics {},
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LoggedMark(c.ink)
            Text(" Logged", style = type.labelMedium, color = c.ink)
            Spacer(Modifier.size(16.dp))
            ComingMark(c.ink)
            Text(" Coming up", style = type.labelMedium, color = c.ink)
        }
    }
}

const val CALENDAR_DAY_TAG = "calendar-day-"
const val CALENDAR_GRID_TAG = "calendar-grid"

@Composable
private fun DayCell(date: LocalDate, day: CalendarDay, selected: Boolean, isToday: Boolean, today: LocalDate, onPick: (LocalDate) -> Unit) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    val description = dayDescription(date, day, today)
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .testTag(CALENDAR_DAY_TAG + date)
            .selectable(selected = selected, onClick = { onPick(date) })
            .semantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .padding(top = 2.dp)
                .size(34.dp)
                .then(
                    when {
                        // The picked day stands out as a tinted, outlined disc; the words in it stay in ink, so they
                        // read in every theme (text on the primary colour must be large, see Palette).
                        selected -> Modifier.sketchBox(CircleShape, fill = c.homeTint, border = c.ink, borderWidth = FitakaDimens.border, gloss = Gloss.RoundButton)
                        isToday -> Modifier.border(FitakaDimens.borderThin, c.ink, CircleShape)
                        else -> Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                date.dayOfMonth.toString(),
                style = type.labelLarge.copy(fontWeight = if (selected || isToday) FontWeight.Bold else FontWeight.Normal),
                color = c.ink,
            )
        }
        Spacer(Modifier.height(4.dp))
        // A filled mark for each kind logged that day, a ring for each kind still to come.
        val logged = day.loggedKinds
        val coming = day.comingKinds
        Row(Modifier.height(DotSize + 1.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            logged.take(MOST_MARKS).forEach { LoggedMark(c.dot(it)) }
            coming.take((MOST_MARKS - logged.size).coerceAtLeast(0)).forEach { ComingMark(c.dot(it)) }
        }
    }
}

/** A dot of the kind's colour with a thin ink outline, so a pale colour still shows on the card. */
@Composable
private fun LoggedMark(color: Color) {
    val c = FitakaTheme.colors
    Box(Modifier.size(DotSize).background(color, CircleShape).border(0.75.dp, c.ink, CircleShape))
}

/** A ring of the kind's colour inside a thin ink outline: expected, not logged yet. */
@Composable
private fun ComingMark(color: Color) {
    val c = FitakaTheme.colors
    Box(
        Modifier
            .size(DotSize)
            .border(0.75.dp, c.ink, CircleShape)
            .padding(0.75.dp)
            .border(1.25.dp, color, CircleShape),
    )
}

/** A smaller heading inside one day: "Coming up", "Logged · 3 entries". */
@Composable
private fun DayPartTitle(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = FitakaTheme.colors.ink, modifier = Modifier.padding(start = 4.dp))
}

/** A payday, a loan payment or a baon day: who or what, what it is, and the amount, signed in or out. */
@Composable
private fun ComingUpItem(item: ComingUp, onClick: () -> Unit) {
    FitakaListItem(
        title = item.title,
        subtitle = item.detail,
        leading = {
            val section = item.kind.section
            if (section != null) SectionBadge(section, section.icon) else TransferBadge()
        },
        trailing = { AmountText(item.signedCentavos, signed = true) },
        onClick = onClick,
    )
}
