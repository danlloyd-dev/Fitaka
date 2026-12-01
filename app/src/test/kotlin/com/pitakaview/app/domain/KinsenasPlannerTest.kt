package com.pitakaview.app.domain

import com.pitakaview.app.data.db.dao.LoanWithPaid
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.data.db.entity.PayScheduleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate

/**
 * What the owner pays from each pay (owner, 2026-12-01: "im paying it all per kinsenas"; a kinsenas is everything due
 * on or before its payday; later payments can be moved in and paid ahead). Fixed days: 2026-12-01 is a Tuesday;
 * kinsenas on the 15th, katapusan on the last day.
 */
class KinsenasPlannerTest {
    private val today = LocalDate.of(2026, 12, 1)
    private val dec15 = LocalDate.of(2026, 12, 15)
    private val dec31 = LocalDate.of(2026, 12, 31)
    private val longAgo = Instant.parse("2026-01-01T00:00:00Z")

    private val kinsenas = PayScheduleEntity(
        id = 1, name = "Sahod", expectedAmountCentavos = 2_000_000, walletId = 1, categoryId = 1,
        frequency = PayFrequency.SEMI_MONTHLY, firstDay = 15, secondDay = PayRule.LAST_DAY, createdAt = longAgo,
    )

    private fun loan(
        id: Long,
        firstDue: LocalDate?,
        total: Long = 1_200_000,
        installment: Long? = 300_000,
        paid: Long = 0,
        direction: LoanDirection = LoanDirection.I_OWE,
        name: String = "Loan $id",
    ) = LoanWithPaid(
        LoanEntity(
            id = id, direction = direction, counterparty = name, principalCentavos = total, totalPayableCentavos = total,
            startDate = LocalDate.of(2026, 10, 1), dueDate = firstDue, installmentCentavos = installment,
            dueDayOfMonth = firstDue?.dayOfMonth, createdAt = longAgo,
        ),
        paid,
    )

    @Test
    fun thePaydaysAreKitasOwnTogetherEachDayOnce() {
        assertEquals(listOf(dec15, dec31), KinsenasPlanner.paydays(listOf(kinsenas), today))
        val weekly = kinsenas.copy(id = 2, frequency = PayFrequency.WEEKLY, dayOfWeek = DayOfWeek.FRIDAY)
        assertEquals("the 4th is a Friday", listOf(LocalDate.of(2026, 12, 4), LocalDate.of(2026, 12, 11)), KinsenasPlanner.paydays(listOf(kinsenas, weekly), today))
        assertEquals(emptyList<LocalDate>(), KinsenasPlanner.paydays(listOf(kinsenas.copy(isActive = false)), today))
        assertEquals("no paydays, no kinsenas", KinsenasPlan(), KinsenasPlanner.plan(today, emptyList(), listOf(loan(1, dec15))))
    }

    @Test
    fun aKinsenasIsEverythingDueOnOrBeforeItsPaydayOverdueIncluded() {
        val plan = KinsenasPlanner.plan(
            today, listOf(kinsenas),
            listOf(
                loan(1, LocalDate.of(2026, 12, 15), name = "On payday"),
                loan(2, LocalDate.of(2026, 12, 16), name = "Day after"),
                loan(3, LocalDate.of(2026, 11, 20), installment = null, total = 500_000, name = "Overdue"),
                loan(4, LocalDate.of(2026, 12, 31), name = "On katapusan"),
            ),
        )
        val (now, next) = plan.kinsenas
        assertEquals(dec15, now.payday)
        assertEquals(listOf("Overdue", "On payday"), now.items.map { it.name })
        assertEquals(800_000L, now.totalCentavos)
        assertEquals(dec31, next.payday)
        assertEquals(listOf("Day after", "On katapusan"), next.items.map { it.name })
        // What could be paid ahead: each loan's first payment not in this kinsenas. The one due on the payday is in it,
        // so its next one (Jan 15) is offered; the overdue loan has nothing after it.
        assertEquals(
            listOf("Day after" to LocalDate.of(2026, 12, 16), "On katapusan" to dec31, "On payday" to LocalDate.of(2027, 1, 15)),
            plan.ahead.map { it.name to it.due },
        )
    }

    @Test
    fun severalPaymentsOfOneLoanByOnePaydayAreOneLine() {
        // Paid nothing since Oct 10: Oct, Nov and Dec 10 are all due by Dec 15.
        val item = KinsenasPlanner.plan(today, listOf(kinsenas), listOf(loan(1, LocalDate.of(2026, 10, 10)))).kinsenas[0].items.single()
        assertEquals(3, item.payments)
        assertEquals(900_000L, item.centavos)
        assertEquals(LocalDate.of(2026, 10, 10), item.firstDue)
        // Half of one paid: the rest of it, then the others.
        val partly = KinsenasPlanner.plan(today, listOf(kinsenas), listOf(loan(1, LocalDate.of(2026, 10, 10), paid = 150_000))).kinsenas[0].items.single()
        assertEquals(750_000L, partly.centavos)
    }

    @Test
    fun onlyLoansTheOwnerOwesWithADayAndSomethingLeft() {
        val plan = KinsenasPlanner.plan(
            today, listOf(kinsenas),
            listOf(
                loan(1, dec15, direction = LoanDirection.OWED_TO_ME),
                loan(2, null, installment = null),
                loan(3, dec15, paid = 1_200_000),
            ),
        )
        assertTrue(plan.kinsenas.all { it.items.isEmpty() })
        assertEquals(emptyList<AheadOption>(), plan.ahead)
    }

    @Test
    fun aLaterPaymentMovedInIsPaidAheadFromThisPayInOrder() {
        val gloan = loan(1, LocalDate.of(2026, 12, 20), name = "GLoan")
        val plain = KinsenasPlanner.plan(today, listOf(kinsenas), listOf(gloan))
        assertEquals("Dec 20 is the first payment not in this kinsenas", AheadOption(1, "GLoan", LocalDate.of(2026, 12, 20), 300_000), plain.ahead.single())

        // Moved in: Dec 20 is paid from the Dec 15 pay; the next one that could be paid ahead is Jan 20, a month on.
        val one = KinsenasPlanner.plan(today, listOf(kinsenas), listOf(gloan), pulled = setOf(PulledPayment(1, LocalDate.of(2026, 12, 20))))
        val item = one.kinsenas[0].items.single()
        assertEquals(300_000L, item.centavos)
        assertEquals(listOf(LocalDate.of(2026, 12, 20)), item.aheadDues)
        assertEquals("no longer in the next kinsenas", emptyList<KinsenasItem>(), one.kinsenas[1].items)
        assertEquals(LocalDate.of(2027, 1, 20), one.ahead.single().due)

        // And January too.
        val two = KinsenasPlanner.plan(
            today, listOf(kinsenas), listOf(gloan),
            pulled = setOf(PulledPayment(1, LocalDate.of(2026, 12, 20)), PulledPayment(1, LocalDate.of(2027, 1, 20))),
        )
        assertEquals(2, two.kinsenas[0].items.single().payments)
        assertEquals(LocalDate.of(2027, 2, 20), two.ahead.single().due)

        // Out of order (January without December) moves nothing: payments are paid in order.
        val gap = KinsenasPlanner.plan(today, listOf(kinsenas), listOf(gloan), pulled = setOf(PulledPayment(1, LocalDate.of(2027, 1, 20))))
        assertEquals(emptyList<KinsenasItem>(), gap.kinsenas[0].items)

        // Paid: the payment moved in is gone by itself, and the one after it is offered.
        val paid = KinsenasPlanner.plan(today, listOf(kinsenas), listOf(loan(1, LocalDate.of(2026, 12, 20), paid = 300_000, name = "GLoan")), pulled = setOf(PulledPayment(1, LocalDate.of(2026, 12, 20))))
        assertEquals(emptyList<KinsenasItem>(), paid.kinsenas[0].items)
        assertEquals(LocalDate.of(2027, 1, 20), paid.ahead.single().due)
    }

    @Test
    fun whatEachPayAlreadyPaidIsShownWithIt() {
        val plan = KinsenasPlanner.plan(today, listOf(kinsenas), listOf(loan(1, dec15)), paidByDay = mapOf(dec15 to 450_000L, dec31 to 100_000L))
        assertEquals(450_000L, plan.kinsenas[0].paidCentavos)
        assertEquals(100_000L, plan.kinsenas[1].paidCentavos)
    }

    @Test
    fun aPaymentCanBeFiledUnderThePayBeforeThisOneOrTheNext() {
        assertEquals(listOf(LocalDate.of(2026, 11, 30), dec15, dec31), KinsenasPlanner.paysAround(listOf(kinsenas), today))
        assertEquals(dec15, KinsenasPlanner.payFor(listOf(kinsenas), today))
        assertEquals("on a payday, that payday", dec15, KinsenasPlanner.payFor(listOf(kinsenas), dec15))
        assertNull(KinsenasPlanner.payFor(emptyList(), today))
        assertEquals("a key survives being stored", PulledPayment(7, dec15), PulledPayment.parse(PulledPayment(7, dec15).key()))
        assertNull(PulledPayment.parse("nonsense"))
    }

    @Test
    fun onlyALoanPaymentIsFiledUnderAPay() {
        val form = MoveForm("1000", 1, today, kinsenasDay = dec15)
        val payment = MoveFormLogic.toTransaction(form, MoveTarget(TxPurpose.LOAN_PAYMENT, loanId = 1, loanDirection = LoanDirection.I_OWE), null, longAgo)
        assertEquals(dec15, payment.kinsenasDay)
        assertEquals(dec15, MoveFormLogic.fromTransaction(payment).kinsenasDay)
        val baon = MoveFormLogic.toTransaction(form, MoveTarget(TxPurpose.BAON_GIVEN, baonId = 1), null, longAgo)
        assertNull(baon.kinsenasDay)
    }
}
