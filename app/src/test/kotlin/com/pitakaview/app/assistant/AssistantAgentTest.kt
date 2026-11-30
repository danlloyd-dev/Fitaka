package com.pitakaview.app.assistant

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * The conversation around the model, with the model scripted: which tools run, what the model is told, and
 * which answers reach the owner. The real model is only on the phone; these rules hold whatever it says.
 */
class AssistantAgentTest {
    private val data = AssistantTestData()
    private var today = data.today

    @After
    fun close() = data.close()

    private fun agent(brain: Brain) = AssistantAgent(brain, FinanceTools(data.db, today = { today }), today = { today })

    private fun spendingThenSay(words: String) = ScriptedBrain { _, round ->
        if (round == 0) BrainTurn("", listOf(ToolCallRequest(FinanceTools.SPENDING, mapOf("period" to "this_month")))) else BrainTurn(words)
    }

    @Test
    fun anAnswerWithFitakasOwnAmountsIsShownAsTheModelWroteIt() = runBlocking {
        val brain = spendingThenSay("You spent ₱1,400.50 this month, ₱900.50 more than October so far.")
        val answer = agent(brain).ask("How much did I spend this month?")
        assertEquals("You spent ₱1,400.50 this month, ₱900.50 more than October so far.", answer.text)
        assertFalse(answer.ownWords)
        assertEquals(listOf(FinanceTools.SPENDING), answer.tools)
        // The model was told Fitaka's sum, as text it can copy.
        assertEquals("₱1,400.50", brain.toolResults.single().single().response["total"])
        assertTrue(brain.systems.single(), brain.systems.single().contains("Today is Monday, 30 November 2026."))
    }

    @Test
    fun anAmountTheModelMadeUpIsNeverShown() = runBlocking {
        val answer = agent(spendingThenSay("You spent about ₱2,000.00 this month.")).ask("How much did I spend?")
        assertTrue(answer.ownWords)
        assertFalse(answer.text, answer.text.contains("2,000"))
        assertTrue(answer.text, answer.text.startsWith("You spent ₱1,400.50 this month (November 2026), against ₱500.00"))
    }

    @Test
    fun amountsWithoutAnyToolAreNotTrustedButPlainWordsAre() = runBlocking {
        val guess = agent(ScriptedBrain { _, _ -> BrainTurn("You have ₱50,000.00 saved.") }).ask("How much have I saved?")
        assertEquals(AssistantAgent.CANNOT_CHECK, guess.text)
        assertTrue(guess.ownWords)
        val hello = agent(ScriptedBrain { _, _ -> BrainTurn("Hello! Ask me about your money.") }).ask("hi")
        assertEquals("Hello! Ask me about your money.", hello.text)
        assertFalse(hello.ownWords)
    }

    @Test
    fun anAmountTheOwnerTypedMayBeSaidBack() = runBlocking {
        val brain = ScriptedBrain { _, round ->
            if (round == 0) {
                BrainTurn("", listOf(ToolCallRequest(FinanceTools.DRAFT, mapOf("kind" to "spending", "amount" to 150, "category" to "Transport", "wallet" to "GCash", "note" to "jeep"))))
            } else {
                BrainTurn("I filled in ₱150.00 for the jeep from GCash. Check it and tap Save.")
            }
        }
        val answer = agent(brain).ask("Spent 150 on jeep from GCash")
        assertFalse(answer.ownWords)
        val offer = answer.drafts.single()
        assertEquals(15_000L, offer.draft.amountCentavos)
        assertEquals(data.gcash, offer.draft.fromWalletId)
        assertEquals(data.transport, offer.draft.categoryId)
        assertEquals("nothing was saved: the six entries the test began with", 6, data.db.transactionDao().count())
    }

    @Test
    fun aModelThatKeepsAskingForToolsIsStoppedAndFitakaAnswers() = runBlocking {
        val brain = ScriptedBrain { _, _ -> BrainTurn("", listOf(ToolCallRequest(FinanceTools.BALANCES, emptyMap()))) }
        val answer = agent(brain).ask("Where is my money?")
        assertEquals(AssistantAgent.MAX_ROUNDS, brain.toolResults.size)
        assertTrue(answer.ownWords)
        assertTrue(answer.text, answer.text.startsWith("You have ₱17,999.50 in all: Cash ₱3,249.50, GCash ₱14,750.00."))
    }

    @Test
    fun oneChatPerDayAndResetStartsAgain() = runBlocking {
        val brain = ScriptedBrain { _, _ -> BrainTurn("Okay.") }
        val agent = agent(brain)
        agent.ask("one")
        agent.ask("two")
        assertEquals(1, brain.chatsOpened)
        today = LocalDate.of(2026, 12, 1)
        agent.ask("three")
        assertEquals("a new day is a new chat, told the new date", 2, brain.chatsOpened)
        assertTrue(brain.systems.last().contains("Tuesday, 1 December 2026"))
        assertEquals(1, brain.chatsClosed)
        agent.reset()
        assertEquals(2, brain.chatsClosed)
    }
}
