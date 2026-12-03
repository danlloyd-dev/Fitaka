package com.pitakaview.app.ui.components

import androidx.compose.runtime.Composable
import com.pitakaview.app.domain.WalletShortException
import com.pitakaview.app.domain.WalletShortText

/**
 * Says that the entry was not saved because its wallet does not hold enough (owner, 2026-12-03: "if the wallet is
 * less than the transaction add an info modal to choose another wallet since it has less balance"). It only tells:
 * the owner then picks another wallet, or another amount, on the form behind it. Nothing is shown for null.
 */
@Composable
fun WalletShortDialog(short: WalletShortException?, onDismiss: () -> Unit) {
    if (short == null) return
    FitakaInfoDialog(WalletShortText.title(short), WalletShortText.lines(short), onDismiss, okLabel = WalletShortText.OK)
}
