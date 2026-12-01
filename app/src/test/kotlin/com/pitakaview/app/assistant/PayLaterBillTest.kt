package com.pitakaview.app.assistant

import com.google.gson.JsonParser
import com.pitakaview.app.data.db.dao.LoanWithPaid
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.LoanPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/**
 * A pay-later account's monthly bill read from a screenshot (owner, 2026-12-01: SPayLater stacks purchases into one
 * bill a month; "One SPayLater account", read from "the monthly bill"). Made-up amounts; the model only copies.
 */
class PayLaterBillTest {
    private val today = LocalDate.of(2026, 12, 1)

    private fun plan(json: String, loans: List<LoanWithPaid> = emptyList()) =
        ScreenshotPlans.plan(json, today, emptyList(), emptyList(), emptyList(), loans, receiptFile = "/tmp/bill.jpg")

    private fun bill(id: Long, name: String, total: Long, direction: LoanDirection = LoanDirection.I_OWE) = LoanWithPaid(
        LoanEntity(
            id = id, direction = direction, counterparty = name, principalCentavos = total, totalPayableCentavos = total,
            startDate = LocalDate.of(2026, 11, 20), dueDate = LocalDate.of(2026, 12, 5), createdAt = Instant.EPOCH,
        ),
        0,
    )

    @Test
    fun aMonthlyBillIsALoanDueOnItsDayInItsServicesGroupWithNoWallet() {
        val result = plan("""{"kind":"bill","lender":"SPayLater","amount_due":3215.50,"due_date":"2026-12-05","app":"Shopee"}""")
        val offer = result.offers.single() as Offer.Loan
        val d = offer.draft
        assertNull("a new bill, not one already there", offer.loanId)
        assertEquals("SPayLater bill due Dec 5", d.who)
        assertEquals(321_550L, d.amountCentavos)
        assertEquals(321_550L, d.totalCentavos)
        assertEquals(LoanPlan.ONE_DATE, d.plan)
        assertEquals(LocalDate.of(2026, 12, 5), LocalDate.ofEpochDay(d.firstDueEpochDay!!))
        assertEquals("added today", today, LocalDate.ofEpochDay(d.startEpochDay!!))
        assertEquals("grouped under its service", "SPayLater", d.platform)
        assertTrue("the money went to the purchases, into no wallet", d.noWallet)
        assertNull(d.installmentCentavos)
        assertEquals("/tmp/bill.jpg", d.receiptFile)
        assertEquals("SPayLater bill due Dec 5: ₱3,215.50", offer.summary)
        assertTrue(result.notes.contains(ScreenshotPlans.CHECK))
    }

    @Test
    fun aBillWithoutItsDueDateSaysSo() {
        val d = (plan("""{"kind":"bill","lender":"SPayLater","amount_due":1200}""").offers.single() as Offer.Loan).draft
        assertEquals("SPayLater bill", d.who)
        assertEquals(LoanPlan.NO_DATE, d.plan)
        assertNull(d.firstDueEpochDay)
        assertTrue(plan("""{"kind":"bill","lender":"SPayLater","amount_due":1200}""").notes.any { it.contains("due date") })
    }

    @Test
    fun theSameBillReadAgainIsNeverAddedTwice() {
        val json = """{"kind":"bill","lender":"SPayLater","amount_due":3215.50,"due_date":"2026-12-05"}"""
        // Same amount: already there, nothing offered.
        val same = plan(json, listOf(bill(7, "SPayLater bill due Dec 5", 321_550)))
        assertEquals(emptyList<Offer>(), same.offers)
        assertTrue(same.words.contains("already in Fitaka"))

        // Another amount: the bill already there is opened with the new amount, keeping the day it was added.
        val changed = plan(json, listOf(bill(7, "spaylater bill due dec 5", 300_000)))
        val offer = changed.offers.single() as Offer.Loan
        assertEquals(7L, offer.loanId)
        assertEquals(321_550L, offer.draft.totalCentavos)
        assertNull(offer.draft.startEpochDay)
        assertFalse("an existing loan's wallet is not asked about", offer.draft.noWallet)
        assertEquals("SPayLater bill due Dec 5: now ₱3,215.50", offer.summary)

        // Another month's bill, or money owed to the owner under that name, is not the same bill.
        val otherMonth = plan(json, listOf(bill(8, "SPayLater bill due Nov 5", 321_550), bill(9, "SPayLater bill due Dec 5", 321_550, LoanDirection.OWED_TO_ME)))
        assertNull((otherMonth.offers.single() as Offer.Loan).loanId)
    }

    @Test
    fun theModelIsAskedForBills() {
        val schema = JsonParser.parseString(ScreenshotPlans.SCHEMA).asJsonObject.getAsJsonObject("properties")
        assertTrue(schema.getAsJsonObject("kind").getAsJsonArray("enum").map { it.asString }.contains("bill"))
        assertTrue(schema.has("amount_due") && schema.has("due_date"))
        assertTrue(ScreenshotPlans.prompt(today).contains("SPayLater"))
    }
}
