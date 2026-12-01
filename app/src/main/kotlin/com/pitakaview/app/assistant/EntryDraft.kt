package com.pitakaview.app.assistant

import com.pitakaview.app.domain.EntryKind
import kotlinx.serialization.Serializable

/**
 * An entry the assistant filled in from a sentence ("150 jeep from GCash"). It is never saved by
 * itself: it opens the ordinary entry form with these parts filled in, and only the owner's Save
 * stores it. Any part may be missing; the form then asks for it as it always does.
 */
@Serializable
data class EntryDraft(
    val kind: EntryKind = EntryKind.EXPENSE,
    val amountCentavos: Long? = null,
    val categoryId: Long? = null,
    val fromWalletId: Long? = null,
    val toWalletId: Long? = null,
    val note: String = "",
    /** Epoch day; null for today. */
    val dateEpochDay: Long? = null,
    /** A picture waiting to be kept with the entry when it is saved (the screenshot it was read from). */
    val receiptFile: String? = null,
    /** The chat card this draft came from, so the card can say it was saved. */
    val offerId: String? = null,
)
