package com.pitakaview.app.ui.assistant

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pitakaview.app.assistant.AssistantText
import com.pitakaview.app.di.LocalAppContainer
import com.pitakaview.app.ui.components.FitakaButton
import com.pitakaview.app.ui.components.FitakaCard
import com.pitakaview.app.ui.components.FitakaConfirmDialog
import com.pitakaview.app.ui.components.FitakaIconButton
import com.pitakaview.app.ui.components.FitakaScreen
import com.pitakaview.app.ui.icons.FitakaIcons
import com.pitakaview.app.ui.mascot.Alkansya
import com.pitakaview.app.ui.mascot.AlkansyaMood
import com.pitakaview.app.ui.theme.FitakaTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
fun ChatHistoryRoute(onBack: () -> Unit, onOpen: (Long) -> Unit) {
    val store = LocalAppContainer.current.chatStore
    val scope = rememberCoroutineScope()
    LaunchedEffect(store) { store.refresh() }
    val chats by store.chats.collectAsStateWithLifecycle()
    ChatHistoryContent(
        chats = chats, onBack = onBack, onOpen = onOpen,
        onDelete = { id -> scope.launch { store.delete(id) } },
        onDeleteAll = { scope.launch { store.deleteAll() } },
    )
}

/**
 * The owner's past chats, newest first: what each was about, when, and its last words. A tap carries the chat on;
 * each can be deleted, or all of them, after a question. Kept on this phone only (said under the list).
 */
@Composable
fun ChatHistoryContent(
    chats: List<ChatSummary>?,
    onBack: () -> Unit,
    onOpen: (Long) -> Unit,
    onDelete: (Long) -> Unit,
    onDeleteAll: () -> Unit,
    today: LocalDate = LocalDate.now(),
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    var deleting by remember { mutableStateOf<ChatSummary?>(null) }
    var deletingAll by remember { mutableStateOf(false) }
    FitakaScreen(title = AssistantText.PAST_CHATS, subtitle = AssistantText.KEPT_HERE, onBack = onBack) {
        when {
            chats == null -> Unit
            chats.isEmpty() -> item(key = "empty") {
                Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Alkansya(mood = AlkansyaMood.SLEEPY, width = 110.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(AssistantText.NO_PAST_CHATS, style = type.bodyLarge, color = c.ink, modifier = Modifier.padding(horizontal = 8.dp))
                }
            }
            else -> {
                chats.forEach { chat ->
                    item(key = "chat-${chat.id}") {
                        FitakaCard(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onOpen(chat.id) }
                                .semantics { onClick(label = chat.title) { onOpen(chat.id); true } },
                        ) {
                            Row(verticalAlignment = Alignment.Top) {
                                Column(Modifier.weight(1f)) {
                                    Text(chat.title, style = type.titleMedium, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(whenSaid(chat.updatedAt, today, zone), style = type.labelMedium, color = c.inkMuted)
                                    if (chat.last.isNotBlank()) {
                                        Spacer(Modifier.height(4.dp))
                                        Text(chat.last, style = type.bodyMedium, color = c.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                FitakaIconButton(FitakaIcons.Trash, AssistantText.DELETE_CHAT + ": " + chat.title, { deleting = chat }, size = 40.dp)
                            }
                        }
                    }
                }
                item(key = "delete-all") {
                    FitakaButton(AssistantText.DELETE_ALL, { deletingAll = true }, Modifier.fillMaxWidth().padding(top = 8.dp))
                }
            }
        }
    }
    deleting?.let { chat ->
        FitakaConfirmDialog(
            title = AssistantText.DELETE_CHAT_QUESTION,
            lines = listOf(chat.title, AssistantText.DELETE_DETAIL),
            confirmLabel = AssistantText.YES_DELETE,
            dismissLabel = AssistantText.KEEP,
            onConfirm = {
                deleting = null
                onDelete(chat.id)
            },
            onDismiss = { deleting = null },
        )
    }
    if (deletingAll) {
        FitakaConfirmDialog(
            title = AssistantText.DELETE_ALL_QUESTION,
            lines = listOf(AssistantText.DELETE_ALL_DETAIL),
            confirmLabel = AssistantText.YES_DELETE,
            dismissLabel = AssistantText.KEEP,
            onConfirm = {
                deletingAll = false
                onDeleteAll()
            },
            onDismiss = { deletingAll = false },
        )
    }
}

/** "Today, 9:41 PM", "Yesterday, 8:02 AM", or "28 Nov, 3:15 PM" (with the year when it is not this one). */
fun whenSaid(at: Instant, today: LocalDate, zone: ZoneId): String {
    val time = at.atZone(zone)
    val clock = time.format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH))
    val day = time.toLocalDate()
    return when {
        day == today -> "Today, $clock"
        day == today.minusDays(1) -> "Yesterday, $clock"
        day.year == today.year -> time.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)) + ", $clock"
        else -> time.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)) + ", $clock"
    }
}
