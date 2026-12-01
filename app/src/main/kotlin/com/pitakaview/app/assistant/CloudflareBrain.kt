package com.pitakaview.app.assistant

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The owner's Cloudflare key: the account the AI runs in, and an API token made from Cloudflare's "Workers AI"
 * template (it can use Workers AI and nothing else).
 */
data class CloudKey(val accountId: String, val token: String) {
    override fun toString() = "CloudKey(account …${accountId.takeLast(4)})" // never the token, even in a log

    companion object {
        /** Account IDs are 32 letters and digits; a token is a long run of letters, digits, '-' and '_'. */
        fun accountLooksRight(id: String) = Regex("[A-Za-z0-9]{32}").matches(id.trim())
        fun tokenLooksRight(token: String) = Regex("[A-Za-z0-9_-]{30,}").matches(token.trim())
    }
}

/** Why the online assistant could not answer, in words for the owner. */
sealed class CloudProblem(message: String) : Exception(message) {
    class NoKey : CloudProblem(AssistantText.CLOUD_NO_KEY)
    class BadKey : CloudProblem(AssistantText.CLOUD_BAD_KEY)
    class DailyLimit(resetsAt: String) : CloudProblem(AssistantText.cloudDailyLimit(resetsAt))
    class Busy : CloudProblem(AssistantText.CLOUD_BUSY)
    class Offline : CloudProblem(AssistantText.CLOUD_OFFLINE)
    class Other(detail: String) : CloudProblem(AssistantText.cloudOther(detail))
}

/** One HTTPS POST of JSON with the owner's token. An interface so the brain is tested without the internet. */
fun interface CloudPost {
    /** The answer's status and body (an error's body too). Throws IOException when there is no answer at all. */
    fun post(url: String, token: String, body: String): CloudReply
}

data class CloudReply(val status: Int, val body: String)

/** The real thing: HttpURLConnection, which Android has built in. */
class HttpsCloudPost(private val connectMs: Int = 15_000, private val readMs: Int = 90_000) : CloudPost {
    override fun post(url: String, token: String, body: String): CloudReply {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = connectMs
            c.readTimeout = readMs
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("User-Agent", "Fitaka")
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = c.responseCode
            val stream = if (status >= 400) c.errorStream else c.inputStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            return CloudReply(status, text)
        } finally {
            c.disconnect()
        }
    }
}

/**
 * The assistant's thinking done online, by Cloudflare Workers AI (developers.cloudflare.com/workers-ai), on the
 * owner's own free account. Fitaka still does every sum: the model only picks tools and words the answer, and
 * [AssistantAgent] checks its amounts against the tools' as before.
 *
 * The model is Google's Gemma 4 26B ([MODEL]): Cloudflare lists it with function calling, vision, JSON output and
 * zero data retention, and documents its chat-style request (messages, tools, image_url parts, response_format).
 * Cloudflare says it does not keep what Workers AI processes, nor train on it (workers-ai/platform/data-usage).
 *
 * Answers come in the chat-completions shape (choices[0].message), wrapped in Cloudflare's {"result": …} envelope;
 * Workers AI's older shape ({"response": …, "tool_calls": […]}) is read too, as the docs show both.
 */
class CloudflareBrain(
    private val key: suspend () -> CloudKey?,
    private val http: CloudPost = HttpsCloudPost(),
    private val base: String = BASE,
    private val model: String = MODEL,
    /** For the "starts again at" time of the daily free amount. */
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val now: () -> Instant = { Instant.now() },
) : Brain {
    private val gson = Gson()

    override suspend fun chat(system: String, tools: List<ToolSpec>, history: List<ChatTurn>): BrainChat = CloudChat(system, tools, history)

    override suspend fun json(system: String, prompt: String, schemaJson: String): String =
        ask(start(system).apply { add(message("user", prompt)) }, tokens = SORT_TOKENS, schemaJson = schemaJson).text

    override suspend fun readImage(system: String, images: List<ByteArray>, prompt: String, schemaJson: String): String {
        val parts = JsonArray().apply {
            add(JsonObject().apply { addProperty("type", "text"); addProperty("text", prompt) })
            // Each part of the screenshot in order, read at full detail: the small print is what matters.
            images.forEach { image ->
                add(
                    JsonObject().apply {
                        addProperty("type", "image_url")
                        add(
                            "image_url",
                            JsonObject().apply {
                                addProperty("url", "data:${mimeOf(image)};base64," + Base64.getEncoder().encodeToString(image))
                                addProperty("detail", "high")
                            },
                        )
                    },
                )
            }
        }
        val user = JsonObject().apply { addProperty("role", "user"); add("content", parts) }
        return ask(start(system).apply { add(user) }, tokens = PICTURE_TOKENS, schemaJson = schemaJson).text
    }

    /** A tiny question that proves the key works: an answer of one token. */
    suspend fun check() {
        ask(start("Answer with one word.").apply { add(message("user", "Say OK.")) }, tokens = 1)
    }

    /** A chat that remembers its turns: Workers AI keeps nothing, so the whole chat is sent each time. */
    private inner class CloudChat(system: String, tools: List<ToolSpec>, private val history: List<ChatTurn>) : BrainChat {
        private val system = system
        private val tools = JsonArray().apply {
            tools.forEach { spec -> add(JsonObject().apply { addProperty("type", "function"); add("function", JsonParser.parseString(spec.openApiJson())) }) }
        }
        private var messages = earlier()
        private var asked: List<Call> = emptyList()

        /** The system words, then what was said before in this chat (a reopened one). */
        private fun earlier() = start(system).apply { history.forEach { add(message(if (it.owner) "user" else "assistant", it.text)) } }

        override suspend fun send(text: String): BrainTurn {
            // A long visit starts over rather than sending an ever longer chat (each turn is paid for in neurons).
            if (messages.size() > MAX_MESSAGES) messages = start(system)
            messages.add(message("user", text))
            return turn()
        }

        override suspend fun sendToolResults(results: List<ToolResult>): BrainTurn {
            results.forEachIndexed { i, result ->
                messages.add(
                    JsonObject().apply {
                        addProperty("role", "tool")
                        addProperty("tool_call_id", asked.getOrNull(i)?.id ?: "call_$i")
                        addProperty("name", result.name)
                        addProperty("content", gson.toJson(result.response))
                    },
                )
            }
            return turn()
        }

        private suspend fun turn(): BrainTurn {
            val answer = ask(messages, tokens = CHAT_TOKENS, tools = tools)
            messages.add(
                JsonObject().apply {
                    addProperty("role", "assistant")
                    addProperty("content", answer.text)
                    if (answer.calls.isNotEmpty()) {
                        add(
                            "tool_calls",
                            JsonArray().apply {
                                answer.calls.forEach { call ->
                                    add(
                                        JsonObject().apply {
                                            addProperty("id", call.id)
                                            addProperty("type", "function")
                                            add("function", JsonObject().apply { addProperty("name", call.name); addProperty("arguments", gson.toJson(call.arguments)) })
                                        },
                                    )
                                }
                            },
                        )
                    }
                },
            )
            asked = answer.calls
            return BrainTurn(answer.text, answer.calls.map { ToolCallRequest(it.name, it.arguments) })
        }

        override fun close() {}
    }

    private class Call(val id: String, val name: String, val arguments: Map<String, Any?>)

    private class Answer(val text: String, val calls: List<Call>)

    private suspend fun ask(messages: JsonArray, tokens: Int, tools: JsonArray? = null, schemaJson: String? = null): Answer {
        val key = key() ?: throw CloudProblem.NoKey()
        val body = JsonObject().apply {
            add("messages", messages)
            if (tools != null && tools.size() > 0) add("tools", tools)
            schemaJson?.let { schema ->
                add(
                    "response_format",
                    JsonObject().apply {
                        addProperty("type", "json_schema")
                        add("json_schema", JsonObject().apply { addProperty("name", "answer"); add("schema", JsonParser.parseString(schema)) })
                    },
                )
            }
            addProperty("max_completion_tokens", tokens)
            addProperty("temperature", TEMPERATURE)
            // Thinking out loud costs neurons and time; the tools do the reasoning that matters.
            add("chat_template_kwargs", JsonObject().apply { addProperty("enable_thinking", false) })
        }
        val url = "$base/accounts/${key.accountId.trim()}/ai/run/$model"
        val reply = withContext(Dispatchers.IO) {
            try {
                http.post(url, key.token.trim(), body.toString())
            } catch (e: IOException) {
                throw CloudProblem.Offline()
            }
        }
        return read(reply)
    }

    private fun read(reply: CloudReply): Answer {
        val root = runCatching { JsonParser.parseString(reply.body).asJsonObject }.getOrNull()
        val errors = root?.getAsJsonArray("errors")?.mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject }.orEmpty()
        val codes = errors.mapNotNull { it.get("code")?.takeIf { c -> c.isJsonPrimitive }?.asString?.toIntOrNull() }
        val failed = reply.status >= 400 || root?.get("success")?.takeIf { it.isJsonPrimitive }?.asBoolean == false
        if (failed || root == null) {
            throw when {
                DAILY_LIMIT in codes -> CloudProblem.DailyLimit(resetTime())
                OUT_OF_CAPACITY in codes || reply.status == 429 || reply.status >= 500 -> CloudProblem.Busy()
                reply.status == 401 || (reply.status == 403 && codes.none { it in MODEL_REFUSALS }) -> CloudProblem.BadKey()
                else -> CloudProblem.Other(errors.firstOrNull()?.get("message")?.asString ?: "HTTP ${reply.status}")
            }
        }
        val result = root.get("result")?.takeIf { it.isJsonObject }?.asJsonObject ?: root
        val message = result.getAsJsonArray("choices")?.firstOrNull()?.asJsonObject?.getAsJsonObject("message")
        return if (message != null) {
            Answer(words(message.get("content")), calls(message.getAsJsonArray("tool_calls")))
        } else {
            Answer(words(result.get("response")), calls(result.getAsJsonArray("tool_calls")))
        }
    }

    /** Text, or a JSON answer that came back as an object rather than a string. */
    private fun words(e: JsonElement?): String = when {
        e == null || e.isJsonNull -> ""
        e.isJsonPrimitive -> e.asString
        else -> e.toString()
    }

    @Suppress("UNCHECKED_CAST")
    private fun calls(array: JsonArray?): List<Call> = array?.mapIndexedNotNull { i, element ->
        val call = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapIndexedNotNull null
        // Chat-completions shape {id, function: {name, arguments: "<json>"}}, or Workers AI's {name, arguments: {…}}.
        val function = call.getAsJsonObject("function") ?: call
        val name = function.get("name")?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapIndexedNotNull null
        val raw = function.get("arguments")
        val arguments = when {
            raw == null || raw.isJsonNull -> emptyMap()
            raw.isJsonObject -> gson.fromJson(raw, Map::class.java) as Map<String, Any?>
            raw.isJsonPrimitive -> runCatching { gson.fromJson(raw.asString, Map::class.java) as Map<String, Any?>? }.getOrNull().orEmpty()
            else -> emptyMap()
        }
        Call(call.get("id")?.takeIf { it.isJsonPrimitive }?.asString ?: "call_$i", name, arguments)
    }.orEmpty()

    /** The free amount starts again at midnight UTC: 8:00 AM in the Philippines. */
    private fun resetTime(): String {
        val utcMidnight = now().atZone(ZoneOffset.UTC).toLocalDate().plusDays(1).atStartOfDay(ZoneOffset.UTC)
        return utcMidnight.withZoneSameInstant(zone()).format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH))
    }

    private fun start(system: String) = JsonArray().apply { add(message("system", system)) }

    private fun message(role: String, text: String) = JsonObject().apply {
        addProperty("role", role)
        addProperty("content", text)
    }

    private fun mimeOf(image: ByteArray): String =
        if (image.size >= 4 && image[0] == 0x89.toByte() && image[1] == 'P'.code.toByte()) "image/png" else "image/jpeg"

    companion object {
        const val BASE = "https://api.cloudflare.com/client/v4"
        const val MODEL = "@cf/google/gemma-4-26b-a4b-it"

        /** Cloudflare's error codes (workers-ai/platform/errors): the daily free 10,000 neurons used up; out of capacity. */
        const val DAILY_LIMIT = 3036
        const val OUT_OF_CAPACITY = 3040

        /** Refusals that are about the model, not the key: terms not agreed (5016), paid plan needed (5035). */
        private val MODEL_REFUSALS = setOf(5016, 5035, 5018, 3041)

        const val CHAT_TOKENS = 512
        const val SORT_TOKENS = 1024
        const val PICTURE_TOKENS = 1536
        private const val TEMPERATURE = 0.2
        private const val MAX_MESSAGES = 60
    }
}
