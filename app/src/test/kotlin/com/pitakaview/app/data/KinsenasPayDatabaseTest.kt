package com.pitakaview.app.data

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.data.db.FitakaDatabase_Impl
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.data.repo.KINSENAS_NOTE
import com.pitakaview.app.data.repo.LedgerRepository
import com.pitakaview.app.domain.KinsenasItem
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.domain.WalletType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/** "Pay all" for a kinsenas in the real queries: one payment per loan, from one wallet, filed under the payday. */
class KinsenasPayDatabaseTest {
    private lateinit var db: FitakaDatabase
    private lateinit var ledger: LedgerRepository
    private val now = Instant.parse("2026-12-01T08:00:00Z")
    private val today = LocalDate.of(2026, 12, 1)
    private val payday = LocalDate.of(2026, 12, 15)

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder { FitakaDatabase_Impl() }.setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        ledger = LedgerRepository(db)
    }

    @After
    fun close() = db.close()

    private suspend fun loan(name: String) = db.loanDao().insert(
        LoanEntity(
            direction = LoanDirection.I_OWE, counterparty = name, principalCentavos = 1_200_000, totalPayableCentavos = 1_200_000,
            startDate = LocalDate.of(2026, 11, 1), dueDate = LocalDate.of(2026, 12, 10), installmentCentavos = 300_000, dueDayOfMonth = 10,
            createdAt = now,
        ),
    )

    @Test
    fun payAllMakesOnePaymentPerLoanFromOneWalletFiledUnderThePayday() = runTest {
        val gcash = db.walletDao().insert(WalletEntity(name = "GCash", type = WalletType.E_WALLET, openingBalanceCentavos = 2_000_000, createdAt = now))
        val a = loan("GLoan")
        val b = loan("Tala")
        val ids = ledger.payKinsenas(
            listOf(KinsenasItem(a, "GLoan", 600_000, LocalDate.of(2026, 12, 10), 2), KinsenasItem(b, "Tala", 300_000, LocalDate.of(2026, 12, 10), 1)),
            gcash, today, payday, now,
        )
        assertEquals(2, ids.size)
        val rows = ids.map { db.transactionDao().get(it)!! }
        assertTrue(rows.all { it.purpose == TxPurpose.LOAN_PAYMENT && it.fromWalletId == gcash && it.occurredOn == today && it.kinsenasDay == payday && it.note == KINSENAS_NOTE })
        assertEquals(listOf(600_000L, 300_000L), rows.map { it.amountCentavos })
        assertEquals("paid on each loan", listOf(600_000L, 300_000L), listOf(a, b).map { db.loanDao().observeWithPaid(it).first()!!.paidCentavos })
        assertEquals("GCash less both", 1_100_000L, db.walletDao().observeActiveWithBalance().first().single().balanceCentavos)
        val paid = db.transactionDao().observeKinsenasPaid(since = today).first()
        assertEquals(listOf(payday to 900_000L), paid.map { it.day to it.centavos })
        assertEquals("a pay before [since] is not read", emptyList<Any>(), db.transactionDao().observeKinsenasPaid(since = payday.plusDays(1)).first())
    }
}
