package com.pitakaview.app.assistant

import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.domain.CategoryKind
import com.pitakaview.app.receipts.Pictures
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Reads a screenshot with the model and turns what it copied into what to offer (ScreenshotPlans).
 *
 * The model reads the screenshot as the owner took it, at about a phone screen's width and cut into overlapping
 * parts when it is tall (Pictures.parts), so small print and the last rows of a long loan schedule are not lost to
 * squeezing. [picture] is the smaller copy kept with the entry (at most 1600 px), offered as its receipt; it is
 * what is read when the original is not at hand.
 */
class ScreenshotReader(
    private val brain: () -> Brain,
    private val db: FitakaDatabase,
    private val today: () -> LocalDate,
) {
    suspend fun read(picture: File, original: ByteArray? = null): ScreenshotResult {
        val day = today()
        val expense = db.categoryDao().observeActive(CategoryKind.EXPENSE).first()
        val income = db.categoryDao().observeActive(CategoryKind.INCOME).first()
        val parts = withContext(Dispatchers.Default) { original?.let { Pictures.parts(it) } } ?: listOf(withContext(Dispatchers.IO) { picture.readBytes() })
        val names = (expense + income).map { it.name }.distinct()
        val json = brain().readImage(ScreenshotPlans.SYSTEM, parts, ScreenshotPlans.prompt(day, parts.size), ScreenshotPlans.schema(names))
        return ScreenshotPlans.plan(
            json, day,
            wallets = db.walletDao().observeActiveWithBalance().first().map { it.wallet },
            expense = expense,
            income = income,
            openLoans = db.loanDao().observeOpen().first(),
            receiptFile = picture.path,
        )
    }
}
