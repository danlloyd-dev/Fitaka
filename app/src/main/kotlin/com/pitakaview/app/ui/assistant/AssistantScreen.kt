package com.pitakaview.app.ui.assistant

import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.produceState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.Image
import com.pitakaview.app.ui.receipts.rememberPicturePicker
import com.pitakaview.app.ui.receipts.ReceiptsDraft
import com.pitakaview.app.receipts.Receipts
import com.pitakaview.app.receipts.Pictures
import com.pitakaview.app.assistant.Offer
import com.pitakaview.app.assistant.ReadValue
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pitakaview.app.assistant.Assistant
import com.pitakaview.app.assistant.AssistantText
import com.pitakaview.app.assistant.BrainMissingException
import com.pitakaview.app.assistant.CloudProblem
import com.pitakaview.app.assistant.DraftOffer
import com.pitakaview.app.assistant.EntryDraft
import com.pitakaview.app.assistant.ModelState
import com.pitakaview.app.assistant.Tip
import com.pitakaview.app.di.LocalAppContainer
import com.pitakaview.app.ui.components.FitakaButton
import com.pitakaview.app.ui.components.FitakaButtonStyle
import com.pitakaview.app.ui.components.FitakaCard
import com.pitakaview.app.ui.components.FitakaChip
import com.pitakaview.app.ui.components.FitakaScreen
import com.pitakaview.app.ui.components.FitakaTextField
import com.pitakaview.app.ui.components.RevealRequest
import com.pitakaview.app.ui.components.sketchBox
import com.pitakaview.app.ui.mascot.Alkansya
import com.pitakaview.app.ui.mascot.AlkansyaMood
import com.pitakaview.app.ui.theme.FitakaDimens
import com.pitakaview.app.ui.theme.FitakaTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.pitakaview.app.assistant.markedSaved
import com.pitakaview.app.assistant.withId
import com.pitakaview.app.assistant.offerId
import com.pitakaview.app.ui.icons.FitakaIcons
import com.pitakaview.app.ui.components.FitakaIconButton
import com.pitakaview.app.data.prefs.AssistantEngine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One line of the chat. Saved with past chats (ChatStore). */
@Immutable
@Serializable
sealed interface ChatLine {
    /** [picture]: a screenshot the owner sent (the chat's own copy of it). */
    @Serializable @SerialName("owner")
    data class Owner(val text: String, val picture: String? = null) : ChatLine

    /**
     * [ownWords]: the model's answer was replaced with Fitaka's own sums (see AmountGuard). [offers]: forms to open,
     * filled in. [notes]: what to check (said small, under the answer). [read]: what a screenshot showed, value by value
     * (owner, 2026-12-01: "List what it read"); empty for anything else, and in chats kept before it.
     */
    @Serializable @SerialName("helper")
    data class Helper(
        val text: String,
        val ownWords: Boolean = false,
        val offers: List<Offer> = emptyList(),
        val notes: List<String> = emptyList(),
        val read: List<ReadValue> = emptyList(),
    ) : ChatLine
}

/**
 * The chat. Kept in a ViewModel so turning the phone keeps the conversation; nothing of it is stored, so
 * leaving the screen and coming back starts afresh (the owner's questions are not kept anywhere).
 */
class AssistantViewModel(
    private val assistant: Assistant,
    private val receipts: Receipts? = null,
    /** Where past chats are kept (on this phone only); null: the chat is not kept. */
    private val chats: ChatStore? = null,
    /** A past chat to carry on; null: the most recent one (owner, 2026-11-30), or a new one when there is none. */
    openId: Long? = null,
    /** Where forms opened from this chat say they were saved; null: the cards are never marked. */
    private val offerResults: com.pitakaview.app.assistant.OfferResults? = null,
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    val input = TextFieldState()
    val lines = mutableStateListOf<ChatLine>()
    var thinking by mutableStateOf(false)
        private set

    /** Whether an answer has come back yet: until then, a note says the first one is slower. */
    var answeredOnce by mutableStateOf(false)
        private set

    /** What the assistant is doing right now, in the owner's words (null when it is not at work). */
    var step by mutableStateOf<String?>(null)
        private set

    /** Lines up to this index have already popped in; a line after it pops in once when it first shows. */
    var playedUpTo by mutableIntStateOf(-1)
        private set

    fun played(index: Int) {
        if (index > playedUpTo) playedUpTo = index
    }

    /** The chat being shown, once it has something in it; it is saved after each answer. */
    private var chatId: Long? = null
    private var startedAt = 0L

    /** Whether there is a chat to leave for a new one. */
    val hasChat: Boolean get() = lines.isNotEmpty()

    /** Starts a new chat: the one shown is already kept with the past chats. */
    fun newChat() {
        if (thinking) return
        lines.clear()
        chatId = null
        playedUpTo = -1
        step = null
        viewModelScope.launch { agent.reset() }
    }

    /** Opens a past chat to carry on: its lines as they were, and the model given what was said. */
    private suspend fun open(id: Long) {
        val saved = chats?.load(id) ?: return
        val shown = ChatStore.withoutMissingPictures(saved.lines)
        lines.clear()
        lines.addAll(shown)
        playedUpTo = lines.lastIndex
        chatId = saved.id
        startedAt = saved.startedAt
        answeredOnce = true
        agent.resume(ChatStore.turnsOf(shown))
    }

    /** Cards whose form was saved say so (and the chat is kept that way). */
    private suspend fun markSaved(ids: Set<String>) {
        var changed = false
        for (i in lines.indices) {
            val line = lines[i] as? ChatLine.Helper ?: continue
            if (line.offers.none { !it.saved && it.offerId in ids }) continue
            lines[i] = line.copy(offers = line.offers.map { if (!it.saved && it.offerId in ids) it.markedSaved() else it })
            changed = true
        }
        if (changed) keep()
    }

    /** Each offer gets an id, which its form says back when it is saved. */
    private fun withIds(offers: List<Offer>) = offers.map { it.withId(java.util.UUID.randomUUID().toString()) }

    /** Saves the chat as it is now, to come back to (kept on this phone only, until the owner deletes it). */
    private suspend fun keep() {
        val store = chats ?: return
        if (lines.isEmpty()) return
        val at = now()
        val id = chatId ?: at.also { chatId = it; startedAt = it }
        runCatching { store.save(SavedChat(id, ChatStore.titleOf(lines).ifBlank { AssistantText.SCREENSHOT }, startedAt, at, lines.toList())) }
            .onFailure { Log.w(TAG, "The chat could not be saved", it) }
    }

    /** Null while they are being worked out. */
    var tips by mutableStateOf<List<Tip>?>(null)
        private set
    var hasRoom by mutableStateOf(true)
        private set

    val model: StateFlow<ModelState> = assistant.model.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ModelState.Missing)

    private val agent = assistant.newAgent()

    init {
        viewModelScope.launch {
            (openId ?: chats?.mostRecentId())?.let { open(it) }
            offerResults?.saved?.collect { ids -> markSaved(ids) }
        }
        viewModelScope.launch {
            tips = try {
                assistant.tips()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Tips could not be worked out", e)
                emptyList()
            }
            hasRoom = assistant.hasRoom()
        }
    }

    fun send(text: String = input.text.toString()) {
        val question = text.trim()
        if (question.isEmpty() || thinking) return
        lines += ChatLine.Owner(question)
        input.clearText()
        thinking = true
        viewModelScope.launch {
            val line = try {
                agent.ask(question) { step = it }.let { a -> ChatLine.Helper(a.text, a.ownWords, withIds(a.drafts.map { Offer.Entry(it.draft, it.summary) })) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudProblem) {
                ChatLine.Helper(e.message ?: AssistantText.FAILED_ANSWER)
            } catch (e: BrainMissingException) {
                ChatLine.Helper(AssistantText.NOT_READY)
            } catch (e: Exception) {
                Log.e(TAG, "The assistant could not answer", e)
                ChatLine.Helper(AssistantText.FAILED_ANSWER)
            }
            lines += line
            step = null
            thinking = false
            answeredOnce = true
            keep()
        }
    }

    fun download() {
        assistant.download()
    }

    /**
     * A screenshot the owner sent: read on the phone, and answered with the form it fits, filled in. The screenshot
     * is staged (made smaller) first: the model reads that copy, and it is offered as the entry's picture.
     */
    fun readScreenshot(bytes: ByteArray) {
        if (thinking) return
        thinking = true
        step = AssistantText.STEP_SCREENSHOT
        viewModelScope.launch {
            val staged = receipts?.files?.stage(bytes)
            if (staged == null) {
                lines += ChatLine.Helper(ReceiptsDraft.NOT_A_PICTURE)
                step = null
                thinking = false
                return@launch
            }
            val kept = chats?.keepPicture(staged)
            lines += ChatLine.Owner(AssistantText.SCREENSHOT, (kept ?: staged).path)
            val line = try {
                assistant.screenshotReader().read(staged, original = bytes).let { ChatLine.Helper(it.words, offers = withIds(it.offers), notes = it.notes, read = it.read) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudProblem) {
                ChatLine.Helper(e.message ?: AssistantText.FAILED_ANSWER)
            } catch (e: BrainMissingException) {
                ChatLine.Helper(AssistantText.NOT_READY)
            } catch (e: Exception) {
                Log.e(TAG, "The screenshot could not be read", e)
                ChatLine.Helper(AssistantText.FAILED_ANSWER)
            }
            lines += line
            step = null
            thinking = false
            answeredOnce = true
            keep()
        }
    }

    override fun onCleared() {
        // The chat holds memory in the model runner: let it go, even though this ViewModel's scope is over.
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch { agent.reset() }
    }

    private companion object {
        const val TAG = "FitakaAssistant"
    }
}

@Composable
fun AssistantRoute(onBack: () -> Unit, onOpenOffer: (Offer) -> Unit, chatId: Long? = null, onHistory: () -> Unit = {}) {
    val container = LocalAppContainer.current
    val vm = viewModel { AssistantViewModel(container.assistant, container.receipts, container.chatStore, chatId, container.offerResults) }
    val model by vm.model.collectAsStateWithLifecycle()
    val engine by container.assistant.engine.collectAsStateWithLifecycle(initialValue = AssistantEngine.ONLINE)
    val ownerTitle by container.assistant.ownerTitle.collectAsStateWithLifecycle(initialValue = null)
    AssistantContent(
        model = model, tips = vm.tips, lines = vm.lines, thinking = vm.thinking, answeredOnce = vm.answeredOnce,
        step = vm.step, playedUpTo = vm.playedUpTo, onPlayed = vm::played,
        subtitle = if (engine == AssistantEngine.PHONE) AssistantText.SUBTITLE_PHONE else AssistantText.SUBTITLE_ONLINE,
        onHistory = onHistory, onNewChat = if (vm.hasChat) vm::newChat else null,
        ownerTitle = ownerTitle,
        hasRoom = vm.hasRoom, input = vm.input, onSend = { vm.send() }, onSuggestion = vm::send,
        onDownload = vm::download, onOpenOffer = onOpenOffer, onBack = onBack, onScreenshot = { vm.readScreenshot(it) },
    )
}

const val ASSISTANT_INPUT_TAG = "assistant-input"

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssistantContent(
    model: ModelState,
    tips: List<Tip>?,
    lines: List<ChatLine>,
    thinking: Boolean,
    answeredOnce: Boolean,
    hasRoom: Boolean,
    input: TextFieldState,
    onSend: () -> Unit,
    onSuggestion: (String) -> Unit,
    onDownload: () -> Unit,
    onOpenOffer: (Offer) -> Unit,
    onBack: () -> Unit,
    onScreenshot: suspend (ByteArray) -> Unit = {},
    /** What it is doing while [thinking]. */
    step: String? = null,
    /** Lines after this index pop in when they first show; pictures of the screen pass the default, so nothing moves. */
    playedUpTo: Int = Int.MAX_VALUE,
    onPlayed: (Int) -> Unit = {},
    subtitle: String? = null,
    /** Past chats; null hides the button. */
    onHistory: (() -> Unit)? = null,
    /** A new chat; null (nothing to leave yet) hides the button. */
    onNewChat: (() -> Unit)? = null,
    /** How the owner is called (Bossing, Madam), or null. */
    ownerTitle: String? = null,
) {
    val pickScreenshot = rememberPicturePicker(onScreenshot)
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    val ready = model == ModelState.Ready
    FitakaScreen(
        title = AssistantText.TITLE,
        subtitle = subtitle,
        actions = {
            // The two chat buttons as a pair, close together (the bar's own spacing is for things apart).
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                onNewChat?.let { FitakaIconButton(FitakaIcons.NewChat, AssistantText.NEW_CHAT, { if (!thinking) it() }) }
                onHistory?.let { FitakaIconButton(FitakaIcons.History, AssistantText.PAST_CHATS, it) }
            }
        },
        onBack = onBack,
        // The newest line comes into view as it arrives.
        reveal = if (lines.isEmpty() && !thinking) null else RevealRequest(if (thinking) "thinking" else "line-${lines.lastIndex}", lines.size * 2 + if (thinking) 1 else 0),
        // The message box sits on a colour of its own (owner, 2026-11-30: "a line is not enough").
        pinnedFill = c.homeTint,
        pinnedAction = if (!ready) null else {
            {
                Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FitakaTextField(
                        state = input, label = "Message", placeholder = AssistantText.PLACEHOLDER,
                        modifier = Modifier.weight(1f).testTag(ASSISTANT_INPUT_TAG),
                        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        onKeyboardAction = { onSend() },
                    )
                    // A screenshot to read: a paperclip just before Send, as in a messaging app.
                    FitakaIconButton(FitakaIcons.Attach, AssistantText.ATTACH, { if (!thinking) pickScreenshot() }, Modifier.padding(bottom = 6.dp))
                    FitakaButton(AssistantText.SEND, onSend, style = FitakaButtonStyle.Primary, enabled = !thinking)
                }
                }
            }
        },
    ) {
        item(key = "tips") {
            FitakaCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Alkansya(mood = AlkansyaMood.HAPPY, width = 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(AssistantText.TIPS_TITLE, style = type.titleMedium, color = c.ink, modifier = Modifier.semantics { heading() })
                }
                Spacer(Modifier.height(8.dp))
                when {
                    tips == null -> Text("…", style = type.bodyMedium, color = c.inkMuted)
                    tips.isEmpty() -> Text(AssistantText.NO_TIPS, style = type.bodyMedium, color = c.ink)
                    else -> tips.forEach { tip ->
                        Row(Modifier.padding(vertical = 4.dp)) {
                            Text("•", style = type.bodyMedium, color = c.ink, modifier = Modifier.width(16.dp))
                            Text(tip.text, style = type.bodyMedium, color = c.ink)
                        }
                    }
                }
            }
        }
        if (!ready) {
            item(key = "status") {
                // Without a key, the card itself says where to add it; the download note is for the phone model.
                ModelStatusCard(model, hasRoom, onDownload, note = AssistantText.NOT_READY.takeIf { model != ModelState.NeedsKey })
            }
        }
        if (ready && lines.isEmpty() && !thinking) {
            item(key = "suggestions") { Greeting(AssistantText.SUGGESTIONS, onSuggestion, AssistantText.greeting(ownerTitle)) }
        }
        lines.forEachIndexed { index, line ->
            item(key = "line-$index") {
                // A line pops in once, as it arrives; one already seen (scrolled back to, or the screen turned) stays put.
                val fresh = remember { index > playedUpTo }
                LaunchedEffect(Unit) { if (fresh) onPlayed(index) }
                PopIn(play = fresh) {
                    when (line) {
                        is ChatLine.Owner -> OwnerBubble(line.text, line.picture)
                        is ChatLine.Helper -> HelperBubble(line, onOpenOffer, fresh)
                    }
                }
            }
        }
        if (thinking) {
            item(key = "thinking") { ThinkingRow(step, firstAnswer = !answeredOnce) }
        }
    }
}

@Composable
private fun OwnerBubble(text: String, picture: String? = null) {
    val c = FitakaTheme.colors
    if (picture != null) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { ChatPicture(picture) }
        return
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = c.ink,
            modifier = Modifier
                .widthIn(max = 300.dp)
                .sketchBox(RoundedCornerShape(FitakaDimens.corner), c.iconButton, c.ink, borderWidth = FitakaDimens.borderThin)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun HelperBubble(line: ChatLine.Helper, onOpenOffer: (Offer) -> Unit, fresh: Boolean = false) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    Row(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.Top) {
        AnimatedAlkansya(width = 40.dp, hop = fresh)
        Spacer(Modifier.width(8.dp))
        FitakaCard(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
            CountUpAnswer(line.text, play = fresh)
            if (line.read.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                ReadList(line.read)
            }
            line.offers.forEach { offer ->
                Spacer(Modifier.height(10.dp))
                OfferPanel(offer) { onOpenOffer(offer) }
            }
            if (line.notes.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { line.notes.forEach { NoteLine(it) } }
            }
            if (line.ownWords) {
                Spacer(Modifier.height(10.dp))
                OwnWordsBadge()
            }
        }
    }
}

/** Where the model stands, with the one action that helps: download, try again, or nothing while it runs. */
@Composable
fun ModelStatusCard(model: ModelState, hasRoom: Boolean, onDownload: () -> Unit, modifier: Modifier = Modifier, note: String? = null) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    FitakaCard(modifier.fillMaxWidth()) {
        val (words, action) = when (model) {
            ModelState.Ready -> AssistantText.READY to null
            ModelState.NeedsKey -> AssistantText.CLOUD_NO_KEY to null
            ModelState.Missing -> (if (hasRoom) AssistantText.MISSING else AssistantText.NO_ROOM) to (if (hasRoom) AssistantText.DOWNLOAD else null)
            ModelState.Waiting -> AssistantText.WAITING to null
            is ModelState.Downloading -> AssistantText.downloading(model.bytes, model.total) to null
            is ModelState.Failed -> model.message to AssistantText.TRY_AGAIN
        }
        Text(words, style = type.bodyLarge, color = c.ink, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (model is ModelState.Downloading) {
            Spacer(Modifier.height(8.dp))
            ProgressBar(if (model.total > 0) model.bytes.toFloat() / model.total else 0f)
        }
        if (model == ModelState.Missing || model is ModelState.Failed) {
            Spacer(Modifier.height(4.dp))
            Text(AssistantText.COST, style = type.bodyMedium, color = c.inkMuted)
        }
        note?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = type.bodyMedium, color = c.inkMuted)
        }
        action?.let {
            Spacer(Modifier.height(12.dp))
            FitakaButton(it, onDownload, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ProgressBar(fraction: Float) {
    val c = FitakaTheme.colors
    Box(Modifier.fillMaxWidth().height(14.dp).sketchBox(RoundedCornerShape(7.dp), c.card, c.ink, borderWidth = FitakaDimens.borderThin)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().sketchBox(RoundedCornerShape(7.dp), c.primary, c.ink, borderWidth = FitakaDimens.borderThin))
    }
}
