package com.pitakaview.app.assistant

import com.pitakaview.app.APP_NAME
import com.pitakaview.app.data.prefs.AssistantEngine
import com.pitakaview.app.data.prefs.AssistantLanguage
import com.pitakaview.app.data.prefs.SettingsRepository
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Whether the assistant can answer, as Settings and the chat show it. */
sealed interface ModelState {
    /** On the phone: the model is not there, and no download lined up. */
    data object Missing : ModelState
    data object Waiting : ModelState
    data class Downloading(val bytes: Long, val total: Long) : ModelState
    data class Failed(val message: String) : ModelState

    /** Online: no Cloudflare key saved yet. */
    data object NeedsKey : ModelState
    data object Ready : ModelState
}

/**
 * The assistant, app-wide: whether the owner switched it on, where it thinks ([AssistantEngine]: online with
 * Cloudflare, or on this phone), whether it can answer, and a fresh chat.
 *
 * Optional from the start: it is off until the owner turns it on (in the welcome or in Settings). Online it needs
 * the owner's own free Cloudflare key ([cloudKeys]); on the phone it needs a 3.66 GB model, which turning it off can
 * remove again. [downloads], [phoneBrain] and [cloudBrain] are read each time, so a test can put in stand-ins.
 */
class Assistant(
    private val settings: SettingsRepository,
    private val files: ModelFiles,
    private val downloads: () -> ModelDownloads,
    private val phoneBrain: () -> Brain,
    private val cloudBrain: () -> Brain,
    private val cloudKeys: CloudKeyStore,
    /** Asks Cloudflare whether a key works; throws [CloudProblem] when it does not. */
    private val checkKey: suspend (CloudKey) -> Unit,
    private val tools: FinanceTools,
    private val today: () -> LocalDate,
    /** Reads screenshots; made by the container so it shares the database. */
    private val screenshots: () -> ScreenshotReader = { error("No screenshot reader") },
) {
    val on: Flow<Boolean> get() = settings.assistantOn

    val engine: Flow<AssistantEngine> get() = settings.assistantEngine

    /** The brain the owner chose, looked up for each question, so a switch in Settings counts at once. */
    val brain: Brain = object : Brain {
        private suspend fun chosen(): Brain = if (settings.assistantEngine.first() == AssistantEngine.PHONE) phoneBrain() else cloudBrain()
        override suspend fun chat(system: String, tools: List<ToolSpec>, history: List<ChatTurn>) = chosen().chat(system, tools, history)
        override suspend fun json(system: String, prompt: String, schemaJson: String) = chosen().json(system, prompt, schemaJson)
        override suspend fun readImage(system: String, images: List<ByteArray>, prompt: String, schemaJson: String) =
            chosen().readImage(system, images, prompt, schemaJson)
    }

    /** Whether it can read screenshots now: switched on, and ready where it thinks. */
    val ready: Flow<Boolean> get() = combine(settings.assistantOn, model) { on, model -> on && model == ModelState.Ready }.distinctUntilChanged()

    fun screenshotReader(): ScreenshotReader = screenshots()

    /** Where the assistant stands for the engine the owner chose. */
    val model: Flow<ModelState>
        get() = combine(settings.assistantEngine, phoneModel, cloudKeys.isSaved) { engine, phone, saved ->
            when (engine) {
                AssistantEngine.ONLINE -> if (saved) ModelState.Ready else ModelState.NeedsKey
                AssistantEngine.PHONE -> phone
            }
        }.distinctUntilChanged()

    /** Counts removals of the phone model: deleting a file changes no download state, so this tells the screens. */
    private val filesChanged = MutableStateFlow(0)

    /** Where the model on the phone stands, whichever engine is chosen (Settings offers to remove it). */
    val phoneModel: Flow<ModelState>
        get() = combine(downloads().state, settings.assistantOn, filesChanged) { download, _, _ ->
            // Read at each change: a finished download is the file being there, not a state to remember.
            if (files.ready) return@combine ModelState.Ready
            when (download) {
                DownloadState.None -> ModelState.Missing
                DownloadState.Waiting -> ModelState.Waiting
                is DownloadState.Running -> ModelState.Downloading(download.bytes, download.total)
                is DownloadState.Failed -> ModelState.Failed(download.message)
            }
        }.distinctUntilChanged()

    /** Whether a Cloudflare key is saved. */
    val keySaved: Flow<Boolean> get() = cloudKeys.isSaved

    /** Switches it on, and on the phone starts the download if the model is not there yet. */
    suspend fun turnOn() {
        settings.setAssistantOn(true)
        if (settings.assistantEngine.first() == AssistantEngine.PHONE && !files.ready) downloads().start()
    }

    /** Switches it off; [removeModel] also stops the phone model's download and frees the space it takes. */
    suspend fun turnOff(removeModel: Boolean) {
        if (removeModel) removePhoneModel()
        // Last: [model] is worked out again on this change, so it already sees the file gone.
        settings.setAssistantOn(false)
    }

    /** Stops the phone model's download, lets it out of memory and deletes it (3.66 GB); the assistant stays as it is. */
    suspend fun removePhoneModel() {
        downloads().cancel()
        phoneBrain().release()
        files.delete()
        filesChanged.update { it + 1 }
    }

    /**
     * Chooses where it thinks. Moving online lets the phone model out of memory at once; moving to the phone
     * starts its download (on Wi-Fi) if the assistant is on and the model is not there yet.
     */
    suspend fun setEngine(engine: AssistantEngine) {
        settings.setAssistantEngine(engine)
        when (engine) {
            AssistantEngine.ONLINE -> phoneBrain().release()
            AssistantEngine.PHONE -> if (settings.assistantOn.first() && !files.ready) downloads().start()
        }
    }

    /**
     * Checks [key] with Cloudflare and keeps it. Returns null when it works; otherwise what to tell the owner. A key
     * Cloudflare turned down is not kept; one that could not be checked (no internet, Cloudflare busy) is kept, and
     * so is one that hit today's free amount (Cloudflare knew it).
     */
    suspend fun saveKey(key: CloudKey): String? {
        val problem = try {
            checkKey(key)
            null
        } catch (e: CloudProblem) {
            e
        }
        return when (problem) {
            null -> null.also { cloudKeys.save(key) }
            is CloudProblem.Offline, is CloudProblem.Busy -> AssistantText.CLOUD_SAVED_UNCHECKED.also { cloudKeys.save(key) }
            is CloudProblem.DailyLimit -> problem.message.also { cloudKeys.save(key) }
            else -> problem.message
        }
    }

    suspend fun removeKey() = cloudKeys.clear()

    /** The last four characters of the saved account, to show which key is saved; null without one. */
    suspend fun savedAccountEnd(): String? = cloudKeys.load()?.accountId?.trim()?.takeLast(4)

    /** Tries the phone model's download again after it failed or was stopped. */
    fun download() {
        if (!files.ready) downloads().start()
    }

    /** Whether there is room for what is left of the phone model's download. */
    fun hasRoom(): Boolean = files.roomFor()

    fun newAgent(): AssistantAgent = AssistantAgent(
        brain, tools, today, language = { settings.assistantLanguage.first() }, owner = { settings.ownerGender.first() },
    )

    /** How the owner is called (Bossing, Madam), or null until they set their gender in Settings. */
    val ownerTitle: Flow<String?> get() = settings.ownerGender.map { it.title }

    val language: Flow<AssistantLanguage> get() = settings.assistantLanguage

    suspend fun setLanguage(language: AssistantLanguage) = settings.setAssistantLanguage(language)

    fun importSorter(): ImportSorter = ImportSorter(brain)

    /** What is worth pointing out now. Needs no model. */
    suspend fun tips(): List<Tip> = TipFinder.find(tools.snapshot())
}

/** Every word the assistant's screens use, in one place. */
object AssistantText {
    /** The assistant's name (owner, 2026-11-30). */
    const val NAME = "Pennington"
    const val TITLE = NAME
    const val SUBTITLE_ONLINE = "Online with Cloudflare"
    const val SUBTITLE_PHONE = "On this phone only"
    const val NEW_CHAT = "New chat"
    const val PAST_CHATS = "Past chats"
    const val NO_PAST_CHATS = "No past chats yet. Your chats are kept here, on this phone only, until you delete them."
    const val KEPT_HERE = "Kept on this phone only, in no backup."
    const val DELETE_CHAT = "Delete this chat"
    const val DELETE_CHAT_QUESTION = "Delete this chat?"
    const val DELETE_ALL = "Delete all chats"
    const val DELETE_ALL_QUESTION = "Delete all your past chats?"
    const val DELETE_DETAIL = "Its words and the screenshots kept with it are removed. Your entries stay as they are."
    const val DELETE_ALL_DETAIL = "Every chat and the screenshots kept with them are removed. Your entries stay as they are."
    const val YES_DELETE = "Yes, delete"
    const val OPEN = "Ask $NAME"
    const val OFFER = "Ask about your money in your own words, add entries by typing a sentence, read screenshots, get tips, " +
        "and let it sort imported lines. $APP_NAME still works out every amount itself."
    val COST = "It needs a one-time ${AssistantModel.gigabytes(AssistantModel.SIZE_BYTES)} download on Wi-Fi, and that much free space."
    const val OPTIONAL = "You can turn it on now or later in Settings."
    const val HOW = "It thinks online with Cloudflare's free AI, on a free account of your own (you add its key in Settings), " +
        "or, if you choose, on this phone."
    const val TURN_ON = "Use $NAME, your assistant"
    const val YES = "Yes, use it"
    const val NOT_NOW = "Not now"

    const val ENGINE_TITLE = "Where it thinks"
    const val LANGUAGE_TITLE = "Language of its answers"
    const val LANG_AS_I_WRITE = "As I write"
    const val LANG_ENGLISH = "English"
    const val LANG_TAGALOG = "Tagalog"
    const val ONLINE = "Online (free)"
    const val PHONE = "On this phone"
    const val ONLINE_PRIVACY = "Online, your questions, the totals $APP_NAME works out for them, and the screenshots you send go to " +
        "Cloudflare. Cloudflare says it neither keeps nor trains on them. It needs internet, and is free up to a daily amount " +
        "(about a hundred questions)."
    val PHONE_PRIVACY = "On this phone, nothing you ask is sent anywhere. It needs a one-time " +
        "${AssistantModel.gigabytes(AssistantModel.SIZE_BYTES)} download on Wi-Fi, and while it answers it takes much of the " +
        "phone's memory, so the phone can slow down."
    const val KEY_STEPS = "To get your free key: 1. Make a free account at dash.cloudflare.com. 2. Open AI, then Workers AI, " +
        "and tap \"Use REST API\". 3. Tap \"Create a Workers AI API Token\". 4. Put the Account ID in the box below, then copy the token and tap Paste."
    const val ACCOUNT_LABEL = "Account ID"
    const val TOKEN_LABEL = "API token"
    const val ACCOUNT_WRONG = "An Account ID is 32 letters and digits."
    const val TOKEN_WRONG = "What you copied does not look like a whole API token. Copy it again in Cloudflare, then tap Paste."
    const val TOKEN_NONE = "Copy the token in Cloudflare, then tap Paste. It is never shown here."
    fun tokenPasted(end: String) = "Token pasted (ending $end). $APP_NAME cleared it from the clipboard."
    const val PASTE_TOKEN = "Paste the token"
    const val SAVE_KEY = "Save and check"
    const val CHECKING = "Checking with Cloudflare…"
    fun keySaved(accountEnd: String) = "Your key is saved (account ending $accountEnd). It stays on this phone only."
    const val KEY_WORKS = "It works."
    const val REMOVE_KEY = "Remove the key"
    const val REMOVE_PHONE_MODEL = "Remove the phone model"
    const val READY_ONLINE = "Ready. It answers online with Cloudflare."

    const val CLOUD_NO_KEY = "Add your free Cloudflare key in Settings, under Assistant, to start."
    const val CLOUD_BAD_KEY = "Cloudflare did not accept the key. Check the Account ID and the API token in Settings."
    fun cloudDailyLimit(resetsAt: String) = "Today's free Cloudflare amount is used up. It starts again at $resetsAt."
    const val CLOUD_BUSY = "Cloudflare is busy right now. Try again in a minute."
    const val CLOUD_OFFLINE = "No internet connection. The online assistant needs it."
    fun cloudOther(detail: String) = "Cloudflare could not answer ($detail)."
    const val CLOUD_SAVED_UNCHECKED = "Saved. Cloudflare could not be reached to check it now; your first question will."

    const val DOWNLOAD_NOTICE = "Downloading the assistant"
    const val DOWNLOAD_FAILED = "The download stopped. Try again."
    const val WAITING = "Waiting for Wi-Fi to download."
    const val MISSING = "Not downloaded yet."
    const val NO_ROOM = "There is not enough free space on the phone for it."
    const val READY = "Ready. It runs on this phone only."
    const val TRY_AGAIN = "Try again"
    const val DOWNLOAD = "Download"
    const val REMOVE = "Turn off and remove it"
    const val REMOVE_QUESTION = "Remove the assistant?"
    val REMOVE_DETAIL = "This frees ${AssistantModel.gigabytes(AssistantModel.SIZE_BYTES)}. Your entries stay as they are. You can download it again later."
    const val REMOVE_MODEL_QUESTION = "Remove the phone model?"
    const val YES_REMOVE = "Yes, remove"
    const val KEEP = "Keep"
    const val PLACEHOLDER = "Ask about your money, or say what you spent"
    const val SEND = "Send"
    const val THINKING = "Thinking…"
    const val STEP_THINKING = "Thinking about your question…"
    const val STEP_WRITING = "Writing the answer…"
    const val STEP_SCREENSHOT = "Reading your screenshot…"
    const val CLINK = "clink!"
    const val GREETING = "Ask me anything about your money."
    fun greeting(title: String?) = "Hi, I'm $NAME. " + if (title == null) GREETING else "Ask me anything about your money, $title."

    /** What the owner sees while a tool runs: the real step, in their words. */
    fun stepFor(tool: String): String = when (tool) {
        FinanceTools.SPENDING -> "Adding up your Gastos…"
        FinanceTools.INCOME -> "Counting your Kita…"
        FinanceTools.BALANCES -> "Checking your wallets…"
        FinanceTools.LOANS -> "Looking at your Utang…"
        FinanceTools.SAVINGS -> "Checking your Ipon…"
        FinanceTools.BAON -> "Checking your Baon…"
        FinanceTools.PAYDAYS -> "Looking at your paydays…"
        FinanceTools.FIND -> "Looking through your entries…"
        FinanceTools.DRAFT -> "Filling in the entry…"
        FinanceTools.TIPS -> "Looking for tips…"
        FinanceTools.BUDGET -> "Checking your budget…"
        FinanceTools.LOAN_CHECK -> "Checking if a new loan fits…"
        else -> "Checking your entries…"
    }
    const val FIRST_ANSWER = "The first answer takes a little longer while the assistant wakes up."
    const val TIPS_TITLE = "Worth a look"
    const val NO_TIPS = "Nothing needs your attention right now."
    const val OWN_WORDS = "Worked out by $APP_NAME"
    const val CHECK_AND_SAVE = "Check and save"
    const val SAVED = "Saved"
    const val NOT_READY = "The assistant can answer once its download is done. Until then, the tips above are worked out by $APP_NAME."
    const val FAILED_ANSWER = "Something went wrong while answering. Try again."
    const val SORT = "Sort with the assistant"
    const val READ_SCREENSHOT = "Read a screenshot"
    const val ATTACH = "Attach a screenshot"
    const val SCREENSHOT = "Screenshot"
    const val PICTURE_GONE = "The picture is no longer on this phone"
    const val OPEN_PICTURE = "Open the whole picture"
    const val CLOSE = "Close"
    const val SORTING = "Sorting…"
    fun sorted(count: Int) = if (count == 0) "The assistant could not place any more lines." else "The assistant sorted $count ${if (count == 1) "line" else "lines"}. Check them before importing."
    fun downloading(bytes: Long, total: Long): String {
        val percent = if (total > 0) bytes * 100 / total else 0
        return "Downloading… $percent% (${AssistantModel.gigabytes(bytes)} of ${AssistantModel.gigabytes(total)})"
    }
    val SUGGESTIONS = listOf(
        "How much did I spend this month?",
        "Magkano laman ng wallets ko?",
        "What is due this week?",
        "Spent 150 on jeep from GCash",
    )
}
