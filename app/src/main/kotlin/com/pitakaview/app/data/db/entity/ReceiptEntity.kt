package com.pitakaview.app.data.db.entity

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import java.time.Instant

/**
 * A picture kept with an entry or with a loan (the owner's ask, 2026-11-30): a receipt, a payment screenshot, a loan
 * contract. Exactly one of [transactionId] and [loanId] is set, and the row goes when what it belongs to goes.
 *
 * The picture itself is the file [fileName] in the app's own storage (ReceiptFiles). The owner chose to keep pictures
 * out of every backup, so after a restore or on a new phone a row can point at a file that is not there; the screens
 * say so rather than fail.
 */
@Entity(
    tableName = "receipts",
    foreignKeys = [
        ForeignKey(entity = TransactionEntity::class, parentColumns = ["id"], childColumns = ["transactionId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = LoanEntity::class, parentColumns = ["id"], childColumns = ["loanId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("transactionId"), Index("loanId")],
)
data class ReceiptEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val transactionId: Long? = null,
    val loanId: Long? = null,
    val fileName: String,
    val addedAt: Instant,
)
