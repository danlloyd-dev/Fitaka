package com.pitakaview.app.ui.components

import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.pitakaview.app.domain.UiStyle
import com.pitakaview.app.ui.lock.LocalAppLocked
import com.pitakaview.app.ui.motion.FitakaSpring
import com.pitakaview.app.ui.theme.FitakaTheme
import com.pitakaview.app.ui.theme.LocalUiStyle

/** How dark the screen behind a question goes, and how far it is blurred where the phone can blur. */
internal const val QUESTION_DIM = 0.35f
private val QuestionBlur = 18.dp

/**
 * A yes-or-no question about something that cannot be undone, as a card over the whole screen. The
 * screen behind is dimmed, and blurred on phones that can (Android 12 and later, unless the phone has
 * blur switched off to save power; then it is only dimmed).
 *
 * It is a real dialog: Back and a tap outside it answer no, and a screen reader stays inside it.
 * [lines] are separate short paragraphs under the title.
 */
@Composable
fun FitakaConfirmDialog(
    title: String,
    lines: List<String>,
    confirmLabel: String,
    dismissLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    enabled: Boolean = true,
) {
    CardOverScreen(onDismissRequest = { if (enabled) onDismiss() }) {
        ConfirmCard(title, lines, confirmLabel, dismissLabel, onConfirm, onDismiss, enabled)
    }
}

/**
 * Something the owner has to be told before going on, with one answer, as the same card over the whole screen
 * (owner, 2026-12-03: "add an info modal"). Back, a tap outside it and [okLabel] all close it.
 */
@Composable
fun FitakaInfoDialog(title: String, lines: List<String>, onDismiss: () -> Unit, okLabel: String = "OK") {
    CardOverScreen(onDismissRequest = onDismiss) { InfoCard(title, lines, okLabel, onDismiss) }
}

/** The window both cards sit in: over the whole screen, dimmed and blurred behind, the card arriving with a small pop. */
@Composable
private fun CardOverScreen(onDismissRequest: () -> Unit, card: @Composable () -> Unit) {
    // Not while the app is locked: this is a window above the lock screen.
    if (LocalAppLocked.current) return
    Dialog(onDismissRequest = onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BlurWhatIsBehind()
        // The card arrives with a small pop, not all at once.
        val arrived = remember { Animatable(0f) }
        LaunchedEffect(Unit) { arrived.animateTo(1f, FitakaSpring.bouncy()) }
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).graphicsLayer {
                val grown = 0.9f + 0.1f * arrived.value
                scaleX = grown
                scaleY = grown
                alpha = arrived.value.coerceIn(0f, 1f)
            },
        ) {
            card()
        }
    }
}

/** The telling card itself, apart from the dialog around it, so a screenshot test can draw it. */
@Composable
internal fun InfoCard(title: String, lines: List<String>, okLabel: String, onDismiss: () -> Unit) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    // Never see-through, for the reason ConfirmCard gives: its words must be plain to read over anything.
    val style = LocalUiStyle.current
    CompositionLocalProvider(LocalUiStyle provides if (style == UiStyle.GLASSY) UiStyle.PLAIN else style) {
        FitakaCard(Modifier.fillMaxWidth()) {
            Text(title, style = type.titleMedium, color = c.ink, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(4.dp))
            lines.forEach { Text(it, style = type.bodyMedium, color = c.ink) }
            Spacer(Modifier.height(16.dp))
            FitakaButton(okLabel, onClick = onDismiss, modifier = Modifier.fillMaxWidth(), style = FitakaButtonStyle.Primary)
        }
    }
}

/** The card itself, apart from the dialog around it, so a screenshot test can draw it. */
@Composable
internal fun ConfirmCard(
    title: String,
    lines: List<String>,
    confirmLabel: String,
    dismissLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    enabled: Boolean = true,
) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    // Never see-through: in the Glassy style a card shows what is behind it, and behind a question is a
    // dimmed screen of anything at all. The words of a question that cannot be undone must be plain to read.
    val style = LocalUiStyle.current
    CompositionLocalProvider(LocalUiStyle provides if (style == UiStyle.GLASSY) UiStyle.PLAIN else style) {
        FitakaCard(Modifier.fillMaxWidth()) {
            Text(title, style = type.titleMedium, color = c.ink, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(4.dp))
            lines.forEach { Text(it, style = type.bodyMedium, color = c.ink) }
            Spacer(Modifier.height(16.dp))
            // One above the other, each the card's full width: side by side, "Yes, delete" was cut short
            // on a phone-sized screen, and the wider fonts and "Yes, restore" need more room still.
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FitakaButton(confirmLabel, onClick = onConfirm, modifier = Modifier.fillMaxWidth(), enabled = enabled)
                FitakaButton(dismissLabel, onClick = onDismiss, modifier = Modifier.fillMaxWidth(), enabled = enabled)
            }
        }
    }
}

/** Dims the window behind this dialog and, where Android offers it, blurs it. */
@Composable
private fun BlurWhatIsBehind() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    val radius = with(LocalDensity.current) { QuestionBlur.roundToPx() }
    SideEffect {
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setDimAmount(QUESTION_DIM)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply { blurBehindRadius = radius }
        }
    }
}
