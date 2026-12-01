package com.pitakaview.app.data.db.entity

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import java.time.Instant

/**
 * A platform or lender several loans belong to ("GLoan"), picked on each loan's form (owner, 2026-12-01: "group
 * the same platform utang", "Pick a group per loan"). Utang shows its loans under one card in [color].
 *
 * Loans point here by `LoanEntity.groupId`, with no foreign key on purpose: adding one to `loans` would make
 * Room's upgrade rebuild that table, which payments and pictures point at. LedgerRepository keeps the link
 * whole instead: a group no loan points at is removed in the same step that left it empty. Since layout 4.
 */
@Entity(tableName = "loan_groups", indices = [Index(value = ["name"], unique = true)])
data class LoanGroupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** As first typed ("GLoan"); a name typed again in other capitals, or with spaces around it, is the same group. */
    val name: String,
    /** The card's colour: a [com.pitakaview.app.domain.GroupColor] name. */
    val color: String,
    val createdAt: Instant,
)
