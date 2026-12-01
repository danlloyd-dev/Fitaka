package com.pitakaview.app.assistant

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.pitakaview.app.data.db.dao.LoanWithPaid
import com.pitakaview.app.data.db.entity.CategoryEntity
import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.domain.EntryKind
import com.pitakaview.app.domain.LoanDirection
import com.pitakaview.app.domain.LoanMath
import com.pitakaview.app.domain.LoanPlan
import com.pitakaview.app.domain.Peso
import com.pitakaview.app.domain.importing.ImportPlanner
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A payment toward one of the owner's loans, read from a screenshot: it opens the payment form filled in. */
@Serializable
data class MoveDraft(
    val amountCentavos: Long? = null,
    val dateEpochDay: Long? = null,
    val note: String = "",
    /** A picture waiting to be kept with the entry when it is saved (the screenshot it was read from). */
    val receiptFile: String? = null,
    /** The owner's wallet the payment was made from, when the screen names it (GCash, MariBank...). */
    val fromWalletId: Long? = null,
    /** The chat card this draft came from, so the card can say it was saved. */
    val offerId: String? = null,
)

/** A new loan read from a loan app's screen: it opens the loan form filled in, for the owner to check and save. */
@Serializable
data class LoanDraft(
    val direction: LoanDirection = LoanDirection.I_OWE,
    val who: String = "",
    val amountCentavos: Long? = null,
    val totalCentavos: Long? = null,
    val plan: LoanPlan = LoanPlan.NO_DATE,
    val installmentCentavos: Long? = null,
    val payments: Int? = null,
    /** The first payment's date (a loan paid in installments), or the one due date. */
    val firstDueEpochDay: Long? = null,
    val startEpochDay: Long? = null,
    /** Twice a month: the two days of the month. */
    val firstDay: Int? = null,
    val secondDay: Int? = null,
    /** Installments already paid before the loan was added to Fitaka. */
    val paidCount: Int? = null,
    val receiptFile: String? = null,
    /** The owner's wallet the borrowed money came into, when the screen names it. */
    val walletId: Long? = null,
    /** The chat card this draft came from, so the card can say it was saved. */
    val offerId: String? = null,
    /** The platform the loan is grouped under on Utang ("SPayLater"); null leaves the form's box as it is. */
    val platform: String? = null,
    /** No money came into a wallet (a pay-later bill: the money went to the purchases), so "No wallet" is picked. */
    val noWallet: Boolean = false,
)

/**
 * Something the chat offers to open, filled in: a plain entry, a payment toward a loan, or a new loan. Saved with
 * past chats, so a reopened chat can still open it.
 */
@Serializable
sealed interface Offer {
    val summary: String

    /** Opened, checked and saved by the owner: the card says so instead of offering it again. */
    val saved: Boolean

    @Serializable @SerialName("entry")
    data class Entry(val draft: EntryDraft, override val summary: String, override val saved: Boolean = false) : Offer

    @Serializable @SerialName("payment")
    data class Payment(val loanId: Long, val loanName: String, val draft: MoveDraft, override val summary: String, override val saved: Boolean = false) : Offer

    /** A new loan, or with [loanId] the one already in Fitaka that [draft] changes (a bill read again with another amount). */
    @Serializable @SerialName("loan")
    data class Loan(val draft: LoanDraft, override val summary: String, override val saved: Boolean = false, val loanId: Long? = null) : Offer
}

/** The id the chat gave this offer; its draft carries it into the form. */
val Offer.offerId: String?
    get() = when (this) {
        is Offer.Entry -> draft.offerId
        is Offer.Payment -> draft.offerId
        is Offer.Loan -> draft.offerId
    }

/** This offer with [id], for the form it opens to say back when it was saved. */
fun Offer.withId(id: String): Offer = when (this) {
    is Offer.Entry -> copy(draft = draft.copy(offerId = id))
    is Offer.Payment -> copy(draft = draft.copy(offerId = id))
    is Offer.Loan -> copy(draft = draft.copy(offerId = id))
}

fun Offer.markedSaved(): Offer = when (this) {
    is Offer.Entry -> copy(saved = true)
    is Offer.Payment -> copy(saved = true)
    is Offer.Loan -> copy(saved = true)
}

/**
 * Forms opened from the chat's offers say here when they were saved (by the offer's id), so the chat, open underneath,
 * marks its card saved (owner, 2026-11-30). Kept for the app's run, so a chat that looks later still sees it.
 */
class OfferResults {
    private val ids = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())
    val saved: kotlinx.coroutines.flow.StateFlow<Set<String>> get() = ids

    fun saved(id: String) {
        ids.value = ids.value + id
    }
}

/** What a screenshot turned out to be. [notes] are said under it: what to check, or what did not add up. */
data class ScreenshotResult(val words: String, val offers: List<Offer>, val notes: List<String> = emptyList())

/**
 * What the model is asked to copy from a screenshot, and how Fitaka turns that into entries. The model only
 * transcribes what is on the screen (constrained to [SCHEMA]); every sum, count and date here is Fitaka's.
 * Shaped on the owner's own loan apps (2026-11-30): one shows the total and "6 of 12 paid"; one lists only the
 * payments still to come; one shows the amount borrowed and "installment x 12" paid twice a month; one lists
 * every payment, numbered, with Paid or Unpaid, the last a few centavos different.
 */
object ScreenshotPlans {
    const val SYSTEM = "You copy what a screenshot from a Philippine payment, bank, e-wallet or loan app shows. " +
        "Read the whole screen, every part from top to bottom: amounts, dates, names, numbers and every row of a list. " +
        "Copy numbers and dates exactly as shown; leave out anything not on the screen. Answer only with the JSON asked for."

    /** [parts]: how many pieces the screenshot was cut into (Pictures.parts), top to bottom. */
    fun prompt(today: LocalDate, parts: Int = 1): String = buildString {
        append("Today is $today. ")
        if (parts > 1) {
            append("The screenshot comes in $parts parts, from top to bottom, that overlap a little: read them as one screen, ")
            append("and list a row that shows in two parts only once. ")
        }
        append("What does it show? kind: spending, income or transfer for one payment or receipt (transfer only between the owner's own ")
        append("wallets or banks); loan_payment for a payment made toward a loan; loan for a loan's details or repayment schedule; ")
        append("bill for the monthly bill of a pay-later or credit account (SPayLater, GGives, Atome, a credit card) that adds up several purchases ")
        append("into one amount due this month; not_money otherwise. ")
        append("For a bill: amount_due is the whole amount due this month (not a minimum payment), due_date when it is due, ")
        append("lender the pay-later service (SPayLater for Shopee's). ")
        append("category: of the owner's categories, the one that fits a spending or an income best. ")
        append("app: the e-wallet or bank app the screen is from (GCash for GLoan and GGives, MariBank for MariLoan, Maya, SeaBank, or a bank's name). ")
        append("from_account and to_account: the wallet, bank or account the money left, and the one it arrived at, as shown. ")
        append("what: what it was for; who: the store, person or lender; reference: the reference or transaction number; fee: a fee shown apart from the amount. ")
        append("Dates as YYYY-MM-DD. For a loan schedule, copy every payment row you can see, with its date, amount and whether it is paid.")
    }

    private fun num() = JsonObject().apply { addProperty("type", "number") }
    private fun int() = JsonObject().apply { addProperty("type", "integer") }
    private fun str() = JsonObject().apply { addProperty("type", "string") }

    /** The schema without the owner's categories (category is then free text). */
    val SCHEMA: String get() = schema(emptyList())

    /**
     * The JSON the model's answer is held to. Only kind is required: a screen shows what it shows. [categories] are
     * the owner's category names: the model picks one of them, so the entry's category box is filled in.
     */
    fun schema(categories: List<String>): String = JsonObject().apply {
        addProperty("type", "object")
        add(
            "properties",
            JsonObject().apply {
                add("kind", str().apply { add("enum", JsonArray().apply { listOf("spending", "income", "transfer", "loan_payment", "loan", "bill", "not_money").forEach(::add) }) })
                add("amount_due", num()); add("due_date", str())
                add("amount", num()); add("date", str()); add("what", str()); add("who", str()); add("app", str())
                add("category", if (categories.isEmpty()) str() else str().apply { add("enum", JsonArray().apply { categories.forEach(::add) }) })
                add("from_account", str()); add("to_account", str()); add("reference", str()); add("fee", num())
                add("lender", str()); add("borrowed", num()); add("total_to_pay", num()); add("interest_and_fees", num())
                add("installment", num()); add("installments", int()); add("installments_paid", int())
                add("amount_paid", num()); add("remaining", num()); add("next_due_date", str()); add("start_date", str())
                add(
                    "schedule",
                    JsonObject().apply {
                        addProperty("type", "array")
                        add(
                            "items",
                            JsonObject().apply {
                                addProperty("type", "object")
                                add("properties", JsonObject().apply { add("date", str()); add("amount", num()); add("paid", JsonObject().apply { addProperty("type", "boolean") }) })
                            },
                        )
                    },
                )
            },
        )
        add("required", JsonArray().apply { add("kind") })
    }.toString()

    /** One payment row of a loan's schedule. */
    data class Row(val date: LocalDate, val amountCentavos: Long, val paid: Boolean?)

    /**
     * Turns the model's [json] into what to offer. [wallets], [expense]/[income] categories and [openLoans] are the
     * owner's, so names can be matched; [receiptFile] is the screenshot, offered as the entry's picture.
     */
    fun plan(
        json: String,
        today: LocalDate,
        wallets: List<WalletEntity>,
        expense: List<CategoryEntity>,
        income: List<CategoryEntity>,
        openLoans: List<LoanWithPaid>,
        receiptFile: String? = null,
    ): ScreenshotResult {
        val o = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull() ?: return ScreenshotResult(CANNOT_READ, emptyList())
        return when (o.text("kind")) {
            "spending", "income", "transfer" -> entry(o, today, wallets, expense, income, receiptFile)
            "loan_payment" -> payment(o, today, openLoans, receiptFile, wallets)
            "loan" -> loan(o, today, receiptFile, wallets)
            "bill" -> bill(o, today, openLoans, receiptFile)
            else -> ScreenshotResult(NOT_MONEY, emptyList())
        }
    }

    /**
     * A pay-later account's monthly bill (owner, 2026-12-01: SPayLater stacks purchases into one bill a month; "One
     * SPayLater account", read from "the monthly bill"). Each bill is a loan with one due date, named after its
     * service and due day and grouped under the service on Utang, so one payment pays it and reminders and the
     * calendar know it. No wallet: the money went to the purchases. The same bill read again is never added twice:
     * with the same amount it is already there; with another, the bill already there is opened to be changed.
     */
    fun bill(o: JsonObject, today: LocalDate, openLoans: List<LoanWithPaid>, receiptFile: String?): ScreenshotResult {
        val amount = o.centavos("amount_due") ?: o.centavos("amount") ?: return ScreenshotResult(NO_AMOUNT, emptyList())
        val due = o.date("due_date") ?: o.date("next_due_date")
        val service = (o.text("lender") ?: o.text("app") ?: o.text("who") ?: "Pay later").take(30)
        val name = billName(service, due)
        val same = due?.let { openLoans.firstOrNull { it.loan.direction == LoanDirection.I_OWE && it.loan.counterparty.equals(name, ignoreCase = true) } }
        if (same != null && same.loan.totalPayableCentavos == amount) {
            return ScreenshotResult("This bill is already in Fitaka: $name, ${Peso.format(amount)}.", emptyList())
        }
        val notes = buildList {
            if (due == null) add("Pick the due date: the screen does not show it.")
            add(CHECK)
        }
        val draft = LoanDraft(
            who = name, amountCentavos = amount, totalCentavos = amount,
            plan = if (due != null) LoanPlan.ONE_DATE else LoanPlan.NO_DATE, firstDueEpochDay = due?.toEpochDay(),
            // A bill already there keeps the day it was added.
            startEpochDay = today.toEpochDay().takeIf { same == null }, receiptFile = receiptFile, platform = service, noWallet = same == null,
        )
        return if (same == null) {
            ScreenshotResult(READ, listOf(Offer.Loan(draft, "$name: ${Peso.format(amount)}")), notes)
        } else {
            ScreenshotResult(
                "This bill is already in Fitaka, at ${Peso.format(same.loan.totalPayableCentavos)}. Here is what the screenshot says.",
                listOf(Offer.Loan(draft, "$name: now ${Peso.format(amount)}", loanId = same.loan.id)),
                notes,
            )
        }
    }

    private val billDay = java.time.format.DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)

    /** "SPayLater bill due Dec 5": each month's bill has a name of its own, so the same bill is known again. */
    fun billName(service: String, due: LocalDate?): String = if (due == null) "$service bill" else "$service bill due ${billDay.format(due)}"

    private fun entry(o: JsonObject, today: LocalDate, wallets: List<WalletEntity>, expense: List<CategoryEntity>, income: List<CategoryEntity>, receiptFile: String?): ScreenshotResult {
        val kind = when (o.text("kind")) {
            "income" -> EntryKind.INCOME
            "transfer" -> EntryKind.TRANSFER
            else -> EntryKind.EXPENSE
        }
        val amount = o.centavos("amount") ?: return ScreenshotResult(NO_AMOUNT, emptyList())
        val words = listOfNotNull(o.text("what"), o.text("who")).joinToString(" ").trim()
        val categories = if (kind == EntryKind.INCOME) income else expense
        // The model's pick among the owner's own categories; else the word list imports use (Other when it knows none).
        val picked = o.text("category")?.let { name -> categories.firstOrNull { it.name.equals(name, ignoreCase = true) } }
        val category = if (kind == EntryKind.TRANSFER || categories.isEmpty()) null else
            picked ?: categories.firstOrNull { it.id == ImportPlanner.guessCategory(words, categories) }
        // Where the money left and arrived, as the screen names them; the app the screen is from stands in for the
        // owner's side when an account is not named (GCash for a GCash receipt).
        val app = o.text("app")
        val from = if (kind == EntryKind.INCOME) null else (o.text("from_account") ?: app)?.let { WalletNames.best(it, wallets) }
        val to = when (kind) {
            EntryKind.INCOME -> (o.text("to_account") ?: app)?.let { WalletNames.best(it, wallets) }
            EntryKind.TRANSFER -> o.text("to_account")?.let { WalletNames.best(it, wallets) }?.takeIf { it.id != from?.id }
            else -> null
        }
        val date = o.date("date")?.takeIf { it <= today } ?: today
        val draft = EntryDraft(
            kind = kind, amountCentavos = amount, categoryId = category?.id,
            fromWalletId = from?.id, toWalletId = to?.id,
            note = note(words, o), dateEpochDay = date.takeIf { it != today }?.toEpochDay(), receiptFile = receiptFile,
        )
        val shownWallet = if (kind == EntryKind.INCOME) to else from
        val summary = EntryDraftText.describe(draft, category?.name, shownWallet?.name, to?.name.takeIf { kind == EntryKind.TRANSFER }, today)
        return ScreenshotResult(READ, listOf(Offer.Entry(draft, summary)), listOf(CHECK))
    }

    private fun payment(o: JsonObject, today: LocalDate, openLoans: List<LoanWithPaid>, receiptFile: String?, wallets: List<WalletEntity>): ScreenshotResult {
        val amount = o.centavos("amount") ?: return ScreenshotResult(NO_AMOUNT, emptyList())
        val date = o.date("date")?.takeIf { it <= today } ?: today
        val names = listOfNotNull(o.text("lender"), o.text("who"), o.text("what"), o.text("to_account"), o.text("app"))
        val iOwe = openLoans.filter { it.loan.direction == LoanDirection.I_OWE }
        // The loan whose name the screen mentions; else, with one loan only, that one; else the owner picks.
        val matched = iOwe.filter { row -> names.any { n -> row.loan.counterparty.contains(n, ignoreCase = true) || n.contains(row.loan.counterparty, ignoreCase = true) } }
        val choices = matched.ifEmpty { iOwe }.take(MAX_CHOICES)
        if (choices.isEmpty()) return ScreenshotResult("This looks like a loan payment of ${Peso.format(amount)}, but you have no open loans to put it toward.", emptyList())
        val wallet = (o.text("from_account") ?: o.text("app"))?.let { WalletNames.best(it, wallets) }
        val draft = MoveDraft(amount, date.takeIf { it != today }?.toEpochDay(), note(o.text("what").orEmpty(), o), receiptFile, fromWalletId = wallet?.id)
        val offers = choices.map { Offer.Payment(it.loan.id, it.loan.counterparty, draft, "a payment of ${Peso.format(amount)} toward ${it.loan.counterparty}") }
        val words = if (choices.size == 1) READ else
            "This looks like a loan payment of ${Peso.format(amount)}. Which loan is it for?"
        return ScreenshotResult(words, offers, listOf(CHECK))
    }

    /**
     * A loan's details or schedule. Fitaka works out the plan from whatever the screen gave, in this order of trust:
     * the schedule's rows (dates and amounts as listed), then the screen's own totals and counts.
     */
    fun loan(o: JsonObject, today: LocalDate, receiptFile: String?, wallets: List<WalletEntity> = emptyList()): ScreenshotResult {
        val rows = o.rows()
        val notes = mutableListOf<String>()
        val count = o.int("installments")
        val listedAll = count != null && rows.size == count || count == null && rows.any { it.paid == true }
        val installment = o.centavos("installment") ?: rows.map { it.amountCentavos }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        val total = o.centavos("total_to_pay")
            ?: rows.takeIf { listedAll }?.sumOf { it.amountCentavos }
            ?: o.centavos("borrowed")?.let { b -> o.centavos("interest_and_fees")?.let { b + it } }
            ?: o.centavos("amount_paid")?.let { p -> o.centavos("remaining")?.let { p + it } }
            ?: (if (installment != null && count != null) installment * count else null)
            ?: o.centavos("remaining")
            ?: rows.sumOf { it.amountCentavos }.takeIf { it > 0 }
        val payments = count ?: (if (total != null && installment != null) LoanMath.installmentCount(total, installment).toInt() else rows.size.takeIf { it > 0 })
        val paid = o.int("installments_paid")
            ?: rows.takeIf { listedAll }?.count { it.paid == true }
            ?: (if (installment != null) o.centavos("amount_paid")?.let { ((it + installment / 2) / installment).toInt() } else null)
            ?: (if (payments != null && installment != null) o.centavos("remaining")?.let { r -> (payments - LoanMath.installmentCount(r, installment).toInt()).coerceAtLeast(0) } else null)
            ?: 0

        // Twice a month when two payments fall in one month, or the rows are about two weeks apart.
        val sorted = rows.sortedBy { it.date }
        val gaps = sorted.zipWithNext { a, b -> ChronoUnit.DAYS.between(a.date, b.date) }
        val twice = gaps.isNotEmpty() && gaps.sorted()[gaps.size / 2] in 10..20
        val plan = when {
            installment != null && (payments ?: 0) > 1 -> if (twice) LoanPlan.TWICE_A_MONTH else LoanPlan.MONTHLY
            o.date("next_due_date") != null || sorted.isNotEmpty() -> LoanPlan.ONE_DATE
            else -> LoanPlan.NO_DATE
        }
        // The days of the month: the usual day in each half of the month (a lender moves a payment off a weekend).
        fun usual(days: List<Int>) = days.groupingBy { it }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key }).firstOrNull()?.key
        val firstDay = if (twice) usual(sorted.map { it.date.dayOfMonth }.filter { it <= 15 }) else null
        val secondDay = if (twice) usual(sorted.map { it.date.dayOfMonth }.filter { it > 15 }) else null

        // The first payment's date: the first row when the schedule starts at the first payment, else worked back from the next one due.
        val next = o.date("next_due_date") ?: sorted.firstOrNull { it.paid != true }?.date
        val startShown = o.date("start_date")
        val first = when {
            listedAll && sorted.isNotEmpty() -> sorted.first().date
            // Paid rows that begin within a month and a half of the loan's start: the list starts at the first payment.
            sorted.firstOrNull()?.paid == true && startShown != null && ChronoUnit.DAYS.between(startShown, sorted.first().date) in 1..45 -> sorted.first().date
            next != null && plan == LoanPlan.MONTHLY -> next.minusMonths(paid.toLong())
            next != null && plan == LoanPlan.TWICE_A_MONTH -> stepBack(next, paid, firstDay ?: 15, secondDay ?: 31)
            else -> next
        }
        val start = startShown ?: first?.minusMonths(1)
        val who = o.text("lender") ?: o.text("app") ?: o.text("who") ?: ""

        // Do the numbers agree with each other? Said, never fixed by guessing.
        if (total != null && installment != null && payments != null && payments > 1) {
            val last = total - (payments - 1L) * installment
            if (last <= 0 || kotlin.math.abs(last - installment) * 2 > installment) notes += "The total and the payments do not add up (${payments} payments of ${Peso.format(installment)} is not ${Peso.format(total)}). Check them."
        }
        val left = o.centavos("remaining")
        if (left != null && total != null && installment != null && paid > 0 && kotlin.math.abs(total - paid * installment - left) > payments.orZero()) {
            notes += "What is left on the screen (${Peso.format(left)}) does not match $paid payments made. Check the payments already paid."
        }
        if (o.centavos("borrowed") == null) notes += "Type how much you borrowed: the screen does not show it."
        notes += CHECK

        val draft = LoanDraft(
            who = who.take(60), amountCentavos = o.centavos("borrowed"), totalCentavos = total, plan = plan,
            installmentCentavos = installment.takeIf { plan == LoanPlan.MONTHLY || plan == LoanPlan.TWICE_A_MONTH },
            payments = payments, firstDueEpochDay = first?.toEpochDay(), startEpochDay = start?.takeIf { it <= today }?.toEpochDay(),
            firstDay = firstDay, secondDay = secondDay, paidCount = paid.takeIf { it > 0 }, receiptFile = receiptFile,
            walletId = (o.text("to_account") ?: o.text("app"))?.let { WalletNames.best(it, wallets) }?.id,
        )
        val summary = buildString {
            append("a loan from ${who.ifBlank { "a lender" }}")
            total?.let { append(" of ${Peso.format(it)} to pay back") }
            if (payments != null && installment != null && plan != LoanPlan.ONE_DATE) {
                append(", $payments payments of ${Peso.format(installment)}")
                append(if (plan == LoanPlan.TWICE_A_MONTH) " twice a month" else " a month")
            }
            if (paid > 0) append(", $paid already paid")
        }
        return ScreenshotResult(READ, listOf(Offer.Loan(draft, summary)), notes)
    }

    private fun Int?.orZero() = (this ?: 0).toLong()

    /** The note: what it was for, then the reference number and a separate fee when the screen shows them. */
    private fun note(words: String, o: JsonObject): String = listOfNotNull(
        words.trim().takeIf { it.isNotEmpty() },
        o.text("reference")?.let { "Ref. $it" },
        o.centavos("fee")?.let { "fee ${Peso.format(it)}" },
    ).joinToString(", ").take(120)

    /** [steps] payment days before [from], twice a month on [early] and [late] (the late one 31 = the month's last day). */
    private fun stepBack(from: LocalDate, steps: Int, early: Int, late: Int): LocalDate {
        var d = from
        repeat(steps) {
            d = if (d.dayOfMonth > early) d.withDayOfMonth(early)
            else d.minusMonths(1).let { m -> m.withDayOfMonth(minOf(late, m.lengthOfMonth())) }
        }
        return d
    }

    const val CHECK = "Read from your screenshot: check every part before you save."

    /** The words of the answer: what was read is on the card under them, said once. */
    const val READ = "Here is what I read from your screenshot."
    const val CANNOT_READ = "I could not read that screenshot. Try one that shows the amount clearly."
    const val NOT_MONEY = "That screenshot does not look like a payment, a receipt or a loan."
    const val NO_AMOUNT = "I could not find an amount on that screenshot."
    private const val MAX_CHOICES = 5

    // --- Reading the model's JSON leniently: a field that is missing, empty or nonsense counts as not shown. ---

    private fun JsonObject.field(key: String): JsonElement? = get(key)?.takeIf { it.isJsonPrimitive }

    private fun JsonObject.text(key: String): String? =
        field(key)?.asString?.trim()?.takeIf { it.isNotEmpty() }?.let { if (key == "kind") it.lowercase(Locale.ROOT) else it }

    private fun JsonObject.int(key: String): Int? = field(key)?.let { runCatching { it.asDouble.toInt() }.getOrNull() }?.takeIf { it in 1..600 }

    /** Pesos as the model gave them (a number, or words like "PHP 1,234.50"), in centavos; null unless above zero and believable. */
    private fun JsonObject.centavos(key: String): Long? = field(key)?.let { centavos(it) }

    private fun centavos(e: JsonElement): Long? {
        val p = e.asJsonPrimitive
        val c = if (p.isNumber) runCatching { BigDecimal(p.asString).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact() }.getOrNull()
        else AmountGuard.find("₱" + p.asString.replace(Regex("(?i)php|₱|p(?=\\d)"), "").trim()).firstOrNull()
        return c?.takeIf { it in 1..MAX_CENTAVOS }
    }

    private fun JsonObject.date(key: String): LocalDate? = text(key)?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }

    private fun JsonObject.rows(): List<Row> = (get("schedule")?.takeIf { it.isJsonArray }?.asJsonArray ?: JsonArray()).mapNotNull { e ->
        val r = e.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
        val date = r.date("date") ?: return@mapNotNull null
        val amount = r.field("amount")?.let { centavos(it) } ?: return@mapNotNull null
        Row(date, amount, r.get("paid")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean)
    }.groupBy { it.date to it.amountCentavos }.map { (_, same) -> same.firstOrNull { it.paid != null } ?: same.first() }

    /** ₱100,000,000.00: nothing on a phone screen in this app is more; a bigger number is a misreading. */
    private const val MAX_CENTAVOS = 10_000_000_000L
}
