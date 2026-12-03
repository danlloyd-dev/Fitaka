package com.pitakaview.app.data.db.dao

import androidx.room3.Dao
import androidx.room3.Delete
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Update
import com.pitakaview.app.data.db.entity.TransactionEntity
import com.pitakaview.app.domain.ExportRow
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.domain.importing.LedgerMark
import com.pitakaview.app.domain.importing.OwnMoveCandidate
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/** A ledger row with its category and wallet names. Shared by Recent, the month lists and search. */
private const val ENTRY_ROWS = """
    SELECT t.id AS id, t.purpose AS purpose, t.amountCentavos AS amountCentavos, t.occurredOn AS occurredOn,
        t.note AS note, c.name AS categoryName, fw.name AS fromWalletName, tw.name AS toWalletName,
        c.iconKey AS categoryIconKey
    FROM transactions t
    LEFT JOIN categories c ON c.id = t.categoryId
    LEFT JOIN wallets fw ON fw.id = t.fromWalletId
    LEFT JOIN wallets tw ON tw.id = t.toWalletId
"""

/** Writes go through LedgerRepository, which validates each row first. */
@Dao
interface TransactionDao {
    @Insert
    suspend fun insert(tx: TransactionEntity): Long

    @Update
    suspend fun update(tx: TransactionEntity)

    @Delete
    suspend fun delete(tx: TransactionEntity)

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun get(id: Long): TransactionEntity?

    /** The oldest entry of one kind for a loan: with LOAN_START, the money that changed hands when it was added. */
    @Query("SELECT * FROM transactions WHERE loanId = :loanId AND purpose = :purpose ORDER BY id LIMIT 1")
    suspend fun firstForLoan(loanId: Long, purpose: TxPurpose): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE occurredOn BETWEEN :start AND :end ORDER BY occurredOn DESC, id DESC")
    fun observeBetween(start: LocalDate, end: LocalDate): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT * FROM transactions
        WHERE purpose = :purpose AND occurredOn BETWEEN :start AND :end
        ORDER BY occurredOn DESC, id DESC
        """,
    )
    fun observeByPurpose(purpose: TxPurpose, start: LocalDate, end: LocalDate): Flow<List<TransactionEntity>>

    /** Dashboard totals: one row per purpose that has activity in the range. */
    @Query(
        """
        SELECT purpose, SUM(amountCentavos) AS totalCentavos
        FROM transactions
        WHERE occurredOn BETWEEN :start AND :end
        GROUP BY purpose
        """,
    )
    fun observeTotalsByPurpose(start: LocalDate, end: LocalDate): Flow<List<PurposeTotal>>

    /** "Where my money goes": totals per category for one purpose (normally EXPENSE), biggest first. */
    @Query(
        """
        SELECT c.id AS categoryId, c.name AS name, c.iconKey AS iconKey, SUM(t.amountCentavos) AS totalCentavos
        FROM transactions t
        JOIN categories c ON c.id = t.categoryId
        WHERE t.purpose = :purpose AND t.occurredOn BETWEEN :start AND :end
        GROUP BY c.id, c.name, c.iconKey
        ORDER BY totalCentavos DESC
        """,
    )
    fun observeCategoryTotals(purpose: TxPurpose, start: LocalDate, end: LocalDate): Flow<List<CategoryTotal>>

    /**
     * Monthly summary chart data. occurredOn is an epoch day, so ×86400 gives unix seconds.
     *
     * Baon taken from one of the owner's own wallets (a row of [baonReceived] that names the wallet it left) is left
     * out: the summary counts baon received as money in, and that money was already counted when it was earned.
     */
    @Query(
        """
        SELECT strftime('%Y-%m', occurredOn * 86400, 'unixepoch') AS month, purpose,
            SUM(amountCentavos) AS totalCentavos
        FROM transactions
        WHERE occurredOn BETWEEN :start AND :end
          AND NOT (purpose = :baonReceived AND fromWalletId IS NOT NULL)
        GROUP BY month, purpose
        ORDER BY month
        """,
    )
    fun observeMonthlyTotals(start: LocalDate, end: LocalDate, baonReceived: TxPurpose = TxPurpose.BAON_RECEIVED): Flow<List<MonthPurposeTotal>>

    /** The newest entry of one kind for a baon: with BAON_RECEIVED, where its baon came from the last time. One row, by the baon index. */
    @Query("SELECT * FROM transactions WHERE baonId = :baonId AND purpose = :purpose ORDER BY occurredOn DESC, id DESC LIMIT 1")
    suspend fun lastForBaon(baonId: Long, purpose: TxPurpose): TransactionEntity?

    /** Rows needed to work out baon left; BaonMath picks each baon's current period. */
    @Query(
        """
        SELECT baonId, purpose, occurredOn, amountCentavos
        FROM transactions
        WHERE baonId IS NOT NULL AND occurredOn >= :since
        """,
    )
    fun observeBaonActivity(since: LocalDate): Flow<List<BaonActivityRow>>

    /** Latest rows with their category and wallet names, for the Home "Recent" list. */
    @Query("$ENTRY_ROWS ORDER BY t.occurredOn DESC, t.id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<RecentTransaction>>

    /** One purpose's rows in a date range, newest first: the Gastos and Kita month lists. */
    @Query(
        """$ENTRY_ROWS
        WHERE t.purpose = :purpose AND t.occurredOn BETWEEN :start AND :end
        ORDER BY t.occurredOn DESC, t.id DESC
        """,
    )
    fun observeEntries(purpose: TxPurpose, start: LocalDate, end: LocalDate): Flow<List<RecentTransaction>>

    /** Every row in a date range, of every kind, newest first: the Calendar tab's month (one query, on the date index). */
    @Query(
        """$ENTRY_ROWS
        WHERE t.occurredOn BETWEEN :start AND :end
        ORDER BY t.occurredOn DESC, t.id DESC
        """,
    )
    fun observeEntriesBetween(start: LocalDate, end: LocalDate): Flow<List<RecentTransaction>>

    /**
     * Search across every entry, newest first: [pattern] (from SearchQuery.pattern) is matched against
     * the note, the category and the wallet names; [amountCentavos], when given, matches the amount exactly.
     */
    @Query(
        """$ENTRY_ROWS
        WHERE t.note LIKE :pattern ESCAPE '\'
            OR c.name LIKE :pattern ESCAPE '\'
            OR fw.name LIKE :pattern ESCAPE '\'
            OR tw.name LIKE :pattern ESCAPE '\'
            OR (:amountCentavos IS NOT NULL AND t.amountCentavos = :amountCentavos)
        ORDER BY t.occurredOn DESC, t.id DESC
        LIMIT :limit
        """,
    )
    fun search(pattern: String, amountCentavos: Long?, limit: Int): Flow<List<RecentTransaction>>

    /** Everything logged for one loan, newest first: the money changing hands and each payment. */
    @Query("$ENTRY_ROWS WHERE t.loanId = :loanId ORDER BY t.occurredOn DESC, t.id DESC")
    fun observeForLoan(loanId: Long): Flow<List<RecentTransaction>>

    /** Everything put into or taken out of one savings goal, newest first. */
    @Query("$ENTRY_ROWS WHERE t.goalId = :goalId ORDER BY t.occurredOn DESC, t.id DESC")
    fun observeForGoal(goalId: Long): Flow<List<RecentTransaction>>

    /** Everything received, given or spent for one baon, newest first. */
    @Query("$ENTRY_ROWS WHERE t.baonId = :baonId ORDER BY t.occurredOn DESC, t.id DESC")
    fun observeForBaon(baonId: Long): Flow<List<RecentTransaction>>

    /** How many entries there are in all. Asked once, on a first launch, to decide whether to show the welcome. */
    @Query("SELECT COUNT(*) FROM transactions")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE loanId = :loanId")
    suspend fun countForLoan(loanId: Long): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE goalId = :goalId")
    suspend fun countForGoal(goalId: Long): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE baonId = :baonId")
    suspend fun countForBaon(baonId: Long): Int

    /** Every entry, oldest first, with the names its ids stand for: the spreadsheet export. */
    @Query(
        """
        SELECT t.id AS id, t.occurredOn AS occurredOn, t.purpose AS purpose, t.amountCentavos AS amountCentavos, t.note AS note,
            c.name AS categoryName, fw.name AS fromWalletName, tw.name AS toWalletName,
            l.counterparty AS loanWith, g.name AS goalName, b.name AS baonName, p.name AS paydayName
        FROM transactions t
        LEFT JOIN categories c ON c.id = t.categoryId
        LEFT JOIN wallets fw ON fw.id = t.fromWalletId
        LEFT JOIN wallets tw ON tw.id = t.toWalletId
        LEFT JOIN loans l ON l.id = t.loanId
        LEFT JOIN savings_goals g ON g.id = t.goalId
        LEFT JOIN baon b ON b.id = t.baonId
        LEFT JOIN pay_schedules p ON p.id = t.payScheduleId
        ORDER BY t.occurredOn, t.id
        """,
    )
    suspend fun exportRows(): List<ExportRow>

    /** What was paid on loans from each pay since [since]: the loan payments filed under a kinsenas, added up per payday. */
    @Query(
        """
        SELECT kinsenasDay AS day, SUM(amountCentavos) AS centavos FROM transactions
        WHERE purpose = :payment AND kinsenasDay >= :since
        GROUP BY kinsenasDay
        """,
    )
    fun observeKinsenasPaid(since: LocalDate, payment: TxPurpose = TxPurpose.LOAN_PAYMENT): Flow<List<KinsenasPaid>>

    /** When pay was received for each schedule: the income rows that carry a pay schedule. */
    @Query(
        """
        SELECT payScheduleId, occurredOn FROM transactions
        WHERE payScheduleId IS NOT NULL AND purpose = :income AND occurredOn >= :since
        """,
    )
    fun observePayReceipts(since: LocalDate, income: TxPurpose = TxPurpose.INCOME): Flow<List<PayReceipt>>

    @Query("SELECT EXISTS(SELECT 1 FROM transactions WHERE externalRef = :externalRef)")
    suspend fun existsExternalRef(externalRef: String): Boolean

    /** Which of [refs] the ledger already holds. One indexed look-up per call; callers pass at most a few hundred at a time. */
    @Query("SELECT externalRef FROM transactions WHERE externalRef IN (:refs)")
    suspend fun knownRefs(refs: List<String>): List<String>

    /** Every entry touching [walletId] between two dates, as day, amount and direction: what a statement line is compared with. */
    @Query(
        """
        SELECT occurredOn AS date, amountCentavos, (toWalletId IS NOT NULL AND toWalletId = :walletId) AS moneyIn
        FROM transactions
        WHERE (fromWalletId = :walletId OR toWalletId = :walletId) AND occurredOn BETWEEN :start AND :end
        """,
    )
    suspend fun marksFor(walletId: Long, start: LocalDate, end: LocalDate): List<LedgerMark>

    /**
     * Plain spending and income in every wallet but [walletId] between two dates, for finding the other
     * half of a move between the owner's own wallets. Pay received for a payday and spending out of a baon
     * are what they say they are, and are left out.
     */
    @Query(
        """
        SELECT t.id AS entryId, w.name AS walletName, t.occurredOn AS date, t.amountCentavos AS amountCentavos,
               (t.toWalletId IS NOT NULL) AS moneyIn
        FROM transactions t JOIN wallets w ON w.id = COALESCE(t.fromWalletId, t.toWalletId)
        WHERE t.purpose IN (:spending, :income) AND t.occurredOn BETWEEN :start AND :end
          AND COALESCE(t.fromWalletId, t.toWalletId) != :walletId
          AND t.payScheduleId IS NULL AND t.baonId IS NULL
        ORDER BY t.id
        """,
    )
    suspend fun ownMoveCandidates(walletId: Long, start: LocalDate, end: LocalDate, spending: TxPurpose, income: TxPurpose): List<OwnMoveCandidate>

    /** The halves of moves between the owner's own wallets that one imported file added. */
    @Query("SELECT * FROM transactions WHERE importBatchId = :batchId AND purpose IN (:out, :into)")
    suspend fun ownMoveHalvesOf(batchId: Long, out: TxPurpose, into: TxPurpose): List<TransactionEntity>

    /**
     * The other half of an own move: the nearest entry of [purpose] for the same amount in another wallet,
     * dated from [from] to [until] (a day either side of [day]).
     */
    @Query(
        """
        SELECT * FROM transactions
        WHERE purpose = :purpose AND amountCentavos = :amountCentavos AND occurredOn BETWEEN :from AND :until
          AND COALESCE(fromWalletId, toWalletId) != :walletId
        ORDER BY ABS(occurredOn - :day), id LIMIT 1
        """,
    )
    suspend fun ownMovePartner(purpose: TxPurpose, amountCentavos: Long, day: LocalDate, from: LocalDate, until: LocalDate, walletId: Long): TransactionEntity?
}
