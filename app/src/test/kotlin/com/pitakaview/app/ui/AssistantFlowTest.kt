package com.pitakaview.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.pitakaview.app.assistant.AssistantText
import com.pitakaview.app.assistant.Brain
import com.pitakaview.app.assistant.BrainChat
import com.pitakaview.app.assistant.BrainTurn
import com.pitakaview.app.assistant.ChatTurn
import com.pitakaview.app.assistant.ToolSpec
import com.pitakaview.app.assistant.CloudKey
import com.pitakaview.app.assistant.TEST_CLOUD_KEY
import com.pitakaview.app.assistant.onlineAssistantReady
import com.pitakaview.app.assistant.DownloadState
import com.pitakaview.app.assistant.FakeModelDownloads
import com.pitakaview.app.assistant.FinanceTools
import com.pitakaview.app.assistant.ScriptedBrain
import com.pitakaview.app.assistant.ToolCallRequest
import com.pitakaview.app.assistant.ToolResult
import com.pitakaview.app.assistant.modelOnPhone
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.ui.assistant.PIGGY_TAG
import com.pitakaview.app.ui.components.ASSISTANT_BUTTON_TAG
import kotlinx.coroutines.channels.Channel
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
        runBlocking {
            container.cloudKeys.clear()
            container.chatStore.deleteAll()
        }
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
        assertTrue("how it thinks is said before it is turned on", shows(AssistantText.HOW))
        rule.onNodeWithText(AssistantText.TURN_ON).performClick()
        rule.waitUntil(5_000) { on() }
        // Online by default (the owner's pick, 2026-11-30): what goes to Cloudflare is said, and how to get a key.
        waitFor(AssistantText.KEY_STEPS)
        assertTrue(shows(AssistantText.ONLINE_PRIVACY))
        assertEquals("online, nothing is downloaded", 0, downloads.starts)

        back()
        rule.waitUntil(5_000) { assistantButtons() == 1 }
        for (tab in listOf("Gastos", "Kita", "Utang", "Ipon", "Baon")) {
            tapTab(tab)
            rule.waitUntil(5_000) { assistantButtons() == 1 }
        }

        // Without a key the screen says where to add it, and the tips (worked out by Fitaka) already show.
        rule.onNodeWithTag(ASSISTANT_BUTTON_TAG).performClick()
        waitFor(AssistantText.TIPS_TITLE)
        assertTrue(shows(AssistantText.CLOUD_NO_KEY))
        assertFalse("the download note is for the phone model only", shows(AssistantText.NOT_READY))
        assertFalse("nothing to type into yet", shows(AssistantText.PLACEHOLDER))
    }

    @Test
    fun choosingThePhoneLinesUpItsDownloadAndShowsHowFarItIs() {
        runBlocking { container.settings.setAssistantOn(true) }
        start()
        tapDescribed("Settings")
        waitFor(AssistantText.ENGINE_TITLE)
        scrollTo(AssistantText.PHONE)
        rule.onNodeWithText(AssistantText.PHONE).performClick()
        // The download is lined up just after the setting is written (Assistant.setEngine).
        rule.waitUntil(5_000) { downloads.starts > 0 }
        assertEquals("choosing the phone lines up the download once", 1, downloads.starts)
        waitFor(AssistantText.WAITING)
        assertTrue(shows(AssistantText.PHONE_PRIVACY))

        back()
        rule.waitUntil(5_000) { assistantButtons() == 1 }
        rule.onNodeWithTag(ASSISTANT_BUTTON_TAG).performClick()
        waitFor(AssistantText.TIPS_TITLE)
        assertTrue(shows(AssistantText.WAITING))
        assertTrue(shows(AssistantText.NOT_READY))
        downloads.state.value = DownloadState.Running(1_830_000_000, 3_659_530_240)
        waitFor("Downloading… 50% (1.83 GB of 3.66 GB)")
    }

    @Test
    fun aKeyIsCheckedThenSavedWithItsTokenNeverShown() {
        val tried = mutableListOf<CloudKey>()
        container.checkCloudKey = { tried += it }
        val clipboard = ApplicationProvider.getApplicationContext<Context>().getSystemService(ClipboardManager::class.java)
        runBlocking { container.settings.setAssistantOn(true) }
        start()
        tapDescribed("Settings")
        waitFor(AssistantText.KEY_STEPS)
        scrollTo(AssistantText.SAVE_KEY)

        // A half-copied key is caught before anything is sent, and something that is not a token is not taken.
        rule.onNode(hasSetTextAction() and hasContentDescription(AssistantText.ACCOUNT_LABEL)).performTextInput("0123456789abcdef")
        clipboard.setPrimaryClip(ClipData.newPlainText("", "hello"))
        tapButton(AssistantText.PASTE_TOKEN)
        waitFor(AssistantText.TOKEN_WRONG)
        assertEquals("what was not taken stays on the clipboard", "hello", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        tapButton(AssistantText.SAVE_KEY)
        waitFor(AssistantText.ACCOUNT_WRONG)
        assertTrue("nothing sent", tried.isEmpty())

        rule.onNode(hasSetTextAction() and hasContentDescription(AssistantText.ACCOUNT_LABEL)).performTextInput("0123456789abcdef")
        clipboard.setPrimaryClip(ClipData.newPlainText("", TEST_CLOUD_KEY.token))
        tapButton(AssistantText.PASTE_TOKEN)
        waitFor(AssistantText.tokenPasted("6789"))
        // Nowhere on the screen, nor in what screen readers and other apps' accessibility services are given.
        assertFalse("the token is not shown", shows(TEST_CLOUD_KEY.token))
        assertTrue("the token is not in any text box", rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().none { node ->
            node.config.getOrNull(SemanticsProperties.EditableText)?.text?.contains(TEST_CLOUD_KEY.token) == true
        })
        assertTrue("the clipboard is cleared once the token is in", clipboard.primaryClip?.getItemAt(0)?.text.isNullOrEmpty())

        tapButton(AssistantText.SAVE_KEY)
        waitFor(AssistantText.keySaved("cdef"))
        assertTrue(shows(AssistantText.KEY_WORKS))
        assertEquals(listOf(TEST_CLOUD_KEY), tried)
        assertEquals("kept on the phone", TEST_CLOUD_KEY, runBlocking { container.cloudKeys.load() })

        tapButton(AssistantText.REMOVE_KEY)
        waitFor(AssistantText.KEY_STEPS)
        rule.waitUntil(5_000) { runBlocking { container.cloudKeys.load() } == null }
    }

    @Test
    fun aQuestionIsAnsweredFromTheEntriesAndASentenceBecomesAnEntryOnlyOnSave() {
        container.onlineAssistantReady(brain)
        addExpense(25_000, "Food")
        start()
        fund(100_000) // Cash holds the ₱150.00 saved at the end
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

    /** A model that answers only when the test lets it, so the screen can be looked at while it "thinks". */
    private class GatedBrain : Brain {
        val turns = Channel<BrainTurn>(Channel.UNLIMITED)
        override suspend fun chat(system: String, tools: List<ToolSpec>, history: List<com.pitakaview.app.assistant.ChatTurn>) = object : BrainChat {
            override suspend fun send(text: String) = turns.receive()
            override suspend fun sendToolResults(results: List<ToolResult>) = turns.receive()
            override fun close() {}
        }
        override suspend fun json(system: String, prompt: String, schemaJson: String) = "{}"
        override suspend fun readImage(system: String, images: List<ByteArray>, prompt: String, schemaJson: String) = "{}"
    }

    @Test
    fun whileItThinksTheScreenSaysTheRealStepAndThePiggyCanBeTapped() {
        val gated = GatedBrain()
        container.onlineAssistantReady(gated)
        addExpense(25_000, "Food")
        start()
        rule.waitUntil(5_000) { assistantButtons() == 1 }
        rule.onNodeWithTag(ASSISTANT_BUTTON_TAG).performClick()
        waitFor(AssistantText.GREETING)

        // The greeting's piggy can be tapped for fun; nothing else happens.
        rule.onAllNodesWithTag(PIGGY_TAG)[0].performClick()
        assertTrue(shows(AssistantText.GREETING))

        field(0).performTextInput("How much did I spend this month?")
        tapButton(AssistantText.SEND)
        waitFor(AssistantText.STEP_THINKING)

        gated.turns.trySend(BrainTurn("", listOf(ToolCallRequest(FinanceTools.SPENDING, mapOf("period" to "this_month")))))
        // The tool runs at once; the screen then waits on the model writing the answer.
        waitFor(AssistantText.STEP_WRITING)
        rule.onAllNodesWithTag(PIGGY_TAG)[0].performClick()

        gated.turns.trySend(BrainTurn("You spent ₱250.00 this month."))
        waitFor("You spent ₱250.00 this month.")
        rule.waitUntil(5_000) { !shows(AssistantText.STEP_WRITING) }
    }

    @Test
    fun aChatIsKeptOnThePhoneAndCanBeCarriedOnLaterOrDeleted() {
        container.onlineAssistantReady(brain)
        addExpense(25_000, "Food")
        start()
        rule.waitUntil(5_000) { assistantButtons() == 1 }
        rule.onNodeWithTag(ASSISTANT_BUTTON_TAG).performClick()
        waitFor(AssistantText.GREETING)
        assertFalse("nothing to leave yet: no New chat", shows(AssistantText.NEW_CHAT))

        field(0).performTextInput("How much did I spend this month?")
        tapButton(AssistantText.SEND)
        waitFor("You spent ₱250.00 this month.")

        // A new chat: the old one is kept.
        tapDescribed(AssistantText.NEW_CHAT)
        waitFor(AssistantText.GREETING)
        assertFalse(shows("You spent ₱250.00 this month."))

        tapDescribed(AssistantText.PAST_CHATS)
        waitFor(AssistantText.KEPT_HERE)
        waitFor("How much did I spend this month?")
        rule.onNodeWithText("How much did I spend this month?").performClick()

        // Carried on: the chat is back as it was, and the model hears what was said before the new question.
        waitFor("You spent ₱250.00 this month.")
        field(0).performTextInput("Spent 150 on jeep from Cash")
        tapButton(AssistantText.SEND)
        waitFor(AssistantText.CHECK_AND_SAVE)
        assertEquals(
            listOf(ChatTurn(true, "How much did I spend this month?"), ChatTurn(false, "You spent ₱250.00 this month.")),
            brain.histories.last(),
        )
        assertEquals("still one chat, carried on", 1, runBlocking { container.chatStore.refresh(); container.chatStore.chats.value!!.size })

        // Deleted, after a question.
        tapDescribed(AssistantText.PAST_CHATS)
        waitFor("How much did I spend this month?")
        tapDescribed(AssistantText.DELETE_CHAT + ": How much did I spend this month?")
        waitFor(AssistantText.DELETE_CHAT_QUESTION)
        tapButton(AssistantText.YES_DELETE)
        waitFor(AssistantText.NO_PAST_CHATS)
        assertTrue(runBlocking { container.chatStore.chats.value!!.isEmpty() })
    }

    @Test
    fun openingTheAssistantAgainCarriesOnTheMostRecentChat() {
        container.onlineAssistantReady(brain)
        addExpense(25_000, "Food")
        start()
        rule.waitUntil(5_000) { assistantButtons() == 1 }
        rule.onNodeWithTag(ASSISTANT_BUTTON_TAG).performClick()
        waitFor(AssistantText.GREETING)
        field(0).performTextInput("How much did I spend this month?")
        tapButton(AssistantText.SEND)
        waitFor("You spent ₱250.00 this month.")

        back()
        rule.waitUntil(5_000) { assistantButtons() == 1 }
        rule.onNodeWithTag(ASSISTANT_BUTTON_TAG).performClick()
        // Not a blank chat: the last one, ready to carry on.
        waitFor("You spent ₱250.00 this month.")
        assertFalse(shows(AssistantText.GREETING))
        field(0).performTextInput("Spent 150 on jeep from Cash")
        tapButton(AssistantText.SEND)
        waitFor(AssistantText.CHECK_AND_SAVE)
        assertEquals(2, brain.histories.last().size)
    }

    @Test
    fun choosingMaleInSettingsMakesFitakaAndPenningtonSayBossing() {
        container.onlineAssistantReady(brain)
        start()
        assertFalse("no title until it is set", shows("Bossing"))
        tapDescribed("Settings")
        waitFor(com.pitakaview.app.ui.settings.AboutYouText.GENDER)
        rule.onNode(hasText(com.pitakaview.app.ui.settings.AboutYouText.MALE) and androidx.compose.ui.test.isSelectable()).performClick()
        waitFor(com.pitakaview.app.ui.settings.AboutYouText.calledYou("Bossing"))

        back()
        waitFor(", Bossing!")
        rule.waitUntil(5_000) { assistantButtons() == 1 }
        rule.onNodeWithTag(ASSISTANT_BUTTON_TAG).performClick()
        waitFor(AssistantText.greeting("Bossing"))
        // The model is told too, from the next question.
        field(0).performTextInput("How much did I spend this month?")
        tapButton(AssistantText.SEND)
        waitFor("You spent")
        assertTrue(brain.systems.last().contains("Call the owner \"Bossing\""))
    }

    @Test
    fun removingThePhoneModelAsksFirstThenFreesTheSpaceAndKeepsTheAssistantOnline() {
        val file = modelOnPhone(container.assistantFiles)
        container.onlineAssistantReady(brain)
        start()
        tapDescribed("Settings")
        waitFor(AssistantText.TURN_ON)
        scrollTo(AssistantText.REMOVE_PHONE_MODEL)
        tapButton(AssistantText.REMOVE_PHONE_MODEL)
        waitFor(AssistantText.REMOVE_MODEL_QUESTION)
        assertTrue("asking changes nothing", file.exists())
        tapButton(AssistantText.YES_REMOVE)
        rule.waitUntil(5_000) { !file.exists() }
        assertEquals(1, downloads.cancels)
        rule.waitUntil(5_000) { !shows(AssistantText.REMOVE_PHONE_MODEL) }
        assertTrue("the assistant stays on, online", on())

        // Switching it off hides its button.
        scrollTo(AssistantText.TURN_ON)
        rule.onNodeWithText(AssistantText.TURN_ON).performClick()
        rule.waitUntil(5_000) { !on() }
        back()
        waitFor("Your whole wallet")
        assertEquals(0, assistantButtons())
    }
}
