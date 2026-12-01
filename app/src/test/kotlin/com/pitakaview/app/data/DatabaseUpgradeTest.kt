package com.pitakaview.app.data

import com.pitakaview.app.data.db.FITAKA_DB_IDENTITY_V2
import com.pitakaview.app.data.db.FITAKA_DB_IDENTITY_V3
import com.pitakaview.app.data.db.FITAKA_DB_IDENTITY_V4
import androidx.room3.Room
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.pitakaview.app.data.db.FITAKA_DB_IDENTITY
import com.pitakaview.app.data.db.FITAKA_DB_IDENTITY_V1
import com.pitakaview.app.data.db.FITAKA_DB_VERSION
import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.data.db.FitakaDatabase_Impl
import com.pitakaview.app.domain.LoanDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.LocalDate

/**
 * The upgrade from layout version 1 (every Fitaka from 0.1.0 to 1.1.0, the owner's phone included) to 2.
 *
 * The version 1 database is made exactly as Room made it, from Room's own record of that layout
 * (app/schemas/.../1.json: every table, index and fingerprint), and filled with a loan, a wallet and a
 * payment the way 1.1.0 stored them. Then the app as it is now opens it, through Room's migration, as it
 * will on the owner's phone after the update. Robolectric only for the phone's JSON reader.
 */
@RunWith(RobolectricTestRunner::class)
class DatabaseUpgradeTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val layoutDir = File("schemas/com.pitakaview.app.data.db.FitakaDatabase")

    /** A version 1 database file, as Room 3.0.3 wrote it for 0.1.0 to 1.1.0. */
    private fun versionOneFile(): File = versionFile(1)

    /** A database file of layout [version], as Room wrote it, with the same loan, wallet and payment in it. */
    private fun versionFile(version: Int): File {
        val file = File(tmp.root, "pitakaview-$version.db")
        val layout = JSONObject(File(layoutDir, "$version.json").readText()).getJSONObject("database")
        assertEquals(version, layout.getInt("version"))
        BundledSQLiteDriver().open(file.absolutePath).use { c ->
            val entities = layout.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                c.run(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices")
                for (j in 0 until (indices?.length() ?: 0)) c.run(indices!!.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
            val setup = layout.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) c.run(setup.getString(i))
            c.run("PRAGMA user_version = $version")
            // What 1.1.0 stored: a wallet, a monthly loan from before the app, and one payment from the wallet.
            c.run("INSERT INTO wallets (id, name, type, provider, openingBalanceCentavos, sortOrder, isArchived, createdAt) VALUES (1, 'Cash', 'CASH', 'NONE', 500000, 0, 0, 0)")
            c.run(
                "INSERT INTO loans (id, direction, counterparty, principalCentavos, totalPayableCentavos, startDate, dueDate, " +
                    "installmentCentavos, dueDayOfMonth, note, remind, closedAt, createdAt) VALUES " +
                    "(7, 'I_OWE', 'Tita Baby', 1200000, 1200000, ${LocalDate.of(2026, 6, 1).toEpochDay()}, ${LocalDate.of(2026, 7, 15).toEpochDay()}, " +
                    "100000, 15, 'from June', 1, NULL, 0)",
            )
            c.run(
                "INSERT INTO transactions (id, purpose, amountCentavos, occurredOn, fromWalletId, toWalletId, loanId, createdAt) VALUES " +
                    "(1, 'LOAN_PAYMENT', 100000, ${LocalDate.of(2026, 11, 15).toEpochDay()}, 1, NULL, 7, 0)",
            )
        }
        return file
    }

    private fun SQLiteConnection.run(sql: String) = prepare(sql).use { it.step() }

    private fun SQLiteConnection.text(sql: String) = prepare(sql).use { it.step(); it.getText(0) }

    private fun open(file: File): FitakaDatabase =
        Room.databaseBuilder<FitakaDatabase>(name = file.absolutePath, factory = { FitakaDatabase_Impl() })
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()

    @Test
    fun theVersionOneFileIsWhatTheOwnersPhoneHolds() {
        val file = versionOneFile()
        BundledSQLiteDriver().open(file.absolutePath).use { c ->
            assertEquals(FITAKA_DB_IDENTITY_V1, c.text("SELECT identity_hash FROM room_master_table WHERE id = 42"))
        }
    }

    @Test
    fun aVersionOneDatabaseOpensWithEveryLoanWalletAndEntryKept() = runBlocking {
        val db = open(versionOneFile())
        val loan = db.loanDao().observeWithPaid(7).first()!!
        assertEquals("Tita Baby", loan.loan.counterparty)
        assertEquals(LoanDirection.I_OWE, loan.loan.direction)
        assertEquals(1_200_000L, loan.loan.totalPayableCentavos)
        assertEquals(LocalDate.of(2026, 7, 15), loan.loan.dueDate)
        assertEquals(100_000L, loan.loan.installmentCentavos)
        assertEquals("from June", loan.loan.note)
        assertEquals("nothing was paid before the app on a loan from version 1", 0L, loan.loan.paidBeforeCentavos)
        assertNull("and it is not paid twice a month", loan.loan.secondDueDay)
        assertEquals("paid = the one payment, as before", 100_000L, loan.paidCentavos)
        assertEquals("Cash still 5,000 less the payment", 400_000L, db.walletDao().observeActiveWithBalance().first().single().balanceCentavos)
        db.close()
    }

    /** Version 2 (1.2.0, the version released before pictures): the same loan, and the new receipts table empty. */
    @Test
    fun aVersionTwoDatabaseOpensAtTheNewestVersionWithEverythingKeptAndNoPictures() = runBlocking {
        val file = versionFile(2)
        BundledSQLiteDriver().open(file.absolutePath).use { c ->
            assertEquals(FITAKA_DB_IDENTITY_V2, c.text("SELECT identity_hash FROM room_master_table WHERE id = 42"))
        }
        val db = open(file)
        val loan = db.loanDao().observeWithPaid(7).first()!!
        assertEquals("Tita Baby", loan.loan.counterparty)
        assertEquals(100_000L, loan.paidCentavos)
        assertEquals(emptyList<String>(), db.receiptDao().allFileNames())
        db.close()
        BundledSQLiteDriver().open(file.absolutePath).use { c ->
            assertEquals(FITAKA_DB_VERSION.toString(), c.text("PRAGMA user_version"))
            assertEquals(FITAKA_DB_IDENTITY, c.text("SELECT identity_hash FROM room_master_table WHERE id = 42"))
            assertEquals("ok", c.text("PRAGMA integrity_check"))
        }
    }

    /**
     * Version 3 (1.3.0 and 1.4.0, on the owner's phone): the loan, its payment and a picture kept with the loan all
     * survive the upgrade to 4, and the loan is in no group. The picture is the point: had Room rebuilt `loans` (it
     * does for a new index or foreign key on it), dropping the old table would have taken the loan's pictures with
     * it (receipts are deleted with their loan) or stopped the upgrade (payments may not lose their loan).
     */
    @Test
    fun aVersionThreeDatabaseKeepsEveryLoanPaymentAndPictureAndHasNoGroupsYet() = runBlocking {
        val file = versionFile(3)
        BundledSQLiteDriver().open(file.absolutePath).use { c ->
            assertEquals(FITAKA_DB_IDENTITY_V3, c.text("SELECT identity_hash FROM room_master_table WHERE id = 42"))
            c.run("INSERT INTO receipts (id, transactionId, loanId, fileName, addedAt) VALUES (1, NULL, 7, 'contract.jpg', 0)")
        }
        val db = open(file)
        val loan = db.loanDao().observeWithPaid(7).first()!!
        assertEquals("Tita Baby", loan.loan.counterparty)
        assertEquals("from June", loan.loan.note)
        assertEquals(100_000L, loan.paidCentavos)
        assertNull("a loan from before groups is in none", loan.loan.groupId)
        assertEquals(listOf("contract.jpg"), db.receiptDao().forLoan(7).map { it.fileName })
        assertEquals(emptyList<Any>(), db.loanGroupDao().observeAll().first())
        db.close()
        BundledSQLiteDriver().open(file.absolutePath).use { c ->
            assertEquals(FITAKA_DB_VERSION.toString(), c.text("PRAGMA user_version"))
            assertEquals(FITAKA_DB_IDENTITY, c.text("SELECT identity_hash FROM room_master_table WHERE id = 42"))
            assertEquals("ok", c.text("PRAGMA integrity_check"))
            assertEquals("the payment still points at its loan", "7", c.text("SELECT loanId FROM transactions WHERE id = 1"))
        }
    }

    /**
     * Version 4 (1.5.0 and 1.6.0): every entry, and a picture kept with the payment, survive the upgrade to 5, and no
     * payment is filed under a pay yet. The picture is the point again: had Room rebuilt `transactions` (it does for a new
     * index on it), dropping the old table would have taken the entries' pictures with it.
     */
    @Test
    fun aVersionFourDatabaseKeepsEveryEntryAndItsPictureAndFilesNothingUnderAPay() = runBlocking {
        val file = versionFile(4)
        BundledSQLiteDriver().open(file.absolutePath).use { c ->
            assertEquals(FITAKA_DB_IDENTITY_V4, c.text("SELECT identity_hash FROM room_master_table WHERE id = 42"))
            c.run("INSERT INTO receipts (id, transactionId, loanId, fileName, addedAt) VALUES (1, 1, NULL, 'receipt.jpg', 0)")
        }
        val db = open(file)
        val loan = db.loanDao().observeWithPaid(7).first()!!
        assertEquals("Tita Baby", loan.loan.counterparty)
        assertEquals(100_000L, loan.paidCentavos)
        val payment = db.transactionDao().get(1)!!
        assertEquals(100_000L, payment.amountCentavos)
        assertNull("a payment from before layout 5 is filed under no pay", payment.kinsenasDay)
        assertEquals(listOf("receipt.jpg"), db.receiptDao().allFileNames())
        db.close()
        BundledSQLiteDriver().open(file.absolutePath).use { c ->
            assertEquals(FITAKA_DB_VERSION.toString(), c.text("PRAGMA user_version"))
            assertEquals(FITAKA_DB_IDENTITY, c.text("SELECT identity_hash FROM room_master_table WHERE id = 42"))
            assertEquals("ok", c.text("PRAGMA integrity_check"))
        }
    }

    @Test
    fun afterTheUpgradeTheFileIsTheNewestVersionWithItsFingerprint() = runBlocking {
        val file = versionOneFile()
        open(file).apply { loanDao().observeOpen().first(); close() }
        BundledSQLiteDriver().open(file.absolutePath).use { c ->
            assertEquals(FITAKA_DB_VERSION.toString(), c.text("PRAGMA user_version"))
            assertEquals(FITAKA_DB_IDENTITY, c.text("SELECT identity_hash FROM room_master_table WHERE id = 42"))
            assertEquals("ok", c.text("PRAGMA integrity_check"))
        }
    }
}
