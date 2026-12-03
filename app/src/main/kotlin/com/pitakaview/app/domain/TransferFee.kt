package com.pitakaview.app.domain

/**
 * A fee charged for moving money between two of the owner's wallets (the owner, 2026-12-03: "on transfer from
 * another wallet sometimes theres a transfer fee/charge"). The owner's picks: it comes out of the wallet the money
 * leaves, on top of the amount moved, and is its own spending entry under a Fees category, so it shows in Gastos
 * and in the month's money out. Offered when a transfer, or baon moved between two wallets, is added.
 */
object TransferFee {
    /** The spending category every fee is filed under; added the first time a fee is saved (LedgerRepository.addWithFee). */
    const val CATEGORY = "Fees"

    /** That category's drawn icon: the one Bills wears. */
    const val CATEGORY_ICON = "bills"

    const val LABEL = "Transfer fee"
    const val NOT_AN_AMOUNT = "Type an amount, like 15"

    /** What a fee box holds, in centavos: 0 when it is empty, null when what was typed is not an amount. */
    fun centavos(text: String): Long? = if (text.isBlank()) 0 else Peso.parse(text)

    /** The fee entry's note: which move it was charged for. */
    fun note(fromWallet: String, toWallet: String): String = "Transfer fee, $fromWallet to $toWallet"

    /** Under the fee box. [fromWallet]: the name of the wallet that pays it, when one is picked. */
    fun hint(fromWallet: String?): String =
        "Optional. It comes out of ${fromWallet ?: "the wallet the money leaves"}, on top of the amount, and is saved as spending under $CATEGORY."
}
