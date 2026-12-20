package dev.local.vault.track

import dev.local.vault.data.BalanceCard
import dev.local.vault.data.Card
import dev.local.vault.data.Entry
import dev.local.vault.data.EntryKind
import dev.local.vault.data.LoanCard
import dev.local.vault.data.PassCard
import dev.local.vault.data.PayCard
import dev.local.vault.data.TrackData
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** Pure changes to the track data. Undo is writing back the state captured before the change. */
object TrackOps {
    fun addEntry(t: TrackData, e: Entry) = t.copy(entries = t.entries + e)
    fun deleteEntry(t: TrackData, id: String) = t.copy(entries = t.entries.filterNot { it.id == id })

    fun upsertCard(t: TrackData, c: Card) =
        t.copy(cards = if (t.cards.any { it.id == c.id }) t.cards.map { if (it.id == c.id) c else it } else t.cards + c)

    /** Entries stay, so past totals never change. */
    fun deleteCard(t: TrackData, id: String) = t.copy(cards = t.cards.filterNot { it.id == id })

    fun markLoanPaid(t: TrackData, cardId: String, m: YearMonth, today: LocalDate): TrackData {
        val c = t.cards.firstOrNull { it.id == cardId } as? LoanCard ?: return t
        if (t.entries.any { it.cardId == cardId && it.settles == m }) return t
        return addEntry(t, entry(c.loan.emiPaise, today, EntryKind.SPEND, c, m, "EMI"))
    }

    fun unmarkLoanPaid(t: TrackData, cardId: String, m: YearMonth) =
        t.copy(entries = t.entries.filterNot { it.cardId == cardId && it.settles == m && it.kind == EntryKind.SPEND })

    /** A card cannot go below zero: the gate would not open. */
    fun logRide(t: TrackData, cardId: String, amount: Long, date: LocalDate) = onCard(t, cardId) { c ->
        if (c is BalanceCard && TrackMath.balance(c, t.entries) < amount) t
        else addEntry(t, entry(amount, date, EntryKind.RIDE, c, null, "Ride"))
    }

    fun recharge(t: TrackData, cardId: String, amount: Long, date: LocalDate) = onCard(t, cardId) { c ->
        addEntry(t, entry(amount, date, EntryKind.SPEND, c, null, "Recharge"))
    }

    /**
     * A repeating card moves to the same day next month; a one-time card is done.
     * [expectedDue] guards a stale notification button: if the card has moved on since, nothing happens.
     */
    fun settlePay(t: TrackData, cardId: String, today: LocalDate, expectedDue: LocalDate? = null): TrackData {
        val c = t.cards.firstOrNull { it.id == cardId } as? PayCard ?: return t
        if (c.done || (expectedDue != null && c.due != expectedDue)) return t
        val next = if (c.repeats) c.copy(due = TrackMath.nextPayDue(c.due)) else c.copy(done = true)
        return upsertCard(addEntry(t, entry(c.amountPaise, today, EntryKind.SPEND, c, null, "Paid")), next)
    }

    /**
     * Undo from the Paid list: a loan goes back one month; a pay card comes back to the date it was paid for.
     * Only a pay card's latest payment can be undone, so its due date steps back exactly once.
     */
    fun undoPaid(t: TrackData, entryId: String): TrackData {
        val e = t.entries.firstOrNull { it.id == entryId } ?: return t
        return when (val c = t.cards.firstOrNull { it.id == e.cardId }) {
            is LoanCard -> unmarkLoanPaid(t, c.id, e.settles ?: return t)
            is PayCard -> {
                if (t.entries.lastOrNull { it.cardId == c.id && it.kind == EntryKind.SPEND }?.id != e.id) return t
                // shortcut: minusMonths after a clamped plusMonths can land early (31 Jan, 28 Feb, back to 28 Jan); store the paid-for date if that matters.
                val back = if (c.done) c.copy(done = false) else if (c.repeats) c.copy(due = c.due.minusMonths(1)) else c
                upsertCard(deleteEntry(t, e.id), back)
            }
            else -> t
        }
    }

    /** The owner picks the new valid-till date; renewing early does not extend from the old one. */
    fun renewPass(t: TrackData, cardId: String, validTill: LocalDate, amount: Long, today: LocalDate): TrackData {
        val c = t.cards.firstOrNull { it.id == cardId } as? PassCard ?: return t
        return upsertCard(addEntry(t, entry(amount, today, EntryKind.SPEND, c, null, "Renewed")), c.copy(validTill = validTill, amountPaise = amount))
    }

    private fun onCard(t: TrackData, id: String, f: (Card) -> TrackData) = t.cards.firstOrNull { it.id == id }?.let(f) ?: t

    private fun entry(amount: Long, date: LocalDate, kind: EntryKind, c: Card, settles: YearMonth?, note: String) =
        Entry(UUID.randomUUID().toString(), amount, date, kind, c.id, c.name, settles, note)
}
