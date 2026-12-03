package com.pitakaview.app.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.pitakaview.app.ui.assistant.READ_LIST_TITLE
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import com.pitakaview.app.assistant.AssistantText
import com.pitakaview.app.ui.assistant.ChatLine
import com.pitakaview.app.assistant.BrainTurn
import com.pitakaview.app.assistant.ScriptedBrain
import com.pitakaview.app.assistant.ScreenshotPlans
import com.pitakaview.app.assistant.onlineAssistantReady
import com.pitakaview.app.domain.LoanPlan
import com.pitakaview.app.receipts.ReceiptOwner
import com.pitakaview.app.receipts.TestPictures
import com.pitakaview.app.ui.components.ASSISTANT_BUTTON_TAG
import com.pitakaview.app.ui.receipts.ADD_PICTURE
import com.pitakaview.app.ui.receipts.PICTURE_TAG
import com.pitakaview.app.ui.receipts.READ_SCREENSHOT
import com.pitakaview.app.ui.utang.MONTHS_LABEL
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/**
 * Pictures and screenshots through the real app (the owner's ask, 2026-11-30): a picture kept with a new entry and
 * gone with it; a loan app's screenshot read in the chat into a filled-in loan form; a receipt read on the entry
 * form. Android's photo picker and the model are stand-ins; the pictures are real (drawn on the spot). A tall
 * screen keeps the forms in view.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h1500dp-xhdpi")
class ScreenshotFlowTest : FlowTestBase() {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var picked: File

    /** Android's photo picker, answering with [picked]. */
    private val picker = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(Uri.fromFile(picked)))
        }
    }

    @Composable
    override fun Surroundings(content: @Composable () -> Unit) {
        val owner = remember { object : ActivityResultRegistryOwner { override val activityResultRegistry: ActivityResultRegistry = picker } }
        CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner, content = content)
    }

    private val brain = ScriptedBrain { _, _ -> BrainTurn("") }

    @Before
    fun standIns() {
        picked = File(tmp.root, "screenshot.png").apply { writeBytes(TestPictures.png(1080, 2400)) }
        container.assistantCloudBrain = brain
    }

    @After
    fun clean() {
        container.assistantFiles.delete()
        runBlocking { container.cloudKeys.clear() }
    }

    private fun assistantReady() = container.onlineAssistantReady()

    private fun pictures() = rule.onAllNodesWithTag(PICTURE_TAG).fetchSemanticsNodes().size
    private fun scrollTo(text: String) = rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true))
    private fun box(label: String) = rule.onNode(hasSetTextAction() and hasContentDescription(label))
    private fun textIn(label: String) = box(label).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text

    @Test
    fun aPictureIsKeptWithANewEntryAndGoesWithIt() {
        start()
        fund(100_000) // Cash holds what is spent below
        tapButton("Add transaction")
        field(0).performTextInput("150")
        rule.onNode(hasText("Food") and isSelectable()).performClick()
        box("Note").performTextInput("jeep ride")
        assertFalse("no assistant: no screenshot reading offered", shows(READ_SCREENSHOT))
        scrollTo(ADD_PICTURE)
        tapButton(ADD_PICTURE)
        rule.waitUntil(5_000) { pictures() == 1 }
        tapButton("Save")
        rule.waitUntil(5_000) { entries().any { it.amountCentavos == 15_000L } }
        val id = entries().first { it.amountCentavos == 15_000L }.id
        // The picture is kept just after the entry itself is written.
        rule.waitUntil(5_000) { runBlocking { container.receipts.of(ReceiptOwner.Entry(id)) }.size == 1 }
        val kept = runBlocking { container.receipts.of(ReceiptOwner.Entry(id)) }.single()
        val file = container.receipts.files.file(kept.fileName)
        assertTrue(file.exists())

        // Opened again: the picture is there. Deleted: the picture goes with it.
        rule.onNode(hasText("jeep ride", substring = true) and hasClickAction()).performClick()
        waitFor("Edit entry")
        rule.waitUntil(5_000) { pictures() == 1 }
        scrollTo("Delete entry")
        tapButton("Delete entry")
        tapButton("Yes, delete")
        rule.waitUntil(5_000) { entries().none { it.id == id } }
        rule.waitUntil(5_000) { !file.exists() }
        assertTrue(runBlocking { container.database.receiptDao().allFileNames() }.isEmpty())
    }

    @Test
    fun aLoanAppScreenshotInTheChatFillsInANewLoan() {
        assistantReady()
        brain.imageAnswer = {
            """{"kind":"loan","lender":"Kasama Lending","total_to_pay":19053.24,"installment":1587.77,"installments":12,
                "installments_paid":6,"next_due_date":"2026-12-10"}"""
        }
        start()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(ASSISTANT_BUTTON_TAG).fetchSemanticsNodes().size == 1 }
        rule.onNodeWithTag(ASSISTANT_BUTTON_TAG).performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription(AssistantText.ATTACH).fetchSemanticsNodes().isNotEmpty() }
        tapDescribed(AssistantText.ATTACH)
        waitFor(AssistantText.CHECK_AND_SAVE)
        assertTrue(shows("A loan from Kasama Lending of ₱19,053.24 to pay back, 12 payments of ₱1,587.77 a month, 6 already paid"))
        assertTrue("it says what the screen did not show", shows("Type how much you borrowed"))
        // The picked screenshot is 1080 x 2400, phone-tall: read in two overlapping parts, and the model is told so.
        assertEquals(2, brain.shown.single().size)
        assertTrue(brain.prompts.single().contains("comes in 2 parts"))
        assertTrue("the owner's own categories are offered", brain.schemas.last().contains("\"Food\""))

        tapButton(AssistantText.CHECK_AND_SAVE)
        waitFor(MONTHS_LABEL)
        assertEquals("Kasama Lending", textIn("From whom"))
        assertEquals("19053.24", textIn("Total to pay back, with interest"))
        assertEquals("1587.77", textIn("How much each month"))
        assertEquals("12", textIn(MONTHS_LABEL))
        assertEquals("6", textIn("Months already paid"))
        assertEquals("the screenshot comes along as the loan's picture", 1, pictures())

        box("How much you borrowed").performTextInput("16000")
        rule.onNode(hasText("No wallet") and isSelectable()).performClick()
        tapButton("Save")
        rule.waitUntil(10_000) { loans().size == 1 }
        val loan = loans().single().loan
        assertEquals(1_905_324L, loan.totalPayableCentavos)
        assertEquals(1_600_000L, loan.principalCentavos)
        assertEquals(158_777L, loan.installmentCentavos)
        assertEquals(LocalDate.of(2026, 6, 10), loan.dueDate)
        assertEquals("six payments before Fitaka", 6 * 158_777L, loan.paidBeforeCentavos)
        assertEquals(1, runBlocking { container.receipts.of(ReceiptOwner.Loan(loan.id)) }.size)
        assertEquals(LoanPlan.MONTHLY, com.pitakaview.app.domain.LoanFormLogic.fromEntity(loan).plan)

        // Back in the chat, the card says it was saved instead of offering it again (owner, 2026-11-30), and stays so.
        waitFor(AssistantText.SAVED)
        assertFalse(shows(AssistantText.CHECK_AND_SAVE))
        rule.waitUntil(5_000) {
            runBlocking { container.chatStore.load(container.chatStore.mostRecentId()!!) }!!.lines
                .filterIsInstance<ChatLine.Helper>().flatMap { it.offers }.any { it.saved }
        }
    }

    /**
     * The owner's SPayLater "Upcoming Bill" screen (2026-12-01, "still not detecting my spaylater"): several months' bills
     * under their total, no service named. Made-up amounts, the same layout, days counted from the day the test runs.
     * Each month is its own bill under SPayLater (the service of the owner's other bills), never "unsure", never the total.
     */
    @Test
    fun anUpcomingBillsScreenOffersEachMonthsBillUnderTheServiceAlreadyKnown() {
        val days = listOf(14L, 45L, 76L).map { today().plusDays(it) }
        val shown = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH)
        val rows = days.zip(listOf(4100, 2000, 900)).joinToString(",") { (d, a) -> """{"date":"${shown.format(d)}","amount":$a}""" }
        assistantReady()
        brain.imageAnswer = { """{"kind":"bill","lender":"unsure","amount_due":7000,"due_date":"${shown.format(days[0])}","schedule":[$rows]}""" }
        start()
        runBlocking {
            container.ledger.addLoan(
                com.pitakaview.app.data.db.entity.LoanEntity(
                    direction = com.pitakaview.app.domain.LoanDirection.I_OWE, counterparty = ScreenshotPlans.billName("SPayLater", today().minusDays(16)),
                    principalCentavos = 350_000, totalPayableCentavos = 350_000, startDate = today().minusDays(40), dueDate = today().minusDays(16),
                    createdAt = java.time.Instant.now(),
                ),
                platform = "SPayLater",
            ) { null }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(ASSISTANT_BUTTON_TAG).fetchSemanticsNodes().size == 1 }
        rule.onNodeWithTag(ASSISTANT_BUTTON_TAG).performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription(AssistantText.ATTACH).fetchSemanticsNodes().isNotEmpty() }
        tapDescribed(AssistantText.ATTACH)
        waitFor("I read 3 bills")

        assertEquals("the bills carry their own days and amounts: no second look", 1, brain.prompts.size)
        assertEquals(3, rule.onAllNodes(hasText(AssistantText.CHECK_AND_SAVE) and hasClickAction()).fetchSemanticsNodes().size)
        assertTrue(shows("${ScreenshotPlans.billName("SPayLater", days[1])}: ₱2,000.00"))
        assertFalse("never a bill named unsure", shows("unsure bill"))
        assertTrue(shows("₱7,000.00 is the total of these 3 bills, not one bill."))
        rule.onNode(hasContentDescription("Total of the bills: ₱7,000.00")).assertExists()
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/flow_upcoming_bills.png")

        // The second month's bill, saved: in the SPayLater group with the bill already there, at its own amount.
        rule.onAllNodes(hasText(AssistantText.CHECK_AND_SAVE) and hasClickAction())[1].performScrollTo().performClick()
        waitFor("Platform or group")
        assertEquals("SPayLater", textIn("Platform or group"))
        tapButton("Save")
        rule.waitUntil(10_000) { loans().size == 2 }
        val saved = loans().first { it.loan.dueDate == days[1] }.loan
        assertEquals(200_000L, saved.totalPayableCentavos)
        assertEquals(loans().first { it.loan.dueDate != days[1] }.loan.groupId, saved.groupId)
    }

    /**
     * Owner, 2026-12-01: "wrong or missing values" on pay-later bills, and "List what it read". A bill read without its
     * due date gets one more look for just that; the chat then lists every value read, the hard-to-read one marked.
     */
    @Test
    fun aMissingDueDateGetsASecondLookAndTheChatListsWhatWasRead() {
        val due = today().plusDays(4)
        val shown = java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", java.util.Locale.ENGLISH).format(due)
        assistantReady()
        brain.imageAnswer = {
            if (brain.prompts.last().contains("Look at this screen again")) """{"due_date":"$shown","unsure":["due_date"]}"""
            else """{"kind":"bill","lender":"SPayLater","amount_due":1500,"minimum_due":150}"""
        }
        start()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(ASSISTANT_BUTTON_TAG).fetchSemanticsNodes().size == 1 }
        rule.onNodeWithTag(ASSISTANT_BUTTON_TAG).performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription(AssistantText.ATTACH).fetchSemanticsNodes().isNotEmpty() }
        tapDescribed(AssistantText.ATTACH)
        waitFor(AssistantText.CHECK_AND_SAVE)

        assertEquals("one look, then one more for the due date only", 2, brain.prompts.size)
        assertTrue(brain.prompts[1].contains("due_date"))
        assertTrue(brain.schemas[1].contains("due_date") && !brain.schemas[1].contains("amount_due"))
        assertTrue(shows("${ScreenshotPlans.billName("SPayLater", due)}: ₱1,500.00"))
        waitFor(READ_LIST_TITLE)
        rule.onNode(hasContentDescription("Amount due: ₱1,500.00")).assertExists()
        rule.onNode(hasContentDescription("Minimum due: ₱150.00")).assertExists()
        rule.onNode(hasContentDescription("Due date: $shown, hard to read, check it")).assertExists()
        assertTrue(shows("Check the due date: hard to read on the screen."))
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/flow_read_list.png")
    }

    /**
     * A pay-later account's monthly bill (owner, 2026-12-01: "One SPayLater account", read from "the monthly bill"): it
     * becomes a bill due on its day in the SPayLater group, with no wallet; read again it is not added twice, and with
     * another amount the same bill is changed. Due a few days from the day the test runs.
     */
    @Test
    fun aPayLaterMonthlyBillIsAddedToItsGroupOnceAndChangedWhenReadAgain() {
        val due = today().plusDays(4)
        val name = ScreenshotPlans.billName("SPayLater", due)
        fun answer(pesos: String) = """{"kind":"bill","lender":"SPayLater","app":"Shopee","amount_due":$pesos,"due_date":"$due"}"""
        assistantReady()
        brain.imageAnswer = { answer("3215.50") }
        start()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(ASSISTANT_BUTTON_TAG).fetchSemanticsNodes().size == 1 }
        rule.onNodeWithTag(ASSISTANT_BUTTON_TAG).performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription(AssistantText.ATTACH).fetchSemanticsNodes().isNotEmpty() }
        tapDescribed(AssistantText.ATTACH)
        waitFor(AssistantText.CHECK_AND_SAVE)
        assertTrue(shows("$name: ₱3,215.50"))
        assertTrue("the model was told what a bill is", brain.prompts.single().contains("bill for the monthly bill"))

        tapButton(AssistantText.CHECK_AND_SAVE)
        waitFor("Platform or group")
        assertEquals(name, textIn("From whom"))
        assertEquals("SPayLater", textIn("Platform or group"))
        assertEquals("3215.50", textIn("How much you borrowed"))
        rule.onNode(hasText("No wallet") and isSelectable()).assertIsSelected()
        rule.onNode(hasText("One due date") and isSelectable()).assertIsSelected()
        tapButton("Save")
        rule.waitUntil(10_000) { loans().size == 1 }
        val bill = loans().single().loan
        assertEquals(321_550L, bill.totalPayableCentavos)
        assertEquals(due, bill.dueDate)
        assertEquals("SPayLater", runBlocking { container.database.loanGroupDao().get(bill.groupId!!) }!!.name)
        assertEquals("no money moved for the bill itself", 0, entries().size)

        // The same screenshot again: already there, nothing to save.
        waitFor(AssistantText.SAVED)
        tapDescribed(AssistantText.ATTACH)
        waitFor("This bill is already in Fitaka")
        assertFalse(shows(AssistantText.CHECK_AND_SAVE))

        // The bill with another amount: the same bill is opened to be changed, and stays one bill.
        brain.imageAnswer = { answer("3400") }
        tapDescribed(AssistantText.ATTACH)
        waitFor(AssistantText.CHECK_AND_SAVE)
        tapButton(AssistantText.CHECK_AND_SAVE)
        waitFor("Edit loan")
        // A whole amount is written without centavos (EntryFormLogic.plainAmount).
        rule.waitUntil(5_000) { textIn("Total to pay back, with interest") == "3400" }
        tapButton("Save")
        rule.waitUntil(10_000) { loans().single().loan.totalPayableCentavos == 340_000L }
        assertEquals(1, loans().size)
        assertEquals(bill.id, loans().single().loan.id)
    }

    @Test
    fun aReceiptIsReadOnTheEntryFormAndKeptAsItsPicture() {
        assistantReady()
        brain.imageAnswer = { """{"kind":"spending","amount":1250.50,"what":"Jollibee","app":"Cash"}""" }
        start()
        fund(200_000) // Cash holds the ₱1,250.50 on the receipt
        tapButton("Add transaction")
        waitFor(READ_SCREENSHOT)
        tapButton(READ_SCREENSHOT)
        waitFor("Read from your screenshot: check every part before you save.")
        // The pictures are near the end of the form: scrolled to, as on the phone.
        scrollTo(ADD_PICTURE)
        rule.waitUntil(5_000) { pictures() == 1 }
        tapButton("Save")
        rule.waitUntil(5_000) { entries().any { it.amountCentavos == 125_050L } }
        val saved = entries().first { it.amountCentavos == 125_050L }
        assertEquals("Food", saved.categoryName)
        assertEquals("Cash", saved.fromWalletName)
        assertEquals("Jollibee", saved.note)
        // The picture is kept just after the entry itself is written.
        rule.waitUntil(5_000) { runBlocking { container.receipts.of(ReceiptOwner.Entry(saved.id)) }.size == 1 }
    }
}
