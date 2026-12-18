package dev.local.vault.data

import dev.local.vault.track.TrackMath
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test

class TrackJsonTest {
    private val axis = Loan("l1", "Axis Bank", LoanKind.CAR, 1_245_000, 5, YearMonth.of(2029, 3), emptySet(), 9)

    @Test
    fun roundTripsEveryCardType() {
        val t = TrackData(
            cards = listOf(
                LoanCard(axis, notify = false),
                BalanceCard("m", "Metro", 2, 32000, listOf(4000, 6000), LocalTime.of(21, 0), setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), 3),
                PassCard("p", "Train pass", 3, 45000, LocalDate.of(2027, 1, 14), repeats = true, remindDays = 2),
                PayCard("y", "Rahul", 4, 200000, LocalDate.of(2026, 12, 20), repeats = false, done = true),
            ),
            entries = listOf(
                Entry("e1", 4000, LocalDate.of(2026, 12, 18), EntryKind.RIDE, "m", "Metro", null, ""),
                Entry("e2", 1_245_000, LocalDate.of(2026, 12, 5), EntryKind.SPEND, "l1", "Axis Bank", YearMonth.of(2026, 12), "EMI \"car\""),
                Entry("e3", 15000, LocalDate.of(2026, 12, 6), EntryKind.SPEND, null, "", null, "Lunch"),
            ),
        )
        assertEquals(t, Json.decodeTrack(Json.encodeTrack(t)))
        val v = VaultData(emptyList(), t)
        assertEquals(v, Json.decode(Json.encode(v)))
    }

    @Test
    fun oldVaultJsonWithLoansMigrates() {
        val paid = axis.copy(paid = setOf(YearMonth.of(2026, 11), YearMonth.of(2026, 12)))
        val old = """{"logins":[],"loans":[{"id":"l1","lender":"Axis Bank","kind":"CAR","emiPaise":1245000,"dueDay":5,""" +
            """"endMonth":"2029-03","paid":["2026-11","2026-12"],"created":9}]}"""
        val got = Json.decode(old.toByteArray()).track
        val want = TrackMath.migrate(listOf(paid))
        assertEquals(want.cards, got.cards)
        assertEquals(want.entries.map { it.copy(id = "") }, got.entries.map { it.copy(id = "") })
    }
}
