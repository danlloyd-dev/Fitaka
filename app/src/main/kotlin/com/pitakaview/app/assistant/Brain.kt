package com.pitakaview.app.assistant

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * The language model, as the assistant sees it. An interface so every rule around it (which tool runs,
 * which amounts may be shown, what the owner is offered) is tested on the JVM with a scripted stand-in;
 * only [LiteRtBrain] talks to the real model, on the phone.
 */
interface Brain {
    /** Opens a chat that remembers its own turns. Slow the first time: the model is read into memory. */
    suspend fun chat(system: String, tools: List<ToolSpec>): BrainChat

    /** One answer held to the JSON schema [schemaJson] (constrained decoding), for picking among fixed choices. */
    suspend fun json(system: String, prompt: String, schemaJson: String): String

    /**
     * Looks at a picture ([image]: JPEG or PNG bytes) and answers held to [schemaJson]: what a screenshot shows.
     * Gemma 4 E4B reads pictures as well as words (its LiteRT-LM file carries a vision part, loaded when needed).
     */
    suspend fun readImage(system: String, image: ByteArray, prompt: String, schemaJson: String): String

    /** Lets go of the model's memory now (the assistant was switched off or removed). */
    suspend fun release() {}
}

interface BrainChat : AutoCloseable {
    suspend fun send(text: String): BrainTurn
    suspend fun sendToolResults(results: List<ToolResult>): BrainTurn
}

/** What the model said back: words, or a request to run tools (or both). */
data class BrainTurn(val text: String, val toolCalls: List<ToolCallRequest> = emptyList())

data class ToolCallRequest(val name: String, val arguments: Map<String, Any?>)

/** A tool's answer, handed back to the model. [response] holds only strings, numbers, lists and maps. */
data class ToolResult(val name: String, val response: Map<String, Any?>)

/** One parameter of a tool, as the model is told about it. */
data class ToolParamSpec(
    val name: String,
    val description: String,
    val type: String = "string",
    val choices: List<String>? = null,
    val required: Boolean = false,
)

/** A tool the model may call, described the OpenAPI way LiteRT-LM reads (developers.google.com/edge/litert-lm/android). */
data class ToolSpec(val name: String, val description: String, val parameters: List<ToolParamSpec> = emptyList()) {
    fun openApiJson(): String {
        val properties = JsonObject()
        for (p in parameters) {
            properties.add(
                p.name,
                JsonObject().apply {
                    addProperty("type", p.type)
                    addProperty("description", p.description)
                    p.choices?.let { choices -> add("enum", JsonArray().apply { choices.forEach(::add) }) }
                },
            )
        }
        val schema = JsonObject().apply {
            addProperty("type", "object")
            add("properties", properties)
            add("required", JsonArray().apply { parameters.filter { it.required }.forEach { add(it.name) } })
        }
        return JsonObject().apply {
            addProperty("name", name)
            addProperty("description", description)
            add("parameters", schema)
        }.toString()
    }
}

/** The model file is not on the phone (not downloaded yet, or removed). */
class BrainMissingException : IllegalStateException("The assistant's model is not downloaded")
