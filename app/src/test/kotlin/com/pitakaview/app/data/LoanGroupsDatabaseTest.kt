package com.pitakaview.app.data

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.data.db.FitakaDatabase_Impl
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.data.repo.LedgerRepository
import com.pitakaview.app.domain.GroupColor
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.ui.utang.UtangItem
import com.pitakaview.app.ui.utang.UtangUiBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/**
 * Loans grouped by platform (owner, 2026-12-01: "i have 3 GLoan utang so group it"), in the real queries (Room
 * and SQL in memory): one group for one name whatever its capitals, a colour of its own for each new group, no
 * group left without a loan, and Utang's cards built from what the database gives back.
 */
class LoanGroupsDatabaseTest {
    private lateinit var db: FitakaDatabase
    private lateinit var ledger: LedgerRepository
    private val now = Instant.parse("2026-12-01T08:00:00Z")
    private val today = LocalDate.of(2026, 12, 1)

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder { FitakaDatabase_Impl() }
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        ledger = LedgerRepository(db)
    }

    @After
    fun close() = db.close()

    private fun loan(who: String, total: Long, dueDay: Int, direction: LoanDirection = LoanDirection.I_OWE) = LoanEntity(
        direction = direction, counterparty = who, principalCentavos = total, totalPayableCentavos = total,
        startDate = LocalDate.of(2026, 11, dueDay), dueDate = LocalDate.of(2026, 12, dueDay), installmentCentavos = total / 4,
        dueDayOfMonth = dueDay, createdAt = now,
    )

    private suspend fun add(who: String, total: Long, dueDay: Int, platform: String?) =
        ledger.addLoan(loan(who, total, dueDay), platform = platform, now = now) { null }

    private suspend fun groups() = db.loanGroupDao().observeAll().first()

    private suspend fun loanRows() = db.loanDao().observeAllWithPaid().first()

    @Test
    fun oneNameIsOneGroupWhateverItsCapitalsAndEachNewGroupGetsAColourOfItsOwn() = runTest {
        val a = add("GLoan", 1_800_000, 15, "GLoan")
        val b = add("GLoan", 1_200_000, 20, " gloan ")
        val c = add("GLoan", 600_000, 25, "GLOAN")
        val tala = add("Tala", 500_000, 10, "Tala")
        val alone = add("Tita Baby", 300_000, 5, "")

        val all = groups()
        assertEquals("the name as first typed", listOf("GLoan", "Tala"), all.map { it.name })
        val gloan = all.first { it.name == "GLoan" }
        assertEquals(GroupColor.RED.name, gloan.color)
        assertEquals("the next colour no group wears", GroupColor.ORANGE.name, all.first { it.name == "Tala" }.color)
        val byId = loanRows().associate { it.loan.id to it.loan.groupId }
        assertEquals(listOf(gloan.id, gloan.id, gloan.id), listOf(byId[a], byId[b], byId[c]))
        assertNull("a blank platform is no group", byId[alone])
        assertTrue(byId[tala] != null && byId[tala] != gloan.id)
    }

    @Test
    fun aGroupLeftWithoutLoansGoesInTheSameStep() = runTest {
        val a = add("GLoan", 1_800_000, 15, "GLoan")
        val b = add("GLoan", 1_200_000, 20, "GLoan")

        // Out of the group: the group stays while one loan is in it.
        ledger.updateLoan(db.loanDao().get(a)!!, platform = "", now = now)
        assertNull(db.loanDao().get(a)!!.groupId)
        assertEquals(listOf("GLoan"), groups().map { it.name })

        // Saved without saying (a settled mark, an edit from elsewhere): the group is kept as it is.
        ledger.updateLoan(db.loanDao().get(b)!!.copy(note = "kept"), now = now)
        assertEquals(groups().single().id, db.loanDao().get(b)!!.groupId)

        // Moved to another platform: GLoan has no loan left and is gone.
        ledger.updateLoan(db.loanDao().get(b)!!, platform = "Tala", now = now)
        assertEquals(listOf("Tala"), groups().map { it.name })

        // The last loan of a group deleted: the group too.
        ledger.deleteLoan(db.loanDao().get(b)!!)
        assertEquals(emptyList<String>(), groups().map { it.name })
    }

    @Test
    fun aColourPickedIsKept() = runTest {
        add("GLoan", 1_800_000, 15, "GLoan")
        val id = groups().single().id
        ledger.setGroupColor(id, GroupColor.TEAL)
        assertEquals(GroupColor.TEAL.name, groups().single().color)
    }

    @Test
    fun utangShowsAGroupWhereItsSoonestLoanIsWithEachLoanToldApart() = runTest {
        add("GLoan", 1_800_000, 20, "GLoan")
        add("Tita Baby", 300_000, 10, null)
        add("GLoan", 1_200_000, 15, "GLoan")
        add("GLoan Plus", 600_000, 25, "GLoan")

        val ui = UtangUiBuilder.build(loanRows(), today, groups())
        assertEquals("Tita Baby (Dec 10), then the group at its soonest loan (Dec 15)", listOf("loan", "group"), ui.iOweItems.map { it.key.substringBefore('-') })
        val group = (ui.iOweItems[1] as UtangItem.Group).group
        assertEquals("GLoan", group.name)
        assertEquals(3, group.loans.size)
        assertEquals("soonest first; one named after the group itself is told apart by amount and start", listOf("₱12,000.00 from Nov 15", "₱18,000.00 from Nov 20", "GLoan Plus"), group.loans.map { it.who })
        assertEquals(3_600_000L, group.leftCentavos)
        assertEquals("₱3,000.00 due Dec 15", group.next)
        // The plain lists stay one row per loan.
        assertEquals(4, ui.iOwe.size)
    }
}
