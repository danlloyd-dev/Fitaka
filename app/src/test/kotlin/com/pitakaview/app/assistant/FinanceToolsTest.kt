package com.pitakaview.app.assistant

import com.pitakaview.app.domain.EntryKind
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Every amount the assistant can show is summed here, against real SQL, to the centavo. */
class FinanceToolsTest {
    private val data = AssistantTestData()
    private val tools = data.tools()

    @After
    fun close() = data.close()

    private fun run(name: String, vararg args: Pair<String, Any?>) = runBlocking { tools.run(ToolCallRequest(name, mapOf(*args))) }

    @Test
    fun spendingThisMonthIsComparedWithTheSameDaysOfLastMonth() {
        val out = run(FinanceTools.SPENDING, "period" to "this_month")
        assertEquals("₱1,400.50", out.response["total"])
        assertEquals(
            listOf(mapOf("category" to "Food", "amount" to "₱1,250.50"), mapOf("category" to "Transport", "amount" to "₱150.00")),
            out.response["by_category"],
        )
        // 1 to 30 October: the ₱100.00 on the 31st is past the same day and left out.
        assertEquals("₱500.00", out.response["compared_total"])
        assertEquals("₱900.50 more", out.response["change"])
        assertTrue(out.amounts.containsAll(listOf(140_050L, 50_000L, 90_050L, 125_050L, 15_000L)))
        assertTrue(out.plain, out.plain.startsWith("You spent ₱1,400.50 this month (November 2026), against ₱500.00"))
    }

    @Test
    fun aWholeMonthBeforeIsComparedWithTheWholeMonthBeforeIt() {
        val out = run(FinanceTools.SPENDING, "month" to "2026-10")
        assertEquals("₱600.00", out.response["total"])
        assertEquals("September 2026", out.response["compared_with"])
        assertEquals("₱0.00", out.response["compared_total"])
    }

    @Test
    fun oneCategoryByAnyCaseAndAnUnknownOneIsAnsweredWithTheNamesThereAre() {
        val food = run(FinanceTools.SPENDING, "category" to "food")
        assertEquals("₱1,250.50", food.response["total"])
        assertEquals("Food", food.response["category"])
        val unknown = run(FinanceTools.SPENDING, "category" to "Gadgets")
        assertEquals("No spending category is called \"Gadgets\". The categories are: Food, Transport, Other.", unknown.response["error"])
        assertTrue(unknown.amounts.isEmpty())
    }

    @Test
    fun incomeBalancesAndLoans() {
        assertEquals("₱15,000.00", run(FinanceTools.INCOME).response["total"])
        val balances = run(FinanceTools.BALANCES)
        assertEquals(
            listOf(mapOf("wallet" to "Cash", "balance" to "₱3,249.50"), mapOf("wallet" to "GCash", "balance" to "₱14,750.00")),
            balances.response["wallets"],
        )
        assertEquals("₱17,999.50", balances.response["total"])
        val loans = run(FinanceTools.LOANS)
        assertEquals("₱3,000.00", loans.response["you_owe_in_all"])
        @Suppress("UNCHECKED_CAST")
        val first = (loans.response["loans"] as List<Map<String, Any?>>).single()
        assertEquals("Ate Liza", first["who"])
        assertEquals("2026-12-01", first["next_due_date"])
        assertEquals("₱3,000.00", first["next_due_amount"])
    }

    @Test
    fun findingEntriesByWordsAndByDays() {
        val jollibee = run(FinanceTools.FIND, "text" to "jollibee")
        assertEquals(1, jollibee.response["found"])
        assertEquals("₱1,000.50", jollibee.response["spent_in_all"])
        val gcashNovember = run(FinanceTools.FIND, "wallet" to "gcash", "kind" to "spending", "period" to "this_month")
        assertEquals(1, gcashNovember.response["found"])
        assertEquals("₱150.00", gcashNovember.response["spent_in_all"])
    }

    @Test
    fun aDraftedEntryIsMatchedToTheOwnersNamesAndIsNeverSaved() {
        val before = runBlocking { data.db.transactionDao().count() }
        val out = run(
            FinanceTools.DRAFT,
            "kind" to "spending", "amount" to 150.0, "category" to "transport", "wallet" to "gcash", "note" to "jeep", "date" to "yesterday",
        )
        assertNotNull(out.offer)
        val offer = out.offer!!
        assertEquals(
            EntryDraft(EntryKind.EXPENSE, 15_000, data.transport, data.gcash, null, "jeep", LocalDate.of(2026, 11, 29).toEpochDay()),
            offer.draft,
        )
        assertEquals("spending of ₱150.00 on Transport from GCash, yesterday (jeep)", offer.summary)
        assertEquals(emptyList<String>(), out.response["still_to_choose_in_the_form"])
        assertEquals("nothing is written to the ledger", before, runBlocking { data.db.transactionDao().count() })
    }

    @Test
    fun draftAmountsAsNumbersOrWordsAndWhatIsLeftToChoose() {
        assertEquals(125_050L, run(FinanceTools.DRAFT, "amount" to 1250.5).offer!!.draft.amountCentavos)
        assertEquals(125_050L, run(FinanceTools.DRAFT, "amount" to "₱1,250.50").offer!!.draft.amountCentavos)
        val vague = run(FinanceTools.DRAFT, "kind" to "income", "amount" to "a lot")
        assertNull(vague.offer!!.draft.amountCentavos)
        assertEquals(listOf("amount", "category"), vague.response["still_to_choose_in_the_form"])
        // A date in the future is not taken: the entry starts on today.
        assertNull(run(FinanceTools.DRAFT, "amount" to 10, "date" to "2027-01-01").offer!!.draft.dateEpochDay)
    }

    @Test
    fun tipsPointOutTheLoanDueTomorrowAndTheBiggestCategory() {
        val tips = runBlocking { TipFinder.find(tools.snapshot()) }.map { it.text }
        assertEquals("₱3,000.00 to Ate Liza is due tomorrow.", tips.first())
        assertTrue(tips.toString(), "You have spent ₱1,400.50 so far this month, ₱900.50 more than by this day last month." in tips)
        assertTrue(tips.toString(), "Food is your biggest spending this month so far, at ₱1,250.50." in tips)
    }

    @Test
    fun anUnknownToolIsAnsweredNotThrown() {
        assertEquals("There is no tool called transfer_money.", run("transfer_money").response["error"])
    }

    @Test
    fun theToolDescriptionsAreValidOpenApi() {
        val draft = tools.specs.single { it.name == FinanceTools.DRAFT }.openApiJson()
        val json = com.google.gson.JsonParser.parseString(draft).asJsonObject
        assertEquals("draft_entry", json["name"].asString)
        assertEquals(listOf("kind", "amount"), json["parameters"].asJsonObject["required"].asJsonArray.map { it.asString })
        assertEquals("number", json["parameters"].asJsonObject["properties"].asJsonObject["amount"].asJsonObject["type"].asString)
        // Ten, plus budget_check and loan_check (owner, 2026-11-30: budget and new-loan advice), each with a name the model can call.
        assertEquals(12, tools.specs.size)
        assertEquals(tools.specs.size, tools.specs.map { it.name }.toSet().size)
        val loan = com.google.gson.JsonParser.parseString(tools.specs.single { it.name == FinanceTools.LOAN_CHECK }.openApiJson()).asJsonObject
        assertEquals("integer", loan["parameters"].asJsonObject["properties"].asJsonObject["months"].asJsonObject["type"].asString)
    }
}
