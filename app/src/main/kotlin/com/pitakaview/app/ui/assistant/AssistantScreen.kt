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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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

/** One line of the chat. */
@Immutable
sealed interface ChatLine {
    /** [picture]: a screenshot the owner sent (its staged file). */
    data class Owner(val text: String, val picture: String? = null) : ChatLine

    /**
     * [ownWords]: the model's answer was replaced with Fitaka's own sums (see AmountGuard). [offers]: forms to open,
     * filled in. [notes]: what to check (said small, under the answer).
     */
    data class Helper(val text: String, val ownWords: Boolean = false, val offers: List<Offer> = emptyList(), val notes: List<String> = emptyList()) : ChatLine
}

/**
 * The chat. Kept in a ViewModel so turning the phone keeps the conversation; nothing of it is stored, so
 * leaving the screen and coming back starts afresh (the owner's questions are not kept anywhere).
 */
class AssistantViewModel(private val assistant: Assistant, private val receipts: Receipts? = null) : ViewModel() {
    val input = TextFieldState()
    val lines = mutableStateListOf<ChatLine>()
    var thinking by mutableStateOf(false)
        private set

    /** Whether an answer has come back yet: until then, a note says the first one is slower. */
    var answeredOnce by mutableStateOf(false)
        private set

    /** Null while they are being worked out. */
    var tips by mutableStateOf<List<Tip>?>(null)
        private set
    var hasRoom by mutableStateOf(true)
        private set

    val model: StateFlow<ModelState> = assistant.model.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ModelState.Missing)

    private val agent = assistant.newAgent()

    init {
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
                agent.ask(question).let { a -> ChatLine.Helper(a.text, a.ownWords, a.drafts.map { Offer.Entry(it.draft, it.summary) }) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: BrainMissingException) {
                ChatLine.Helper(AssistantText.NOT_READY)
            } catch (e: Exception) {
                Log.e(TAG, "The assistant could not answer", e)
                ChatLine.Helper(AssistantText.FAILED_ANSWER)
            }
            lines += line
            thinking = false
            answeredOnce = true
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
        viewModelScope.launch {
            val staged = receipts?.files?.stage(bytes)
            if (staged == null) {
                lines += ChatLine.Helper(ReceiptsDraft.NOT_A_PICTURE)
                thinking = false
                return@launch
            }
            lines += ChatLine.Owner(AssistantText.SCREENSHOT, staged.path)
            val line = try {
                assistant.screenshotReader().read(staged).let { ChatLine.Helper(it.words, offers = it.offers, notes = it.notes) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: BrainMissingException) {
                ChatLine.Helper(AssistantText.NOT_READY)
            } catch (e: Exception) {
                Log.e(TAG, "The screenshot could not be read", e)
                ChatLine.Helper(AssistantText.FAILED_ANSWER)
            }
            lines += line
            thinking = false
            answeredOnce = true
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
fun AssistantRoute(onBack: () -> Unit, onOpenOffer: (Offer) -> Unit) {
    val container = LocalAppContainer.current
    val vm = viewModel { AssistantViewModel(container.assistant, container.receipts) }
    val model by vm.model.collectAsStateWithLifecycle()
    AssistantContent(
        model = model, tips = vm.tips, lines = vm.lines, thinking = vm.thinking, answeredOnce = vm.answeredOnce,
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
) {
    val pickScreenshot = rememberPicturePicker(onScreenshot)
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    val ready = model == ModelState.Ready
    FitakaScreen(
        title = AssistantText.TITLE,
        subtitle = "On this phone only",
        onBack = onBack,
        // The newest line comes into view as it arrives.
        reveal = if (lines.isEmpty() && !thinking) null else RevealRequest(if (thinking) "thinking" else "line-${lines.lastIndex}", lines.size * 2 + if (thinking) 1 else 0),
        pinnedAction = if (!ready) null else {
            {
                Column {
                FitakaChip(AssistantText.READ_SCREENSHOT, selected = false, onClick = { if (!thinking) pickScreenshot() })
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FitakaTextField(
                        state = input, label = "Message", placeholder = AssistantText.PLACEHOLDER,
                        modifier = Modifier.weight(1f).testTag(ASSISTANT_INPUT_TAG),
                        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        onKeyboardAction = { onSend() },
                    )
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
            item(key = "status") { ModelStatusCard(model, hasRoom, onDownload, note = AssistantText.NOT_READY) }
        }
        if (ready && lines.isEmpty() && !thinking) {
            item(key = "suggestions") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistantText.SUGGESTIONS.forEach { FitakaChip(it, selected = false, onClick = { onSuggestion(it) }) }
                }
            }
        }
        lines.forEachIndexed { index, line ->
            item(key = "line-$index") {
                when (line) {
                    is ChatLine.Owner -> OwnerBubble(line.text, line.picture)
                    is ChatLine.Helper -> HelperBubble(line, onOpenOffer)
                }
            }
        }
        if (thinking) {
            item(key = "thinking") {
                Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Alkansya(mood = AlkansyaMood.SLEEPY, width = 36.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(AssistantText.THINKING, style = type.bodyLarge, color = c.ink)
                    }
                    if (!answeredOnce) Text(AssistantText.FIRST_ANSWER, style = type.bodySmall, color = c.inkMuted, modifier = Modifier.padding(start = 44.dp))
                }
            }
        }
    }
}

@Composable
private fun OwnerBubble(text: String, picture: String? = null) {
    val c = FitakaTheme.colors
    if (picture != null) {
        val small by produceState<ImageBitmap?>(null, picture) { value = withContext(Pictures.decoding) { Pictures.preview(File(picture), 360)?.asImageBitmap() } }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            small?.let {
                Image(
                    it, contentDescription = text,
                    modifier = Modifier.widthIn(max = 160.dp).heightIn(max = 280.dp)
                        .sketchBox(RoundedCornerShape(FitakaDimens.corner), c.card, c.ink, borderWidth = FitakaDimens.borderThin)
                        .clip(RoundedCornerShape(FitakaDimens.corner)),
                    contentScale = ContentScale.Fit,
                )
            } ?: Text(text, style = MaterialTheme.typography.bodyLarge, color = c.ink)
        }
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
private fun HelperBubble(line: ChatLine.Helper, onOpenOffer: (Offer) -> Unit) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    Row(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.Top) {
        Alkansya(mood = AlkansyaMood.HELLO, width = 36.dp)
        Spacer(Modifier.width(8.dp))
        FitakaCard(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
            Text(line.text, style = type.bodyLarge, color = c.ink)
            if (line.ownWords) {
                Text(AssistantText.OWN_WORDS, style = type.bodySmall, color = c.inkMuted, modifier = Modifier.padding(top = 4.dp))
            }
            line.offers.forEach { offer ->
                Spacer(Modifier.height(8.dp))
                Text(offer.summary.replaceFirstChar { it.uppercase() }, style = type.titleSmall, color = c.ink)
                Spacer(Modifier.height(4.dp))
                FitakaButton(AssistantText.CHECK_AND_SAVE, { onOpenOffer(offer) }, Modifier.fillMaxWidth())
            }
            line.notes.forEach { note ->
                Text(note, style = type.bodySmall, color = c.inkMuted, modifier = Modifier.padding(top = 6.dp))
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
