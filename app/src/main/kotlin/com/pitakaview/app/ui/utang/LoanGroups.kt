package com.pitakaview.app.ui.utang

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pitakaview.app.data.db.dao.LoanWithPaid
import com.pitakaview.app.data.db.entity.LoanGroupEntity
import com.pitakaview.app.domain.GroupColor
import com.pitakaview.app.domain.LoanMath
import com.pitakaview.app.domain.Peso
import com.pitakaview.app.ui.components.FitakaCard
import com.pitakaview.app.ui.components.FitakaDivider
import com.pitakaview.app.ui.components.Gloss
import com.pitakaview.app.ui.components.sketchBox
import com.pitakaview.app.ui.icons.FitakaIcons
import com.pitakaview.app.ui.ledger.ShareBar
import com.pitakaview.app.ui.sections.dateInText
import com.pitakaview.app.ui.theme.FitakaColors
import com.pitakaview.app.ui.theme.FitakaDimens
import com.pitakaview.app.ui.theme.FitakaTheme
import com.pitakaview.app.ui.theme.Section
import java.time.LocalDate

/**
 * Several loans under one platform ("GLoan") as Utang shows them (owner, 2026-12-01): one card with the
 * group's total left and its soonest payment, that unfolds to each loan's own status.
 */
data class LoanGroupUi(
    val id: Long,
    val name: String,
    val color: GroupColor,
    /** Soonest due first, as the loans outside groups. */
    val loans: List<LoanRowUi>,
    val leftCentavos: Long,
    /** The soonest loan's status: "₱4,500.00 due Dec 15". */
    val next: String,
    /** Paid of the whole group, 0 to 1. */
    val fraction: Float,
)

/** One card under "You owe" or "Owed to you": a loan on its own, or a group of loans. */
sealed interface UtangItem {
    val key: String

    data class One(val loan: LoanRowUi) : UtangItem {
        override val key: String get() = "loan-${loan.id}"
    }

    data class Group(val group: LoanGroupUi) : UtangItem {
        override val key: String get() = "group-${group.id}"
    }
}

object LoanGroupBuilder {
    /**
     * The cards for one list of open loans, [loans] already soonest due first: a loan in no group on its own, the
     * loans of a group together at the place of the group's soonest one. A loan whose group is not in [groups]
     * stands on its own.
     */
    fun items(loans: List<LoanWithPaid>, groups: List<LoanGroupEntity>, today: LocalDate): List<UtangItem> {
        val byId = groups.associateBy { it.id }
        val placed = HashSet<Long>()
        val result = ArrayList<UtangItem>()
        for (loan in loans) {
            val group = loan.loan.groupId?.let(byId::get)
            if (group == null) {
                result += UtangItem.One(UtangUiBuilder.row(loan, today))
            } else if (placed.add(group.id)) {
                result += UtangItem.Group(group(group, loans.filter { it.loan.groupId == group.id }, today))
            }
        }
        return result
    }

    fun group(group: LoanGroupEntity, members: List<LoanWithPaid>, today: LocalDate): LoanGroupUi {
        val total = members.sumOf { it.loan.totalPayableCentavos }
        val paid = members.sumOf { it.paidCentavos.coerceAtLeast(0) }
        return LoanGroupUi(
            id = group.id,
            name = group.name,
            color = GroupColor.of(group.color),
            loans = members.map { member(it, group, today) },
            leftCentavos = members.sumOf { LoanMath.remaining(it.loan, it.paidCentavos).coerceAtLeast(0) },
            next = members.firstOrNull()?.let { UtangUiBuilder.status(it.loan, it.paidCentavos, today) }.orEmpty(),
            fraction = if (total <= 0) 1f else (paid.toFloat() / total).coerceIn(0f, 1f),
        )
    }

    /**
     * A loan inside its group's card. Named after the group itself ("GLoan" three times), it is told apart by its
     * amount and its start instead: "₱18,000.00 from Oct 15".
     */
    fun member(loan: LoanWithPaid, group: LoanGroupEntity, today: LocalDate): LoanRowUi {
        val row = UtangUiBuilder.row(loan, today)
        val sameName = loan.loan.counterparty.trim().equals(group.name.trim(), ignoreCase = true)
        return if (sameName) row.copy(who = "${Peso.format(loan.loan.totalPayableCentavos)} from ${dateInText(loan.loan.startDate, today)}") else row
    }

    /** "1 loan", "3 loans". */
    fun countText(count: Int): String = if (count == 1) "1 loan" else "$count loans"
}

/** The group's colour mixed into the card's own: soft enough for ink text in light and dark alike. */
fun FitakaColors.groupTint(color: GroupColor): Color = lerp(card, Color(color.argb), if (isDark) 0.34f else 0.24f)

const val GROUP_HEADER_TAG = "loan-group-"
const val GROUP_COLOR_TAG = "loan-group-colour-"

/**
 * A group's card. Its top (name, total left, soonest payment) folds the loans in and out when tapped; each loan
 * inside opens its own screen; under them, the card's colour is picked.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoanGroupCard(
    group: LoanGroupUi,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpen: (Long) -> Unit,
    onColor: (GroupColor) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    FitakaCard(modifier.fillMaxWidth(), fill = c.groupTint(group.color), contentPadding = PaddingValues(0.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .testTag(GROUP_HEADER_TAG + group.id)
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics { stateDescription = if (expanded) "Open" else "Closed" }
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                GroupBadge(group.color)
                Column(Modifier.weight(1f)) {
                    Text(group.name, style = type.titleSmall, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(LoanGroupBuilder.countText(group.loans.size), style = type.labelMedium, color = c.captionOnTint)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(Peso.format(group.leftCentavos), style = type.titleMedium, color = c.ink, maxLines = 1)
                    Text("left", style = type.labelMedium, color = c.captionOnTint)
                }
                Icon(
                    FitakaIcons.ChevronRight, contentDescription = null, tint = c.ink,
                    modifier = Modifier.size(22.dp).rotate(if (expanded) 270f else 90f),
                )
            }
            if (group.next.isNotEmpty()) {
                Text("Next: ${group.next}", style = type.bodySmall, color = c.captionOnTint, modifier = Modifier.padding(start = 54.dp, top = 2.dp))
            }
            Spacer(Modifier.height(10.dp))
            ShareBar(group.fraction, Section.UTANG)
        }
        AnimatedVisibility(visible = expanded, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                FitakaDivider()
                group.loans.forEach { loan ->
                    key(loan.id) {
                        MemberRow(loan, onClick = { onOpen(loan.id) })
                        FitakaDivider()
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Card colour", style = type.labelLarge, color = c.ink)
                Spacer(Modifier.height(8.dp))
                FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    GroupColor.entries.forEach { color -> ColorSwatch(color, selected = color == group.color, groupId = group.id, onClick = { onColor(color) }) }
                }
            }
        }
    }
}

/** One loan inside a group: what tells it apart, its status, and what is left, opening its own screen. */
@Composable
private fun MemberRow(loan: LoanRowUi, onClick: () -> Unit) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(loan.who, style = type.titleSmall, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(loan.status, style = type.bodySmall, color = c.captionOnTint)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(Peso.format(loan.leftCentavos), style = type.titleSmall, color = c.ink, maxLines = 1)
            Text("left", style = type.labelMedium, color = c.captionOnTint)
        }
        Icon(FitakaIcons.ChevronRight, contentDescription = null, tint = c.ink, modifier = Modifier.size(18.dp))
    }
}

/** The group's colour as a round badge with Utang's icon on it, where a loan on its own shows Utang's badge. */
@Composable
private fun GroupBadge(color: GroupColor) {
    val c = FitakaTheme.colors
    Box(
        Modifier.size(40.dp).sketchBox(CircleShape, fill = Color(color.argb), border = c.ink, borderWidth = FitakaDimens.borderThin, gloss = Gloss.RoundButton),
        contentAlignment = Alignment.Center,
    ) {
        // Dark in light and dark mode alike: the eight colours are mid tones, which the light ink of dark mode would not stand out on.
        Icon(FitakaIcons.Utang, contentDescription = null, tint = OnGroupColor, modifier = Modifier.size(24.dp))
    }
}

/** What is drawn on a group's colour itself. */
private val OnGroupColor = Color(0xFF1F1A17)

/** A colour to pick: a disc in the colour, ringed in ink and raised when it is the one the card wears. */
@Composable
private fun ColorSwatch(color: GroupColor, selected: Boolean, groupId: Long, onClick: () -> Unit) {
    val c = FitakaTheme.colors
    Box(
        Modifier
            .size(44.dp)
            .testTag("$GROUP_COLOR_TAG$groupId-${color.name}")
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = color.label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(if (selected) 34.dp else 28.dp)
                .then(if (selected) Modifier.border(FitakaDimens.border, c.ink, CircleShape) else Modifier)
                .padding(if (selected) 4.dp else 0.dp)
                .sketchBox(CircleShape, fill = Color(color.argb), border = c.ink, borderWidth = FitakaDimens.borderThin),
        )
    }
}
