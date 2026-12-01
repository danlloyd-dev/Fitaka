package com.pitakaview.app.ui.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pitakaview.app.assistant.ReadValue
import com.pitakaview.app.ui.components.sketchBox
import com.pitakaview.app.ui.theme.FitakaDimens
import com.pitakaview.app.ui.theme.FitakaTheme

const val READ_LIST_TITLE = "What I read"
const val READ_ROW_TAG = "read-row-"

/** The words on a value that was hard to read: said, never shown by colour alone. */
const val UNSURE_WORD = "check"

/**
 * What a screenshot showed, value by value, above the card it fills in (owner, 2026-12-01: "List what it read", each
 * value with any it was unsure of marked), so the owner can see what the form will hold before opening it.
 */
@Composable
fun ReadList(values: List<ReadValue>, modifier: Modifier = Modifier) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(READ_LIST_TITLE, style = type.labelLarge, color = c.ink, modifier = Modifier.semantics { heading() })
        values.forEachIndexed { i, v ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .testTag(READ_ROW_TAG + i)
                    .semantics(mergeDescendants = true) {
                        contentDescription = "${v.label}: ${v.value}" + if (v.unsure) ", hard to read, check it" else ""
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(v.label, style = type.bodySmall, color = c.inkMuted, modifier = Modifier.weight(0.42f))
                Spacer(Modifier.width(8.dp))
                Text(
                    v.value,
                    style = type.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = c.ink,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(0.58f),
                )
                if (v.unsure) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        UNSURE_WORD,
                        style = type.labelSmall,
                        color = c.ink,
                        modifier = Modifier
                            .sketchBox(RoundedCornerShape(50), fill = c.homeTint, border = c.ink, borderWidth = FitakaDimens.borderThin)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}
