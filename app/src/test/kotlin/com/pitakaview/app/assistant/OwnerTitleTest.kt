package com.pitakaview.app.assistant

import com.pitakaview.app.data.prefs.AssistantLanguage
import com.pitakaview.app.data.prefs.OwnerGender
import com.pitakaview.app.ui.home.greetingFor
import java.time.LocalTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How Fitaka and its assistant call the owner (owner, 2026-11-30: "Bossing" for a man, "Madam" for a woman, the gender
 * set in Settings), and the assistant's name, Pennington.
 */
class OwnerTitleTest {
    private val data = AssistantTestData()

    @After
    fun close() = data.close()

    @Test
    fun homeGreetsByTitleOnlyOnceTheGenderIsSet() {
        assertEquals("Magandang gabi!", greetingFor(LocalTime.of(21, 0)))
        assertEquals("Magandang umaga, Bossing!", greetingFor(LocalTime.of(8, 0), OwnerGender.MALE.title))
        assertEquals("Magandang hapon, Madam!", greetingFor(LocalTime.of(15, 0), OwnerGender.FEMALE.title))
        assertEquals("Magandang gabi!", greetingFor(LocalTime.of(21, 0), OwnerGender.UNSET.title))
    }

    @Test
    fun theChatGreetsAsPennington() {
        assertEquals("Hi, I'm Pennington. Ask me anything about your money.", AssistantText.greeting(null))
        assertEquals("Hi, I'm Pennington. Ask me anything about your money, Madam.", AssistantText.greeting("Madam"))
        assertEquals("Ask Pennington", AssistantText.OPEN)
    }

    @Test
    fun theModelKnowsItsNameAndHowToCallTheOwner() {
        val plain = AssistantAgent.systemPrompt(data.today)
        assertTrue(plain.contains("You are Pennington"))
        assertFalse("no title until the gender is set", plain.contains("Bossing") || plain.contains("Madam"))
        assertTrue(AssistantAgent.systemPrompt(data.today, AssistantLanguage.AS_I_WRITE, OwnerGender.MALE).contains("Call the owner \"Bossing\""))
        assertTrue(AssistantAgent.systemPrompt(data.today, AssistantLanguage.AS_I_WRITE, OwnerGender.FEMALE).contains("Call the owner \"Madam\""))
    }

    @Test
    fun changingTheGenderCountsFromTheNextQuestionAndTheChatCarriesOn() = runBlocking {
        var owner = OwnerGender.UNSET
        val brain = ScriptedBrain { _, _ -> BrainTurn("OK.") }
        val agent = AssistantAgent(brain, data.tools(), today = { data.today }, owner = { owner })
        agent.ask("hello")
        owner = OwnerGender.FEMALE
        agent.ask("again")
        assertEquals(2, brain.systems.size)
        assertTrue(brain.systems.last().contains("Madam"))
        assertEquals("what was said goes on", 2, brain.histories.last().size)
    }
}
