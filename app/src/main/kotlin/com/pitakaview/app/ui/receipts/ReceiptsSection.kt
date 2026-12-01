package com.pitakaview.app.ui.receipts

import kotlinx.coroutines.CancellationException
import com.pitakaview.app.assistant.ScreenshotResult
import com.pitakaview.app.assistant.ScreenshotReader
import com.pitakaview.app.assistant.BrainMissingException
import com.pitakaview.app.assistant.CloudProblem
import com.pitakaview.app.assistant.AssistantText
import androidx.compose.foundation.lazy.LazyListScope
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pitakaview.app.data.db.entity.ReceiptEntity
import com.pitakaview.app.receipts.Pictures
import com.pitakaview.app.receipts.ReceiptOwner
import com.pitakaview.app.receipts.Receipts
import com.pitakaview.app.ui.components.FitakaButton
import com.pitakaview.app.ui.components.FitakaButtonStyle
import com.pitakaview.app.ui.components.FitakaCard
import com.pitakaview.app.ui.components.ProblemText
import com.pitakaview.app.ui.components.SectionHeader
import com.pitakaview.app.ui.components.sketchBox
import com.pitakaview.app.ui.theme.FitakaDimens
import com.pitakaview.app.ui.theme.FitakaTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One picture on a form: one already kept ([row] set) or one added on this form and not saved yet. */
data class ReceiptItem(val key: String, val file: File, val row: ReceiptEntity? = null)

/**
 * The pictures of the entry or loan a form is open on. Added and removed pictures wait for the form's Save, like
 * every other part of it; leaving without saving keeps what was there.
 */
class ReceiptsDraft(private val receipts: Receipts?) {
    var items by mutableStateOf(emptyList<ReceiptItem>())
        private set
    private var removed = emptyList<ReceiptEntity>()

    /** Said under the pictures: a file that was not a picture. */
    var problem by mutableStateOf<String?>(null)
        private set

    suspend fun load(owner: ReceiptOwner) {
        val r = receipts ?: return
        items = r.of(owner).map { ReceiptItem("kept-${it.id}", r.files.file(it.fileName), it) }
    }

    /** A picture already staged (the screenshot a form was filled in from). */
    fun addStaged(path: String?) {
        val file = path?.let(::File)?.takeIf { it.exists() } ?: return
        if (items.none { it.file == file }) items = items + ReceiptItem("new-${file.name}", file)
    }

    suspend fun add(bytes: ByteArray) {
        val staged = receipts?.files?.stage(bytes)
        if (staged == null) {
            problem = NOT_A_PICTURE
            return
        }
        problem = null
        items = items + ReceiptItem("new-${staged.name}", staged)
    }

    fun remove(item: ReceiptItem) {
        items = items - item
        item.row?.let { removed = removed + it }
    }

    /** Saves the pictures with [owner]: after the entry or loan itself was saved. */
    suspend fun commit(owner: ReceiptOwner) {
        val r = receipts ?: return
        r.commit(owner, added = items.filter { it.row == null }.map { it.file }, removed = removed)
        removed = emptyList()
    }

    companion object {
        const val NOT_A_PICTURE = "That file is not a picture this phone can open."
    }
}

const val RECEIPTS_TITLE = "Pictures"
const val ADD_PICTURE = "Add a picture"
const val READ_SCREENSHOT = "Fill in from a screenshot"
const val READING = "Reading the screenshot…"
const val PICTURE_MISSING = "Not on this phone"
const val REMOVE_PICTURE = "Remove this picture"
const val PICTURE_TAG = "receipt-picture"

/** Reads what the owner picked in Android's photo picker. Null when it cannot be opened. */
suspend fun readPicked(context: Context, uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
    try {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
    } catch (e: Exception) {
        Log.w("FitakaReceipts", "The picked picture could not be read", e)
        null
    }
}

/**
 * Android's photo picker: shows only pictures, needs no permission, and hands over just the one picked. [onPicked]
 * gets its bytes. Returns what opens it.
 */
@Composable
fun rememberPicturePicker(onPicked: suspend (ByteArray) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { readPicked(context, uri)?.let { onPicked(it) } }
    }
    return { launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
}

/** "Fill in from a screenshot", shown on a form only while the assistant can read pictures. */
@Composable
fun ScreenshotFillButton(reading: Boolean, note: String?, onPicked: suspend (ByteArray) -> Unit) {
    val pick = rememberPicturePicker(onPicked)
    Column {
        FitakaButton(if (reading) READING else READ_SCREENSHOT, pick, Modifier.fillMaxWidth(), enabled = !reading)
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = FitakaTheme.colors.inkMuted, modifier = Modifier.padding(start = 4.dp, top = 4.dp)) }
    }
}

/** The pictures of an entry or a loan: small previews, Add a picture, and a tap to see one big or remove it. */
@Composable
fun ReceiptsSection(items: List<ReceiptItem>, problem: String?, onPicked: suspend (ByteArray) -> Unit, onRemove: (ReceiptItem) -> Unit) {
    val c = FitakaTheme.colors
    var open by remember { mutableStateOf<ReceiptItem?>(null) }
    val pick = rememberPicturePicker(onPicked)
    Column {
        SectionHeader(RECEIPTS_TITLE)
        Spacer(Modifier.height(8.dp))
        if (items.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items.forEachIndexed { i, item ->
                    Thumbnail(
                        item,
                        Modifier.testTag(PICTURE_TAG).semantics { contentDescription = "Picture ${i + 1}" }
                            .clickable(role = Role.Button) { open = item },
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        FitakaButton(ADD_PICTURE, pick, Modifier.fillMaxWidth())
        problem?.let { ProblemText(it) }
        Text(
            "Kept on this phone only: pictures are not in your backups.",
            style = MaterialTheme.typography.bodySmall, color = c.inkMuted, modifier = Modifier.padding(start = 4.dp, top = 4.dp),
        )
    }
    open?.let { item ->
        Dialog(onDismissRequest = { open = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            FitakaCard(Modifier.padding(16.dp).fillMaxWidth()) {
                val big by produceState<ImageBitmap?>(null, item.file) { value = withContext(Pictures.decoding) { Pictures.preview(item.file, 1200)?.asImageBitmap() } }
                Box(Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 520.dp), contentAlignment = Alignment.Center) {
                    big?.let { Image(it, contentDescription = "The picture", modifier = Modifier.fillMaxWidth(), contentScale = ContentScale.Fit) }
                        ?: Text(PICTURE_MISSING, style = MaterialTheme.typography.bodyLarge, color = c.inkMuted)
                }
                Spacer(Modifier.height(12.dp))
                FitakaButton(REMOVE_PICTURE, { onRemove(item); open = null }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                FitakaButton("Close", { open = null }, Modifier.fillMaxWidth(), style = FitakaButtonStyle.Primary)
            }
        }
    }
}

@Composable
private fun Thumbnail(item: ReceiptItem, modifier: Modifier) {
    val c = FitakaTheme.colors
    val small by produceState<ImageBitmap?>(null, item.file) { value = withContext(Pictures.decoding) { Pictures.preview(item.file, 240)?.asImageBitmap() } }
    Box(
        modifier.size(88.dp).sketchBox(RoundedCornerShape(FitakaDimens.cornerSmall), c.card, c.ink, borderWidth = FitakaDimens.borderThin)
            .clip(RoundedCornerShape(FitakaDimens.cornerSmall)).background(c.card),
        contentAlignment = Alignment.Center,
    ) {
        small?.let { Image(it, contentDescription = null, modifier = Modifier.size(88.dp), contentScale = ContentScale.Crop) }
            ?: Text(PICTURE_MISSING, style = MaterialTheme.typography.labelSmall, color = c.inkMuted, textAlign = TextAlign.Center, modifier = Modifier.padding(6.dp))
    }
}

/** What a form shows of its pictures and of reading a screenshot. */
data class FormPicturesUi(
    val items: List<ReceiptItem> = emptyList(),
    val problem: String? = null,
    /** Whether "Fill in from a screenshot" is offered: the assistant is on and its model is on the phone. */
    val canRead: Boolean = false,
    val reading: Boolean = false,
    val note: String? = null,
)

/** What a form does with its pictures. */
class FormPicturesActions(
    val onPicture: suspend (ByteArray) -> Unit,
    val onRemove: (ReceiptItem) -> Unit,
    val onScreenshot: suspend (ByteArray) -> Unit,
) {
    companion object {
        val None = FormPicturesActions({}, {}, {})
    }
}

/** "Fill in from a screenshot", at the top of a form, while the assistant can read pictures. */
fun LazyListScope.screenshotItem(ui: FormPicturesUi, actions: FormPicturesActions) {
    if (ui.canRead) item(key = "screenshot") { ScreenshotFillButton(ui.reading, ui.note, actions.onScreenshot) }
}

/** The pictures of what the form is about, near its end. */
fun LazyListScope.picturesItem(ui: FormPicturesUi, actions: FormPicturesActions) {
    item(key = "pictures") { ReceiptsSection(ui.items, ui.problem, actions.onPicture, actions.onRemove) }
}

/**
 * A form's pictures and its screenshot reading, kept in the form's ViewModel. [reader] is null when no screenshot
 * can be read (the assistant is off or its model is not on the phone).
 */
class FormPictures(private val store: Receipts?, private val reader: (() -> ScreenshotReader)?) {
    val draft = ReceiptsDraft(store)
    var reading by mutableStateOf(false)
        private set
    var note by mutableStateOf<String?>(null)
        private set

    fun ui(canRead: Boolean) = FormPicturesUi(draft.items, draft.problem, canRead && reader != null, reading, note)

    /**
     * Reads the screenshot [bytes]. [use] puts what fits this form into it and says whether anything did; then the
     * screenshot becomes one of the pictures of what the form is about. What does not fit is said, and nothing changes.
     */
    suspend fun readScreenshot(bytes: ByteArray, use: (ScreenshotResult) -> Boolean) {
        val read = reader ?: return
        if (reading) return
        reading = true
        note = null
        try {
            val staged = store?.files?.stage(bytes)
            if (staged == null) {
                note = ReceiptsDraft.NOT_A_PICTURE
                return
            }
            val result = read().read(staged, original = bytes)
            if (use(result)) {
                draft.addStaged(staged.path)
                note = result.notes.joinToString(" ")
            } else {
                staged.delete()
                note = result.words + " " + NOT_THIS_FORM
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: CloudProblem) {
            note = e.message
        } catch (e: BrainMissingException) {
            note = AssistantText.NOT_READY
        } catch (e: Exception) {
            Log.e("FitakaReceipts", "Reading a screenshot failed", e)
            note = AssistantText.FAILED_ANSWER
        } finally {
            reading = false
        }
    }

    companion object {
        const val NOT_THIS_FORM = "It does not fit this form: open it from the assistant instead."
    }
}
