package com.pitakaview.app.assistant

import com.pitakaview.app.ui.assistant.countUp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** What the screen shows while the assistant works (its real steps) and as an answer arrives (amounts counting up). */
class AssistantStepsTest {
    private val data = AssistantTestData()

    @After
    fun close() = data.close()

    @Test
    fun `the steps follow what really happens, thinking, the tool's own words, then writing`() = runBlocking {
        val brain = ScriptedBrain { _, round ->
            if (round == 0) BrainTurn("", listOf(ToolCallRequest(FinanceTools.SPENDING, mapOf("period" to "this_month")), ToolCallRequest(FinanceTools.BALANCES, emptyMap())))
            else BrainTurn("Done.")
        }
        val steps = mutableListOf<String>()
        AssistantAgent(brain, data.tools(), today = { data.today }).ask("How am I doing?") { steps += it }

        assertEquals(
            listOf(AssistantText.STEP_THINKING, "Adding up your Gastos…", "Checking your wallets…", AssistantText.STEP_WRITING),
            steps,
        )
    }

    @Test
    fun `a question the model answers at once shows only the thinking step`() = runBlocking {
        val steps = mutableListOf<String>()
        AssistantAgent(ScriptedBrain { _, _ -> BrainTurn("Hello!") }, data.tools(), today = { data.today }).ask("hi") { steps += it }
        assertEquals(listOf(AssistantText.STEP_THINKING), steps)
    }

    @Test
    fun `every tool has words of its own, so a new tool cannot show the generic step by mistake`() {
        val generic = AssistantText.stepFor("no such tool")
        for (spec in data.tools().specs) {
            assertNotEquals(spec.name, generic, AssistantText.stepFor(spec.name))
        }
    }

    @Test
    fun `amounts count up the way they are written, and land exactly on the answer`() {
        val answer = "You spent ₱1,250.50 on Food and ₱300 on Transport (2 entries)."
        assertEquals("You spent ₱0.00 on Food and ₱0 on Transport (2 entries).", countUp(answer, 0f))
        assertEquals("You spent ₱625.25 on Food and ₱150 on Transport (2 entries).", countUp(answer, 0.5f))
        assertEquals(answer, countUp(answer, 1f))
        // Commas come in as the amount grows past a thousand; words and other numbers never move.
        assertEquals("Saved ₱1,500.00 of ₱3,000.00", countUp("Saved ₱3,000.00 of ₱6,000.00", 0.5f))
        assertEquals("No pesos here: 12 entries", countUp("No pesos here: 12 entries", 0.3f))
        assertEquals("₱ 45", countUp("₱ 90", 0.5f))
    }
}
