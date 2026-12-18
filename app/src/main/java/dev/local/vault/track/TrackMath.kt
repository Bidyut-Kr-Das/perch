package dev.local.vault.track

import dev.local.vault.data.BalanceCard
import dev.local.vault.data.Card
import dev.local.vault.data.Entry
import dev.local.vault.data.EntryKind
import dev.local.vault.data.Loan
import dev.local.vault.data.LoanCard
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

    /** Divides by the highest fare so the estimate errs low. */
    fun ridesLeft(c: BalanceCard, entries: List<Entry>): Int? {
        val fare = c.faresPaise.maxOrNull()?.takeIf { it > 0 } ?: return null
        return (balance(c, entries) / fare).toInt().coerceAtLeast(0)
    }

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
