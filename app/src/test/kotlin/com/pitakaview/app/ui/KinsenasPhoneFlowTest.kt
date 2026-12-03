package com.pitakaview.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import com.pitakaview.app.data.db.entity.LoanEntity
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.ui.utang.payAllLabel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/** On the owner's phone size, "Pay all" and its question are reachable, clear of the tab bar (UI test lessons, rule 1). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h850dp-xhdpi")
class KinsenasPhoneFlowTest : FlowTestBase() {

    @Test
    fun payAllIsReachableAboveTheTabBarAndItsQuestionToo() {
        start()
        fund(300_000) // Cash holds what Pay all takes
        addPaydayDueToday()
        runBlocking {
            container.database.loanDao().insert(
                LoanEntity(
                    direction = LoanDirection.I_OWE, counterparty = "Pag-IBIG", principalCentavos = 1_200_000, totalPayableCentavos = 1_200_000,
                    startDate = today().minusMonths(1), dueDate = today(), installmentCentavos = 300_000, dueDayOfMonth = today().dayOfMonth,
                    createdAt = Instant.now(),
                ),
            )
        }
        rule.waitUntil(10_000) { loans().size == 1 && paydays().size == 1 }
        tapTab("Utang")
        waitFor(payAllLabel(300_000))
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/flow_kinsenas_phone.png")

        val payAll = rule.onNode(hasText(payAllLabel(300_000)) and hasClickAction() and !hasAnyAncestor(isDialog()))
        payAll.performScrollTo().assertIsDisplayed()
        val button = payAll.fetchSemanticsNode().boundsInRoot
        val tabTop = rule.onNode(hasText("Utang") and isSelectable()).fetchSemanticsNode().boundsInRoot.top
        assertTrue("Pay all (bottom ${button.bottom}) must not sit under the tab bar (top $tabTop)", button.bottom <= tabTop)
        payAll.performClick()
        waitFor("Pay this kinsenas?")
        rule.onNode(hasText(payAllLabel(300_000)) and hasClickAction() and hasAnyAncestor(isDialog())).assertIsDisplayed().performClick()
        rule.waitUntil(10_000) {
            runBlocking { container.database.transactionDao().observeRecent(5).first() }.any { it.purpose == TxPurpose.LOAN_PAYMENT }
        }
    }
}
