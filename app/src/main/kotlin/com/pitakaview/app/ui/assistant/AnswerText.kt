package com.pitakaview.app.ui.assistant

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pitakaview.app.assistant.AssistantText
import com.pitakaview.app.assistant.Offer
import com.pitakaview.app.domain.EntryKind
import com.pitakaview.app.ui.components.FitakaButton
import com.pitakaview.app.ui.components.FitakaButtonStyle
import com.pitakaview.app.ui.components.sketchBox
import com.pitakaview.app.ui.icons.FitakaIcons
import com.pitakaview.app.ui.theme.FitakaDimens
import com.pitakaview.app.ui.theme.FitakaTheme

/** One piece of an answer as the model wrote it: a paragraph, a list item, or a small heading. */
sealed interface AnswerBlock {
    val text: String

    data class Paragraph(override val text: String) : AnswerBlock
    data class Bullet(override val text: String) : AnswerBlock
    data class Numbered(val number: String, override val text: String) : AnswerBlock
    data class Heading(override val text: String) : AnswerBlock
}

private val HEADING = Regex("""^#{1,6}\s+""")
private val BULLET = Regex("""^[*\-•]\s+""")
private val NUMBERED = Regex("""^(\d{1,2})[.)]\s+""")

/**
 * The model's answer in blocks. It writes Markdown now and then ("* **Cash:** ₱1,500.00"); read here, so the owner sees
 * a list and bold words instead of the stars (seen on the owner's phone, 2026-11-30).
 */
fun parseAnswer(raw: String): List<AnswerBlock> = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
    when {
        HEADING.containsMatchIn(line) -> AnswerBlock.Heading(line.replace(HEADING, ""))
        BULLET.containsMatchIn(line) -> AnswerBlock.Bullet(line.replace(BULLET, ""))
        NUMBERED.containsMatchIn(line) -> AnswerBlock.Numbered(NUMBERED.find(line)!!.groupValues[1], line.replace(NUMBERED, ""))
        else -> AnswerBlock.Paragraph(line)
    }
}

/** **bold**, __bold__, *slanted* and _slanted_ (only around words, so "2 * 3" stays as it is). */
private val EMPHASIS = Regex("""\*\*(.+?)\*\*|__(.+?)__|(?<![\w*])\*(?=\S)(.+?)(?<=\S)\*(?![\w*])|(?<![\w_])_(?=\S)(.+?)(?<=\S)_(?![\w_])""")
private val AMOUNT = Regex("""₱\s?\d[\d,]*(?:\.\d{1,2})?""")

/** [text] without its marks: what a screen reader says, and what the words are. */
fun plainAnswer(raw: String): String = parseAnswer(raw).joinToString("\n") { block ->
    val words = EMPHASIS.replace(block.text) { m -> m.groupValues.drop(1).first { it.isNotEmpty() } }
    when (block) {
        is AnswerBlock.Bullet -> "• $words"
        is AnswerBlock.Numbered -> "${block.number}. $words"
        else -> words
    }
}

/** One line's words with its bold and slanted parts, and its peso amounts a little stronger so they stand out. */
fun styledLine(text: String, amountWeight: FontWeight = FontWeight.SemiBold): AnnotatedString = buildAnnotatedString {
    var at = 0
    EMPHASIS.findAll(text).forEach { m ->
        append(text.substring(at, m.range.first))
        val bold = m.groupValues[1].isNotEmpty() || m.groupValues[2].isNotEmpty()
        val inner = m.groupValues.drop(1).first { it.isNotEmpty() }
        val start = length
        append(inner)
        addStyle(if (bold) SpanStyle(fontWeight = FontWeight.Bold) else SpanStyle(fontStyle = FontStyle.Italic), start, length)
        at = m.range.last + 1
    }
    append(text.substring(at))
    val words = toAnnotatedString().text
    AMOUNT.findAll(words).forEach { addStyle(SpanStyle(fontWeight = amountWeight), it.range.first, it.range.last + 1) }
}

/**
 * The answer laid out: paragraphs, lists whose wrapped lines stay in line with the words (not under the dot), small
 * headings, and bold words. [raw] may be mid-count (amounts counting up); [spoken] is what screen readers get.
 */
@Composable
fun AnswerText(raw: String, spoken: String = plainAnswer(raw), modifier: Modifier = Modifier) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    val blocks = remember(raw) { parseAnswer(raw) }
    Column(modifier.clearAndSetSemantics { text = AnnotatedString(spoken) }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { block ->
            when (block) {
                is AnswerBlock.Paragraph -> Text(styledLine(block.text), style = type.bodyLarge, color = c.ink)
                is AnswerBlock.Heading -> Text(styledLine(block.text, FontWeight.Bold), style = type.titleSmall, color = c.ink, modifier = Modifier.semantics { heading() })
                is AnswerBlock.Bullet -> ListLine("•", block.text)
                is AnswerBlock.Numbered -> ListLine("${block.number}.", block.text)
            }
        }
    }
}

@Composable
private fun ListLine(marker: String, text: String) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    Row(Modifier.fillMaxWidth()) {
        Text(marker, style = type.bodyLarge.copy(fontWeight = FontWeight.Bold), color = c.ink, modifier = Modifier.widthIn(min = 18.dp).padding(end = 6.dp))
        Text(styledLine(text), style = type.bodyLarge, color = c.ink, modifier = Modifier.weight(1f))
    }
}

/** The answer with its amounts counting up from ₱0 when [play] (it has just come); still when animations are off. */
@Composable
fun CountUpAnswer(raw: String, play: Boolean) {
    val still = rememberReduceMotion()
    val progress = remember(raw) { Animatable(if (play && !still && raw.contains('₱')) 0f else 1f) }
    LaunchedEffect(raw) { if (progress.value < 1f) progress.animateTo(1f, tween(750, easing = LinearOutSlowInEasing)) }
    val spoken = remember(raw) { plainAnswer(raw) }
    AnswerText(if (progress.value >= 1f) raw else countUp(raw, progress.value), spoken)
}

/** A filled-in form the answer offers: in a panel of its own, with its section's sign and the one button. */
@Composable
fun OfferPanel(offer: Offer, onOpen: () -> Unit) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    val shape = RoundedCornerShape(FitakaDimens.corner)
    val icon = when (offer) {
        is Offer.Entry -> when (offer.draft.kind) {
            EntryKind.INCOME -> FitakaIcons.Kita
            EntryKind.TRANSFER -> FitakaIcons.Wallet
            else -> FitakaIcons.Gastos
        }
        is Offer.Payment, is Offer.Loan -> FitakaIcons.Utang
    }
    Column(
        Modifier
            .fillMaxWidth()
            .sketchBox(shape, c.background, c.ink, borderWidth = FitakaDimens.borderThin)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(icon, contentDescription = null, tint = c.ink, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(10.dp))
            Text(offer.summary.replaceFirstChar { it.uppercase() }, style = type.titleSmall, color = c.ink, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        if (offer.saved) {
            // Done: said, with a tick, where the button was.
            Row(
                Modifier
                    .sketchBox(RoundedCornerShape(50), c.card, c.ink, borderWidth = FitakaDimens.borderThin)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(FitakaIcons.Check, contentDescription = null, tint = c.ink, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(AssistantText.SAVED, style = type.labelLarge.copy(fontWeight = FontWeight.Bold), color = c.ink)
            }
        } else {
            FitakaButton(AssistantText.CHECK_AND_SAVE, onOpen, Modifier.fillMaxWidth(), style = FitakaButtonStyle.Primary)
        }
    }
}

/** What to check, said small under the answer, each with a "!" so it reads as a note, not as the answer. */
@Composable
fun NoteLine(text: String) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text("!", style = type.bodySmall.copy(fontWeight = FontWeight.Bold), color = c.ink, modifier = Modifier.width(14.dp))
        Text(text, style = type.bodySmall, color = c.inkMuted, modifier = Modifier.weight(1f))
    }
}

/** A small badge under an answer Fitaka wrote in its own words, from its own sums (see AmountGuard). */
@Composable
fun OwnWordsBadge() {
    val c = FitakaTheme.colors
    Row(
        Modifier
            .sketchBox(RoundedCornerShape(50), c.background, c.ink, borderWidth = FitakaDimens.borderThin)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(FitakaIcons.Check, contentDescription = null, tint = c.ink, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(AssistantText.OWN_WORDS, style = MaterialTheme.typography.labelSmall, color = c.ink)
    }
}
