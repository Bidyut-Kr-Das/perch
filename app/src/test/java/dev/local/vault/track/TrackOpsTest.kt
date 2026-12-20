package dev.local.vault.track

import dev.local.vault.data.EntryKind
import dev.local.vault.data.Loan
import dev.local.vault.data.LoanCard
import dev.local.vault.data.LoanKind
import dev.local.vault.data.PassCard
import dev.local.vault.data.PayCard
import dev.local.vault.data.TrackData
import dev.local.vault.loans.LoanMath
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackOpsTest {
    private val today = LocalDate.of(2026, 12, 19)
    private fun pay(repeats: Boolean) = PayCard("y", "Rahul", 1, 200000, LocalDate.of(2026, 12, 20), repeats)
    private fun t(vararg c: dev.local.vault.data.Card) = TrackData(c.toList(), emptyList())

    @Test
    fun settlePayRepeatingMovesDue() {
        val after = TrackOps.settlePay(t(pay(true)), "y", today)
        val card = after.cards.single() as PayCard
        assertEquals(LocalDate.of(2027, 1, 20), card.due)
        assertEquals(false, card.done)
        val e = after.entries.single()
        assertEquals(EntryKind.SPEND, e.kind)
        assertEquals(today, e.date)
        assertEquals(200000L, e.amountPaise)
        assertEquals("Rahul", e.cardName)
    }

    @Test
    fun settlePayOneOffMarksDone() {
        val card = TrackOps.settlePay(t(pay(false)), "y", today).cards.single() as PayCard
        assertTrue(card.done)
        assertEquals(LocalDate.of(2026, 12, 20), card.due)
    }

    @Test
    fun undoRestoresExactly() {
        val pass = PassCard("p", "Train pass", 1, 45000, LocalDate.of(2026, 12, 21), repeats = true)
        val before = t(pay(true), pass)
        val after = TrackOps.renewPass(TrackOps.settlePay(before, "y", today), "p", LocalDate.of(2027, 1, 19), 45000, today)
        assertEquals(LocalDate.of(2027, 1, 19), (after.cards[1] as PassCard).validTill)
        assertEquals(2, after.entries.size)
        // The UI undoes by writing back the state it captured before acting: the actions must leave it untouched.
        assertEquals(t(pay(true), pass), before)
    }

    @Test
    fun staleSettleIsIgnored() {
        // A notification for the 20 Dec due date, tapped after the card was already settled in the app.
        val once = TrackOps.settlePay(t(pay(true)), "y", today, expectedDue = LocalDate.of(2026, 12, 20))
        val twice = TrackOps.settlePay(once, "y", today, expectedDue = LocalDate.of(2026, 12, 20))
        assertEquals(once, twice)
        val oneOff = TrackOps.settlePay(t(pay(false)), "y", today)
        assertEquals(oneOff, TrackOps.settlePay(oneOff, "y", today))
    }

    @Test
    fun deleteCardKeepsEntries() {
        val after = TrackOps.deleteCard(TrackOps.settlePay(t(pay(true)), "y", today), "y")
        assertEquals(emptyList<Any>(), after.cards)
        assertEquals(1, after.entries.size)
    }

    @Test
    fun markThenUnmarkLoanPaid() {
        val card = LoanCard(Loan("l1", "Axis Bank", LoanKind.CAR, 1_245_000, 5, YearMonth.of(2029, 3), emptySet(), 9))
        val start = t(card)
        val left = LoanMath.emisLeft(TrackMath.loanOf(card, start.entries))
        val paid = TrackOps.markLoanPaid(start, "l1", YearMonth.of(2026, 12), today)
        assertEquals(left - 1, LoanMath.emisLeft(TrackMath.loanOf(card, paid.entries)))
        assertEquals(today, paid.entries.single().date)
        val unpaid = TrackOps.unmarkLoanPaid(paid, "l1", YearMonth.of(2026, 12))
        assertEquals(left, LoanMath.emisLeft(TrackMath.loanOf(card, unpaid.entries)))
    }

    @Test
    fun rideAndRecharge() {
        val m = dev.local.vault.data.BalanceCard("m", "Metro", 1, 0, listOf(4000), java.time.LocalTime.of(21, 0), emptySet())
        val after = TrackOps.logRide(TrackOps.recharge(t(m), "m", 50000, today), "m", 4000, today)
        assertEquals(46000L, TrackMath.balance(m, after.entries))
        assertEquals(50000L, TrackMath.monthSpend(after.entries, YearMonth.of(2026, 12)).sumOf { it.amountPaise })
    }

    @Test
    fun rideRefusedWhenBalanceShort() {
        val metro = { open: Long -> dev.local.vault.data.BalanceCard("m", "Metro", 1, open, listOf(4000L, 6000L), java.time.LocalTime.of(21, 0), emptySet()) }
        val short = t(metro(3999))
        assertEquals(short, TrackOps.logRide(short, "m", 4000, today))
        assertEquals(1, TrackOps.logRide(t(metro(4000)), "m", 4000, today).entries.size)
    }

    @Test
    fun undoPaidLoanGoesBackOneMonth() {
        val card = LoanCard(Loan("l1", "Axis Bank", LoanKind.CAR, 1_245_000, 5, YearMonth.of(2029, 3), emptySet(), 9))
        val dec = YearMonth.of(2026, 12)
        val twice = TrackOps.markLoanPaid(TrackOps.markLoanPaid(t(card), "l1", dec, today), "l1", dec.plusMonths(1), today)
        val jan = twice.entries.single { it.settles == dec.plusMonths(1) }
        val back = TrackOps.undoPaid(twice, jan.id)
        assertEquals(setOf(dec), back.entries.mapNotNull { it.settles }.toSet())
    }

    @Test
    fun undoPaidPayRestoresTheCard() {
        val oneOff = TrackOps.settlePay(t(pay(false)), "y", today)
        assertEquals(t(pay(false)), TrackOps.undoPaid(oneOff, oneOff.entries.single().id))

        val monthly = TrackOps.settlePay(t(pay(true)), "y", today)
        assertEquals(t(pay(true)), TrackOps.undoPaid(monthly, monthly.entries.single().id))

        // Only the latest payment of a repeating card can be undone, or its due date would jump wrong.
        val two = TrackOps.settlePay(monthly, "y", today)
        assertEquals(two, TrackOps.undoPaid(two, monthly.entries.single().id))
        // Two payments on the same day: the Paid list shows the newer one first, the one that can be undone.
        assertEquals(two.entries.last().id, TrackMath.paidLog(two, today).first().id)
    }
}
