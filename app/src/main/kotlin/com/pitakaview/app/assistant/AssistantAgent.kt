package com.pitakaview.app.assistant

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One answer in the chat. [text] is what the owner reads; [drafts] are entries offered to check and save;
 * [ownWords] is true when the model's answer was replaced with Fitaka's own (see [AmountGuard]).
 */
data class AgentAnswer(
    val text: String,
    val drafts: List<DraftOffer> = emptyList(),
    val ownWords: Boolean = false,
    val tools: List<String> = emptyList(),
)

/**
 * The conversation: hands the owner's words to the model, runs the tools it asks for, gives it their
 * results, and checks its answer before anyone sees it. Holds one chat open until [reset] (or the day
 * changes, since the model is told today's date when the chat opens).
 */
class AssistantAgent(
    private val brain: Brain,
    private val tools: FinanceTools,
    private val today: () -> LocalDate,
) {
    private val lock = Mutex()
    private var chat: BrainChat? = null
    private var chatDay: LocalDate? = null

    suspend fun ask(question: String): AgentAnswer = lock.withLock {
        val day = today()
        val open = chat?.takeIf { chatDay == day } ?: run {
            chat?.close()
            brain.chat(systemPrompt(day), tools.specs).also { chat = it; chatDay = day }
        }
        val used = mutableListOf<ToolOutcome>()
        var turn = open.send(question)
        var rounds = 0
        while (turn.toolCalls.isNotEmpty() && rounds < MAX_ROUNDS) {
            val outcomes = turn.toolCalls.map { tools.run(it) }
            used += outcomes
            turn = open.sendToolResults(outcomes.map { ToolResult(it.name, it.response) })
            rounds++
        }
        val drafts = used.mapNotNull { it.offer }
        val names = used.map { it.name }
        val words = turn.text.trim()
        val allowed = AmountGuard.allowed(used.flatMap { it.amounts } + AmountGuard.find(question))
        val trusted = words.isNotEmpty() && turn.toolCalls.isEmpty() && AmountGuard.unknown(words, allowed).isEmpty()
        if (trusted) return@withLock AgentAnswer(words, drafts, ownWords = false, tools = names)
        AgentAnswer(ownWords(used), drafts, ownWords = true, tools = names)
    }

    /** Forgets the conversation: the next question starts a fresh chat. */
    suspend fun reset() = lock.withLock {
        chat?.close()
        chat = null
        chatDay = null
    }

    /** Fitaka's own words for what the tools found, used when the model's answer cannot be shown. */
    private fun ownWords(used: List<ToolOutcome>): String {
        val plain = used.map { it.plain }.filter { it.isNotBlank() }.distinct()
        return if (plain.isEmpty()) CANNOT_CHECK else plain.joinToString(" ")
    }

    companion object {
        /** Tool rounds per question: enough for "compare food and transport", short enough to stay quick. */
        const val MAX_ROUNDS = 4

        const val CANNOT_CHECK =
            "I could not check that against your entries, so I will not guess. Try asking about a period, a category, a wallet, your loans or your savings."

        private val DATE = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH)

        fun systemPrompt(day: LocalDate): String = """
            You are the helper inside Fitaka, a money tracker on the owner's phone in the Philippines. Money is in pesos (₱).
            Today is ${day.format(DATE)}.
            Rules:
            - For any question about the owner's money, call a tool first. Never guess or work out amounts yourself; copy amounts exactly as the tools give them.
            - When the owner says they spent, received or moved money, call draft_entry, then say it is filled in and waits for them to check and save it.
            - Answer in the owner's language (English, Filipino or Taglish) in one to three short sentences.
            - If the tools do not have the answer, say so plainly. Do not give investment advice.
            Fitaka's sections: Gastos = spending, Kita = income, Ipon = savings, Baon = allowance, Utang = loans.
        """.trimIndent()
    }
}
