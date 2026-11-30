package com.pitakaview.app.ui.assistant

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pitakaview.app.assistant.AssistantText
import com.pitakaview.app.assistant.ModelState
import com.pitakaview.app.di.LocalAppContainer
import com.pitakaview.app.ui.components.FitakaButton
import com.pitakaview.app.ui.components.FitakaCard
import com.pitakaview.app.ui.components.FitakaConfirmDialog
import com.pitakaview.app.ui.components.FitakaToggleRow
import com.pitakaview.app.ui.theme.FitakaTheme
import kotlinx.coroutines.launch

/** What the Assistant card in Settings shows. */
data class AssistantSettingsUi(val on: Boolean = false, val model: ModelState = ModelState.Missing, val hasRoom: Boolean = true)

/** The card's state and what its parts do. */
class AssistantSettings(
    val ui: AssistantSettingsUi,
    val onChange: (Boolean) -> Unit,
    val onDownload: () -> Unit,
    val onRemove: () -> Unit,
)

@Composable
fun rememberAssistantSettings(): AssistantSettings {
    val container = LocalAppContainer.current
    val assistant = container.assistant
    val scope = rememberCoroutineScope()
    val on by assistant.on.collectAsStateWithLifecycle(initialValue = false)
    val model by remember(assistant) { assistant.model }.collectAsStateWithLifecycle(initialValue = ModelState.Missing)
    val hasRoom = remember(model) { assistant.hasRoom() }
    return AssistantSettings(
        ui = AssistantSettingsUi(on, model, hasRoom),
        // Switching off keeps the model, so switching on again is instant; Remove frees the space.
        onChange = { wanted -> scope.launch { if (wanted) assistant.turnOn() else assistant.turnOff(removeModel = false) } },
        onDownload = assistant::download,
        onRemove = { scope.launch { assistant.turnOff(removeModel = true) } },
    )
}

/**
 * The switch, then (while on) where the model stands. A model on the phone, or on its way, can be removed
 * again, after a question: it is 3.66 GB.
 */
@Composable
fun AssistantCard(ui: AssistantSettingsUi, onChange: (Boolean) -> Unit, onDownload: () -> Unit, onRemove: () -> Unit) {
    val c = FitakaTheme.colors
    var asking by remember { mutableStateOf(false) }
    FitakaCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        FitakaToggleRow(title = AssistantText.TURN_ON, subtitle = AssistantText.OFFER, checked = ui.on, onCheckedChange = onChange)
        if (!ui.on && ui.model == ModelState.Missing) {
            Text(AssistantText.COST, style = MaterialTheme.typography.bodyMedium, color = c.inkMuted, modifier = Modifier.padding(bottom = 8.dp))
        }
    }
    if (ui.on) {
        Spacer(Modifier.height(12.dp))
        ModelStatusCard(ui.model, ui.hasRoom, onDownload)
    }
    if (ui.model != ModelState.Missing) {
        Spacer(Modifier.height(12.dp))
        FitakaButton(AssistantText.REMOVE, { asking = true }, Modifier.fillMaxWidth())
    }
    if (asking) {
        FitakaConfirmDialog(
            title = AssistantText.REMOVE_QUESTION,
            lines = listOf(AssistantText.REMOVE_DETAIL),
            confirmLabel = AssistantText.YES_REMOVE,
            dismissLabel = AssistantText.KEEP,
            onConfirm = {
                asking = false
                onRemove()
            },
            onDismiss = { asking = false },
        )
    }
}
