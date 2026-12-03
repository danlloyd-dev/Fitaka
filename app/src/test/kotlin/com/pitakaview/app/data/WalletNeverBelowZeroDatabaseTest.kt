package com.pitakaview.app.data

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.data.db.FitakaDatabase_Impl
import com.pitakaview.app.data.db.entity.BaonEntity
import com.pitakaview.app.data.db.entity.CategoryEntity
import com.pitakaview.app.data.db.entity.ImportBatchEntity
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.data.db.entity.SavingsGoalEntity
import com.pitakaview.app.data.db.entity.TransactionEntity
import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.data.repo.LedgerRepository
import com.pitakaview.app.domain.BaonDirection
import com.pitakaview.app.domain.BaonPeriod
import com.pitakaview.app.domain.CategoryKind
import com.pitakaview.app.domain.ImportSource
import com.pitakaview.app.domain.KinsenasItem
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.LoanForm
import com.pitakaview.app.domain.LoanFormLogic
import com.pitakaview.app.domain.MoveForm
import com.pitakaview.app.domain.MoveFormLogic
import com.pitakaview.app.domain.MoveTarget
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.domain.WalletShortException
import com.pitakaview.app.domain.WalletType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/**
 * No entry made by hand takes a wallet below zero (the owner, 2026-12-03: "dont allow negative on wallet i might
 * misclick it or mistake"), against real SQL. Cash starts with ₱500.00; MariBank with ₱10,000.00. A statement brought
 * in is not held to it (the owner's pick).
 */
class WalletNeverBelowZeroDatabaseTest {
    private lateinit var db: FitakaDatabase
    private lateinit var ledger: LedgerRepository
    private val now = Instant.parse("2026-12-03T04:00:00Z")
    private val day = LocalDate.of(2026, 12, 3)
    private var cash = 0L
    private var bank = 0L
    private var food = 0L
    private var salary = 0L

    @Before
    fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder { FitakaDatabase_Impl() }
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        ledger = LedgerRepository(db)
        cash = db.walletDao().insert(WalletEntity(name = "Cash", type = WalletType.CASH, openingBalanceCentavos = 50_000, createdAt = now))
        bank = db.walletDao().insert(WalletEntity(name = "MariBank", type = WalletType.BANK, openingBalanceCentavos = 1_000_000, createdAt = now))
        food = db.categoryDao().insert(CategoryEntity(name = "Food", kind = CategoryKind.EXPENSE, iconKey = "food"))
        salary = db.categoryDao().insert(CategoryEntity(name = "Salary", kind = CategoryKind.INCOME, iconKey = "salary"))
    }

    @After
    fun close() = db.close()

    private suspend fun balances() = db.walletDao().observeAllWithBalance().first().associate { it.wallet.name to it.balanceCentavos }
    private val untouched = mapOf("Cash" to 50_000L, "MariBank" to 1_000_000L)

    private fun spend(pesos: Long, from: Long = cash) =
        TransactionEntity(purpose = TxPurpose.EXPENSE, amountCentavos = pesos * 100, occurredOn = day, fromWalletId = from, categoryId = food, createdAt = now)

    private fun income(pesos: Long, into: Long = cash) =
        TransactionEntity(purpose = TxPurpose.INCOME, amountCentavos = pesos * 100, occurredOn = day, toWalletId = into, categoryId = salary, createdAt = now)

    private fun transfer(pesos: Long, from: Long, to: Long) =
        TransactionEntity(purpose = TxPurpose.TRANSFER, amountCentavos = pesos * 100, occurredOn = day, fromWalletId = from, toWalletId = to, createdAt = now)

    /** The refusal [write] met, or a failed test when it was let through. */
    private suspend fun refused(write: suspend () -> Unit): WalletShortException {
        val thrown = runCatching { write() }.exceptionOrNull()
        assertTrue("refused with a wallet that is short: $thrown", thrown is WalletShortException)
        return thrown as WalletShortException
    }

    private fun WalletShortException.facts() = listOf(walletName, hasCentavos, needsCentavos, shortCentavos)

    @Test
    fun spendingMoreThanTheWalletHoldsIsRefusedAndAllOfItIsAllowed() = runBlocking {
        val short = refused { ledger.add(spend(501)) }
        assertEquals(listOf("Cash", 50_000L, 50_100L, 100L), short.facts())
        assertEquals("nothing was stored", 0, db.transactionDao().count())
        assertEquals(untouched, balances())

        ledger.add(spend(500))
        assertEquals("down to nothing is not below zero", 0L, balances().getValue("Cash"))
        assertEquals(listOf("Cash", 0L, 100L, 100L), refused { ledger.add(spend(1)) }.facts())
    }

    @Test
    fun everyKindOfMoneyOutByHandIsHeldToIt() = runBlocking {
        // A transfer, and its fee on top: the wallet must hold the two together.
        refused { ledger.add(transfer(600, from = cash, to = bank)) }
        val withFee = refused { ledger.addWithFee(transfer(500, from = cash, to = bank), 1_500, "a fee", now) }
        assertEquals(listOf("Cash", 50_000L, 51_500L, 1_500L), withFee.facts())
        assertEquals("the refused fee left no Fees category behind", 0, db.categoryDao().observeAll(CategoryKind.EXPENSE).first().count { it.name == "Fees" })

        // Baon given, and baon taken from a wallet that holds less.
        val given = db.baonDao().insert(BaonEntity(name = "Bunso", direction = BaonDirection.GIVE, amountCentavos = 20_000, period = BaonPeriod.DAILY, startDate = day, createdAt = now))
        val mine = db.baonDao().insert(BaonEntity(name = "My baon", direction = BaonDirection.RECEIVE, amountCentavos = 300_000, period = BaonPeriod.WEEKLY, startDate = day, createdAt = now))
        refused { ledger.add(MoveFormLogic.toTransaction(MoveForm("600", cash, day), MoveTarget(TxPurpose.BAON_GIVEN, baonId = given), null, now)) }
        val taken = refused { ledger.add(MoveFormLogic.toTransaction(MoveForm("3000", bank, day, sourceWalletId = cash), MoveTarget(TxPurpose.BAON_RECEIVED, baonId = mine), null, now)) }
        assertEquals("the wallet it is taken from is the one that is short", "Cash", taken.walletName)

        // A loan payment, a whole kinsenas (none of it paid), and money lent.
        val loan = db.loanDao().insert(LoanEntity(direction = LoanDirection.I_OWE, counterparty = "GLoan", principalCentavos = 500_000, totalPayableCentavos = 500_000, startDate = day, createdAt = now))
        val other = db.loanDao().insert(LoanEntity(direction = LoanDirection.I_OWE, counterparty = "Tita Baby", principalCentavos = 500_000, totalPayableCentavos = 500_000, startDate = day, createdAt = now))
        val owe = MoveTarget(TxPurpose.LOAN_PAYMENT, loanId = loan, loanDirection = LoanDirection.I_OWE)
        refused { ledger.add(MoveFormLogic.toTransaction(MoveForm("600", cash, day), owe, null, now)) }
        val items = listOf(KinsenasItem(loan, "GLoan", 30_000, day, 1), KinsenasItem(other, "Tita Baby", 30_000, day, 1))
        val kinsenas = refused { ledger.payKinsenas(items, cash, day, day, now) }
        assertEquals("the two together are more than it holds", listOf("Cash", 50_000L, 60_000L, 10_000L), kinsenas.facts())
        val lent = LoanForm(direction = LoanDirection.OWED_TO_ME, who = "Kuya Jun", amountText = "600", startDate = day, walletId = cash)
        refused { ledger.addLoan(LoanFormLogic.toEntity(lent, null, now)) { LoanFormLogic.startRow(lent, it, now) } }
        assertEquals("the loan that could not be lent was not saved either", 2, db.loanDao().observeAllWithPaid().first().size)

        // Savings moved into the goal's wallet; only set aside inside one wallet, nothing leaves and nothing is asked.
        val kept = db.savingsGoalDao().insert(SavingsGoalEntity(name = "Laptop", walletId = bank, createdAt = now))
        val aside = db.savingsGoalDao().insert(SavingsGoalEntity(name = "Trip", createdAt = now))
        refused { ledger.add(MoveFormLogic.toTransaction(MoveForm("600", cash, day), MoveTarget(TxPurpose.SAVINGS_DEPOSIT, goalId = kept, goalWalletId = bank), null, now)) }

        assertEquals("not one of them was stored", 0, db.transactionDao().count())
        assertEquals(untouched, balances())
        ledger.add(MoveFormLogic.toTransaction(MoveForm("600", cash, day), MoveTarget(TxPurpose.SAVINGS_DEPOSIT, goalId = aside), null, now))
        assertEquals("set aside in the wallet it is in: no balance moved", untouched, balances())
        // And each of them goes through from a wallet that holds it.
        ledger.payKinsenas(items, bank, day, day, now)
        assertEquals(940_000L, balances().getValue("MariBank"))
    }

    @Test
    fun anEntryChangedOrMovedToAnotherWalletIsHeldToItToo() = runBlocking {
        val id = ledger.add(spend(300))
        val stored = requireNotNull(db.transactionDao().get(id))
        // ₱200.00 is left; with this entry taken back the wallet holds ₱500.00 for it.
        val raised = refused { ledger.update(stored.copy(amountCentavos = 60_000)) }
        assertEquals(listOf("Cash", 50_000L, 60_000L, 10_000L), raised.facts())
        ledger.update(stored.copy(amountCentavos = 50_000))
        assertEquals(0L, balances().getValue("Cash"))

        // Moved to a wallet that does not hold it: that wallet is the one named.
        val big = ledger.add(spend(9_000, from = bank))
        val moved = refused { ledger.update(requireNotNull(db.transactionDao().get(big)).copy(fromWalletId = cash)) }
        assertEquals(listOf("Cash", 0L, 900_000L, 900_000L), moved.facts())
        assertEquals(mapOf("Cash" to 0L, "MariBank" to 100_000L), balances())
    }

    @Test
    fun moneyInThatHasBeenUsedCannotBeTakenAwayUntilWhatUsedItIs() = runBlocking {
        val pay = ledger.add(income(2_000))
        val spent = ledger.add(spend(2_300))
        assertEquals(20_000L, balances().getValue("Cash"))
        val stored = requireNotNull(db.transactionDao().get(pay))

        val deleted = refused { ledger.delete(stored) }
        assertEquals("nothing new leaves the wallet: it is the money in that goes", listOf("Cash", -180_000L, 0L, 180_000L), deleted.facts())
        val lowered = refused { ledger.update(stored.copy(amountCentavos = 100_000)) }
        assertEquals(80_000L, lowered.shortCentavos)
        assertEquals(2, db.transactionDao().count())

        // Lowered only as far as the wallet can bear, or with the spending taken back first, it goes.
        ledger.update(stored.copy(amountCentavos = 180_000))
        assertEquals(0L, balances().getValue("Cash"))
        ledger.delete(requireNotNull(db.transactionDao().get(spent)))
        ledger.delete(requireNotNull(db.transactionDao().get(pay)))
        assertEquals(untouched, balances())
    }

    @Test
    fun aStatementBroughtInIsNotHeldToItAndAWalletAlreadyBelowZeroCanOnlyGoUp() = runBlocking {
        // The bank says ₱900.00 left Cash: brought in as it is, though Cash held ₱500.00.
        val batch = ledger.importBatch(ImportBatchEntity(source = ImportSource.CSV, walletId = cash, fileName = "cash.csv", rowCount = 1, importedAt = now)) { id ->
            listOf(spend(900).copy(importBatchId = id, externalRef = "CSV:1"))
        }
        assertEquals(-40_000L, balances().getValue("Cash"))
        val line = db.transactionDao().observeBetween(day, day).first().single()

        // By hand it cannot go lower, by any amount.
        assertEquals(listOf("Cash", -40_000L, 100L, 40_100L), refused { ledger.add(spend(1)) }.facts())
        refused { ledger.update(line.copy(amountCentavos = 95_000)) }
        // What does not lower it is still allowed: its note, a smaller amount, money coming in.
        ledger.update(line.copy(note = "groceries"))
        ledger.update(line.copy(note = "groceries", amountCentavos = 80_000))
        assertEquals(-30_000L, balances().getValue("Cash"))
        ledger.add(income(1_000))
        assertEquals(70_000L, balances().getValue("Cash"))
        ledger.add(spend(700))
        assertEquals(0L, balances().getValue("Cash"))

        // Taking the statement back out is not held to it either.
        ledger.add(income(100))
        ledger.undoImport(batch)
        assertEquals(90_000L, balances().getValue("Cash"))
    }
}
