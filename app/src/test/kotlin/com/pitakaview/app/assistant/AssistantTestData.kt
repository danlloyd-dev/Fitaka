package com.pitakaview.app.assistant

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.data.db.FitakaDatabase_Impl
import com.pitakaview.app.data.db.entity.CategoryEntity
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.data.db.entity.TransactionEntity
import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.data.repo.LedgerRepository
import com.pitakaview.app.domain.CategoryKind
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.domain.WalletType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.LocalDate

/**
 * A small ledger with known sums, for the assistant's tests. Today is Monday 30 November 2026.
 *
 * November so far: Food ₱250.00 (3rd, Cash) and ₱1,000.50 (20th, Cash, "Jollibee"), Transport ₱150.00 (10th,
 * GCash, "jeep"); Salary ₱15,000.00 into GCash (15th). October: Food ₱500.00 (5th, Cash) and Transport
 * ₱100.00 on the 31st, which is past "the same day" (30) and so outside the comparison with November.
 * Cash started at ₱5,000.00, GCash at nothing. Ate Liza is owed ₱3,000.00, due tomorrow.
 */
class AssistantTestData {
    val today: LocalDate = LocalDate.of(2026, 11, 30)
    private val now = Instant.parse("2026-11-30T02:00:00Z")
    val db: FitakaDatabase = Room.inMemoryDatabaseBuilder { FitakaDatabase_Impl() }
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .build()
    private val ledger = LedgerRepository(db)
    var cash = 0L
    var gcash = 0L
    var food = 0L
    var transport = 0L
    var other = 0L
    var salary = 0L

    init {
        runBlocking {
            cash = db.walletDao().insert(WalletEntity(name = "Cash", type = WalletType.CASH, openingBalanceCentavos = 500_000, createdAt = now))
            gcash = db.walletDao().insert(WalletEntity(name = "GCash", type = WalletType.E_WALLET, sortOrder = 1, createdAt = now))
            food = db.categoryDao().insert(CategoryEntity(name = "Food", kind = CategoryKind.EXPENSE, iconKey = "food"))
            transport = db.categoryDao().insert(CategoryEntity(name = "Transport", kind = CategoryKind.EXPENSE, iconKey = "transport", sortOrder = 1))
            other = db.categoryDao().insert(CategoryEntity(name = "Other", kind = CategoryKind.EXPENSE, iconKey = "other", sortOrder = 2))
            salary = db.categoryDao().insert(CategoryEntity(name = "Salary", kind = CategoryKind.INCOME, iconKey = "salary"))
            spend(25_000, food, cash, LocalDate.of(2026, 11, 3))
            spend(15_000, transport, gcash, LocalDate.of(2026, 11, 10), "jeep")
            spend(100_050, food, cash, LocalDate.of(2026, 11, 20), "Jollibee")
            spend(50_000, food, cash, LocalDate.of(2026, 10, 5))
            spend(10_000, transport, gcash, LocalDate.of(2026, 10, 31))
            ledger.add(
                TransactionEntity(
                    purpose = TxPurpose.INCOME, amountCentavos = 1_500_000, occurredOn = LocalDate.of(2026, 11, 15),
                    toWalletId = gcash, categoryId = salary, createdAt = now,
                ),
            )
            db.loanDao().insert(
                LoanEntity(
                    direction = LoanDirection.I_OWE, counterparty = "Ate Liza", principalCentavos = 300_000, totalPayableCentavos = 300_000,
                    startDate = LocalDate.of(2026, 11, 1), dueDate = LocalDate.of(2026, 12, 1), createdAt = now,
                ),
            )
        }
    }

    private suspend fun spend(centavos: Long, category: Long, wallet: Long, on: LocalDate, note: String? = null) {
        // Put straight into the table: the ledger's own door refuses an entry by hand that takes a wallet below zero (2026-12-03).
        db.transactionDao().insert(
            TransactionEntity(
                purpose = TxPurpose.EXPENSE, amountCentavos = centavos, occurredOn = on,
                fromWalletId = wallet, categoryId = category, note = note, createdAt = now,
            ),
        )
    }

    fun tools() = FinanceTools(db, today = { today })

    fun close() = db.close()
}

/**
 * The model, scripted: each answer is worked out from what the app sent it (the owner's words, or the
 * tools' results), so a test can check exactly what the model would have been told.
 */
class ScriptedBrain(private val reply: (sent: Any, round: Int) -> BrainTurn) : Brain {
    val systems = mutableListOf<String>()
    val toolResults = mutableListOf<List<ToolResult>>()
    var jsonAnswer: (prompt: String, schema: String) -> String = { _, _ -> "{}" }
    var chatsOpened = 0
        private set
    var chatsClosed = 0
        private set

    /** What each chat was given as earlier turns. */
    val histories = mutableListOf<List<ChatTurn>>()

    override suspend fun chat(system: String, tools: List<ToolSpec>, history: List<ChatTurn>): BrainChat {
        systems += system
        histories += history
        chatsOpened++
        return object : BrainChat {
            private var round = 0
            override suspend fun send(text: String): BrainTurn {
                round = 0
                return reply(text, round)
            }

            override suspend fun sendToolResults(results: List<ToolResult>): BrainTurn {
                toolResults += results
                return reply(results, ++round)
            }

            override fun close() {
                chatsClosed++
            }
        }
    }

    override suspend fun json(system: String, prompt: String, schemaJson: String): String = jsonAnswer(prompt, schemaJson)

    /** What the model "sees" in a picture, as the test says; the pictures it was shown are kept. */
    var imageAnswer: (parts: List<ByteArray>) -> String = { "{\"kind\":\"not_money\"}" }
    val images = mutableListOf<ByteArray>()
    val prompts = mutableListOf<String>()
    val schemas = mutableListOf<String>()

    /** Each screenshot's parts, as the model was shown them. */
    val shown = mutableListOf<List<ByteArray>>()

    override suspend fun readImage(system: String, images: List<ByteArray>, prompt: String, schemaJson: String): String {
        this.images += images
        shown += images
        prompts += prompt
        schemas += schemaJson
        return imageAnswer(images)
    }
}
