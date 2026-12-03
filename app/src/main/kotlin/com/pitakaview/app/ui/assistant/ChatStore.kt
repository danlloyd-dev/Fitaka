package com.pitakaview.app.ui.assistant

import com.pitakaview.app.assistant.ChatTurn
import com.pitakaview.app.assistant.Offer
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One past chat, as saved: its lines as they were shown, filled-in offers and screenshots included. */
@Serializable
data class SavedChat(
    val id: Long,
    val title: String,
    val startedAt: Long,
    val updatedAt: Long,
    val lines: List<ChatLine>,
)

/** A past chat in the list: what it was about, when it last moved, and its last words. */
data class ChatSummary(val id: Long, val title: String, val updatedAt: Instant, val last: String)

/**
 * The owner's past chats with the assistant, kept on this phone only (owner's pick, 2026-11-30): one JSON file
 * each in [dir], which lives in the app's no-backup storage, so neither the Google backup nor a backup file carries
 * them. They stay until the owner deletes them. A screenshot sent in a chat is kept as the chat's own copy in
 * [dir]/pictures, so the chat still shows it after the form's waiting copy is gone, and goes with the chat.
 */
class ChatStore(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val lock = Mutex()
    private val list = MutableStateFlow<List<ChatSummary>?>(null)
    private val pictures get() = File(dir, "pictures")

    /** The past chats, newest first; null until first read ([refresh]). */
    val chats: StateFlow<List<ChatSummary>?> get() = list

    /**
     * One change to the chats' files, under [lock], all of it off the caller's thread: the lock is taken and given
     * back there too. Until 2026-12-03 the lock was taken on the caller's thread and given back on it once the file
     * was written. A save started by the screen so held it until the main thread ran again, and anything that kept
     * the main thread waiting for the lock meanwhile (the tests' clean-up, deleting every chat) stood still with it
     * for good: a full test run stopped that way, seen in a thread dump. [refresh] also read every chat's file on
     * the caller's thread.
     */
    private suspend fun <T> locked(change: () -> T): T = withContext(Dispatchers.IO) { lock.withLock { change() } }

    suspend fun refresh() = locked { list.value = readAll().map { it.summary() } }

    suspend fun load(id: Long): SavedChat? = withContext(Dispatchers.IO) { read(file(id)) }

    /** The chat last talked in: the file written last (each answer rewrites its chat), so only one is read. */
    suspend fun mostRecentId(): Long? = withContext(Dispatchers.IO) {
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
            .sortedByDescending { it.lastModified() }
            .firstNotNullOfOrNull { f -> read(f)?.id }
    }

    suspend fun save(chat: SavedChat) = locked {
        dir.mkdirs()
        val temp = File(dir, "${chat.id}.json.new")
        temp.writeText(json.encodeToString(SavedChat.serializer(), chat))
        if (!temp.renameTo(file(chat.id))) {
            temp.delete()
            error("The chat could not be saved")
        }
        list.value = (list.value.orEmpty().filter { it.id != chat.id } + chat.summary()).sortedByDescending { it.updatedAt }
    }

    /** Deletes a chat and the screenshots kept with it. */
    suspend fun delete(id: Long) = locked {
        read(file(id))?.let(::deletePictures)
        file(id).delete()
        list.value = list.value.orEmpty().filter { it.id != id }
    }

    suspend fun deleteAll() = locked {
        dir.deleteRecursively()
        list.value = emptyList()
    }

    /** Keeps a copy of a screenshot with the chats; null when it cannot be copied (the chat then shows the original). */
    suspend fun keepPicture(picture: File): File? = withContext(Dispatchers.IO) {
        runCatching {
            pictures.mkdirs()
            File(pictures, UUID.randomUUID().toString() + ".jpg").also { picture.copyTo(it) }
        }.getOrNull()
    }

    private fun file(id: Long) = File(dir, "$id.json")

    private fun readAll(): List<SavedChat> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty().mapNotNull(::read).sortedByDescending { it.updatedAt }

    /** A file that cannot be read (cut short, from a newer version) is left out, not shown broken. */
    private fun read(f: File): SavedChat? = if (!f.isFile) null else runCatching { json.decodeFromString(SavedChat.serializer(), f.readText()) }.getOrNull()

    private fun deletePictures(chat: SavedChat) {
        chat.lines.filterIsInstance<ChatLine.Owner>().mapNotNull { it.picture }.map(::File)
            .filter { it.parentFile?.canonicalPath == pictures.canonicalPath }
            .forEach { it.delete() }
    }

    private fun SavedChat.summary() = ChatSummary(
        id, title, Instant.ofEpochMilli(updatedAt),
        lines.lastOrNull()?.let { if (it is ChatLine.Helper) it.text else (it as ChatLine.Owner).text }.orEmpty(),
    )

    companion object {
        /** A chat's title: its first question, short. */
        fun titleOf(lines: List<ChatLine>): String =
            lines.filterIsInstance<ChatLine.Owner>().firstOrNull()?.text?.trim()?.let { if (it.length > 60) it.take(57).trimEnd() + "…" else it }.orEmpty()

        /** What the model is given of a reopened chat: the words said, not the screenshots' picture lines. */
        fun turnsOf(lines: List<ChatLine>): List<ChatTurn> = lines.mapNotNull { line ->
            when (line) {
                is ChatLine.Owner -> line.takeIf { it.picture == null }?.let { ChatTurn(owner = true, text = it.text) }
                is ChatLine.Helper -> ChatTurn(owner = false, text = line.text)
            }
        }

        /** A reopened chat's offers lose a screenshot whose waiting copy is gone (the chat keeps its own). */
        fun withoutMissingPictures(lines: List<ChatLine>): List<ChatLine> = lines.map { line ->
            if (line !is ChatLine.Helper) return@map line
            line.copy(
                offers = line.offers.map { offer ->
                    fun gone(path: String?) = path != null && !File(path).exists()
                    when (offer) {
                        is Offer.Entry -> if (gone(offer.draft.receiptFile)) offer.copy(draft = offer.draft.copy(receiptFile = null)) else offer
                        is Offer.Payment -> if (gone(offer.draft.receiptFile)) offer.copy(draft = offer.draft.copy(receiptFile = null)) else offer
                        is Offer.Loan -> if (gone(offer.draft.receiptFile)) offer.copy(draft = offer.draft.copy(receiptFile = null)) else offer
                    }
                },
            )
        }
    }
}
