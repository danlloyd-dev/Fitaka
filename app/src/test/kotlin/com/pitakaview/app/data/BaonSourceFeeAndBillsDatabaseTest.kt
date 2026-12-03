package com.pitakaview.app.data

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.pitakaview.app.assistant.ScreenshotPlans
import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.data.db.FitakaDatabase_Impl
import com.pitakaview.app.data.db.entity.BaonEntity
import com.pitakaview.app.data.db.entity.CategoryEntity
import com.pitakaview.app.data.db.entity.TransactionEntity
import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.data.repo.LedgerRepository
import com.pitakaview.app.domain.BaonDirection
import com.pitakaview.app.domain.BaonMath
import com.pitakaview.app.domain.BaonPeriod
import com.pitakaview.app.domain.CategoryKind
import com.pitakaview.app.domain.LoanForm
import com.pitakaview.app.domain.LoanFormLogic
import com.pitakaview.app.domain.LoanPlan
import com.pitakaview.app.domain.MonthlyBills
import com.pitakaview.app.domain.MoveForm
import com.pitakaview.app.domain.MoveFormLogic
import com.pitakaview.app.domain.MoveTarget
import com.pitakaview.app.domain.TransferFee
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.domain.WalletType
import com.pitakaview.app.ui.summary.MonthSummaryBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

/**
 * The owner's asks of 2026-12-03 against real SQL: baon taken from a wallet ("my baon comes from my salary"), a fee on
 * a move between wallets, and bills of a different amount each month saved one per month. Made-up amounts.
 */
class BaonSourceFeeAndBillsDatabaseTest {
    private lateinit var db: FitakaDatabase
    private lateinit var ledger: LedgerRepository
    private val now = Instant.parse("2026-12-03T04:00:00Z")
    private val day = LocalDate.of(2026, 12, 3)
    private var cash = 0L
    private var bank = 0L
    private var salary = 0L
    private var baon = 0L

    @Before
    fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder { FitakaDatabase_Impl() }
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        ledger = LedgerRepository(db)
        cash = db.walletDao().insert(WalletEntity(name = "Cash", type = WalletType.CASH, createdAt = now))
        bank = db.walletDao().insert(WalletEntity(name = "MariBank", type = WalletType.BANK, createdAt = now))
        salary = db.categoryDao().insert(CategoryEntity(name = "Salary", kind = CategoryKind.INCOME, iconKey = "salary"))
        baon = db.baonDao().insert(BaonEntity(name = "My baon", direction = BaonDirection.RECEIVE, amountCentavos = 300_000, period = BaonPeriod.WEEKLY, startDate = day, createdAt = now))
    }

    @After
    fun close() = db.close()

    private suspend fun balances() = db.walletDao().observeAllWithBalance().first().associate { it.wallet.name to it.balanceCentavos }

    private fun baonRow(pesos: String, into: Long, from: Long?) =
        MoveFormLogic.toTransaction(MoveForm(pesos, into, day, sourceWalletId = from), MoveTarget(TxPurpose.BAON_RECEIVED, baonId = baon), null, now)

    private suspend fun monthTotals() =
        db.transactionDao().observeMonthlyTotals(day.withDayOfMonth(1), YearMonth.from(day).atEndOfMonth()).first()

    private fun transfer(pesos: Long, from: Long = bank, to: Long = cash) =
        TransactionEntity(purpose = TxPurpose.TRANSFER, amountCentavos = pesos * 100, occurredOn = day, fromWalletId = from, toWalletId = to, createdAt = now)

    /** ₱20,000.00 of salary into MariBank: what the moves below are made from (no wallet goes below zero by hand). */
    private suspend fun payday() =
        ledger.add(TransactionEntity(purpose = TxPurpose.INCOME, amountCentavos = 2_000_000, occurredOn = day, toWalletId = bank, categoryId = salary, createdAt = now))

    @Test
    fun baonTakenFromAWalletMovesOrSetsAsideAndIsNotCountedAsMoneyInAgain() = runBlocking {
        payday()

        ledger.add(baonRow("3000", into = cash, from = bank))
        assertEquals("out of the salary wallet, into the other", mapOf("Cash" to 300_000L, "MariBank" to 1_700_000L), balances())
        assertEquals("the next one starts from where this came from", bank, db.transactionDao().lastForBaon(baon, TxPurpose.BAON_RECEIVED)?.fromWalletId)

        ledger.add(baonRow("1000", into = bank, from = bank))
        assertEquals("the same wallet on both sides moves nothing", mapOf("Cash" to 300_000L, "MariBank" to 1_700_000L), balances())

        ledger.add(baonRow("500", into = cash, from = null))
        assertEquals("no wallet: only added, as it always was", mapOf("Cash" to 350_000L, "MariBank" to 1_700_000L), balances())
        assertNull(db.transactionDao().lastForBaon(baon, TxPurpose.BAON_RECEIVED)?.fromWalletId)

        // The baon itself counts all of it as received.
        val summary = BaonMath.summarize(requireNotNull(db.baonDao().get(baon)), db.transactionDao().observeBaonActivity(day.minusDays(7)).first(), day)
        assertEquals(450_000L, summary.budgetCentavos)

        // The month counts only the new money as money in: the salary is not counted twice.
        val totals = monthTotals()
        assertEquals(
            mapOf(TxPurpose.INCOME to 2_000_000L, TxPurpose.BAON_RECEIVED to 50_000L),
            totals.associate { it.purpose to it.totalCentavos },
        )
        val month = MonthSummaryBuilder.build(YearMonth.from(day), true, totals, emptyList())
        assertEquals(2_050_000L, month.inCentavos)
        assertEquals(50_000L, month.baonReceivedCentavos)

        // On a list, baon from the owner's own wallet reads as a move between two wallets, not as money in.
        val moved = db.transactionDao().observeForBaon(baon).first().last()
        assertEquals("MariBank" to "Cash", moved.fromWalletName to moved.toWalletName)
    }

    @Test
    fun aFeeIsItsOwnSpendingEntryOutOfTheWalletTheMoneyLeavesUnderOneFeesCategory() = runBlocking {
        payday()
        val id = ledger.addWithFee(transfer(1_000), 1_500, TransferFee.note("MariBank", "Cash"), now)
        assertEquals("the amount arrives whole; the fee is on top", mapOf("Cash" to 100_000L, "MariBank" to 2_000_000L - 101_500), balances())
        assertEquals(TxPurpose.TRANSFER, db.transactionDao().get(id)?.purpose)

        // Baon moved between two wallets with a fee: the same.
        ledger.addWithFee(baonRow("500", into = cash, from = bank), 1_000, TransferFee.note("MariBank", "Cash"), now)
        assertEquals(mapOf("Cash" to 150_000L, "MariBank" to 2_000_000L - 152_500), balances())

        val fees = db.categoryDao().observeAll(CategoryKind.EXPENSE).first()
        assertEquals("the category is made once, for spending", listOf(TransferFee.CATEGORY), fees.map { it.name })
        val rows = db.transactionDao().observeEntries(TxPurpose.EXPENSE, day, day).first()
        assertEquals("newest first", listOf(1_000L, 1_500L), rows.map { it.amountCentavos })
        assertTrue(rows.all { it.categoryName == "Fees" && it.fromWalletName == "MariBank" && it.toWalletName == null })
        assertEquals("Transfer fee, MariBank to Cash", rows.last().note)
        assertEquals("a fee is money out; what it was charged on is not", 2_500L, monthTotals().single { it.purpose == TxPurpose.EXPENSE }.totalCentavos)
    }

    @Test
    fun aFeesCategoryAlreadyThereIsUsedAndARefusedMoveStoresNothing() = runBlocking {
        payday()
        val mine = db.categoryDao().insert(CategoryEntity(name = "fees", kind = CategoryKind.EXPENSE, iconKey = "other", sortOrder = 3))
        ledger.addWithFee(transfer(1_000), 1_500, "a fee", now)
        val fee = db.transactionDao().observeBetween(day, day).first().single { it.purpose == TxPurpose.EXPENSE }
        assertEquals("the owner's own category, whatever its capitals", mine, fee.categoryId)
        assertEquals(1, db.categoryDao().observeAll(CategoryKind.EXPENSE).first().size)

        // A move the ledger refuses takes its fee with it, and so does money that leaves no wallet.
        val before = db.transactionDao().count()
        val sameWallet = runCatching { ledger.addWithFee(transfer(1_000, from = cash, to = cash), 1_500, "a fee", now) }.exceptionOrNull()
        assertTrue("$sameWallet", sameWallet is IllegalArgumentException)
        val noWallet = runCatching { ledger.addWithFee(baonRow("500", into = cash, from = null), 1_500, "a fee", now) }.exceptionOrNull()
        assertTrue("$noWallet", noWallet is IllegalArgumentException)
        assertEquals(before, db.transactionDao().count())
    }

    @Test
    fun aNewFeesCategoryGoesAfterTheOwnersOthers() = runBlocking {
        db.categoryDao().insert(CategoryEntity(name = "Food", kind = CategoryKind.EXPENSE, iconKey = "food", sortOrder = 0))
        db.categoryDao().insert(CategoryEntity(name = "Other", kind = CategoryKind.EXPENSE, iconKey = "other", sortOrder = 9))
        payday()
        ledger.addWithFee(transfer(1_000), 1_500, "a fee", now)
        assertEquals(listOf("Food", "Other", "Fees"), db.categoryDao().observeActive(CategoryKind.EXPENSE).first().map { it.name })
    }

    @Test
    fun billsOfADifferentAmountEachMonthAreSavedTogetherAndKnownAgainFromAScreenshot() = runBlocking {
        val form = LoanForm(
            who = "SPayLater", startDate = day, plan = LoanPlan.EACH_MONTH, dueDate = LocalDate.of(2026, 12, 15),
            monthsText = "3", monthAmountTexts = listOf("4100", "2000", "900"),
        )
        assertTrue(LoanFormLogic.problems(form).isEmpty())
        val ids = ledger.addBills(MonthlyBills.bills(form, now), platform = "SPayLater", now = now)

        val bills = db.loanDao().observeAllWithPaid().first().map { it.loan }.sortedBy { it.dueDate }
        assertEquals(ids, bills.map { it.id })
        assertEquals(
            listOf("SPayLater bill due Dec 15" to 410_000L, "SPayLater bill due Jan 15" to 200_000L, "SPayLater bill due Feb 15" to 90_000L),
            bills.map { it.counterparty to it.totalPayableCentavos },
        )
        assertNotNull(bills.first().groupId)
        assertEquals("one card on Utang", 1, bills.map { it.groupId }.distinct().size)
        assertEquals(listOf("SPayLater"), db.loanGroupDao().observeAll().first().map { it.name })
        assertEquals("no money moves when a bill is added", 0, db.transactionDao().count())

        // The same months read from SPayLater's screen later are the bills already there, not new ones.
        val screen = """{"kind":"bill","app":"Shopee","schedule":[{"date":"15 Dec 2026","amount":4100},{"date":"15 Jan 2027","amount":2000},{"date":"15 Feb 2027","amount":900}]}"""
        val read = ScreenshotPlans.plan(screen, day, emptyList(), emptyList(), emptyList(), db.loanDao().observeOpen().first(), receiptFile = null)
        assertTrue(read.words, read.offers.isEmpty())
        assertEquals("These bills are already in Fitaka.", read.words)
    }
}
