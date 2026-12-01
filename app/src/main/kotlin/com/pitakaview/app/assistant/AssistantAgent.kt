package com.pitakaview.app.assistant

import com.pitakaview.app.data.prefs.AssistantLanguage
import com.pitakaview.app.data.prefs.OwnerGender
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
    /** The language of the answers, read at each question: a change in Settings counts from the next one. */
    private val language: suspend () -> AssistantLanguage = { AssistantLanguage.AS_I_WRITE },
    /** The owner's gender, for calling them Bossing or Madam; read at each question, like the language. */
    private val owner: suspend () -> OwnerGender = { OwnerGender.UNSET },
) {
    private val lock = Mutex()
    private var chat: BrainChat? = null
    private var chatDay: LocalDate? = null
    private var chatLanguage: AssistantLanguage? = null
    private var chatOwner: OwnerGender? = null

    /** What has been said in this chat so far; given to the model whenever its chat is opened again. */
    private val turns = mutableListOf<ChatTurn>()

    /** Carries on a chat from before: the model is given [earlier] with the next question. */
    suspend fun resume(earlier: List<ChatTurn>) = lock.withLock {
        chat?.close()
        chat = null
        chatDay = null
        chatLanguage = null
        chatOwner = null
        turns.clear()
        turns += earlier
    }

    /**
     * [onStep] is told, in the owner's words, what is happening now (the model thinking, a tool adding up their
     * entries, the answer being written), so the screen can show the real step while they wait.
     */
    suspend fun ask(question: String, onStep: (String) -> Unit = {}): AgentAnswer = lock.withLock {
        onStep(AssistantText.STEP_THINKING)
        val day = today()
        val lang = language()
        val who = owner()
        // A new day, another language or another title: the model is told afresh, and given what was said so far.
        val open = chat?.takeIf { chatDay == day && chatLanguage == lang && chatOwner == who } ?: run {
            chat?.close()
            brain.chat(systemPrompt(day, lang, who), tools.specs, turns.toList()).also { chat = it; chatDay = day; chatLanguage = lang; chatOwner = who }
        }
        val used = mutableListOf<ToolOutcome>()
        var turn = open.send(question)
        var rounds = 0
        while (turn.toolCalls.isNotEmpty() && rounds < MAX_ROUNDS) {
            val outcomes = turn.toolCalls.map { call ->
                onStep(AssistantText.stepFor(call.name))
                tools.run(call)
            }
            onStep(AssistantText.STEP_WRITING)
            used += outcomes
            turn = open.sendToolResults(outcomes.map { ToolResult(it.name, it.response) })
            rounds++
        }
        val drafts = used.mapNotNull { it.offer }
        val names = used.map { it.name }
        val words = turn.text.trim()
        // Amounts said earlier in this chat were checked when they were shown, so the model may repeat them.
        val earlier = turns.flatMap { AmountGuard.find(it.text) }
        val allowed = AmountGuard.allowed(used.flatMap { it.amounts } + AmountGuard.find(question) + earlier)
        val trusted = words.isNotEmpty() && turn.toolCalls.isEmpty() && AmountGuard.unknown(words, allowed).isEmpty()
        val answer = if (trusted) AgentAnswer(words, drafts, ownWords = false, tools = names) else AgentAnswer(ownWords(used), drafts, ownWords = true, tools = names)
        turns += ChatTurn(owner = true, text = question)
        turns += ChatTurn(owner = false, text = answer.text)
        answer
    }

    /** Forgets the conversation: the next question starts a fresh chat. */
    suspend fun reset() = lock.withLock {
        chat?.close()
        chat = null
        chatDay = null
        chatLanguage = null
        chatOwner = null
        turns.clear()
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

        /** How the answers' language is put to the model. */
        fun languageRule(language: AssistantLanguage): String = when (language) {
            AssistantLanguage.AS_I_WRITE -> "Answer in the owner's language (English, Filipino or Taglish)"
            AssistantLanguage.ENGLISH -> "Always answer in English, even when the owner writes in Filipino or Taglish"
            AssistantLanguage.TAGALOG -> "Always answer in Tagalog (Filipino), even when the owner writes in English; keep names, categories and peso amounts exactly as the tools give them"
        }

        /** How to call the owner, when their gender is set. */
        fun titleRule(owner: OwnerGender): String = owner.title?.let {
            "\n            - Call the owner \"$it\" now and then, warmly, as Filipinos do; not in every sentence."
        }.orEmpty()

        fun systemPrompt(day: LocalDate, language: AssistantLanguage = AssistantLanguage.AS_I_WRITE, owner: OwnerGender = OwnerGender.UNSET): String = """
            You are ${AssistantText.NAME}, the helper inside Fitaka, a money tracker on the owner's phone in the Philippines; when asked your name, you are ${AssistantText.NAME}. Money is in pesos (₱).
            Today is ${day.format(DATE)}.
            Rules:
            - For any question about the owner's money, call a tool first. Never guess or work out amounts yourself; copy amounts exactly as the tools give them.
            - When the owner says they spent, received or moved money, call draft_entry, then say it is filled in and waits for them to check and save it.
            - ${languageRule(language)}, in one to three short sentences or a short list.${titleRule(owner)}
            - You may give budgeting and loan advice built on the tools' numbers: for where the money goes and what could be saved, call budget_check; when the owner asks whether they can borrow or afford a new loan, call loan_check (with the new loan's payment if they said it). Be honest and kind, and say plainly when a loan would not fit.
            - Do not recommend investments, banks, funds, stocks, insurance or crypto.
            - If the tools do not have the answer, say so plainly.
            - Write short paragraphs; a list may use lines starting with "- ", and **bold** for a word or two.
            Fitaka's sections: Gastos = spending, Kita = income, Ipon = savings, Baon = allowance, Utang = loans.
        """.trimIndent()
    }
}
