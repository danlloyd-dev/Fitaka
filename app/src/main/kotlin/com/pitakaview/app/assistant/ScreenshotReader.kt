package com.pitakaview.app.assistant

import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.domain.CategoryKind
import com.pitakaview.app.receipts.Pictures
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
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
        val first = brain().readImage(ScreenshotPlans.SYSTEM, parts, ScreenshotPlans.prompt(day, parts.size), ScreenshotPlans.schema(names))
        // A loan or a bill read without a key value it shows somewhere: one more look for just those (owner, 2026-12-01:
        // "wrong or missing values"). Only when something key is missing, so most screens still take one call. If the
        // second look fails, what the first one read is kept and the reason is said.
        val missing = ScreenshotPlans.missing(first, day)
        var lookAgainProblem: String? = null
        val json = if (missing.isEmpty()) first else {
            try {
                ScreenshotPlans.merge(first, brain().readImage(ScreenshotPlans.SYSTEM, parts, ScreenshotPlans.lookAgainPrompt(missing, parts.size), ScreenshotPlans.lookAgainSchema(missing)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lookAgainProblem = "A second look for what was missing did not work: ${e.message ?: e.javaClass.simpleName}"
                first
            }
        }
        val result = ScreenshotPlans.plan(
            json, day,
            wallets = db.walletDao().observeActiveWithBalance().first().map { it.wallet },
            expense = expense,
            income = income,
            openLoans = db.loanDao().observeOpen().first(),
            receiptFile = picture.path,
        )
        return lookAgainProblem?.let { result.copy(notes = result.notes + it) } ?: result
    }
}
