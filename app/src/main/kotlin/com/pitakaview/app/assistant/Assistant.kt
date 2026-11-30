package com.pitakaview.app.assistant

import com.pitakaview.app.APP_NAME
import com.pitakaview.app.data.prefs.SettingsRepository
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** Whether the assistant can answer, as Settings and the chat show it. */
sealed interface ModelState {
    /** Not on the phone, and no download lined up. */
    data object Missing : ModelState
    data object Waiting : ModelState
    data class Downloading(val bytes: Long, val total: Long) : ModelState
    data class Failed(val message: String) : ModelState
    data object Ready : ModelState
}

/**
 * The assistant, app-wide: whether the owner switched it on, where its model stands, and a fresh chat.
 * Optional from the start: it is off until the owner turns it on (in the welcome or in Settings), and
 * turning it off can remove the 3.66 GB model again. [downloads] and [brain] are read each time, so a
 * test can put in stand-ins.
 */
class Assistant(
    private val settings: SettingsRepository,
    private val files: ModelFiles,
    private val downloads: () -> ModelDownloads,
    private val brain: () -> Brain,
    private val tools: FinanceTools,
    private val today: () -> LocalDate,
    /** Reads screenshots; made by the container so it shares the database. */
    private val screenshots: () -> ScreenshotReader = { error("No screenshot reader") },
) {
    val on: Flow<Boolean> get() = settings.assistantOn

    /** Whether it can read screenshots now: switched on, and its model on the phone. */
    val ready: Flow<Boolean> get() = combine(settings.assistantOn, model) { on, model -> on && model == ModelState.Ready }.distinctUntilChanged()

    fun screenshotReader(): ScreenshotReader = screenshots()

    val model: Flow<ModelState>
        get() = combine(downloads().state, settings.assistantOn) { download, _ ->
            // Read at each change: a finished download is the file being there, not a state to remember.
            if (files.ready) return@combine ModelState.Ready
            when (download) {
                DownloadState.None -> ModelState.Missing
                DownloadState.Waiting -> ModelState.Waiting
                is DownloadState.Running -> ModelState.Downloading(download.bytes, download.total)
                is DownloadState.Failed -> ModelState.Failed(download.message)
            }
        }.distinctUntilChanged()

    /** Switches it on and starts the download if the model is not on the phone yet. */
    suspend fun turnOn() {
        settings.setAssistantOn(true)
        if (!files.ready) downloads().start()
    }

    /** Switches it off; [removeModel] also stops the download and frees the space the model takes. */
    suspend fun turnOff(removeModel: Boolean) {
        if (removeModel) {
            downloads().cancel()
            brain().release()
            files.delete()
        }
        // Last: [model] is worked out again on this change, so it already sees the file gone.
        settings.setAssistantOn(false)
    }

    /** Tries the download again after it failed or was stopped. */
    fun download() {
        if (!files.ready) downloads().start()
    }

    /** Whether there is room for what is left to download. */
    fun hasRoom(): Boolean = files.roomFor()

    fun newAgent(): AssistantAgent = AssistantAgent(brain(), tools, today)

    fun importSorter(): ImportSorter = ImportSorter(brain())

    /** What is worth pointing out now. Needs no model. */
    suspend fun tips(): List<Tip> = TipFinder.find(tools.snapshot())
}

/** Every word the assistant's screens use, in one place. */
object AssistantText {
    const val TITLE = "Assistant"
    const val OPEN = "Ask the assistant"
    val OFFER = "Ask about your money in your own words, add entries by typing a sentence, get tips, and let it sort imported lines. " +
        "It runs on this phone only: nothing you ask it is sent anywhere."
    val COST = "It needs a one-time ${AssistantModel.gigabytes(AssistantModel.SIZE_BYTES)} download on Wi-Fi, and that much free space."
    const val OPTIONAL = "You can turn it on now or later in Settings."
    const val TURN_ON = "Use the assistant"
    const val YES = "Yes, download it"
    const val NOT_NOW = "Not now"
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
    const val YES_REMOVE = "Yes, remove"
    const val KEEP = "Keep"
    const val PLACEHOLDER = "Ask about your money, or say what you spent"
    const val SEND = "Send"
    const val THINKING = "Thinking…"
    const val FIRST_ANSWER = "The first answer takes a little longer while the assistant wakes up."
    const val TIPS_TITLE = "Worth a look"
    const val NO_TIPS = "Nothing needs your attention right now."
    const val OWN_WORDS = "Worked out by $APP_NAME"
    const val CHECK_AND_SAVE = "Check and save"
    const val NOT_READY = "The assistant can answer once its download is done. Until then, the tips above are worked out by $APP_NAME."
    const val FAILED_ANSWER = "Something went wrong while answering. Try again."
    const val SORT = "Sort with the assistant"
    const val READ_SCREENSHOT = "Read a screenshot"
    const val SCREENSHOT = "A screenshot"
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
