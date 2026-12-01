package com.pitakaview.app.assistant

import com.google.gson.JsonParser
import com.pitakaview.app.domain.EntryKind
import com.pitakaview.app.ui.assistant.ChatLine
import com.pitakaview.app.ui.assistant.ChatStore
import com.pitakaview.app.ui.assistant.SavedChat
import com.pitakaview.app.ui.assistant.whenSaid
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Past chats (owner's picks, 2026-11-30): kept on this phone only, until deleted, screenshots included, and carried
 * on with the model told what was said before.
 */
class ChatHistoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val data = AssistantTestData()

    @After
    fun close() = data.close()

    private fun store() = ChatStore(File(tmp.root, "chats"))

    private fun chat(id: Long, updated: Long, vararg lines: ChatLine) = SavedChat(id, ChatStore.titleOf(lines.toList()), id, updated, lines.toList())

    @Test
    fun `a chat comes back exactly as it was shown, its filled-in forms and screenshot included`() = runBlocking {
        val shot = tmp.newFile("staged.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val kept = store().keepPicture(shot)!!
        val lines = listOf(
            ChatLine.Owner("Spent 150 on jeep from GCash"),
            ChatLine.Helper("I filled in ₱150.00 for the jeep.", offers = listOf(Offer.Entry(EntryDraft(kind = EntryKind.EXPENSE, amountCentavos = 15_000, note = "jeep"), "spending of ₱150.00"))),
            ChatLine.Owner(AssistantText.SCREENSHOT, kept.path),
            ChatLine.Helper(
                ScreenshotPlans.READ,
                offers = listOf(
                    Offer.Payment(7, "GLoan", MoveDraft(100_000, fromWalletId = 2), "a payment of ₱1,000.00 toward GLoan"),
                    Offer.Loan(LoanDraft(who = "Kasama Lending", totalCentavos = 1_905_324, walletId = 2), "a loan"),
                ),
                notes = listOf(ScreenshotPlans.CHECK),
                ownWords = true,
            ),
        )
        store().save(SavedChat(42, ChatStore.titleOf(lines), 40, 50, lines))

        val back = store().load(42)!!
        assertEquals(lines, back.lines)
        assertEquals("Spent 150 on jeep from GCash", back.title)
        assertTrue("the chat's own copy of the screenshot", File((back.lines[2] as ChatLine.Owner).picture!!).exists())
    }

    @Test
    fun `chats are listed newest first, and a damaged file is left out instead of shown broken`() = runBlocking {
        val s = store()
        s.save(chat(1, 100, ChatLine.Owner("Old question"), ChatLine.Helper("Old answer")))
        s.save(chat(2, 300, ChatLine.Owner("New question"), ChatLine.Helper("New answer")))
        File(tmp.root, "chats/3.json").writeText("{ cut short")

        val fresh = store()
        fresh.refresh()
        val list = fresh.chats.value!!
        assertEquals(listOf(2L, 1L), list.map { it.id })
        assertEquals("New answer", list.first().last)
    }

    @Test
    fun `deleting a chat removes its words and its screenshots, and delete all removes everything`() = runBlocking {
        val s = store()
        val kept = s.keepPicture(tmp.newFile("a.jpg").apply { writeBytes(byteArrayOf(9)) })!!
        val elsewhere = tmp.newFile("receipt-of-an-entry.jpg").apply { writeBytes(byteArrayOf(8)) }
        s.save(chat(1, 100, ChatLine.Owner(AssistantText.SCREENSHOT, kept.path), ChatLine.Helper("Read."), ChatLine.Owner("x", elsewhere.path)))
        s.save(chat(2, 200, ChatLine.Owner("Keep me")))

        s.delete(1)
        assertNull(s.load(1))
        assertFalse("the chat's screenshot went with it", kept.exists())
        assertTrue("a picture outside the chats is never touched", elsewhere.exists())
        assertEquals(listOf(2L), s.chats.value!!.map { it.id })

        s.deleteAll()
        assertNull(s.load(2))
        assertTrue(s.chats.value!!.isEmpty())
    }

    @Test
    fun `what the model is given of a reopened chat is the words, not the screenshots' picture lines`() {
        val turns = ChatStore.turnsOf(
            listOf(ChatLine.Owner("How much did I spend?"), ChatLine.Helper("₱1,400.50."), ChatLine.Owner(AssistantText.SCREENSHOT, "/x.jpg"), ChatLine.Helper("Here is what I read.")),
        )
        assertEquals(listOf(ChatTurn(true, "How much did I spend?"), ChatTurn(false, "₱1,400.50."), ChatTurn(false, "Here is what I read.")), turns)
    }

    @Test
    fun `an old offer whose waiting screenshot is gone opens without it`() {
        val lines = ChatStore.withoutMissingPictures(
            listOf(ChatLine.Helper("Read.", offers = listOf(Offer.Entry(EntryDraft(amountCentavos = 100, receiptFile = "/gone/staged.jpg"), "x")))),
        )
        assertNull(((lines.single() as ChatLine.Helper).offers.single() as Offer.Entry).draft.receiptFile)
    }

    @Test
    fun `a reopened chat carries on, the model hears what was said, and may repeat an amount checked before`() = runBlocking {
        val brain = ScriptedBrain { _, _ -> BrainTurn("As I said, you spent ₱1,400.50.") }
        val agent = AssistantAgent(brain, data.tools(), today = { data.today })
        agent.resume(listOf(ChatTurn(true, "How much did I spend this month?"), ChatTurn(false, "You spent ₱1,400.50 this month.")))

        val answer = agent.ask("Ulitin mo nga?")

        assertEquals(listOf(ChatTurn(true, "How much did I spend this month?"), ChatTurn(false, "You spent ₱1,400.50 this month.")), brain.histories.single())
        assertFalse("an amount from a checked earlier answer is not a made-up one", answer.ownWords)
        assertEquals("As I said, you spent ₱1,400.50.", answer.text)
    }

    @Test
    fun `a new chat forgets the old one`() = runBlocking {
        val brain = ScriptedBrain { _, _ -> BrainTurn("Hi!") }
        val agent = AssistantAgent(brain, data.tools(), today = { data.today })
        agent.ask("hello")
        agent.reset()
        agent.ask("hello again")
        assertTrue("the second chat starts with nothing said", brain.histories.last().isEmpty())
    }

    @Test
    fun `online, a reopened chat's earlier turns go before the new question`() = runBlocking {
        var body = ""
        val http = CloudPost { _, _, b -> body = b; CloudReply(200, """{"result":{"choices":[{"message":{"content":"OK"}}]},"success":true}""") }
        CloudflareBrain(key = { CloudKey("0123456789abcdef0123456789abcdef", "tok_abcdefghijklmnopqrstuvwxyz0123456789") }, http = http)
            .chat("system", emptyList(), listOf(ChatTurn(true, "Q1"), ChatTurn(false, "A1"))).send("Q2")
        val messages = JsonParser.parseString(body).asJsonObject.getAsJsonArray("messages").map { it.asJsonObject.get("role").asString + ":" + it.asJsonObject.get("content").asString }
        assertEquals(listOf("system:system", "user:Q1", "assistant:A1", "user:Q2"), messages)
    }

    @Test
    fun `when a chat was last used reads like a person would say it`() {
        val zone = ZoneId.of("Asia/Manila")
        val today = LocalDate.of(2026, 11, 30)
        assertEquals("Today, 9:41 PM", whenSaid(Instant.parse("2026-11-30T13:41:00Z"), today, zone))
        assertEquals("Yesterday, 8:02 AM", whenSaid(Instant.parse("2026-11-29T00:02:00Z"), today, zone))
        assertEquals("28 Nov, 3:15 PM", whenSaid(Instant.parse("2026-11-28T07:15:00Z"), today, zone))
        assertEquals("5 Dec 2025, 3:15 PM", whenSaid(Instant.parse("2025-12-05T07:15:00Z"), today, zone))
    }
}
