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
import com.pitakaview.app.domain.MonthlyBills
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

/** One value read off a screenshot, as the chat lists it: "Amount due", "₱3,215.50"; [unsure] when it was hard to read. */
@Serializable
data class ReadValue(val label: String, val value: String, val unsure: Boolean = false)

/**
 * What a screenshot turned out to be. [notes] are said under it: what to check, or what did not add up. [read]: every
 * value read off the screen, before Fitaka worked anything out (owner, 2026-12-01: "List what it read").
 */
data class ScreenshotResult(val words: String, val offers: List<Offer>, val notes: List<String> = emptyList(), val read: List<ReadValue> = emptyList())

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
        append("For a bill: amount_due is the whole amount due this month, due_date when it is due, minimum_due a minimum payment ")
        append("if one is shown, outstanding_balance the whole balance still owed if shown (never put either of those in amount_due), ")
        append("lender the pay-later service (SPayLater for Shopee's). ")
        append("On a pay-later screen that lists several months' bills (upcoming bills), copy each month's bill into schedule with ")
        append("its due date and amount (and paid if shown); a total of several bills goes in outstanding_balance, never in amount_due. ")
        append("category: of the owner's categories, the one that fits a spending or an income best. ")
        append("app: the e-wallet or bank app the screen is from (GCash for GLoan and GGives, MariBank for MariLoan, Maya, SeaBank, or a bank's name). ")
        append("from_account and to_account: the wallet, bank or account the money left, and the one it arrived at, as shown. ")
        append("what: what it was for; who: the store, person or lender; reference: the reference or transaction number; fee: a fee shown apart from the amount. ")
        append("Copy each date exactly as the screen shows it (for example Dec 15, 2026 or 15/12/2026), with no year if it shows none. ")
        append("For a loan schedule, copy every payment row you can see, with its date, amount and whether it is paid. ")
        append("unsure: the names of the fields whose value you could not read clearly (small, blurred, cut off) or had to guess. ")
        append("leave a field out when the screen does not show it; never write a word like unsure or unknown as a field's value.")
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
                add("amount_due", num()); add("due_date", str()); add("minimum_due", num()); add("outstanding_balance", num())
                add("unsure", JsonObject().apply { addProperty("type", "array"); add("items", str()) })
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
        val result = when (o.text("kind")) {
            "spending", "income", "transfer" -> entry(o, today, wallets, expense, income, receiptFile)
            "loan_payment" -> payment(o, today, openLoans, receiptFile, wallets)
            // A schedule that is a different amount each month is one bill per month, never one loan with an equal payment.
            "loan" -> unequalSchedule(o, today, openLoans, receiptFile) ?: loan(o, today, receiptFile, wallets)
            "bill" -> bill(o, today, openLoans, receiptFile)
            else -> return ScreenshotResult(NOT_MONEY, emptyList())
        }
        val read = readValues(o, today)
        // What was hard to read is named where it shows on a form too (the note under "Fill in from a screenshot").
        val unsure = read.filter { it.unsure }.map { it.label.lowercase(Locale.ROOT) }
        val check = if (unsure.isEmpty()) emptyList() else listOf("Check the ${unsure.joinToString(", ")}: hard to read on the screen.")
        return result.copy(notes = check + result.notes, read = read)
    }

    /** The names of the fields the model said it was unsure of, and of dates that could have been another day. */
    fun unsureFields(o: JsonObject, today: LocalDate): Set<String> {
        val said = (o.get("unsure")?.takeIf { it.isJsonArray }?.asJsonArray ?: JsonArray())
            .mapNotNull { e -> e.takeIf { it.isJsonPrimitive }?.asString?.trim() }.toSet()
        val dates = listOf("date", "due_date", "next_due_date", "start_date").filter { o.dateUnsure(it, today) }
        return said + dates
    }

    private val shownDay = java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)

    /**
     * Every value read off the screen, in the order a person checks them, labelled as the screen means them. Only what
     * the screen showed; what Fitaka worked out is on the card instead.
     */
    fun readValues(o: JsonObject, today: LocalDate): List<ReadValue> {
        val unsure = unsureFields(o, today)
        fun money(key: String, label: String) = o.centavos(key)?.let { ReadValue(label, Peso.format(it), key in unsure) }
        fun day(key: String, label: String) = o.date(key, today)?.let { ReadValue(label, shownDay.format(it), key in unsure) }
        fun words(key: String, label: String) = o.text(key)?.let { ReadValue(label, it.take(40), key in unsure) }
        fun count(key: String, label: String) = o.int(key)?.let { ReadValue(label, it.toString(), key in unsure) }
        return when (o.text("kind")) {
            "spending", "income", "transfer" -> listOfNotNull(
                money("amount", "Amount"), day("date", "Date"), words("who", "Store or person"), words("what", "For"),
                words("from_account", "From"), words("to_account", "To"), words("reference", "Reference"), money("fee", "Fee"),
                words("category", "Category"),
            )
            "loan_payment" -> listOfNotNull(
                money("amount", "Amount"), day("date", "Date"), words("lender", "Lender"), words("from_account", "Paid from"),
                words("reference", "Reference"),
            )
            "loan" -> {
                val rows = o.rows(today)
                listOfNotNull(
                    words("lender", "Lender") ?: words("app", "App"), money("borrowed", "Borrowed"), money("total_to_pay", "Total to pay"),
                    money("interest_and_fees", "Interest and fees"), money("installment", "Each payment"), count("installments", "Payments"),
                    count("installments_paid", "Payments made"), money("amount_paid", "Paid so far"), money("remaining", "Left to pay"),
                    day("next_due_date", "Next due"), day("start_date", "Started"),
                    rows.takeIf { it.isNotEmpty() }?.let { r ->
                        val paid = r.count { it.paid == true }
                        ReadValue("Schedule", "${r.size} payments listed" + if (paid > 0) ", $paid paid" else "", "schedule" in unsure)
                    },
                    // A different amount each month: each one is listed, as it becomes a bill of its own.
                ) + rows.takeIf(::differsEachMonth).orEmpty().sortedBy { it.date }.map {
                    ReadValue("Due ${shownDay.format(it.date)}", Peso.format(it.amountCentavos) + if (it.paid == true) " (paid)" else "", "schedule" in unsure)
                }
            }
            "bill" -> {
                val rows = o.rows(today)
                val isTotal = rows.size >= 2 && o.centavos("amount_due") == rows.sumOf { it.amountCentavos }
                listOfNotNull(
                    words("lender", "Service") ?: words("app", "App"),
                    money("amount_due", if (isTotal) "Total of the bills" else "Amount due"),
                    // With several bills listed, each has its own day below.
                    day("due_date", "Due date").takeIf { rows.size < 2 },
                    money("minimum_due", "Minimum due"), money("outstanding_balance", "Whole balance"),
                ) + rows.takeIf { it.size >= 2 }.orEmpty().map {
                    ReadValue("Bill due ${shownDay.format(it.date)}", Peso.format(it.amountCentavos) + if (it.paid == true) " (paid)" else "", "schedule" in unsure)
                }
            }
            else -> emptyList()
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
        val (service, guessed) = billService(o, openLoans)
        val serviceNote = serviceNote(service, guessed)
        // Several months' bills listed (SPayLater's "Upcoming Bill", 2026-12-01): each one its own bill.
        val listed = o.rows(today)
        if (listed.size >= 2) return bills(o, listed, service, serviceNote, openLoans, receiptFile, today)
        // This month's whole amount due. A minimum payment or the whole balance is never taken for it: a wrong bill is worse
        // than one the owner types. "amount" only when it is not the minimum shown beside it.
        val minimum = o.centavos("minimum_due")
        val amount = o.centavos("amount_due") ?: listed.singleOrNull()?.amountCentavos ?: o.centavos("amount")?.takeIf { it != minimum }
            ?: return ScreenshotResult(
                o.centavos("outstanding_balance")?.let { "I could only find the whole balance (${Peso.format(it)}), not this month's bill. Try a screenshot of the bill itself." }
                    ?: NO_AMOUNT,
                emptyList(),
            )
        val due = o.date("due_date", today) ?: o.date("next_due_date", today) ?: listed.singleOrNull()?.date
        val name = billName(service, due)
        val same = due?.let { openLoans.firstOrNull { it.loan.direction == LoanDirection.I_OWE && it.loan.counterparty.equals(name, ignoreCase = true) } }
        if (same != null && same.loan.totalPayableCentavos == amount) {
            return ScreenshotResult("This bill is already in Fitaka: $name, ${Peso.format(amount)}.", emptyList())
        }
        val notes = buildList {
            if (due == null) add("Pick the due date: the screen does not show it.")
            addAll(serviceNote)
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

    private const val PAY_LATER = "Pay later"

    /** Said when the screen did not name the service a bill is from and Fitaka took one ([billService]). */
    private fun serviceNote(service: String, guessed: Boolean): List<String> = if (!guessed) emptyList() else listOf(
        if (service == PAY_LATER) "The screen does not name the service: type it in Platform (for example SPayLater)."
        else "The screen does not name the service: $service, as on your other bills. Change it in Platform if it is another.",
    )

    /** Payments within a peso of each other are the same payment: a lender's rounding, on the last one. */
    private const val SAME_PAYMENT_CENTAVOS = 100L

    const val EACH_ITS_OWN_BILL = "The payments are a different amount each month, so each one is its own bill."

    /**
     * Whether a schedule's payments are a different amount each month, not one payment repeated (owner, 2026-12-03: on
     * SPayLater "the pay is not fixed per month. its not divided on the total pay. each month has unique pay"). One
     * payment that differs from the usual one is the odd last payment of an ordinary loan; two that differ, or the two
     * of a two-payment schedule, are not.
     */
    fun differsEachMonth(rows: List<Row>): Boolean {
        if (rows.size < 2) return false
        val usual = rows.groupingBy { it.amountCentavos }.eachCount().maxByOrNull { it.value }?.key ?: return false
        val odd = rows.count { kotlin.math.abs(it.amountCentavos - usual) > SAME_PAYMENT_CENTAVOS }
        return odd >= 2 || (rows.size == 2 && odd == 1)
    }

    /**
     * A loan's schedule that is a different amount each month: each payment still to come is offered as a bill of its
     * own, at its own amount and due day (the owner's pick: one bill per month), where one loan would have been given
     * an equal payment the screen never showed. Null for any other schedule, which [loan] reads.
     */
    private fun unequalSchedule(o: JsonObject, today: LocalDate, openLoans: List<LoanWithPaid>, receiptFile: String?): ScreenshotResult? {
        val rows = o.rows(today)
        if (!differsEachMonth(rows)) return null
        val (service, guessed) = billService(o, openLoans)
        return bills(o, rows, service, listOf(EACH_ITS_OWN_BILL) + serviceNote(service, guessed), openLoans, receiptFile, today)
    }

    /**
     * The pay-later service a bill is from, and whether it was guessed: as the screen names it; Shopee's is SPayLater;
     * else the one service the owner's other bills are from; else "Pay later" (the owner types it in Platform).
     */
    private fun billService(o: JsonObject, openLoans: List<LoanWithPaid>): Pair<String, Boolean> {
        o.text("lender")?.let { return it.take(30) to false }
        val app = o.text("app") ?: o.text("who")
        if (app != null && app.contains("shopee", ignoreCase = true)) return "SPayLater" to false
        if (app != null) return app.take(30) to false
        val known = openLoans.filter { it.loan.direction == LoanDirection.I_OWE }
            .mapNotNull { Regex("^(.+?) bill(?: due .+)?$").find(it.loan.counterparty)?.groupValues?.get(1) }
            .filterNot(::isPlaceholder).distinct()
        return (known.singleOrNull() ?: PAY_LATER) to true
    }

    /**
     * Several months' bills listed on one screen: each one not paid yet is a bill of its own, with its own amount and due
     * day; a month already in Fitaka as it is is not offered again, and one with another amount opens that bill. A total
     * shown beside them (the sum of the bills) is said to be the total and is never a bill.
     */
    private fun bills(
        o: JsonObject,
        listed: List<Row>,
        service: String,
        serviceNote: List<String>,
        openLoans: List<LoanWithPaid>,
        receiptFile: String?,
        today: LocalDate,
    ): ScreenshotResult {
        val total = listed.sumOf { it.amountCentavos }
        val shownTotal = o.centavos("amount_due") ?: o.centavos("outstanding_balance")
        val offers = ArrayList<Offer>()
        var already = 0
        for (row in listed.filter { it.paid != true }.sortedBy { it.date }) {
            val name = billName(service, row.date)
            val same = openLoans.firstOrNull { it.loan.direction == LoanDirection.I_OWE && it.loan.counterparty.equals(name, ignoreCase = true) }
            if (same != null && same.loan.totalPayableCentavos == row.amountCentavos) {
                already++
                continue
            }
            val draft = LoanDraft(
                who = name, amountCentavos = row.amountCentavos, totalCentavos = row.amountCentavos, plan = LoanPlan.ONE_DATE,
                firstDueEpochDay = row.date.toEpochDay(), startEpochDay = today.toEpochDay().takeIf { same == null },
                receiptFile = receiptFile, platform = service, noWallet = same == null,
            )
            val summary = if (same == null) "$name: ${Peso.format(row.amountCentavos)}" else "$name: now ${Peso.format(row.amountCentavos)}"
            offers += Offer.Loan(draft, summary, loanId = same?.loan?.id)
        }
        val words = when {
            offers.isEmpty() -> "These bills are already in Fitaka."
            already > 0 -> "I read ${offers.size + already} bills; $already already in Fitaka. Save each other one you want to keep."
            else -> "I read ${offers.size} bills. Save each one you want to keep."
        }
        val notes = buildList {
            if (shownTotal != null && shownTotal == total) add("${Peso.format(shownTotal)} is the total of these ${listed.size} bills, not one bill.")
            addAll(serviceNote)
            add(CHECK)
        }
        return ScreenshotResult(words, offers, notes)
    }

    /** "SPayLater bill due Dec 5": the one name a bill has, read from a screenshot or typed by hand (MonthlyBills). */
    fun billName(service: String, due: LocalDate?): String = MonthlyBills.name(service, due)

    // --- A second look (owner, 2026-12-01: "wrong or missing values" on loan and pay-later screens) ---

    /** What each value asked for again is, in the model's words. */
    private val lookFor = linkedMapOf(
        "total_to_pay" to "the total to pay back, with interest and fees",
        "installment" to "the amount of each payment",
        "installments" to "how many payments there are in all",
        "remaining" to "what is left to pay",
        "next_due_date" to "the date of the next payment due",
        "amount_due" to "this month's whole amount due (not a minimum payment, not the whole balance)",
        "due_date" to "the date this bill is due",
    )

    /**
     * The key values a loan or a bill screen came back without, which Fitaka cannot work out from the rest: a loan's
     * total (and the payments that make it) and any date; a bill's amount due and due date. Empty when nothing key is
     * missing, or for any other kind of screen. Asked for once more (ScreenshotReader) before anything is offered.
     */
    fun missing(json: String, today: LocalDate): List<String> {
        val o = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull() ?: return emptyList()
        return when (o.text("kind")) {
            // A different amount each month: every bill has its own amount and day, as listed. Nothing key is missing.
            "loan" -> if (differsEachMonth(o.rows(today))) emptyList() else {
                val draft = (loan(o, today, null).offers.single() as Offer.Loan).draft
                buildList {
                    if (draft.totalCentavos == null) addAll(listOf("total_to_pay", "installment", "installments", "remaining"))
                    if (draft.firstDueEpochDay == null && o.date("start_date", today) == null) add("next_due_date")
                }
            }
            "bill" -> if (o.rows(today).isNotEmpty()) emptyList() else buildList {
                if (o.centavos("amount_due") == null) add("amount_due")
                if (o.date("due_date", today) == null && o.date("next_due_date", today) == null) add("due_date")
            }
            else -> emptyList()
        }
    }

    /** The prompt for a second look at the same screen, for [fields] only. */
    fun lookAgainPrompt(fields: List<String>, parts: Int = 1): String = buildString {
        if (parts > 1) append("The screenshot comes in $parts parts, from top to bottom, that overlap a little: read them as one screen. ")
        append("Look at this screen again, everywhere on it, for only these values: ")
        append(fields.joinToString("; ") { "$it: ${lookFor[it] ?: it}" })
        append(". Copy amounts and dates exactly as shown. Leave out any that is not on the screen; do not work one out. ")
        append("unsure: the names of the fields whose value you could not read clearly.")
    }

    /** The JSON a second look is held to: only [fields], and unsure. */
    fun lookAgainSchema(fields: List<String>): String = JsonObject().apply {
        addProperty("type", "object")
        add(
            "properties",
            JsonObject().apply {
                for (f in fields) add(f, if (f.endsWith("date")) str() else if (f == "installments") int() else num())
                add("unsure", JsonObject().apply { addProperty("type", "array"); add("items", str()) })
            },
        )
    }.toString()

    /** [first] with what [again] found filled into the values [first] left out (never over a value already read). */
    fun merge(first: String, again: String): String {
        val o = runCatching { JsonParser.parseString(first).asJsonObject }.getOrNull() ?: return first
        val more = runCatching { JsonParser.parseString(again).asJsonObject }.getOrNull() ?: return first
        for ((key, value) in more.entrySet()) {
            if (key == "unsure" || key == "kind") continue
            if (value.isJsonPrimitive && o.text(key) == null) o.add(key, value)
        }
        val unsure = JsonArray()
        (o.get("unsure")?.takeIf { it.isJsonArray }?.asJsonArray ?: JsonArray()).forEach(unsure::add)
        (more.get("unsure")?.takeIf { it.isJsonArray }?.asJsonArray ?: JsonArray()).forEach(unsure::add)
        if (unsure.size() > 0) o.add("unsure", unsure)
        return o.toString()
    }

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
        val date = o.date("date", today)?.takeIf { it <= today } ?: today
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
        val date = o.date("date", today)?.takeIf { it <= today } ?: today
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
        val rows = o.rows(today)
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
            o.date("next_due_date", today) != null || sorted.isNotEmpty() -> LoanPlan.ONE_DATE
            else -> LoanPlan.NO_DATE
        }
        // The days of the month: the usual day in each half of the month (a lender moves a payment off a weekend).
        fun usual(days: List<Int>) = days.groupingBy { it }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key }).firstOrNull()?.key
        val firstDay = if (twice) usual(sorted.map { it.date.dayOfMonth }.filter { it <= 15 }) else null
        val secondDay = if (twice) usual(sorted.map { it.date.dayOfMonth }.filter { it > 15 }) else null

        // The first payment's date: the first row when the schedule starts at the first payment, else worked back from the next one due.
        val next = o.date("next_due_date", today) ?: sorted.firstOrNull { it.paid != true }?.date
        val startShown = o.date("start_date", today)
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
        field(key)?.asString?.trim()?.takeIf { it.isNotEmpty() && !isPlaceholder(it) }?.let { if (key == "kind") it.lowercase(Locale.ROOT) else it }

    /**
     * A word a model writes where a value is not shown ("unsure", "unknown", "N/A"): no value at all. On the owner's
     * SPayLater screen (2026-12-01) the service was not named and "unsure" was taken for its name.
     */
    private val placeholders = setOf("unsure", "unknown", "not shown", "not visible", "not stated", "n/a", "na", "none", "null", "nil", "-", "?", "not sure", "unclear")

    fun isPlaceholder(value: String): Boolean = value.trim().lowercase(Locale.ROOT) in placeholders

    private fun JsonObject.int(key: String): Int? = field(key)?.let { runCatching { it.asDouble.toInt() }.getOrNull() }?.takeIf { it in 1..600 }

    /** Pesos as the model gave them (a number, or words like "PHP 1,234.50"), in centavos; null unless above zero and believable. */
    private fun JsonObject.centavos(key: String): Long? = field(key)?.let { centavos(it) }

    private fun centavos(e: JsonElement): Long? {
        val p = e.asJsonPrimitive
        val c = if (p.isNumber) runCatching { BigDecimal(p.asString).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact() }.getOrNull()
        else AmountGuard.find("₱" + p.asString.replace(Regex("(?i)php|₱|p(?=\\d)"), "").trim()).firstOrNull()
        return c?.takeIf { it in 1..MAX_CENTAVOS }
    }

    /** A date as the screen shows it, read by ShownDates; a date with no year is the one nearest to [near]. */
    private fun JsonObject.date(key: String, near: LocalDate): LocalDate? = text(key)?.let { ShownDates.parse(it, near)?.date }

    /** Whether [key]'s date could have been another day (day and month both 12 or less). */
    private fun JsonObject.dateUnsure(key: String, near: LocalDate): Boolean = text(key)?.let { ShownDates.parse(it, near)?.unsure } == true

    /** The schedule's rows; a row's date with no year is the one nearest to the row before (the first: today). */
    private fun JsonObject.rows(today: LocalDate): List<Row> {
        var near = today
        return rowsOf(this) { r -> r.date("date", near)?.also { near = it } }
    }

    private fun rowsOf(o: JsonObject, dateOf: (JsonObject) -> LocalDate?): List<Row> = (o.get("schedule")?.takeIf { it.isJsonArray }?.asJsonArray ?: JsonArray()).mapNotNull { e ->
        val r = e.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
        val date = dateOf(r) ?: return@mapNotNull null
        val amount = r.field("amount")?.let { centavos(it) } ?: return@mapNotNull null
        Row(date, amount, r.get("paid")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean)
    }.groupBy { it.date to it.amountCentavos }.map { (_, same) -> same.firstOrNull { it.paid != null } ?: same.first() }

    /** ₱100,000,000.00: nothing on a phone screen in this app is more; a bigger number is a misreading. */
    private const val MAX_CENTAVOS = 10_000_000_000L
}
