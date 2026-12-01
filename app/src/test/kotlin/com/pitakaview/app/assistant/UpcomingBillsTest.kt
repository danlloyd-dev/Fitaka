package com.pitakaview.app.assistant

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
 * The owner's SPayLater screen (2026-12-01, "still not detecting my spaylater"): the "Upcoming Bill" tab lists several
 * months' bills, each with its due date and amount, under "Total bill amount" (their sum), and names no service. The
 * app read "unsure" as the service, the total as the amount due, and only the first bill. Made-up amounts in the same
 * layout (the owner's own are not copied anywhere); the model only copies, as in the owner's reading.
 */
class UpcomingBillsTest {
    private val today = LocalDate.of(2026, 12, 1)
    private val created = Instant.parse("2026-11-01T00:00:00Z")

    /** What the model copied: "unsure" for the service, the total as amount_due, and (now asked for) each month's bill. */
    private val upcoming = """{"kind":"bill","lender":"unsure","amount_due":7000,"due_date":"15 Dec 2026",
        "schedule":[{"date":"15 Dec 2026","amount":4100},{"date":"15 Jan 2027","amount":2000},{"date":"15 Feb 2027","amount":900}]}"""

    private fun bill(id: Long, name: String, total: Long) = LoanWithPaid(
        LoanEntity(
            id = id, direction = LoanDirection.I_OWE, counterparty = name, principalCentavos = total, totalPayableCentavos = total,
            startDate = LocalDate.of(2026, 10, 20), dueDate = LocalDate.of(2026, 11, 15), createdAt = created,
        ),
        0,
    )

    private fun plan(json: String, loans: List<LoanWithPaid> = emptyList()) =
        ScreenshotPlans.plan(json, today, emptyList(), emptyList(), emptyList(), loans, receiptFile = "/tmp/shot.jpg")

    @Test
    fun eachMonthsBillIsOfferedOnItsOwnWithItsOwnAmountUnderTheServiceAlreadyKnown() {
        val result = plan(upcoming, listOf(bill(1, "SPayLater bill due Nov 15", 350_000)))
        val bills = result.offers.map { (it as Offer.Loan).draft }
        assertEquals(
            listOf(
                "SPayLater bill due Dec 15" to 410_000L,
                "SPayLater bill due Jan 15" to 200_000L,
                "SPayLater bill due Feb 15" to 90_000L,
            ),
            bills.map { it.who to it.totalCentavos },
        )
        assertTrue(bills.all { it.plan == LoanPlan.ONE_DATE && it.platform == "SPayLater" && it.noWallet })
        assertEquals(LocalDate.of(2027, 2, 15), LocalDate.ofEpochDay(bills.last().firstDueEpochDay!!))
        assertTrue("the total is said to be the total", result.notes.any { it.contains("₱7,000.00 is the total of these 3 bills") })
        // What was read: no "unsure" for a name, the total labelled as such, each bill on its own line.
        assertFalse(result.read.any { it.value.equals("unsure", ignoreCase = true) })
        assertTrue(result.read.contains(ReadValue("Total of the bills", "₱7,000.00")))
        assertTrue(result.read.contains(ReadValue("Bill due Jan 15, 2027", "₱2,000.00")))
    }

    @Test
    fun aServiceTheScreenDoesNotNameIsNeverAWordLikeUnsure() {
        // No bill of a known service yet, and a placeholder where a name should be: "Pay later", and the owner is told.
        val result = plan("""{"kind":"bill","lender":"unsure","app":"N/A","amount_due":1200,"due_date":"Dec 15"}""")
        val d = (result.offers.single() as Offer.Loan).draft
        assertEquals("Pay later bill due Dec 15", d.who)
        assertEquals("Pay later", d.platform)
        assertTrue(result.notes.any { it.contains("does not name the service") })
        // Shopee's pay-later is SPayLater.
        val shopee = (plan("""{"kind":"bill","app":"Shopee","amount_due":1200,"due_date":"Dec 15"}""").offers.single() as Offer.Loan).draft
        assertEquals("SPayLater", shopee.platform)
        // A bill saved earlier under a placeholder ("unsure bill due …") is no service to copy.
        val fromUnsure = (plan("""{"kind":"bill","amount_due":1200,"due_date":"Dec 15"}""", listOf(bill(2, "unsure bill due Nov 15", 100))).offers.single() as Offer.Loan).draft
        assertEquals("Pay later", fromUnsure.platform)
    }

    @Test
    fun billsAlreadyInFitakaAreNotOfferedAgainAndAChangedOneIsOpened() {
        val result = plan(upcoming, listOf(bill(1, "SPayLater bill due Dec 15", 410_000), bill(2, "SPayLater bill due Jan 15", 150_000)))
        val offers = result.offers.map { it as Offer.Loan }
        assertEquals("Dec 15 is already there as it is", listOf("SPayLater bill due Jan 15", "SPayLater bill due Feb 15"), offers.map { it.draft.who })
        assertEquals("Jan 15 changed: that bill is opened", 2L, offers[0].loanId)
        assertNull(offers[1].loanId)
    }

    @Test
    fun aPaidMonthIsNotOfferedAndOneBillListedIsAnOrdinaryBill() {
        val paidFirst = upcoming.replace("""{"date":"15 Dec 2026","amount":4100}""", """{"date":"15 Dec 2026","amount":4100,"paid":true}""")
        assertEquals(listOf("SPayLater bill due Jan 15", "SPayLater bill due Feb 15"), plan(paidFirst, listOf(bill(1, "SPayLater bill due Nov 15", 1))).offers.map { (it as Offer.Loan).draft.who })
        val one = plan("""{"kind":"bill","lender":"SPayLater","amount_due":4100,"due_date":"15 Dec 2026","schedule":[{"date":"15 Dec 2026","amount":4100}]}""")
        assertEquals(listOf("SPayLater bill due Dec 15" to 410_000L), one.offers.map { (it as Offer.Loan).draft.let { d -> d.who to d.totalCentavos } })
    }

    @Test
    fun theModelIsToldWhereSeveralMonthsBillsAndTheirTotalGo() {
        val prompt = ScreenshotPlans.prompt(today)
        assertTrue(prompt.contains("several months' bills"))
        assertTrue(prompt.contains("a total of several bills goes in outstanding_balance"))
        assertTrue(prompt.contains("leave a field out when the screen does not show it"))
    }
}
