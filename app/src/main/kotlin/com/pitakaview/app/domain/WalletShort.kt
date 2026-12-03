package com.pitakaview.app.domain

/**
 * A change made by hand would have taken a wallet below zero, lower than it was (the owner, 2026-12-03: "dont allow
 * negative on wallet i might misclick it or mistake"). Nothing was stored (LedgerRepository refuses before it writes).
 *
 * [hasCentavos] is what the wallet holds for this entry: what it holds now, with the entry being changed or deleted
 * taken back out of it. [needsCentavos] is what the entry takes out of it, a fee included; 0 or less when the change
 * only takes away money that had come in (an income lowered or deleted). [shortCentavos] is how far below zero the
 * wallet would have been left.
 */
class WalletShortException(
    val walletName: String,
    val hasCentavos: Long,
    val needsCentavos: Long,
    val shortCentavos: Long,
) : IllegalArgumentException("$walletName would be left ${Peso.format(shortCentavos)} below zero")

/**
 * The words of the pop-up that says so (the owner's pick: it only tells, with OK; another wallet is then picked on
 * the form). Here so tests can hold them.
 */
object WalletShortText {
    const val OK = "OK"
    const val CHOOSE_ANOTHER = "Choose another wallet."
    const val PAY_BACK_FIRST = "Change or delete what was paid from it first."

    /** Whether the entry itself takes money out of the wallet (the usual case), not only takes back money that came in. */
    private fun takesOut(short: WalletShortException) = short.needsCentavos > 0

    fun title(short: WalletShortException): String =
        if (takesOut(short)) "Not enough in ${short.walletName}" else "${short.walletName} would go below zero"

    fun lines(short: WalletShortException): List<String> = if (takesOut(short)) {
        listOf(
            if (short.hasCentavos > 0) "${short.walletName} has ${Peso.format(short.hasCentavos)}." else "${short.walletName} has nothing left.",
            "This needs ${Peso.format(short.needsCentavos)}.",
            CHOOSE_ANOTHER,
        )
    } else {
        listOf(
            "Money that came into it has already been used: it would be left ${Peso.format(short.shortCentavos)} short.",
            PAY_BACK_FIRST,
        )
    }
}
