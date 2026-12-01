package com.pitakaview.app.ui.utang

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.domain.AheadOption
import com.pitakaview.app.domain.Kinsenas
import com.pitakaview.app.domain.KinsenasItem
import com.pitakaview.app.domain.KinsenasPlan
import com.pitakaview.app.domain.Peso
import com.pitakaview.app.ui.components.FitakaButton
import com.pitakaview.app.ui.components.FitakaButtonStyle
import com.pitakaview.app.ui.components.FitakaCard
import com.pitakaview.app.ui.components.FitakaChip
import com.pitakaview.app.ui.components.FitakaConfirmDialog
import com.pitakaview.app.ui.components.FitakaDivider
import com.pitakaview.app.ui.icons.FitakaIcons
import com.pitakaview.app.ui.sections.dateInText
import com.pitakaview.app.ui.theme.FitakaTheme
import com.pitakaview.app.ui.theme.Section
import java.time.LocalDate

const val KINSENAS_CARD_TAG = "kinsenas-card"
const val PAY_ALL = "Pay all"
const val PAY_AHEAD_TAG = "pay-ahead-"
const val MOVE_BACK_TAG = "move-back-"

/** "Pay all ₱6,500.00". */
fun payAllLabel(centavos: Long) = "$PAY_ALL ${Peso.format(centavos)}"

/** Under a loan in a kinsenas: when it falls due, said plainly; how many payments, and how many are paid ahead. */
fun kinsenasLine(item: KinsenasItem, today: LocalDate): String {
    val day = dateInText(item.firstDue, today)
    val whenText = if (item.firstDue < today) "overdue since $day" else "due $day"
    val main = if (item.payments > 1) "${item.payments} payments, the first $whenText" else whenText
    return if (item.aheadDues.isEmpty()) main else "$main, ${item.aheadDues.size} paid ahead"
}

/**
 * What the owner pays from each pay (owner, 2026-12-01: "Both": the total per payday and "Pay all" in one tap; then
 * "assign this pay to this kinsenas", "Both" again: later payments moved in here, and the payment form's kinsenas). This
 * kinsenas (everything due on or before the next payday, overdue included, and what was moved in) with what was
 * already paid from this pay, a wallet to pay from, Pay all, and what can be paid ahead; then the next kinsenas.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KinsenasCard(
    plan: KinsenasPlan,
    hasPaydays: Boolean,
    today: LocalDate,
    wallets: List<WalletEntity>,
    payFromWalletId: Long?,
    onPayFrom: (Long) -> Unit,
    onPayAll: () -> Unit,
    onAddPayday: () -> Unit,
    onPayAhead: (AheadOption) -> Unit,
    onMoveBack: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    var asking by rememberSaveable { mutableStateOf(false) }
    val now = plan.kinsenas.firstOrNull()
    val payFrom = wallets.firstOrNull { it.id == payFromWalletId }
    if (asking && now != null && payFrom != null) {
        FitakaConfirmDialog(
            title = "Pay this kinsenas?",
            lines = listOf(
                "${if (now.items.size == 1) "1 loan" else "${now.items.size} loans"}, ${Peso.format(now.totalCentavos)} in all, paid from ${payFrom.name} today.",
            ) + now.items.map { "${it.name}: ${Peso.format(it.centavos)}" },
            confirmLabel = payAllLabel(now.totalCentavos),
            dismissLabel = "Not now",
            onConfirm = {
                asking = false
                onPayAll()
            },
            onDismiss = { asking = false },
        )
    }
    FitakaCard(modifier.fillMaxWidth().testTag(KINSENAS_CARD_TAG), section = Section.UTANG) {
        if (!hasPaydays || now == null) {
            Text("This kinsenas", style = type.titleSmall, color = c.ink, modifier = Modifier.semantics { heading() })
            Text("Set up your paydays in Kita to see what to pay from each pay.", style = type.bodyMedium, color = c.captionOnTint)
            Spacer(Modifier.height(10.dp))
            FitakaButton("Add a payday", onClick = onAddPayday, modifier = Modifier.fillMaxWidth(), icon = FitakaIcons.Add)
            return@FitakaCard
        }
        KinsenasPart("This kinsenas", now, today, big = true, onMoveBack = onMoveBack)
        if (now.items.isEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text("Nothing left to pay from this pay.", style = type.bodyMedium, color = c.captionOnTint)
        } else {
            Spacer(Modifier.height(10.dp))
            Text("Pay from", style = type.labelLarge, color = c.ink)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                wallets.forEach { w -> FitakaChip(w.name, selected = w.id == payFromWalletId, onClick = { onPayFrom(w.id) }) }
            }
            Spacer(Modifier.height(10.dp))
            FitakaButton(
                payAllLabel(now.totalCentavos), onClick = { asking = true }, modifier = Modifier.fillMaxWidth(),
                style = FitakaButtonStyle.Primary, icon = FitakaIcons.Check, enabled = payFrom != null,
            )
        }
        if (plan.ahead.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("Pay ahead from this pay", style = type.labelLarge, color = c.ink, modifier = Modifier.semantics { heading() })
            plan.ahead.forEach { option ->
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(option.name, style = type.bodyMedium, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${Peso.format(option.centavos)} due ${dateInText(option.due, today)}", style = type.bodySmall, color = c.captionOnTint)
                    }
                    Spacer(Modifier.width(8.dp))
                    FitakaButton(
                        "Add", onClick = { onPayAhead(option) }, icon = FitakaIcons.Add,
                        modifier = Modifier.testTag(PAY_AHEAD_TAG + option.loanId),
                    )
                }
            }
        }
        plan.kinsenas.getOrNull(1)?.let { next ->
            Spacer(Modifier.height(12.dp))
            FitakaDivider()
            Spacer(Modifier.height(8.dp))
            KinsenasPart("Next kinsenas", next, today, big = false, onMoveBack = null)
            if (next.items.isEmpty()) Text("Nothing falls due by then.", style = type.bodySmall, color = c.captionOnTint)
        }
    }
}

/** A payday's heading, what is left and what was already paid from it, then its loans. */
@Composable
private fun KinsenasPart(title: String, k: Kinsenas, today: LocalDate, big: Boolean, onMoveBack: ((Long) -> Unit)?) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = type.titleSmall, color = c.ink, modifier = Modifier.semantics { heading() })
            Text("Payday ${dateInText(k.payday, today)}", style = type.labelMedium, color = c.captionOnTint)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(Peso.format(k.totalCentavos), style = if (big) type.headlineSmall else type.titleMedium, color = c.ink, maxLines = 1)
            Text("to pay", style = type.labelMedium, color = c.captionOnTint)
        }
    }
    if (k.paidCentavos > 0) {
        Text("Already paid from this pay: ${Peso.format(k.paidCentavos)}", style = type.bodySmall, color = c.captionOnTint, modifier = Modifier.padding(top = 2.dp))
    }
    k.items.forEach { item ->
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.name, style = type.bodyMedium, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(kinsenasLine(item, today), style = type.bodySmall, color = c.captionOnTint)
            }
            Text(Peso.format(item.centavos), style = type.bodyMedium, color = c.ink, maxLines = 1)
        }
        // A payment moved in from a later pay can be moved back (the latest one first, so they stay in order).
        if (onMoveBack != null && item.aheadDues.isNotEmpty()) {
            FitakaButton(
                "Move back", onClick = { onMoveBack(item.loanId) },
                modifier = Modifier.padding(top = 4.dp).testTag(MOVE_BACK_TAG + item.loanId),
            )
        }
    }
}
