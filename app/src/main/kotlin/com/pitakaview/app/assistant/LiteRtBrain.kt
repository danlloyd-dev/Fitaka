package com.pitakaview.app.assistant

import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingMode
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.ai.edge.litertlm.tool
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The real model, through LiteRT-LM (com.google.ai.edge.litertlm 0.20.0; calls checked against its classes and
 * sources at tag v0.20.0). [ModelKeeper] loads it on the first question and lets it go after [IDLE_MS] without
 * use, because it holds a few GB of the phone's memory.
 *
 * What keeps the phone responsive while it answers:
 * - Its picture part (224 MB in the model file) is loaded only when a screenshot is read.
 * - Multi-token prediction is on (the model file carries its 45 MB drafter): Google measures up to 2.2x faster
 *   answers on phone graphics chips, so the chip is busy for less time.
 * - Every answer has a length limit ([CHAT_TOKENS] and the like), so the chip cannot be kept busy by an answer
 *   that runs on.
 * - Leaving the screen stops an answer in progress ([stoppable]).
 *
 * The phone's graphics chip is tried first and its processor if that fails; what started is remembered, so later
 * loads skip what failed.
 *
 * Tools are not run by LiteRT-LM (automaticToolCalling = false): [AssistantAgent] runs them, so it sees every
 * result and can check the answer against them.
 */
class LiteRtBrain(
    private val files: ModelFiles,
    private val cacheDir: File,
) : Brain {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val keeper = ModelKeeper(load = ::load, idleMs = IDLE_MS, scope = scope)

    /** The set-up that started last time, tried first next time. */
    @Volatile private var firstSetup = 0

    override suspend fun chat(system: String, tools: List<ToolSpec>, history: List<ChatTurn>): BrainChat = LiteRtChat(
        ConversationConfig(
            systemInstruction = Contents.of(system),
            // What was said before in a reopened chat, as the model's own turns and the owner's.
            initialMessages = history.map { if (it.owner) Message.user(it.text) else Message.model(it.text) },
            tools = tools.map { tool(SpecTool(it)) },
            samplerConfig = SAMPLER,
            automaticToolCalling = false,
            maxOutputToken = CHAT_TOKENS,
            thinkingConfig = NO_THINKING,
        ),
    )

    override suspend fun json(system: String, prompt: String, schemaJson: String): String =
        once(pictures = false, system = system, tokens = SORT_TOKENS) { conversation ->
            conversation.sendMessage(prompt, responseFormat = ResponseFormat.json(schemaJson))
        }

    override suspend fun readImage(system: String, images: List<ByteArray>, prompt: String, schemaJson: String): String =
        once(pictures = true, system = system, tokens = PICTURE_TOKENS) { conversation ->
            // Words before the pictures, as LiteRT-LM's Android guide asks; then the screenshot's parts in order.
            val contents = listOf<Content>(Content.Text(prompt)) + images.take(MAX_IMAGES).map { Content.ImageBytes(it) }
            conversation.sendMessage(Contents.of(*contents.toTypedArray()), responseFormat = ResponseFormat.json(schemaJson))
        }

    override suspend fun release() = keeper.release()

    /** One question in a chat of its own, held to a JSON schema. */
    private suspend fun once(pictures: Boolean, system: String, tokens: Int, ask: (Conversation) -> Message): String = onModelSide {
        keeper.use(pictures) {
        val config = ConversationConfig(
            systemInstruction = Contents.of(system),
            samplerConfig = SAMPLER,
            maxOutputToken = tokens,
            thinkingConfig = NO_THINKING,
            enableResponseFormat = true,
        )
        val conversation = keep(engine.createConversation(config))
        try {
            timed("Read a picture".takeIf { pictures } ?: "Sorted", conversation) { stoppable({ conversation.cancelProcess() }) { ask(conversation) } }.words()
        } finally {
            drop(conversation)
        }
        }
    }

    /** The runner's calls (opening and closing conversations too) stay off the screen's thread. */
    private suspend fun <T> onModelSide(block: suspend () -> T): T = withContext(Dispatchers.Default) { block() }

    private fun load(pictures: Boolean): Engine {
        if (!files.ready) throw BrainMissingException()
        var last: Exception? = null
        val start = firstSetup
        for (i in start until SETUPS.size) {
            val setup = SETUPS[i]
            val started = SystemClock.elapsedRealtime()
            val engine = Engine(
                EngineConfig(
                    modelPath = files.file.path,
                    backend = setup.backend(),
                    // The picture part runs on the same kind of chip as the words, as LiteRT-LM's guide does it.
                    visionBackend = if (pictures) setup.backend() else null,
                    maxNumTokens = MAX_TOKENS,
                    maxNumImages = if (pictures) MAX_IMAGES else null,
                    cacheDir = cacheDir.path,
                    speculativeDecodingConfig = if (setup.mtp) MTP else null,
                ),
            )
            try {
                engine.initialize()
                firstSetup = i
                Log.i(TAG, "Model started on ${setup.name} (pictures: $pictures) in ${SystemClock.elapsedRealtime() - started} ms")
                return engine
            } catch (e: Exception) {
                Log.w(TAG, "Model did not start on ${setup.name}", e)
                runCatching { engine.close() }
                last = e
            }
        }
        throw IllegalStateException("The model could not be started on this phone", last)
    }

    /**
     * A chat that remembers its turns. Its conversation lives in the loaded model: when the model is let go (idle,
     * or loaded again for a picture), the chat starts a new conversation on the next question, and so it does when
     * the conversation nears the model's [MAX_TOKENS].
     */
    private inner class LiteRtChat(private val config: ConversationConfig) : BrainChat {
        private var conversation: Conversation? = null
        private var madeIn = -1

        override suspend fun send(text: String): BrainTurn = talk(fresh = true) { it.sendMessage(text) }

        override suspend fun sendToolResults(results: List<ToolResult>): BrainTurn = talk(fresh = false) {
            it.sendMessage(Message.tool(Contents.of(results.map { r -> Content.ToolResponse(r.name, r.response) })))
        }

        /** [fresh]: a new question, which may start a new conversation; tool results must go to the one that asked. */
        private suspend fun talk(fresh: Boolean, say: (Conversation) -> Message): BrainTurn = onModelSide { keeper.use {
            var c = conversation?.takeIf { madeIn == generation }
            if (c != null && fresh && c.getTokenCount() > MAX_TOKENS - ROOM_PER_QUESTION) {
                drop(c)
                c = null
            }
            if (c == null) {
                c = keep(engine.createConversation(config))
                conversation = c
                madeIn = generation
            }
            val open = c
            timed("Answered", open) { stoppable({ open.cancelProcess() }) { say(open) } }.turn()
        } }

        override fun close() {
            val c = conversation ?: return
            conversation = null
            scope.launch { keeper.close(c) }
        }
    }

    private inline fun <T> timed(what: String, conversation: Conversation, work: () -> T): T {
        val started = SystemClock.elapsedRealtime()
        return work().also {
            Log.i(TAG, "$what in ${SystemClock.elapsedRealtime() - started} ms; the conversation holds ${runCatching { conversation.getTokenCount() }.getOrDefault(-1)} tokens")
        }
    }

    /** A tool as LiteRT-LM is told about it. Never run by LiteRT-LM itself (automatic tool calling is off). */
    private class SpecTool(private val spec: ToolSpec) : OpenApiTool {
        override fun getToolDescriptionJsonString(): String = spec.openApiJson()
        override fun execute(paramsJsonString: String): String = """{"error":"run by the app"}"""
    }

    private class Setup(val name: String, val backend: () -> Backend, val mtp: Boolean)

    companion object {
        private const val TAG = "FitakaAssistant"

        /** Three minutes: long enough for a back-and-forth, short enough not to sit on memory all day. */
        const val IDLE_MS = 180_000L

        /**
         * The model's memory for one conversation (the runner's own default, kDefaultMaxNumTokens in v0.20.0,
         * set here so the chat knows it).
         */
        const val MAX_TOKENS = 4096

        /** Room a new question with its tool rounds needs; a chat holding more starts a new conversation. */
        const val ROOM_PER_QUESTION = 1024

        /** One to three short sentences, or one tool call. */
        const val CHAT_TOKENS = 256

        /** A batch of [ImportSorter.CHUNK] picks, as JSON. */
        const val SORT_TOKENS = 512

        /** The parts a screenshot is read in at most (Pictures.MAX_PARTS). */
        const val MAX_IMAGES = 4

        /** A screenshot copied as JSON, a loan schedule's rows included. */
        const val PICTURE_TOKENS = 1024

        /** Graphics chip first, then processor; multi-token prediction first, as Google recommends for Gemma 4 E4B on both. */
        private val SETUPS = listOf(
            Setup("GPU with MTP", { Backend.GPU() }, mtp = true),
            Setup("GPU", { Backend.GPU() }, mtp = false),
            Setup("CPU with MTP", { Backend.CPU() }, mtp = true),
            Setup("CPU", { Backend.CPU() }, mtp = false),
        )
        private val MTP = SpeculativeDecodingConfig(mode = SpeculativeDecodingMode.ON)

        /** Low temperature: answers about money should be plain and repeatable, not creative. */
        private val SAMPLER = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.2)
        private val NO_THINKING = ThinkingConfig(enableThinking = false, thinkingTokenBudget = 0)

        private fun Message.words(): String = contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }

        private fun Message.turn(): BrainTurn = BrainTurn(words(), toolCalls.map { ToolCallRequest(it.name, it.arguments) })
    }
}
