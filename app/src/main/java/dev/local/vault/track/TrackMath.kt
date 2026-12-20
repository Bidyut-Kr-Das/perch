package dev.local.vault.track

import dev.local.vault.data.BalanceCard
import dev.local.vault.data.Card
import dev.local.vault.data.Entry
import dev.local.vault.data.EntryKind
import dev.local.vault.data.Loan
import dev.local.vault.data.LoanCard
import dev.local.vault.data.PayCard
import dev.local.vault.data.TrackData
import dev.local.vault.loans.LoanMath
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** Everything shown is derived from the log, so balances and totals always agree. */
object TrackMath {
    fun loanOf(c: LoanCard, entries: List<Entry>): Loan =
        c.loan.copy(paid = entries.filter { it.cardId == c.id && it.kind == EntryKind.SPEND }.mapNotNull { it.settles }.toSet())

    fun loans(t: TrackData): List<Loan> = t.cards.filterIsInstance<LoanCard>().map { loanOf(it, t.entries) }

    fun balance(c: BalanceCard, entries: List<Entry>): Long = c.openingPaise + entries.filter { it.cardId == c.id }
        .sumOf { if (it.kind == EntryKind.SPEND) it.amountPaise else -it.amountPaise }

    /** The fare tapped most often (the earlier button on a tie), or the first fare button before any ride. */
    fun usualFare(c: BalanceCard, entries: List<Entry>): Long? {
        val fares = c.faresPaise.filter { it > 0 }.ifEmpty { return null }
        val counts = entries.filter { it.cardId == c.id && it.kind == EntryKind.RIDE }.groupingBy { it.amountPaise }.eachCount()
        return fares.maxBy { counts[it] ?: 0 }
    }

    fun ridesLeft(c: BalanceCard, entries: List<Entry>): Int? {
        val fare = usualFare(c, entries) ?: return null
        return (balance(c, entries) / fare).toInt().coerceAtLeast(0)
    }

    /** Low means the balance cannot cover a round trip at the usual fare. */
    fun isLow(c: BalanceCard, entries: List<Entry>): Boolean = ridesLeft(c, entries)?.let { it < c.lowRides } ?: false

    /** A payment is a loan EMI or a settled pay card: what the Paid list shows and can undo. */
    fun isPayment(t: TrackData, e: Entry): Boolean = e.kind == EntryKind.SPEND && when (t.cards.firstOrNull { it.id == e.cardId }) {
        is LoanCard -> e.settles != null
        is PayCard -> true
        else -> false
    }

    /**
     * When a payment leaves the Paid list: a month after it, or for a loan a month after its last EMI was due or paid,
     * whichever is later, so a late or mistaken final swipe stays undoable. Null while the loan runs.
     */
    fun clearsOn(t: TrackData, e: Entry): LocalDate? = when (val c = t.cards.firstOrNull { it.id == e.cardId }) {
        is LoanCard -> loanOf(c, t.entries).let { l ->
            if (LoanMath.emisLeft(l) > 0) null
            else maxOf(LoanMath.dueDate(l, l.endMonth), t.entries.filter { it.cardId == c.id && it.settles != null }.maxOf { it.date }).plusMonths(1)
        }
        else -> e.date.plusMonths(1)
    }

    /** Newest first (same day: the later one first). Leaving the list never changes spending totals: the entries stay in the log. */
    fun paidLog(t: TrackData, today: LocalDate): List<Entry> = t.entries.asReversed()
        .filter { isPayment(t, it) && clearsOn(t, it).let { d -> d == null || !today.isAfter(d) } }
        .sortedByDescending { it.date }

    fun monthSpend(entries: List<Entry>, m: YearMonth): List<Entry> =
        entries.filter { it.kind == EntryKind.SPEND && YearMonth.from(it.date) == m }

    fun breakdown(entries: List<Entry>, m: YearMonth, cards: List<Card>): List<Pair<String, Long>> {
        val byId = cards.associateBy { it.id }
        return monthSpend(entries, m).groupBy { e ->
            when (val c = e.cardId?.let(byId::get)) {
                is LoanCard -> "EMIs"
                null -> if (e.cardId == null) "Other" else e.cardName
                else -> c.name
            }
        }.map { (label, list) -> label to list.sumOf { it.amountPaise } }.sortedByDescending { it.second }
    }

    fun nextPayDue(due: LocalDate): LocalDate = due.plusMonths(1)

    /** Old loans become cards; each paid month becomes a SPEND entry dated on its due date (the real date is unknown). */
    fun migrate(loans: List<Loan>): TrackData = TrackData(
        cards = loans.map { LoanCard(it.copy(paid = emptySet())) },
        entries = loans.flatMap { l ->
            l.paid.sorted().map { m ->
                Entry(UUID.randomUUID().toString(), l.emiPaise, LoanMath.dueDate(l, m), EntryKind.SPEND, l.id, l.lender, m, "EMI")
            }
        },
    )
}
