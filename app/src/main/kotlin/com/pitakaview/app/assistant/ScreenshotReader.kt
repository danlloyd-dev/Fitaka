package com.pitakaview.app.assistant

import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.domain.CategoryKind
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.flow.first

/**
 * Reads a screenshot with the model on the phone and turns what it copied into what to offer (ScreenshotPlans).
 * [picture] is the shrunk copy staged for the entry (a JPEG of at most 1600 px), so the model reads a small
 * picture, and the same file is offered as the entry's receipt.
 */
class ScreenshotReader(
    private val brain: () -> Brain,
    private val db: FitakaDatabase,
    private val today: () -> LocalDate,
) {
    suspend fun read(picture: File): ScreenshotResult {
        val day = today()
        val json = brain().readImage(ScreenshotPlans.SYSTEM, picture.readBytes(), ScreenshotPlans.prompt(day), ScreenshotPlans.SCHEMA)
        return ScreenshotPlans.plan(
            json, day,
            wallets = db.walletDao().observeActiveWithBalance().first().map { it.wallet },
            expense = db.categoryDao().observeActive(CategoryKind.EXPENSE).first(),
            income = db.categoryDao().observeActive(CategoryKind.INCOME).first(),
            openLoans = db.loanDao().observeOpen().first(),
            receiptFile = picture.path,
        )
    }
}
