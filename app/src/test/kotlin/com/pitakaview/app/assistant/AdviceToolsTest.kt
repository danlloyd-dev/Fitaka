package com.pitakaview.app.assistant

import androidx.compose.ui.text.font.FontWeight
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.data.db.entity.TransactionEntity
import com.pitakaview.app.data.prefs.AssistantLanguage
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.ui.assistant.AnswerBlock
import com.pitakaview.app.ui.assistant.parseAnswer
import com.pitakaview.app.ui.assistant.plainAnswer
import com.pitakaview.app.ui.assistant.styledLine
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Budget and loan advice (owner, 2026-11-30: "budget advice, and loan advice if I'm gonna get a new loan again"): the
 * model words it, Fitaka works out every amount, to the centavo; the answer's own layout; and its language.
 */
class AdviceToolsTest {
    private val data = AssistantTestData()
    private val tools = data.tools()
    private val now = Instant.parse("2026-11-30T02:00:00Z")

    @After
    fun close() = data.close()

    private fun run(name: String, vararg args: Pair<String, Any?>) = runBlocking { tools.run(ToolCallRequest(name, mapOf(*args))) }

    /**
     * A usual month of ₱20,000.00 in, ₱8,000.00 spent and a ₱1,500.00 monthly loan: September and October (August
     * has nothing, so it is left out). The test data already has ₱500.00 of Food and ₱100.00 of Transport in October.
     */
    private fun usualMonth() = runBlocking {
        // Put straight into the table: the ledger's own door refuses an entry by hand that takes a wallet below zero (2026-12-03).
        suspend fun add(purpose: TxPurpose, centavos: Long, category: Long, on: LocalDate) = data.db.transactionDao().insert(
            TransactionEntity(
                purpose = purpose, amountCentavos = centavos, occurredOn = on, categoryId = category, createdAt = now,
                fromWalletId = if (purpose == TxPurpose.EXPENSE) data.cash else null,
                toWalletId = if (purpose == TxPurpose.INCOME) data.gcash else null,
            ),
        )
        add(TxPurpose.INCOME, 2_000_000, data.salary, LocalDate.of(2026, 9, 15))
        add(TxPurpose.INCOME, 2_000_000, data.salary, LocalDate.of(2026, 10, 15))
        add(TxPurpose.EXPENSE, 795_000, data.food, LocalDate.of(2026, 9, 10))
        add(TxPurpose.EXPENSE, 5_000, data.transport, LocalDate.of(2026, 9, 11))
        add(TxPurpose.EXPENSE, 740_000, data.food, LocalDate.of(2026, 10, 10))
        data.db.loanDao().insert(
            LoanEntity(
                direction = LoanDirection.I_OWE, counterparty = "Kasama Lending", principalCentavos = 1_500_000, totalPayableCentavos = 1_800_000,
                startDate = LocalDate.of(2026, 9, 1), installmentCentavos = 150_000, dueDayOfMonth = 15, createdAt = now,
            ),
        )
    }

    @Test
    fun theBudgetIsTheUsualMonthWithWhereTheMoneyGoesAndSavingTargets() {
        usualMonth()
        val r = run(FinanceTools.BUDGET).response
        assertEquals("September 2026 to October 2026, a month on average", r["based_on"])
        assertEquals("₱20,000.00", r["income_a_month"])
        assertEquals("₱8,000.00", r["spending_a_month"])
        assertEquals("₱1,500.00", r["loan_payments_a_month"])
        assertEquals("₱10,500.00", r["left_a_month"])
        assertEquals("₱2,000.00", r["saving_10_percent_of_income"])
        assertEquals("₱4,000.00", r["saving_20_percent_of_income"])
        @Suppress("UNCHECKED_CAST")
        val biggest = r["biggest_spending_a_month"] as List<Map<String, String>>
        assertEquals(mapOf("category" to "Food", "amount" to "₱7,925.00"), biggest.first())
        @Suppress("UNCHECKED_CAST")
        val grew = r["grew_most_last_month"] as Map<String, String>
        assertEquals("Transport", grew["category"])
        assertEquals("₱50.00", grew["more_than_the_month_before"])
    }

    @Test
    fun withoutANewLoansPaymentItSaysHowMuchMoreAMonthWouldFit() {
        usualMonth()
        val o = run(FinanceTools.LOAN_CHECK)
        // 30% of ₱20,000.00 is ₱6,000.00, less the ₱1,500.00 loans already take: ₱4,500.00.
        assertEquals("₱4,500.00", o.response["room_for_a_new_loan_a_month"])
        assertEquals("8% of income", o.response["loans_now_take"])
        assertEquals("a new loan fits if it takes at most ₱4,500.00 a month", o.response["verdict"])
        assertTrue("the model may say the room", 450_000L in o.amounts)
    }

    @Test
    fun aNewLoanFitsIsTightOrDoesNotFit() {
        usualMonth()
        assertEquals("fits", run(FinanceTools.LOAN_CHECK, "payment" to 2000).response["verdict"])
        assertEquals("18% of income", run(FinanceTools.LOAN_CHECK, "payment" to 2000).response["loans_after_take"])

        val tight = run(FinanceTools.LOAN_CHECK, "payment" to 5000).response
        assertTrue(tight["verdict"].toString(), tight["verdict"].toString().startsWith("tight"))
        assertEquals("₱5,500.00", tight["left_a_month_after"])

        val no = run(FinanceTools.LOAN_CHECK, "payment" to 6000, "payments_per_month" to 2).response
        assertEquals("₱12,000.00", no["new_loan_a_month"])
        assertEquals("₱1,500.00", no["short_a_month_after"])
        assertTrue(no["verdict"].toString().startsWith("does not fit"))

        // A total over months, as a lender's offer reads: ₱12,000.00 over 6 months is ₱2,000.00 a month.
        assertEquals("₱2,000.00", run(FinanceTools.LOAN_CHECK, "total" to 12000, "months" to 6).response["new_loan_a_month"])
    }

    @Test
    fun withNoIncomeRecordedItCannotTell() {
        // The test data has no income in a whole month before November.
        val o = run(FinanceTools.LOAN_CHECK, "payment" to 1000)
        assertEquals("cannot tell: no income is recorded", o.response["verdict"])
    }

    @Test
    fun theModelIsToldItMayAdviseOnBudgetsAndLoansButNotInvestments() {
        val prompt = AssistantAgent.systemPrompt(data.today)
        assertTrue(prompt.contains("budget_check"))
        assertTrue(prompt.contains("loan_check"))
        assertTrue(prompt.contains("Do not recommend investments"))
    }

    // --- The answer laid out (the owner's phone showed the model's Markdown stars, 2026-11-30) ---

    @Test
    fun theModelsMarkdownBecomesAListAndBoldWords() {
        val answer = "Heto ang breakdown:\n\n* **Cash:** ₱1,500.00\n* **GCash:** ₱6.47\n1. Pay the loan first\n## Tip"
        assertEquals(
            listOf(
                AnswerBlock.Paragraph("Heto ang breakdown:"),
                AnswerBlock.Bullet("**Cash:** ₱1,500.00"),
                AnswerBlock.Bullet("**GCash:** ₱6.47"),
                AnswerBlock.Numbered("1", "Pay the loan first"),
                AnswerBlock.Heading("Tip"),
            ),
            parseAnswer(answer),
        )
        assertEquals("Heto ang breakdown:\n• Cash: ₱1,500.00\n• GCash: ₱6.47\n1. Pay the loan first\nTip", plainAnswer(answer))

        val line = styledLine("**Cash:** ₱1,500.00 and 2 * 3")
        assertEquals("Cash: ₱1,500.00 and 2 * 3", line.text)
        val bold = line.spanStyles.filter { it.item.fontWeight == FontWeight.Bold }.map { line.text.substring(it.start, it.end) }
        assertEquals(listOf("Cash:"), bold)
        val amounts = line.spanStyles.filter { it.item.fontWeight == FontWeight.SemiBold }.map { line.text.substring(it.start, it.end) }
        assertEquals(listOf("₱1,500.00"), amounts)
    }

    // --- The language of the answers (owner, 2026-11-30: "Tagalog or English, so the user can change it") ---

    @Test
    fun eachLanguageIsPutPlainlyToTheModel() {
        assertTrue(AssistantAgent.systemPrompt(data.today, AssistantLanguage.AS_I_WRITE).contains("Answer in the owner's language (English, Filipino or Taglish)"))
        assertTrue(AssistantAgent.systemPrompt(data.today, AssistantLanguage.ENGLISH).contains("Always answer in English"))
        assertTrue(AssistantAgent.systemPrompt(data.today, AssistantLanguage.TAGALOG).contains("Always answer in Tagalog"))
    }

    @Test
    fun changingTheLanguageCountsFromTheNextQuestionAndTheChatCarriesOn() = runBlocking {
        var language = AssistantLanguage.ENGLISH
        val brain = ScriptedBrain { _, _ -> BrainTurn("OK.") }
        val agent = AssistantAgent(brain, data.tools(), today = { data.today }, language = { language })
        agent.ask("hello")
        agent.ask("again")
        assertEquals("the same language: one chat", 1, brain.systems.size)

        language = AssistantLanguage.TAGALOG
        agent.ask("kumusta")
        assertEquals(2, brain.systems.size)
        assertTrue(brain.systems.last().contains("Always answer in Tagalog"))
        assertEquals("what was said goes on into the new chat", 4, brain.histories.last().size)
        assertNull(null)
    }
}
