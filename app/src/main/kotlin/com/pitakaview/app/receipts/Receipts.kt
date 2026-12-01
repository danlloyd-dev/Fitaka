package com.pitakaview.app.receipts

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.data.db.entity.ReceiptEntity
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext

/** What a picture belongs to: an entry (spending, income, a loan payment...) or a loan itself. */
sealed interface ReceiptOwner {
    data class Entry(val id: Long) : ReceiptOwner
    data class Loan(val id: Long) : ReceiptOwner
}

/** Turning a picture into what is kept: a JPEG no bigger than needed to read a receipt again. */
object Pictures {
    /** Longest side kept: a phone screenshot stays readable, and is about a tenth of its size. */
    const val LONGEST_SIDE = 1600
    const val QUALITY = 85

    /**
     * Previews are decoded one at a time: a form or a chat with several pictures never holds several full decodes
     * in memory at once. (Found when the JVM test renderer, which aborts on two decodes at a time, drew a row of them.)
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val decoding: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    /** Width the parts of a screenshot are read at: a phone screen's own width, about, so small print stays sharp. */
    const val READ_WIDTH = 1080

    /** Parts a screenshot is cut into at most; a longer one gets taller parts. */
    const val MAX_PARTS = 4

    /** Each part is this many times as tall as it is wide: close to square, which picture readers see best. */
    private const val PART_SHAPE = 1.3f

    /** How much of a part's height the next one repeats, so a line cut at a seam is whole in one of them. */
    private const val OVERLAP = 0.12f

    /**
     * [bytes] for reading, as JPEG parts from top to bottom: one for a screen no taller than a part, otherwise
     * overlapping parts (at most [MAX_PARTS]) of a tall screenshot, such as a loan's whole payment schedule, each at
     * [READ_WIDTH] at most. One picture squeezed to fit loses the small print and the lower rows; parts keep them.
     * Null when Android cannot read it as a picture.
     */
    fun parts(bytes: ByteArray): List<ByteArray>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= READ_WIDTH) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = minOf(1f, READ_WIDTH.toFloat() / decoded.width)
        val page = if (scale < 1f) {
            Bitmap.createScaledBitmap(decoded, READ_WIDTH, (decoded.height * scale).roundToInt().coerceAtLeast(1), true).also { if (it !== decoded) decoded.recycle() }
        } else decoded
        val w = page.width
        val h = page.height
        var partHeight = (w * PART_SHAPE).roundToInt()
        if (h <= partHeight * 1.15f) return listOf(jpeg(page)).also { page.recycle() }
        // How many parts the screen needs at that shape; past the cap, the parts grow taller instead.
        var step = (partHeight * (1 - OVERLAP)).roundToInt()
        var count = ((h - partHeight + step - 1) / step) + 1
        if (count > MAX_PARTS) {
            count = MAX_PARTS
            partHeight = (h / (count - (count - 1) * OVERLAP)).roundToInt() + 1
            step = (partHeight * (1 - OVERLAP)).roundToInt()
        }
        val out = (0 until count).map { i ->
            // The last part ends at the bottom of the screen.
            val top = if (i == count - 1) (h - partHeight).coerceAtLeast(0) else i * step
            val part = Bitmap.createBitmap(page, 0, top, w, minOf(partHeight, h - top))
            jpeg(part).also { if (part !== page) part.recycle() }
        }
        page.recycle()
        return out
    }

    private fun jpeg(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
        out.toByteArray()
    }

    /** [bytes] as a JPEG at most [LONGEST_SIDE] on its longest side, or null when Android cannot read it as a picture. */
    fun shrink(bytes: ByteArray): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longest / (sample * 2) >= LONGEST_SIDE) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = LONGEST_SIDE.toFloat() / maxOf(decoded.width, decoded.height)
        val sized = if (scale < 1f) Bitmap.createScaledBitmap(decoded, (decoded.width * scale).roundToInt().coerceAtLeast(1), (decoded.height * scale).roundToInt().coerceAtLeast(1), true) else decoded
        return ByteArrayOutputStream().use { out ->
            sized.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
            out.toByteArray()
        }
    }

    /** [file] made small enough to draw at about [side] pixels, or null when it is missing or not a picture. */
    fun preview(file: File, side: Int): Bitmap? {
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= side) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}

/**
 * The pictures folder (app storage, which no other app can read). The owner chose to keep pictures out of every
 * backup (2026-11-30): Android's backup rules list only the database and settings, and the backup file is the
 * database alone. A picture added on a form waits in [pendingDir] until the form is saved.
 */
class ReceiptFiles(private val dir: File, private val pendingDir: File) {
    fun file(name: String): File = File(dir, name)

    /** Makes [bytes] smaller and puts them aside for a form that is not saved yet; null when it is not a picture. */
    suspend fun stage(bytes: ByteArray): File? = withContext(Dispatchers.IO) {
        val jpeg = Pictures.shrink(bytes) ?: return@withContext null
        pendingDir.mkdirs()
        File(pendingDir, UUID.randomUUID().toString() + ".jpg").apply { writeBytes(jpeg) }
    }

    /** Moves a staged picture in for good under its own name. */
    suspend fun keep(staged: File): String = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val target = File(dir, staged.name)
        if (!staged.renameTo(target)) {
            staged.copyTo(target, overwrite = true)
            staged.delete()
        }
        target.name
    }

    suspend fun delete(name: String) = withContext(Dispatchers.IO) { File(dir, name).delete() }

    fun names(): Set<String> = dir.list()?.toSet().orEmpty()

    /** Staged pictures of forms left without saving, a day old or more. */
    fun clearOldPending(now: Instant) {
        pendingDir.listFiles()?.filter { now.toEpochMilli() - it.lastModified() > Duration.ofDays(1).toMillis() }?.forEach { it.delete() }
    }
}

/** The pictures kept with entries and loans: the rows in the database and the files they name. */
class Receipts(private val db: FitakaDatabase, val files: ReceiptFiles, private val now: () -> Instant = Instant::now) {
    private val dao get() = db.receiptDao()

    suspend fun of(owner: ReceiptOwner): List<ReceiptEntity> = when (owner) {
        is ReceiptOwner.Entry -> dao.forTransaction(owner.id)
        is ReceiptOwner.Loan -> dao.forLoan(owner.id)
    }

    /**
     * Keeps the [added] staged pictures with [owner] and lets go of [removed] ones. Each new row is written before
     * its file moves in, so a picture is never in the folder without a row (the [sweep] would take it).
     */
    suspend fun commit(owner: ReceiptOwner, added: List<File>, removed: List<ReceiptEntity>) {
        for (file in added) {
            if (!file.exists()) continue
            dao.insert(
                ReceiptEntity(
                    transactionId = (owner as? ReceiptOwner.Entry)?.id,
                    loanId = (owner as? ReceiptOwner.Loan)?.id,
                    fileName = file.name,
                    addedAt = now(),
                ),
            )
            files.keep(file)
        }
        for (row in removed) {
            dao.delete(row)
            files.delete(row.fileName)
        }
    }

    /** After an entry or loan is deleted (its rows went with it): the files it had (LedgerRepository.delete says which). */
    suspend fun deleteFiles(names: List<String>) = names.forEach { files.delete(it) }

    /**
     * Pictures that belong to nothing any more (an import taken back out, a restore of an older backup) are deleted;
     * old unsaved ones too. One query and one folder listing, once when the app starts.
     */
    suspend fun sweep() = withContext(Dispatchers.IO) {
        // The folder is listed BEFORE the rows are read. A picture saved in between either is not in the listing yet,
        // or its row (written before its file moves in, see commit) is already there: it is never taken for an orphan.
        val present = files.names()
        val used = dao.allFileNames().toSet()
        present.filter { it !in used }.forEach { files.delete(it) }
        files.clearOldPending(now())
    }
}
