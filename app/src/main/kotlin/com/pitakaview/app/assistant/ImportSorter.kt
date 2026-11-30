package com.pitakaview.app.assistant

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.pitakaview.app.data.db.entity.CategoryEntity

/** One imported line to sort: its place in the file's list, its words, and which way the money went. */
data class LineToSort(val index: Int, val description: String, val moneyIn: Boolean)

/**
 * Picks a category for imported lines the word list could not place. The model's answer is held to a JSON
 * schema whose category must be one of the owner's own names (constrained decoding), and anything it
 * returns that is not one of the lines asked about is dropped. The owner still sees, and can change, every
 * pick on the review screen before anything is imported.
 */
class ImportSorter(private val brain: Brain) {

    /** Category id per line index. Lines it could not place are left out. */
    suspend fun sort(
        lines: List<LineToSort>,
        expenseCategories: List<CategoryEntity>,
        incomeCategories: List<CategoryEntity>,
    ): Map<Int, Long> = buildMap {
        for ((moneyIn, group) in lines.groupBy { it.moneyIn }) {
            val categories = if (moneyIn) incomeCategories else expenseCategories
            if (categories.isEmpty()) continue
            for (chunk in group.chunked(CHUNK)) putAll(sortChunk(chunk, categories, moneyIn))
        }
    }

    private suspend fun sortChunk(chunk: List<LineToSort>, categories: List<CategoryEntity>, moneyIn: Boolean): Map<Int, Long> {
        val names = categories.map { it.name }
        val prompt = buildString {
            append(if (moneyIn) "Money that came in" else "Money that was spent")
            append(" in the Philippines, one line each. Pick the best category for each line from: ")
            append(names.joinToString())
            append(".\n")
            chunk.forEach { append("${it.index}: ${it.description.take(DESCRIPTION_MAX)}\n") }
        }
        val answer = brain.json(SYSTEM, prompt, schema(names))
        val byName = categories.associateBy { it.name }
        val asked = chunk.map { it.index }.toSet()
        return runCatching {
            JsonParser.parseString(answer).asJsonObject.getAsJsonArray("picks").mapNotNull { element ->
                val pick = element.asJsonObject
                val line = pick.get("line")?.asInt ?: return@mapNotNull null
                val id = byName[pick.get("category")?.asString]?.id ?: return@mapNotNull null
                if (line in asked) line to id else null
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    companion object {
        /** Lines per question: short enough for a quick answer and a small prompt. */
        const val CHUNK = 20
        private const val DESCRIPTION_MAX = 80
        private const val SYSTEM = "You sort bank and e-wallet statement lines into the owner's categories. Answer only with the JSON asked for."

        /** {"picks":[{"line":3,"category":"Food"}]}, with the category held to the owner's names. */
        fun schema(names: List<String>): String {
            val pick = JsonObject().apply {
                addProperty("type", "object")
                add(
                    "properties",
                    JsonObject().apply {
                        add("line", JsonObject().apply { addProperty("type", "integer") })
                        add("category", JsonObject().apply { addProperty("type", "string"); add("enum", JsonArray().apply { names.forEach(::add) }) })
                    },
                )
                add("required", JsonArray().apply { add("line"); add("category") })
            }
            return JsonObject().apply {
                addProperty("type", "object")
                add("properties", JsonObject().apply { add("picks", JsonObject().apply { addProperty("type", "array"); add("items", pick) }) })
                add("required", JsonArray().apply { add("picks") })
            }.toString()
        }
    }
}
