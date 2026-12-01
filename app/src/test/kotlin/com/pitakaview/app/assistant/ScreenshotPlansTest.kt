package com.pitakaview.app.assistant

import com.pitakaview.app.data.db.dao.LoanWithPaid
import com.pitakaview.app.data.db.entity.CategoryEntity
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.domain.CategoryKind
import com.pitakaview.app.domain.EntryKind
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.LoanPlan
import com.pitakaview.app.domain.WalletProvider
import com.pitakaview.app.domain.WalletType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/**
 * What Fitaka makes of what the model copied off a screenshot. Each loan below is laid out like one of the owner's
 * loan apps (sent 2026-11-30) with made-up names and amounts: the model only copies; every total, count and date
 * here is worked out by Fitaka, so it is tested to the centavo and the day.
 */
class ScreenshotPlansTest {
    private val today = LocalDate.of(2026, 11, 30)
    private val cash = WalletEntity(id = 1, name = "Cash", type = WalletType.CASH, createdAt = Instant.EPOCH)
    private val gcash = WalletEntity(id = 2, name = "GCash", type = WalletType.E_WALLET, provider = WalletProvider.GCASH, createdAt = Instant.EPOCH)
    private val food = CategoryEntity(id = 10, name = "Food", kind = CategoryKind.EXPENSE, iconKey = "food")
    private val other = CategoryEntity(id = 11, name = "Other", kind = CategoryKind.EXPENSE, iconKey = "other")
    private val salary = CategoryEntity(id = 20, name = "Salary", kind = CategoryKind.INCOME, iconKey = "salary")

    private fun plan(json: String, loans: List<LoanWithPaid> = emptyList()) =
        ScreenshotPlans.plan(json, today, listOf(cash, gcash), listOf(food, other), listOf(salary), loans, receiptFile = "/tmp/shot.jpg")

    private fun loanOf(json: String): LoanDraft = (plan(json).offers.single() as Offer.Loan).draft

    @Test
    fun aDetailsScreenWithTheTotalAndHowManyArePaid() {
        // Like the first app: lender, the next payment due, "Amount paid ... out of <total>", "6 of 12 paid".
        val d = loanOf(
            """{"kind":"loan","lender":"Kasama Lending","total_to_pay":19053.24,"installment":1587.77,"installments":12,
               "installments_paid":6,"amount_paid":9526.62,"next_due_date":"2026-12-10"}""",
        )
        assertEquals("Kasama Lending", d.who)
        assertEquals(1_905_324L, d.totalCentavos)
        assertEquals(158_777L, d.installmentCentavos)
        assertEquals(LoanPlan.MONTHLY, d.plan)
        assertEquals(12, d.payments)
        assertEquals(6, d.paidCount)
        assertEquals("six payments back from the next one", LocalDate.of(2026, 6, 10), LocalDate.ofEpochDay(d.firstDueEpochDay!!))
        assertNull("the screen does not show what was borrowed", d.amountCentavos)
        assertEquals("/tmp/shot.jpg", d.receiptFile)
    }

    @Test
    fun aScheduleOfOnlyThePaymentsStillToCome() {
        // Like the second app: twelve monthly rows on the 25th, the last a few centavos more; nothing paid shown.
        val rows = (0 until 12).joinToString(",") { i ->
            val date = LocalDate.of(2026, 12, 25).plusMonths(i.toLong())
            """{"date":"$date","amount":${if (i == 11) "2256.74" else "2256.66"},"paid":false}"""
        }
        val d = loanOf("""{"kind":"loan","lender":"Bangko Loan","schedule":[$rows]}""")
        assertEquals("all the rows added up", 2_708_000L, d.totalCentavos)
        assertEquals("the usual payment", 225_666L, d.installmentCentavos)
        assertEquals(12, d.payments)
        assertNull(d.paidCount)
        assertEquals(LoanPlan.MONTHLY, d.plan)
        assertEquals(LocalDate.of(2026, 12, 25), LocalDate.ofEpochDay(d.firstDueEpochDay!!))
    }

    @Test
    fun twiceAMonthWithTheAmountBorrowedAndWhatIsLeft() {
        // Like the third app: borrowed, "installment x 12", what is left, paid 6 of 12, payments around the 3rd and
        // the 18th, moved off weekends (the 5th, the 19th), and only the paid rows in view.
        val d = loanOf(
            """{"kind":"loan","lender":"Hulugan","borrowed":15000,"installment":1556.19,"installments":12,"installments_paid":6,
               "remaining":9337.14,"start_date":"2026-08-16","schedule":[
                 {"date":"2026-09-03","amount":1556.19,"paid":true},{"date":"2026-09-18","amount":1556.19,"paid":true},
                 {"date":"2026-10-05","amount":1556.19,"paid":true},{"date":"2026-10-19","amount":1556.19,"paid":true},
                 {"date":"2026-11-03","amount":1556.19,"paid":true}]}""",
        )
        assertEquals(1_500_000L, d.amountCentavos)
        assertEquals("installment x 12", 1_867_428L, d.totalCentavos)
        assertEquals(LoanPlan.TWICE_A_MONTH, d.plan)
        assertEquals(3, d.firstDay)
        assertEquals(18, d.secondDay)
        assertEquals(6, d.paidCount)
        assertEquals("the first paid row, soon after the loan began", LocalDate.of(2026, 9, 3), LocalDate.ofEpochDay(d.firstDueEpochDay!!))
        assertEquals(LocalDate.of(2026, 8, 16), LocalDate.ofEpochDay(d.startEpochDay!!))
        val notes = plan("""{"kind":"loan","lender":"Hulugan","borrowed":15000,"installment":1556.19,"installments":12,"installments_paid":6,"remaining":9337.14}""").notes
        assertTrue("what is left agrees with six paid: no warning", notes.none { it.contains("does not match") })
    }

    @Test
    fun everyRowNumberedWithPaidOrUnpaidAndASmallerLastPayment() {
        // Like the fourth app: the amount borrowed, six rows, three paid, the last two centavos less.
        val rows = (0 until 6).joinToString(",") { i ->
            val date = LocalDate.of(2026, 10, 6).plusMonths(i.toLong())
            """{"date":"$date","amount":${if (i == 5) "309.08" else "309.09"},"paid":${i < 3}}"""
        }
        val d = loanOf("""{"kind":"loan","lender":"Pautang Shop","borrowed":1450,"installments":6,"start_date":"2026-09-06","schedule":[$rows]}""")
        assertEquals(145_000L, d.amountCentavos)
        assertEquals(185_453L, d.totalCentavos)
        assertEquals(30_909L, d.installmentCentavos)
        assertEquals(3, d.paidCount)
        assertEquals(LocalDate.of(2026, 10, 6), LocalDate.ofEpochDay(d.firstDueEpochDay!!))
        assertEquals(LoanPlan.MONTHLY, d.plan)
    }

    @Test
    fun numbersThatDoNotAddUpAreSaidNotFixed() {
        val result = plan("""{"kind":"loan","lender":"X","total_to_pay":10000,"installment":3000,"installments":12}""")
        assertTrue(result.notes.toString(), result.notes.any { it.startsWith("The total and the payments do not add up") })
        assertEquals("the screen's own figure is kept", 1_000_000L, (result.offers.single() as Offer.Loan).draft.totalCentavos)
    }

    @Test
    fun aReceiptBecomesAnEntryWithTheWalletAndACategoryFromItsWords() {
        val result = plan("""{"kind":"spending","amount":"PHP 1,250.50","date":"2026-11-28","what":"Jollibee","app":"GCash"}""")
        val d = (result.offers.single() as Offer.Entry).draft
        assertEquals(EntryKind.EXPENSE, d.kind)
        assertEquals(125_050L, d.amountCentavos)
        assertEquals(gcash.id, d.fromWalletId)
        assertEquals("the import word list knows Jollibee", food.id, d.categoryId)
        assertEquals(LocalDate.of(2026, 11, 28).toEpochDay(), d.dateEpochDay)
        assertEquals("/tmp/shot.jpg", d.receiptFile)
        // A date after today is a misreading: the entry starts on today.
        assertNull((plan("""{"kind":"income","amount":500,"date":"2027-05-01"}""").offers.single() as Offer.Entry).draft.dateEpochDay)
    }

    @Test
    fun aLoanPaymentGoesToTheLoanItNamesOrTheOwnerPicks() {
        fun loan(id: Long, who: String) = LoanWithPaid(
            LoanEntity(id = id, direction = LoanDirection.I_OWE, counterparty = who, principalCentavos = 100_000, totalPayableCentavos = 100_000, startDate = today, createdAt = Instant.EPOCH),
            0,
        )
        val loans = listOf(loan(1, "Tita Baby"), loan(2, "Hulugan"))
        val named = plan("""{"kind":"loan_payment","amount":1556.19,"who":"HULUGAN"}""", loans)
        val offer = named.offers.single() as Offer.Payment
        assertEquals(2L, offer.loanId)
        assertEquals(155_619L, offer.draft.amountCentavos)
        val unnamed = plan("""{"kind":"loan_payment","amount":500}""", loans)
        assertEquals("one offer per loan to pick from", listOf(1L, 2L), unnamed.offers.map { (it as Offer.Payment).loanId })
    }

    @Test
    fun whatIsNotMoneyOrNotJsonOffersNothing() {
        assertEquals(ScreenshotPlans.NOT_MONEY, plan("""{"kind":"not_money"}""").words)
        assertEquals(ScreenshotPlans.CANNOT_READ, plan("I see a cat").words)
        assertEquals(ScreenshotPlans.NO_AMOUNT, plan("""{"kind":"spending","amount":0}""").words)
        assertTrue("a ₱ amount past belief is a misreading", plan("""{"kind":"spending","amount":999999999999}""").offers.isEmpty())
    }

    // --- Every box the screen shows is filled in (owner, 2026-11-30: "boxes stayed empty"). ---

    private val transport = CategoryEntity(id = 12, name = "Transport", kind = CategoryKind.EXPENSE, iconKey = "transport")
    private val maribank = WalletEntity(id = 3, name = "MariBank", type = WalletType.BANK, provider = WalletProvider.MARIBANK, createdAt = Instant.EPOCH)

    private fun entryOf(json: String): EntryDraft = (
        ScreenshotPlans.plan(json, today, listOf(cash, gcash, maribank), listOf(food, transport, other), listOf(salary), emptyList()).offers.single() as Offer.Entry
        ).draft

    @Test
    fun theCategoryIsTheModelsPickAmongTheOwnersOwnAndTheWordListOnlyBacksItUp() {
        // The word list does not know "LALAMOVE"; the model, reading the screen, knows it is a delivery ride.
        assertEquals(transport.id, entryOf("""{"kind":"spending","amount":180,"what":"LALAMOVE DELIVERY","category":"Transport","app":"GCash"}""").categoryId)
        // A name that is not one of the owner's is ignored: the word list decides (Jollibee is food).
        assertEquals(food.id, entryOf("""{"kind":"spending","amount":250,"what":"Jollibee","category":"Fast food"}""").categoryId)
    }

    @Test
    fun aTransferFillsBothWalletsAndAnIncomeTheOneItCameInto() {
        val moved = entryOf("""{"kind":"transfer","amount":5000,"from_account":"GCash","to_account":"MariBank Savings","app":"GCash"}""")
        assertEquals(EntryKind.TRANSFER, moved.kind)
        assertEquals(gcash.id, moved.fromWalletId)
        assertEquals(maribank.id, moved.toWalletId)
        assertNull("a transfer has no category", moved.categoryId)

        val sameBothWays = entryOf("""{"kind":"transfer","amount":5000,"from_account":"GCash","to_account":"GCash"}""")
        assertNull("money cannot move from a wallet into itself", sameBothWays.toWalletId)

        val paid = entryOf("""{"kind":"income","amount":15000,"to_account":"MariBank","who":"ACME Corp","category":"Salary"}""")
        assertEquals(maribank.id, paid.toWalletId)
        assertNull(paid.fromWalletId)
        assertEquals(salary.id, paid.categoryId)
    }

    @Test
    fun theSpendingWalletIsTheAccountTheMoneyLeftOrElseTheAppTheScreenIsFrom() {
        assertEquals(maribank.id, entryOf("""{"kind":"spending","amount":99,"what":"Load","from_account":"MariBank","app":"GCash"}""").fromWalletId)
        assertEquals(gcash.id, entryOf("""{"kind":"spending","amount":99,"what":"Load","app":"GCash"}""").fromWalletId)
    }

    @Test
    fun theReferenceNumberAndAFeeGoInTheNote() {
        val d = entryOf("""{"kind":"spending","amount":1000,"what":"Send money","who":"Juan","reference":"5012 345 678901","fee":15,"app":"GCash"}""")
        assertEquals("Send money Juan, Ref. 5012 345 678901, fee ₱15.00", d.note)
    }

    @Test
    fun aLoanPaymentKnowsTheWalletItWasPaidFrom() {
        val loan = LoanWithPaid(
            LoanEntity(id = 7, direction = LoanDirection.I_OWE, counterparty = "GLoan", principalCentavos = 1_000_000, totalPayableCentavos = 1_200_000, startDate = today.minusMonths(2), createdAt = Instant.EPOCH),
            paidCentavos = 0,
        )
        val payment = ScreenshotPlans.plan(
            """{"kind":"loan_payment","amount":1000,"to_account":"GLoan","from_account":"GCash","reference":"98765"}""",
            today, listOf(cash, gcash), listOf(food), listOf(salary), listOf(loan),
        ).offers.single() as Offer.Payment
        assertEquals(7L, payment.loanId)
        assertEquals(gcash.id, payment.draft.fromWalletId)
        assertEquals("Ref. 98765", payment.draft.note)
    }

    @Test
    fun aNewLoanKnowsTheWalletTheMoneyCameInto() {
        val d = (ScreenshotPlans.plan(
            """{"kind":"loan","lender":"GLoan","app":"GCash","borrowed":10000,"total_to_pay":12000,"installment":1000,"installments":12}""",
            today, listOf(cash, gcash), listOf(food), listOf(salary), emptyList(),
        ).offers.single() as Offer.Loan).draft
        assertEquals(gcash.id, d.walletId)
    }

    @Test
    fun aScheduleRowReadInTwoPartsOfTheScreenshotCountsOnce() {
        // Twelve monthly rows, the 6th and 7th read twice where two parts overlap; the copies are the same row.
        val rows = (0 until 12).map { i ->
            val date = LocalDate.of(2026, 6, 10).plusMonths(i.toLong())
            """{"date":"$date","amount":1500,"paid":${i < 6}}"""
        }
        val withRepeats = (rows.take(7) + rows.subList(5, 12)).joinToString(",")
        val d = loanOf("""{"kind":"loan","lender":"Kasama Lending","installments":12,"schedule":[$withRepeats]}""")
        assertEquals(1_800_000L, d.totalCentavos)
        assertEquals(12, d.payments)
        assertEquals(6, d.paidCount)
    }

    @Test
    fun theModelIsToldThePartsAndOffersOnlyTheOwnersCategories() {
        assertTrue(ScreenshotPlans.prompt(today, 3).contains("comes in 3 parts, from top to bottom"))
        assertTrue("one part needs no words about parts", !ScreenshotPlans.prompt(today, 1).contains("parts"))
        val schema = com.google.gson.JsonParser.parseString(ScreenshotPlans.schema(listOf("Food", "Transport"))).asJsonObject
        val category = schema.getAsJsonObject("properties").getAsJsonObject("category")
        assertEquals(listOf("Food", "Transport"), category.getAsJsonArray("enum").map { it.asString })
        for (field in listOf("from_account", "to_account", "reference", "fee")) {
            assertTrue(field, schema.getAsJsonObject("properties").has(field))
        }
    }
}
