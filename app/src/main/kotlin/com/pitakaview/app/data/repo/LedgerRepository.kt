package com.pitakaview.app.data.repo

import androidx.room3.withWriteTransaction
import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.data.db.entity.CategoryEntity
import com.pitakaview.app.data.db.entity.ImportBatchEntity
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.data.db.entity.LoanGroupEntity
import com.pitakaview.app.data.db.entity.TransactionEntity
import com.pitakaview.app.domain.CategoryKind
import com.pitakaview.app.domain.EntryFormLogic
import com.pitakaview.app.domain.GroupColor
import com.pitakaview.app.domain.KinsenasItem
import com.pitakaview.app.domain.LedgerRules
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.MoveForm
import com.pitakaview.app.domain.MoveFormLogic
import com.pitakaview.app.domain.MoveTarget
import com.pitakaview.app.domain.TransferFee
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.domain.WalletShortException
import com.pitakaview.app.domain.importing.ImportPlanner
import com.pitakaview.app.domain.isOwnMove
import java.time.Instant
import java.time.LocalDate

/**
 * The only write path into the ledger: every row is checked against LedgerRules before it is stored.
 *
 * No entry made by hand may take a wallet below zero (owner, 2026-12-03: "dont allow negative on wallet i might
 * misclick it or mistake"): every write here but a statement's is held to [refuseBelowZero]. A statement brought in
 * or taken back out ([importBatch], [undoImport]) is not, by the owner's pick: its lines are what the bank says
 * happened. Nor is [addAll], which no screen writes by hand through.
 */
class LedgerRepository(private val db: FitakaDatabase) {

    private val transactions = db.transactionDao()

    /**
     * Stores [tx] and returns its id. Throws IllegalArgumentException if the row breaks a ledger rule,
     * [WalletShortException] if it takes more out of a wallet than the wallet holds, or [GoalBelowZeroException] if
     * it takes more out of a savings goal than is in it.
     */
    suspend fun add(tx: TransactionEntity): Long {
        checkValid(tx)
        return db.withWriteTransaction {
            val short = shortWallet(added = listOf(tx))
            // A savings goal's own refusal is said before a wallet's: it is the one its form knows how to explain.
            val id = guardingGoals(listOfNotNull(tx.goalId)) { transactions.insert(tx) }
            if (short != null) throw short
            id
        }
    }

    /** Stores a change to [tx]. The same refusals as [add]. */
    suspend fun update(tx: TransactionEntity) {
        checkValid(tx)
        db.withWriteTransaction {
            // The row as it is stored: what it did to its wallets, and the goal it belonged to. One read by id, on an edit.
            val was = transactions.get(tx.id)
            val short = shortWallet(removed = listOfNotNull(was), added = listOf(tx))
            guardingGoals(listOfNotNull(was?.goalId, tx.goalId)) { transactions.update(tx) }
            if (short != null) throw short
        }
    }

    /**
     * The wallet a change would leave below zero and lower than it is, or null: the rows in [removed] go and the
     * rows in [added] come (an edit is one of each). Asked inside the caller's write transaction, before anything is
     * written; throwing what it answers takes back whatever was written since. A wallet already below zero (from
     * before this rule, or from a statement) can still take money in, and an entry in it can still be changed in
     * ways that do not lower it.
     *
     * One read (two indexed sums) per wallet that ends up with less; none for money that only comes in.
     */
    private suspend fun shortWallet(removed: List<TransactionEntity> = emptyList(), added: List<TransactionEntity> = emptyList()): WalletShortException? {
        fun effects(rows: List<TransactionEntity>, sign: Int): Map<Long, Long> = buildMap {
            for (row in rows) {
                row.toWalletId?.let { merge(it, sign * row.amountCentavos, Long::plus) }
                row.fromWalletId?.let { merge(it, -sign * row.amountCentavos, Long::plus) }
            }
        }
        val goes = effects(removed, -1) // what taking the old rows away does to each wallet
        val comes = effects(added, 1)
        for (wallet in (goes.keys + comes.keys).sorted()) {
            val back = goes[wallet] ?: 0
            val net = comes[wallet] ?: 0
            if (back + net >= 0) continue // the wallet is not left with less
            val row = db.walletDao().withBalance(wallet) ?: continue
            val after = row.balanceCentavos + back + net
            if (after < 0) {
                return WalletShortException(row.wallet.name, hasCentavos = row.balanceCentavos + back, needsCentavos = -net, shortCentavos = -after)
            }
        }
        return null
    }

    /** Refuses a change that [shortWallet] names a wallet for, before anything of it is written. */
    private suspend fun refuseBelowZero(removed: List<TransactionEntity> = emptyList(), added: List<TransactionEntity> = emptyList()) {
        shortWallet(removed, added)?.let { throw it }
    }

    /**
     * Stores a new move between two of the owner's wallets and the fee charged for it (owner, 2026-12-03), as one
     * all-or-nothing step: [tx], and a spending entry of [feeCentavos] out of the wallet the money leaves, under the
     * Fees category. Returns [tx]'s id. Beside [add]: one look for the category and one more row written; the
     * category itself is written once, the first time a fee is saved.
     */
    suspend fun addWithFee(tx: TransactionEntity, feeCentavos: Long, feeNote: String, now: Instant): Long {
        val payer = requireNotNull(tx.fromWalletId) { "A fee comes out of the wallet the money leaves: ${tx.purpose} names none" }
        require(tx.goalId == null) { "A savings entry carries no fee" }
        checkValid(tx)
        return db.withWriteTransaction {
            val fee = TransactionEntity(
                purpose = TxPurpose.EXPENSE, amountCentavos = feeCentavos, occurredOn = tx.occurredOn, fromWalletId = payer,
                categoryId = feesCategoryId(), note = feeNote, createdAt = now,
            )
            checkValid(fee)
            // The wallet the money leaves must hold the amount and the fee together.
            refuseBelowZero(added = listOf(tx, fee))
            val id = transactions.insert(tx)
            transactions.insert(fee)
            id
        }
    }

    /** The spending category fees go under, inside the caller's write transaction: the one there is, or a new one, last in the list. */
    private suspend fun feesCategoryId(): Long {
        val categories = db.categoryDao()
        categories.findByName(CategoryKind.EXPENSE, TransferFee.CATEGORY)?.let { return it.id }
        return categories.insert(
            CategoryEntity(
                name = TransferFee.CATEGORY, kind = CategoryKind.EXPENSE, iconKey = TransferFee.CATEGORY_ICON,
                sortOrder = categories.nextSortOrder(CategoryKind.EXPENSE),
            ),
        )
    }

    /**
     * Stores the bills of one platform that are a different amount each month (typed by hand: MonthlyBills), as one
     * all-or-nothing step, each in the group named [platform]. No money moves: a bill's money went to the purchases.
     * Returns their ids, in order. One look for the group, then one row per bill.
     */
    suspend fun addBills(bills: List<LoanEntity>, platform: String, now: Instant = Instant.now()): List<Long> = db.withWriteTransaction {
        val group = groupIdFor(platform, now)
        bills.map { db.loanDao().insert(it.copy(groupId = group)) }
    }

    /**
     * Removes [tx]. If it was half of a move between the owner's own wallets, its other half is spending or
     * income again. A deposit whose money has since been taken out of its goal is refused ([GoalBelowZeroException]),
     * and so is money in that has since been used, when its wallet would be left below zero ([WalletShortException]).
     *
     * Returns the file names of the pictures kept with it: their rows go with it (cascade), and the caller deletes
     * the files. Read in the same step as the delete, so no picture is missed or taken from another entry.
     */
    suspend fun delete(tx: TransactionEntity): List<String> = db.withWriteTransaction {
        val short = shortWallet(removed = listOf(tx))
        val pictures = db.receiptDao().forTransaction(tx.id).map { it.fileName }
        if (!tx.purpose.isOwnMove && tx.goalId == null) {
            transactions.delete(tx)
        } else {
            guardingGoals(listOfNotNull(tx.goalId)) {
                transactions.delete(tx)
                if (tx.purpose.isOwnMove) revertOtherHalfOf(tx)
            }
        }
        // After the goal's own refusal has had its say: the delete is taken back with it.
        if (short != null) throw short
        pictures
    }

    /**
     * Removes a loan with nothing logged for it. Returns its pictures' file names, as [delete] does. A group it
     * was the last loan of goes with it.
     */
    suspend fun deleteLoan(loan: LoanEntity): List<String> = db.withWriteTransaction {
        val pictures = db.receiptDao().forLoan(loan.id).map { it.fileName }
        db.loanDao().delete(loan)
        db.loanGroupDao().deleteEmpty()
        pictures
    }

    /**
     * The group named [name] for a loan being saved, inside the caller's write transaction: the one of that name
     * already (whatever its capitals, spaces around it ignored), or a new one in the first colour no group wears
     * yet. Null for a blank name: the loan is in no group.
     */
    private suspend fun groupIdFor(name: String, now: Instant): Long? {
        val clean = name.trim()
        if (clean.isEmpty()) return null
        val groups = db.loanGroupDao()
        groups.findByName(clean)?.let { return it.id }
        return groups.insert(LoanGroupEntity(name = clean, color = GroupColor.next(groups.colorsInUse()).name, createdAt = now))
    }

    /** The colour a group's card wears on Utang. */
    suspend fun setGroupColor(groupId: Long, color: GroupColor) = db.loanGroupDao().setColor(groupId, color.name)

    /**
     * Pays a whole kinsenas (owner, 2026-12-01: "Pay all in one tap"): one payment per loan, of what [items] says it asks
     * for, from [walletId] on [on], each made as the payment form makes it and filed under [payday], the pay it came
     * from. All or nothing: a row a rule refuses stops every one, and so does a wallet that does not hold them all
     * together ([WalletShortException]). Returns the new entries' ids.
     */
    suspend fun payKinsenas(items: List<KinsenasItem>, walletId: Long, on: LocalDate, payday: LocalDate, now: Instant): List<Long> = db.withWriteTransaction {
        val rows = items.map { item ->
            val target = MoveTarget(TxPurpose.LOAN_PAYMENT, loanId = item.loanId, loanDirection = LoanDirection.I_OWE)
            val form = MoveForm(EntryFormLogic.plainAmount(item.centavos), walletId, on, note = KINSENAS_NOTE, kinsenasDay = payday)
            MoveFormLogic.toTransaction(form, target, null, now).also { checkValid(it) }
        }
        refuseBelowZero(added = rows)
        rows.map { transactions.insert(it) }
    }

    /**
     * Runs [change], inside the caller's write transaction, and refuses it (the transaction is rolled back)
     * if it leaves one of [goals] with less than nothing saved, lower than it was. Until 2026-11-27 a deposit
     * could be lowered or deleted after its money was taken out: the goal then showed less than nothing
     * saved, and the wallet the money was taken from was left short.
     *
     * "Lower than it was": a goal already below zero (made so before this rule) can still be put right, by
     * a deposit or by lowering a withdrawal, one step at a time. Two reads per goal.
     */
    private suspend fun <T> guardingGoals(goals: Collection<Long>, change: suspend () -> T): T {
        val dao = db.savingsGoalDao()
        val before = goals.distinct().associateWith { dao.savedIn(it) }
        val result = change()
        for ((goal, was) in before) {
            val now = dao.savedIn(goal)
            if (now < 0 && now < was) throw GoalBelowZeroException(goal)
        }
        return result
    }

    /**
     * Stores a change to [was], one half of a move between the owner's own wallets. If [tx] is no longer a
     * half (the owner said it was spending, or income, after all), its other half goes back with it, as one step.
     */
    suspend fun updateHalf(was: TransactionEntity, tx: TransactionEntity) {
        checkValid(tx)
        db.withWriteTransaction {
            refuseBelowZero(removed = listOf(was), added = listOf(tx))
            transactions.update(tx)
            if (!tx.purpose.isOwnMove) revertOtherHalfOf(was)
        }
    }

    /**
     * The other half of [half] is the nearest entry of the opposite kind for the same amount in another
     * wallet, a day apart at most. It goes back to what it was before the two were paired: plain spending
     * or plain income, with the category it kept. Halves of one amount in one span of days are
     * interchangeable, so taking the nearest keeps the count of pairs right. Nothing happens when there is none.
     */
    private suspend fun revertOtherHalfOf(half: TransactionEntity) {
        val wallet = half.fromWalletId ?: half.toWalletId ?: return
        val leaving = half.purpose == TxPurpose.OWN_MOVE_IN // the other half is the money leaving
        val other = transactions.ownMovePartner(
            purpose = if (leaving) TxPurpose.OWN_MOVE_OUT else TxPurpose.OWN_MOVE_IN,
            amountCentavos = half.amountCentavos,
            day = half.occurredOn,
            from = half.occurredOn.minusDays(ImportPlanner.OWN_MOVE_DAYS),
            until = half.occurredOn.plusDays(ImportPlanner.OWN_MOVE_DAYS),
            walletId = wallet,
        ) ?: return
        transactions.update(other.copy(purpose = if (leaving) TxPurpose.EXPENSE else TxPurpose.INCOME))
    }

    /**
     * Stores several rows as one all-or-nothing step: if any row is refused, none of them are kept.
     * Used wherever one action writes more than one row (a new loan plus its first entry, an import).
     */
    suspend fun addAll(rows: List<TransactionEntity>): List<Long> {
        rows.forEach { checkValid(it) }
        return db.withWriteTransaction { rows.map { transactions.insert(it) } }
    }

    /**
     * Stores one imported file: its record and every entry it adds, as one all-or-nothing step, so a
     * file is never half imported. [rows] is given the new record's id so each entry can carry it.
     * Returns that id.
     */
    suspend fun importBatch(batch: ImportBatchEntity, pairWith: List<Long> = emptyList(), rows: (batchId: Long) -> List<TransactionEntity>): Long =
        db.withWriteTransaction {
            val id = db.importBatchDao().insert(batch)
            rows(id).forEach { row ->
                checkValid(row)
                transactions.insert(row)
            }
            // [pairWith]: entries in other wallets that lines of this file are the other half of. Each
            // becomes the half it is (see TxPurpose.OWN_MOVE_OUT), in the same step as the file's own lines.
            pairWith.forEach { entryId ->
                val entry = transactions.get(entryId)
                val half = when (entry?.purpose) {
                    TxPurpose.EXPENSE -> TxPurpose.OWN_MOVE_OUT
                    TxPurpose.INCOME -> TxPurpose.OWN_MOVE_IN
                    // Changed or removed since the file was laid out for review: nothing of the file is stored.
                    else -> throw IllegalStateException("Entry $entryId is no longer plain spending or income")
                }
                transactions.update(entry.copy(purpose = half))
            }
            id
        }

    /** Takes an import back out: its record and every entry it added that is still there. */
    suspend fun undoImport(batchId: Long) {
        db.withWriteTransaction {
            val batch = db.importBatchDao().get(batchId)
            if (batch != null) {
                // The halves this file added go with it; their other halves, in other wallets, are spending
                // or income again, as they were before this file was brought in.
                val halves = transactions.ownMoveHalvesOf(batchId, TxPurpose.OWN_MOVE_OUT, TxPurpose.OWN_MOVE_IN)
                db.importBatchDao().delete(batch)
                halves.forEach { revertOtherHalfOf(it) }
            }
        }
    }

    /** Which of [refs] were imported before. Asked in chunks, to stay under SQLite's limit on values in one query. */
    suspend fun knownRefs(refs: Collection<String>): Set<String> =
        refs.chunked(500).flatMapTo(HashSet()) { transactions.knownRefs(it) }

    /**
     * Stores a new loan and, when [startRow] gives one, the entry for the money changing hands, as one
     * all-or-nothing step: a loan never ends up saved without the entry that moved the money.
     */
    /**
     * Stores a new loan, its group ([platform]: a name, blank for none, null to leave [loan]'s as it is) and the entry
     * [startRow] makes for the money that changed hands, as one all-or-nothing step.
     */
    suspend fun addLoan(
        loan: LoanEntity,
        platform: String? = null,
        now: Instant = Instant.now(),
        startRow: (loanId: Long) -> TransactionEntity?,
    ): Long =
        db.withWriteTransaction {
            val id = db.loanDao().insert(if (platform == null) loan else loan.copy(groupId = groupIdFor(platform, now)))
            startRow(id)?.let { row ->
                val problems = LedgerRules.validate(row, loan.direction)
                require(problems.isEmpty()) { "Invalid ${row.purpose} row: $problems" }
                // Money lent leaves a wallet: refused, the loan is not saved either.
                refuseBelowZero(added = listOf(row))
                transactions.insert(row)
            }
            id
        }

    /**
     * Stores an edited loan and, as the same all-or-nothing step, carries a change of its amount or its day
     * over to the entry for the money that changed hands. They are one event: until 2026-11-27 only the loan
     * was changed, so correcting a typing slip in the amount left the wallet with the first amount.
     *
     * Only what was in step moves. An entry the owner set apart on purpose in its own form (less arrived
     * than was borrowed, or it arrived on another day) keeps its amount or its day. A loan from before the
     * app has no such entry, and none is made.
     *
     * One extra read for an edit that leaves amount and day alone; two reads and a write for one that changes them.
     */
    suspend fun updateLoan(loan: LoanEntity, platform: String? = null, now: Instant = Instant.now()) = db.withWriteTransaction {
        val before = requireNotNull(db.loanDao().get(loan.id)) { "No loan ${loan.id}" }
        // Its group ([platform]: a name, blank for none, null to keep [loan]'s); a group it was the last loan of goes.
        db.loanDao().update(if (platform == null) loan else loan.copy(groupId = groupIdFor(platform, now)))
        if (platform != null) db.loanGroupDao().deleteEmpty()
        if (before.principalCentavos != loan.principalCentavos || before.startDate != loan.startDate) {
            val start = transactions.firstForLoan(loan.id, TxPurpose.LOAN_START)
            if (start != null) {
                val row = start.copy(
                    amountCentavos = if (start.amountCentavos == before.principalCentavos) loan.principalCentavos else start.amountCentavos,
                    occurredOn = if (start.occurredOn == before.startDate) loan.startDate else start.occurredOn,
                )
                if (row != start) {
                    val problems = LedgerRules.validate(row, loan.direction)
                    require(problems.isEmpty()) { "Invalid ${row.purpose} row: $problems" }
                    refuseBelowZero(removed = listOf(start), added = listOf(row))
                    transactions.update(row)
                }
            }
        }
    }

    /** Puts money toward a goal: into the goal's wallet, or earmarked in [fromWalletId] if the goal has none. */
    suspend fun depositToGoal(
        goalId: Long,
        fromWalletId: Long,
        amountCentavos: Long,
        on: LocalDate,
        now: Instant,
        note: String? = null,
    ): Long {
        val goal = requireNotNull(db.savingsGoalDao().get(goalId)) { "No savings goal $goalId" }
        return add(
            TransactionEntity(
                purpose = TxPurpose.SAVINGS_DEPOSIT,
                amountCentavos = amountCentavos,
                occurredOn = on,
                fromWalletId = fromWalletId,
                toWalletId = goal.walletId ?: fromWalletId,
                goalId = goalId,
                note = note,
                createdAt = now,
            ),
        )
    }

    /** Takes money out of a goal into [toWalletId]. */
    suspend fun withdrawFromGoal(
        goalId: Long,
        toWalletId: Long,
        amountCentavos: Long,
        on: LocalDate,
        now: Instant,
        note: String? = null,
    ): Long {
        val goal = requireNotNull(db.savingsGoalDao().get(goalId)) { "No savings goal $goalId" }
        return add(
            TransactionEntity(
                purpose = TxPurpose.SAVINGS_WITHDRAWAL,
                amountCentavos = amountCentavos,
                occurredOn = on,
                fromWalletId = goal.walletId ?: toWalletId,
                toWalletId = toWalletId,
                goalId = goalId,
                note = note,
                createdAt = now,
            ),
        )
    }

    private suspend fun checkValid(tx: TransactionEntity) {
        val loanDirection = tx.loanId?.let { db.loanDao().get(it)?.direction }
        val problems = LedgerRules.validate(tx, loanDirection)
        require(problems.isEmpty()) { "Invalid ${tx.purpose} row: $problems" }
    }
}

/** The note on each payment made by "Pay all" for a kinsenas, so it can be told from one made by hand. */
const val KINSENAS_NOTE = "Paid with the kinsenas"

/** A change would take more out of savings goal [goalId] than was put into it. */
class GoalBelowZeroException(val goalId: Long) :
    IllegalArgumentException("more would be taken out of this savings goal than was put into it")
