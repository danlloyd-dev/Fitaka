package com.pitakaview.app.receipts

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.data.db.FitakaDatabase_Impl
import com.pitakaview.app.data.db.entity.CategoryEntity
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.data.db.entity.TransactionEntity
import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.data.repo.LedgerRepository
import com.pitakaview.app.domain.CategoryKind
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.domain.WalletType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate

/** A picture in Android's PNG format, drawn on the spot (Robolectric draws for real in NATIVE mode). */
object TestPictures {
    fun png(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(250, 200, 80)) }
        return ByteArrayOutputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it); it.toByteArray() }
    }
}

/** Pictures with entries and loans: made smaller, kept with what they belong to, and gone when it goes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReceiptsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val now = Instant.parse("2026-11-30T02:00:00Z")
    private val db: FitakaDatabase = Room.inMemoryDatabaseBuilder { FitakaDatabase_Impl() }
        .setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
    private val ledger = LedgerRepository(db)
    private val dir get() = tmp.root.resolve("receipts")
    private val receipts by lazy { Receipts(db, ReceiptFiles(dir, tmp.root.resolve("pending")), now = { now }) }

    @After
    fun close() = db.close()

    private fun entry(): Long = runBlocking {
        val cash = db.walletDao().insert(WalletEntity(name = "Cash", type = WalletType.CASH, createdAt = now))
        val food = db.categoryDao().insert(CategoryEntity(name = "Food", kind = CategoryKind.EXPENSE, iconKey = "food"))
        // Put straight into the table: the ledger's own door refuses an entry by hand that takes a wallet below zero (2026-12-03).
        db.transactionDao().insert(TransactionEntity(purpose = TxPurpose.EXPENSE, amountCentavos = 15_000, occurredOn = LocalDate.of(2026, 11, 30), fromWalletId = cash, categoryId = food, createdAt = now))
    }

    @Test
    fun aBigScreenshotIsKeptAsASmallerJpeg() = runBlocking {
        val png = TestPictures.png(1268, 2756)
        val staged = receipts.files.stage(png)!!
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(staged.path, bounds)
        assertEquals("the longest side is cut to 1600", 1600, bounds.outHeight)
        assertEquals(736, bounds.outWidth)
        assertEquals("image/jpeg", bounds.outMimeType)
        assertNull("not a picture", receipts.files.stage("hello".toByteArray()))
    }

    @Test
    fun aPictureIsKeptWithItsEntryAndGoesWhenTheEntryGoes() = runBlocking {
        val id = entry()
        val staged = receipts.files.stage(TestPictures.png(400, 300))!!
        receipts.commit(ReceiptOwner.Entry(id), added = listOf(staged), removed = emptyList())
        val row = receipts.of(ReceiptOwner.Entry(id)).single()
        assertTrue(receipts.files.file(row.fileName).exists())
        assertFalse("moved in, not copied", staged.exists())

        // Deleting the entry: the row goes with it (cascade) and the form deletes the file.
        val pictures = ledger.delete(db.transactionDao().get(id)!!)
        assertEquals("the ledger says which pictures went with the entry", listOf(row.fileName), pictures)
        receipts.deleteFiles(pictures)
        assertEquals(emptyList<String>(), db.receiptDao().allFileNames())
        assertFalse(receipts.files.file(row.fileName).exists())
    }

    @Test
    fun removingAPictureKeepsTheOthersAndALoanHasItsOwn() = runBlocking {
        val loan = db.loanDao().insert(
            LoanEntity(direction = LoanDirection.I_OWE, counterparty = "Lender", principalCentavos = 100_000, totalPayableCentavos = 100_000, startDate = LocalDate.of(2026, 11, 1), createdAt = now),
        )
        val a = receipts.files.stage(TestPictures.png(200, 200))!!
        val b = receipts.files.stage(TestPictures.png(200, 200))!!
        receipts.commit(ReceiptOwner.Loan(loan), listOf(a, b), emptyList())
        val rows = receipts.of(ReceiptOwner.Loan(loan))
        assertEquals(2, rows.size)
        receipts.commit(ReceiptOwner.Loan(loan), emptyList(), removed = listOf(rows.first()))
        assertEquals(listOf(rows.last().id), receipts.of(ReceiptOwner.Loan(loan)).map { it.id })
        assertFalse(receipts.files.file(rows.first().fileName).exists())
        assertTrue(receipts.files.file(rows.last().fileName).exists())
    }

    @Test
    fun theSweepDeletesPicturesThatBelongToNothingAndKeepsTheRest() = runBlocking {
        val id = entry()
        receipts.commit(ReceiptOwner.Entry(id), listOf(receipts.files.stage(TestPictures.png(100, 100))!!), emptyList())
        val kept = receipts.of(ReceiptOwner.Entry(id)).single().fileName
        // A file with no row: what an import taken back out, or an older backup restored, leaves behind.
        dir.resolve("left-behind.jpg").writeBytes(TestPictures.png(10, 10))
        receipts.sweep()
        assertEquals(setOf(kept), receipts.files.names())
    }
}
