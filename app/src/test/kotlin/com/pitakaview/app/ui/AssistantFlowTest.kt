package com.pitakaview.app.ui

import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.pitakaview.app.assistant.AssistantText
import com.pitakaview.app.assistant.BrainTurn
import com.pitakaview.app.assistant.DownloadState
import com.pitakaview.app.assistant.FakeModelDownloads
import com.pitakaview.app.assistant.FinanceTools
import com.pitakaview.app.assistant.ScriptedBrain
import com.pitakaview.app.assistant.ToolCallRequest
import com.pitakaview.app.assistant.ToolResult
import com.pitakaview.app.assistant.modelOnPhone
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.ui.components.ASSISTANT_BUTTON_TAG
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The assistant in the running app, at the size of the owner's phone: off until switched on, its button in
 * the header of every main page, a question answered from the entries, an entry filled in from a sentence
 * that only Save stores, and removing it again. The model and its download are stand-ins.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h850dp-xhdpi")
class AssistantFlowTest : FlowTestBase() {
    private val downloads = FakeModelDownloads()

    /** Answers a "jeep" sentence with a drafted entry, anything else with this month's spending, in Fitaka's amounts. */
    private val brain = ScriptedBrain { sent, round ->
        val words = sent as? String
        when {
            round == 0 && words != null && "jeep" in words -> BrainTurn(
                "",
                listOf(ToolCallRequest(FinanceTools.DRAFT, mapOf("kind" to "spending", "amount" to 150, "category" to "Transport", "wallet" to "Cash", "note" to "jeep"))),
            )
            round == 0 -> BrainTurn("", listOf(ToolCallRequest(FinanceTools.SPENDING, mapOf("period" to "this_month"))))
            else -> {
                @Suppress("UNCHECKED_CAST")
                val result = (sent as List<ToolResult>).single()
                if (result.name == FinanceTools.SPENDING) BrainTurn("You spent ${result.response["total"]} this month.")
                else BrainTurn("I filled in ₱150.00 for the jeep. Check it and tap Save.")
            }
        }
    }

    @Before
    fun standIns() {
        container.modelDownloads = downloads
        container.assistantBrain = brain
    }

    @After
    fun removeModel() {
        container.assistantFiles.delete()
    }

    private fun assistantButtons() = rule.onAllNodesWithTag(ASSISTANT_BUTTON_TAG).fetchSemanticsNodes().size
    private fun on() = runBlocking { container.settings.assistantOn.first() }
    private fun scrollTo(text: String) = rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true))

    @Test
    fun itIsOffUntilTurnedOnThenItsButtonIsInEveryMainPageHeader() {
        start()
        assertEquals("off at first: no button", 0, assistantButtons())

        tapDescribed("Settings")
        waitFor(AssistantText.TURN_ON)
        scrollTo(AssistantText.TURN_ON)
        assertTrue("what it costs is said before it is turned on", shows(AssistantText.COST))
        rule.onNodeWithText(AssistantText.TURN_ON).performClick()
        rule.waitUntil(5_000) { on() }
        // The download is lined up just after the setting is written (Assistant.turnOn).
        rule.waitUntil(5_000) { downloads.starts > 0 }
        assertEquals("turning it on lines up the download once", 1, downloads.starts)
        waitFor(AssistantText.WAITING)

        back()
        rule.waitUntil(5_000) { assistantButtons() == 1 }
        for (tab in listOf("Gastos", "Kita", "Utang", "Ipon", "Baon")) {
            tapTab(tab)
            rule.waitUntil(5_000) { assistantButtons() == 1 }
        }

        // Before its model is on the phone the screen says so, and the tips (worked out by Fitaka) already show.
        rule.onNodeWithTag(ASSISTANT_BUTTON_TAG).performClick()
        waitFor(AssistantText.TIPS_TITLE)
        assertTrue(shows(AssistantText.WAITING))
        assertTrue(shows(AssistantText.NOT_READY))
        assertFalse("nothing to type into yet", shows(AssistantText.PLACEHOLDER))

        downloads.state.value = DownloadState.Running(1_830_000_000, 3_659_530_240)
        waitFor("Downloading… 50% (1.83 GB of 3.66 GB)")
    }

    @Test
    fun aQuestionIsAnsweredFromTheEntriesAndASentenceBecomesAnEntryOnlyOnSave() {
        modelOnPhone(container.assistantFiles)
        runBlocking { container.settings.setAssistantOn(true) }
        addExpense(25_000, "Food")
        start()
        rule.waitUntil(5_000) { assistantButtons() == 1 }
        rule.onNodeWithTag(ASSISTANT_BUTTON_TAG).performClick()
        waitFor(AssistantText.SUGGESTIONS.first())

        field(0).performTextInput("How much did I spend this month?")
        tapButton(AssistantText.SEND)
        waitFor("You spent ₱250.00 this month.")

        field(0).performTextInput("Spent 150 on jeep from Cash")
        tapButton(AssistantText.SEND)
        waitFor(AssistantText.CHECK_AND_SAVE)
        assertTrue(shows("Spending of ₱150.00 on Transport from Cash, today (jeep)"))
        val before = entries().size
        tapButton(AssistantText.CHECK_AND_SAVE)
        waitFor("Save")
        assertEquals("nothing is stored before Save", before, entries().size)
        tapButton("Save")
        rule.waitUntil(5_000) { entries().size == before + 1 }
        val saved = entries().first()
        assertEquals(TxPurpose.EXPENSE, saved.purpose)
        assertEquals(15_000L, saved.amountCentavos)
        assertEquals("Transport", saved.categoryName)
        assertEquals("Cash", saved.fromWalletName)
        assertEquals("jeep", saved.note)
    }

    @Test
    fun removingItAsksFirstThenFreesTheSpaceAndHidesTheButton() {
        val file = modelOnPhone(container.assistantFiles)
        runBlocking { container.settings.setAssistantOn(true) }
        start()
        tapDescribed("Settings")
        waitFor(AssistantText.TURN_ON)
        scrollTo(AssistantText.REMOVE)
        waitFor(AssistantText.READY)
        tapButton(AssistantText.REMOVE)
        waitFor(AssistantText.REMOVE_QUESTION)
        assertTrue("asking changes nothing", file.exists())
        tapButton(AssistantText.YES_REMOVE)
        rule.waitUntil(5_000) { !file.exists() }
        // Switched off after the file is gone (Assistant.turnOff), so the status never shows a model that is not there.
        rule.waitUntil(5_000) { !on() }
        assertEquals(1, downloads.cancels)
        back()
        waitFor("Your whole wallet")
        assertEquals(0, assistantButtons())
    }
}
