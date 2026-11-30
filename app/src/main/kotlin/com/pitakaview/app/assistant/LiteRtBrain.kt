package com.pitakaview.app.assistant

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
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.ai.edge.litertlm.tool
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The real model, through LiteRT-LM (com.google.ai.edge.litertlm 0.20.0; calls checked against its classes and
 * its Kotlin guide, developers.google.com/edge/litert-lm/android). The engine is read into memory on the first
 * question (several seconds) and let go after [IDLE_MS] without use, because it holds a few GB of the phone's
 * memory. The phone's GPU is tried first and its CPU if that fails.
 *
 * Tools are not run by LiteRT-LM (automaticToolCalling = false): [AssistantAgent] runs them, so it sees every
 * result and can check the answer against them.
 */
class LiteRtBrain(
    private val files: ModelFiles,
    private val cacheDir: File,
) : Brain {
    private val lock = Mutex()
    private var engine: Engine? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var idle: Job? = null

    override suspend fun chat(system: String, tools: List<ToolSpec>): BrainChat = withContext(Dispatchers.Default) {
        val conversation = use { engine ->
            engine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(system),
                    tools = tools.map { tool(SpecTool(it)) },
                    samplerConfig = SAMPLER,
                    automaticToolCalling = false,
                    thinkingConfig = NO_THINKING,
                ),
            )
        }
        LiteRtChat(conversation)
    }

    override suspend fun json(system: String, prompt: String, schemaJson: String): String = withContext(Dispatchers.Default) {
        use { engine ->
            engine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(system),
                    samplerConfig = SAMPLER,
                    thinkingConfig = NO_THINKING,
                    enableResponseFormat = true,
                ),
            ).use { conversation ->
                conversation.sendMessage(prompt, responseFormat = ResponseFormat.json(schemaJson)).words()
            }
        }
    }

    override suspend fun readImage(system: String, image: ByteArray, prompt: String, schemaJson: String): String = withContext(Dispatchers.Default) {
        use { engine ->
            engine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(system),
                    samplerConfig = SAMPLER,
                    thinkingConfig = NO_THINKING,
                    enableResponseFormat = true,
                ),
            ).use { conversation ->
                conversation.sendMessage(Contents.of(Content.ImageBytes(image), Content.Text(prompt)), responseFormat = ResponseFormat.json(schemaJson)).words()
            }
        }
    }

    /** Lets the model go now (the assistant was switched off, or its file removed), unless a question is being answered. */
    override suspend fun release() = lock.withLock {
        idle?.cancel()
        if (active == 0) {
            engine?.close()
            engine = null
        }
    }

    /** Questions being answered right now; the engine is let go only when there are none. */
    private var active = 0

    private suspend fun <T> use(block: (Engine) -> T): T {
        val e = lock.withLock {
            idle?.cancel()
            (engine ?: load().also { engine = it }).also { active++ }
        }
        try {
            return block(e)
        } finally {
            lock.withLock {
                active--
                if (active == 0) {
                    idle = scope.launch {
                        delay(IDLE_MS)
                        release()
                    }
                }
            }
        }
    }

    private fun load(): Engine {
        if (!files.ready) throw BrainMissingException()
        var last: Exception? = null
        for (backend in listOf<() -> Backend>({ Backend.GPU() }, { Backend.CPU() })) {
            // The picture part runs on the same kind of chip as the words (screenshots are read with it).
            val engine = Engine(EngineConfig(modelPath = files.file.path, backend = backend(), visionBackend = backend(), cacheDir = cacheDir.path))
            try {
                engine.initialize()
                return engine
            } catch (e: Exception) {
                Log.w(TAG, "Model did not start on ${backend().name}", e)
                engine.close()
                last = e
            }
        }
        throw IllegalStateException("The model could not be started on this phone", last)
    }

    private class LiteRtChat(private val conversation: Conversation) : BrainChat {
        override suspend fun send(text: String): BrainTurn = withContext(Dispatchers.Default) { conversation.sendMessage(text).turn() }

        override suspend fun sendToolResults(results: List<ToolResult>): BrainTurn = withContext(Dispatchers.Default) {
            val answer = Message.tool(Contents.of(results.map { Content.ToolResponse(it.name, it.response) }))
            conversation.sendMessage(answer).turn()
        }

        override fun close() = conversation.close()
    }

    /** A tool as LiteRT-LM is told about it. Never run by LiteRT-LM itself (automatic tool calling is off). */
    private class SpecTool(private val spec: ToolSpec) : OpenApiTool {
        override fun getToolDescriptionJsonString(): String = spec.openApiJson()
        override fun execute(paramsJsonString: String): String = """{"error":"run by the app"}"""
    }

    companion object {
        private const val TAG = "FitakaAssistant"

        /** Three minutes: long enough for a back-and-forth, short enough not to sit on memory all day. */
        const val IDLE_MS = 180_000L

        /** Low temperature: answers about money should be plain and repeatable, not creative. */
        private val SAMPLER = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.2)
        private val NO_THINKING = ThinkingConfig(enableThinking = false, thinkingTokenBudget = 0)

        private fun Message.words(): String = contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }

        private fun Message.turn(): BrainTurn = BrainTurn(words(), toolCalls.map { ToolCallRequest(it.name, it.arguments) })
    }
}
