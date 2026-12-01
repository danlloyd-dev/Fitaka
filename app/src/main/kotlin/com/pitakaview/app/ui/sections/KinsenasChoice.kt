package com.pitakaview.app.ui.sections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pitakaview.app.ui.components.FitakaChip
import com.pitakaview.app.ui.components.SectionHeader
import com.pitakaview.app.ui.theme.FitakaTheme
import java.time.LocalDate

/** The heading of the payment form's choice of pay. */
const val FROM_WHICH_PAY = "From which pay"

/** "Pay of Dec 15". */
fun payChipLabel(day: LocalDate, today: LocalDate): String = "Pay of ${dateInText(day, today)}"

/**
 * Which pay (kinsenas) a loan payment came from (owner, 2026-12-01: "Pick the kinsenas when logging"): the pay before
 * this kinsenas, this one and the next, or none. Utang then shows what each pay has already paid.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KinsenasChoice(pays: List<LocalDate>, picked: LocalDate?, today: LocalDate, onPick: (LocalDate?) -> Unit) {
    val gap = Arrangement.spacedBy(8.dp)
    Column {
        SectionHeader(FROM_WHICH_PAY)
        Text(
            "Utang shows what each pay has already paid.",
            style = MaterialTheme.typography.bodySmall, color = FitakaTheme.colors.inkMuted,
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = gap, verticalArrangement = gap) {
            pays.forEach { day -> FitakaChip(payChipLabel(day, today), selected = day == picked, onClick = { onPick(day) }) }
            FitakaChip("None", selected = picked == null, onClick = { onPick(null) })
        }
    }
}
