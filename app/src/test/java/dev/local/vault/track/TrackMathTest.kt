package dev.local.vault.track

import dev.local.vault.data.BalanceCard
import dev.local.vault.data.Entry
import dev.local.vault.data.EntryKind
import dev.local.vault.data.Loan
import dev.local.vault.data.LoanCard
import dev.local.vault.data.LoanKind
import dev.local.vault.loans.LoanMath
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackMathTest {
    private val dec = YearMonth.of(2026, 12)
    private fun metro(fares: List<Long> = listOf(4000, 6000), opening: Long = 0) =
        BalanceCard("m", "Metro", 1, opening, fares, LocalTime.of(21, 0), DayOfWeek.entries.toSet())

    private fun e(amount: Long, day: Int, kind: EntryKind, cardId: String?, cardName: String = "", settles: YearMonth? = null) =
        Entry("e$amount$day", amount, LocalDate.of(2026, 12, day), kind, cardId, cardName, settles, "")

    @Test
    fun rechargeCountsRideDoesNot() {
        val entries = listOf(
            e(100000, 1, EntryKind.SPEND, "m", "Metro"),
            e(4000, 2, EntryKind.RIDE, "m", "Metro"),
            e(6000, 3, EntryKind.RIDE, "m", "Metro"),
        )
        assertEquals(90000L, TrackMath.balance(metro(), entries))
        assertEquals(100000L, TrackMath.monthSpend(entries, dec).sumOf { it.amountPaise })
    }

    @Test
    fun ridesLeftUsesUsualFare() {
        // Nothing tapped yet: the first fare button.
        assertEquals(8, TrackMath.ridesLeft(metro(opening = 32000), emptyList()))
        // Most rides were at 60, so 340 left is about 5 rides.
        val rides = listOf(e(6000, 1, EntryKind.RIDE, "m"), e(6000, 2, EntryKind.RIDE, "m"), e(4000, 3, EntryKind.RIDE, "m"))
        assertEquals(5, TrackMath.ridesLeft(metro(opening = 50000), rides))
        assertNull(TrackMath.ridesLeft(metro(fares = emptyList(), opening = 32000), emptyList()))
    }

    @Test
    fun lowMeansUnderTwoRides() {
        assertEquals(true, TrackMath.isLow(metro(opening = 7900), emptyList()))
        assertEquals(false, TrackMath.isLow(metro(opening = 8000), emptyList()))
        assertEquals(false, TrackMath.isLow(metro(fares = emptyList()), emptyList()))
    }

    @Test
    fun paidLogKeepsEntriesForTheirWindow() {
        val created = LocalDate.of(2026, 10, 1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        // Three EMIs: Oct, Nov, Dec 2026, due on the 5th.
        val loan = LoanCard(Loan("l", "Axis Bank", LoanKind.CAR, 800000, 5, dec, emptySet(), created))
        val pay = dev.local.vault.data.PayCard("y", "Rahul", 1, 50000, LocalDate.of(2026, 12, 20), repeats = false, done = true)
        val emi = { m: Int -> Entry("emi$m", 800000, LocalDate.of(2026, m, 4), EntryKind.SPEND, "l", "Axis Bank", YearMonth.of(2026, m), "EMI") }
        val paidPay = { d: LocalDate -> Entry("pay$d", 50000, d, EntryKind.SPEND, "y", "Rahul", null, "Paid") }
        val recharge = e(50000, 2, EntryKind.SPEND, "m", "Metro")
        val today = LocalDate.of(2026, 12, 19)

        // Loan still running: its EMIs stay however old. A payment stays a month. Recharges are not payments.
        val running = dev.local.vault.data.TrackData(listOf(loan, pay, metro()), listOf(emi(10), emi(11), paidPay(LocalDate.of(2026, 11, 10)), paidPay(LocalDate.of(2026, 12, 1)), recharge))
        assertEquals(listOf("pay2026-12-01", "emi11", "emi10"), TrackMath.paidLog(running, today).map { it.id })
        assertNull(TrackMath.clearsOn(running, emi(10)))
        assertEquals(LocalDate.of(2027, 1, 1), TrackMath.clearsOn(running, paidPay(LocalDate.of(2026, 12, 1))))

        // Last EMI paid: every EMI clears a month after the last due date (5 Dec, so 5 Jan).
        val done = running.copy(entries = running.entries + emi(12))
        assertEquals(LocalDate.of(2027, 1, 5), TrackMath.clearsOn(done, emi(10)))
        assertEquals(3, TrackMath.paidLog(done, LocalDate.of(2027, 1, 1)).count { it.cardId == "l" })
        assertEquals(0, TrackMath.paidLog(done, LocalDate.of(2027, 1, 6)).count { it.cardId == "l" })

        // The last EMI paid late (or swiped by mistake) on 1 Mar: it must stay undoable for a month from then.
        val late = running.copy(entries = running.entries + emi(12).copy(date = LocalDate.of(2027, 3, 1)))
        assertEquals(LocalDate.of(2027, 4, 1), TrackMath.clearsOn(late, emi(10)))
        assertEquals(3, TrackMath.paidLog(late, LocalDate.of(2027, 3, 1)).count { it.cardId == "l" })
    }

    @Test
    fun migrateKeepsLoanMath() {
        val created = LocalDate.of(2026, 10, 1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        // Paid Oct and Dec, Nov left unpaid (overdue), the rest still to come.
        val original = Loan("l1", "Axis Bank", LoanKind.CAR, 1_245_000, 5, YearMonth.of(2029, 3), setOf(YearMonth.of(2026, 10), dec), created)
        val t = TrackMath.migrate(listOf(original))
        val card = t.cards.single() as LoanCard
        assertEquals(emptySet<YearMonth>(), card.loan.paid)
        val rebuilt = TrackMath.loanOf(card, t.entries)
        assertEquals(original.paid, rebuilt.paid)
        assertEquals(LoanMath.emisLeft(original), LoanMath.emisLeft(rebuilt))
        assertEquals(LoanMath.emisTotal(original), LoanMath.emisTotal(rebuilt))
        assertEquals(YearMonth.of(2026, 11), LoanMath.nextDueMonth(rebuilt))
        assertEquals(LoanMath.nextDue(original, LocalDate.of(2026, 12, 19)), LoanMath.nextDue(rebuilt, LocalDate.of(2026, 12, 19)))
        val entry = t.entries.single { it.settles == dec }
        assertEquals(dec, entry.settles)
        assertEquals(1_245_000L, entry.amountPaise)
        assertEquals(LocalDate.of(2026, 12, 5), entry.date)
        assertEquals(EntryKind.SPEND, entry.kind)
    }

    @Test
    fun nextPayDueClamps() {
        assertEquals(LocalDate.of(2027, 2, 28), TrackMath.nextPayDue(LocalDate.of(2027, 1, 31)))
        assertEquals(LocalDate.of(2027, 1, 20), TrackMath.nextPayDue(LocalDate.of(2026, 12, 20)))
    }

    @Test
    fun breakdownLabels() {
        val loan = LoanCard(Loan("l1", "Axis Bank", LoanKind.CAR, 1_245_000, 5, YearMonth.of(2029, 3), emptySet(), 9))
        val entries = listOf(
            e(1_245_000, 5, EntryKind.SPEND, "l1", "Axis Bank", dec),
            e(100000, 1, EntryKind.SPEND, "m", "Metro"),
            e(5000, 2, EntryKind.SPEND, null),
            e(20000, 3, EntryKind.SPEND, "gone", "Rahul"),
            e(4000, 4, EntryKind.RIDE, "m", "Metro"),
        )
        assertEquals(
            listOf("EMIs" to 1_245_000L, "Metro" to 100000L, "Rahul" to 20000L, "Other" to 5000L),
            TrackMath.breakdown(entries, dec, listOf(loan, metro())),
        )
    }
}
