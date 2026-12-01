package com.pitakaview.app.ui.assistant

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pitakaview.app.assistant.AssistantText
import com.pitakaview.app.assistant.CloudKey
import com.pitakaview.app.assistant.ModelState
import com.pitakaview.app.data.prefs.AssistantEngine
import com.pitakaview.app.data.prefs.AssistantLanguage
import com.pitakaview.app.di.LocalAppContainer
import com.pitakaview.app.ui.components.FitakaButton
import com.pitakaview.app.ui.components.FitakaButtonStyle
import com.pitakaview.app.ui.components.FitakaCard
import com.pitakaview.app.ui.components.FitakaConfirmDialog
import com.pitakaview.app.ui.components.FitakaSegmented
import com.pitakaview.app.ui.components.FitakaTextField
import com.pitakaview.app.ui.components.FitakaToggleRow
import com.pitakaview.app.ui.theme.FitakaTheme
import kotlinx.coroutines.launch

/** What the Assistant card in Settings shows. */
data class AssistantSettingsUi(
    val on: Boolean = false,
    val engine: AssistantEngine = AssistantEngine.ONLINE,
    /** The model on the phone, whichever engine is chosen. */
    val phoneModel: ModelState = ModelState.Missing,
    val hasRoom: Boolean = true,
    /** The saved Cloudflare account's last four characters; null when no key is saved. */
    val keyAccountEnd: String? = null,
    /** What the last key check said (null: nothing to say). */
    val keyNote: String? = null,
    val checking: Boolean = false,
    val language: AssistantLanguage = AssistantLanguage.AS_I_WRITE,
)

/** The card's state and what its parts do. */
class AssistantSettings(
    val ui: AssistantSettingsUi,
    val onChange: (Boolean) -> Unit,
    val onDownload: () -> Unit,
    val onRemove: () -> Unit,
    val onEngine: (AssistantEngine) -> Unit = {},
    val onSaveKey: (CloudKey) -> Unit = {},
    val onRemoveKey: () -> Unit = {},
    val onLanguage: (AssistantLanguage) -> Unit = {},
)

@Composable
fun rememberAssistantSettings(): AssistantSettings {
    val container = LocalAppContainer.current
    val assistant = container.assistant
    val scope = rememberCoroutineScope()
    val on by assistant.on.collectAsStateWithLifecycle(initialValue = false)
    val engine by assistant.engine.collectAsStateWithLifecycle(initialValue = AssistantEngine.ONLINE)
    val phoneModel by remember(assistant) { assistant.phoneModel }.collectAsStateWithLifecycle(initialValue = ModelState.Missing)
    val keySaved by remember(assistant) { assistant.keySaved }.collectAsStateWithLifecycle(initialValue = false)
    val language by assistant.language.collectAsStateWithLifecycle(initialValue = AssistantLanguage.AS_I_WRITE)
    var accountEnd by remember { mutableStateOf<String?>(null) }
    var keyNote by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    LaunchedEffect(keySaved) { accountEnd = if (keySaved) assistant.savedAccountEnd() else null }
    val hasRoom = remember(phoneModel) { assistant.hasRoom() }
    return AssistantSettings(
        ui = AssistantSettingsUi(on, engine, phoneModel, hasRoom, accountEnd, keyNote, checking, language),
        onLanguage = { chosen -> scope.launch { assistant.setLanguage(chosen) } },
        // Switching off keeps the key and the phone model, so switching on again is instant.
        onChange = { wanted -> scope.launch { if (wanted) assistant.turnOn() else assistant.turnOff(removeModel = false) } },
        onDownload = assistant::download,
        onRemove = { scope.launch { assistant.removePhoneModel() } },
        onEngine = { chosen -> scope.launch { assistant.setEngine(chosen) } },
        onSaveKey = { key ->
            if (!checking) {
                checking = true
                keyNote = null
                scope.launch {
                    keyNote = try {
                        assistant.saveKey(key) ?: AssistantText.KEY_WORKS
                    } finally {
                        checking = false
                    }
                }
            }
        },
        onRemoveKey = {
            keyNote = null
            scope.launch { assistant.removeKey() }
        },
    )
}

/**
 * The switch; then (while on) where it thinks, with what that means for privacy; then online the owner's
 * Cloudflare key, or on the phone where its model stands. A phone model on the phone, or on its way, can be removed
 * again whichever is chosen, after a question: it is 3.66 GB.
 */
@Composable
fun AssistantCard(
    ui: AssistantSettingsUi,
    onChange: (Boolean) -> Unit,
    onDownload: () -> Unit,
    onRemove: () -> Unit,
    onEngine: (AssistantEngine) -> Unit = {},
    onSaveKey: (CloudKey) -> Unit = {},
    onRemoveKey: () -> Unit = {},
    onLanguage: (AssistantLanguage) -> Unit = {},
) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    var asking by remember { mutableStateOf(false) }
    FitakaCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        FitakaToggleRow(title = AssistantText.TURN_ON, subtitle = AssistantText.OFFER, checked = ui.on, onCheckedChange = onChange)
        if (!ui.on) {
            Text(AssistantText.HOW, style = type.bodyMedium, color = c.inkMuted, modifier = Modifier.padding(bottom = 8.dp))
        }
    }
    if (ui.on) {
        Spacer(Modifier.height(12.dp))
        FitakaCard(Modifier.fillMaxWidth()) {
            Text(AssistantText.ENGINE_TITLE, style = type.titleMedium, color = c.ink)
            Spacer(Modifier.height(8.dp))
            FitakaSegmented(
                options = listOf(AssistantText.ONLINE, AssistantText.PHONE),
                selectedIndex = if (ui.engine == AssistantEngine.PHONE) 1 else 0,
                onSelect = { onEngine(if (it == 1) AssistantEngine.PHONE else AssistantEngine.ONLINE) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (ui.engine == AssistantEngine.PHONE) AssistantText.PHONE_PRIVACY else AssistantText.ONLINE_PRIVACY,
                style = type.bodyMedium, color = c.inkMuted,
            )
            Spacer(Modifier.height(16.dp))
            Text(AssistantText.LANGUAGE_TITLE, style = type.titleMedium, color = c.ink)
            Spacer(Modifier.height(8.dp))
            val languages = AssistantLanguage.entries
            FitakaSegmented(
                options = listOf(AssistantText.LANG_AS_I_WRITE, AssistantText.LANG_ENGLISH, AssistantText.LANG_TAGALOG),
                selectedIndex = languages.indexOf(ui.language),
                onSelect = { onLanguage(languages[it]) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(12.dp))
        if (ui.engine == AssistantEngine.ONLINE) {
            CloudKeyCard(ui, onSaveKey, onRemoveKey)
        } else {
            ModelStatusCard(ui.phoneModel, ui.hasRoom, onDownload)
        }
    }
    if (ui.phoneModel != ModelState.Missing) {
        Spacer(Modifier.height(12.dp))
        FitakaButton(AssistantText.REMOVE_PHONE_MODEL, { asking = true }, Modifier.fillMaxWidth())
    }
    if (asking) {
        FitakaConfirmDialog(
            title = AssistantText.REMOVE_MODEL_QUESTION,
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

/**
 * The owner's Cloudflare key: saved (which account, and Remove), or how to get one and where to put it.
 *
 * The token is never in a text box: Compose's text boxes, the secure one included, hand their text to Android's
 * accessibility layer as it is (seen in a test on 2026-11-30), where any accessibility app could read it. It is
 * pasted with a button into memory only (not into saved screen state), and the clipboard is cleared once it is in.
 */
@Composable
private fun CloudKeyCard(ui: AssistantSettingsUi, onSaveKey: (CloudKey) -> Unit, onRemoveKey: () -> Unit) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    val context = LocalContext.current
    val account = rememberTextFieldState()
    var token by remember { mutableStateOf("") }
    var pasteWrong by remember { mutableStateOf(false) }
    var tried by remember { mutableStateOf(false) }
    FitakaCard(Modifier.fillMaxWidth()) {
        val end = ui.keyAccountEnd
        if (end != null) {
            Text(AssistantText.keySaved(end), style = type.bodyLarge, color = c.ink)
            ui.keyNote?.let { Note(it) }
            Spacer(Modifier.height(12.dp))
            FitakaButton(AssistantText.REMOVE_KEY, {
                account.clear()
                token = ""
                tried = false
                onRemoveKey()
            }, Modifier.fillMaxWidth())
            return@FitakaCard
        }
        Text(AssistantText.KEY_STEPS, style = type.bodyMedium, color = c.ink)
        Spacer(Modifier.height(12.dp))
        val accountWrong = tried && !CloudKey.accountLooksRight(account.text.toString())
        FitakaTextField(
            account, AssistantText.ACCOUNT_LABEL,
            supportingText = AssistantText.ACCOUNT_WRONG.takeIf { accountWrong }, isError = accountWrong,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
        )
        Spacer(Modifier.height(12.dp))
        Text(AssistantText.TOKEN_LABEL, style = type.labelLarge, color = c.ink)
        Spacer(Modifier.height(4.dp))
        val tokenNote = when {
            pasteWrong || (tried && token.isEmpty()) -> AssistantText.TOKEN_WRONG
            token.isEmpty() -> AssistantText.TOKEN_NONE
            else -> AssistantText.tokenPasted(token.takeLast(4))
        }
        Text(tokenNote, style = type.bodyMedium, color = c.ink, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Spacer(Modifier.height(8.dp))
        FitakaButton(AssistantText.PASTE_TOKEN, {
            val pasted = pasteToken(context)
            pasteWrong = pasted == null
            if (pasted != null) token = pasted
        }, Modifier.fillMaxWidth())
        ui.keyNote?.let { Note(it) }
        Spacer(Modifier.height(12.dp))
        FitakaButton(
            if (ui.checking) AssistantText.CHECKING else AssistantText.SAVE_KEY,
            {
                tried = true
                val key = CloudKey(account.text.toString().trim(), token)
                if (CloudKey.accountLooksRight(key.accountId) && CloudKey.tokenLooksRight(key.token)) onSaveKey(key)
            },
            Modifier.fillMaxWidth(),
            style = FitakaButtonStyle.Primary,
            enabled = !ui.checking,
        )
    }
}

/**
 * Takes an API token from the clipboard: null when what is there does not look like one (and then nothing is
 * cleared). Once taken, the clipboard is cleared, so the token does not sit there for other apps.
 */
private fun pasteToken(context: Context): String? {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
    val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
    if (text == null || !CloudKey.tokenLooksRight(text)) return null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) clipboard.clearPrimaryClip() else clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
    return text
}

@Composable
private fun Note(text: String) {
    Spacer(Modifier.height(8.dp))
    Text(
        text, style = MaterialTheme.typography.bodyMedium, color = FitakaTheme.colors.ink,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

private fun TextFieldState.clear() = setTextAndPlaceCursorAtEnd("")
