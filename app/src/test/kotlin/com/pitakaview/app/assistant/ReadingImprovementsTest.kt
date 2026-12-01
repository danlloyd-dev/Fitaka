package com.pitakaview.app.assistant

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Screenshot reading after the owner's "wrong or missing values" on loan app screens and pay-later bills, and "List what
 * it read" (2026-12-01). Made-up values; the model only copies. Today is 2026-12-01.
 */
class ReadingImprovementsTest {
    private val today = LocalDate.of(2026, 12, 1)

    private fun plan(json: String) = ScreenshotPlans.plan(json, today, emptyList(), emptyList(), emptyList(), emptyList(), receiptFile = null)

    @Test
    fun aBillListsWhatWasReadWithTheHardToReadMarkedAndNamed() {
        val result = plan(
            """{"kind":"bill","lender":"SPayLater","amount_due":3215.5,"due_date":"Dec 5","minimum_due":321.55,
               "outstanding_balance":12800,"unsure":["due_date"]}""",
        )
        assertEquals(
            listOf(
                ReadValue("Service", "SPayLater"),
                ReadValue("Amount due", "₱3,215.50"),
                ReadValue("Due date", "Dec 5, 2026", unsure = true),
                ReadValue("Minimum due", "₱321.55"),
                ReadValue("Whole balance", "₱12,800.00"),
            ),
            result.read,
        )
        assertEquals("Check the due date: hard to read on the screen.", result.notes.first())
        val d = (result.offers.single() as Offer.Loan).draft
        assertEquals("the whole amount due, not the minimum or the balance", 321_550L, d.totalCentavos)
        assertEquals("a date with no year is the nearest one", LocalDate.of(2026, 12, 5), LocalDate.ofEpochDay(d.firstDueEpochDay!!))
    }

    @Test
    fun aBillWithOnlyTheMinimumOrTheBalanceIsNotTakenForTheAmountDue() {
        val minimumOnly = plan("""{"kind":"bill","lender":"SPayLater","amount":321.55,"minimum_due":321.55,"due_date":"2026-12-05"}""")
        assertEquals(emptyList<Offer>(), minimumOnly.offers)
        assertEquals(ScreenshotPlans.NO_AMOUNT, minimumOnly.words)
        val balanceOnly = plan("""{"kind":"bill","lender":"SPayLater","outstanding_balance":12800,"due_date":"2026-12-05"}""")
        assertEquals(emptyList<Offer>(), balanceOnly.offers)
        assertTrue(balanceOnly.words.contains("only find the whole balance (₱12,800.00)"))
    }

    @Test
    fun aScheduleWithoutYearsRunsIntoNextYearAndADateThatCouldBeEitherWayIsMarked() {
        val rows = listOf("Dec 15", "Jan 15", "Feb 15", "Mar 15").joinToString(",") { """{"date":"$it","amount":1000}""" }
        val result = plan("""{"kind":"loan","lender":"Kasama","installment":1000,"installments":4,"schedule":[$rows]}""")
        val d = (result.offers.single() as Offer.Loan).draft
        assertEquals(LocalDate.of(2026, 12, 15), LocalDate.ofEpochDay(d.firstDueEpochDay!!))
        assertEquals(400_000L, d.totalCentavos)
        assertTrue(result.read.contains(ReadValue("Schedule", "4 payments listed")))

        val either = plan("""{"kind":"loan","lender":"Kasama","total_to_pay":4000,"installment":1000,"installments":4,"next_due_date":"03/04/2027"}""")
        assertTrue(either.read.contains(ReadValue("Next due", "Mar 4, 2027", unsure = true)))
        assertTrue(either.notes.first().contains("next due"))
    }

    @Test
    fun theModelIsAskedForDatesAsShownAndWhatItWasUnsureOf() {
        val prompt = ScreenshotPlans.prompt(today)
        assertTrue(prompt.contains("Copy each date exactly as the screen shows it"))
        assertFalse("no longer asked to turn dates into YYYY-MM-DD itself", prompt.contains("YYYY-MM-DD"))
        val props = JsonParser.parseString(ScreenshotPlans.SCHEMA).asJsonObject.getAsJsonObject("properties")
        for (field in listOf("unsure", "minimum_due", "outstanding_balance")) assertTrue(field, props.has(field))
    }

    @Test
    fun aSecondLookIsOnlyForKeyValuesThatAreMissing() {
        assertEquals(
            "a loan with no total and no date",
            listOf("total_to_pay", "installment", "installments", "remaining", "next_due_date"),
            ScreenshotPlans.missing("""{"kind":"loan","lender":"Kasama"}""", today),
        )
        assertEquals(
            "borrowed is often not shown: no second look for it",
            emptyList<String>(),
            ScreenshotPlans.missing("""{"kind":"loan","lender":"Kasama","total_to_pay":4000,"installment":1000,"installments":4,"next_due_date":"2026-12-15"}""", today),
        )
        assertEquals(listOf("due_date"), ScreenshotPlans.missing("""{"kind":"bill","lender":"SPayLater","amount_due":1200}""", today))
        assertEquals(emptyList<String>(), ScreenshotPlans.missing("""{"kind":"spending","amount":150}""", today))

        val schema = JsonParser.parseString(ScreenshotPlans.lookAgainSchema(listOf("amount_due", "due_date"))).asJsonObject.getAsJsonObject("properties")
        assertEquals(setOf("amount_due", "due_date", "unsure"), schema.keySet())
        assertTrue(ScreenshotPlans.lookAgainPrompt(listOf("amount_due")).contains("not a minimum payment"))
    }

    @Test
    fun aSecondLookFillsOnlyWhatWasMissingAndKeepsWhatItWasUnsureOf() {
        val merged = JsonParser.parseString(
            ScreenshotPlans.merge(
                """{"kind":"bill","lender":"SPayLater","amount_due":1200,"unsure":["lender"]}""",
                """{"amount_due":9999,"due_date":"Dec 5","unsure":["due_date"],"kind":"loan"}""",
            ),
        ).asJsonObject
        assertEquals("never over a value already read", 1200.0, merged.get("amount_due").asDouble, 0.0)
        assertEquals("Dec 5", merged.get("due_date").asString)
        assertEquals("bill", merged.get("kind").asString)
        assertEquals(listOf("lender", "due_date"), merged.getAsJsonArray("unsure").map { it.asString })
        assertEquals("nonsense back: the first reading stands", "{\"kind\":\"bill\"}", ScreenshotPlans.merge("{\"kind\":\"bill\"}", "not json"))
    }
}
